/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.core

import app.pictureshow.core.playback.DialogueBoost
import app.pictureshow.core.playback.DialogueBoostMode
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.sin
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** PLAY-35: the limiter's ceiling holds under an independent 32x true-peak reading, and Off changes nothing. */
class DialogueBoostTest {
    private val rate = 48_000

    @Test fun burstAfterQuietStaysUnderOneDbTruePeak() {
        // Quiet passage opens the compressor and makeup; a full-scale burst follows. Worst case is near Nyquist.
        for (mode in listOf(DialogueBoostMode.Dialogue, DialogueBoostMode.Night)) {
            for (hz in listOf(1_000.0, 12_000.0, 19_000.0)) {
                for (channels in listOf(1, 2, 6)) {
                    val boost = DialogueBoost(rate, channels).also { it.mode = mode }
                    val frames = rate * 2
                    val signal = FloatArray(frames * channels) { i ->
                        val f = i / channels
                        val amp = if (f < rate * 3 / 2) 0.0056 else 0.999
                        (amp * sin(2 * PI * hz * f / rate + PI / 4 + i % channels)).toFloat()
                    }
                    boost.process(signal, signal, frames)
                    for (c in 0 until channels) {
                        val burst = DoubleArray(rate / 2 - 300) { signal[(rate * 3 / 2 - 300 + it) * channels + c].toDouble() }
                        val dbtp = 20 * log10(truePeak(burst))
                        assertTrue(dbtp <= -1.0, "$mode $hz Hz ch $c of $channels: $dbtp dBTP")
                    }
                }
            }
        }
    }

    @Test fun offIsTheInputDelayed() {
        val boost = DialogueBoost(rate, 2)
        val frames = 4_800
        val random = Random(7)
        val input = FloatArray(frames * 2) { random.nextFloat() * 2 - 1 }
        val output = FloatArray(frames * 2)
        boost.process(input, output, frames)
        val lag = boost.latencyFrames * 2
        for (i in 0 until input.size - lag) assertEquals(input[i], output[i + lag], "sample $i")
        for (i in 0 until lag) assertEquals(0f, output[i])
    }

    @Test fun turningOnFadesInWithoutAJump() {
        val frames = rate
        val input = FloatArray(frames * 2) { i -> (0.3 * sin(2 * PI * 440 * (i / 2) / rate)).toFloat() }
        val output = FloatArray(frames * 2)
        val boost = DialogueBoost(rate, 2)
        boost.process(input, output, frames / 2)
        boost.mode = DialogueBoostMode.Night
        boost.process(input, output, frames / 2, offset = frames)
        // A 0.3 sine at 440 Hz moves at most 0.017 per sample; the boost raises it, but a switch without a fade
        // (or a gap while the shaping path fills) would show as a step far larger than that.
        var step = 0.0
        for (i in 2 until output.size step 2) step = max(step, abs(output[i] - output[i - 2]).toDouble())
        assertTrue(step < 0.06, "largest step $step")
    }

    /** Independent 32x reconstruction with a long Hann-windowed sinc. */
    private fun truePeak(raw: DoubleArray): Double {
        val over = 32
        val half = 64
        val x = DoubleArray(raw.size + 2 * half + 2)
        System.arraycopy(raw, 0, x, half, raw.size)
        var peak = 0.0
        for (n in half until x.size - half - 1) {
            peak = max(peak, abs(x[n]))
            if (abs(x[n]) < 0.2) continue
            for (phase in 1 until over) {
                val fraction = phase.toDouble() / over
                var sum = 0.0
                for (k in -half + 1..half) {
                    val d = k - fraction
                    sum += x[n + k] * sin(PI * d) / (PI * d) * (0.5 + 0.5 * cos(PI * d / (half + 1)))
                }
                peak = max(peak, abs(sum))
            }
        }
        return peak
    }
}
