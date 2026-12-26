/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package app.pictureshow

import app.pictureshow.core.ClientResult
import app.pictureshow.core.playback.MediaSourceInfo
import app.pictureshow.core.playback.MediaStreamType
import app.pictureshow.core.playback.PlayDecision
import app.pictureshow.core.playback.PlayMethod
import app.pictureshow.core.playback.PlayOutcome
import app.pictureshow.core.playback.PlaybackProgressInfo
import app.pictureshow.core.playback.PlaybackRequest
import app.pictureshow.core.playback.PlaybackStopInfo
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

class StartPositionRecoveryTest {
    @Test
    fun unseekableSourceReturningZeroRetriesAtRequestedPositionBeforeReportingAStart() = runTest {
        val gateway = Gateway()
        val output = Output()
        val session = PlaybackSession(gateway, output, backgroundScope, "en")
        session.start(160_000)
        runCurrent()
        val direct = session.state.value.decision
        output.snapshot = PlaybackPosition(0, false)
        session.plays(direct)
        runCurrent()
        assertEquals(listOf(160_000L, 160_000L), gateway.requests.map { it.startPosition.inWholeMilliseconds })
        assertFalse(gateway.requests.last().enableDirectPlay)
        assertFalse(gateway.requests.last().enableDirectStream)
        assertFalse(gateway.requests.last().allowVideoStreamCopy)
        assertTrue(gateway.starts.isEmpty(), "Never tell the server that playback began at zero")
        assertTrue(gateway.stops.isEmpty(), "A replacement stays one viewing")
        session.plays(direct) // The old callback cannot start or replace the new viewing.
        session.plays()
        runCurrent()
        assertEquals(1, gateway.starts.size)
        assertEquals(1_600_000_000, gateway.starts.single().positionTicks)
        session.close()
        runCurrent()
        assertEquals(1, gateway.stops.size)
    }

    @Test
    fun longInitialSeekFallsBackOnceButOrdinaryPlaybackBufferingDoesNotChangeRoute() = runTest {
        val gateway = Gateway()
        val output = Output()
        val session = PlaybackSession(gateway, output, backgroundScope, "en")
        session.start(160_000)
        runCurrent()
        val old = session.state.value.decision
        session.buffering(true, old)
        advanceTimeBy(10_000)
        runCurrent()
        assertEquals(2, gateway.requests.size, "A file with only an initial sync sample must not spend 45 seconds decoding locally")
        assertEquals(160_000L, gateway.requests.last().startPosition.inWholeMilliseconds)
        val replacement = assertNotNull(session.state.value.decision)
        assertEquals(ConvertedAfter.SlowStart, session.state.value.converted, "The server's reasons don't say this")
        session.buffering(true, old)
        advanceTimeBy(45_000)
        runCurrent()
        assertNull(session.state.value.error, "Retired-source deadlines must not fail the replacement")
        session.plays(replacement)
        runCurrent()
        session.buffering(true, replacement)
        advanceTimeBy(45_000)
        runCurrent()
        assertNotNull(session.state.value.error)
        assertEquals(2, gateway.requests.size, "A later stall must not create a retry loop")
        session.close()
        runCurrent()
    }

    @Test
    fun replacementThatAlsoIgnoresStartShowsErrorAndCannotCompleteTheItem() = runTest {
        val gateway = Gateway()
        val output = Output()
        val session = PlaybackSession(gateway, output, backgroundScope, "en")
        session.start(160_000)
        runCurrent()
        output.snapshot = PlaybackPosition(0, false)
        session.plays()
        runCurrent()
        output.snapshot = PlaybackPosition(0, false)
        session.plays()
        runCurrent()
        assertNotNull(session.state.value.error)
        assertEquals(1, output.appPauses, "The error's pause is the app's, not the viewer's")
        assertTrue(gateway.starts.isEmpty())
        assertEquals(2, gateway.requests.size)
        assertTrue(gateway.stops.single().failed)
        session.ended()
        runCurrent()
        assertEquals(0, gateway.played)
        session.close()
        runCurrent()
        assertEquals(1, gateway.stops.size)
    }

    /** Every way out before the first picture. The place the server has must stand, whatever this viewing was asked to start at. */
    @Test
    fun leavingBeforeAnythingPlayedTellsTheServerNoPlace() = runTest {
        for (start in listOf(0L, 160_000L)) {
            for (exit in listOf("back", "back-while-asking", "next", "audio-then-back", "quality-then-back", "seek-then-back")) {
                val gateway = Gateway()
                val output = Output()
                var left = false
                val session = PlaybackSession(gateway, output, backgroundScope, "en")
                if (exit == "back-while-asking") gateway.answer = CompletableDeferred()
                session.start(start)
                runCurrent()
                // A player that hasn't got anywhere yet says zero.
                output.snapshot = PlaybackPosition(0, false)
                when (exit) {
                    "audio-then-back" -> session.select(MediaStreamType.Audio, 2)
                    "quality-then-back" -> session.routeChanged()
                    "seek-then-back" -> session.seek(5_000)
                }
                runCurrent()
                if (exit == "next") session.closeForNext({ true }) { left = true } else session.close { left = true }
                gateway.answer?.complete(Unit)
                runCurrent()
                assertTrue(gateway.starts.isEmpty(), exit)
                assertTrue(gateway.stops.isEmpty(), "$exit from $start: ${gateway.stops}")
                assertEquals(0, gateway.played, exit)
                assertTrue(left, exit)
            }
        }
    }

    /** Home while it loads, or a group that opens it paused: ready, and not a moment of it has played. */
    @Test
    fun aTitleThatWasReadyButNeverPlayedKeepsItsPlace() = runTest {
        for (exit in listOf("back", "next", "audio-then-back", "seek-then-back")) {
            val gateway = Gateway()
            val output = Output()
            val session = PlaybackSession(gateway, output, backgroundScope, "en")
            session.start(150_000)
            runCurrent()
            output.snapshot = PlaybackPosition(150_000, true)
            session.ready()
            runCurrent()
            if (exit == "audio-then-back") session.select(MediaStreamType.Audio, 2)
            if (exit == "seek-then-back") session.seek(5_000)
            advanceTimeBy(25_000)
            runCurrent()
            if (exit == "next") session.closeForNext({ true }) {} else session.close()
            runCurrent()
            assertTrue(gateway.starts.isEmpty(), exit)
            assertTrue(gateway.stops.isEmpty(), "$exit: ${gateway.stops}")
            assertEquals(0, gateway.progress, exit)
            assertEquals(0, gateway.played, exit)
        }
    }

    @Test
    fun aTitleOpenedPausedIsReportedFromTheMomentItPlays() = runTest {
        val gateway = Gateway()
        val output = Output()
        val session = PlaybackSession(gateway, output, backgroundScope, "en")
        session.start(150_000)
        runCurrent()
        output.snapshot = PlaybackPosition(150_000, true)
        session.ready()
        advanceTimeBy(25_000)
        runCurrent()
        assertTrue(gateway.starts.isEmpty())
        output.snapshot = PlaybackPosition(150_250, false)
        session.moved()
        runCurrent()
        assertEquals(1_502_500_000, gateway.starts.single().positionTicks)
        output.snapshot = PlaybackPosition(170_000, false)
        session.close()
        runCurrent()
        assertEquals(1_700_000_000, gateway.stops.single().positionTicks)
    }

    /** The server ends a conversion nobody speaks for after a minute, and nothing is reported while it hasn't played. */
    @Test
    fun aPausedConversionIsKeptAliveUntilItPlaysAndStillEndedOnLeaving() = runTest {
        val gateway = Gateway()
        val output = Output()
        val session = PlaybackSession(gateway, output, backgroundScope, "en")
        session.start(150_000)
        runCurrent()
        session.routeChanged() // Now the server converts it.
        runCurrent()
        val converted = assertNotNull(session.state.value.decision)
        assertEquals(PlayMethod.Transcode, converted.method)
        output.snapshot = PlaybackPosition(150_000, true)
        session.ready()
        advanceTimeBy(55_000)
        runCurrent()
        assertTrue(gateway.kept.size >= 5 && gateway.kept.all { it == converted.playSessionId }, gateway.kept.toString())
        session.moved()
        runCurrent()
        val spoken = gateway.kept.size
        advanceTimeBy(25_000)
        runCurrent()
        assertEquals(spoken, gateway.kept.size, "Progress says it from then on")
        session.close()
        runCurrent()
        assertTrue(converted.playSessionId in gateway.ended)
    }

    @Test
    fun aClipShorterThanALookAtItsClockStillPlayed() = runTest {
        val gateway = Gateway()
        val session = PlaybackSession(gateway, Output(), backgroundScope, "en")
        session.start(0)
        runCurrent()
        session.ready()
        assertTrue(session.ended())
        runCurrent()
        assertEquals(1, gateway.starts.size)
        assertEquals(1, gateway.stops.size)
        assertEquals(1, gateway.played)
    }

    @Test
    fun aStartThatFailsOnlyEverReportsAFailure() = runTest {
        for (way in listOf("error", "silent")) {
            val gateway = Gateway(setOf(1, 2))
            val output = Output().apply { if (way == "silent") arrived = 0 }
            val session = PlaybackSession(gateway, output, backgroundScope, "en")
            session.start(160_000)
            runCurrent()
            output.snapshot = PlaybackPosition(0, false)
            if (way == "error") session.failed(false) else session.buffering(true)
            advanceTimeBy(46_000)
            runCurrent()
            if (way == "silent") {
                session.buffering(true)
                advanceTimeBy(46_000)
                runCurrent()
            }
            assertNotNull(session.state.value.error, way)
            session.close()
            runCurrent()
            assertTrue(gateway.stops.all { it.failed }, "$way: the server changes no place on a failed stop")
        }
    }

    @Test
    fun leavingWhileAnotherStreamIsAskedForKeepsThePlaceOfTheSwitch() = runTest {
        val gateway = Gateway()
        val output = Output()
        val session = PlaybackSession(gateway, output, backgroundScope, "en")
        session.start(160_000)
        runCurrent()
        session.plays()
        runCurrent()
        output.snapshot = PlaybackPosition(170_000, false)
        gateway.answer = CompletableDeferred()
        session.routeChanged()
        runCurrent()
        output.snapshot = PlaybackPosition(0, false)
        session.close()
        gateway.answer?.complete(Unit)
        runCurrent()
        assertEquals(1_700_000_000, gateway.stops.single().positionTicks)
    }

    @Test
    fun aFileThatEndsBeforeItPlaysIsNotWatched() = runTest {
        val gateway = Gateway()
        val output = Output()
        val session = PlaybackSession(gateway, output, backgroundScope, "en")
        session.start(160_000)
        runCurrent()
        assertFalse(session.ended(), "Cut off before the resume point")
        runCurrent()
        assertEquals(160_000L, gateway.requests.last().startPosition.inWholeMilliseconds, "The server is asked for the same place")
        assertFalse(session.ended())
        runCurrent()
        assertNotNull(session.state.value.error)
        session.close()
        runCurrent()
        assertEquals(0, gateway.played)
        assertTrue(gateway.stops.all { it.failed })
    }

    @Test
    fun accurateStartAndStartAtZeroKeepTheirNegotiatedRoute() = runTest {
        for (start in listOf(0L, 160_000L)) {
            val gateway = Gateway()
            val output = Output()
            val session = PlaybackSession(gateway, output, backgroundScope, "en")
            session.start(start)
            runCurrent()
            output.snapshot = PlaybackPosition(start + 20, false)
            session.plays()
            runCurrent()
            assertEquals(1, gateway.requests.size)
            assertEquals((start + 20) * 10_000, gateway.starts.single().positionTicks)
            session.close()
            runCurrent()
        }
    }

    @Test
    fun nativeSeekDuringPreparationSupersedesOpeningOffsetWithoutServerReplacement() = runTest {
        val gateway = Gateway()
        val output = Output()
        val session = PlaybackSession(gateway, output, backgroundScope, "en")
        session.start(160_000)
        runCurrent()
        output.snapshot = PlaybackPosition(80_000, true)
        assertFalse(session.seek(80_000), "The decoder still handles native seeks locally")
        session.plays()
        runCurrent()
        assertEquals(1, gateway.requests.size)
        assertEquals(800_000_000, gateway.starts.single().positionTicks)
        assertTrue(gateway.starts.single().isPaused)
        session.close()
        runCurrent()
    }

    @Test
    fun aServerThatStaysSilentForFifteenSecondsStillPlaysTheOriginal() = runTest {
        val gateway = Gateway()
        val output = Output().apply { arrived = 0 }
        val session = PlaybackSession(gateway, output, backgroundScope, "en")
        session.start(160_000)
        runCurrent()
        session.buffering(true)
        advanceTimeBy(15_000)
        runCurrent()
        assertEquals(1, gateway.requests.size, "Sleeping disks are no reason to convert the picture")
        assertTrue(session.state.value.serverSilent)
        output.arrived = 500_000
        advanceTimeBy(2_000)
        output.snapshot = PlaybackPosition(160_000, false)
        session.buffering(false)
        session.plays()
        runCurrent()
        assertEquals(1, gateway.requests.size)
        assertEquals(1_600_000_000, gateway.starts.single().positionTicks)
        assertFalse(session.state.value.serverSilent)
        assertNull(session.state.value.converted)
        session.close()
        runCurrent()
    }

    @Test
    fun aStartThatStallsWhileDataArrivesStillConvertsAndSilenceStillEnds() = runTest {
        val gateway = Gateway()
        val output = Output().apply { arrived = 0 }
        val session = PlaybackSession(gateway, output, backgroundScope, "en")
        session.start(160_000)
        runCurrent()
        session.buffering(true)
        advanceTimeBy(15_000)
        output.arrived = 500_000 // A sparse index: the film arrives and has to be decoded from its beginning.
        advanceTimeBy(12_000)
        runCurrent()
        assertEquals(2, gateway.requests.size)
        assertFalse(gateway.requests.last().allowVideoStreamCopy)
        session.close()
        runCurrent()

        val silent = Gateway(setOf(1, 2))
        val waiting = PlaybackSession(silent, Output().apply { arrived = 0 }, backgroundScope, "en")
        waiting.start(160_000)
        runCurrent()
        waiting.buffering(true)
        advanceTimeBy(46_000)
        runCurrent()
        assertNull(waiting.state.value.error)
        assertEquals(2, silent.requests.size, "Once more by itself, on a new connection")
        assertTrue(silent.requests.last().enableDirectPlay, "Silence says nothing about the file")
        assertTrue(waiting.state.value.bufferingSlow, "The ways out stay while it asks again")
        waiting.buffering(true)
        advanceTimeBy(46_000)
        runCurrent()
        assertNotNull(waiting.state.value.error, "A server that never answers must not leave an endless spinner")
        assertEquals(2, silent.requests.size)
        waiting.close()
        runCurrent()
    }

    /** rc81 on an overloaded machine, 2026-12-25: the original was only slow, and its conversion never sent a byte. */
    @Test
    fun aConversionThatSendsNothingGivesWayToTheOriginalOnceAtTheSamePlace() = runTest {
        for (way in listOf("silence", "error page")) {
            val gateway = Gateway(setOf(1, 3))
            val output = Output()
            val session = PlaybackSession(gateway, output, backgroundScope, "en")
            session.start(160_000)
            runCurrent()
            session.buffering(true)
            advanceTimeBy(11_000)
            runCurrent()
            assertFalse(gateway.requests.last().enableDirectPlay, way)
            output.arrived = 0
            session.buffering(true)
            if (way == "silence") advanceTimeBy(46_000) else session.failed(true, reason = CONNECTION_LOST)
            runCurrent()
            assertEquals(3, gateway.requests.size, way)
            assertTrue(gateway.requests.last().enableDirectPlay, way)
            assertEquals(160_000L, gateway.requests.last().startPosition.inWholeMilliseconds, way)
            assertNull(session.state.value.error, way)
            output.arrived = 5_000_000
            session.buffering(true)
            advanceTimeBy(29_000)
            runCurrent()
            assertNull(session.state.value.error, "$way: it gets thirty seconds now")
            advanceTimeBy(2_000)
            runCurrent()
            assertNotNull(session.state.value.error, way)
            assertEquals(3, gateway.requests.size, "$way: never a second round trip")
            assertTrue(gateway.starts.isEmpty(), way)
            session.close()
            runCurrent()
        }
    }

    @Test
    fun aLineCutTwiceBeforeAnyOfTheFilmIsConverted() = runTest {
        // The engine that has no way of its own to a conversion says false.
        val gateway = Gateway(setOf(1, 2))
        val session = PlaybackSession(gateway, Output().apply { arrived = 0 }, backgroundScope, "en")
        session.start(160_000)
        runCurrent()
        repeat(2) {
            session.failed(false, reason = CONNECTION_CUT)
            runCurrent()
            assertNull(session.state.value.error)
        }
        assertEquals(listOf(true, true, false), gateway.requests.map { it.enableDirectPlay })
        assertEquals(listOf(160L, 160L, 160L), gateway.requests.map { it.startPosition.inWholeSeconds })
        session.failed(false, reason = CONNECTION_CUT)
        runCurrent()
        assertNotNull(session.state.value.error)
        assertEquals(3, gateway.requests.size)
        session.close()
        runCurrent()
    }

    @Test
    fun aServerThatIsNotThereIsAskedOnceMoreAndNeverConverted() = runTest {
        val gateway = Gateway(setOf(1, 2))
        val session = PlaybackSession(gateway, Output().apply { arrived = 0 }, backgroundScope, "en")
        session.start(160_000)
        runCurrent()
        session.failed(true, reason = CONNECTION_LOST)
        runCurrent()
        assertNull(session.state.value.error)
        session.failed(true, reason = CONNECTION_LOST)
        runCurrent()
        assertNotNull(session.state.value.error)
        assertEquals(listOf(true, true), gateway.requests.map { it.enableDirectPlay })
        session.close()
        runCurrent()
    }

    @Test
    fun aFirstFrameWhileNothingPlaysIsStillAStart() = runTest {
        val gateway = Gateway()
        val session = PlaybackSession(gateway, Output(), backgroundScope, "en")
        session.start(160_000)
        runCurrent()
        session.ready()
        runCurrent()
        session.seek(900_000)
        session.buffering(true)
        advanceTimeBy(11_000)
        runCurrent()
        assertEquals(2, gateway.requests.size)
        assertFalse(gateway.requests.last().enableDirectPlay)
        assertEquals(900_000L, gateway.requests.last().startPosition.inWholeMilliseconds, "Where the viewer jumped to meanwhile")
        session.close()
        runCurrent()
    }

    /**
     * rc75 beside the official app, 2026-12-22: the head of the file came at once, the server then took 3 and 5 seconds
     * over the next two requests, and the film was converted half a second before its picture would have been there.
     */
    @Test
    fun timeTheServerTakesToAnswerALaterRequestIsNotTheFilesFault() = runTest {
        val gateway = Gateway()
        val output = Output().apply { arrived = 3_414 }
        val session = PlaybackSession(gateway, output, backgroundScope, "en")
        session.start(160_000)
        runCurrent()
        session.buffering(true)
        advanceTimeBy(1_500)
        output.asking = true
        advanceTimeBy(14_000)
        runCurrent()
        assertEquals(1, gateway.requests.size, "The file wasn't tried while its server was silent")
        assertTrue(session.state.value.serverSilent)
        output.asking = false
        output.arrived = 2_000_000
        advanceTimeBy(6_000)
        runCurrent()
        assertEquals(1, gateway.requests.size)
        assertFalse(session.state.value.serverSilent)
        advanceTimeBy(4_000)
        runCurrent()
        assertEquals(2, gateway.requests.size, "Ten seconds with data and still no picture: converted")
        session.close()
        runCurrent()
    }

    /** Seen on a TV with a disk that had been asleep: the index took eight seconds, and a film that could play was converted. */
    @Test
    fun anIndexThatArrivesSlowlyIsNotTheFilesFault() = runTest {
        val gateway = Gateway()
        val output = Output().apply {
            arrived = 14_780
            open = false
            wantsMore = true
        }
        val session = PlaybackSession(gateway, output, backgroundScope, "en")
        session.start(160_000)
        runCurrent()
        session.buffering(true)
        repeat(14) {
            output.arrived = requireNotNull(output.arrived) + 300_000
            advanceTimeBy(1_000)
        }
        runCurrent()
        assertEquals(1, gateway.requests.size, "The index was still on its way")
        assertTrue(session.state.value.bufferingSlow)
        assertFalse(session.state.value.serverSilent)
        output.open = true
        advanceTimeBy(9_000)
        runCurrent()
        assertEquals(1, gateway.requests.size)
        advanceTimeBy(2_000)
        runCurrent()
        assertEquals(2, gateway.requests.size, "Ten seconds with the file open and still no picture: converted")
        assertEquals(160_000, gateway.requests.last().startPosition.inWholeMilliseconds)
        session.close()
        runCurrent()
    }

    @Test
    fun aDecoderThatHangsFromTheVeryBeginningEndsInTheConversionToo() = runTest {
        val gateway = Gateway()
        val session = PlaybackSession(gateway, Output().apply { arrived = 60_000_000 }, backgroundScope, "en")
        session.start(0)
        runCurrent()
        session.buffering(true)
        advanceTimeBy(11_000)
        runCurrent()
        assertNull(session.state.value.error)
        assertEquals(2, gateway.requests.size)
        assertFalse(gateway.requests.last().enableDirectPlay)
        assertEquals(ConvertedAfter.SlowStart, session.state.value.converted)
        session.close()
        runCurrent()
    }

    /** A disk that needs most of a minute for the first byte may need a few seconds more for the next request. */
    @Test
    fun silenceIsCountedInARow() = runTest {
        val gateway = Gateway()
        val output = Output().apply { arrived = 0 }
        val session = PlaybackSession(gateway, output, backgroundScope, "en")
        session.start(160_000)
        runCurrent()
        session.buffering(true)
        advanceTimeBy(43_000)
        output.arrived = 3_414
        advanceTimeBy(1_000)
        output.asking = true
        advanceTimeBy(5_000)
        output.asking = false
        output.arrived = 2_000_000
        advanceTimeBy(5_000)
        runCurrent()
        assertNull(session.state.value.error)
        assertEquals(1, gateway.requests.size)
        session.close()
        runCurrent()
    }

    @Test
    fun aServerThatNeverAnswersALaterRequestEndsWithoutConverting() = runTest {
        val gateway = Gateway()
        val output = Output().apply {
            arrived = 3_414
            asking = true
        }
        val session = PlaybackSession(gateway, output, backgroundScope, "en")
        session.start(160_000)
        runCurrent()
        session.buffering(true)
        advanceTimeBy(44_000)
        runCurrent()
        assertNull(session.state.value.error)
        advanceTimeBy(2_000)
        runCurrent()
        assertEquals("The server stopped sending this title. Try again, or go back.", session.state.value.error)
        assertEquals(1, gateway.requests.size)
        session.close()
        runCurrent()
    }

    /** Disks that take most of a minute to wake up: the film still gets its ten seconds, then the server's conversion. */
    @Test
    fun aFirstByteJustBeforeTheSilenceEndsStillGetsTenSeconds() = runTest {
        for (firstByteAt in listOf(38_000L, 44_500L)) {
            val gateway = Gateway()
            val output = Output().apply { arrived = 0 }
            val session = PlaybackSession(gateway, output, backgroundScope, "en")
            session.start(160_000)
            runCurrent()
            session.buffering(true)
            advanceTimeBy(firstByteAt)
            output.arrived = 500_000
            advanceTimeBy(9_500)
            runCurrent()
            assertNull(session.state.value.error, "First byte at $firstByteAt")
            assertEquals(1, gateway.requests.size, "Ten seconds aren't over: $firstByteAt")
            advanceTimeBy(2_000)
            runCurrent()
            assertNull(session.state.value.error)
            assertEquals(2, gateway.requests.size, "Then it is converted: $firstByteAt")
            assertTrue(session.state.value.bufferingSlow, "Try again stays where it was")
            session.close()
            runCurrent()
        }
    }

    @Test
    fun directPlaybackThatWasAlreadyReadyKeepsItsRouteDuringAnOrdinaryStall() = runTest {
        val gateway = Gateway()
        val session = PlaybackSession(gateway, Output(), backgroundScope, "en")
        session.start(160_000)
        runCurrent()
        session.plays()
        runCurrent()
        session.buffering(true)
        advanceTimeBy(10_000)
        runCurrent()
        assertEquals(1, gateway.requests.size)
        assertTrue(session.state.value.bufferingSlow)
        session.buffering(false)
        advanceTimeBy(40_000)
        runCurrent()
        assertNull(session.state.value.error)
        session.close()
        runCurrent()
    }

    @Test
    fun playbackAdvancingBeforeQueuedReadyRunsDoesNotTriggerStartRecovery() = runTest {
        val gateway = Gateway()
        val output = Output()
        val session = PlaybackSession(gateway, output, backgroundScope, "en")
        session.start(160_000)
        runCurrent()
        session.plays() // READY at the correct target, before the command consumer runs.
        output.snapshot = PlaybackPosition(164_000, false)
        runCurrent()
        assertEquals(1, gateway.requests.size, "Queue latency is not an incorrect start")
        assertEquals(1, gateway.starts.size)
        session.close()
        runCurrent()
    }

    @Test
    fun nativeSeekCannotHideAReadyMismatchBeforeItsQueuedRecoveryRuns() = runTest {
        val gateway = Gateway()
        val output = Output()
        val session = PlaybackSession(gateway, output, backgroundScope, "en")
        session.start(160_000)
        runCurrent()
        output.snapshot = PlaybackPosition(0, false)
        session.plays() // The output has stopped this zero-reset source.
        output.snapshot = PlaybackPosition(80_000, true)
        assertFalse(session.seek(80_000)) // A seek mask can move position without restarting a stopped loader.
        runCurrent()
        assertEquals(listOf(160_000L, 80_000L), gateway.requests.map { it.startPosition.inWholeMilliseconds })
        assertTrue(gateway.starts.isEmpty(), "A masked seek cannot make a stopped source ready")
        session.plays()
        runCurrent()
        assertEquals(800_000_000, gateway.starts.single().positionTicks)
        assertTrue(gateway.starts.single().isPaused)
        session.close()
        runCurrent()
    }

    private class Output : PlaybackOutput {
        var snapshot = PlaybackPosition(0, false)
        override fun position() = snapshot
        var arrived: Long? = null
        override fun received() = arrived
        var asking = false
        override fun unanswered() = asking
        var open = true
        override fun opened() = open
        var wantsMore = false
        override fun taking() = wantsMore
        override fun open(decision: PlayDecision, positionMs: Long, audioIndex: Int, subtitleIndex: Int, paused: Boolean) {
            snapshot = PlaybackPosition(positionMs, paused)
        }
        override fun select(type: MediaStreamType, index: Int) = false
        override fun pause() = Unit
        var appPauses = 0
        override fun pauseForApp() {
            appPauses++
        }
        override fun release() = Unit
    }

    private class Gateway(private val originals: Set<Int> = setOf(1)) : PlaybackGateway {
        val requests = mutableListOf<PlaybackRequest>()
        val starts = mutableListOf<PlaybackProgressInfo>()
        val stops = mutableListOf<PlaybackStopInfo>()
        var played = 0
        var progress = 0
        val kept = mutableListOf<String>()
        val ended = mutableListOf<String>()
        var answer: CompletableDeferred<Unit>? = null
        override suspend fun prepare(request: PlaybackRequest): ClientResult<PlayOutcome> {
            requests += request
            answer?.await()
            return ClientResult.Success(
                PlayOutcome.Play(
                    PlayDecision(
                        "film",
                        MediaSourceInfo(id = "source", runTimeTicks = 2_000_000_000),
                        if (requests.size in originals) PlayMethod.DirectPlay else PlayMethod.Transcode,
                        "https://example.test/Videos/film/stream",
                        emptyMap(),
                        "encode-${requests.size}"
                    )
                )
            )
        }
        override suspend fun start(info: PlaybackProgressInfo): ClientResult<Unit> {
            starts += info
            return ClientResult.Success(Unit)
        }
        override suspend fun progress(info: PlaybackProgressInfo): ClientResult<Unit> {
            progress++
            return ClientResult.Success(Unit)
        }
        override suspend fun keepEncoding(sessionId: String): ClientResult<Unit> {
            kept += sessionId
            return ClientResult.Success(Unit)
        }
        override suspend fun stopped(info: PlaybackStopInfo): ClientResult<Unit> {
            stops += info
            return ClientResult.Success(Unit)
        }
        override suspend fun stopEncoding(sessionId: String): ClientResult<Unit> {
            ended += sessionId
            return ClientResult.Success(Unit)
        }
        override suspend fun played(): ClientResult<Unit> {
            played++
            return ClientResult.Success(Unit)
        }
    }
}
