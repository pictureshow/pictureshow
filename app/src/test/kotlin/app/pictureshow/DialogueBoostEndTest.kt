/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package app.pictureshow

import android.app.Application
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessingPipeline
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import com.google.common.collect.ImmutableList
import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * PLAY-35: the boost adds its look-ahead's last 5 ms at the end of a title, once. Media3 repeats the end signal on
 * every pass while a processor before it has ended (the trimmer, on an MP4 whose sound has padding), and answering each
 * one with another 5 ms kept the sound going forever: the clip froze on its last frame and the next never came
 * (play-through 2026-12-17, saved TikToks on phone and TV).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30], application = Application::class)
class DialogueBoostEndTest {
    private val format = AudioProcessor.AudioFormat(44_100, 2, C.ENCODING_PCM_16BIT)
    private val tailBytes = app.pictureshow.core.playback.DialogueBoost(44_100, 2).latencyFrames * format.bytesPerFrame

    /** Stands where Media3's trimmer does: passes sound through and ends with the stream. */
    private open class PassThrough : BaseAudioProcessor() {
        override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat) = inputAudioFormat
        override fun queueInput(inputBuffer: ByteBuffer) {
            if (inputBuffer.hasRemaining()) replaceOutputBuffer(inputBuffer.remaining()).put(inputBuffer).flip()
        }
    }

    private fun pipeline(vararg processors: AudioProcessor) = AudioProcessingPipeline(ImmutableList.copyOf(processors)).apply {
        configure(format)
        flush(AudioProcessor.StreamMetadata.DEFAULT)
    }

    private fun sound(bytes: Int) = ByteBuffer.allocateDirect(bytes).order(ByteOrder.nativeOrder())

    /** Reads the pipeline as the audio sink does and returns the bytes that came out, or fails if it never ends. */
    private fun AudioProcessingPipeline.drain(): Int {
        var bytes = 0
        repeat(50) {
            if (isEnded) return bytes
            val out = output
            bytes += out.remaining()
            out.position(out.limit())
        }
        throw AssertionError("the sound never ended: $bytes bytes after the end signal")
    }

    private fun AudioProcessingPipeline.play(bytes: Int): Int {
        queueInput(sound(bytes))
        val out = output
        val read = out.remaining()
        out.position(out.limit())
        return read
    }

    @Test
    fun theTailComesOnceAfterAProcessorThatEnded() {
        val pipeline = pipeline(PassThrough(), DialogueBoostAudioProcessor(DialogueBoostControl()))
        assertEquals(4_096, pipeline.play(4_096))
        pipeline.queueEndOfStream()
        assertEquals(tailBytes, pipeline.drain())
        assertTrue(pipeline.isEnded)
    }

    @Test
    fun theTailComesOnceOnItsOwnAndAgainAfterASeek() {
        val pipeline = pipeline(DialogueBoostAudioProcessor(DialogueBoostControl()))
        repeat(2) {
            pipeline.play(4_096)
            pipeline.queueEndOfStream()
            assertEquals(tailBytes, pipeline.drain())
            pipeline.flush(AudioProcessor.StreamMetadata.DEFAULT)
        }
    }

    /** At another speed a processor follows the boost; the last sound it hasn't taken yet must not be overwritten. */
    @Test
    fun theTailWaitsForSoundNotYetTaken() {
        val slow = object : PassThrough() {
            override fun queueInput(inputBuffer: ByteBuffer) {
                val take = minOf(inputBuffer.remaining(), 1_024)
                if (take == 0) return
                val out = replaceOutputBuffer(take)
                repeat(take) { out.put(inputBuffer.get()) }
                out.flip()
            }
        }
        val pipeline = pipeline(PassThrough(), DialogueBoostAudioProcessor(DialogueBoostControl()), slow)
        pipeline.queueInput(sound(4_096))
        pipeline.queueEndOfStream()
        assertEquals(4_096 + tailBytes, pipeline.drain())
    }

    @Test
    fun nothingPlayedEndsAtOnce() {
        val pipeline = pipeline(PassThrough(), DialogueBoostAudioProcessor(DialogueBoostControl()))
        pipeline.queueEndOfStream()
        assertEquals(0, pipeline.drain())
    }
}
