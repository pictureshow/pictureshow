/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import app.pictureshow.core.Account
import app.pictureshow.core.ClientResult
import app.pictureshow.core.cast.ACCOUNT
import app.pictureshow.core.cast.CastPlayItem
import app.pictureshow.core.cast.CastPlayRequest
import app.pictureshow.core.cast.CastSenderHost
import app.pictureshow.core.cast.CastStatus
import app.pictureshow.core.cast.FakeEnvironment
import app.pictureshow.core.cast.FakeGateway
import app.pictureshow.core.cast.ITEM
import app.pictureshow.core.cast.ROUTE
import app.pictureshow.core.playback.PlayOutcome
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

@org.junit.runner.RunWith(org.robolectric.RobolectricTestRunner::class)
@org.robolectric.annotation.Config(sdk = [30], application = android.app.Application::class)
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
@OptIn(ExperimentalCoroutinesApi::class)
class CastSystemSessionTest {
    @Test fun musicUiProjectsReceiverOccurrenceAndItsControlsNeverStartALocalDecoder() = runTest {
        val context = org.robolectric.RuntimeEnvironment.getApplication()
        java.io.File(context.filesDir, "music").deleteRecursively()
        val persistence = object : app.pictureshow.core.TextPersistence {
            var value: String? = null
            override suspend fun read() = value
            override suspend fun write(value: String) {
                this.value = value
            }
        }
        val accounts = app.pictureshow.core.AccountStore(persistence)
        accounts.remember(ACCOUNT)
        val musicGateway = object : MusicGateway {
            override suspend fun negotiate(account: Account, media: String, ceiling: Int, converting: Boolean): ClientResult<PlayOutcome> =
                error("local negotiation")
            override suspend fun start(account: Account, info: app.pictureshow.core.playback.PlaybackProgressInfo) = error("local start")
            override suspend fun progress(account: Account, info: app.pictureshow.core.playback.PlaybackProgressInfo) = Unit
            override suspend fun stopped(account: Account, info: app.pictureshow.core.playback.PlaybackStopInfo) = Unit
            override suspend fun check(account: Account, media: List<String>) = ClientResult.Success(media)
            override suspend fun items(account: Account, media: List<String>) =
                ClientResult.Success(emptyList<app.pictureshow.core.MediaItem>())
        }
        val music = MusicHost(
            context, backgroundScope, accounts,
            MusicStore(context, kotlinx.coroutines.test.StandardTestDispatcher(testScheduler)), musicGateway,
            preferences = { app.pictureshow.core.playback.PlaybackPreferences() }, remoteAttached = { null }, remoteTarget = { null },
            newPlayer = { error("local decoder") }, startService = {}, metered = { false }
        )
        val log = mutableListOf<String>()
        val environment = FakeEnvironment(log)
        val sender = CastSenderHost(backgroundScope, environment, FakeGateway(log)) { currentTime }
        sender.bind(ACCOUNT)
        music.bindCast(sender)
        runCurrent()
        sender.openChooser(
            CastPlayRequest(
                listOf(
                    CastPlayItem(ITEM, "Song", music = true, entry = "a"),
                    CastPlayItem(ITEM, "Song", music = true, entry = "b")
                ),
                startIndex = 1,
                repeat = "all"
            )
        )
        runCurrent()
        sender.pick(ROUTE)
        environment.built.sink!!.onConnected("Room")
        runCurrent()
        val loaded = environment.built.request!!.items[1]
        sender.onStatus(
            CastStatus(
                mediaSession = 7,
                playerState = "playing",
                positionMs = 9_000,
                customData = loaded.customData,
                contentUrl = loaded.url,
                queue = listOf("b", "a"),
                repeat = "all",
                commands = listOf("play", "pause", "seek", "stop")
            )
        )
        runCurrent()
        assertEquals("Room", music.castDestination())
        assertEquals("b", music.state.value.queue!!.current)
        assertEquals("Song", music.state.value.current!!.track.title)
        assertEquals(9_000, music.positionMs())
        log.clear()
        music.pause()
        music.seekTo(12_000)
        music.next()
        music.remove("a")
        music.setRepeat("one")
        runCurrent()
        assertTrue("pause" in log)
        assertTrue("seek:12000" in log)
        assertTrue("jump:a" in log)
        assertTrue("remove:[a]" in log)
        assertTrue("repeat:one" in log)
        music.openCastChooser()
        assertEquals(0, sender.chooserRequest!!.startIndex)
        assertEquals(listOf("b", "a"), sender.chooserRequest!!.items.map { it.entry })
    }

    @Test fun systemPauseSeekVolumeAndStopTakeTheSameHostPath() = runTest {
        val log = mutableListOf<String>()
        val environment = FakeEnvironment(log)
        val host = CastSenderHost(backgroundScope, environment, FakeGateway(log)) { currentTime }
        host.bind(ACCOUNT)
        host.openChooser(
            CastPlayRequest(
                listOf(
                    CastPlayItem(ITEM, "Song", imageUrl = "https://example.test/art.jpg", music = true, artist = "Artist", album = "Album")
                )
            )
        )
        runCurrent()
        host.pick(ROUTE)
        environment.built.sink!!.onConnected("Room")
        runCurrent()
        val loaded = environment.built.request!!.items.single()
        val observed = CastStatus(
            mediaSession = 7,
            playerState = "playing",
            positionMs = 5_000,
            durationMs = 60_000,
            contentUrl = loaded.url,
            customData = loaded.customData,
            commands = listOf("play", "pause", "seek", "stop", "volume"),
            volume = 0.5
        )
        host.onStatus(observed)
        runCurrent()
        val player = CastSessionPlayer(host)
        assertEquals(androidx.media3.common.DeviceInfo.PLAYBACK_TYPE_REMOTE, player.deviceInfo.playbackType)
        assertEquals("Song", player.mediaMetadata.title)
        assertEquals("Artist", player.mediaMetadata.artist)
        assertNotNull(player.mediaMetadata.artworkUri)
        player.pause()
        assertTrue("pause" in log)
        assertTrue(host.state.value.cast!!.owner.intent.paused)
        host.onStatus(observed.copy(playerState = "paused"))
        player.refresh()
        player.seekTo(10_000)
        assertTrue("seek:10000" in log)
        player.setDeviceVolume(70, 0)
        player.setDeviceMuted(true, 0)
        assertTrue("volume:0.7" in log)
        assertTrue("mute:true" in log)
        player.stop()
        assertTrue("stop" in log)
        assertEquals("returning", host.state.value.cast!!.owner.phase)
        player.release()
    }
}
