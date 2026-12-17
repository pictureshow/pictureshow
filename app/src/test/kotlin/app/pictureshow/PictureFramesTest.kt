/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import android.app.Application
import android.net.Uri
import androidx.media3.common.C
import androidx.media3.datasource.ByteArrayDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The projector (2 GB) aborted twice on a GL out-of-memory while the zoom watch copied the screen (2026-12-17), so such
 * devices read key frames from the file instead. If the reader handed the media service wrong bytes, the zoom would
 * quietly never happen.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30], application = Application::class)
class PictureFramesTest {
    private val uri = Uri.parse("https://media.example.test/Videos/1/stream?static=true")
    private val file = ByteArray(1_000_000) { (it * 31 + it / 7).toByte() }

    @Test
    fun aTwoGigabyteDeviceNeverCopiesTheScreen() {
        assertEquals(PictureFrameRoute.File, pictureFrameRoute(lowEnd = true, sdk = 30, hasSource = true))
        assertEquals(PictureFrameRoute.None, pictureFrameRoute(lowEnd = true, sdk = 30, hasSource = false))
        assertEquals(PictureFrameRoute.None, pictureFrameRoute(lowEnd = true, sdk = 26, hasSource = true))
        assertEquals(PictureFrameRoute.Screen, pictureFrameRoute(lowEnd = false, sdk = 34, hasSource = true))
        assertEquals(PictureFrameRoute.Screen, pictureFrameRoute(lowEnd = false, sdk = 34, hasSource = false))
    }

    @Test
    fun aFileFrameCountsOnlyInTheShapeTheScreenShows() {
        assertTrue(frameMatchesPicture(72, 128, 1080f / 1920f))
        assertTrue(frameMatchesPicture(72, 127, 1080f / 1920f))
        assertFalse(frameMatchesPicture(128, 72, 1080f / 1920f), "a rotation the retriever left unapplied")
        assertFalse(frameMatchesPicture(72, 96, 1080f / 1920f))
        assertFalse(frameMatchesPicture(0, 128, 1080f / 1920f))
    }

    @Test
    fun readsTheRightBytesAtEveryOffsetForwardAndBack() {
        val reader = SourceReader(counted(), uri)
        assertEquals(file.size.toLong(), reader.size())
        for (position in listOf(0L, 8L, 4_096L, 999_990L, 12L, 500_000L, 500_100L, 3L)) {
            val buffer = ByteArray(64)
            val count = reader.read(position, buffer, 0, buffer.size)
            val expected = minOf(64, file.size - position.toInt())
            assertEquals(expected, count, "count at $position")
            val start = position.toInt()
            assertContentEquals(file.copyOfRange(start, start + expected), buffer.copyOf(expected), "bytes at $position")
        }
        reader.close()
    }

    @Test
    fun aShortJumpAheadReadsThroughTheOpenRequestAndALongOneAsksAgain() {
        var opens = 0
        val reader = SourceReader(counted { opens++ }, uri)
        val buffer = ByteArray(16)
        reader.read(0, buffer, 0, 16)
        reader.read(16, buffer, 0, 16)
        reader.read(100_000, buffer, 0, 16)
        assertEquals(1, opens)
        assertContentEquals(file.copyOfRange(100_000, 100_016), buffer)
        reader.read(100_016 + SourceReader.SKIP_THROUGH + 1, buffer, 0, 16)
        assertEquals(2, opens)
        reader.read(10, buffer, 0, 16)
        assertEquals(3, opens)
        assertContentEquals(file.copyOfRange(10, 26), buffer)
        reader.close()
    }

    @Test
    fun theEndOfTheFileReadsAsMinusOneWhetherOrNotTheServerGaveItsLength() {
        for (known in listOf(true, false)) {
            val reader = SourceReader(counted(known = known), uri)
            assertEquals(if (known) file.size.toLong() else -1L, reader.size())
            val buffer = ByteArray(32)
            assertEquals(10, reader.read(file.size - 10L, buffer, 0, 32))
            assertEquals(-1, reader.read(file.size.toLong(), buffer, 0, 32))
            assertEquals(0, reader.read(0, buffer, 0, 0))
            reader.close()
        }
    }

    @Test
    fun aSourceThatReadsNothingWithoutEndingFailsInsteadOfHanging() {
        val stalled = DataSource.Factory {
            val bytes = ByteArrayDataSource(file)
            object : DataSource by bytes {
                override fun read(buffer: ByteArray, offset: Int, length: Int): Int = 0
            }
        }
        val reader = SourceReader(stalled, uri)
        assertFailsWith<java.io.IOException> { reader.read(0, ByteArray(8), 0, 8) }
        assertFailsWith<java.io.IOException> { reader.read(1_000, ByteArray(8), 0, 8) }
        reader.close()
    }

    private fun counted(known: Boolean = true, onOpen: () -> Unit = {}) = DataSource.Factory {
        val bytes = ByteArrayDataSource(file)
        object : DataSource by bytes {
            override fun open(dataSpec: DataSpec): Long {
                onOpen()
                val remaining = bytes.open(dataSpec)
                return if (known) remaining else C.LENGTH_UNSET.toLong()
            }
        }
    }
}
