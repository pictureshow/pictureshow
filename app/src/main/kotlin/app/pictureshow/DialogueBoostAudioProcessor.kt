/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import app.pictureshow.core.playback.DialogueBoost
import app.pictureshow.core.playback.DialogueBoostMode
import app.pictureshow.core.playback.raisedSample
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.roundToInt

/** PLAY-35: the viewer's choice, read by the audio thread at each buffer. One per player output. */
class DialogueBoostControl {
    @Volatile var mode: DialogueBoostMode = DialogueBoostMode.Off

    /** SET-33: makes up for what a mix down to stereo loses. */
    @Volatile var gainDb: Int = 0
}

/**
 * PLAY-35: dialogue boost in Media3's PCM chain. Encoded passthrough never reaches audio processors, so this only ever
 * shapes decoded audio. Active for 16-bit and float PCM of 1-8 channels in every mode, so switching never reconfigures
 * the sink; Off passes samples through unchanged (delayed by the limiter's 5 ms look-ahead, as the other modes are).
 */
@UnstableApi
class DialogueBoostAudioProcessor(private val control: DialogueBoostControl) : BaseAudioProcessor() {
    private var boost: DialogueBoost? = null
    private var scratch = FloatArray(0)
    private var tail = Tail.None

    /** The look-ahead's last frames: asked for by the end signal, then written once. */
    private enum class Tail { None, Due, Written }

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        val encoding = inputAudioFormat.encoding
        val pcm = encoding == C.ENCODING_PCM_16BIT || encoding == C.ENCODING_PCM_FLOAT
        if (!pcm || inputAudioFormat.channelCount !in 1..8 || inputAudioFormat.sampleRate !in 8_000..384_000) {
            return AudioProcessor.AudioFormat.NOT_SET
        }
        return inputAudioFormat
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        if (tail == Tail.Due && !inputBuffer.hasRemaining()) {
            writeTail()
            return
        }
        if (!inputBuffer.hasRemaining()) return
        val format = inputAudioFormat
        val dsp = boost ?: DialogueBoost(format.sampleRate, format.channelCount).also { boost = it }
        dsp.mode = control.mode
        val float = format.encoding == C.ENCODING_PCM_FLOAT
        val samples = inputBuffer.remaining() / (if (float) 4 else 2)
        val frames = samples / format.channelCount
        if (frames == 0) return
        if (scratch.size < samples) scratch = FloatArray(samples)
        val input = inputBuffer.order(ByteOrder.nativeOrder())
        if (float) {
            for (i in 0 until samples) scratch[i] = input.getFloat()
        } else {
            for (i in 0 until samples) scratch[i] = input.getShort() / 32768f
        }
        dsp.process(scratch, scratch, frames)
        raise(samples)
        write(scratch, samples, float)
    }

    /**
     * The look-ahead's last frames still have to come out, so the end of a title is not cut by 5 ms. Media3 repeats
     * this signal on every pass while the processor before has ended, so only the first asks for them: answering each
     * one kept the sound, and the title, going forever. They are written at the next [queueInput], which comes once
     * the output before them has been taken.
     */
    override fun onQueueEndOfStream() {
        if (boost != null && tail == Tail.None) tail = Tail.Due
    }

    override fun isEnded(): Boolean = tail != Tail.Due && super.isEnded()

    private fun writeTail() {
        tail = Tail.Written
        val dsp = boost ?: return
        val samples = dsp.latencyFrames * inputAudioFormat.channelCount
        if (scratch.size < samples) scratch = FloatArray(samples)
        scratch.fill(0f, 0, samples)
        dsp.process(scratch, scratch, dsp.latencyFrames)
        raise(samples)
        write(scratch, samples, inputAudioFormat.encoding == C.ENCODING_PCM_FLOAT)
    }

    private fun raise(samples: Int) {
        val gain = control.gainDb
        if (gain > 0) for (i in 0 until samples) scratch[i] = raisedSample(scratch[i], gain)
    }

    private fun write(values: FloatArray, samples: Int, float: Boolean) {
        val out = replaceOutputBuffer(samples * if (float) 4 else 2)
        if (float) {
            for (i in 0 until samples) out.putFloat(values[i])
        } else {
            for (i in 0 until samples) out.putShort((values[i] * 32768f).roundToInt().coerceIn(-32768, 32767).toShort())
        }
        out.flip()
    }

    override fun onFlush(streamMetadata: AudioProcessor.StreamMetadata) {
        tail = Tail.None
        val format = inputAudioFormat
        val dsp = boost
        // A new format arrives through flush: rebuild for it; otherwise a seek clears the history.
        if (dsp != null && (dsp.sampleRate != format.sampleRate || dsp.channels != format.channelCount)) boost = null else dsp?.reset()
    }

    override fun onReset() {
        tail = Tail.None
        boost = null
        scratch = FloatArray(0)
    }
}
