/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.printToString
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.test.core.app.ApplicationProvider
import androidx.tv.material3.MaterialTheme as TvTheme
import app.pictureshow.core.Account
import app.pictureshow.core.AccountStore
import app.pictureshow.core.ClientError
import app.pictureshow.core.ClientResult
import app.pictureshow.core.ErrorKind
import app.pictureshow.core.ItemPage
import app.pictureshow.core.MediaItem
import app.pictureshow.core.Server
import app.pictureshow.core.TextPersistence
import app.pictureshow.core.User
import app.pictureshow.core.music.ArtistRole
import app.pictureshow.core.music.LyricLine
import app.pictureshow.core.music.Lyrics
import app.pictureshow.core.playback.PlaybackPreferences
import app.pictureshow.core.playback.PlaybackProgressInfo
import app.pictureshow.core.playback.PlaybackStopInfo
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.core.context.loadKoinModules
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin
import org.koin.dsl.module
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper

/** The queue on a TV has to work with five keys, and on a phone with a screen reader, with no gesture needed. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30], application = Application::class, qualifiers = "w960dp-h1080dp-xhdpi")
@OptIn(ExperimentalTestApi::class)
class MusicScreensTest {
    @get:Rule(order = -2)
    val timeLimit = PerTestTimeLimit(180)

    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private val account = Account(Server("s", "Test", "http://server", "12"), User("v", "Viewer"), "token")
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var host: MusicHost
    private val server = Silent()

    private class Silent : MusicGateway {
        var slow = false

        override suspend fun negotiate(account: Account, media: String, ceiling: Int) =
            if (slow) awaitCancellation() else ClientResult.Failure(ClientError(ErrorKind.NETWORK, "No server here"))

        override suspend fun start(account: Account, info: PlaybackProgressInfo) = Unit

        override suspend fun progress(account: Account, info: PlaybackProgressInfo) = Unit

        override suspend fun stopped(account: Account, info: PlaybackStopInfo) = Unit

        override suspend fun check(account: Account, media: List<String>) = ClientResult.Success(media)

        override suspend fun items(account: Account, media: List<String>) = ClientResult.Success(emptyList<MediaItem>())
    }

    private class Memory : TextPersistence {
        private var text: String? = null

        override suspend fun read() = text

        override suspend fun write(value: String) {
            text = value
        }
    }

    @Before fun open() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        File(context.filesDir, "music").deleteRecursively()
        val accounts = AccountStore(Memory())
        runBlocking { accounts.remember(account) }
        startKoin { modules(module { single { inertPlaybackPreferences() } }) }
        host = MusicHost(
            context,
            scope,
            accounts,
            MusicStore(context),
            server,
            preferences = { PlaybackPreferences() },
            remoteAttached = { null },
            remoteTarget = { null },
            startService = {},
            metered = { false }
        )
        until { host.state.value.account != null }
    }

    @After fun close() {
        scope.cancel()
        stopKoin()
    }

    /** The host answers on the main looper, which a test only turns by hand. */
    private fun until(check: () -> Boolean) {
        val end = System.currentTimeMillis() + 10_000
        while (!check()) {
            kotlin.test.assertTrue(System.currentTimeMillis() < end, "Timed out. State: ${host.state.value.queue?.order}")
            ShadowLooper.idleMainLooper()
            Thread.sleep(5)
        }
        ShadowLooper.idleMainLooper()
    }

    private fun tracks(vararg ids: String) = ids.map { MusicTrack(it, "Title $it", "Artist", durationTicks = 1_000_000) }

    private fun queueOf(vararg ids: String) {
        host.append(account, tracks(*ids))
        until { host.state.value.queue?.entries?.size == ids.size }
    }

    private fun upNext() = host.state.value.upNext.map { it.track.id }

    private fun waitFor(ids: List<String>) {
        until { upNext() == ids }
        compose.waitForIdle()
    }

    private fun captureCastEntry(name: String) {
        queueOf("a", "b", "c")
        compose.setContent { TouchTheme { TouchMusicNow(host, {}) } }
        compose.onNodeWithTag("music:play-on").assertIsDisplayed().assertIsEnabled()
        compose.onNodeWithTag("music:toggle").assertIsDisplayed()
        assertTrue(compose.onNodeWithTag("music:art").getUnclippedBoundsInRoot().width <= 420.dp)
        compose.waitForIdle()
        val bitmap = compose.onRoot().captureToImage().asAndroidBitmap()
        val scale = 900.0 / maxOf(bitmap.width, bitmap.height)
        val small = android.graphics.Bitmap.createScaledBitmap(
            bitmap,
            (bitmap.width * scale).toInt(),
            (bitmap.height * scale).toInt(),
            true
        )
        val folder = File("build/reports/tests/cast-ui").apply { mkdirs() }
        File(folder, "$name.jpg").outputStream().use { small.compress(android.graphics.Bitmap.CompressFormat.JPEG, 55, it) }
        File(folder, "$name.txt").writeText(compose.onRoot().printToString())
    }

    @Test
    @org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
    @Config(qualifiers = "w400dp-h800dp-port-xhdpi")
    fun castNowPlayingPhone() = captureCastEntry("phone-music-play-on")

    @Test
    @org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
    @Config(qualifiers = "w840dp-h800dp-land-hdpi")
    fun castNowPlayingTablet() = captureCastEntry("tablet-music-play-on")

    private val skipped = "Skipped Tone B1: it isn't downloaded, and the server can't be reached."

    /** MUS-10, found on the TV: a skip with no server said nothing there. The reason now shows once and is cleared. */
    /** The button said Play until there was sound, and a second tap then stopped the song that was about to start. */
    @Config(qualifiers = "w400dp-h800dp-port-xhdpi")
    @Test
    fun touchButtonOffersPauseWhileASongLoads() {
        server.slow = true
        queueOf("a", "b")
        host.play()
        until { host.state.value.outputActive && host.state.value.queue?.paused == false }
        compose.setContent { TouchTheme { TouchMusicNow(host, {}) } }
        kotlin.test.assertFalse(host.state.value.isPlaying)
        compose.onNodeWithContentDescription("Pause").assertExists()
        compose.onNodeWithTag("music:toggle").performClick()
        until { host.state.value.queue?.paused == true }
        compose.onNodeWithContentDescription("Play").assertExists()
    }

    @Test fun tvSaysWhyTheQueueSkippedATrackOnce() {
        var cleared = 0
        compose.mainClock.autoAdvance = false
        compose.setContent { TvTheme { TvMusicMessage(skipped, { cleared++ }) } }
        compose.mainClock.advanceTimeByFrame()
        compose.waitForIdle()
        compose.onNodeWithTag("music:message").assertTextEquals(skipped)
        assertEquals(1, cleared)
        compose.mainClock.advanceTimeBy(TV_MUSIC_MESSAGE_MS + 100)
        compose.waitForIdle()
        compose.onNodeWithTag("music:message").assertDoesNotExist()
        assertEquals(1, cleared)
    }

    /** Found on the TV (leg 169 montage): the skip message sat over the music bar. It now sits above it, at TV size. */
    @Test
    @Config(qualifiers = "w960dp-h540dp-land-xhdpi")
    fun tvQueueMessageSitsAboveTheMusicBar() {
        queueOf("a")
        compose.mainClock.autoAdvance = false
        compose.setContent {
            TvTheme {
                TvMusicDockLayout(skipped, {}, docked = true, onHeight = {}) {
                    TvMusicBar(host) {}
                }
            }
        }
        compose.mainClock.advanceTimeByFrame()
        compose.waitForIdle()
        compose.mainClock.advanceTimeByFrame()
        compose.waitForIdle()
        val message = bounds("music:message")
        val bar = bounds("music:bar")
        assertTrue(message.bottom <= bar.top, "The message $message clears the bar $bar")
        assertTrue(bar.bottom > bar.top, "The bar is drawn: $bar")
    }

    private fun openTvQueue() {
        compose.setContent { TvTheme { TvMusicNow(host) {} } }
        compose.waitForIdle()
        compose.onNodeWithTag("music:now:queue").performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
    }

    private fun press(tag: String, keys: List<Key>) {
        keys.forEach { key ->
            compose.onNodeWithTag(tag).performKeyInput { pressKey(key) }
            compose.waitForIdle()
        }
    }

    /** Move, two Downs and OK put the song two places on, in one write, and what's playing never moves. */
    @Test fun tvQueueCarriesASongAndPutsItDown() {
        queueOf("a", "b", "c", "d")
        openTvQueue()
        val song = host.state.value.upNext[0].entry
        compose.onNodeWithTag("music:queue:$song").requestFocus()
        compose.waitForIdle()
        compose.onNodeWithTag("music:queue:move:$song").requestFocus().performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
        press("music:queue", listOf(Key.DirectionDown, Key.DirectionDown))
        assertEquals(listOf("b", "c", "d"), upNext(), "Nothing is saved while the song is carried")
        press("music:queue", listOf(Key.DirectionCenter))
        waitFor(listOf("c", "d", "b"))
        assertEquals("a", host.state.value.current?.track?.id, "What's playing never moved")
    }

    @Test fun tvQueueOffersItsEditsAsNamedActions() {
        queueOf("a", "b", "c", "d")
        openTvQueue()
        val rows = host.state.value.upNext
        fun actions(entry: String) = compose.onNodeWithTag("music:queue:$entry").fetchSemanticsNode().config[SemanticsActions.CustomActions]
        assertEquals(listOf("Move down", "Remove"), actions(rows[0].entry).map { it.label }, "The first row can't move up")
        assertEquals(listOf("Move up", "Remove"), actions(rows[2].entry).map { it.label }, "The last row can't move down")
        actions(rows[1].entry).first { it.label == "Move up" }.action()
        waitFor(listOf("c", "b", "d"))
        actions(rows[0].entry).first { it.label == "Remove" }.action()
        waitFor(listOf("c", "d"))
    }

    @Test fun tvQueuePutsARemovedSongBackWhereItWas() {
        queueOf("a", "b", "c", "d")
        openTvQueue()
        val song = host.state.value.upNext[1].entry
        val before = host.state.value.queue!!.order
        compose.onNodeWithTag("music:queue:$song").requestFocus()
        compose.waitForIdle()
        compose.onNodeWithTag("music:queue:remove:$song").requestFocus().performSemanticsAction(SemanticsActions.OnClick)
        until { host.state.value.queue?.order == before - song }
        compose.onNodeWithTag("music:queue:undo").requestFocus().performSemanticsAction(SemanticsActions.OnClick)
        until { host.state.value.queue?.order == before }
        compose.waitForIdle()
        compose.onNodeWithTag("music:queue:undo").assertDoesNotExist()
        compose.onNodeWithTag("music:queue:$song").assertIsFocused()
    }

    @Test fun tvQueueRowJumps() {
        queueOf("a", "b", "c")
        openTvQueue()
        val target = host.state.value.upNext[1].entry
        compose.onNodeWithTag("music:queue:$target").performSemanticsAction(SemanticsActions.OnClick)
        until { host.state.value.current?.track?.id == "c" }
    }

    @Config(qualifiers = "w400dp-h800dp-port-xhdpi")
    @Test
    fun touchQueueOffersTheSameEditsAsNamedActions() {
        queueOf("a", "b", "c", "d")
        compose.setContent { TouchTheme { TouchMusicNow(host, {}) } }
        compose.onNodeWithTag("music:foot").performSemanticsAction(SemanticsActions.OnClick)
        val row = host.state.value.upNext[1]
        compose.onNodeWithTag("music:queue").performScrollToNode(hasTestTag("music:queue:${row.entry}"))
        val node = compose.onNodeWithTag("music:queue:${row.entry}")
        val actions = node.fetchSemanticsNode().config[SemanticsActions.CustomActions]
        assertEquals(listOf("Move up", "Move down", "Remove"), actions.map { it.label })
        actions.first { it.label == "Move up" }.action()
        waitFor(listOf("c", "b", "d"))
        val again = compose.onNodeWithTag("music:queue:${row.entry}").fetchSemanticsNode().config[SemanticsActions.CustomActions]
        assertEquals(listOf("Move down", "Remove"), again.map { it.label }, "The first row can't move up")
        again.first { it.label == "Remove" }.action()
        waitFor(listOf("b", "d"))
    }

    @Config(qualifiers = "w400dp-h800dp-port-xhdpi")
    @Test
    fun touchQueuePutsASwipedSongBackToStay() {
        queueOf("a", "b", "c", "d")
        compose.setContent { TouchTheme { TouchMusicNow(host, {}) } }
        compose.onNodeWithTag("music:foot").performSemanticsAction(SemanticsActions.OnClick)
        val song = host.state.value.upNext[1].entry
        val before = host.state.value.queue!!.order
        compose.onNodeWithTag("music:queue:$song").performTouchInput { swipeLeft() }
        until { host.state.value.queue?.order == before - song }
        compose.onNodeWithTag("music:queue:undo").performSemanticsAction(SemanticsActions.OnClick)
        until { host.state.value.queue?.order == before }
        compose.onNodeWithTag("music:queue:$song").assertExists()
        compose.waitForIdle()
        compose.runOnIdle { assertEquals(before, host.state.value.queue?.order) }
        compose.onNodeWithTag("music:queue:undo").assertDoesNotExist()
    }

    @Config(qualifiers = "w400dp-h800dp-port-xhdpi")
    @Test
    fun touchQueuePutsAClearedListBack() {
        queueOf("a", "b", "c", "d")
        compose.setContent { TouchTheme { TouchMusicNow(host, {}) } }
        compose.onNodeWithTag("music:foot").performSemanticsAction(SemanticsActions.OnClick)
        val before = host.state.value.queue!!.order
        compose.onNodeWithTag("music:clear-upcoming").performSemanticsAction(SemanticsActions.OnClick)
        until { host.state.value.queue?.order == before.take(1) }
        compose.onNodeWithTag("music:queue:undo").performSemanticsAction(SemanticsActions.OnClick)
        until { host.state.value.queue?.order == before }
        compose.onNodeWithTag("music:queue:undo").assertDoesNotExist()
    }

    private fun editablePlaylist(music: MusicModelsTest.FakeMusic): MusicDetailViewModel {
        music.playlist = mutableListOf(
            MediaItem(id = "a", name = "Title a", type = "Audio", playlistItemId = "e1", indexNumber = 7),
            MediaItem(id = "b", name = "Title b", type = "Audio", playlistItemId = "e2", indexNumber = 7)
        )
        val store = AccountStore(Memory())
        runBlocking { store.remember(account) }
        return MusicDetailViewModel(
            account,
            MediaItem(id = "p", name = "Mix", type = "Playlist", mediaType = "Audio"),
            ArtistRole.ALBUM_ARTIST,
            null,
            music,
            store,
            CatalogSession(CatalogModelsTest.FakeCatalog(), store)
        )
    }

    private fun editShowsTheRowsChanges(music: MusicModelsTest.FakeMusic, vm: MusicDetailViewModel) {
        until { vm.state.value.tracks.size == 2 && vm.state.value.canEdit }
        compose.waitForIdle()
        compose.onNodeWithTag("music:detail").performScrollToNode(hasTestTag("music:edit"))
        compose.onNodeWithTag("music:edit").performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
        compose.onNodeWithTag("music:detail").performScrollToNode(hasTestTag("music:edit:Move down:e1"))
        compose.onNodeWithText("1").assertExists()
        compose.onNodeWithText("2").assertExists()
        compose.onNodeWithText("7").assertDoesNotExist()
        val row = compose.onNodeWithTag("music:track:e1").getUnclippedBoundsInRoot()
        val edit = compose.onNodeWithTag("music:edit:Move down:e1").getUnclippedBoundsInRoot()
        assertTrue(edit.top >= row.bottom, "The row's changes sit beneath it: $edit under $row")
        compose.onNodeWithTag("music:edit:Move down:e1").performSemanticsAction(SemanticsActions.OnClick)
        until { music.writes == listOf("move e1 1") }
    }

    private fun songsTab(asked: (app.pictureshow.core.music.MusicRequest) -> Unit = {}): MusicLibraryViewModel {
        val music = MusicModelsTest.FakeMusic()
        music.pages = {
            asked(it)
            ClientResult.Success(ItemPage(listOf(MediaItem(id = "s", name = "Title s", type = "Audio", indexNumber = 7)), 1))
        }
        val store = AccountStore(Memory())
        runBlocking { store.remember(account) }
        return MusicLibraryViewModel(account, MediaItem(id = "lib", name = "Music"), music, store).also {
            it.select(app.pictureshow.core.music.MusicSection.SONGS)
            // The phone keeps its tab in the browse state, which also outlives a rotation.
            it.browse.tab = MusicTab.SONGS
        }
    }

    /** A song's number belongs to its album, and the Songs list mixes albums. */
    @Test fun touchSongsListShowsNoAlbumNumbers() {
        val vm = songsTab()
        compose.setContent { TouchTheme { TouchMusicLibrary(vm, host) { _, _ -> } } }
        compose.waitUntil(5_000) { runCatching { compose.onNodeWithText("Title s").assertExists() }.isSuccess }
        compose.onNodeWithText("7").assertDoesNotExist()
    }

    /** A song's sort name starts with its track number, so a list of songs by name has to ask for the name itself. */
    @Test fun tvSongsAreListedByNameWithNoAlbumNumbers() {
        val asked = mutableListOf<app.pictureshow.core.music.MusicRequest>()
        val vm = songsTab { asked += it }
        compose.setContent { TvTheme { TvMusicLibrary(vm, host) { _, _ -> } } }
        compose.onNodeWithTag("music:tab:SONGS").performSemanticsAction(SemanticsActions.OnClick)
        compose.waitUntil(5_000) { runCatching { compose.onNodeWithTag("music:track:s").assertExists() }.isSuccess }
        compose.onNodeWithText("7").assertDoesNotExist()
        assertTrue(asked.any { it.parameters["includeItemTypes"] == "Audio" && it.parameters["sortBy"] == "Name" }, "$asked")
    }

    /** On a phone the changes are icons in the row itself, each with its words, where the time and the menu were. */
    @Test fun touchPlaylistEditShowsEachRowsChanges() {
        val music = MusicModelsTest.FakeMusic()
        val vm = editablePlaylist(music)
        compose.setContent { TouchTheme { TouchMusicDetail(vm, host, { _, _ -> }, {}) } }
        until { vm.state.value.tracks.size == 2 && vm.state.value.canEdit }
        compose.waitForIdle()
        compose.onNodeWithTag("music:more").performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
        compose.onNodeWithTag("music:edit-songs").performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
        compose.onNodeWithTag("music:detail:list").performScrollToNode(hasTestTag("music:track:e1"))
        compose.onNodeWithTag("music:edit:Move up:e1", useUnmergedTree = true).assertIsNotEnabled()
        compose.onNodeWithText("7").assertDoesNotExist()
        compose.onNodeWithTag("music:edit:Move down:e1", useUnmergedTree = true).performSemanticsAction(SemanticsActions.OnClick)
        until { music.writes == listOf("move e1 1") }
        compose.onNodeWithTag("music:edit").performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
        compose.onNodeWithTag("music:edit:Move down:e1", useUnmergedTree = true).assertDoesNotExist()
    }

    /** On TV a playlist is played until the viewer asks to change it; then a song is carried and the server told once. */
    @Test fun tvPlaylistEditMovesASong() {
        val music = MusicModelsTest.FakeMusic()
        val vm = editablePlaylist(music)
        compose.setContent { TvTheme { TvMusicDetail(vm, host) { _, _ -> } } }
        until { vm.state.value.tracks.size == 2 && vm.state.value.canEdit }
        compose.waitForIdle()
        compose.onNodeWithText("7", useUnmergedTree = true).assertDoesNotExist()
        compose.onNodeWithTag("music:more").performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
        compose.onNodeWithTag("music:edit").performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
        compose.onNodeWithTag("music:track:e1").requestFocus()
        compose.waitForIdle()
        compose.onNodeWithTag("music:edit:move:e1").requestFocus().performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
        press("music:songs", listOf(Key.DirectionDown, Key.DirectionCenter))
        until { music.writes == listOf("move e1 1") }
    }

    @Test fun theBarShowsOnlyWithAQueueAndOpensNowPlaying() {
        var opened = 0
        compose.setContent { TouchTheme { TouchMusicBar(host) { opened += 1 } } }
        compose.onNodeWithTag("music:bar").assertDoesNotExist()
        queueOf("a")
        compose.waitForIdle()
        compose.onNodeWithText("Title a").assertExists()
        compose.onNodeWithTag("music:bar:next").assertIsNotEnabled()
        compose.onNodeWithTag("music:bar").performClick()
        assertEquals(1, opened)
    }

    @Test fun replacingAQueueAsksAndKeepQueueKeepsIt() {
        queueOf("a", "b")
        compose.setContent { TouchTheme { TouchMusicPrompts(host) {} } }
        host.request(MusicPlay(account.key, tracks("z"), null, "album:z", "Other album", false))
        until { host.state.value.prompt != null }
        compose.onNodeWithText("Playing Other album clears your current queue.").assertExists()
        compose.onNodeWithText("Keep queue").performClick()
        until { host.state.value.prompt == null }
        assertEquals(listOf("a", "b"), host.state.value.queue!!.entries.map { it.media })
    }

    @Test fun tvPromptPutsFocusOnTheSafeAnswer() {
        queueOf("a")
        compose.setContent { TvTheme { TvMusicPrompts(host) {} } }
        host.request(MusicPlay(account.key, tracks("z"), null, "album:z", "Other album", false))
        until { host.state.value.prompt != null }
        compose.waitForIdle()
        compose.onNodeWithText("Keep queue").assertIsFocused()
        assertFalse(host.state.value.queue!!.entries.any { it.media == "z" })
    }

    private fun bounds(tag: String) = compose.onNodeWithTag(tag).getUnclippedBoundsInRoot()

    /** Put away, the queue is kept but Home doesn't show it, even after a restart; the next play brings it back. */
    @Test fun putAwayLastsUntilTheNextPlay() {
        queueOf("a", "b")
        host.putAway()
        until { host.state.value.putAway }
        assertEquals(listOf("b"), upNext(), "The queue is still here")
        val saved = runBlocking { MusicStore(ApplicationProvider.getApplicationContext()).load(account) }
        assertEquals(true, saved?.putAway, "A restart remembers it")
        host.play()
        until { !host.state.value.putAway }
        // The flag is shown as the output starts and saved with the Play that follows, so wait for the file, not the flag.
        until { runBlocking { MusicStore(ApplicationProvider.getApplicationContext()).load(account) }?.putAway == false }
    }

    /** MUS-14: second in the row of what's unfinished, so the first card and the order of the rest stay. */
    @Test fun theSongTakesTheSecondPlaceOnHome() {
        fun film(id: String) = MediaItem(id = id, name = id, type = "Movie")
        val music =
            HomeMusic(MediaItem(id = HOME_MUSIC_ID, name = "Song"), tracks("a")[0], MusicPhoto.Cover(null, null), false, 0, 0, {}, {})
        val watching = app.pictureshow.core.HomeRow("watching", "Continue watching", listOf(film("x"), film("y")))
        val latest = app.pictureshow.core.HomeRow("latest", "Latest", listOf(film("z")))
        fun ids(rows: List<app.pictureshow.core.HomeRow>) = rows.map { row -> row.items.map(MediaItem::id) }
        assertEquals(listOf(listOf("x", HOME_MUSIC_ID, "y"), listOf("z")), ids(listOf(watching, latest).withMusic(music)))
        assertEquals(
            listOf(listOf("z"), listOf(HOME_MUSIC_ID)),
            ids(listOf(latest).withMusic(music)),
            "With nothing to continue, its own row"
        )
        assertEquals(listOf(watching, latest), listOf(watching, latest).withMusic(null))
    }

    @Test fun touchSongsRowsShowArtInsteadOfAnEmptyNumber() {
        val vm = songsTab()
        compose.setContent { TouchTheme { TouchMusicLibrary(vm, host) { _, _ -> } } }
        compose.waitUntil(5_000) { runCatching { compose.onNodeWithText("Title s").assertExists() }.isSuccess }
        val art = compose.onNodeWithTag("music:art:s", useUnmergedTree = true).getUnclippedBoundsInRoot()
        assertEquals(44.dp, art.width)
        val title = compose.onNodeWithText("Title s", useUnmergedTree = true).getUnclippedBoundsInRoot()
        assertEquals(art.right + 14.dp, title.left, "The title follows the art, with no blank column")
    }

    /** A page's row is Play, Shuffle, Favorite and More; More holds the rest, and Edit sits in the header. */
    private fun pageActionsHoldTheRestBehindMore(favoriteLabel: () -> Unit) {
        compose.waitForIdle()
        val children = compose.onNodeWithTag("music:actions").fetchSemanticsNode().children
            .map { it.config.getOrNull(SemanticsProperties.TestTag) }
        assertEquals(listOf("music:play", "music:shuffle", "music:favorite", "music:more"), children)
        favoriteLabel()
        compose.onNodeWithTag("music:edit").assertExists()
        compose.onNode(hasTestTag("music:edit") and hasAnyAncestor(hasTestTag("music:actions"))).assertDoesNotExist()
        compose.onNodeWithTag("music:play-next").assertDoesNotExist()
        compose.onNodeWithTag("music:more").performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
        listOf("music:play-next", "music:add-queue", "music:add-playlist", "music:mix", "music:rename").forEach {
            compose.onNodeWithTag(it).assertExists()
        }
    }

    @Test fun tvPageActionsHoldTheRestBehindMore() {
        val music = MusicModelsTest.FakeMusic()
        val vm = editablePlaylist(music)
        compose.setContent { TvTheme { TvMusicDetail(vm, host) { _, _ -> } } }
        until { vm.state.value.tracks.size == 2 && vm.state.value.canEdit }
        compose.waitForIdle()
        listOf("Shuffle", "Add to favorites", "More").forEach { compose.onNodeWithContentDescription(it).assertExists() }
        compose.onNodeWithTag("music:play-next").assertDoesNotExist()
        compose.onNodeWithTag("music:more").performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
        listOf("music:play-next", "music:add-queue", "music:add-playlist", "music:mix", "music:rename", "music:edit").forEach {
            compose.onNodeWithTag(it).assertExists()
        }
    }

    @Test fun touchPageActionsHoldTheRestBehindMore() {
        val music = MusicModelsTest.FakeMusic()
        val vm = editablePlaylist(music)
        compose.setContent { TouchTheme { TouchMusicDetail(vm, host, { _, _ -> }, {}) } }
        until { vm.state.value.tracks.size == 2 && vm.state.value.canEdit }
        compose.waitForIdle()
        listOf("music:play", "music:shuffle", "music:favorite", "music:elsewhere").forEach {
            compose.onNode(hasTestTag(it) and hasAnyAncestor(hasTestTag("music:actions"))).assertExists()
        }
        compose.onNodeWithText("Add to favorites").assertExists()
        compose.onNodeWithTag("music:play-next").assertDoesNotExist()
        compose.onNodeWithTag("music:more").performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
        listOf("music:play-next", "music:add-queue", "music:add-playlist", "music:mix", "music:rename").forEach {
            compose.onNodeWithTag(it).assertExists()
        }
        // An action behind More still runs. (The TV's text field blinks forever, so Robolectric never idles on its rename dialog.)
        compose.onNodeWithTag("music:rename").performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
        compose.onNodeWithTag("music:rename-field").assertExists()
    }

    @Test fun anEmptyAlbumSaysItHasNoPlayableTracks() {
        assertEquals("No playable tracks in this album.", musicEmptyDetail(album = true))
        assertEquals("Nothing here yet.", musicEmptyDetail(album = false))
    }

    /** The drag handle is an icon in a 48 dp target, not the word "Move"; the row's named actions speak for it. */
    @Config(qualifiers = "w400dp-h800dp-port-xhdpi")
    @Test
    fun touchQueueHandleIsAnIconNotAWord() {
        queueOf("a", "b", "c")
        compose.setContent { TouchTheme { TouchMusicNow(host, {}) } }
        // The foot names what comes next; pressing it brings the queue.
        compose.onNodeWithText("Title b").assertExists()
        compose.onNodeWithTag("music:foot").performSemanticsAction(SemanticsActions.OnClick)
        val row = host.state.value.upNext[0]
        compose.onNodeWithTag("music:queue").performScrollToNode(hasTestTag("music:queue:${row.entry}"))
        val handle = compose.onNodeWithTag("music:queue:handle:${row.entry}", useUnmergedTree = true)
        handle.assert(hasText("Move", substring = true).not())
        assertEquals(48.dp, handle.getUnclippedBoundsInRoot().width)
        assertEquals(48.dp, handle.getUnclippedBoundsInRoot().height)
        compose.onNodeWithContentDescription("Clear up next").assertExists()
        compose.onNodeWithTag("music:now:more").performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
        compose.onNodeWithText("Stop and clear").assertExists()
    }

    // MUS-16: the words of the playing song.

    private val sung = Lyrics(
        true,
        listOf(LyricLine(0, "One"), LyricLine(200_000, "Two"), LyricLine(400_000, ""), LyricLine(600_000, "Four"))
    )
    private val long = Lyrics(false, (1..80).map { LyricLine(null, "Plain $it") })
    private val songs = MusicModelsTest.FakeMusic()

    /** The songs are ten minutes long, so every line can be reached. */
    private fun lyricsQueue(vararg ids: String, words: suspend (String) -> ClientResult<Lyrics?>) {
        songs.words = words
        loadKoinModules(module { single { MusicLyricsFinder(songs) } })
        host.append(account, tracks(*ids).map { it.copy(durationTicks = 6_000_000_000) })
        until { host.state.value.queue?.entries?.size == ids.size }
    }

    private fun tvLyrics(onBack: () -> Unit = {}) {
        compose.setContent { TvTheme { TvMusicNow(host, onBack = onBack) } }
        compose.waitForIdle()
        openLyrics()
    }

    private fun openLyrics() {
        compose.onNodeWithTag("music:now:lyrics").performSemanticsAction(SemanticsActions.OnClick)
        settle()
    }

    /** The view reads the song's place on the main looper's clock. */
    private fun settle() {
        compose.waitForIdle()
        ShadowLooper.idleMainLooper(600, java.util.concurrent.TimeUnit.MILLISECONDS)
        compose.waitForIdle()
    }

    private fun lit(index: Int) =
        compose.onNodeWithTag("music:lyrics:$index").fetchSemanticsNode().config.getOrNull(SemanticsProperties.Selected) == true

    private fun key(key: Key) {
        compose.onRoot().performKeyInput { pressKey(key) }
        compose.waitForIdle()
    }

    /** Up from the control to the seek bar, and Up again. */
    private fun upIntoTheWords() {
        compose.onNodeWithTag("music:toggle").requestFocus()
        compose.waitForIdle()
        key(Key.DirectionUp)
        compose.onNodeWithTag("player:seek-bar").assertIsFocused()
        key(Key.DirectionUp)
    }

    private fun opensAndCloses() {
        compose.onNodeWithTag("music:lyrics").assertDoesNotExist()
        openLyrics()
        compose.onNodeWithText("One").assertIsDisplayed()
        compose.onNodeWithText("\u266a").assertExists()
        assertTrue(lit(0) && !lit(1))
        openLyrics()
        compose.onNodeWithTag("music:lyrics").assertDoesNotExist()
        openLyrics()
        compose.onNodeWithText("One").assertIsDisplayed()
        assertEquals(listOf("a"), songs.wordsAsked, "Opening it again asks nothing")
    }

    @Test fun tvLyricsButtonOpensAndClosesTheWords() {
        lyricsQueue("a", "b") { ClientResult.Success(sung) }
        compose.setContent { TvTheme { TvMusicNow(host) {} } }
        opensAndCloses()
        compose.onNodeWithTag("music:next-song").assertDoesNotExist()
    }

    @Config(qualifiers = "w400dp-h800dp-port-xhdpi")
    @Test
    fun touchLyricsButtonOpensAndClosesTheWords() {
        lyricsQueue("a", "b") { ClientResult.Success(sung) }
        compose.setContent { TouchTheme { TouchMusicNow(host, {}) } }
        assertEquals(48.dp, bounds("music:now:lyrics").height)
        opensAndCloses()
        assertTrue(bounds("music:lyrics").bottom <= bounds("music:art").top, "The words end above the cover and title")
    }

    /** Beside the open queue the player has no foot, and the button is at the top instead. */
    @Config(qualifiers = "w1000dp-h800dp-land-hdpi")
    @Test
    fun tabletLyricsKeepClearOfTheQueue() {
        lyricsQueue("a", "b") { ClientResult.Success(sung) }
        compose.setContent { TouchTheme { TouchMusicNow(host, {}) } }
        opensAndCloses()
        assertTrue(bounds("music:lyrics").right <= bounds("music:queue").left)
    }

    @Config(qualifiers = "w800dp-h360dp-land-xhdpi")
    @Test
    fun landscapeLyricsStandBesideTheTitle() {
        lyricsQueue("a", "b") { ClientResult.Success(sung) }
        compose.setContent { TouchTheme { TouchMusicNow(host, {}) } }
        opensAndCloses()
        assertTrue(bounds("music:lyrics").right <= bounds("music:art").left)
        assertTrue(bounds("music:lyrics").bottom <= bounds("music:foot").top)
    }

    /** The new title never stands over the last song's words, even while the server is slow. */
    @Test fun aSongChangeDropsTheOldWords() {
        val slow = CompletableDeferred<ClientResult<Lyrics?>>()
        lyricsQueue("a", "b") { if (it == "a") ClientResult.Success(sung) else slow.await() }
        tvLyrics()
        compose.onNodeWithText("One").assertIsDisplayed()
        host.next()
        until { host.state.value.current?.track?.id == "b" }
        compose.waitForIdle()
        compose.onNodeWithText("One").assertDoesNotExist()
        settle()
        compose.mainClock.advanceTimeBy(500)
        compose.onNodeWithText("Finding the lyrics\u2026").assertIsDisplayed()
        slow.complete(ClientResult.Success(long))
        settle()
        compose.onNodeWithText("Plain 1").assertIsDisplayed()
    }

    @Test fun tvSaysWhenThereAreNoLyrics() {
        lyricsQueue("a") { ClientResult.Success(null) }
        tvLyrics()
        compose.onNodeWithTag("music:lyrics:notice").assertTextEquals("No lyrics for this song.")
        upIntoTheWords()
        compose.onNodeWithTag("player:seek-bar").assertIsFocused()
    }

    @Test fun tvSaysWhenTheLyricsCannotLoadAndAsksAgain() {
        var down = true
        lyricsQueue("a") { if (down) ClientResult.Failure(ClientError(ErrorKind.NETWORK, "down")) else ClientResult.Success(sung) }
        tvLyrics()
        compose.onNodeWithTag("music:lyrics:notice").assertTextEquals("Couldn't load the lyrics.")
        down = false
        openLyrics()
        openLyrics()
        compose.onNodeWithText("One").assertIsDisplayed()
    }

    @Config(qualifiers = "w400dp-h800dp-port-xhdpi")
    @Test
    fun touchLyricsTryAgain() {
        var down = true
        lyricsQueue("a") { if (down) ClientResult.Failure(ClientError(ErrorKind.NETWORK, "down")) else ClientResult.Success(sung) }
        compose.setContent { TouchTheme { TouchMusicNow(host, {}) } }
        openLyrics()
        compose.onNodeWithTag("music:lyrics:notice").assertTextEquals("Couldn't load the lyrics.")
        down = false
        compose.onNodeWithTag("music:lyrics:retry").performClick()
        settle()
        compose.onNodeWithText("One").assertIsDisplayed()
    }

    /** Up from the seek bar is in the words; OK goes to the marked line, and Back is only the way out of them. */
    @Test
    @Config(qualifiers = "w960dp-h540dp-land-xhdpi")
    fun tvRemoteGoesToALineAndBackToTheControls() {
        var left = 0
        lyricsQueue("a", "b") { ClientResult.Success(sung) }
        tvLyrics { left++ }
        upIntoTheWords()
        compose.onNodeWithTag("music:lyrics:words").assertIsFocused()
        key(Key.DirectionDown)
        assertEquals(0L, host.positionMs(), "Moving the mark leaves the song alone")
        key(Key.DirectionCenter)
        until { host.positionMs() == 200_000L }
        settle()
        assertTrue(lit(1) && !lit(0))
        key(Key.Back)
        compose.onNodeWithTag("music:toggle").assertIsFocused()
        assertEquals(0, left, "Back left the words, not the player")
        upIntoTheWords()
        key(Key.DirectionLeft)
        compose.onNodeWithTag("music:toggle").assertIsFocused()
        key(Key.DirectionDown)
        compose.onNodeWithTag("music:queue").assertExists()
        compose.onNodeWithTag("music:lyrics").assertDoesNotExist()
        key(Key.DirectionLeft)
        settle()
        compose.onNodeWithTag("music:lyrics").assertExists()
        key(Key.Back)
        assertEquals(1, left, "From the controls Back leaves the player")
    }

    /** Down from the seek bar used to leave no control lit, and OK then did nothing. */
    @Test
    @Config(qualifiers = "w960dp-h540dp-land-xhdpi")
    fun tvDownFromTheSeekBarLandsOnTheControlLeft() {
        lyricsQueue("a", "b") { ClientResult.Success(sung) }
        tvLyrics()
        upIntoTheWords()
        key(Key.Back)
        key(Key.DirectionUp)
        compose.onNodeWithTag("music:toggle").assertIsNotFocused()
        key(Key.DirectionDown)
        compose.onNodeWithTag("music:toggle").assertIsFocused()
        compose.onNodeWithTag("music:queue").assertDoesNotExist()
    }

    /** A song that ends while the remote is in its words doesn't strand it: the seek bar or a control has it. */
    @Test fun tvSongChangeInTheWordsReturnsTheRemote() {
        lyricsQueue("a", "b") { ClientResult.Success(if (it == "a") sung else null) }
        tvLyrics()
        upIntoTheWords()
        host.next()
        until { host.state.value.current?.track?.id == "b" }
        compose.waitForIdle()
        compose.mainClock.advanceTimeBy(500)
        compose.waitForIdle()
        compose.onNode(isFocused().and(hasTestTag("player:seek-bar").or(hasTestTag("music:toggle")))).assertExists()
    }

    @Test
    @Config(qualifiers = "w960dp-h540dp-land-xhdpi")
    fun tvPlainLyricsScrollAndOkDoesNothing() {
        lyricsQueue("a") { ClientResult.Success(long) }
        tvLyrics()
        upIntoTheWords()
        repeat(8) { key(Key.DirectionDown) }
        compose.onNodeWithText("Plain 1").assertDoesNotExist()
        key(Key.DirectionCenter)
        settle()
        assertEquals(0L, host.positionMs())
        compose.onNodeWithTag("music:lyrics:words").assertIsFocused()
    }

    /** Four lines that all fit give the arrows nothing to do, so the remote stays where it can be seen. */
    @Test fun tvShortPlainLyricsKeepTheRemoteOnTheBar() {
        lyricsQueue("a") { ClientResult.Success(Lyrics(false, long.lines.take(4))) }
        tvLyrics()
        upIntoTheWords()
        compose.onNodeWithTag("player:seek-bar").assertIsFocused()
    }

    @Config(qualifiers = "w400dp-h800dp-port-xhdpi")
    @Test
    fun touchTapOnALineGoesThere() {
        lyricsQueue("a") { ClientResult.Success(sung) }
        compose.setContent { TouchTheme { TouchMusicNow(host, {}) } }
        openLyrics()
        compose.onNodeWithTag("music:lyrics:1").performClick()
        until { host.positionMs() == 200_000L }
        settle()
        assertTrue(lit(1))
    }

    /** The drag holds the list where the finger left it for four seconds, then the sung line comes back. */
    @Config(qualifiers = "w400dp-h800dp-port-xhdpi")
    @Test
    fun touchDragStopsTheFollowingUntilItRests() {
        val many = Lyrics(true, (0..60).map { LyricLine(it * 10_000L, "Line $it") })
        lyricsQueue("a") { ClientResult.Success(many) }
        compose.setContent { TouchTheme { TouchMusicNow(host, {}) } }
        openLyrics()
        compose.mainClock.autoAdvance = false
        compose.onNodeWithTag("music:lyrics").performTouchInput { swipeUp(durationMillis = 100) }
        compose.mainClock.advanceTimeBy(LYRICS_REST_MILLIS - 1_000)
        compose.onNodeWithText("Line 0").assertDoesNotExist()
        compose.mainClock.advanceTimeBy(3_000)
        compose.onNodeWithText("Line 0").assertIsDisplayed()
    }

    /** A song that takes its time to start opens on a pause instead of an all-dim page. */
    @Test fun aLongOpeningIsAPause() {
        val late = Lyrics(true, listOf(LyricLine(30_000, "Late")))
        assertEquals(listOf(LyricLine(0, ""), LyricLine(30_000, "Late")), late.withOpening().lines)
        assertEquals(sung, sung.withOpening())
        assertEquals(long, long.withOpening())
    }
}
