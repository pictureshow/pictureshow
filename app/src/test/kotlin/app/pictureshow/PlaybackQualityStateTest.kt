/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package app.pictureshow

import android.app.Application
import app.pictureshow.core.MediaItem
import app.pictureshow.core.Server
import app.pictureshow.core.ServerReach
import app.pictureshow.core.playback.PlaybackNetwork
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class PlaybackQualityStateTest {
    private fun createHost() = PlaybackHostState(
        MediaItem(id = "item", name = "Film"),
        74_000,
        Media3PlaybackOutput(RuntimeEnvironment.getApplication(), Server("s", "Server", "https://example.test", "12")),
        {},
        {}
    ).also {
        it.network = PlaybackNetwork.Remote
        it.stateSource =
            androidx.compose.runtime.mutableStateOf(
                PlaybackState(
                    preparing = false,
                    decision = app.pictureshow.core.playback.PlayDecision(
                        "item",
                        app.pictureshow.core.playback.MediaSourceInfo(bitrate = 8_000_000),
                        app.pictureshow.core.playback.PlayMethod.DirectPlay,
                        "https://example.test/film",
                        emptyMap(),
                        null
                    )
                )
            )
    }

    @Test fun autoRestoresNetworkCapAndNeedsTwoFreshSamplesInsteadOfReusingOldGuard() {
        val host = createHost()
        try {
            host.bandwidthSample(6_000_000, 262_144, 1)
            assertNull(host.estimatedBandwidth)
            host.bandwidthSample(6_000_000, 262_144, 2)
            assertEquals(4_000_000, host.effectiveSettings.maxStreamingBitrate)
            assertEquals("Lowered to 4 Mbps because the connection slowed. Choose Quality → Auto to try again.", host.adaptiveQualityNotice)
            host.setQualityOverride(null) // Auto while already automatic is a deliberate fresh attempt.
            assertNull(host.estimatedBandwidth)
            assertNull(host.adaptiveQualityNotice)
            assertEquals(20_000_000, host.effectiveSettings.maxStreamingBitrate)
            host.bandwidthSample(6_000_000, 262_144, 3)
            assertEquals(20_000_000, host.effectiveSettings.maxStreamingBitrate)
            host.bandwidthSample(6_000_000, 262_144, 4)
            assertEquals(4_000_000, host.effectiveSettings.maxStreamingBitrate)
        } finally {
            host.reportScope.cancel()
            host.output.release()
        }
    }

    /**
     * Leg 194: a 5.7 Mbps HEVC film direct-playing on the LAN was lowered to 4 Mbps two seconds into every start on the
     * emulator, then restarted as a transcode (about 4 s of black). The samples came from start-up reads while the
     * buffer was still filling; the connection was carrying the file.
     */
    @Test fun homeDirectPlayIsNotLoweredWhileTheBufferGrowsOrTheConnectionCarriesTheFile() {
        val host = createHost()
        try {
            host.network = PlaybackNetwork.Home
            host.stateSource = androidx.compose.runtime.mutableStateOf(
                PlaybackState(
                    preparing = false,
                    decision = app.pictureshow.core.playback.PlayDecision(
                        "item",
                        app.pictureshow.core.playback.MediaSourceInfo(bitrate = 5_728_998),
                        app.pictureshow.core.playback.PlayMethod.DirectPlay,
                        "https://example.test/film",
                        emptyMap(),
                        null
                    )
                )
            )
            // Start-up fill: 1.5 s of media buffered per wall second. A low reading never lowers the stream.
            for (step in 0L..5L) host.bandwidthSample(4_000_000, 262_144, 1_000 + step * 1_000, 3_000 + step * 1_500, step * 1_000)
            assertNull(host.estimatedBandwidth)
            assertNull(host.adaptiveQualityNotice)
            assertEquals(200_000_000, host.effectiveSettings.maxStreamingBitrate)

            // Low readings while 13 s sit buffered ahead: nothing is about to stop, so nothing restarts.
            host.resetAutomaticQuality()
            for (step in 0L..5L) host.bandwidthSample(4_000_000, 262_144, 10_000 + step * 1_000, 20_000 + step * 500, 7_000 + step * 700)
            assertNull(host.estimatedBandwidth)

            // Short of data for 12 s, but 8 Mbps carries a 5.7 Mbps file with the 20% margin: ladder rounding alone doesn't restart it.
            host.resetAutomaticQuality()
            for (step in 0L..12L) host.bandwidthSample(8_000_000, 262_144, 20_000 + step * 1_000, 30_000 + step * 200, 27_000 + step * 150)
            assertNull(host.estimatedBandwidth)
            assertNull(host.adaptiveQualityNotice)

            // Short of data at 4 Mbps really can't carry it: under 10 s short of data rides out; the 10th second lowers it.
            host.resetAutomaticQuality()
            for (step in 0L..9L) host.bandwidthSample(4_000_000, 262_144, 40_000 + step * 1_000, 50_000 + step * 300, 47_000 + step * 250)
            assertNull(host.estimatedBandwidth)
            assertNull(host.adaptiveQualityNotice)
            host.bandwidthSample(4_000_000, 262_144, 50_000, 53_000, 49_500)
            assertEquals(3_000_000, host.effectiveSettings.maxStreamingBitrate)
            assertEquals("Lowered to 3 Mbps because the connection slowed. Choose Quality → Auto to try again.", host.adaptiveQualityNotice)
        } finally {
            host.reportScope.cancel()
            host.output.release()
        }
    }

    private fun PlaybackHostState.playHomeFilm(bitrate: Int) {
        network = PlaybackNetwork.Home
        stateSource = androidx.compose.runtime.mutableStateOf(
            PlaybackState(
                preparing = false,
                decision = app.pictureshow.core.playback.PlayDecision(
                    "item",
                    app.pictureshow.core.playback.MediaSourceInfo(bitrate = bitrate),
                    app.pictureshow.core.playback.PlayMethod.DirectPlay,
                    "https://example.test/film",
                    emptyMap(),
                    null
                )
            )
        )
    }

    /**
     * rc74's format test: a 4K film converted at 14.4 Mbps over a line of 14 stopped every few seconds and stayed at that
     * quality, because nobody states a conversion's rate. It is measured from the pieces that arrived.
     */
    @Test fun aConversionTheLineCannotCarryIsLowered() {
        val host = createHost()
        try {
            host.playConversion()
            // Six-second pieces of 10.8 MB, one every seven seconds, about four seconds ahead.
            fun piece(step: Long) {
                val place = 2_000 + step * 6_000
                host.bandwidthSample(14_270_000, 10_800_000, step * 7_000, place + 4_000, place)
            }
            for (step in 0L..2L) piece(step)
            assertNull(host.estimatedBandwidth)
            piece(3)
            assertEquals(10_000_000, host.effectiveSettings.maxStreamingBitrate)
            val notice = "Lowered to 10 Mbps because the connection slowed. Choose Quality → Auto to try again."
            assertEquals(notice, host.adaptiveQualityNotice)
            // Nothing calls the connection slow before the server is known to answer; a lost one says so and lowers nothing.
            assertEquals("Preparing playback…", host.preparingMessage)
            host.looksOnce(ServerReach.Answers)
            assertEquals("The connection is slow. Lowering the quality…", host.preparingMessage)
            host.looksOnce(ServerReach.NoNetwork)
            assertEquals("This TV has no network connection. Playback starts when it's back.", host.preparingMessage)
            assertNull(host.estimatedBandwidth)
            host.looksOnce(ServerReach.Answers)
            host.prepared()
            assertEquals("Preparing playback…", host.preparingMessage)
        } finally {
            host.reportScope.cancel()
            host.output.release()
        }
    }

    private fun PlaybackHostState.looksOnce(found: ServerReach) = kotlinx.coroutines.runBlocking {
        launch(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) { watchServer(ServerWait.Lowering) { found } }.cancel()
    }

    /** Ten minutes skipped forward aren't film that arrived: counted as such, the rate read far too low and stayed there. */
    @Test fun aSkipForwardInAConversionStartsTheMeasurementOver() {
        val host = createHost()
        try {
            host.playConversion()
            fun piece(step: Long, skipped: Long) {
                val place = 2_000 + step * 6_000 + skipped
                host.bandwidthSample(14_270_000, 10_800_000, step * 7_000, place + 4_000, place)
            }
            for (step in 0L..1L) piece(step, 0)
            for (step in 2L..7L) piece(step, 600_000)
            assertEquals(10_000_000, host.effectiveSettings.maxStreamingBitrate)
        } finally {
            host.reportScope.cancel()
            host.output.release()
        }
    }

    /** The server converts slower than the film plays: a stream of 6 Mbps on the same line. Fewer bits wouldn't help. */
    @Test fun aSmallConversionIsKeptWhenTheServerIsTheSlowOne() {
        val host = createHost()
        try {
            host.playConversion()
            for (step in 0L..6L) {
                host.bandwidthSample(14_270_000, 4_500_000, step * 7_000, 6_000 + step * 6_000, 2_000 + step * 6_000)
            }
            assertNull(host.estimatedBandwidth)
            assertEquals(20_000_000, host.effectiveSettings.maxStreamingBitrate)
        } finally {
            host.reportScope.cancel()
            host.output.release()
        }
    }

    /** A phone walks from Wi-Fi to mobile data (4 Mbps by default): a light file plays on, a heavy one is asked for again. */
    @Test fun aNetworkChangeLeavesAFileThatFitsAlone() {
        val host = createHost()
        try {
            for ((bitrate, kept) in listOf(3_900_000 to true, 8_000_000 to false)) {
                host.playHomeFilm(bitrate)
                host.network = PlaybackNetwork.Metered
                assertEquals(4_000_000, host.effectiveSettings.maxStreamingBitrate)
                assertEquals(kept, host.keepsStreamOnNetworkChange())
            }
            host.playConversion()
            host.network = PlaybackNetwork.Home
            assertEquals(false, host.keepsStreamOnNetworkChange())
        } finally {
            host.reportScope.cancel()
            host.output.release()
        }
    }

    /** What arrived while the viewer had paused isn't counted against the film it added. */
    @Test fun aPauseStartsTheMeasurementOver() {
        val rate = ConvertedStreamRate()
        val stream = Any()
        fun piece(bufferedMs: Long, nowMs: Long, of: Any = stream) = rate.sample(of, 10_800_000, bufferedMs, bufferedMs - 4_000, nowMs)
        assertNull(piece(6_000, 0))
        assertEquals(14_400_000, piece(12_000, 7_000))
        rate.reset()
        assertNull(piece(18_000, 90_000))
        assertEquals(14_400_000, piece(24_000, 97_000))
        assertNull(piece(30_000, 104_000, Any()))
        assertNull(piece(12_000, 111_000))
    }

    private fun PlaybackHostState.playConversion() {
        stateSource = androidx.compose.runtime.mutableStateOf(
            PlaybackState(
                preparing = false,
                decision = app.pictureshow.core.playback.PlayDecision(
                    "item",
                    app.pictureshow.core.playback.MediaSourceInfo(bitrate = 60_000_000),
                    app.pictureshow.core.playback.PlayMethod.Transcode,
                    "https://example.test/master.m3u8?VideoCodec=h264&VideoBitrate=19808000",
                    emptyMap(),
                    null
                )
            )
        )
    }

    /**
     * Review r3 finding 2: an 8 Mbps reading for a 5.7 Mbps file proposes 4 Mbps but doesn't reroute (quality-keep).
     * That non-change must not start the 30 s cooldown or end the shortage: when the link then falls to 3 Mbps in the
     * same shortage, the next sample lowers it.
     */
    @Test fun aKeptStreamDoesNotStartTheCooldownForASlowerSampleInTheSameShortage() {
        val host = createHost()
        try {
            host.playHomeFilm(5_728_998)
            // Buffered end gains 300 ms per wall second with 3-3.5 s ahead: short of data on every sample.
            fun sample(estimate: Long, step: Long) =
                host.bandwidthSample(estimate, 262_144, 1_000 + step * 1_000, 13_000 + step * 300, 10_000 + step * 250)
            for (step in 0L..10L) sample(8_000_000, step)
            assertNull(host.estimatedBandwidth) // 80% of 8 Mbps carries 5.7 Mbps: kept.
            sample(3_000_000, 11)
            assertEquals(3_000_000L, host.estimatedBandwidth)
            assertEquals(2_000_000, host.effectiveSettings.maxStreamingBitrate)
        } finally {
            host.reportScope.cancel()
            host.output.release()
        }
    }

    /** Review r3 finding 3: an HLS playlist or subtitle fetch (under 128 KiB) mid-shortage neither counts nor breaks it. */
    @Test fun smallTransfersDoNotRestartAShortage() {
        val host = createHost()
        try {
            host.playHomeFilm(5_728_998)
            for (step in 0L..10L) {
                host.bandwidthSample(4_000_000, 262_144, 1_000 + step * 1_000, 13_000 + step * 300, 10_000 + step * 250)
                if (step < 10) {
                    host.bandwidthSample(9_000_000, 2_048, 1_500 + step * 1_000, 13_150 + step * 300, 10_125 + step * 250)
                }
            }
            assertEquals(4_000_000L, host.estimatedBandwidth)
        } finally {
            host.reportScope.cancel()
            host.output.release()
        }
    }

    /** Review r3 finding 1: samples while the stream prepares carry no evidence and restart the baseline. */
    @Test fun preparingRestartsTheShortageBaseline() {
        val host = createHost()
        try {
            host.playHomeFilm(5_728_998)
            fun sample(step: Long) = host.bandwidthSample(4_000_000, 262_144, step * 1_000, 13_000 + step * 300, 10_000 + step * 250)
            for (step in 0L..8L) sample(step)
            val playing = host.stateSource.value
            host.stateSource = androidx.compose.runtime.mutableStateOf(playing.copy(preparing = true))
            host.bandwidthSample(4_000_000, 262_144, 8_500, 15_500, 12_000)
            host.stateSource = androidx.compose.runtime.mutableStateOf(playing)
            // Without the restart the shortage would date from 0 s and lower at 10 s. The sample at 9 s is a new
            // baseline, so the shortage dates from 9 s and 19 s is the first moment 10 s of it have passed.
            for (step in 9L..18L) sample(step)
            assertNull(host.estimatedBandwidth)
            sample(19)
            assertEquals(4_000_000L, host.estimatedBandwidth)
        } finally {
            host.reportScope.cancel()
            host.output.release()
        }
    }

    @Test fun lowBitrateAndUnknownStreamsDoNotTriggerAnAdaptiveChange() {
        val host = createHost()
        try {
            for (rate in listOf(700_000, 1_000_000, null)) {
                host.stateSource = androidx.compose.runtime.mutableStateOf(
                    PlaybackState(
                        preparing = false,
                        decision = app.pictureshow.core.playback.PlayDecision(
                            "item",
                            app.pictureshow.core.playback.MediaSourceInfo(bitrate = rate),
                            app.pictureshow.core.playback.PlayMethod.DirectPlay,
                            "https://example.test/film",
                            emptyMap(),
                            null
                        )
                    )
                )
                host.bandwidthSample(427_500, 262_144, 1)
                host.bandwidthSample(427_500, 262_144, 2)
                assertNull(host.estimatedBandwidth)
                assertNull(host.adaptiveQualityNotice)
                assertEquals(20_000_000, host.effectiveSettings.maxStreamingBitrate)
                host.setQualityOverride(null)
            }
        } finally {
            host.reportScope.cancel()
            host.output.release()
        }
    }

    @Test fun transcodeUrlCeilingDoesNotCauseFalseReductionOnLowRateClock() {
        val host = createHost()
        try {
            host.network = PlaybackNetwork.Home
            host.stateSource = androidx.compose.runtime.mutableStateOf(
                PlaybackState(
                    preparing = false,
                    decision = app.pictureshow.core.playback.PlayDecision(
                        "item",
                        app.pictureshow.core.playback.MediaSourceInfo(bitrate = 1_010_000),
                        app.pictureshow.core.playback.PlayMethod.Transcode,
                        "https://example.test/film?VideoCodec=h264&VideoBitrate=199800000&AudioBitrate=128000",
                        emptyMap(),
                        null
                    )
                )
            )
            for (estimate in listOf(150_000_000L, 500_000L)) {
                host.resetAutomaticQuality()
                host.bandwidthSample(estimate, 262_144, 1)
                host.bandwidthSample(estimate, 262_144, 2)
                assertNull(host.estimatedBandwidth)
                assertNull(host.adaptiveQualityNotice)
                assertEquals(200_000_000, host.effectiveSettings.maxStreamingBitrate)
            }
        } finally {
            host.reportScope.cancel()
            host.output.release()
        }
    }

    @Test fun arbitraryChoiceIsExplicitAndViewingScopedAndRejectsUnsupportedValues() {
        val host = createHost()
        val anotherViewing = createHost()
        try {
            host.setQualityOverride(40)
            assertEquals(40, host.qualityOverrideMbps)
            assertEquals("40 Mbps", host.qualityLabel)
            assertEquals(40_000_000, host.effectiveSettings.maxStreamingBitrate)
            host.bandwidthSample(1_000_000, 262_144, 1)
            host.bandwidthSample(1_000_000, 262_144, 2)
            assertEquals(40_000_000, host.effectiveSettings.maxStreamingBitrate)
            assertNull(host.adaptiveQualityNotice)
            assertEquals("Auto", anotherViewing.qualityLabel)
            assertEquals(20_000_000, anotherViewing.effectiveSettings.maxStreamingBitrate)
            assertEquals(74_000L, host.position)
            host.setQualityOverride(80)
            assertEquals(80, host.qualityOverrideMbps)
            assertEquals(80_000_000, host.effectiveSettings.maxStreamingBitrate)
            assertFailsWith<IllegalArgumentException> { host.setQualityOverride(81) }
            assertEquals(80, host.qualityOverrideMbps)
        } finally {
            host.reportScope.cancel()
            anotherViewing.reportScope.cancel()
            host.output.release()
            anotherViewing.output.release()
        }
    }
}
