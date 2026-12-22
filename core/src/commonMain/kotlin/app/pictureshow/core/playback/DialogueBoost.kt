/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.core.playback

import kotlin.concurrent.Volatile
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sign
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tanh
import kotlinx.serialization.Serializable

/** PLAY-35: what the viewer picked. Off leaves decoded audio sample-for-sample unchanged. */
@Serializable
enum class DialogueBoostMode { Off, Dialogue, Night }

/**
 * PLAY-35: the shaping each mode applies. Gains in dB. The speech EQ is a peaking band on the channel that carries
 * dialogue (the centre of 5.1/7.1, the mid of stereo, the only channel of mono) plus a low shelf that takes boom out of
 * it; the other channels are turned down around it. A linked compressor narrows the range, and a look-ahead limiter with
 * an oversampled peak detector keeps the result below [CEILING_DBTP] true peak whatever the makeup gain adds.
 */
data class DialogueBoostTuning(
    val speechGainDb: Double,
    val speechHz: Double,
    val speechQ: Double,
    val shelfGainDb: Double,
    val centreGainDb: Double,
    val frontGainDb: Double,
    val surroundGainDb: Double,
    val lfeGainDb: Double,
    val sideGainDb: Double,
    val thresholdDb: Double,
    val ratio: Double,
    val kneeDb: Double,
    val makeupDb: Double
) {
    companion object {
        fun of(mode: DialogueBoostMode): DialogueBoostTuning? = when (mode) {
            DialogueBoostMode.Off -> null

            DialogueBoostMode.Dialogue -> DialogueBoostTuning(
                speechGainDb = 4.0, speechHz = 2_600.0, speechQ = 0.8, shelfGainDb = -2.0,
                centreGainDb = 3.0, frontGainDb = -1.5, surroundGainDb = -3.0, lfeGainDb = -4.0, sideGainDb = -3.0,
                thresholdDb = -26.0, ratio = 2.0, kneeDb = 8.0, makeupDb = 3.0
            )

            DialogueBoostMode.Night -> DialogueBoostTuning(
                speechGainDb = 5.0, speechHz = 2_600.0, speechQ = 0.8, shelfGainDb = -5.0,
                centreGainDb = 4.0, frontGainDb = -3.0, surroundGainDb = -6.0, lfeGainDb = -10.0, sideGainDb = -5.0,
                thresholdDb = -34.0, ratio = 4.0, kneeDb = 10.0, makeupDb = 12.0
            )
        }

        /** True-peak ceiling of the limiter, below the -1 dBTP that broadcast loudness rules allow. */
        const val CEILING_DBTP = -1.5
    }
}

/**
 * SET-33: a sample made [gainDb] louder. Up to three quarters of full scale it is the plain gain; above that the curve
 * bends, so a loud moment gets fuller instead of clipping.
 */
fun raisedSample(sample: Float, gainDb: Int): Float {
    if (gainDb <= 0) return sample
    val raised = sample * 10.0.pow(gainDb / 20.0)
    val size = abs(raised)
    if (size <= RAISED_KNEE) return raised.toFloat()
    val room = 1 - RAISED_KNEE
    return ((RAISED_KNEE + room * tanh((size - RAISED_KNEE) / room)) * sign(raised)).toFloat()
}

private const val RAISED_KNEE = 0.75

/**
 * PLAY-35: where the boost can run. It shapes decoded PCM only: encoded passthrough (the receiver decodes) and any
 * engine without the filter chain leave the sound as it is and the setting says why.
 */
enum class DialogueBoostAvailability { Applies, Passthrough, Unsupported }

fun dialogueBoostAvailability(encodedAudio: Boolean, engineSupports: Boolean): DialogueBoostAvailability = when {
    !engineSupports -> DialogueBoostAvailability.Unsupported
    encodedAudio -> DialogueBoostAvailability.Passthrough
    else -> DialogueBoostAvailability.Applies
}

/**
 * PLAY-35: dialogue boost on interleaved float PCM in -1..1, frame by frame, without allocating after construction.
 *
 * Output lags input by [latencyFrames] in every mode (Off included) so a mode change never jumps in time; Off returns the
 * delayed input exactly. Turning a mode on fades from the dry signal over 60 ms once the shaping path has filled, so
 * the change has no click. Layouts: 1 channel, 2 (mid/side), 6 and 8 (Android order FL FR FC LFE BL BR [SL SR]);
 * any other count gets the speech EQ on every channel.
 */
class DialogueBoost(val sampleRate: Int, val channels: Int, lookAheadMs: Double = 5.0) {
    init {
        require(sampleRate in 8_000..384_000) { "sample rate $sampleRate" }
        require(channels in 1..8) { "channels $channels" }
    }

    @Volatile var mode: DialogueBoostMode = DialogueBoostMode.Off
    private var applied: DialogueBoostMode = DialogueBoostMode.Off
    private var tuning: DialogueBoostTuning? = null

    private val lookAhead = max(1, (lookAheadMs * sampleRate / 1000.0).toInt())
    private val interpolatorReach = TAPS / 2 // samples ahead the peak detector needs
    val latencyFrames: Int = lookAhead + interpolatorReach - 1

    // Interleaved rings (dry input and shaped signal), long enough for the latency plus the interpolator's history.
    private val ringFrames = latencyFrames + TAPS + 2
    private val dry = FloatArray(ringFrames * channels)
    private val wet = FloatArray(ringFrames * channels)
    private var head = 0 // ring slot of the newest frame

    // Speech EQ: peaking band then low shelf, per carrier (one carrier except the generic layout).
    private val carriers = if (layout() == Layout.Generic) channels else 1
    private val peak = Biquad(carriers)
    private val shelf = Biquad(carriers)
    private val frame = DoubleArray(channels)

    private var gains = DoubleArray(channels) { 1.0 }
    private var sideGain = 1.0

    // Compressor (linked across channels).
    private val attack = coefficient(0.010)
    private val release = coefficient(0.250)
    private var envelope = 0.0

    // Limiter: oversampled peak -> sliding minimum over the look-ahead -> release -> moving average.
    private val ceiling = 10.0.pow(DialogueBoostTuning.CEILING_DBTP / 20.0)
    private val limiterRelease = coefficient(0.080)
    private val minValue = DoubleArray(lookAhead + 1)
    private val minPosition = LongArray(lookAhead + 1)
    private var minFront = 0
    private var minSize = 0
    private val boxRing = DoubleArray(lookAhead) { 1.0 }
    private var boxSlot = 0
    private var boxSum = lookAhead.toDouble()
    private var released = 1.0
    private var position = 0L

    // Fade between dry and shaped output.
    private var mix = 0.0
    private val fadeStep = 1.0 / (0.060 * sampleRate)
    private var warmup = 0

    private enum class Layout { Mono, Stereo, Surround, Generic }
    private fun layout() = when (channels) {
        1 -> Layout.Mono
        2 -> Layout.Stereo
        6, 8 -> Layout.Surround
        else -> Layout.Generic
    }

    private fun coefficient(seconds: Double) = exp(-1.0 / (seconds * sampleRate))

    /** Interleaved [frames] from [input] to [output]; the two may be the same array. */
    fun process(input: FloatArray, output: FloatArray, frames: Int, offset: Int = 0) {
        for (f in 0 until frames) {
            val base = offset + f * channels
            step(input, base)
            val outSlot = (head - latencyFrames + ringFrames * 2) % ringFrames * channels
            if (mix <= 0.0) {
                for (c in 0 until channels) output[base + c] = dry[outSlot + c]
            } else {
                val gain = gainFor()
                for (c in 0 until channels) {
                    val shaped = wet[outSlot + c] * gain
                    output[base + c] = if (mix >= 1.0) shaped.toFloat() else (dry[outSlot + c] * (1.0 - mix) + shaped * mix).toFloat()
                }
            }
            advanceMix()
        }
    }

    /** Clear all history (a seek or flush): the next output is [latencyFrames] of silence, then the new input. */
    fun reset() {
        dry.fill(0f)
        wet.fill(0f)
        head = 0
        peak.clear()
        shelf.clear()
        envelope = 0.0
        minFront = 0
        minSize = 0
        boxRing.fill(1.0)
        boxSlot = 0
        boxSum = lookAhead.toDouble()
        released = 1.0
        position = 0
        mix = if (applied == DialogueBoostMode.Off) 0.0 else 1.0
        warmup = 0
    }

    private fun step(input: FloatArray, base: Int) {
        if (mode != applied) switchTo(mode)
        head = (head + 1) % ringFrames
        val slot = head * channels
        for (c in 0 until channels) dry[slot + c] = input[base + c]
        val active = applied != DialogueBoostMode.Off || mix > 0.0
        if (!active) return
        shape(input, base, slot)
        detect()
    }

    private fun switchTo(next: DialogueBoostMode) {
        val wasOff = applied == DialogueBoostMode.Off && mix <= 0.0
        applied = next
        val t = DialogueBoostTuning.of(next) ?: return
        tuning = t
        peak.peaking(sampleRate, t.speechHz, t.speechQ, t.speechGainDb)
        shelf.lowShelf(sampleRate, 120.0, t.shelfGainDb)
        gains = DoubleArray(channels) { 1.0 }
        if (layout() == Layout.Surround) {
            gains[0] = db(t.frontGainDb)
            gains[1] = db(t.frontGainDb)
            gains[2] = db(t.centreGainDb)
            gains[3] = db(t.lfeGainDb)
            for (c in 4 until channels) gains[c] = db(t.surroundGainDb)
        }
        sideGain = db(t.sideGainDb)
        if (wasOff) {
            // Start from a clean path; fade in only once it holds real signal for the whole latency.
            wet.fill(0f)
            peak.clear()
            shelf.clear()
            envelope = 0.0
            minFront = 0
            minSize = 0
            boxRing.fill(1.0)
            boxSlot = 0
            boxSum = lookAhead.toDouble()
            released = 1.0
            warmup = latencyFrames + 1
        }
    }

    private fun shape(input: FloatArray, base: Int, slot: Int) {
        val t = tuning ?: return
        for (c in 0 until channels) frame[c] = input[base + c].toDouble()
        when (layout()) {
            Layout.Mono -> frame[0] = shelf.run(0, peak.run(0, frame[0]))

            Layout.Stereo -> {
                val mid = shelf.run(0, peak.run(0, (frame[0] + frame[1]) * 0.5))
                val side = (frame[0] - frame[1]) * 0.5 * sideGain
                frame[0] = mid + side
                frame[1] = mid - side
            }

            Layout.Surround -> {
                frame[2] = shelf.run(0, peak.run(0, frame[2]))
                for (c in 0 until channels) frame[c] *= gains[c]
            }

            Layout.Generic -> for (c in 0 until channels) frame[c] = shelf.run(c, peak.run(c, frame[c]))
        }
        // Linked compressor on the loudest channel; makeup is added after, the limiter catches what it pushes over.
        var level = 0.0
        for (c in 0 until channels) level = max(level, abs(frame[c]))
        envelope = if (level > envelope) attack * envelope + (1 - attack) * level else release * envelope + (1 - release) * level
        val gain = db(compressorGainDb(20.0 * log10(envelope + 1e-9), t) + t.makeupDb)
        for (c in 0 until channels) wet[slot + c] = (frame[c] * gain).toFloat()
    }

    /** Oversampled peak of the frame [interpolatorReach] back, fed to the limiter's look-ahead. */
    private fun detect() {
        val centre = (head - interpolatorReach + ringFrames) % ringFrames
        var highest = 0.0
        for (c in 0 until channels) {
            highest = max(highest, abs(wet[centre * channels + c].toDouble()))
            // Between samples a band-limited signal rises at most a few dB above its neighbours: skip the
            // interpolation while the whole kernel span stays 6 dB under the ceiling (most of a film).
            var span = 0.0
            for (k in 0 until TAPS) {
                span =
                    max(span, abs(wet[(centre - (TAPS / 2 - 1) + k + ringFrames) % ringFrames * channels + c].toDouble()))
            }
            if (span * 2 * PEAK_MARGIN < ceiling) continue
            for (phase in 0 until PHASES) {
                var sum = 0.0
                val kernel = KERNEL[phase]
                for (k in 0 until TAPS) {
                    // Samples centre-(TAPS/2-1) .. centre+TAPS/2; the newest is head.
                    val at = (centre - (TAPS / 2 - 1) + k + ringFrames) % ringFrames
                    sum += kernel[k] * wet[at * channels + c]
                }
                highest = max(highest, abs(sum))
            }
        }
        val required = if (highest * PEAK_MARGIN > ceiling) ceiling / (highest * PEAK_MARGIN) else 1.0
        pushMinimum(required)
    }

    private fun pushMinimum(value: Double) {
        val capacity = minValue.size
        while (minSize > 0) {
            val back = (minFront + minSize - 1) % capacity
            if (minValue[back] >= value) minSize-- else break
        }
        val slot = (minFront + minSize) % capacity
        minValue[slot] = value
        minPosition[slot] = position
        minSize++
        while (minPosition[minFront] <= position - lookAhead) {
            minFront = (minFront + 1) % capacity
            minSize--
        }
        position++
        val held = minValue[minFront]
        released = if (held < released) held else released + (1 - limiterRelease) * (held - released)
        boxSum += released - boxRing[boxSlot]
        boxRing[boxSlot] = released
        boxSlot = (boxSlot + 1) % lookAhead
        if (boxSlot == 0) boxSum = boxRing.sum() // keep the running sum exact over hours
    }

    private fun gainFor(): Double = min(1.0, boxSum / lookAhead)

    private fun advanceMix() {
        if (applied != DialogueBoostMode.Off) {
            if (warmup > 0) {
                warmup--
            } else if (mix < 1.0) {
                mix = min(1.0, mix + fadeStep)
            }
        } else if (mix > 0.0) {
            mix = max(0.0, mix - fadeStep)
        }
    }

    private class Biquad(count: Int) {
        private var b0 = 1.0
        private var b1 = 0.0
        private var b2 = 0.0
        private var a1 = 0.0
        private var a2 = 0.0
        private val z1 = DoubleArray(count)
        private val z2 = DoubleArray(count)

        fun clear() {
            z1.fill(0.0)
            z2.fill(0.0)
        }

        fun run(i: Int, x: Double): Double {
            val y = b0 * x + z1[i]
            z1[i] = b1 * x - a1 * y + z2[i]
            z2[i] = b2 * x - a2 * y
            return y
        }

        // RBJ audio EQ cookbook forms.
        fun peaking(rate: Int, hz: Double, q: Double, gainDb: Double) {
            val a = 10.0.pow(gainDb / 40.0)
            val w = 2 * PI * hz / rate
            val alpha = sin(w) / (2 * q)
            val a0 = 1 + alpha / a
            set((1 + alpha * a) / a0, -2 * cos(w) / a0, (1 - alpha * a) / a0, -2 * cos(w) / a0, (1 - alpha / a) / a0)
        }

        fun lowShelf(rate: Int, hz: Double, gainDb: Double) {
            val a = 10.0.pow(gainDb / 40.0)
            val w = 2 * PI * hz / rate
            val alpha = sin(w) / 2 * sqrt(2.0) // shelf slope 1
            val c = cos(w)
            val root = 2 * sqrt(a) * alpha
            val a0 = (a + 1) + (a - 1) * c + root
            set(
                a * ((a + 1) - (a - 1) * c + root) / a0,
                2 * a * ((a - 1) - (a + 1) * c) / a0,
                a * ((a + 1) - (a - 1) * c - root) / a0,
                -2 * ((a - 1) + (a + 1) * c) / a0,
                ((a + 1) + (a - 1) * c - root) / a0
            )
        }

        private fun set(nb0: Double, nb1: Double, nb2: Double, na1: Double, na2: Double) {
            b0 = nb0
            b1 = nb1
            b2 = nb2
            a1 = na1
            a2 = na2
        }
    }

    companion object {
        private const val PHASES = 3 // points between samples: 4x oversampling
        private const val TAPS = 16

        // 4x points under-read peaks near Nyquist by up to ~0.4 dB, measured against a 32x reconstruction.
        private const val PEAK_MARGIN = 1.05

        /** Hann-windowed sinc kernels for the fractional positions 1/4, 1/2, 3/4 after the centre sample. */
        private val KERNEL: Array<DoubleArray> = Array(PHASES) { p ->
            val fraction = (p + 1) / (PHASES + 1.0)
            DoubleArray(TAPS) { k ->
                val distance = (k - (TAPS / 2 - 1)) - fraction
                val sinc = if (distance == 0.0) 1.0 else sin(PI * distance) / (PI * distance)
                val window = 0.5 + 0.5 * cos(PI * distance / (TAPS / 2.0 + 1))
                sinc * window
            }
        }

        private fun db(value: Double) = 10.0.pow(value / 20.0)

        /** Soft-knee downward compression above the threshold; 0 dB below it. */
        fun compressorGainDb(levelDb: Double, t: DialogueBoostTuning): Double {
            val over = levelDb - t.thresholdDb
            val half = t.kneeDb / 2
            val slope = 1.0 / t.ratio - 1.0
            return when {
                over <= -half -> 0.0
                over >= half -> slope * over
                else -> slope * (over + half) * (over + half) / (2 * t.kneeDb)
            }
        }
    }
}
