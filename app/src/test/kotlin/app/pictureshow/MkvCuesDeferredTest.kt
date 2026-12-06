/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
@file:androidx.annotation.OptIn(
    androidx.media3.common.util.UnstableApi::class,
    androidx.media3.common.util.ExperimentalApi::class
)

package app.pictureshow

import android.app.Application
import android.net.Uri
import androidx.media3.common.C
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.extractor.DefaultExtractorInput
import androidx.media3.extractor.DefaultExtractorsFactory
import androidx.media3.extractor.ExtractorOutput
import androidx.media3.extractor.PositionHolder
import androidx.media3.extractor.SeekMap
import androidx.media3.extractor.TrackOutput
import androidx.media3.extractor.mkv.MatroskaExtractor
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.Dispatchers
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30], application = Application::class)
class MkvCuesDeferredTest {
    @BeforeTest
    fun clearBefore() = MkvCuesCache.clear()

    @AfterTest
    fun clearAfter() = MkvCuesCache.clear()

    @Test
    fun scannerExtractsSeekHeadCuesTimecodeScaleAndVideoTrackAcrossArbitraryChunksAndSkips() {
        val mkv = buildSyntheticMkv(
            timecodeScaleNs = 500_000L,
            durationUnits = 120_000.0,
            attachmentBytes = 4096,
            cueEntries = listOf(
                CueEntry(timeUnits = 0L, track = 1, clusterRelPos = 0L),
                CueEntry(timeUnits = 10_000L, track = 1, clusterRelPos = 50_000L)
            )
        )
        // Feed 1 byte at a time AND exercise skip() across the Void/Attachment padding.
        val scanner = MkvHeaderScanner()
        var pos = 0
        while (pos < mkv.bytes.size && !scanner.done) {
            if (pos == mkv.attachmentBodyStart) {
                scanner.skip(pos.toLong(), 4096L)
                pos += 4096
            } else {
                scanner.feed(pos.toLong(), mkv.bytes, pos, 1)
                pos++
            }
        }
        assertTrue(scanner.isMatroska)
        assertTrue(scanner.done)
        assertEquals(mkv.segmentContentPosition.toLong(), scanner.segmentContentPosition)
        assertEquals(mkv.cuesAbsolutePosition.toLong(), scanner.cuesPosition)
        assertEquals(500_000L, scanner.timecodeScaleNs)
        assertEquals(1, scanner.videoTrackNumber)
        assertEquals(mkv.firstClusterPosition.toLong(), scanner.firstClusterPosition)
    }

    @Test
    fun scannerIgnoresNonMatroskaStreamsImmediately() {
        val scanner = MkvHeaderScanner()
        val mp4 = byteArrayOf(0x00, 0x00, 0x00, 0x18, 'f'.code.toByte(), 't'.code.toByte(), 'y'.code.toByte(), 'p'.code.toByte())
        scanner.feed(0L, mp4, 0, mp4.size)
        assertFalse(scanner.isMatroska)
        assertTrue(scanner.done)
        assertNull(scanner.cuesPosition)
    }

    @Test
    fun parserBuildsSortedIndexSeekMapPickingVideoTrack() {
        val mkv = buildSyntheticMkv(
            timecodeScaleNs = 1_000_000L,
            durationUnits = 30_000.0,
            cueEntries = listOf(
                // Unsorted + audio track 2 mixed in + duplicate timestamp on track 1
                CueEntry(timeUnits = 20_000L, track = 1, clusterRelPos = 90_000L),
                CueEntry(timeUnits = 10_000L, track = 2, clusterRelPos = 45_000L),
                CueEntry(timeUnits = 10_000L, track = 1, clusterRelPos = 40_000L),
                CueEntry(timeUnits = 10_000L, track = 1, clusterRelPos = 40_500L),
                CueEntry(timeUnits = 0L, track = 1, clusterRelPos = 1000L)
            )
        )
        val cuesSlice = mkv.bytes.copyOfRange(mkv.cuesAbsolutePosition, mkv.bytes.size)
        val parsed = assertNotNull(
            MkvCuesParser.parse(
                cuesSlice,
                cuesSlice.size,
                mkv.segmentContentPosition.toLong(),
                1_000_000L,
                videoTrackNumber = 1,
                durationUs = 30_000_000L
            )
        )
        assertEquals(3, parsed.pointCount)
        assertTrue(parsed.seekMap.isSeekable)
        assertEquals(30_000_000L, parsed.seekMap.durationUs)
        assertEquals(
            mkv.segmentContentPosition + 40_000L,
            parsed.seekMap.getSeekPoints(10_000_000L).first.position
        )
        assertEquals(
            mkv.segmentContentPosition + 90_000L,
            parsed.seekMap.getSeekPoints(20_000_000L).first.position
        )
    }

    @Test
    fun coldStartSkipsEndOfFileCueReadOnCriticalPathThenLoadsAfterReadyAndCachesForWarmPlay() {
        val mkv = buildSyntheticMkv(
            timecodeScaleNs = 1_000_000L,
            durationUnits = 60_000.0,
            cueEntries = listOf(
                CueEntry(timeUnits = 0L, track = 1, clusterRelPos = mkvRelCluster(0)),
                CueEntry(timeUnits = 30_000L, track = 1, clusterRelPos = mkvRelCluster(1))
            )
        )
        val cueOpens = AtomicInteger(0)
        val loadFinished = CountDownLatch(1)
        val diagnostics = mutableListOf<String>()
        val cuesFactory = DataSource.Factory {
            cueOpens.incrementAndGet()
            ByteArrayRangeDataSource(mkv.bytes)
        }
        val deferred = DeferredMkvCues(
            mediaUri = Uri.parse("https://media.example.test/Videos/1/stream.mkv"),
            cacheKey = "srv:source-1",
            startPositionMs = 0L,
            dataSourceFactory = cuesFactory,
            diagnostic = { line ->
                diagnostics.add(line)
                if (line.startsWith("event=loaded")) loadFinished.countDown()
            },
            ioDispatcher = Dispatchers.IO,
            clock = { 100L }
        )
        assertTrue(deferred.disableStartupCueSeek)

        val published = runMatroskaThroughHeader(mkv.bytes, deferred)
        assertNotNull(published)
        assertTrue(published.isSeekable, "Deferred SeekMap must remain seekable")
        assertEquals(60_000_000L, published.durationUs)
        // Critical-path proof: ZERO cue HTTP requests before onFirstReady()!
        assertEquals(0, cueOpens.get(), "Startup must not open end-of-file cues before ready")
        assertTrue(diagnostics.any { it.startsWith("event=deferred") })

        // Now playback reaches first ready -> background load runs and populates cache.
        deferred.onFirstReady()
        assertTrue(loadFinished.await(5, TimeUnit.SECONDS), "Background cue load did not finish")
        assertEquals(1, cueOpens.get())
        assertTrue(diagnostics.any { it.startsWith("event=loaded status=ok points=2") })

        val seekAt30s = published.getSeekPoints(30_000_000L)
        assertEquals(mkv.segmentContentPosition + mkvRelCluster(1), seekAt30s.first.position)
        deferred.cancel()

        // Warm second play (even with startPositionMs > 0 resume!): cache hit, 0 cue opens!
        val warmOpens = AtomicInteger(0)
        val warmDiag = mutableListOf<String>()
        val warm = DeferredMkvCues(
            mediaUri = Uri.parse("https://media.example.test/Videos/1/stream.mkv"),
            cacheKey = "srv:source-1",
            startPositionMs = 30_000L,
            dataSourceFactory = DataSource.Factory {
                warmOpens.incrementAndGet()
                ByteArrayRangeDataSource(mkv.bytes)
            },
            diagnostic = { warmDiag.add(it) },
            ioDispatcher = Dispatchers.IO,
            clock = { 200L }
        )
        assertTrue(warm.disableStartupCueSeek, "Warm resume should skip startup cue seek on cache hit")
        val warmMap = assertNotNull(runMatroskaThroughHeader(mkv.bytes, warm))
        assertTrue(warmMap.isSeekable)
        assertEquals(mkv.segmentContentPosition + mkvRelCluster(1), warmMap.getSeekPoints(30_000_000L).first.position)
        assertEquals(0, warmOpens.get(), "Warm play must hit cache with zero cue requests")
        assertTrue(warmDiag.any { it.startsWith("event=cache-hit") })
        warm.cancel()
    }

    @Test
    fun earlySeekBeforeReadyTriggersAndAwaitsExactClusterOffsetAndCancelUnblocksCleanly() {
        val mkv = buildSyntheticMkv(
            timecodeScaleNs = 1_000_000L,
            durationUnits = 60_000.0,
            cueEntries = listOf(
                CueEntry(timeUnits = 0L, track = 1, clusterRelPos = mkvRelCluster(0)),
                CueEntry(timeUnits = 25_000L, track = 1, clusterRelPos = mkvRelCluster(1))
            )
        )
        val deferred = DeferredMkvCues(
            mediaUri = Uri.parse("https://media.example.test/Videos/2/stream.mkv"),
            cacheKey = "srv:source-2",
            startPositionMs = 0L,
            dataSourceFactory = DataSource.Factory { ByteArrayRangeDataSource(mkv.bytes) },
            ioDispatcher = Dispatchers.IO,
            clock = { 300L }
        )
        val published = assertNotNull(runMatroskaThroughHeader(mkv.bytes, deferred))
        // Seek BEFORE onFirstReady() is called: getSeekPoints triggers load and returns exact offset.
        val points = published.getSeekPoints(25_000_000L)
        assertEquals(mkv.segmentContentPosition + mkvRelCluster(1), points.first.position)
        deferred.cancel()
    }

    private fun mkvRelCluster(index: Int): Long = 10_000L + index * 20_000L

    private fun runMatroskaThroughHeader(bytes: ByteArray, deferred: DeferredMkvCues): SeekMap? {
        val base = DefaultExtractorsFactory().apply {
            if (deferred.disableStartupCueSeek) {
                setMatroskaExtractorFlags(MatroskaExtractor.FLAG_DISABLE_SEEK_FOR_CUES)
            }
        }
        val extractor = deferred.wrapExtractors(base).createExtractors().first {
            // Find the wrapped MatroskaExtractor by sniffing the synthetic MKV bytes.
            val sniffSource = ByteArrayRangeDataSource(bytes).also { ds -> ds.open(DataSpec(Uri.EMPTY)) }
            val sniffInput = DefaultExtractorInput(sniffSource, 0, bytes.size.toLong())
            runCatching { it.sniff(sniffInput) }.getOrDefault(false)
        }
        var published: SeekMap? = null
        val trackOutput = object : TrackOutput {
            override fun format(format: androidx.media3.common.Format) = Unit
            override fun sampleData(
                input: androidx.media3.common.DataReader,
                length: Int,
                allowEndOfInput: Boolean,
                sampleDataPart: Int
            ): Int = input.read(ByteArray(length), 0, length)
            override fun sampleData(data: androidx.media3.common.util.ParsableByteArray, length: Int, sampleDataPart: Int) {
                data.skipBytes(length)
            }
            override fun sampleMetadata(timeUs: Long, flags: Int, size: Int, offset: Int, cryptoData: TrackOutput.CryptoData?) = Unit
        }
        extractor.init(object : ExtractorOutput {
            override fun track(id: Int, type: Int): TrackOutput = trackOutput
            override fun endTracks() = Unit
            override fun seekMap(seekMap: SeekMap) {
                published = seekMap
            }
        })
        val source = ByteArrayRangeDataSource(bytes)
        source.open(DataSpec(Uri.EMPTY))
        val input = DefaultExtractorInput(source, 0, bytes.size.toLong())
        val posHolder = PositionHolder()
        var iterations = 0
        while (published == null && iterations++ < 64) {
            val result = extractor.read(input, posHolder)
            assertFalse(
                result == androidx.media3.extractor.Extractor.RESULT_SEEK,
                "Startup with deferred cues must never request a seek to end-of-file"
            )
            if (result == androidx.media3.extractor.Extractor.RESULT_END_OF_INPUT) break
        }
        return published
    }

    private data class CueEntry(val timeUnits: Long, val track: Int, val clusterRelPos: Long)

    private data class SyntheticMkv(
        val bytes: ByteArray,
        val segmentContentPosition: Int,
        val attachmentBodyStart: Int,
        val firstClusterPosition: Int,
        val cuesAbsolutePosition: Int
    )

    private fun buildSyntheticMkv(
        timecodeScaleNs: Long,
        durationUnits: Double,
        attachmentBytes: Int = 0,
        cueEntries: List<CueEntry>
    ): SyntheticMkv {
        val ebmlBody = concat(
            ebmlElement(0x4282, "matroska".toByteArray()),
            ebmlElement(0x4287, byteArrayOf(4)),
            ebmlElement(0x4285, byteArrayOf(2))
        )
        val ebml = ebmlElement(0x1A45DFA3, ebmlBody)

        val infoBody = concat(
            ebmlElement(0x2AD7B1, uintBytes(timecodeScaleNs)),
            ebmlElement(0x4489, doubleBytes(durationUnits)),
            ebmlElement(0x4D80, "TestMuxer".toByteArray())
        )
        val info = ebmlElement(0x1549A966, infoBody)

        val videoTrackEntry = ebmlElement(
            0xAE,
            concat(
                ebmlElement(0xD7, byteArrayOf(1)),
                ebmlElement(0x83, byteArrayOf(1)),
                ebmlElement(0x86, "V_VP9".toByteArray()),
                ebmlElement(0xE0, concat(ebmlElement(0xB0, uintBytes(1920)), ebmlElement(0xBA, uintBytes(1080))))
            )
        )
        val tracks = ebmlElement(0x1654AE6B, videoTrackEntry)

        val attachment = if (attachmentBytes > 0) {
            ebmlElement(0xEC, ByteArray(attachmentBytes))
        } else {
            ByteArray(0)
        }

        // Minimal Cluster with one SimpleBlock so MatroskaExtractor enters Cluster and triggers maybePrepareSeekMap().
        val simpleBlock = byteArrayOf(0x81.toByte(), 0x00, 0x00, 0x80.toByte(), 0x01, 0x02, 0x03)
        val cluster = ebmlElement(
            0x1F43B675,
            concat(
                ebmlElement(0xE7, byteArrayOf(0)),
                ebmlElement(0xA3, simpleBlock)
            )
        )

        val cuesPayload = ByteArrayOutputStream().apply {
            for (c in cueEntries) {
                val tp = ebmlElement(
                    0xB7,
                    concat(
                        ebmlElement(0xF7, uintBytes(c.track.toLong())),
                        ebmlElement(0xF1, uintBytes(c.clusterRelPos))
                    )
                )
                val cp = ebmlElement(
                    0xBB,
                    concat(
                        ebmlElement(0xB3, uintBytes(c.timeUnits)),
                        tp
                    )
                )
                write(cp)
            }
        }.toByteArray()
        val cues = ebmlElement(0x1C53BB6B, cuesPayload)

        // Build SeekHead with fixed-size 4-byte SeekPosition so its length is deterministic.
        fun seekHeadFor(cuesRelPos: Long): ByteArray {
            val seek = ebmlElement(
                0x4DBB,
                concat(
                    ebmlElement(0x53AB, byteArrayOf(0x1C, 0x53, 0xBB.toByte(), 0x6B)),
                    ebmlElement(0x53AC, ByteBuffer.allocate(4).putInt(cuesRelPos.toInt()).array())
                )
            )
            return ebmlElement(0x114D9B74, seek)
        }

        val dummySeekHead = seekHeadFor(0L)
        val cuesRelPos = (dummySeekHead.size + info.size + tracks.size + attachment.size + cluster.size).toLong()
        val seekHead = seekHeadFor(cuesRelPos)
        val segmentBody = concat(seekHead, info, tracks, attachment, cluster, cues)
        val segmentHeader = concat(idBytes(0x18538067), sizeVint(segmentBody.size.toLong()))
        val all = concat(ebml, segmentHeader, segmentBody)
        val segContent = ebml.size + segmentHeader.size
        val attBodyStart = if (attachmentBytes > 0) {
            segContent + seekHead.size + info.size + tracks.size + 1 + sizeVint(attachmentBytes.toLong()).size
        } else {
            -1
        }
        val firstClusterPos = segContent + seekHead.size + info.size + tracks.size + attachment.size
        val cuesAbsPos = segContent + cuesRelPos.toInt()
        return SyntheticMkv(all, segContent, attBodyStart, firstClusterPos, cuesAbsPos)
    }

    private fun idBytes(id: Int): ByteArray = when {
        id <= 0xFF -> byteArrayOf(id.toByte())
        id <= 0xFFFF -> byteArrayOf((id ushr 8).toByte(), id.toByte())
        id <= 0xFFFFFF -> byteArrayOf((id ushr 16).toByte(), (id ushr 8).toByte(), id.toByte())
        else -> byteArrayOf((id ushr 24).toByte(), (id ushr 16).toByte(), (id ushr 8).toByte(), id.toByte())
    }

    private fun sizeVint(size: Long): ByteArray = when {
        size < 0x7F -> byteArrayOf((0x80L or size).toByte())
        size < 0x3FFF -> byteArrayOf((0x40L or (size ushr 8)).toByte(), size.toByte())
        size < 0x1FFFFF -> byteArrayOf((0x20L or (size ushr 16)).toByte(), (size ushr 8).toByte(), size.toByte())
        else -> byteArrayOf(
            (0x10L or (size ushr 24)).toByte(),
            (size ushr 16).toByte(),
            (size ushr 8).toByte(),
            size.toByte()
        )
    }

    private fun ebmlElement(id: Int, payload: ByteArray): ByteArray = concat(idBytes(id), sizeVint(payload.size.toLong()), payload)

    private fun uintBytes(value: Long): ByteArray {
        val buf = ByteBuffer.allocate(8).putLong(value).array()
        var first = 0
        while (first < 7 && buf[first] == 0.toByte()) first++
        return buf.copyOfRange(first, 8)
    }

    private fun doubleBytes(value: Double): ByteArray = ByteBuffer.allocate(8).putDouble(value).array()

    private fun concat(vararg arrays: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        for (a in arrays) out.write(a)
        return out.toByteArray()
    }

    private class ByteArrayRangeDataSource(private val data: ByteArray) : BaseDataSource(true) {
        private var pos = 0
        private var remaining = 0
        private var uri: Uri? = null

        override fun open(dataSpec: DataSpec): Long {
            uri = dataSpec.uri
            pos = dataSpec.position.toInt().coerceIn(0, data.size)
            val avail = data.size - pos
            remaining = if (dataSpec.length != C.LENGTH_UNSET.toLong()) {
                minOf(avail.toLong(), dataSpec.length).toInt()
            } else {
                avail
            }
            return remaining.toLong()
        }

        override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
            if (remaining <= 0) return C.RESULT_END_OF_INPUT
            val take = minOf(length, remaining)
            System.arraycopy(data, pos, buffer, offset, take)
            pos += take
            remaining -= take
            return take
        }

        override fun getUri(): Uri? = uri

        override fun close() {
            remaining = 0
        }
    }
}
