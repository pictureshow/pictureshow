/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package app.pictureshow

import android.content.Context
import android.media.AudioManager
import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.datasource.HttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.analytics.DefaultAnalyticsCollector
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector
import androidx.media3.exoplayer.upstream.DefaultBandwidthMeter
import androidx.media3.test.utils.FakeAudioRenderer
import androidx.media3.test.utils.FakeClock
import app.pictureshow.core.Account
import app.pictureshow.core.AccountStore
import app.pictureshow.core.ClientResult
import app.pictureshow.core.MediaItem
import app.pictureshow.core.Server
import app.pictureshow.core.TextPersistence
import app.pictureshow.core.User
import app.pictureshow.core.playback.MediaSourceInfo
import app.pictureshow.core.playback.PlayDecision
import app.pictureshow.core.playback.PlayMethod
import app.pictureshow.core.playback.PlayOutcome
import app.pictureshow.core.playback.PlaybackPreferences
import app.pictureshow.core.playback.PlaybackProgressInfo
import app.pictureshow.core.playback.PlaybackStopInfo
import app.pictureshow.core.playback.Ticks
import app.pictureshow.core.sync.SyncGroup
import app.pictureshow.core.sync.SyncRequest
import app.pictureshow.core.sync.SyncUtcTime
import app.pictureshow.core.sync.syncUtcTimestamp
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.coroutines.CoroutineContext
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlinx.serialization.json.put
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okio.Buffer
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper
import org.robolectric.shadows.ShadowSystemClock

/**
 * A real ExoPlayer, real files over HTTP and the real store and reducers. The only stand-ins are the audio renderer, which
 * has no speaker to wait for, and the server's negotiation and reports, which are what these tests read.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30], application = android.app.Application::class)
class MusicHostTest {
    @get:Rule(order = -2)
    val timeLimit = PerTestTimeLimit(180)

    private val context: Context get() = RuntimeEnvironment.getApplication()
    private val server = MockWebServer()
    private lateinit var account: Account
    private lateinit var accounts: AccountStore
    private val scopes = mutableListOf<CoroutineScope>()
    private val hosts = mutableListOf<MusicHost>()
    private val log = java.util.Collections.synchronizedList(mutableListOf<String>())
    private val negotiated = java.util.Collections.synchronizedList(mutableListOf<String>())
    private val playerErrors = java.util.Collections.synchronizedList(mutableListOf<String>())
    private val fixtureHttp = java.util.Collections.synchronizedList(mutableListOf<String>())
    private var gone = emptySet<String>()
    private var remote: String? = null
    private var services = 0

    @Volatile private var audioDelayMs = 0L

    private val tokens = java.util.Collections.synchronizedList(mutableListOf<String>())
    private val reportedTo = java.util.Collections.synchronizedList(mutableListOf<String>())
    private val startedAt = java.util.Collections.synchronizedList(mutableListOf<Long?>())
    private var checks = 0
    private var checkFails = false
    private var itemsGate: kotlinx.coroutines.CompletableDeferred<Unit>? = null
    private var checkGate: kotlinx.coroutines.CompletableDeferred<Unit>? = null
    private var negotiateGate: kotlinx.coroutines.CompletableDeferred<Unit>? = null

    /** The server can't be reached: every negotiation fails as a lost connection does. */
    @Volatile private var unreachable = false

    /** Tracks the server agrees to play whose stream then can't be opened, as when the connection drops between the two. */
    private val deadStreams = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()

    /** A local port nothing listens on, so opening it is refused at once, as an unreachable server's is. */
    private val closedPort by lazy { java.net.ServerSocket(0).use { it.localPort } }

    /** Downloaded tracks by media id, and what their listens wrote to the outbox. */
    private val downloaded = java.util.concurrent.ConcurrentHashMap<String, java.io.File>()
    private val outbox = java.util.Collections.synchronizedList(mutableListOf<String>())

    private inner class Local : MusicLocal {
        override fun decision(account: Account, media: String): PlayDecision? = downloaded[media]?.let { file ->
            PlayDecision(
                media,
                MediaSourceInfo(id = media, runTimeTicks = 1_000_000),
                PlayMethod.DirectPlay,
                android.net.Uri.fromFile(file).toString(),
                emptyMap(),
                null
            )
        }

        override fun downloaded(account: Account): Set<String> = downloaded.keys.toSet()

        override val changes get() = downloads

        override fun art(account: Account, media: String): String? =
            savedArt[media]?.takeIf { it.isFile }?.let { android.net.Uri.fromFile(it).toString() }

        override suspend fun report(account: Account, media: String, serial: Long, report: String, ticks: Long, runtimeTicks: Long?) {
            outbox += "$report $media"
        }
    }

    /** Bumped on each finished download, as the download engine's library is. */
    private val downloads = kotlinx.coroutines.flow.MutableStateFlow(0)

    /** Each download's saved artwork, as the engine keeps it beside the file. */
    private val savedArt = java.util.concurrent.ConcurrentHashMap<String, java.io.File>()

    private fun download(vararg ids: String, ms: Int = 100) = ids.forEach { id ->
        downloaded[id] = java.io.File(context.cacheDir, "downloaded-$id.wav").apply { writeBytes(wav(ms)) }
        savedArt[id] = java.io.File(context.cacheDir, "art-$id.jpg").apply { writeBytes(byteArrayOf(1, 2, 3)) }
        downloads.value += 1
    }

    /** Tracks the server streams at three seconds rather than a tenth, so one is still playing while a test acts. */
    private val longStreams = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()

    /** The server answers for the original, then can't be reached for the conversion, or takes its time over it. */
    @Volatile private var conversionUnreachable = false
    private var conversionGate: kotlinx.coroutines.CompletableDeferred<Unit>? = null

    /** Half a second of AMR, and then a frame whose header can't be one. */
    private val halfwaySong by lazy {
        ByteArrayOutputStream().apply {
            write("#!AMR\n".toByteArray())
            val frame = ByteArray(32).also { it[0] = 0x3C }
            repeat(25) { write(frame) }
            repeat(2_000) { write(0xFF) }
        }.toByteArray()
    }

    private inner class Gateway : MusicGateway {
        override suspend fun negotiate(account: Account, media: String, ceiling: Int, converting: Boolean): ClientResult<PlayOutcome> {
            negotiateGate?.await()
            if (converting) conversionGate?.await()
            if (unreachable || (converting && conversionUnreachable)) {
                negotiated += "unreachable $media"
                return ClientResult.Failure(app.pictureshow.core.ClientError(app.pictureshow.core.ErrorKind.NETWORK, "offline"))
            }
            negotiated += if (converting) "$media converted" else media
            tokens += "${account.accessToken}:$media"
            return ClientResult.Success(
                PlayOutcome.Play(
                    PlayDecision(
                        media,
                        MediaSourceInfo(id = media),
                        if (converting) PlayMethod.Transcode else PlayMethod.DirectPlay,
                        when {
                            media in deadStreams -> "http://127.0.0.1:$closedPort/$media.wav"
                            converting -> server.url("/$media.m3u8").toString()
                            else -> server.url("/$media.wav").toString()
                        },
                        emptyMap(),
                        "session-$media"
                    )
                )
            )
        }

        override suspend fun start(account: Account, info: PlaybackProgressInfo) {
            log += "start ${info.itemId}"
            reportedTo += "${account.user.id} start ${info.itemId}"
            startedAt += info.positionTicks?.div(Ticks.PER_MILLISECOND)
        }

        override suspend fun progress(account: Account, info: PlaybackProgressInfo) = Unit

        override suspend fun stopped(account: Account, info: PlaybackStopInfo) {
            log += "stop ${info.itemId}" + if (info.failed) " failed" else ""
            reportedTo += "${account.user.id} stop ${info.itemId}"
        }

        override suspend fun check(account: Account, media: List<String>): ClientResult<List<String>> {
            checkGate?.await()
            checks += 1
            if (checkFails) return ClientResult.Failure(app.pictureshow.core.ClientError(app.pictureshow.core.ErrorKind.NETWORK, "offline"))
            return ClientResult.Success(media.filter { it !in gone })
        }

        override suspend fun items(account: Account, media: List<String>): ClientResult<List<MediaItem>> {
            itemsGate?.await()
            return ClientResult.Success(
                media.map {
                    MediaItem(id = it, name = "Title $it", type = if (it.startsWith("v")) "Movie" else "Audio", runTimeTicks = 1_000_000)
                }
            )
        }
    }

    private class Memory : TextPersistence {
        private var text: String? = null

        override suspend fun read() = text

        override suspend fun write(value: String) {
            text = value
        }
    }

    private var lastPlayer: ExoPlayer? = null
    private val createdPlayers = mutableListOf<ExoPlayer>()
    private var paceNetworkClock = false
    private data class ClockPace(val clock: FakeClock, val originNs: Long, var advancedMs: Long = 0)
    private val pacedClocks = mutableListOf<ClockPace>()
    private val fatalHttpStatuses = java.util.Collections.synchronizedList(mutableListOf<Int>())

    // Real HTTP loaders cannot follow an auto clock racing through future player messages.
    // Only the revocation fixture uses a clock paced by actual elapsed time; retries stay unchanged.
    private fun advanceNetworkClocks(nowNs: Long = System.nanoTime()) {
        pacedClocks.forEach { pace ->
            val targetMs = (nowNs - pace.originNs) / 1_000_000L
            val delta = (targetMs - pace.advancedMs).coerceAtLeast(0)
            if (delta > 0) {
                pace.clock.advanceTime(delta)
                pace.advancedMs += delta
            }
        }
    }

    private fun playerClock(): FakeClock {
        // Loader's native Handler uses Robolectric uptime. Its clock cannot be set backwards to zero.
        val clock = if (paceNetworkClock) FakeClock(android.os.SystemClock.uptimeMillis(), false) else FakeClock(true)
        if (paceNetworkClock) pacedClocks += ClockPace(clock, System.nanoTime())
        return clock
    }

    // TestExoPlayerBuilder's settings, plus Media3's stuck-player watchdogs switched off. Those time out against the
    // player clock, and an auto clock runs through ten "minutes" of buffering in about a real second while a real HTTP
    // read is in flight, so a slow CI runner turned an ordinary load into STUCK_BUFFERING_NO_PROGRESS ("Lost the
    // connection") at random. aSlowServerReplyIsWaitedForNotCalledStuck holds the reply to show it.
    private fun player(context: Context): ExoPlayer {
        val clock = playerClock()
        return ExoPlayer.Builder(context) { handler, _, audio, _, _ ->
            arrayOf(FakeAudioRenderer(clock.createHandler(handler.looper, null), audio))
        }
            .setClock(clock)
            .setAnalyticsCollector(DefaultAnalyticsCollector(clock))
            .setTrackSelector(DefaultTrackSelector(context))
            .setLoadControl(DefaultLoadControl())
            .setBandwidthMeter(DefaultBandwidthMeter.Builder(context).build())
            .setLooper(android.os.Looper.myLooper()!!)
            .setDeviceVolumeControlEnabled(false)
            .setStuckBufferingDetectionTimeoutMs(Int.MAX_VALUE)
            .setStuckPlayingDetectionTimeoutMs(Int.MAX_VALUE)
            .setStuckPlayingNotEndingTimeoutMs(Int.MAX_VALUE)
            .setStuckSuppressedDetectionTimeoutMs(Int.MAX_VALUE)
            .build()
            .also {
                createdPlayers += it
                lastPlayer = it
                it.addListener(object : Player.Listener {
                    override fun onPlayerError(error: PlaybackException) {
                        val causes = generateSequence<Throwable>(error) { cause -> cause.cause }.take(8).toList()
                        val statuses = causes.filterIsInstance<HttpDataSource.InvalidResponseCodeException>().map { cause ->
                            cause.responseCode
                        }
                        fatalHttpStatuses.addAll(statuses)
                        playerErrors +=
                            "code=${error.errorCode} causes=${causes.map { cause -> cause.javaClass.simpleName }} http=$statuses"
                    }
                })
            }
    }

    private var locked = false

    private fun host(store: MusicStore = MusicStore(context)): MusicHost {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        scopes += scope
        return MusicHost(
            context,
            scope,
            accounts,
            store,
            Gateway(),
            preferences = { PlaybackPreferences() },
            remoteAttached = { remote },
            remoteTarget = { null },
            newPlayer = ::player,
            startService = { services += 1 },
            seed = { 42 },
            metered = { false },
            admitted = { !locked },
            local = Local()
        ).also { hosts += it }
    }

    private val convertedPiece by lazy {
        requireNotNull(javaClass.getResourceAsStream("/playback/aac-stereo.ts")).use { it.readBytes() }
    }

    @Before fun open() {
        val audio = wav()
        val long = wav(3_000)
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val response = when {
                    request.path!!.startsWith("/denied") -> MockResponse().setResponseCode(401)
                    // A damaged file the server can still read: it converts it.
                    request.path!!.startsWith("/damaged.m3u8") || request.path!!.startsWith("/halfway.m3u8") ->
                        MockResponse().setBody("#EXTM3U\n#EXT-X-TARGETDURATION:1\n#EXTINF:1.0,\ndamaged.ts\n#EXT-X-ENDLIST\n")
                    request.path!!.startsWith("/damaged.ts") -> MockResponse().setBody(Buffer().write(convertedPiece))
                    request.path!!.startsWith("/halfway") -> MockResponse().setBody(Buffer().write(halfwaySong))
                    request.path!!.startsWith("/broken") || request.path!!.startsWith("/damaged") ->
                        MockResponse().setBody("this is not audio at all, not even close".repeat(40))
                    request.path!!.removePrefix("/").substringBefore(".wav") in longStreams ->
                        MockResponse().setHeader("Content-Type", "audio/wav").setBody(Buffer().write(long))
                    else ->
                        MockResponse()
                            .setHeader("Content-Type", "audio/wav")
                            .setBody(Buffer().write(audio))
                            .setHeadersDelay(audioDelayMs, java.util.concurrent.TimeUnit.MILLISECONDS)
                }
                val status = response.status.split(' ').getOrNull(1)?.toIntOrNull()
                fixtureHttp += "${request.method} ${request.path?.substringBefore('?')?.take(120)} status=$status"
                return response
            }
        }
        server.start()
        account = Account(Server("s", "Test", server.url("/").toString(), "12"), User("v", "Viewer"), "token")
        accounts = AccountStore(Memory())
        runBlocking { accounts.remember(account) }
    }

    @After fun close() {
        scopes.forEach { it.cancel() }
        // Cancelling a host's jobs does not release its native player. An old auto clock can
        // otherwise keep advancing Robolectric uptime while the next test uses a manual clock.
        createdPlayers.forEach {
            assertEquals(it.applicationLooper, android.os.Looper.myLooper(), "Release the fixture player on its application looper")
            it.release()
        }
        ShadowLooper.idleMainLooper()
        hosts.forEach { pump(200) }
        server.shutdown()
        java.io.File(context.filesDir, "music").deleteRecursively()
        downloaded.values.forEach { it.delete() }
        savedArt.values.forEach { it.delete() }
    }

    private fun wav(ms: Int = 100): ByteArray {
        val samples = ByteArray(ms * 882 / 10)
        val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".toByteArray())
            putInt(36 + samples.size)
            put("WAVEfmt ".toByteArray())
            putInt(16)
            putShort(1)
            putShort(1)
            putInt(44_100)
            putInt(88_200)
            putShort(2)
            putShort(16)
            put("data".toByteArray())
            putInt(samples.size)
        }
        return ByteArrayOutputStream().apply {
            write(header.array())
            write(samples)
        }.toByteArray()
    }

    private fun pump(ms: Long) {
        val end = System.currentTimeMillis() + ms
        while (System.currentTimeMillis() < end) {
            advanceNetworkClocks()
            ShadowLooper.idleMainLooper()
            Thread.sleep(5)
        }
    }

    private fun until(what: String, check: () -> Boolean) {
        val end = System.currentTimeMillis() + 20_000
        while (!check()) {
            assertTrue(
                System.currentTimeMillis() < end,
                "Waited for: $what. Log: $log. Ui: ${hosts.lastOrNull()?.state?.value?.let {
                    it.message to it.queue?.order
                }}. Player: ${lastPlayer?.let { listOf(it.playbackState, it.playWhenReady, it.currentMediaItem?.mediaId) }}. " +
                    "Outbox: $outbox. Negotiated: $negotiated. " +
                    "Clocks: fakeMs=${pacedClocks.map { it.clock.elapsedRealtime() }} " +
                    "androidUptimeMs=${android.os.SystemClock.uptimeMillis()} " +
                    "pacedMs=${pacedClocks.map { it.advancedMs }}. " +
                    "Errors: ${synchronized(playerErrors) { playerErrors.takeLast(8) }}. " +
                    "HTTP counts: ${synchronized(fixtureHttp) { fixtureHttp.groupingBy { it }.eachCount() }}"
            )
            advanceNetworkClocks()
            ShadowLooper.idleMainLooper()
            Thread.sleep(5)
        }
        ShadowLooper.idleMainLooper()
    }

    private fun tracks(vararg ids: String) = ids.map {
        MusicTrack(it, "Title $it", durationTicks = 1_000_000, artistId = "singer", albumArtistId = "band")
    }

    private fun album(vararg ids: String, start: Int? = null, context: String = "album", shuffle: Boolean = false) =
        MusicPlay(account.key, tracks(*ids), start, context, "Album", shuffle)

    private fun ready(host: MusicHost) = until("the host to know the account") { host.state.value.account != null }

    @Test fun anAlbumPlaysThroughWithOneViewingPerTrackAndStopsAtItsEnd() {
        val music = host()
        ready(music)
        music.request(album("a", "b", "c"))
        until("the album to end") { log.size >= 6 && !music.state.value.outputActive }
        assertEquals(listOf("start a", "stop a", "start b", "stop b", "start c", "stop c"), log)
        assertEquals(1, services)
        assertTrue(music.state.value.queue!!.paused)
    }

    @Test fun slowQueueWritesDoNotRewindAnAlbumThatAlreadyPlayedThrough() {
        val pending = ArrayDeque<Runnable>()
        val writes = object : CoroutineDispatcher() {
            override fun dispatch(context: CoroutineContext, block: Runnable) {
                pending.addLast(block)
            }
        }
        val music = host(MusicStore(context, writes))
        music.request(album("a", "b", "c"))
        // Allow binding and play-now to persist, then hold the save for a -> b until c has ended.
        until("the album to load") {
            if (negotiated.isEmpty()) pending.removeFirstOrNull()?.run()
            negotiated.size == 3
        }
        until("the player to finish ahead of the queue") { lastPlayer?.playbackState == Player.STATE_ENDED }
        assertEquals(listOf("start a", "stop a", "start b", "stop b", "start c"), log)
        val transitions = mutableListOf<String>()
        lastPlayer!!.addListener(object : Player.Listener {
            override fun onMediaItemTransition(mediaItem: androidx.media3.common.MediaItem?, reason: Int) {
                mediaItem?.let { transitions += it.mediaId }
            }
        })
        // Acknowledge both transitions together, but hold the terminal save. Playback should stay ended.
        val last = lastPlayer!!.currentMediaItem!!.mediaId
        until("the queue to reach c") {
            while (music.state.value.queue?.current != last && pending.isNotEmpty()) pending.removeFirst().run()
            music.state.value.queue?.current == last
        }
        until("the player to be at rest") { lastPlayer?.playbackState == Player.STATE_ENDED }
        until("the queue to stop") {
            pending.removeFirstOrNull()?.run()
            !music.state.value.outputActive
        }
        assertEquals(listOf("start a", "stop a", "start b", "stop b", "start c", "stop c"), log)
        assertTrue(transitions.isEmpty(), "Reopened entries after the album ended: $transitions")
    }

    @Test fun aSelectedTrackStartsThereAndKeepsItsAlbum() {
        val music = host()
        ready(music)
        music.request(album("a", "b", "c", start = 1))
        until("the second track to play") { "start b" in log }
        assertFalse("start a" in log)
        assertEquals(3, music.state.value.queue!!.entries.size)
    }

    @Test fun theSameSongTwiceIsTwoViewings() {
        val music = host()
        ready(music)
        music.request(album("a", "a"))
        until("both to play") { log.size >= 4 }
        assertEquals(listOf("start a", "stop a", "start a", "stop a"), log)
    }

    @Test fun repeatOneIsANewViewingEachTime() {
        val music = host()
        ready(music)
        music.setRepeat("one")
        music.request(album("a", "b"))
        until("it to come round twice") { log.count { it == "start a" } >= 2 }
        assertFalse("start b" in log)
        music.stop()
        until("the stop") { !music.state.value.outputActive }
    }

    @Test fun aRelockStopsTheMusicAndNoControlStartsItUntilUnlocked() {
        val music = host()
        ready(music)
        music.setRepeat("one")
        music.request(album("a", "b"))
        until("it to play") { "start a" in log && music.state.value.outputActive }
        // Locked again after five minutes away: the sound, notification and session end; the queue stays.
        locked = true
        music.lockOut()
        until("the stop") { !music.state.value.outputActive }
        assertEquals(listOf("a", "b"), music.state.value.queue!!.entries.map { it.media })
        // Play from the notification, a headset button or Assistant all come here, and are refused behind the lock.
        val starts = log.count { it.startsWith("start") }
        music.play()
        repeat(50) {
            ShadowLooper.idleMainLooper()
            Thread.sleep(10)
        }
        assertFalse(music.state.value.outputActive)
        assertEquals(starts, log.count { it.startsWith("start") })
        // Unlocked: Play works again.
        locked = false
        music.play()
        until("it to play again") { music.state.value.outputActive }
        music.stop()
        until("the stop") { !music.state.value.outputActive }
    }

    @Test fun anotherAlbumPlaysAtOnceWhenNothingWasPutInByHand() {
        val music = host()
        ready(music)
        music.request(album("a", "b"))
        until("the queue") { music.state.value.queue?.entries?.size == 2 }
        music.request(album("x", context = "other"))
        until("the other album") { music.state.value.queue?.entries?.map { it.media } == listOf("x") }
        assertEquals(null, music.state.value.prompt)
    }

    @Test fun anotherAlbumAsksWhenAnAddedSongWaitsAndCancelLeavesTheQueue() {
        val music = host()
        ready(music)
        music.request(album("a", "b"))
        until("the queue") { music.state.value.queue?.entries?.size == 2 }
        music.append(account, tracks("c"))
        until("the added song") { music.state.value.queue?.entries?.size == 3 }
        music.request(album("x", context = "other"))
        until("the question") { music.state.value.prompt?.kind == "replace" }
        val before = music.state.value.queue!!.order
        music.dismissPrompt()
        until("the answer") { music.state.value.prompt == null }
        assertEquals(before, music.state.value.queue!!.order)
        assertFalse("x" in negotiated)
    }

    @Test fun anAttachedRemoteIsNeverOverwrittenSilently() {
        remote = "Living room"
        val music = host()
        ready(music)
        music.request(album("a"))
        until("the question") { music.state.value.prompt != null }
        assertEquals("destination", music.state.value.prompt!!.kind)
        assertEquals("Living room", music.state.value.prompt!!.destination)
        assertTrue(negotiated.isEmpty(), "Nothing plays here until the listener says so")
    }

    @Test fun aRestoredQueueIsPausedSilentAndLeavesOutWhatsGone() {
        val first = host()
        ready(first)
        // The fixture is a tenth of a second long, so repeat holds the player on this row until Stop.
        first.setRepeat("one")
        first.request(album("a", "b", "c", start = 1))
        until("the second track") { "start b" in log }
        first.stop()
        until("the stop") { !first.state.value.outputActive }
        scopes.first().cancel()
        log.clear()
        negotiated.clear()
        gone = setOf("c")
        val second = host()
        until("the restore") { second.state.value.current != null }
        pump(100)
        val restored = second.state.value
        assertEquals("Title b", restored.current!!.track.title)
        assertEquals(
            "singer" to "band",
            restored.current!!.track.let {
                it.artistId to it.albumArtistId
            },
            "The song still knows its artist"
        )
        assertEquals(2, restored.queue!!.entries.size)
        assertTrue(restored.queue!!.paused)
        assertFalse(restored.outputActive)
        assertTrue(log.isEmpty(), "A restore tells the server nothing: $log")
        assertTrue(negotiated.isEmpty(), "A restore opens nothing: $negotiated")
        assertEquals("1 saved track is no longer available.", restored.message)
        second.play()
        until("the first Play") { "start b" in log }
    }

    /**
     * The fixture's own guard: a reply that takes a real second must not read as a stuck player. Under the auto clock
     * Media3's ten-minute stuck-buffering watchdog fired inside that second, which is how
     * aRestoredQueueIsPausedSilentAndLeavesOutWhatsGone flaked on slow runners ("Lost the connection").
     */
    @Test fun aSlowServerReplyIsWaitedForNotCalledStuck() {
        val music = host()
        ready(music)
        audioDelayMs = 1_500
        music.request(album("a"))
        until("the slow first track") { "start a" in log }
        assertTrue(playerErrors.isEmpty(), "A slow reply is not a player error: $playerErrors")
    }

    @Test fun signingOutEndsTheAudioAndForgetsTheQueue() {
        val music = host()
        ready(music)
        music.setRepeat("all")
        music.request(album("a", "b"))
        until("playing") { "start a" in log }
        runBlocking { accounts.removeAccount(account.key) }
        until("the sign-out") { music.state.value.account == null }
        assertFalse(music.state.value.outputActive)
        assertNull(music.state.value.current)
        assertNull(runBlocking { MusicStore(context).load(account) })
    }

    /** AUTH-10: Sign out keeps the card but none of the viewer's private state, so their saved queue goes too. */
    @Test fun signingOutKeepingTheCardEndsTheAudioAndForgetsTheQueue() {
        val music = host()
        ready(music)
        music.request(album("a", "b"))
        until("playing") { "start a" in log }
        runBlocking { accounts.signOutKeepingAccount(account.key) }
        until("the sign-out") { music.state.value.account == null }
        assertFalse(music.state.value.outputActive)
        assertNull(runBlocking { MusicStore(context).load(account) })
        assertTrue(accounts.snapshots.value.accounts.any { it.key == account.key && it.signedOut })
    }

    /** Signing another viewer out (their card kept) still deletes their saved queue, and leaves the current one's. */
    @Test fun signingOutAnotherViewerKeepingTheCardDeletesTheirSavedQueue() {
        val music = host()
        ready(music)
        music.append(account, tracks("a"))
        until("the saved queue") { music.state.value.queue?.entries?.size == 1 }
        switchTo(other, music)
        music.append(other, tracks("x"))
        until("the other queue") { music.state.value.queue?.entries?.size == 1 }
        runBlocking { accounts.signOutKeepingAccount(account.key) }
        until("the signed-out viewer's queue gone") { runBlocking { MusicStore(context).load(account) } == null }
        assertNotNull(runBlocking { MusicStore(context).load(other) })
    }

    /** MUS-05: the sound lost to another app while paused is no news; answering it used to pause again without end. */
    @Test fun anotherAppTakingTheSoundWhilePausedLeavesPlayWorking() {
        paceNetworkClock = true
        longStreams += "a"
        val music = host()
        ready(music)
        music.request(album("a"))
        until("the track to play") { music.state.value.isPlaying }
        // The app's own player holds the audio focus; the fixture's doesn't until told to.
        val audio = org.robolectric.Shadows.shadowOf(context.getSystemService(android.media.AudioManager::class.java))
        lastPlayer!!.setAudioAttributes(androidx.media3.common.AudioAttributes.DEFAULT, true)
        until("the player to ask for the sound") { audio.lastAudioFocusRequest != null }
        music.pause()
        until("the pause") { !music.state.value.isPlaying && music.state.value.queue!!.paused }
        var changes = 0
        lastPlayer!!.addListener(object : Player.Listener {
            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                changes += 1
            }
        })
        val before = music.state.value.queue!!.revision
        audio.lastAudioFocusRequest.listener.onAudioFocusChange(android.media.AudioManager.AUDIOFOCUS_LOSS)
        pump(600)
        assertTrue(changes <= 2, "Pausing a paused player answered itself $changes times")
        assertEquals(before, music.state.value.queue!!.revision)
        music.play()
        until("Play to work again") { music.state.value.isPlaying }
    }

    @Test fun aVideoStopsTheAudioOnceAndKeepsTheQueue() {
        val music = host()
        ready(music)
        music.setRepeat("all")
        music.request(album("a", "b"))
        until("playing") { "start a" in log }
        music.beforeVideo()
        music.beforeVideo()
        until("the stop") { !music.state.value.outputActive }
        pump(100)
        assertEquals(log.count { it.startsWith("start") }, log.count { it.startsWith("stop") })
        assertEquals(2, music.state.value.queue!!.entries.size)
        assertNotNull(runBlocking { MusicStore(context).load(account) })
    }

    @Test fun aFileThatWontPlayIsSkippedAndSaidOutLoud() {
        val music = host()
        ready(music)
        music.request(album("broken", "b"))
        until("the next track") { "start b" in log }
        assertEquals("b", music.state.value.current!!.track.id)
        assertEquals(1, negotiated.count { it == "broken converted" }, "Asked for once as the server converts it")
    }

    /** MUS-06: also behind a song that played, where the player had this one open already. */
    @Test fun aFileThatWontPlayIsPlayedAsTheServerConvertsItAndSaysSo() {
        val music = host()
        ready(music)
        val said = java.util.Collections.synchronizedSet(linkedSetOf<Pair<String?, String?>>())
        scopes.last().launch { music.state.collect { said += it.current?.track?.id to it.output?.reason } }
        music.request(album("a", "damaged", "b"))
        until("the album to end") { log.size >= 6 && !music.state.value.outputActive }
        assertEquals(listOf("start a", "stop a", "start damaged", "stop damaged", "start b", "stop b"), log)
        assertTrue("damaged" to "The original file didn't open, so the server converts it." in said, said.toString())
    }

    /** MUS-06: "press Play to try again" tries this song again; an empty player must not read as the song's end. */
    @Test fun playTriesTheSameSongAgainAfterTheConversionCouldntBeAskedFor() {
        conversionUnreachable = true
        val music = host()
        ready(music)
        music.request(album("damaged", "b"))
        until("the pause that says why") { music.state.value.message != null && music.state.value.queue?.paused == true }
        conversionUnreachable = false
        // The answer takes a moment, as it does over a network: meanwhile the player holds nothing.
        conversionGate = kotlinx.coroutines.CompletableDeferred()
        music.play()
        pump(300)
        assertEquals("damaged", music.state.value.current!!.track.id)
        conversionGate!!.complete(Unit)
        until("the album to end") { log.size >= 4 && !music.state.value.outputActive }
        assertEquals(listOf("start damaged", "stop damaged", "start b", "stop b"), log)
    }

    /** MUS-06: a song that breaks part-way goes on converted from there, as one listen. */
    @Test fun aSongThatBreaksPartWayIsOneListenAndGoesOnFromThere() {
        val music = host()
        ready(music)
        music.request(album("halfway", "b"))
        until("the album to end") { log.size >= 4 && !music.state.value.outputActive }
        assertEquals(1, negotiated.count { it == "halfway converted" })
        assertEquals(listOf("start halfway", "stop halfway", "start b", "stop b"), log)
    }

    @Test fun stopWhileTheConversionIsAskedForKeepsThePlace() {
        conversionGate = kotlinx.coroutines.CompletableDeferred()
        val music = host()
        ready(music)
        music.request(album("halfway", "b"))
        until("the song to break") { playerErrors.isNotEmpty() && lastPlayer?.mediaItemCount == 0 }
        music.stop()
        until("the stop") { !music.state.value.outputActive }
        assertEquals(listOf("start halfway", "stop halfway"), log)
        assertEquals("halfway", music.state.value.current!!.track.id)
        assertTrue(music.state.value.queue!!.positionTicks > 0, "The place is gone")
        until("the place on disk") { runBlocking { MusicStore(context).load(account) }!!.queue.positionTicks > 0 }
    }

    /** MUS-10: with no server at all, a downloaded album plays through from the device and its listens wait in the outbox. */
    @Test fun aDownloadedAlbumPlaysThroughWithNoServer() {
        unreachable = true
        download("a", "b")
        val music = host()
        ready(music)
        music.request(album("a", "b"))
        until("the album to end") { outbox.count { it.startsWith("stopped") } >= 2 && !music.state.value.outputActive }
        assertEquals(listOf("start a", "stopped a", "start b", "stopped b"), outbox.filter { !it.startsWith("progress") })
        assertTrue(negotiated.isEmpty(), "A downloaded track asks the server nothing: $negotiated")
        assertTrue(log.isEmpty(), "Nothing is reported live: $log")
        assertNull(music.state.value.message)
    }

    /** MUS-10: pausing for a server out of reach doesn't ask it again and again; Play does. */
    @Test fun aServerOutOfReachIsAskedOnceMoreAfterThePauseThenLeftAlone() {
        unreachable = true
        val music = host()
        ready(music)
        music.request(album("a", "b"))
        until("the pause that says why") { music.state.value.message != null && music.state.value.queue?.paused == true }
        val settled = System.currentTimeMillis() + 700
        until("a moment to pass") { System.currentTimeMillis() > settled }
        assertTrue(negotiated.size <= 2, "Asked ${negotiated.size} times")
        val asked = negotiated.size
        unreachable = false
        music.play()
        until("Play to ask again") { negotiated.size > asked && music.state.value.queue?.paused == false }
    }

    /** MUS-10: an online-only track in a downloaded queue is skipped once with the reason, and the downloaded one after it plays. */
    @Test fun anOnlineOnlyTrackWithNoServerIsSkippedOnceAndSaysWhy() {
        unreachable = true
        download("a", "c")
        val music = host()
        ready(music)
        music.request(album("a", "b", "c"))
        until("the downloaded track after it") { "start c" in outbox }
        assertTrue("start b" !in outbox)
        assertEquals("Skipped Title b: it isn't downloaded, and the server can't be reached.", music.state.value.message)
        assertTrue(negotiated.none { it == "a" || it == "c" || it == "unreachable a" || it == "unreachable c" })
    }

    /**
     * MUS-10, found on the phone: the server answered for the online-only track but its stream couldn't be opened. In a queue with
     * downloads that is the same offline rule (skip once, say why), not a bare "Lost the connection" pause on it.
     */
    @Test fun anOnlineOnlyTrackWhoseStreamCantOpenIsSkippedOnceAndSaysWhy() {
        // A refused connection is retried on the player's clock; pace it by real time as the revocation fixture does.
        paceNetworkClock = true
        deadStreams += "b"
        // b leads: the fixture's tracks are a tenth of a second, so a short track before it would wait on b's buffer instead.
        download("c")
        val music = host()
        ready(music)
        music.request(album("b", "c"))
        until("the downloaded track after it") { "start c" in outbox }
        assertEquals(
            "Skipped Title b: it isn't downloaded, and the server can't be reached.",
            music.state.value.message,
            "${synchronized(playerErrors) { playerErrors.toList() }}"
        )
        assertTrue(music.state.value.queue!!.paused.not())
    }

    /**
     * Carrying on a paused song starts an empty player and fills it once the server answers. Until then the saved
     * position is the truth: the player read 0:00 for that wait, and a Cast hand-off in it would start the song over.
     */
    @Test fun carryingOnAPausedSongKeepsItsPositionWhileTheServerAnswers() {
        val first = host()
        ready(first)
        first.setRepeat("one")
        first.request(album("a", "b"))
        until("the first track") { "start a" in log }
        first.stop()
        until("the stop") { !first.state.value.outputActive }
        scopes.first().cancel()
        val second = host()
        until("the restore") { second.state.value.current != null }
        ready(second)
        second.seekTo(60)
        until("the saved position") { second.positionMs() == 60L }
        val held = kotlinx.coroutines.CompletableDeferred<Unit>().also { negotiateGate = it }
        second.play()
        until("the player") { second.state.value.outputActive }
        pump(100)
        assertEquals(60L, second.positionMs(), "The empty player isn't where the song is")
        held.complete(Unit)
    }

    /** A seek made while a paused song carried on is still waiting for the server is where the song then starts. */
    @Test fun aSeekWhileThePausedSongIsStillLoadingIsWhereItStarts() {
        val first = host()
        ready(first)
        first.setRepeat("one")
        first.request(album("a", "b"))
        until("the first track") { "start a" in log }
        first.stop()
        until("the stop") { !first.state.value.outputActive }
        scopes.first().cancel()
        val second = host()
        until("the restore") { second.state.value.current != null }
        ready(second)
        second.seekTo(60)
        until("the saved position") { second.positionMs() == 60L }
        val held = kotlinx.coroutines.CompletableDeferred<Unit>().also { negotiateGate = it }
        second.play()
        until("the player") { second.state.value.outputActive }
        pump(100)
        startedAt.clear()
        second.seekTo(80)
        until("the seek is kept") { second.positionMs() == 80L }
        held.complete(Unit)
        until("the song starts again") { startedAt.isNotEmpty() }
        val at = startedAt.first() ?: 0
        assertTrue(at >= 80L, "The song started at $at ms, not where the viewer moved it")
    }

    /** The seek bar and the lyrics of the song picked opened where the song before it was, until the server answered. */
    @Test fun aSongJustPickedIsAtItsStartWhileTheServerAnswers() {
        paceNetworkClock = true
        longStreams += listOf("a", "b", "c", "d", "e")
        val music = host()
        ready(music)
        music.request(album("a", "b", "c", "d", "e"))
        until("the first track to be under way") { music.state.value.isPlaying && music.positionMs() > 150 }
        val held = kotlinx.coroutines.CompletableDeferred<Unit>().also { negotiateGate = it }
        music.jump(music.state.value.queue!!.entries.last().id)
        until("the last track") { music.state.value.current?.track?.id == "e" }
        assertTrue(lastPlayer!!.currentPosition > 150, "The player still holds the first track")
        assertEquals(0L, music.positionMs())
        held.complete(Unit)
        until("the last track to play") { music.state.value.isPlaying && "start e" in log }
    }

    /** MUS-10: a paused queue isn't moved by a failure the viewer didn't start; it stays on the track and says why. */
    @Test fun aPausedQueueStaysOnAnOnlineOnlyTrackItCantReach() {
        unreachable = true
        download("c")
        val held = kotlinx.coroutines.CompletableDeferred<Unit>().also { negotiateGate = it }
        val music = host()
        ready(music)
        music.request(album("b", "c"))
        music.pause()
        until("the committed pause") { music.state.value.queue?.paused == true }
        held.complete(Unit)
        until("the failed request") { music.state.value.message != null }
        assertEquals("Can't reach the server. Your queue is saved: press Play to try again.", music.state.value.message)
        assertTrue(music.state.value.queue!!.paused)
        assertEquals("b", music.state.value.queue!!.let { q -> q.entries.first { it.id == q.current }.media })
    }

    /** MUS-10: with nothing downloaded after it, the queue stops on the track and says so instead of hunting. */
    @Test fun anOnlineOnlyTrackWithNothingDownloadedAfterItStopsAndSaysWhy() {
        unreachable = true
        download("a")
        val music = host()
        ready(music)
        music.request(album("a", "b"))
        until("the stop on b") { music.state.value.message != null }
        assertEquals(
            "Title b isn't downloaded, and the server can't be reached. Nothing after it is downloaded.",
            music.state.value.message
        )
        assertTrue(music.state.value.queue!!.paused)
        assertEquals("b", music.state.value.queue!!.let { q -> q.entries.first { it.id == q.current }.media })
    }

    /** Where each track the output reached was opened from: "file" or "http", by media id. */
    private fun heardFrom(player: ExoPlayer): MutableList<String> {
        val opened = java.util.Collections.synchronizedList(mutableListOf<String>())
        player.addListener(object : Player.Listener {
            override fun onMediaItemTransition(mediaItem: androidx.media3.common.MediaItem?, reason: Int) {
                mediaItem?.localConfiguration?.uri?.let { opened += "${it.scheme} ${it.lastPathSegment}" }
            }
        })
        return opened
    }

    /**
     * MUS-10: a track that finishes downloading after it was prepared as a stream plays from the device when the queue reaches
     * it, with no queue rebuild and no further server call for it.
     */
    @Test fun aTrackDownloadedWhileTheOneBeforeItPlaysIsHeardFromTheDevice() {
        // Played at real speed, so the first track is still playing when the second's download lands.
        paceNetworkClock = true
        download("a", ms = 3_000)
        val music = host()
        ready(music)
        music.request(album("a", "b"))
        until("a playing and b prepared as a stream") { "start a" in outbox && "b" in negotiated }
        val opened = heardFrom(lastPlayer!!)
        download("b")
        until("b to start") { outbox.any { it == "start b" } || log.any { it == "start b" } }
        assertEquals(listOf("start b"), outbox.filter { it == "start b" }, "b was heard from the stream: $log, $opened")
        assertTrue("start b" !in log, "b reported to the server as a stream: $log")
        assertEquals(listOf("file downloaded-b.wav"), opened.filter { it.endsWith("b.wav") }, "$opened")
        assertEquals(1, negotiated.count { it == "b" }, "Only the one ask from before the download: $negotiated")
        assertEquals(listOf("a", "b"), music.state.value.queue!!.entries.map { it.media }, "The queue was not rebuilt")
    }

    /** MUS-10: a download finishing for the track being heard never swaps it mid-track; it keeps its stream to the end. */
    @Test fun aPlayingTrackIsNotSwappedWhenItsOwnDownloadFinishes() {
        paceNetworkClock = true
        longStreams += "a"
        val music = host()
        ready(music)
        music.request(album("a"))
        until("a playing from the server") { "start a" in log && lastPlayer?.isPlaying == true }
        val player = lastPlayer!!
        val playing = player.currentMediaItem
        val idle = java.util.concurrent.atomic.AtomicInteger()
        val opened = heardFrom(player)
        player.addListener(object : Player.Listener {
            override fun onPlaybackStateChanged(state: Int) {
                if (state == Player.STATE_IDLE) idle.incrementAndGet()
            }
        })
        download("a")
        pump(500)
        assertTrue(playing === player.currentMediaItem, "The playing track was swapped: $opened")
        assertEquals(0, idle.get(), "The playing track was stopped")
        assertTrue(opened.isEmpty(), "Nothing else was opened: $opened")
        until("a to end") { "stop a" in log }
        assertTrue(outbox.none { it.endsWith(" a") }, "Its listen stayed with the server: $outbox")
    }

    /**
     * MUS-10: a downloaded track queued from the library, not from Downloads, still shows its saved art, on the screens and in
     * the media session, and one whose download lands while queued picks it up. What isn't downloaded keeps the server's art.
     */
    @Test fun aDownloadedTrackShowsItsSavedArtWhereverItWasQueuedFrom() {
        paceNetworkClock = true
        download("a", ms = 3_000)
        val music = host()
        ready(music)
        val serverArt = { id: String -> "http://server/Items/$id/Images/Primary" }
        val queued = listOf("a", "b").map { MusicTrack(it, "Title $it", artUrl = serverArt(it)) }
        music.request(MusicPlay(account.key, queued, null, "album", "Album", false))
        until("a playing from the device") { "start a" in outbox && lastPlayer?.isPlaying == true }
        val fileArt = { id: String -> android.net.Uri.fromFile(savedArt.getValue(id)).toString() }
        assertEquals(fileArt("a"), music.state.value.tracks.getValue("a").artUrl)
        assertEquals(serverArt("b"), music.state.value.tracks.getValue("b").artUrl)
        assertEquals(fileArt("a"), lastPlayer!!.currentMediaItem!!.mediaMetadata.artworkUri.toString(), "The media session's art")
        download("b")
        until("b's saved art") { music.state.value.tracks.getValue("b").artUrl == fileArt("b") }
        val saved = runBlocking { MusicStore(context).load(account) }
        assertEquals(serverArt("a"), saved?.tracks?.first { it.id == "a" }?.artUrl, "The saved queue keeps the server's art")
        music.stop()
        until("the stop") { !music.state.value.outputActive }
    }

    /** MUS-10: a new token never stops or reopens a downloaded track that is playing; the file doesn't use it. */
    @Test fun aNewTokenLeavesAPlayingDownloadedTrackAlone() {
        download("a")
        val music = host()
        ready(music)
        // Repeat one keeps the same track in the output for as long as the test needs it there.
        music.setRepeat("one")
        music.request(album("a"))
        until("a to play from the device") { "start a" in outbox && music.state.value.outputActive }
        val player = lastPlayer!!
        val playing = player.currentMediaItem
        val idle = java.util.concurrent.atomic.AtomicInteger()
        player.addListener(object : Player.Listener {
            override fun onPlaybackStateChanged(state: Int) {
                if (state == Player.STATE_IDLE) idle.incrementAndGet()
            }
        })
        runBlocking { accounts.remember(account.copy(accessToken = "fresh")) }
        until("the host to hold the new token") { music.state.value.account?.accessToken == "fresh" }
        pump(500)
        assertEquals(0, idle.get(), "The downloaded track was stopped")
        assertTrue(playing === player.currentMediaItem, "The downloaded track was reopened")
        assertTrue(negotiated.isEmpty(), "$negotiated")
        music.stop()
        until("the stop") { !music.state.value.outputActive }
    }

    @Test fun theNetworkClockPreservesExistingAndroidUptimeAndPacesBothRetryAndPlayerTime() {
        paceNetworkClock = true
        ShadowSystemClock.advanceBy(java.time.Duration.ofMinutes(1))
        val base = android.os.SystemClock.uptimeMillis()
        val clock = playerClock()
        assertTrue(base >= 60_000)
        assertEquals(base, clock.elapsedRealtime())
        assertEquals(base, android.os.SystemClock.uptimeMillis())
        val origin = pacedClocks.single().originNs
        advanceNetworkClocks(origin + 1_500_999_999L)
        assertEquals(base + 1_500, clock.elapsedRealtime())
        assertEquals(base + 1_500, android.os.SystemClock.uptimeMillis())
        advanceNetworkClocks(origin + 1_501_000_000L)
        assertEquals(base + 1_501, clock.elapsedRealtime())
        assertEquals(base + 1_501, android.os.SystemClock.uptimeMillis())
    }

    /** As with video: the account is marked expired, so a sign-in replaces its token, and the same viewer's queue waits. */
    @Test fun aRevokedTokenEndsTheAudioAndMarksTheAccountExpired() {
        paceNetworkClock = true
        val music = host()
        ready(music)
        music.request(album("denied", "b"))
        until("the end") { music.state.value.message?.contains("sign in again") == true }
        assertTrue(401 in fatalHttpStatuses, "The real fatal HTTP 401 must reach the player")
        assertFalse(music.state.value.outputActive)
        until("the account marked expired") { accounts.snapshots.value.currentAccount?.expired == true }
        assertEquals(account.key, accounts.snapshots.value.currentKey)
        assertEquals(listOf("denied", "b"), music.state.value.queue!!.entries.map { it.media })
        assertTrue(music.state.value.queue!!.paused)
        assertEquals(listOf("denied", "b"), runBlocking { MusicStore(context).load(account) }!!.queue.entries.map { it.media })
    }

    /** The same viewer signing in again, or a device upgrade, gives a new token: nothing opened with the old one is reused. */
    @Test fun aNewTokenForTheSameViewerReopensWhatWasPrepared() {
        val music = host()
        ready(music)
        music.setRepeat("all")
        music.request(album("a", "b"))
        until("both prepared with the first token") { "token:a" in tokens && "token:b" in tokens }
        runBlocking { accounts.remember(account.copy(accessToken = "fresh")) }
        until("both opened again with the new token") { "fresh:a" in tokens && "fresh:b" in tokens }
        assertEquals(listOf("a", "b"), music.state.value.queue!!.entries.map { it.media })
        assertTrue(music.state.value.outputActive)
    }

    @Test fun addingAheadDoesntTouchWhatsPlaying() {
        val music = host()
        ready(music)
        music.setRepeat("one")
        music.request(album("a"))
        until("playing") { "start a" in log }
        val heard = log.count { it == "start a" }
        music.append(account, tracks("z"))
        until("the row") { music.state.value.queue!!.entries.size == 2 }
        assertEquals("a", music.state.value.current!!.track.id)
        assertTrue(log.count { it == "start a" } >= heard)
        assertFalse("start z" in log)
        music.stop()
        until("the stop") { !music.state.value.outputActive }
    }

    @Test fun anAddThatCouldntBeSavedSaysSoAndCanBeRetried() {
        val blocked = java.io.File(context.filesDir, "music")
        blocked.parentFile!!.mkdirs()
        blocked.writeText("a file where the folder should be")
        val music = host()
        ready(music)
        music.append(account, tracks("a"))
        until("the failure") { music.state.value.canRetrySave }
        assertEquals("Couldn't save the queue on this device, so that change didn't apply.", music.state.value.message)
        assertNull(music.state.value.current)
        blocked.delete()
        music.retrySave()
        until("the row") { music.state.value.current != null }
        assertFalse(music.state.value.canRetrySave)
    }

    @Test fun aRemoteNamingMusicPlaysItHereAndAnythingElseIsLeftForTheVideoPath() {
        val music = host()
        ready(music)
        assertFalse(runBlocking { music.openFromRemote(account, listOf("v1", "a"), 0) })
        pump(50)
        assertTrue(negotiated.isEmpty())
        assertTrue(runBlocking { music.openFromRemote(account, listOf("a", "b"), 1) })
        until("the chosen track") { "start b" in log }
        assertFalse("start a" in log, "Index 1 starts at the second track")
        assertEquals(listOf("a", "b"), music.state.value.queue!!.entries.map { it.media })
    }

    /** A phone's Play next and Add to queue reach the queue that's playing, and its Previous goes back through it. */
    @Test fun aRemotesQueueCommandsActOnTheMusicQueue() {
        val music = host()
        ready(music)
        // Auto-advancing 100ms media must not finish before the queued pause commits.
        val prepared = kotlinx.coroutines.CompletableDeferred<Unit>().also { negotiateGate = it }
        music.request(album("a", "b"))
        music.pause()
        until("the committed pause") { music.state.value.current?.track?.id == "a" && music.state.value.queue?.paused == true }
        prepared.complete(Unit)
        until("the paused queue") {
            music.state.value.current?.track?.id == "a" &&
                music.state.value.queue?.paused == true &&
                lastPlayer?.playbackState == androidx.media3.common.Player.STATE_READY &&
                lastPlayer?.playWhenReady == false
        }
        assertTrue(music.remoteBridge.enqueue(listOf("c"), next = true))
        until("play next") { music.state.value.queue!!.entries.map { it.media } == listOf("a", "c", "b") }
        assertTrue(music.remoteBridge.enqueue(listOf("d", "v1"), next = false))
        until("add to queue, tracks only") { music.state.value.queue!!.entries.map { it.media } == listOf("a", "c", "b", "d") }
        music.next()
        until("the next row") { music.state.value.current?.track?.id == "c" }
        assertTrue(music.remoteBridge.previous())
        until("back a row") { music.state.value.current?.track?.id == "a" }
        music.stop()
        until("the stop") { !music.state.value.outputActive }
    }

    /** The real player holds a window ahead, so a track put next has to reach it before the one it already prepared. */
    @Test fun aTrackPutNextIsHeardNextEvenWhenTheFollowingOneWasPrepared() {
        val music = host()
        ready(music)
        // Hold the 100ms source until Pause commits, so auto-advance cannot overtake this fixture's edit.
        val prepared = kotlinx.coroutines.CompletableDeferred<Unit>().also { negotiateGate = it }
        music.request(album("a", "b"))
        music.pause()
        until("the first track's committed pause") {
            music.state.value.current?.track?.id == "a" && music.state.value.queue?.paused == true
        }
        prepared.complete(Unit)
        until("the first track paused and the next track prepared") {
            music.state.value.current?.track?.id == "a" &&
                music.state.value.queue?.paused == true &&
                lastPlayer?.mediaItemCount == 2 &&
                lastPlayer?.playbackState == androidx.media3.common.Player.STATE_READY &&
                lastPlayer?.playWhenReady == false
        }
        assertTrue(log.isEmpty(), "Preparing the paused fixture must not consume either original track")
        music.playNext(account, listOf(MusicTrack("c", "Title c")))
        until("the row") { music.state.value.queue!!.entries.map { it.media } == listOf("a", "c", "b") }
        music.play()
        until("all three") { "stop b" in log }
        assertEquals(listOf("start a", "stop a", "start c", "stop c", "start b", "stop b"), log)
    }

    private val other get() = Account(account.server, User("w", "Other viewer"), "other-token")

    private fun switchTo(next: Account, music: MusicHost) {
        runBlocking { accounts.remember(next) }
        until("the switch") { music.state.value.account?.key == next.key }
    }

    @Test fun aPhonesAdditionStillBeingReadWhenTheAccountChangesStaysOutOfTheNextQueue() {
        val music = host()
        ready(music)
        val gate = kotlinx.coroutines.CompletableDeferred<Unit>().also { itemsGate = it }
        assertTrue(music.remoteBridge.enqueue(listOf("a"), next = false))
        pump(50)
        switchTo(other, music)
        gate.complete(Unit)
        pump(300)
        assertEquals(null, music.state.value.queue!!.entries.firstOrNull()?.media)
        assertTrue(music.state.value.message == null, "Nothing claims it was added")
    }

    @Test fun aPhonesPlayStillBeingReadWhenTheAccountChangesStaysOutOfTheNextQueue() {
        val music = host()
        ready(music)
        val first = account
        val gate = kotlinx.coroutines.CompletableDeferred<Unit>().also { itemsGate = it }
        val opening = kotlinx.coroutines.CoroutineScope(Dispatchers.Main.immediate).launch { music.openFromRemote(first, listOf("a"), 0) }
        pump(50)
        switchTo(other, music)
        gate.complete(Unit)
        until("the read") { opening.isCompleted }
        pump(300)
        assertTrue(negotiated.isEmpty(), "Nothing of the old account's was opened")
        assertEquals(null, music.state.value.queue!!.entries.firstOrNull()?.media)
    }

    @Test fun whatAScreenReadForTheOldAccountStaysOutOfTheNextQueue() {
        val music = host()
        ready(music)
        val stale = album("a")
        switchTo(other, music)
        music.request(stale)
        music.playHere(stale)
        music.playNext(account, tracks("b"))
        music.append(account, tracks("c"))
        pump(300)
        assertTrue(negotiated.isEmpty())
        assertEquals(null, music.state.value.prompt)
        assertEquals(null, music.state.value.queue!!.entries.firstOrNull()?.media)
    }

    /** Play on a screen read for the old account asks the next account nothing, even when its queue would need a Replace. */
    @Test fun anOldAccountsPlayDoesNotAskTheNextAccountToReplaceItsQueue() {
        val music = host()
        ready(music)
        val stale = album("a")
        switchTo(other, music)
        music.append(other, tracks("x"))
        until("the other queue") { music.state.value.queue?.entries?.size == 1 }
        music.request(stale)
        pump(300)
        assertEquals(null, music.state.value.prompt)
        assertEquals(listOf("x"), music.state.value.queue!!.entries.map { it.media })
        // The same request made for this account does ask, so the check above isn't passing for want of a question.
        music.request(MusicPlay(other.key, tracks("a"), null, "album", "Album", false))
        until("the question") { music.state.value.prompt?.kind == "replace" }
    }

    /** A saved queue still being checked when the viewer switches again lands nowhere: not on the account that follows. */
    @Test fun aRestoreStillCheckingWhenTheAccountChangesAgainLandsNowhere() {
        val music = host()
        ready(music)
        music.append(account, tracks("a"))
        until("the saved queue") { music.state.value.queue?.entries?.size == 1 }
        switchTo(other, music)
        music.append(other, tracks("x"))
        until("the other queue") { music.state.value.queue?.entries?.size == 1 }
        val gate = kotlinx.coroutines.CompletableDeferred<Unit>().also { checkGate = it }
        runBlocking { accounts.select(account.key) }
        pump(100)
        runBlocking { accounts.select(other.key) }
        until("back on the other account") { music.state.value.account?.key == other.key }
        gate.complete(Unit)
        checkGate = null
        pump(300)
        assertEquals(listOf("x"), music.state.value.queue!!.entries.map { it.media })
    }

    /** Play for the account the viewer just switched to runs, even when it is asked for before the switch reaches the host. */
    @Test fun aPlayForTheAccountJustSwitchedToIsNotDropped() {
        val music = host()
        ready(music)
        music.append(account, tracks("a"))
        until("the saved queue") { music.state.value.queue?.entries?.size == 1 }
        switchTo(other, music)
        val gate = kotlinx.coroutines.CompletableDeferred<Unit>().also { checkGate = it }
        runBlocking { accounts.select(account.key) }
        pump(100)
        runBlocking { accounts.select(other.key) }
        music.request(MusicPlay(other.key, tracks("x"), null, "album", "Album", false))
        gate.complete(Unit)
        checkGate = null
        until("the other account's play") { music.state.value.account?.key == other.key && "x" in negotiated }
        assertEquals(listOf("x"), music.state.value.queue!!.entries.map { it.media })
    }

    /**
     * A check that finishes while a switch is already waiting behind a slow step still lands nowhere: the switch runs first,
     * and the late restore finds a new account with an empty queue, which isn't the queue it was read for.
     */
    @Test fun aRestoreThatFinishesBehindASwitchLandsNowhere() {
        val music = host()
        ready(music)
        music.append(account, tracks("a"))
        until("the saved queue") { music.state.value.queue?.entries?.size == 1 }
        switchTo(other, music)
        val check = kotlinx.coroutines.CompletableDeferred<Unit>().also { checkGate = it }
        runBlocking { accounts.select(account.key) }
        until("back on the first account") { music.state.value.account?.key == account.key }
        val slow = kotlinx.coroutines.CompletableDeferred<Unit>().also { negotiateGate = it }
        music.playHere(MusicPlay(account.key, tracks("b"), null, "album", "Album", false))
        pump(100)
        val third = Account(account.server, User("z", "Third viewer"), "third-token")
        runBlocking { accounts.remember(third) }
        pump(100)
        check.complete(Unit)
        checkGate = null
        pump(100)
        slow.complete(Unit)
        negotiateGate = null
        until("the third account") { music.state.value.account?.key == third.key }
        pump(300)
        assertEquals(emptyList(), music.state.value.queue!!.entries.map { it.media })
    }

    /** A screen already showing the new account can ask before the host has seen the switch; the play isn't dropped. */
    @Test fun aPlayAskedBeforeTheHostSeesTheSwitchRunsForTheNewAccount() {
        val music = host()
        ready(music)
        // Off the main thread, as a stored switch lands, so the host's own collector hasn't run when the screen asks.
        runBlocking(Dispatchers.IO) { accounts.remember(other) }
        music.playHere(MusicPlay(other.key, tracks("x"), null, "album", "Album", false))
        until("the play, for the new account") { music.state.value.account?.key == other.key && "x" in negotiated }
        assertEquals(listOf("x"), music.state.value.queue!!.entries.map { it.media })
    }

    /** The server check of a saved queue is off the step road: Play and Stop don't wait on a slow server. */
    @Test fun aRestoreStillCheckingDoesNotHoldPlay() {
        val first = host()
        ready(first)
        first.append(account, tracks("a"))
        until("the saved queue") { first.state.value.queue?.entries?.size == 1 }
        scopes.first().cancel()
        val gate = kotlinx.coroutines.CompletableDeferred<Unit>().also { checkGate = it }
        val second = host()
        ready(second)
        second.request(album("b"))
        until("the new play, while the check still waits") { "b" in negotiated }
        second.stop()
        until("the stop") { !second.state.value.outputActive }
        gate.complete(Unit)
        checkGate = null
        pump(300)
        // What the viewer started meanwhile isn't replaced by the late restore.
        assertEquals(listOf("b"), second.state.value.queue!!.entries.map { it.media })
    }

    /** One failed check means every saved track stays, so the rest of a long queue isn't asked about. */
    @Test fun aRestoreStopsAtTheFirstFailedCheck() {
        val first = host()
        ready(first)
        val many = (1..150).map { "t$it" }.toTypedArray()
        first.append(account, tracks(*many))
        until("the saved queue") { first.state.value.queue?.entries?.size == 150 }
        scopes.first().cancel()
        checkFails = true
        checks = 0
        val second = host()
        until("the restore") { second.state.value.queue?.entries?.size == 150 }
        assertEquals(1, checks)
    }

    /** Removing a viewer who isn't the current one still deletes their saved queue (and a server, all of its viewers'). */
    @Test fun removingAnotherViewerDeletesTheirSavedQueue() {
        val music = host()
        ready(music)
        music.append(account, tracks("a"))
        until("the saved queue") { music.state.value.queue?.entries?.size == 1 }
        switchTo(other, music)
        music.append(other, tracks("x"))
        until("the other queue") { music.state.value.queue?.entries?.size == 1 }
        runBlocking { accounts.removeAccount(account.key) }
        until("the removed viewer's queue gone") { runBlocking { MusicStore(context).load(account) } == null }
        assertNotNull(runBlocking { MusicStore(context).load(other) })
        val elsewhere = Account(Server("s2", "Other", "https://other.example.test/", "12"), User("v", "Viewer"), "t2")
        runBlocking { MusicStore(context).save(elsewhere, MusicSnapshot(app.pictureshow.core.control.QueueState("s2", "v"))) }
        runBlocking { accounts.remember(elsewhere) }
        until("on the other server") { music.state.value.account?.key == elsewhere.key }
        runBlocking { accounts.select(other.key) }
        runBlocking { accounts.removeServer(elsewhere.server) }
        until("the removed server's queue gone") { runBlocking { MusicStore(context).load(elsewhere) } == null }
        assertNotNull(runBlocking { MusicStore(context).load(other) })
    }

    /** A switch while playing ends the old viewing on the old account; nothing about it reaches the next one. */
    @Test fun aSwitchWhilePlayingStopsTheOldViewingOnTheOldAccount() {
        val music = host()
        ready(music)
        music.setRepeat("all")
        music.request(album("a", "b"))
        until("playing") { reportedTo.any { it.startsWith("v start") } }
        switchTo(other, music)
        until("the audio ends") { !music.state.value.outputActive }
        pump(200)
        val starts = reportedTo.count { it.contains(" start ") }
        val stops = reportedTo.count { it.contains(" stop ") }
        assertEquals(starts, stops, "Every viewing closed: $reportedTo")
        assertTrue(reportedTo.all { it.startsWith("v ") }, "Only the old account heard about its viewings: $reportedTo")
        assertTrue(music.state.value.queue!!.entries.isEmpty())
        assertNotNull(runBlocking { MusicStore(context).load(account) })
    }

    /** Reading a phone's long queue goes in batches: 500 ids in one URL is twice the server's request-line limit. */
    @Test fun aLongReadGoesInBatches() {
        val asked = mutableListOf<List<String>>()
        val service = object : app.pictureshow.core.music.MusicService {
            override suspend fun music(account: Account, request: app.pictureshow.core.music.MusicRequest) =
                request.parameters.getValue("ids").split(",").also { asked += it }.let { ids ->
                    if (asked.size == 3 && failThird) {
                        ClientResult.Failure(app.pictureshow.core.ClientError(app.pictureshow.core.ErrorKind.NETWORK, "offline"))
                    } else {
                        ClientResult.Success(app.pictureshow.core.ItemPage(ids.map { MediaItem(id = it, name = it, type = "Audio") }))
                    }
                }
            override suspend fun instantMix(account: Account, item: String) = error("unused")
            override suspend fun lyrics(account: Account, song: String) = error("unused")
            override suspend fun playlistCanEdit(account: Account, playlist: String) = error("unused")
            override suspend fun createPlaylist(account: Account, name: String, items: List<String>, isPublic: Boolean) = error("unused")
            override suspend fun renamePlaylist(account: Account, playlist: String, name: String) = error("unused")
            override suspend fun addToPlaylist(account: Account, playlist: String, items: List<String>) = error("unused")
            override suspend fun removeFromPlaylist(account: Account, playlist: String, entries: List<String>) = error("unused")
            override suspend fun movePlaylistEntry(account: Account, playlist: String, entry: String, index: Int) = error("unused")
        }
        val gateway = ClientMusicGateway({ error("unused") }, service) { emptySet() }
        val ids = (1..500).map { it.toString().padStart(32, '0') }
        val items = runBlocking { gateway.items(account, ids) } as ClientResult.Success
        assertEquals(ids, items.value.map(MediaItem::id))
        assertEquals(listOf(100, 100, 100, 100, 100), asked.map { it.size })
        asked.clear()
        assertEquals(ids, (runBlocking { gateway.check(account, ids) } as ClientResult.Success).value)
        asked.clear()
        failThird = true
        assertTrue(runBlocking { gateway.items(account, ids) } is ClientResult.Failure)
        assertEquals(3, asked.size, "The first failure ends the read")
    }

    private var failThird = false

    private fun sessionPlayer(music: MusicHost): Pair<androidx.media3.common.Player, androidx.media3.session.MediaSession> {
        var wrapped: androidx.media3.common.Player? = null
        val service = org.robolectric.Robolectric.buildService(MusicPlaybackService::class.java).get()
        val session = music.openSession(service) { player ->
            wrapped = player
            androidx.media3.session.MediaSession.Builder(context, player).setId("test-${System.nanoTime()}").build()
        }
        return wrapped!! to session!!
    }

    private fun pausedOnThree(): MusicHost {
        val music = host()
        ready(music)
        music.request(album("a", "b", "c"))
        music.pause()
        until("the paused output holding the album") {
            lastPlayer?.mediaItemCount == 3 && music.state.value.queue?.paused == true && music.state.value.outputActive
        }
        return music
    }

    /** A controller picking another row of the output (a watch or car queue list) picks that queue entry, not just audio. */
    @Test fun aControllersRowPickGoesThroughTheQueue() {
        val music = pausedOnThree()
        val (player, session) = sessionPlayer(music)
        player.seekTo(2, 0)
        until("the queue on the picked row") { music.state.value.current?.track?.id == "c" }
        session.release()
    }

    @Test fun aControllersDefaultPositionPickGoesThroughTheQueue() {
        val music = pausedOnThree()
        val (player, session) = sessionPlayer(music)
        player.seekToDefaultPosition(1)
        until("the queue on the picked row") { music.state.value.current?.track?.id == "b" }
        session.release()
    }

    /** setPlayWhenReady from a controller is Play and Pause, so the queue's own paused state follows it. */
    @Test fun aControllersPlayWhenReadyGoesThroughTheQueue() {
        val music = pausedOnThree()
        val (player, session) = sessionPlayer(music)
        player.playWhenReady = true
        until("the queue playing") { music.state.value.queue?.paused == false }
        player.playWhenReady = false
        until("the queue paused") { music.state.value.queue?.paused == true }
        session.release()
    }

    /** One press acts once, whichever route it arrives by; a release and a press without a key aren't presses. */
    @Test fun aMediaButtonActsOnce() {
        val music = pausedOnThree()
        val (_, session) = sessionPlayer(music)
        val callback = MusicSessionCallback(music)
        val controller = androidx.media3.session.MediaSession.ControllerInfo.createTestOnlyControllerInfo(
            androidx.media3.session.MediaSession.ControllerInfo.LEGACY_CONTROLLER_PACKAGE_NAME,
            123,
            2000,
            androidx.media3.session.MediaSession.ControllerInfo.LEGACY_CONTROLLER_VERSION,
            0,
            false,
            android.os.Bundle.EMPTY,
            false
        )
        fun press(action: Int, down: Long) = callback.onMediaButtonEvent(
            session,
            controller,
            android.content.Intent(android.content.Intent.ACTION_MEDIA_BUTTON).putExtra(
                android.content.Intent.EXTRA_KEY_EVENT,
                android.view.KeyEvent(down, down, action, android.view.KeyEvent.KEYCODE_MEDIA_NEXT, 0)
            )
        )
        assertFalse(press(android.view.KeyEvent.ACTION_DOWN, 5), "The first press goes on to act")
        assertTrue(press(android.view.KeyEvent.ACTION_DOWN, 5), "The same press again is consumed")
        assertFalse(press(android.view.KeyEvent.ACTION_UP, 5))
        assertFalse(press(android.view.KeyEvent.ACTION_DOWN, 9), "A new press acts")
        assertFalse(callback.onMediaButtonEvent(session, controller, android.content.Intent(android.content.Intent.ACTION_MEDIA_BUTTON)))
        session.release()
    }

    @Test fun aPausedQueueStaysPausedWhenTheListenerSkips() {
        val music = host()
        ready(music)
        music.setRepeat("one")
        music.request(album("a", "b", "c"))
        until("playing") { "start a" in log }
        music.pause()
        until("the pause") { lastPlayer?.playWhenReady == false }
        music.next()
        until("the next row") { music.state.value.current?.track?.id == "b" }
        pump(300)
        assertFalse(lastPlayer!!.playWhenReady, "Skipping while paused cues the next track and doesn't start it")
        assertFalse("start b" in log, "Nothing was heard, so nothing was reported")
        music.stop()
        until("the stop") { !music.state.value.outputActive }
    }

    @Test fun addingToAnEmptyQueueWaitsForPlay() {
        val music = host()
        ready(music)
        music.append(account, tracks("a"))
        until("the row") { music.state.value.current != null }
        assertTrue(music.state.value.queue!!.paused, "It is never there playing, not for a moment")
        assertFalse(lastPlayer?.playWhenReady == true)
        pump(100)
        assertFalse(music.state.value.outputActive)
        assertTrue(negotiated.isEmpty())
    }

    @Test fun theMusicPlayerIsAudioOnlyAndOwnsFocusAndTheHeadphoneRule() {
        val player = createMusicPlayer(context)
        try {
            assertEquals(C.AUDIO_CONTENT_TYPE_MUSIC, player.audioAttributes.contentType)
            assertEquals(C.USAGE_MEDIA, player.audioAttributes.usage)
            assertTrue(C.TRACK_TYPE_VIDEO in player.trackSelectionParameters.disabledTrackTypes)
            player.playWhenReady = true
            val end = System.currentTimeMillis() + 10_000
            while (player.playWhenReady && System.currentTimeMillis() < end) {
                context.sendBroadcast(android.content.Intent(AudioManager.ACTION_AUDIO_BECOMING_NOISY))
                ShadowLooper.idleMainLooper()
                Thread.sleep(20)
            }
            assertFalse(player.playWhenReady, "Headphones out pauses")
        } finally {
            player.release()
        }
    }

    /** A real music host/renderer connected to the real SyncPlay coordinator; only the server is a request recorder. */
    private inner class MusicSyncRig(val music: MusicHost) : SyncPlayGateway {
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate).also { scopes += it }
        private val epoch = 1_762_776_000_000L
        val sent = mutableListOf<SyncRequest>()
        val sync = SyncPlayHost(scope, this, { epoch }, { 0L })

        init {
            music.syncHost = { sync }
            sync.bind(account)
            sync.socket(true)
            sync.refresh()
        }

        override suspend fun groups(account: Account) =
            ClientResult.Success(listOf(SyncGroup("music-group", "Music", "Paused", listOf("Viewer"), epoch * 10_000)))

        override suspend fun access(account: Account) = ClientResult.Success("CreateAndJoinGroups")

        override suspend fun time(account: Account) = ClientResult.Success(SyncUtcTime(epoch, epoch))

        override suspend fun send(account: Account, request: SyncRequest): Int {
            assertEquals(this@MusicHostTest.account.key, account.key, "Group requests use this participant's viewer")
            sent += request
            return 204
        }

        fun join(entries: List<Pair<String, String>> = listOf("a" to "group-a", "b" to "group-b"), repeat: String = "RepeatNone") {
            until("the group access policy") { sync.state.value.policy == "CreateAndJoinGroups" }
            sync.join("music-group")
            joined()
            queue(entries, repeat = repeat)
            assertTrue(sync.participating)
        }

        fun joined() = sync.receive(
            update(
                "GroupJoined",
                buildJsonObject {
                    put("GroupId", "music-group")
                    put("GroupName", "Music")
                    put("State", "Paused")
                    put("Participants", JsonArray(listOf(JsonPrimitive("Viewer"))))
                    put("LastUpdatedAt", syncUtcTimestamp(epoch))
                }
            )
        )

        fun queue(entries: List<Pair<String, String>>, index: Int = 0, ticks: Long = 200_000L, repeat: String = "RepeatNone") =
            sync.receive(
                update(
                    "PlayQueue",
                    buildJsonObject {
                        put("Reason", "NewPlaylist")
                        put("LastUpdate", syncUtcTimestamp(epoch))
                        put(
                            "Playlist",
                            JsonArray(
                                entries.map { (media, entry) ->
                                    buildJsonObject {
                                        put("ItemId", media)
                                        put("PlaylistItemId", entry)
                                    }
                                }
                            )
                        )
                        put("PlayingItemIndex", index)
                        put("StartPositionTicks", ticks)
                        put("IsPlaying", false)
                        put("RepeatMode", repeat)
                        put("ShuffleMode", "Sorted")
                    }
                )
            )

        private fun update(type: String, data: JsonObject): String = buildJsonObject {
            put("MessageType", "SyncPlayGroupUpdate")
            put(
                "Data",
                buildJsonObject {
                    put("GroupId", "music-group")
                    put("Type", type)
                    put("Data", data)
                }
            )
        }.toString()

        fun controls() = sent.filter { it.operation !in setOf("Ping", "Ready", "Buffering") }
    }

    private fun groupedMusic(repeat: String = "RepeatNone"): Pair<MusicHost, MusicSyncRig> {
        val music = host()
        ready(music)
        val rig = MusicSyncRig(music)
        rig.join(repeat = repeat)
        assertTrue(runBlocking { music.openSync(account, "a", 200_000L) })
        until("the server-selected audio entry to be prepared paused") {
            music.state.value.current?.entry == "group-a" && music.syncBridge.snapshot().ready
        }
        return music to rig
    }

    @Test fun aNativeAudioSeekRetainsUnpausedReadinessWhileRenderingIsBuffering() {
        val (music, _) = groupedMusic()
        music.syncBridge.apply(null, true, 1.0)
        val native = requireNotNull(lastPlayer)
        assertTrue(native.playWhenReady)
        native.seekTo(40L)
        assertEquals(Player.STATE_BUFFERING, native.playbackState, "Observe the real immediate native seek state before pumping recovery")
        val observed = music.syncBridge.snapshot()
        assertFalse(observed.playing)
        assertTrue(observed.unpaused, "A buffering native decoder still has play intent")
        val body = app.pictureshow.core.sync.syncReadiness(false, 1234, observed.positionTicks, observed.unpaused, "group-a").body!!
        assertEquals(JsonPrimitive(true), body["IsPlaying"])
        assertEquals(JsonPrimitive("group-a"), body["PlaylistItemId"])
    }

    @Test fun aSyncAudioEntryUsesTheServerPlaylistIdentityAndPreparesWithoutPlayingOrReporting() {
        val (music, rig) = groupedMusic()
        assertEquals(listOf("group-a"), music.state.value.queue!!.entries.map { it.id })
        assertEquals("a", music.state.value.current!!.track.id)
        assertEquals("group-a", lastPlayer!!.currentMediaItem!!.mediaId)
        assertEquals(20L, music.positionMs())
        assertTrue(music.state.value.queue!!.paused)
        assertFalse(lastPlayer!!.playWhenReady)
        assertTrue(log.isEmpty(), "A prepared but unheard group entry is not a started viewing")

        rig.queue(listOf("a" to "another-copy-of-a", "b" to "group-b"))
        assertTrue(runBlocking { music.openSync(account, "a", 300_000L) })
        until("a repeated media ID to render under its new server entry") {
            lastPlayer?.currentMediaItem?.mediaId == "another-copy-of-a" && music.syncBridge.snapshot().ready
        }
        assertEquals("another-copy-of-a", music.state.value.queue!!.current)
        assertEquals(30L, music.positionMs())
        assertFalse(lastPlayer!!.playWhenReady)
        assertTrue(log.isEmpty())
    }

    @Test fun aDuplicateAudioItemCannotReportTheNewServerEntryReadyBeforeItsActualSlotChanges() {
        val (music, rig) = groupedMusic()
        assertEquals("group-a", music.syncBridge.snapshot().playlistItemId)
        assertTrue(music.syncBridge.snapshot().ready)
        rig.sync.tick()
        rig.sent.clear()
        val gate = kotlinx.coroutines.CompletableDeferred<Unit>().also { itemsGate = it }
        rig.queue(listOf("a" to "new-copy-of-a"))
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate).also { scopes += it }
        val opening = scope.launch { assertTrue(music.openSync(account, "a", 300_000L)) }
        assertTrue(opening.isActive, "The replacement lookup must remain gated while the old renderer is inspected")
        assertEquals("a", music.syncBridge.snapshot().itemId)
        assertEquals("group-a", music.syncBridge.snapshot().playlistItemId)
        assertTrue(music.syncBridge.snapshot().ready, "The old copy really is ready, so media ID alone is insufficient")
        repeat(3) { rig.sync.tick() }
        assertFalse(
            rig.sent.any { it.operation == "Ready" && it.body?.get("PlaylistItemId") == JsonPrimitive("new-copy-of-a") },
            "The old ready copy cannot acknowledge the pending duplicate server entry"
        )
        gate.complete(Unit)
        until("the duplicate audio entry to occupy the actual ready Media3 slot") {
            opening.isCompleted &&
                music.syncBridge.snapshot().playlistItemId == "new-copy-of-a" &&
                music.syncBridge.snapshot().ready
        }
        assertEquals("new-copy-of-a", lastPlayer!!.currentMediaItem!!.mediaId)
        assertEquals("a", music.syncBridge.snapshot().itemId)
        rig.sync.tick()
        until("Ready for the actual replacement audio slot") {
            rig.sent.any { it.operation == "Ready" && it.body?.get("PlaylistItemId") == JsonPrimitive("new-copy-of-a") }
        }
        assertFalse(lastPlayer!!.playWhenReady)
        assertTrue(log.isEmpty(), "Replacing a paused duplicate must not start a viewing")
    }

    @Test fun groupedMusicUiAndRemoteControlsOnlyRequestServerChanges() {
        val (music, rig) = groupedMusic()
        val before = music.state.value.queue!!
        val at = music.positionMs()
        rig.sent.clear()
        music.play()
        music.pause()
        music.seekTo(70)
        music.next()
        music.previous()
        music.request(album("b", "c", context = "another-album"))
        music.playNext(account, tracks("c"))
        music.append(account, tracks("d"))
        music.move("group-b", 0)
        music.remove("group-b")
        music.jump("group-b")
        music.clearUpcoming()
        music.setRepeat("one")
        music.setShuffle(true)
        music.clear()
        music.remoteBridge.pause()
        music.remoteBridge.seekTo(60)
        music.remoteBridge.next(null)
        music.stop()
        until("all group UI and remote requests") { rig.controls().size >= 19 }
        assertEquals(before, music.state.value.queue, "Server dispatch does not replace, reorder or clear the local rendering slot")
        assertEquals(at, music.positionMs(), "A requested group seek has not yet been scheduled by the server")
        assertFalse(lastPlayer!!.playWhenReady, "Unpause is a request until the server commands it")
        assertTrue(music.state.value.outputActive, "A group Stop request does not locally tear down ahead of the server")
        assertEquals(
            listOf(
                "Unpause", "Pause", "Seek", "NextItem", "PreviousItem", "SetNewQueue", "Queue", "Queue",
                "MovePlaylistItem", "RemoveFromPlaylist", "SetPlaylistItem", "RemoveFromPlaylist", "SetRepeatMode",
                "SetShuffleMode", "RemoveFromPlaylist", "Pause", "Seek", "NextItem", "Stop"
            ),
            rig.controls().map { it.operation }
        )
        assertEquals(JsonPrimitive("group-a"), rig.sent.first { it.operation == "NextItem" }.body!!["PlaylistItemId"])
        assertTrue(log.isEmpty())
    }

    @Test fun groupedMusicOsControlsCannotBypassTheServerOrChangePlaybackRate() {
        val (music, rig) = groupedMusic()
        val before = music.state.value.queue!!
        val at = music.positionMs()
        val (os, session) = sessionPlayer(music)
        try {
            rig.sent.clear()
            os.playWhenReady = true
            os.pause()
            os.seekTo(80)
            os.seekToDefaultPosition()
            os.seekBack()
            os.seekForward()
            os.seekToNextMediaItem()
            os.seekToPreviousMediaItem()
            os.repeatMode = androidx.media3.common.Player.REPEAT_MODE_ALL
            os.shuffleModeEnabled = true
            os.setPlaybackSpeed(1.5f)
            os.playbackParameters = androidx.media3.common.PlaybackParameters(0.5f)
            os.stop()
            until("the OS commands to dispatch to SyncPlay") { rig.controls().size >= 11 }
            assertEquals(
                listOf(
                    "Unpause", "Pause", "Seek", "Seek", "Seek", "Seek", "NextItem", "PreviousItem",
                    "SetRepeatMode", "SetShuffleMode", "Stop"
                ),
                rig.controls().map { it.operation }
            )
            assertEquals(before, music.state.value.queue)
            assertEquals(at, music.positionMs())
            assertFalse(lastPlayer!!.playWhenReady)
            assertEquals(1f, lastPlayer!!.playbackParameters.speed)
            assertFalse(os.isCommandAvailable(androidx.media3.common.Player.COMMAND_SET_SPEED_AND_PITCH))
            assertEquals(androidx.media3.common.Player.REPEAT_MODE_OFF, lastPlayer!!.repeatMode)
            assertFalse(lastPlayer!!.shuffleModeEnabled)
        } finally {
            session.release()
        }
    }

    @Test fun incomingMusicCorrectionDoesNotEchoAndReadyReportsItsActualEntryAndPosition() {
        val (music, rig) = groupedMusic()
        rig.sent.clear()
        music.syncBridge.apply(300_000L, false, 1.0)
        until("the incoming seek to settle") { music.positionMs() == 30L && music.syncBridge.snapshot().ready }
        rig.sync.bindRenderer(music, music.syncBridge)
        rig.sync.tick()
        until("the actual music renderer readiness report") { rig.sent.any { it.operation == "Ready" } }
        val body = rig.sent.last { it.operation == "Ready" }.body!!
        assertEquals(JsonPrimitive("group-a"), body["PlaylistItemId"])
        assertEquals(300_000L, body.getValue("PositionTicks").jsonPrimitive.long)
        assertFalse(body.getValue("IsPlaying").jsonPrimitive.boolean)
        assertTrue(rig.controls().isEmpty(), "Applying the server's correction does not send Pause, Seek or Unpause back")
        assertEquals(1, lastPlayer!!.mediaItemCount)
        assertFalse(lastPlayer!!.playWhenReady)
    }

    @Test fun groupedMusicEosRequestsRepeatOneRestartOnceAndDoesNotAutoAdvanceItsLocalQueue() {
        val (music, rig) = groupedMusic(repeat = "RepeatOne")
        rig.sent.clear()
        // Start the ready slot: seek/rebuffer needs another server barrier, covered by the incoming seek/Ready test.
        music.syncBridge.apply(null, true, 1.0)
        until("the group track to actually start before EOS") { "start a" in log }
        until("one group restart at actual audio EOS") { rig.sent.any { it.operation == "SetPlaylistItem" } }
        pump(400)
        assertEquals(1, rig.sent.count { it.operation == "SetPlaylistItem" }, "One rendering completion produces one request")
        assertEquals(JsonPrimitive("group-a"), rig.sent.single { it.operation == "SetPlaylistItem" }.body!!["PlaylistItemId"])
        assertEquals("group-a", music.state.value.queue!!.current)
        assertEquals(listOf("a"), negotiated.toList(), "The server has not yet chosen the following entry")
        assertFalse("start b" in log)
        assertEquals(androidx.media3.common.Player.REPEAT_MODE_OFF, lastPlayer!!.repeatMode)
        assertEquals(1, lastPlayer!!.mediaItemCount)
    }

    @Test fun groupedMusicEosEarlierRepeatNoneRequestsNextOnceWithoutLocalAdvance() {
        val (music, rig) = groupedMusic(repeat = "RepeatNone")
        rig.sent.clear()
        // Start the ready slot: seek/rebuffer needs another server barrier, covered by the incoming seek/Ready test.
        music.syncBridge.apply(null, true, 1.0)
        until("the group track to actually start before EOS") { "start a" in log }
        until("one group Next at actual audio EOS") { rig.sent.any { it.operation == "NextItem" } }
        pump(400)
        assertEquals(1, rig.sent.count { it.operation == "NextItem" }, "One rendering completion produces one request")
        assertEquals(JsonPrimitive("group-a"), rig.sent.single { it.operation == "NextItem" }.body!!["PlaylistItemId"])
        assertEquals("group-a", music.state.value.queue!!.current)
        assertEquals(listOf("a"), negotiated.toList(), "The server has not yet chosen the following entry")
        assertFalse("start b" in log)
        assertEquals(androidx.media3.common.Player.REPEAT_MODE_OFF, lastPlayer!!.repeatMode)
        assertEquals(1, lastPlayer!!.mediaItemCount)
    }

    @Test fun groupedMusicTerminalRepeatNoneEosStaysInGroupAndClosesLocalReportingOnceWithoutGroupStop() {
        val music = host()
        ready(music)
        val rig = MusicSyncRig(music)
        rig.join(entries = listOf("a" to "group-a"), repeat = "RepeatNone")
        assertTrue(runBlocking { music.openSync(account, "a", 200_000L) })
        until("the terminal server-selected audio entry to be prepared paused") {
            music.state.value.current?.entry == "group-a" && music.syncBridge.snapshot().ready
        }
        rig.sent.clear()
        music.syncBridge.apply(null, true, 1.0)
        until("the terminal group track to actually start before EOS") { "start a" in log }
        until("actual audio EOS to stop holding the group and close this local viewing") {
            rig.sent.any { it.operation == "SetIgnoreWait" } && !music.state.value.outputActive && "stop a" in log
        }
        pump(400)
        // SYN-08: the end of the last entry keeps membership; the group no longer waits for this device.
        assertEquals(
            listOf("SetIgnoreWait"),
            rig.controls().map { it.operation },
            "terminal EOS must not send Leave, NextItem, restart or group Stop"
        )
        assertFalse(rig.sent.any { it.operation == "NextItem" || it.operation == "Stop" || it.operation == "Leave" })
        assertTrue(rig.sync.participating)
        assertEquals(null, rig.sync.state.value.departure)
        assertFalse(music.state.value.outputActive, "Terminal completion is followed by local audio teardown")
        assertEquals(null, music.state.value.output)
        assertEquals(listOf("start a", "stop a"), log.toList(), "one actual viewing opens and closes exactly once")
        assertEquals(
            listOf("${account.user.id} start a", "${account.user.id} stop a"),
            reportedTo.toList(),
            "the participant's reporting closes exactly once after natural completion"
        )
        assertEquals("group-a", music.state.value.queue!!.current)
        assertEquals(listOf("a"), negotiated.toList(), "terminal cleanup cannot negotiate a replacement")
        assertFalse("start b" in log)
    }

    @Test fun leavingAfterAPausedGroupSeekPersistsTheObservedPausedResume() {
        val (music, rig) = groupedMusic()
        music.syncBridge.apply(400_000L, false, 1.0)
        until("the paused group seek") { music.positionMs() == 40L && music.syncBridge.snapshot().ready }
        rig.sent.clear()
        rig.sync.leave()
        until("the group Leave request") { rig.sent.any { it.operation == "Leave" } }
        var restored: MusicSnapshot? = null
        until("the observed paused group position to be saved for process death") {
            restored = runBlocking { MusicStore(context).load(account) }
            restored?.queue?.positionTicks == 400_000L && restored?.queue?.paused == true
        }
        val saved = assertNotNull(restored)
        assertEquals("group-a", saved.queue.current)
        assertTrue(saved.queue.paused)
        assertEquals(
            400_000L,
            saved.queue.positionTicks,
            "Process death after Leave resumes at the observed group seek, not the original join position"
        )
        assertFalse(lastPlayer!!.playWhenReady)
        assertTrue(music.state.value.outputActive)
        assertFalse(rig.sent.any { it.operation == "Stop" }, "Leaving this participant never stops the group")
    }

    @Test fun anAudioLookupThatCompletesAfterLeaveCannotStartOrReplaceLocalMusic() {
        val music = host()
        ready(music)
        val rig = MusicSyncRig(music)
        rig.join()
        val gate = kotlinx.coroutines.CompletableDeferred<Unit>().also { itemsGate = it }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate).also { scopes += it }
        val opening = scope.launch { music.openSync(account, "a", 200_000L) }
        pump(30)
        rig.sync.leave()
        gate.complete(Unit)
        until("the late audio lookup") { opening.isCompleted }
        pump(100)
        assertTrue(music.state.value.queue!!.entries.isEmpty())
        assertFalse(music.state.value.outputActive)
        assertTrue(negotiated.isEmpty())
        assertTrue(log.isEmpty())
    }

    @Test fun aSlowAudioOpenCannotStealANewerServerEntryInTheSameMembership() {
        val music = host()
        ready(music)
        val rig = MusicSyncRig(music)
        rig.join()
        val gate = kotlinx.coroutines.CompletableDeferred<Unit>().also { itemsGate = it }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate).also { scopes += it }
        val old = scope.launch { music.openSync(account, "a", 200_000L) }
        pump(30)
        itemsGate = null
        rig.queue(listOf("b" to "new-entry-b"))
        assertTrue(runBlocking { music.openSync(account, "b", 300_000L) })
        until("the newer paused audio entry") {
            music.state.value.queue?.current == "new-entry-b" && music.syncBridge.snapshot().ready
        }
        gate.complete(Unit)
        until("the old item lookup") { old.isCompleted }
        pump(100)
        assertEquals("new-entry-b", music.state.value.queue!!.current)
        assertEquals("b", music.state.value.current!!.track.id)
        assertEquals(listOf("b"), negotiated.toList())
        assertFalse(lastPlayer!!.playWhenReady)
    }

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    @Test
    fun musicActionsQueuedDuringMembershipAreDiscardedAfterLeave() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        try {
            val music = host()
            runCurrent()
            assertNotNull(music.state.value.account)
            val rig = MusicSyncRig(music)
            runCurrent()
            rig.sync.join("music-group")
            runCurrent()
            rig.joined()
            rig.queue(listOf("a" to "group-a", "b" to "group-b"))
            rig.sent.clear()
            music.request(album("b", "c"))
            music.append(account, tracks("d"))
            music.play()
            music.seekTo(50)
            music.next()
            // The test dispatcher has not run the music actor: Leave invalidates these requests first.
            rig.sync.leave()
            runCurrent()
            assertEquals(listOf("Leave"), rig.controls().map { it.operation })
            assertTrue(music.state.value.queue!!.entries.isEmpty())
            assertFalse(music.state.value.outputActive)
            assertTrue(negotiated.isEmpty())
        } finally {
            scopes.forEach { it.cancel() }
            runCurrent()
            Dispatchers.resetMain()
        }
    }
}
