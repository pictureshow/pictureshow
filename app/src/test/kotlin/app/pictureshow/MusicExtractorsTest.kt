/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package app.pictureshow

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.extractor.Extractor
import androidx.media3.extractor.PositionHolder
import androidx.media3.extractor.SeekMap
import androidx.media3.test.utils.FakeExtractorInput
import androidx.media3.test.utils.FakeExtractorOutput
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** MP3 files as they lie on a server, opened and jumped in the way the player does it (Media3's ProgressiveMediaPeriod). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30], application = android.app.Application::class)
class MusicExtractorsTest {
    /** One MPEG-1 Layer III frame at 44.1 kHz whose body holds its own number, so a test can tell which one it was given. */
    private fun frame(number: Int, kbps: Int): ByteArray {
        val index = RATES.indexOf(kbps)
        // As encoders do: a frame gets a byte more whenever the bitrate would otherwise fall behind.
        val size = 144_000L * kbps * (number + 1) / 44_100 - 144_000L * kbps * number / 44_100
        val padding = if (size > 144_000L * kbps / 44_100) 2 else 0
        val bytes = ByteBuffer.allocate(size.toInt())
        bytes.put(0xFF.toByte()).put(0xFB.toByte()).put((index shl 4 or padding).toByte()).put(0)
        bytes.position(40)
        bytes.putInt(number)
        return bytes.array()
    }

    private fun file(vararg parts: Pair<Int, Int>): ByteArray {
        val out = ByteArrayOutputStream()
        var number = 0
        parts.forEach { (frames, kbps) -> repeat(frames) { out.write(frame(number++, kbps)) } }
        return out.toByteArray()
    }

    private fun lengthUs(frames: Int) = frames * FRAME_US

    private inner class Listening(private val data: ByteArray, serverLengthUs: Long, hideSize: Boolean = false) {
        private val input = FakeExtractorInput.Builder().setData(data).setSimulateUnknownLength(hideSize).build()
        private val output = FakeExtractorOutput()
        private val holder = PositionHolder()

        /** Times the file had to be opened at another place, and the furthest byte read. */
        var reopened = 0
            private set
        var furthest = 0L
            private set
        private val extractor: Extractor = MusicExtractorsFactory(serverLengthUs)
            .createExtractors(Uri.parse("http://server/Audio/song/stream"), emptyMap())
            .first {
                input.resetPeekPosition()
                it.sniff(input).also { input.resetPeekPosition() }
            }
            .also { it.init(output) }
        val map: SeekMap get() = requireNotNull(output.seekMap)
        private val track get() = output.trackOutputs[0]

        /** Reads until [samples] frames have come out; false at the end of the file. */
        fun read(samples: Int): Boolean {
            while (output.numberOfTracks == 0 || track.sampleCount < samples) {
                when (extractor.read(input, holder)) {
                    Extractor.RESULT_END_OF_INPUT -> return false
                    Extractor.RESULT_SEEK -> {
                        reopened++
                        input.setPosition(holder.position.toInt())
                    }
                }
                furthest = maxOf(furthest, input.position)
            }
            return true
        }

        fun jump(toUs: Long): Pair<Long, Int> {
            val from = map.getSeekPoints(toUs).first.position
            output.clearTrackOutputs()
            input.setPosition(from.toInt())
            extractor.seek(from, toUs)
            assertTrue(read(1), "Nothing to hear after a jump to $toUs")
            return track.getSampleTimeUs(0) to number(0)
        }
        fun number(sample: Int) = ByteBuffer.wrap(track.getSampleData(sample)).getInt(40)
        val count get() = track.sampleCount
        val lastTimeUs get() = track.getSampleTimeUs(count - 1)
    }

    /** The clock and the sound agree: the frame heard is the one that belongs at that time. */
    private fun assertLands(song: Listening, toUs: Long) {
        val (atUs, number) = song.jump(toUs)
        assertTrue(abs(atUs - toUs) < 150_000, "Asked for $toUs, clock says $atUs")
        assertTrue(abs(number * FRAME_US - atUs) < FRAME_US, "Clock says $atUs, but frame $number is at ${number * FRAME_US}")
    }

    @Test fun aFileOfChangingBitrateWithoutAHeaderHasTheServersLengthAndJumpsLandRight() {
        // Quiet first: judged by its first frame, 52 s would be 312.
        val song = Listening(file(1_000 to 32, 1_000 to 320), lengthUs(2_000))
        assertTrue(song.read(100))
        assertEquals(lengthUs(2_000), song.map.durationUs)
        assertTrue(song.map.isSeekable)
        assertEquals((0 until 100).toList(), (0 until 100).map(song::number), "Every frame once, from the first")
        assertTrue(song.reopened <= 1)
        assertLands(song, lengthUs(1_900))
        assertLands(song, lengthUs(300))
        assertLands(song, lengthUs(1_500))
        while (song.read(song.count + 100)) Unit
        assertEquals(1_999, song.number(song.count - 1))
        assertTrue(abs(song.lastTimeUs - lengthUs(1_999)) < 2 * FRAME_US, "The clock at the end: ${song.lastTimeUs}")
        assertTrue(abs(song.map.durationUs - lengthUs(2_000)) < 2 * FRAME_US)
    }

    @Test fun aLoudBeginningIsMisjudgedTheOtherWay() {
        val song = Listening(file(1_000 to 320, 1_000 to 32), lengthUs(2_000))
        assertTrue(song.read(10))
        assertEquals(lengthUs(2_000), song.map.durationUs)
        assertLands(song, lengthUs(1_900))
    }

    /** The usual old MP3: one bitrate, no header. Its place in the file is known, so a jump reads nothing in between. */
    @Test fun aFileOfOneBitrateJumpsWithoutReadingWhatLiesBetween() {
        val data = file(2_000 to 128)
        // The server's length is rounded and a little off.
        val song = Listening(data, lengthUs(2_000) + 300_000)
        assertTrue(song.read(10))
        assertEquals(0, song.reopened)
        assertTrue(abs(song.map.durationUs - lengthUs(2_000)) < 2 * FRAME_US)
        assertTrue(song.map.getSeekPoints(lengthUs(1_800)).first.position > data.size * 85L / 100)
        assertLands(song, lengthUs(1_800))
        assertTrue(song.furthest > data.size * 85L / 100)
    }

    @Test fun withoutTheServersLengthTheFileIsReadAsItAlwaysWas() {
        val song = Listening(file(1_000 to 32, 1_000 to 320), C.TIME_UNSET)
        assertTrue(song.read(10))
        assertEquals(0, song.reopened)
        assertTrue(song.map.isSeekable)
        assertTrue(song.map.durationUs > lengthUs(8_000))
    }

    @Test fun aFileWhoseSizeIsUnknownStillJumps() {
        val song = Listening(file(1_000 to 32, 1_000 to 320), lengthUs(2_000), hideSize = true)
        assertTrue(song.read(10))
        assertEquals(lengthUs(2_000), song.map.durationUs)
        assertLands(song, lengthUs(1_900))
    }

    private companion object {
        val RATES = listOf(0, 32, 40, 48, 56, 64, 80, 96, 112, 128, 160, 192, 224, 256, 320)
        const val FRAME_US = 1_152_000_000L / 44_100
    }
}
