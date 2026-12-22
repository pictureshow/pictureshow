/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package app.pictureshow

import app.pictureshow.core.ClientError
import app.pictureshow.core.ClientResult
import app.pictureshow.core.ErrorKind
import app.pictureshow.core.playback.MediaSourceInfo
import app.pictureshow.core.playback.MediaStream
import app.pictureshow.core.playback.MediaStreamType
import app.pictureshow.core.playback.PlayChoice
import app.pictureshow.core.playback.PlayDecision
import app.pictureshow.core.playback.PlayMethod
import app.pictureshow.core.playback.PlayOutcome
import app.pictureshow.core.playback.PlaybackProgressInfo
import app.pictureshow.core.playback.PlaybackRequest
import app.pictureshow.core.playback.PlaybackStopInfo
import app.pictureshow.core.playback.TrackCarry
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Rule

class PlaybackSessionTest {
    @get:Rule
    val timeLimit = PerTestTimeLimit(180)

    private class Gateway : PlaybackGateway {
        val requests = mutableListOf<PlaybackRequest>()
        val events = mutableListOf<String>()
        val starts = mutableListOf<PlaybackProgressInfo>()
        val progresses = mutableListOf<PlaybackProgressInfo>()
        val stops = mutableListOf<PlaybackStopInfo>()
        val encodes = mutableListOf<String>()
        val outcomes = ArrayDeque<ClientResult<PlayOutcome>>()
        var gate: CompletableDeferred<Unit>? = null
        var stopFailures = 0
        var playedFailures = 0
        var playedGate: CompletableDeferred<Unit>? = null
        override suspend fun played(): ClientResult<Unit> {
            playedGate?.await()
            events += "played"
            if (playedFailures-- > 0) return ClientResult.Failure(ClientError(ErrorKind.NETWORK, "Offline"))
            return ClientResult.Success(Unit)
        }
        var stopGate: CompletableDeferred<Unit>? = null
        override suspend fun prepare(request: PlaybackRequest): ClientResult<PlayOutcome> {
            requests += request
            gate?.await()
            return outcomes.removeFirst()
        }
        override suspend fun start(info: PlaybackProgressInfo): ClientResult<Unit> {
            events += "start"
            starts += info
            return ClientResult.Success(Unit)
        }
        override suspend fun progress(info: PlaybackProgressInfo): ClientResult<Unit> {
            events += "progress"
            progresses += info
            return ClientResult.Success(Unit)
        }
        override suspend fun stopped(info: PlaybackStopInfo): ClientResult<Unit> {
            stopGate?.await()
            events += "stop"
            stops += info
            if (stopFailures-- > 0) return ClientResult.Failure(ClientError(ErrorKind.NETWORK, "Offline"))
            return ClientResult.Success(Unit)
        }
        var caption: Int? = null
        override fun captionFill(source: MediaSourceInfo): Int? = caption
        override suspend fun stopEncoding(sessionId: String): ClientResult<Unit> {
            events += "delete"
            encodes += sessionId
            return ClientResult.Success(Unit)
        }
    }
    private class Output : PlaybackOutput {
        var snapshot = PlaybackPosition(0, false)
        var opens = 0
        var locallySwitchable = true
        var released = false
        var openThrows = false
        var subtitleArrived = true
        override fun subtitleLoaded(index: Int) = index < 0 || subtitleArrived
        override fun position() = snapshot
        override fun open(decision: PlayDecision, positionMs: Long, audioIndex: Int, subtitleIndex: Int, paused: Boolean) {
            snapshot = PlaybackPosition(positionMs, paused)
            opens++
            if (openThrows) error("decoder initialization failed")
        }
        override fun select(type: MediaStreamType, index: Int) = locallySwitchable
        override fun pause() {
            snapshot = snapshot.copy(paused = true)
        }
        override fun release() {
            released = true
        }
    }
    private fun decision(
        method: PlayMethod = PlayMethod.DirectPlay,
        sessionId: String = "session-one",
        subtitleIndex: Int = -1,
        runtime: Long? = null
    ) = PlayDecision(
        "item-one",
        MediaSourceInfo(
            id = "source-one",
            runTimeTicks = runtime,
            defaultAudioStreamIndex = 2,
            defaultSubtitleStreamIndex = subtitleIndex,
            mediaStreams = listOf(
                MediaStream(type = MediaStreamType.Audio, index = 1, language = "en"),
                MediaStream(type = MediaStreamType.Audio, index = 2, language = "fr"),
                MediaStream(type = MediaStreamType.Subtitle, index = 3, language = "en")
            )
        ),
        method,
        "https://example.test/video",
        mapOf("Authorization" to "test-header"),
        sessionId
    )

    @Test
    fun legacyAudioOffUsesDefaultAndSubtitleOffSurvives() = runTest {
        val chosen = decision().let {
            PlayDecision(it.itemId, it.mediaSource.copy(defaultAudioStreamIndex = -1), it.method, it.url, it.headers, it.playSessionId)
        }
        val gateway = Gateway().apply { outcomes += ClientResult.Success(PlayOutcome.Play(chosen)) }
        val session = PlaybackSession(gateway, Output(), backgroundScope, "fr")
        session.start(0, PlaybackStartTracks("source-one", -1, -1))
        runCurrent()
        assertEquals(2, session.state.value.audioIndex)
        assertEquals(-1, session.state.value.subtitleIndex)
        session.select(MediaStreamType.Audio, -1)
        runCurrent()
        assertTrue(session.state.value.audioIndex >= 0)
    }

    @Test
    fun seriesCarryPreparesAgainPinnedAndReportsOnlyTheCarriedTypeAsTheViewers() = runTest {
        val gateway = Gateway().apply {
            outcomes += ClientResult.Success(PlayOutcome.Play(decision(PlayMethod.Transcode, subtitleIndex = 3)))
            outcomes += ClientResult.Success(PlayOutcome.Play(decision(sessionId = "session-two", subtitleIndex = 3)))
        }
        val output = Output()
        val asked = mutableListOf<Triple<String?, Int, Int>>()
        val session = PlaybackSession(gateway, output, backgroundScope, "en", trackCarry = { source, audio, subtitle ->
            asked += Triple(source.id, audio, subtitle)
            TrackCarry.Choice(subtitleIndex = -1)
        })
        session.start(12_000)
        runCurrent()
        // Asked once, with what the episode would have played by itself; the first answer never opened.
        assertEquals(listOf<Triple<String?, Int, Int>>(Triple("source-one", 2, 3)), asked)
        assertEquals(2, gateway.requests.size)
        assertEquals(null, gateway.requests[0].mediaSourceId)
        assertEquals(null, gateway.requests[0].subtitleStreamIndex)
        assertEquals("source-one", gateway.requests[1].mediaSourceId)
        assertEquals(-1, gateway.requests[1].subtitleStreamIndex)
        assertEquals(null, gateway.requests[1].audioStreamIndex)
        assertEquals(12.seconds, gateway.requests[1].startPosition)
        assertEquals(1, output.opens)
        // Whatever the server set up for the unopened first answer is let go.
        assertEquals(listOf("session-one"), gateway.encodes)
        assertEquals(2, session.state.value.audioIndex)
        assertEquals(-1, session.state.value.subtitleIndex)
        session.plays()
        runCurrent()
        // The carried Off is the viewer's (the server remembers it for this episode); audio stays automatic.
        assertEquals(-1, gateway.starts.single().subtitleStreamIndex)
        assertEquals(null, gateway.starts.single().audioStreamIndex)
        assertEquals(1, asked.size)
    }

    @Test
    fun aSubtitleWorkedOutByTheServersRuleIsNotReportedAsTheViewers() = runTest {
        val gateway = Gateway().apply {
            outcomes += ClientResult.Success(PlayOutcome.Play(decision(PlayMethod.Transcode, subtitleIndex = 3)))
            outcomes += ClientResult.Success(PlayOutcome.Play(decision(sessionId = "session-two", subtitleIndex = 3)))
        }
        val session = PlaybackSession(gateway, Output(), backgroundScope, "en", trackCarry = { _, _, _ ->
            TrackCarry.Choice(audioIndex = 1, subtitleIndex = -1, subtitleComputed = true)
        })
        session.start(0)
        runCurrent()
        assertEquals(1, gateway.requests[1].audioStreamIndex)
        assertEquals(-1, gateway.requests[1].subtitleStreamIndex)
        assertEquals(-1, session.state.value.subtitleIndex)
        session.plays()
        runCurrent()
        // The carried audio is the viewer's; the subtitle the rule gave it plays like a default and is left out.
        assertEquals(1, gateway.starts.single().audioStreamIndex)
        assertEquals(null, gateway.starts.single().subtitleStreamIndex)
    }

    @Test
    fun theRulesNoSubtitleLetsSystemCaptionsFillItAsTheServersNullWould() = runTest {
        val gateway = Gateway().apply {
            outcomes += ClientResult.Success(PlayOutcome.Play(decision(PlayMethod.Transcode, subtitleIndex = 3)))
            outcomes += ClientResult.Success(PlayOutcome.Play(decision(sessionId = "session-two", subtitleIndex = 3)))
            caption = 3
        }
        val session = PlaybackSession(gateway, Output(), backgroundScope, "en", trackCarry = { _, _, _ ->
            TrackCarry.Choice(audioIndex = 1, subtitleIndex = -1, subtitleComputed = true)
        })
        session.start(0)
        runCurrent()
        assertEquals(3, gateway.requests[1].subtitleStreamIndex)
        session.plays()
        runCurrent()
        assertEquals(null, gateway.starts.single().subtitleStreamIndex)
    }

    @Test
    fun failedCarryPlaysTheFirstAnswerAndBackDuringTheLookupOpensNothing() = runTest {
        val gateway = Gateway().apply {
            outcomes += ClientResult.Success(PlayOutcome.Play(decision(PlayMethod.Transcode, subtitleIndex = 3)))
            outcomes += ClientResult.Failure(ClientError(ErrorKind.NETWORK, "Offline"))
        }
        val output = Output()
        val session = PlaybackSession(gateway, output, backgroundScope, "en", trackCarry = { _, _, _ ->
            TrackCarry.Choice(subtitleIndex = -1)
        })
        session.start(0)
        runCurrent()
        // The carried request failed: the episode plays its own first answer, and nothing became the viewer's.
        assertEquals(2, gateway.requests.size)
        assertEquals(1, output.opens)
        assertEquals(null, session.state.value.error)
        assertEquals(3, session.state.value.subtitleIndex)
        assertTrue(gateway.encodes.isEmpty())
        assertTrue(gateway.stops.isEmpty())
        session.plays()
        runCurrent()
        assertEquals(null, gateway.starts.single().subtitleStreamIndex)

        val lookup = CompletableDeferred<TrackCarry.Choice?>()
        val closing = Gateway().apply {
            outcomes += ClientResult.Success(PlayOutcome.Play(decision(PlayMethod.Transcode, subtitleIndex = 3)))
        }
        val closingOutput = Output()
        val leaving = PlaybackSession(closing, closingOutput, backgroundScope, "en", trackCarry = { _, _, _ -> lookup.await() })
        leaving.start(0)
        runCurrent()
        leaving.close()
        lookup.complete(TrackCarry.Choice(subtitleIndex = -1))
        runCurrent()
        // Back while the lookup ran: no second request, nothing opened after release, the first encode is let go.
        assertEquals(1, closing.requests.size)
        assertEquals(0, closingOutput.opens)
        assertEquals("session-one", closing.encodes.first())
    }

    @Test
    fun carryThatChangesNothingKeepsTheFirstPreparationAndHandoffTracksSkipIt() = runTest {
        val gateway = Gateway().apply { outcomes += ClientResult.Success(PlayOutcome.Play(decision(subtitleIndex = 3))) }
        val output = Output()
        var asked = 0
        val session = PlaybackSession(gateway, output, backgroundScope, "en", trackCarry = { _, _, _ ->
            asked++
            TrackCarry.Choice()
        })
        session.start(0)
        runCurrent()
        assertEquals(1, asked)
        assertEquals(1, gateway.requests.size)
        assertEquals(1, output.opens)
        session.plays()
        runCurrent()
        assertEquals(null, gateway.starts.single().subtitleStreamIndex)
        assertEquals(null, gateway.starts.single().audioStreamIndex)

        val handoff = Gateway().apply { outcomes += ClientResult.Success(PlayOutcome.Play(decision(subtitleIndex = 3))) }
        var handoffAsked = 0
        val resumed = PlaybackSession(handoff, Output(), backgroundScope, "en", trackCarry = { _, _, _ ->
            handoffAsked++
            TrackCarry.Choice(audioIndex = 1)
        })
        resumed.start(0, PlaybackStartTracks("source-one", null, 3))
        runCurrent()
        assertEquals(0, handoffAsked)
        assertEquals(1, handoff.requests.size)
    }

    @Test
    fun naturalEndMarksPlayedAfterStopBeforeRefreshAndNextEvenWithBogusRuntime() = runTest {
        val chosen = decision(runtime = 42_949_822_950_000)
        val gateway = Gateway().apply {
            outcomes += ClientResult.Success(PlayOutcome.Play(chosen))
            stopGate = CompletableDeferred()
            playedGate = CompletableDeferred()
        }
        val output = Output()
        val session = PlaybackSession(gateway, output, backgroundScope, "en", onFinished = { gateway.events += "refresh" })
        session.start(0)
        runCurrent()
        session.plays()
        runCurrent()
        output.snapshot = PlaybackPosition(60_000, false)
        session.ended(chosen)
        session.close { gateway.events += "next" }
        runCurrent()
        assertEquals(listOf("start", "progress"), gateway.events)
        gateway.stopGate!!.complete(Unit)
        runCurrent()
        assertEquals(listOf("start", "progress", "stop"), gateway.events)
        gateway.playedGate!!.complete(Unit)
        runCurrent()
        assertEquals(listOf("start", "progress", "stop", "played", "refresh", "next"), gateway.events)
        assertEquals(600_000_000L, gateway.stops.single().positionTicks)
    }

    @Test
    fun nativeTranscodeBufferingReleasesOutputAtFortyFiveSeconds() = runTest {
        val chosen = decision(method = PlayMethod.Transcode)
        val gateway = Gateway().apply { outcomes += ClientResult.Success(PlayOutcome.Play(chosen)) }
        val output = Output()
        val session = PlaybackSession(gateway, output, backgroundScope, "en")
        session.start(0)
        runCurrent()
        session.buffering(true, chosen)
        runCurrent()
        advanceTimeBy(44_999)
        runCurrent()
        assertFalse(output.released)
        advanceTimeBy(1)
        runCurrent()
        assertTrue(output.released)
        assertFalse("played" in gateway.events)
        session.close()
        runCurrent()
    }

    @Test
    fun stopBackErrorsAndGiveUpNeverMarkPlayedAndStaleEndCannotFinishReplacement() = runTest {
        for (exit in listOf("stop", "back", "error", "give-up", "stale")) {
            val chosen = decision()
            val gateway = Gateway().apply { outcomes += ClientResult.Success(PlayOutcome.Play(chosen)) }
            val session = PlaybackSession(gateway, Output(), backgroundScope, "en")
            session.start(0)
            runCurrent()
            session.plays()
            runCurrent()
            when (exit) {
                "error" -> session.failed(false, chosen)
                "give-up" -> {
                    session.buffering(true, chosen)
                    advanceTimeBy(45_000)
                }
                "stale" -> session.ended(decision(sessionId = "old"))
            }
            runCurrent()
            if (exit == "error" || exit == "give-up") session.ended(chosen)
            session.close()
            runCurrent()
            assertFalse("played" in gateway.events, exit)
        }
    }

    @Test
    fun naturalEndReportsImmediatelyWithoutNavigationAndDuplicateEndDoesNotMarkTwice() = runTest {
        val chosen = decision()
        val gateway = Gateway().apply { outcomes += ClientResult.Success(PlayOutcome.Play(chosen)) }
        val session = PlaybackSession(gateway, Output(), backgroundScope, "en")
        session.start(0)
        runCurrent()
        session.plays()
        runCurrent()
        session.ended(chosen)
        session.ended(chosen)
        runCurrent()
        assertEquals(listOf("start", "progress", "stop", "played"), gateway.events)
        session.close()
        runCurrent()
        assertEquals(1, gateway.stops.size)
        assertEquals(1, gateway.events.count { it == "played" })
    }

    @Test
    fun naturalEndRetriesTransientReportsButDoesNotMarkPlayedBeforeAnAcknowledgedStop() = runTest {
        for (failures in listOf(1, 2)) {
            val chosen = decision()
            val gateway = Gateway().apply {
                outcomes += ClientResult.Success(PlayOutcome.Play(chosen))
                stopFailures = failures
                playedFailures = 1
            }
            val session = PlaybackSession(gateway, Output(), backgroundScope, "en")
            session.start(0)
            runCurrent()
            session.plays()
            runCurrent()
            session.ended(chosen)
            session.close()
            runCurrent()
            assertEquals(2, gateway.events.count { it == "stop" })
            assertEquals(if (failures == 1) 2 else 0, gateway.events.count { it == "played" })
            if (failures == 2) assertEquals("Offline", session.state.value.reportError)
        }
    }

    @Test
    fun nextEpisodeCannotStartUntilFinalStopAndEncodeCleanupComplete() = runTest {
        val gateway = Gateway().apply {
            outcomes += ClientResult.Success(PlayOutcome.Play(decision(PlayMethod.Transcode)))
            stopGate = CompletableDeferred()
        }
        val output = Output()
        var starts = 0
        val session = PlaybackSession(gateway, output, backgroundScope, "en")
        session.start(0)
        runCurrent()
        session.plays()
        runCurrent()
        output.snapshot = PlaybackPosition(95_000, false)
        session.close {
            gateway.events += "next-start"
            starts++
        }
        session.close { starts++ }
        runCurrent()
        assertTrue(output.released)
        assertEquals(0, starts)
        assertTrue(gateway.stops.isEmpty())
        gateway.stopGate!!.complete(Unit)
        runCurrent()
        assertEquals(1, starts)
        assertEquals(listOf("progress", "stop", "delete", "next-start"), gateway.events.takeLast(4))
        assertEquals(950_000_000, gateway.stops.single().positionTicks)
    }

    @Test
    fun serverSubtitleDefaultIsUsedAndOffIsRememberedInFinalProgressBeforeStop() = runTest {
        val chosen = decision(subtitleIndex = 3)
        val gateway = Gateway().apply { outcomes += ClientResult.Success(PlayOutcome.Play(chosen)) }
        val output = Output()
        val session = PlaybackSession(gateway, output, backgroundScope, "fr")
        session.start(0)
        runCurrent()
        session.plays()
        runCurrent()
        assertEquals(null, gateway.starts.single().audioStreamIndex)
        assertEquals(null, gateway.starts.single().subtitleStreamIndex)
        session.select(MediaStreamType.Audio, 1)
        session.select(MediaStreamType.Subtitle, -1)
        runCurrent()
        assertEquals(1, gateway.progresses.last().audioStreamIndex)
        assertEquals(-1, gateway.progresses.last().subtitleStreamIndex)
        session.close()
        runCurrent()
        assertEquals(1, gateway.requests.size)
        assertEquals(1, gateway.progresses.last().audioStreamIndex)
        assertEquals(-1, gateway.progresses.last().subtitleStreamIndex)
        assertEquals(listOf("progress", "stop"), gateway.events.takeLast(2))
    }

    @Test
    fun startPeriodicPauseSeekTrackAndStopReportsUseHundredNanosecondTicks() = runTest {
        val gateway = Gateway().apply { outcomes += ClientResult.Success(PlayOutcome.Play(decision())) }
        val output = Output()
        val session = PlaybackSession(gateway, output, backgroundScope, "en")
        session.start(90_000)
        runCurrent()
        assertEquals(90.seconds, gateway.requests.single().startPosition)
        assertEquals(2, session.state.value.audioIndex) // server preference beats device locale
        assertEquals(-1, session.state.value.subtitleIndex)
        session.plays()
        session.plays()
        runCurrent()
        assertEquals(1, gateway.starts.size)
        assertEquals(900_000_000L, gateway.starts.single().positionTicks)
        advanceTimeBy(9_999)
        runCurrent()
        assertTrue(gateway.progresses.isEmpty())
        output.snapshot = PlaybackPosition(100_000, false)
        advanceTimeBy(1)
        runCurrent()
        assertEquals(1_000_000_000L, gateway.progresses.single().positionTicks)
        output.snapshot = PlaybackPosition(100_250, true)
        session.progress()
        runCurrent()
        assertTrue(gateway.progresses.last().isPaused)
        assertEquals(1_002_500_000L, gateway.progresses.last().positionTicks)
        output.snapshot = PlaybackPosition(145_000, true)
        session.progress()
        runCurrent()
        assertEquals(1_450_000_000L, gateway.progresses.last().positionTicks)
        session.select(MediaStreamType.Subtitle, 3)
        runCurrent()
        assertEquals(3, gateway.progresses.last().subtitleStreamIndex)
        assertEquals(1, gateway.requests.size) // direct track switch remains local
        output.snapshot = PlaybackPosition(146_000, true)
        session.close()
        session.close()
        runCurrent()
        assertEquals(1, gateway.stops.size)
        assertEquals(1_460_000_000L, gateway.stops.single().positionTicks)
        assertEquals(null, gateway.progresses.last().audioStreamIndex)
        assertEquals(3, gateway.progresses.last().subtitleStreamIndex)
        assertEquals(listOf("progress", "stop"), gateway.events.takeLast(2))
        assertTrue(gateway.encodes.isEmpty())
        assertTrue(output.released)
        val count = gateway.progresses.size
        advanceTimeBy(30_000)
        runCurrent()
        assertEquals(count, gateway.progresses.size)
    }

    @Test
    fun transcodeTrackChangeStopsOnlyOldEncodeAndPreservesPositionAndPause() = runTest {
        val gateway = Gateway().apply {
            outcomes += ClientResult.Success(PlayOutcome.Play(decision(PlayMethod.Transcode)))
            outcomes += ClientResult.Success(PlayOutcome.Play(decision(PlayMethod.Transcode, "session-two")))
        }
        val output = Output()
        val session = PlaybackSession(gateway, output, backgroundScope, "en")
        session.start(0)
        runCurrent()
        session.plays()
        runCurrent()
        output.snapshot = PlaybackPosition(42_125, true)
        session.select(MediaStreamType.Audio, 1)
        runCurrent()
        assertEquals(42_125L, gateway.requests.last().startPosition.inWholeMilliseconds)
        assertEquals(1, gateway.requests.last().audioStreamIndex)
        assertEquals(-1, gateway.requests.last().subtitleStreamIndex)
        assertEquals(listOf("session-one"), gateway.encodes)
        assertEquals(listOf("start", "delete"), gateway.events)
        assertEquals(PlaybackPosition(42_125, true), output.snapshot)
        session.plays()
        runCurrent()
        session.close()
        runCurrent()
        assertEquals(listOf("session-one", "session-two"), gateway.encodes)
        assertEquals(1, gateway.starts.size)
        assertEquals(1, gateway.stops.size)
    }

    @Test
    fun directFailureRetriesOnceWithCopyDisabledAtRequestedResumePosition() = runTest {
        val gateway = Gateway().apply {
            outcomes += ClientResult.Success(PlayOutcome.Play(decision()))
            outcomes += ClientResult.Success(PlayOutcome.Play(decision(PlayMethod.Transcode, "fallback")))
        }
        val output = Output()
        val session = PlaybackSession(gateway, output, backgroundScope, "en")
        session.start(120_000)
        runCurrent()
        output.snapshot = PlaybackPosition(0, false) // decoder never started
        session.failed(true)
        runCurrent()
        val retry = gateway.requests.last()
        assertFalse(retry.enableDirectPlay)
        assertFalse(retry.enableDirectStream)
        assertFalse(retry.allowVideoStreamCopy)
        assertEquals(120.seconds, retry.startPosition)
        assertEquals(2, output.opens)
        session.failed(true)
        runCurrent()
        assertEquals(2, gateway.requests.size)
        assertNotNull(session.state.value.error)
        assertEquals(listOf("fallback"), gateway.encodes)
        session.close()
        runCurrent()
        assertEquals(1, gateway.stops.size)
    }

    @Test
    fun queuedOldPlayerCallbacksCannotStartOrFailTheReplacementDecision() = runTest {
        val old = decision()
        val replacement = decision(PlayMethod.Transcode, "replacement")
        val gateway = Gateway().apply {
            outcomes += ClientResult.Success(PlayOutcome.Play(old))
            outcomes += ClientResult.Success(PlayOutcome.Play(replacement))
        }
        val output = Output().apply { locallySwitchable = false }
        val session = PlaybackSession(gateway, output, backgroundScope, "en")
        session.start(0)
        runCurrent()
        val gate = CompletableDeferred<Unit>()
        gateway.gate = gate
        session.select(MediaStreamType.Subtitle, 3)
        runCurrent() // replacement PlaybackInfo is suspended
        session.plays(old)
        session.failed(true, old)
        session.progress(old)
        gate.complete(Unit)
        runCurrent()
        assertTrue(gateway.starts.isEmpty())
        assertTrue(gateway.encodes.isEmpty())
        assertEquals(2, gateway.requests.size)
        assertEquals(null, session.state.value.error)
        assertTrue(session.state.value.preparing)
        session.plays(replacement)
        runCurrent()
        assertEquals("replacement", gateway.starts.single().playSessionId)
        session.close()
        runCurrent()
    }

    @Test
    fun synchronousPlayerInitializationFailureGetsOneFallbackThenClearError() = runTest {
        val gateway = Gateway().apply {
            outcomes += ClientResult.Success(PlayOutcome.Play(decision()))
            outcomes += ClientResult.Success(PlayOutcome.Play(decision(PlayMethod.Transcode, "fallback")))
        }
        val output = Output().apply { openThrows = true }
        val session = PlaybackSession(gateway, output, backgroundScope, "en")
        session.start(15_000)
        runCurrent()
        assertEquals(2, gateway.requests.size)
        assertNotNull(session.state.value.error)
        assertFalse(session.state.value.preparing)
        assertEquals(listOf("fallback"), gateway.encodes)
        session.close()
        runCurrent()
    }

    @Test
    fun negotiationFailureIsClearAndDoesNotReportAnInventedSession() = runTest {
        val gateway = Gateway().apply {
            outcomes += ClientResult.Failure(ClientError(ErrorKind.NETWORK, "Server unreachable"))
        }
        val session = PlaybackSession(gateway, Output(), backgroundScope, "en")
        session.start(0)
        runCurrent()
        // A request that never got an answer says the server was not reached (area A, P-1), not the transport's own words.
        assertEquals(PLAYBACK_SERVER_UNREACHED, session.state.value.error)
        session.close()
        runCurrent()
        assertTrue(gateway.stops.isEmpty())
    }

    @Test
    fun exitWhilePlaybackInfoIsPendingCleansUpEncodeWithoutOpeningPlayer() = runTest {
        val gate = CompletableDeferred<Unit>()
        val gateway = Gateway().apply {
            this.gate = gate
            outcomes += ClientResult.Success(PlayOutcome.Play(decision(PlayMethod.Transcode)))
        }
        val output = Output()
        val session = PlaybackSession(gateway, output, backgroundScope, "en")
        session.start(0)
        runCurrent()
        session.close()
        gate.complete(Unit)
        runCurrent()
        assertEquals(0, output.opens)
        assertEquals(listOf("session-one"), gateway.encodes)
        assertTrue(gateway.stops.isEmpty(), "Nothing played, so there is no place to tell the server")
    }

    @Test
    fun routeChangeRepreparesWithCurrentStreamChoices() = runTest {
        val gateway = Gateway().apply {
            repeat(2) { outcomes += ClientResult.Success(PlayOutcome.Play(decision())) }
        }
        val output = Output()
        val session = PlaybackSession(gateway, output, backgroundScope, "en")
        session.start(0)
        runCurrent()
        session.plays()
        runCurrent()
        output.snapshot = PlaybackPosition(73_000, false)
        session.routeChanged()
        runCurrent()
        assertEquals(73.seconds, gateway.requests.last().startPosition)
        assertEquals(2, gateway.requests.last().audioStreamIndex)
        session.close()
        runCurrent()
    }

    @Test
    fun aRouteChangeQueuedBehindATrackSwitchIsServedByItsPreparation() = runTest {
        val gateway = Gateway().apply {
            repeat(4) { outcomes += ClientResult.Success(PlayOutcome.Play(decision())) }
        }
        val output = Output().apply { locallySwitchable = false }
        val session = PlaybackSession(gateway, output, backgroundScope, "en")
        session.start(0)
        runCurrent()
        session.plays()
        runCurrent()
        // Hold the queue in one route change's preparation, then queue a server-side audio switch and a second route
        // change behind it. The switch's preparation starts after the second change was asked for, so it already reads
        // that route: the second change must not prepare the stream again.
        val held = CompletableDeferred<Unit>()
        gateway.gate = held
        session.routeChanged()
        runCurrent()
        assertEquals(2, gateway.requests.size)
        session.select(MediaStreamType.Audio, 1)
        session.routeChanged()
        gateway.gate = null
        held.complete(Unit)
        runCurrent()
        assertEquals(3, gateway.requests.size)
        assertEquals(1, gateway.requests.last().audioStreamIndex)
        // A change asked for after that preparation still runs.
        session.routeChanged()
        runCurrent()
        assertEquals(4, gateway.requests.size)
        session.close()
        runCurrent()
    }

    @Test fun everyCloseMarksProgressPendingBeforeNavigationAndReportCompletion() = runTest {
        for (failure in listOf(false, true)) {
            val gateway = Gateway().apply { outcomes += ClientResult.Success(PlayOutcome.Play(decision())) }
            val events = mutableListOf<String>()
            val session = PlaybackSession(
                gateway,
                Output(),
                backgroundScope,
                "en",
                onCompletionPending = { _, _ -> events += "pending" },
                onFinished = { events += "fresh" }
            )
            session.start(0)
            runCurrent()
            session.plays()
            runCurrent()
            if (failure) {
                session.failed(false)
                runCurrent()
            }
            gateway.stopGate = CompletableDeferred()
            finishPlayback(session) { events += "navigation" }
            assertEquals(listOf("pending", "navigation"), events, "Back/system/failure close must synchronously guard stale progress")
            gateway.stopGate!!.complete(Unit)
            runCurrent()
            assertEquals(listOf("pending", "navigation", "fresh"), events)
        }
    }

    @Test fun closeBeforeSetupFinishesAlwaysReleasesItsPendingGuard() = runTest {
        val events = mutableListOf<String>()
        val session = PlaybackSession(
            Gateway(),
            Output(),
            backgroundScope,
            "en",
            onCompletionPending = { _, _ -> events += "pending" },
            onFinished = { events += "fresh" }
        )
        session.close()
        assertEquals(listOf("pending"), events)
        runCurrent()
        assertEquals(listOf("pending", "fresh"), events)
    }

    @Test fun reentrantDisposalCannotArmOrFinishTheSameExitTwice() = runTest {
        var pending = 0
        var finished = 0
        lateinit var session: PlaybackSession
        session = PlaybackSession(
            Gateway(),
            Output(),
            backgroundScope,
            "en",
            onCompletionPending = { _, _ ->
                pending++
                session.close()
            },
            onFinished = { finished++ }
        )
        session.close()
        runCurrent()
        assertEquals(1, pending)
        assertEquals(1, finished)
    }

    /** The other rows of What to play stay on what the app worked out, and that is nobody's preference. */
    @Test
    fun onlyTheRowTheViewerChangedIsReportedAsTheirs() = runTest {
        val gateway = Gateway().apply { outcomes += ClientResult.Success(PlayOutcome.Play(decision())) }
        val session = PlaybackSession(gateway, Output(), backgroundScope, "en")
        session.start(0, PlaybackStartTracks("source-one", 1, -1, audioChosen = true, subtitleChosen = false))
        runCurrent()
        assertEquals(-1, gateway.requests.single().subtitleStreamIndex, "It still plays as the page said")
        session.plays()
        runCurrent()
        assertEquals(1, gateway.starts.single().audioStreamIndex)
        assertEquals(null, gateway.starts.single().subtitleStreamIndex)
        session.close()
        runCurrent()
    }

    @Test
    fun aPickIsToldOnceItHasPlayedAndNeverWhenItFails() = runTest {
        val picked = mutableListOf<PlayChoice>()
        val gateway = Gateway().apply { repeat(3) { outcomes += ClientResult.Success(PlayOutcome.Play(decision())) } }
        val output = Output().apply { locallySwitchable = false }
        val session = PlaybackSession(gateway, output, backgroundScope, "en", onPicked = { picked += it })
        session.start(0, PlaybackStartTracks("source-one", 2, -1, audioChosen = false, subtitleChosen = false))
        runCurrent()
        session.plays()
        runCurrent()

        session.select(MediaStreamType.Audio, 1)
        runCurrent()
        session.plays()
        session.progress()
        runCurrent()
        assertTrue(picked.isEmpty(), "Opened, but nothing of it has played")
        output.snapshot = PlaybackPosition(5_000, false)
        session.progress()
        runCurrent()
        assertEquals(1, picked.single().audioIndex)
        assertTrue(picked.single().audioPicked)
        assertFalse(picked.single().subtitlePicked, "Only audio was picked")

        // The next pick can't be opened, not even by the server.
        gateway.outcomes += ClientResult.Success(PlayOutcome.Play(decision(PlayMethod.Transcode)))
        session.select(MediaStreamType.Subtitle, 3)
        runCurrent()
        repeat(3) {
            session.failed(true)
            runCurrent()
        }
        assertNotNull(session.state.value.error)
        session.close()
        runCurrent()
        assertEquals(1, picked.size, "A pick that never played would fail again next time")
    }

    /** The film plays on without a subtitle whose file never comes, which used to look like a pick that worked. */
    @Test
    fun aSubtitleThatNeverArrivesIsNotRemembered() = runTest {
        for (leave in listOf(false, true)) {
            val picked = mutableListOf<PlayChoice>()
            val gateway = Gateway().apply { outcomes += ClientResult.Success(PlayOutcome.Play(decision())) }
            val output = Output().apply { subtitleArrived = false }
            val session = PlaybackSession(gateway, output, backgroundScope, "en", onPicked = { picked += it })
            session.start(0, PlaybackStartTracks("source-one", 2, -1, audioChosen = false, subtitleChosen = false))
            runCurrent()
            session.plays()
            session.select(MediaStreamType.Subtitle, 3)
            runCurrent()
            output.snapshot = PlaybackPosition(30_000, false)
            session.progress()
            runCurrent()
            assertTrue(picked.isEmpty(), "Its file hasn't come")
            if (leave) {
                session.close()
                runCurrent()
                assertTrue(picked.isEmpty(), "Nor did it by the end")
                continue
            }
            session.select(MediaStreamType.Audio, 1)
            runCurrent()
            output.snapshot = PlaybackPosition(60_000, false)
            session.progress()
            runCurrent()
            assertEquals(1, picked.single().audioIndex, "The sound picked meanwhile did play")
            assertTrue(picked.single().audioPicked)
            assertEquals(-1, picked.single().subtitleIndex, "Beside the subtitles from before")
            assertFalse(picked.single().subtitlePicked)
            output.subtitleArrived = true
            session.progress()
            runCurrent()
            assertEquals(3, picked.last().subtitleIndex, "Late, but it came")
            assertTrue(picked.last().subtitlePicked)
            session.close()
            runCurrent()
            assertEquals(2, picked.size)
        }
    }

    @Test
    fun leavingRightAfterAPickKeepsIt() = runTest {
        val picked = mutableListOf<PlayChoice>()
        val gateway = Gateway().apply { outcomes += ClientResult.Success(PlayOutcome.Play(decision())) }
        val session = PlaybackSession(gateway, Output(), backgroundScope, "en", onPicked = { picked += it })
        session.start(0)
        runCurrent()
        session.plays()
        // The row that is already playing counts too: it becomes the viewer's own.
        session.select(MediaStreamType.Subtitle, -1)
        session.select(MediaStreamType.Audio, 1)
        runCurrent()
        session.close()
        runCurrent()
        assertEquals(1, picked.single().audioIndex)
        assertEquals(-1, picked.single().subtitleIndex)
        assertTrue(picked.single().audioPicked && picked.single().subtitlePicked)
    }

    @Test
    fun aDownloadedSubtitleReplacesTheChoiceMadeBeforeIt() = runTest {
        val picked = mutableListOf<PlayChoice>()
        val gateway = Gateway().apply { repeat(2) { outcomes += ClientResult.Success(PlayOutcome.Play(decision())) } }
        val output = Output()
        val session = PlaybackSession(gateway, output, backgroundScope, "en", onPicked = { picked += it })
        session.start(0, PlaybackStartTracks("source-one", 2, -1))
        runCurrent()
        session.plays()
        runCurrent()
        session.adoptDownloadedSubtitle(2, 3)
        runCurrent()
        session.plays()
        runCurrent()
        assertTrue(picked.isEmpty())
        output.snapshot = PlaybackPosition(5_000, false)
        session.progress()
        runCurrent()
        assertEquals(3, picked.single().subtitleIndex)
        assertTrue(picked.single().subtitlePicked)
        session.close()
        runCurrent()
    }
}
