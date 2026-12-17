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
import app.pictureshow.core.playback.PictureBand
import app.pictureshow.core.playback.PictureBandWatch
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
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
    }

    @Test
    fun everyDeviceReadsTheFileWhenItCanAndCopiesTheScreenOnlyWithout() {
        assertEquals(PictureFrameRoute.File, pictureFrameRoute(lowEnd = false, sdk = 34, hasSource = true))
        assertEquals(PictureFrameRoute.Screen, pictureFrameRoute(lowEnd = false, sdk = 34, hasSource = false))
        assertEquals(PictureFrameRoute.Screen, pictureFrameRoute(lowEnd = false, sdk = 26, hasSource = true))
    }

    @Test
    fun theFileIsReadBeforeTheFirstFrameButTheScreenOnlyWhilePlaying() {
        assertTrue(pictureSampleTurn(fromFile = true, quick = true, tries = 0, playing = false, covered = true), "before the first frame")
        assertTrue(pictureSampleTurn(fromFile = true, quick = true, tries = FILE_EAGER_TRIES - 1, playing = false, covered = false))
        assertFalse(
            pictureSampleTurn(fromFile = true, quick = true, tries = FILE_EAGER_TRIES, playing = false, covered = false),
            "paused later"
        )
        assertFalse(pictureSampleTurn(fromFile = true, quick = false, tries = 0, playing = false, covered = false), "decided and paused")
        assertTrue(pictureSampleTurn(fromFile = true, quick = false, tries = 99, playing = true, covered = true))
        assertFalse(pictureSampleTurn(fromFile = false, quick = true, tries = 0, playing = false, covered = false))
        assertFalse(pictureSampleTurn(fromFile = false, quick = true, tries = 0, playing = true, covered = true), "no copy of the shutter")
        assertTrue(pictureSampleTurn(fromFile = false, quick = true, tries = 0, playing = true, covered = false))
    }

    @Test
    fun theFileStatesItsShapeAfterItsRotation() {
        assertEquals(1080f / 1920f, filePicture(1080, 1920, 0, 81_015)?.aspect)
        assertEquals(1080f / 1920f, filePicture(1920, 1080, 90, null)?.aspect, "a phone clip stored on its side")
        assertEquals(81_015L, filePicture(1080, 1920, 0, 81_015)?.durationMs)
        assertNull(filePicture(1080, 1920, 0, 0)?.durationMs)
        assertNull(filePicture(null, 1920, 0, 81_015))
        assertNull(filePicture(0, 1920, 0, 81_015))
        assertTrue(pictureSameShape(0.5625f, 0.5664f), "a quality change rounds the size")
        assertFalse(pictureSameShape(0.5625f, 0.75f))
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
    fun theSampleTablesAndTheFrameAreEachFetchedOnceHoweverOftenTheReadsJumpBetweenThem() {
        var opens = 0
        val reader = SourceReader(counted { opens++ }, uri)
        assertEquals(file.size.toLong(), reader.size())
        val buffer = ByteArray(2_048)
        // The media service's pattern: a peek into the sample tables near the start, then the frame further on, again and again.
        repeat(20) { step ->
            reader.read(40_000L + step * 64, buffer, 0, 16)
            reader.read(600_000L + step * 2_048, buffer, 0, buffer.size)
            assertContentEquals(file.copyOfRange(600_000 + step * 2_048, 600_000 + step * 2_048 + 2_048), buffer)
        }
        val blocks = setOf(0L, 600_000L / SourceReader.BLOCK, (600_000L + 20 * 2_048) / SourceReader.BLOCK)
        assertEquals(blocks.size, opens)
        reader.close()
    }

    @Test
    fun aReadAcrossBlocksIsWhole() {
        val reader = SourceReader(counted(), uri)
        val buffer = ByteArray(200_000)
        assertEquals(buffer.size, reader.read(SourceReader.BLOCK - 10L, buffer, 0, buffer.size))
        assertContentEquals(file.copyOfRange(SourceReader.BLOCK - 10, SourceReader.BLOCK - 10 + 200_000), buffer)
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

    @Test
    fun beforeDecidingTheWatchLooksAFewSecondsAheadAndKeepsComingBackToThePictureOnScreen() {
        val looks = (0 until 9).map { pictureFileSampleMs(10_000, 81_015, quick = true, attempt = it) }
        assertEquals(listOf(10_000L, 12_000L, 14_000L, 16_000L, 10_000L, 12_000L, 14_000L, 16_000L, 10_000L), looks)
        assertEquals(30_000, pictureFileSampleMs(30_000, 81_015, quick = false, attempt = 7), "once decided: the picture as it plays")
        assertEquals(80_015, pictureFileSampleMs(79_500, 81_015, quick = true, attempt = 3), "never past the last second")
        assertEquals(6_000, pictureFileSampleMs(0, -9_223_372_036_854_775_807L, quick = true, attempt = 3), "length unknown")
    }

    @Test
    fun theWatchStartsOverForANewShapeButNotWhenThePlayersSizeFirstArrives() {
        val shapes = PictureShapeChanges()
        assertEquals(0, shapes.of(null), "no size yet: the file's shape")
        assertEquals(0, shapes.of(0.5625f), "the player's size arrives")
        assertEquals(0, shapes.of(0.5664f), "a quality change")
        assertEquals(1, shapes.of(1.7778f), "a new shape, even after the viewer chose")
        assertEquals(1, shapes.of(null))
        assertEquals(2, shapes.of(0.5625f))
    }

    @Test
    fun aRepeatedKeyFrameTriesTheNextPlaceStraightAwayButNotForever() {
        val later = FILE_EAGER_TRIES
        assertEquals(PictureBandWatch.SAMPLE_EVERY_MS, pictureFilePause(quick = true, lowEnd = true, repeats = 0, tries = later))
        assertEquals(0, pictureFilePause(quick = true, lowEnd = true, repeats = 1, tries = later))
        assertEquals(0, pictureFilePause(quick = true, lowEnd = true, repeats = FILE_LOOK_STEPS - 1, tries = later))
        assertEquals(
            PictureBandWatch.SAMPLE_EVERY_MS,
            pictureFilePause(quick = true, lowEnd = true, repeats = FILE_LOOK_STEPS, tries = later)
        )
        assertEquals(
            LOW_END_SETTLED_MS,
            pictureFilePause(quick = false, lowEnd = true, repeats = 2, tries = 0),
            "once decided, never in a hurry"
        )
    }

    @Test
    fun theFirstLooksFollowEachOtherSoTheBandIsFoundAroundTheFirstFrame() {
        assertEquals(0, pictureFilePause(quick = true, lowEnd = true, repeats = 0, tries = 0))
        assertEquals(0, pictureFilePause(quick = true, lowEnd = false, repeats = 0, tries = FILE_EAGER_TRIES - 1))
        assertEquals(
            PictureBandWatch.SAMPLE_EVERY_MS,
            pictureFilePause(quick = true, lowEnd = false, repeats = 0, tries = FILE_EAGER_TRIES)
        )
    }

    @Test
    fun aFrameFromAheadNeverStartsAZoomOnItsOwn() {
        val band = PictureBand(top = 0.34f, bottom = 0.66f)
        assertTrue(pictureFileLooksAtScreen(quick = true, attempt = 0))
        assertFalse(pictureFileLooksAtScreen(quick = true, attempt = 1))
        assertTrue(pictureFileLooksAtScreen(quick = true, attempt = FILE_LOOK_STEPS))
        assertTrue(pictureFileLooksAtScreen(quick = false, attempt = 3), "once decided, every look is at the screen")
        assertFalse(pictureZoomTakes(band, fromFile = true, atScreen = false, agrees = true))
        assertTrue(pictureZoomTakes(band, fromFile = true, atScreen = true, agrees = true))
        assertFalse(pictureZoomTakes(band, fromFile = true, atScreen = true, agrees = false), "the screen's frame has no bars")
        assertTrue(pictureZoomTakes(null, fromFile = true, atScreen = false, agrees = false), "no band: stay whole or zoom out at once")
        assertTrue(pictureZoomTakes(band, fromFile = false, atScreen = false, agrees = false), "a screen copy is what the screen shows")
    }

    private fun counted(known: Boolean = true, onOpen: () -> Unit = {}) = DataSource.Factory {
        val bytes = ByteArrayDataSource(file)
        object : DataSource by bytes {
            override fun open(dataSpec: DataSpec): Long {
                onOpen()
                // Like an HTTP server, a range running past the end is cut at the end.
                val available = file.size - dataSpec.position
                val clamped = if (dataSpec.length != C.LENGTH_UNSET.toLong() && dataSpec.length > available) {
                    dataSpec.subrange(0, available)
                } else {
                    dataSpec
                }
                val remaining = bytes.open(clamped)
                return if (known) remaining else C.LENGTH_UNSET.toLong()
            }
        }
    }
}
