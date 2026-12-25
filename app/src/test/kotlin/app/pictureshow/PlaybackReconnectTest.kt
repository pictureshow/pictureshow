/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import app.pictureshow.core.ClientError
import app.pictureshow.core.ClientResult
import app.pictureshow.core.ErrorKind
import app.pictureshow.core.playback.MediaSourceInfo
import app.pictureshow.core.playback.MediaStream
import app.pictureshow.core.playback.MediaStreamType
import app.pictureshow.core.playback.PlayDecision
import app.pictureshow.core.playback.PlayMethod
import app.pictureshow.core.playback.PlayOutcome
import app.pictureshow.core.playback.PlaybackProgressInfo
import app.pictureshow.core.playback.PlaybackRequest
import app.pictureshow.core.playback.PlaybackStopInfo
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test

/** PLAY-66: a title that was playing when the server went quiet goes on by itself once it answers. */
class PlaybackReconnectTest {
    @get:Rule
    val timeLimit = PerTestTimeLimit(60)

    private class Gateway : PlaybackGateway {
        val requests = mutableListOf<PlaybackRequest>()
        val starts = mutableListOf<PlaybackProgressInfo>()
        val stops = mutableListOf<PlaybackStopInfo>()
        var failure: ClientError? = null
        override suspend fun prepare(request: PlaybackRequest): ClientResult<PlayOutcome> {
            requests += request
            failure?.let { return ClientResult.Failure(it) }
            val method = if (request.enableDirectPlay) PlayMethod.DirectPlay else PlayMethod.Transcode
            return ClientResult.Success(PlayOutcome.Play(decision(method, "session-${requests.size}")))
        }
        override suspend fun start(info: PlaybackProgressInfo): ClientResult<Unit> = ClientResult.Success(Unit).also { starts += info }
        override suspend fun progress(info: PlaybackProgressInfo): ClientResult<Unit> = ClientResult.Success(Unit)
        override suspend fun stopped(info: PlaybackStopInfo): ClientResult<Unit> = ClientResult.Success(Unit).also { stops += info }
        override suspend fun stopEncoding(sessionId: String): ClientResult<Unit> = ClientResult.Success(Unit)
    }

    private class Output : PlaybackOutput {
        var snapshot = PlaybackPosition(0, false)
        var opens = 0
        var received: Long? = null
        override fun position() = snapshot
        override fun received() = received
        override fun open(decision: PlayDecision, positionMs: Long, audioIndex: Int, subtitleIndex: Int, paused: Boolean) {
            snapshot = PlaybackPosition(positionMs, paused || held)
            opens++
        }

        /** As the real one: what the app stopped stays stopped, also when something else is opened. */
        private var held = false
        override fun pauseForApp() {
            held = true
            pause()
        }
        override fun playAgain() {
            held = false
        }
        override fun select(type: MediaStreamType, index: Int) = true
        override fun pause() {
            snapshot = snapshot.copy(paused = true)
        }
        override fun release() = Unit
    }

    private val gateway = Gateway()
    private val output = Output()
    private val offline = ClientError(ErrorKind.NETWORK, "Offline")

    private fun TestScope.playing(atMs: Long = 600_000): PlaybackSession {
        val session = PlaybackSession(gateway, output, backgroundScope, "en")
        session.start(0)
        runCurrent()
        session.plays()
        runCurrent()
        output.snapshot = PlaybackPosition(atMs, false)
        return session
    }

    @Test
    fun aLostServerIsAskedForTheSameFileUntilItAnswers() = runTest {
        val session = playing()
        gateway.failure = offline
        session.failed(true, reason = CONNECTION_LOST)
        runCurrent()
        assertTrue(session.state.value.reconnecting)
        assertEquals(null, session.state.value.error)
        advanceTimeBy(20_000)
        runCurrent()
        assertTrue(gateway.requests.size > 3)
        assertEquals(null, session.state.value.error)
        gateway.failure = null
        advanceTimeBy(5_001)
        runCurrent()
        assertEquals(2, output.opens)
        assertEquals(600_000, output.snapshot.milliseconds)
        assertTrue(gateway.requests.all { it.enableDirectPlay }, "The connection was lost, not the file: no conversion")
        session.plays()
        runCurrent()
        assertFalse(session.state.value.reconnecting)
        assertFalse(session.state.value.preparing)
        assertTrue(gateway.stops.isEmpty(), "It is one viewing")
        session.close()
        runCurrent()
        assertEquals(6_000_000_000, gateway.stops.single().positionTicks)
    }

    @Test
    fun aRouteChangeThatFindsNoServerIsAskedAgainToo() = runTest {
        val session = playing()
        gateway.failure = offline
        session.routeChanged()
        runCurrent()
        assertTrue(session.state.value.reconnecting)
        gateway.failure = null
        advanceTimeBy(1_001)
        runCurrent()
        assertEquals(600.seconds, gateway.requests.last().startPosition)
        assertEquals(2, output.opens)
        session.close()
        runCurrent()
    }

    @Test
    fun aServerThatStaysAwayIsSaidOnceAndTryAgainStartsWhereItStopped() = runTest {
        val session = playing()
        gateway.failure = offline
        session.failed(true, reason = CONNECTION_LOST)
        advanceTimeBy(400_000)
        runCurrent()
        assertEquals(PLAYBACK_SERVER_UNREACHED, session.state.value.error)
        assertFalse(session.state.value.preparing)
        assertEquals(1, gateway.stops.size)
        val asked = gateway.requests.size
        advanceTimeBy(400_000)
        assertEquals(asked, gateway.requests.size)

        gateway.failure = null
        output.snapshot = output.snapshot.copy(paused = true)
        session.retry()
        runCurrent()
        assertEquals(null, session.state.value.error)
        assertEquals(600.seconds, gateway.requests.last().startPosition)
        assertEquals(PlaybackPosition(600_000, false), output.snapshot)
        session.plays()
        runCurrent()
        assertEquals(2, gateway.starts.size, "The server heard a stop, so it hears a start again")
        session.close()
        runCurrent()
        assertEquals(2, gateway.stops.size)
    }

    @Test
    fun aStreamThatKeepsBreakingWhileTheServerAnswersIsTheFilesFault() = runTest {
        val session = playing()
        repeat(3) {
            session.failed(true, reason = CONNECTION_LOST)
            advanceTimeBy(5_001)
            runCurrent()
            assertTrue(gateway.requests.last().enableDirectPlay)
            session.ready()
            runCurrent()
        }
        session.failed(true, reason = CONNECTION_LOST)
        runCurrent()
        assertFalse(gateway.requests.last().enableDirectPlay)
        session.close()
        runCurrent()
    }

    @Test
    fun playingAgainForgetsEarlierBreaks() = runTest {
        val session = playing()
        repeat(6) {
            session.failed(true, reason = CONNECTION_LOST)
            advanceTimeBy(1_001)
            runCurrent()
            session.plays()
            runCurrent()
        }
        assertEquals(7, output.opens)
        assertTrue(gateway.requests.all { it.enableDirectPlay })
        session.close()
        runCurrent()
    }

    @Test
    fun aSeekWhileReconnectingMovesThePlaceItStartsAt() = runTest {
        val session = playing()
        gateway.failure = offline
        session.failed(true, reason = CONNECTION_LOST)
        runCurrent()
        assertTrue(session.seek(900_000))
        assertEquals(900_000, session.state.value.seekTargetMs)
        gateway.failure = null
        advanceTimeBy(1_001)
        runCurrent()
        assertEquals(900_000, output.snapshot.milliseconds)
        session.close()
        runCurrent()
    }

    @Test
    fun aSlowStartIsAskedForAgainFromTheSamePlace() = runTest {
        val session = PlaybackSession(gateway, output, backgroundScope, "en")
        // A server that sends nothing: a start whose data does come is converted by itself instead.
        output.received = 0
        session.start(600_000)
        runCurrent()
        // Nothing is slow yet, so there is nothing to start over.
        session.startOver()
        runCurrent()
        assertEquals(1, gateway.requests.size)
        session.buffering(true)
        advanceTimeBy(11_000)
        runCurrent()
        assertTrue(session.state.value.bufferingSlow)
        session.startOver()
        runCurrent()
        assertEquals(2, gateway.requests.size)
        assertEquals(600_000, gateway.requests.last().startPosition.inWholeMilliseconds)
        assertTrue(gateway.requests.last().enableDirectPlay, "It was slow, not the file: no conversion")
        assertFalse(session.state.value.bufferingSlow)
        assertEquals(2, output.opens)
    }

    @Test
    fun leavingWhileReconnectingStopsAskingAndKeepsThePlace() = runTest {
        val session = playing()
        gateway.failure = offline
        session.failed(true, reason = CONNECTION_LOST)
        runCurrent()
        val asked = gateway.requests.size
        output.snapshot = PlaybackPosition(0, false)
        session.close()
        advanceTimeBy(60_000)
        runCurrent()
        assertEquals(asked, gateway.requests.size)
        assertEquals(6_000_000_000, gateway.stops.single().positionTicks)
    }

    @Test
    fun aServerThatIsBackIsAskedAtOnceAndAPauseIsKept() = runTest {
        val session = playing()
        output.snapshot = PlaybackPosition(600_000, true)
        gateway.failure = offline
        session.failed(false, reason = CONNECTION_LOST)
        advanceTimeBy(60.seconds)
        runCurrent()
        val asked = gateway.requests.size
        gateway.failure = null
        session.serverBack()
        runCurrent()
        assertEquals(asked + 1, gateway.requests.size)
        assertEquals(PlaybackPosition(600_000, true), output.snapshot)
        session.close()
        runCurrent()
    }

    @Test
    fun aServerBackAfterThePlayerGaveUpGoesOnWhereItStoppedAsTheViewerLeftIt() = runTest {
        val session = playing()
        output.snapshot = PlaybackPosition(600_000, true)
        gateway.failure = offline
        session.failed(false, reason = CONNECTION_LOST)
        advanceTimeBy(600.seconds)
        runCurrent()
        assertEquals(PLAYBACK_SERVER_UNREACHED, session.state.value.error)
        gateway.failure = null
        session.retry(asLeft = true)
        runCurrent()
        assertEquals(PlaybackPosition(600_000, true), output.snapshot)
        session.close()
        runCurrent()
    }

    @Test
    fun aTitleThatNeverPlayedFailsAtOnceAndCanBeTriedAgain() = runTest {
        gateway.failure = offline
        val session = PlaybackSession(gateway, output, backgroundScope, "en")
        session.start(30_000)
        runCurrent()
        assertEquals(PLAYBACK_SERVER_UNREACHED, session.state.value.error)
        gateway.failure = null
        session.retry()
        runCurrent()
        assertEquals(30_000, output.snapshot.milliseconds)
        assertTrue(gateway.stops.isEmpty())
        session.close()
        runCurrent()
    }

    @Test
    fun aFilmThatFailedPlaysWhenAskedForAgain() = runTest {
        val session = playing()
        session.failed(false)
        runCurrent()
        assertTrue(session.state.value.error != null)
        session.retry()
        runCurrent()
        assertEquals(PlaybackPosition(600_000, false), output.snapshot)
        session.close()
        runCurrent()
    }

    private companion object {
        fun decision(method: PlayMethod, sessionId: String) = PlayDecision(
            "item-one",
            MediaSourceInfo(
                id = "source-one",
                runTimeTicks = 72_000_000_000,
                defaultAudioStreamIndex = 1,
                mediaStreams = listOf(MediaStream(type = MediaStreamType.Audio, index = 1, language = "en"))
            ),
            method,
            "https://example.test/video",
            emptyMap(),
            sessionId
        )
    }
}
