/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
@file:androidx.annotation.OptIn(
    androidx.media3.common.util.UnstableApi::class,
    androidx.media3.common.util.ExperimentalApi::class
)

package app.pictureshow

import android.net.Uri
import android.os.SystemClock
import androidx.media3.common.C
import androidx.media3.common.util.Util
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.extractor.Extractor
import androidx.media3.extractor.ExtractorInput
import androidx.media3.extractor.ExtractorOutput
import androidx.media3.extractor.ExtractorsFactory
import androidx.media3.extractor.ForwardingExtractor
import androidx.media3.extractor.ForwardingExtractorInput
import androidx.media3.extractor.ForwardingExtractorOutput
import androidx.media3.extractor.IndexSeekMap
import androidx.media3.extractor.PositionHolder
import androidx.media3.extractor.SeekMap
import androidx.media3.extractor.SeekPoint
import androidx.media3.extractor.mkv.MatroskaExtractor
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

private const val ID_EBML = 0x1A45DFA3
private const val ID_SEGMENT = 0x18538067
private const val ID_SEEK_HEAD = 0x114D9B74
private const val ID_SEEK = 0x4DBB
private const val ID_SEEK_ID = 0x53AB
private const val ID_SEEK_POSITION = 0x53AC
private const val ID_INFO = 0x1549A966
private const val ID_TIMECODE_SCALE = 0x2AD7B1
private const val ID_TRACKS = 0x1654AE6B
private const val ID_TRACK_ENTRY = 0xAE
private const val ID_TRACK_NUMBER = 0xD7
private const val ID_TRACK_TYPE = 0x83
private const val ID_CLUSTER = 0x1F43B675
private const val ID_CUES = 0x1C53BB6B
private const val ID_CUE_POINT = 0xBB
private const val ID_CUE_TIME = 0xB3
private const val ID_CUE_TRACK_POSITIONS = 0xB7
private const val ID_CUE_TRACK = 0xF7
private const val ID_CUE_CLUSTER_POSITION = 0xF1

private const val TRACK_TYPE_VIDEO = 1L
private const val DEFAULT_TIMECODE_SCALE_NS = 1_000_000L
private const val MAX_HEADER_ELEMENT_BYTES = 64 * 1024
private const val MAX_TRACKS_ELEMENT_BYTES = 256 * 1024
private const val MAX_CUES_BYTES = 8 * 1024 * 1024
private const val CUES_AWAIT_TIMEOUT_MS = 10_000L

internal data class EbmlVarint(val value: Long, val length: Int, val unknown: Boolean = false)

internal object MkvEbml {
    fun readVarint(bytes: ByteArray, offset: Int, limit: Int, keepMarker: Boolean): EbmlVarint? {
        if (offset >= limit) return null
        val first = bytes[offset].toInt() and 0xFF
        if (first == 0) return null
        var mask = 0x80
        var length = 1
        val maxLen = if (keepMarker) 4 else 8
        while (length <= maxLen && (first and mask) == 0) {
            mask = mask ushr 1
            length++
        }
        if (length > maxLen) return null
        if (offset + length > limit) return null
        var value = (if (keepMarker) first else (first and mask.inv())).toLong()
        for (i in 1 until length) {
            value = (value shl 8) or (bytes[offset + i].toLong() and 0xFF)
        }
        val unknown = !keepMarker && value == ((1L shl (7 * length)) - 1L)
        return EbmlVarint(if (unknown) -1L else value, length, unknown)
    }

    fun readUnsignedInt(bytes: ByteArray, offset: Int, size: Int): Long {
        if (size <= 0 || size > 8 || offset + size > bytes.size) return -1L
        var value = 0L
        for (i in 0 until size) {
            value = (value shl 8) or (bytes[offset + i].toLong() and 0xFF)
        }
        return value
    }
}

/**
 * Streams bytes already read from offset 0 before the first Cluster to extract the Segment offset,
 * SeekHead Cues offset, TimecodeScale, and video TrackNumber without extra network requests or
 * buffering large elements like font Attachments.
 */
internal class MkvHeaderScanner {
    private enum class State { HEADER, SKIP, CAPTURE }

    var isMatroska: Boolean = false
        private set
    var segmentContentPosition: Long = -1L
        private set
    var cuesPosition: Long? = null
        private set
    var timecodeScaleNs: Long = DEFAULT_TIMECODE_SCALE_NS
        private set
    var videoTrackNumber: Int? = null
        private set
    var firstClusterPosition: Long = -1L
        private set
    var done: Boolean = false
        private set

    private var cursor = 0L
    private var seenEbml = false
    private var inSegment = false
    private var state = State.HEADER
    private val headerBuf = ByteArray(16)
    private var headerLen = 0
    private var skipRemaining = 0L
    private var captureId = 0
    private var captureBuf = ByteArray(0)
    private var capturePos = 0

    fun feed(position: Long, data: ByteArray, offset: Int, length: Int) {
        if (done || length <= 0) return
        val adjustedOffset: Int
        val adjustedLength: Int
        if (position < cursor) {
            val overlap = cursor - position
            if (overlap >= length) return
            adjustedOffset = offset + overlap.toInt()
            adjustedLength = length - overlap.toInt()
        } else if (position > cursor) {
            done = true
            return
        } else {
            adjustedOffset = offset
            adjustedLength = length
        }
        var index = adjustedOffset
        val end = adjustedOffset + adjustedLength
        while (index < end && !done) {
            when (state) {
                State.SKIP -> {
                    val take = minOf(skipRemaining, (end - index).toLong()).toInt()
                    index += take
                    cursor += take
                    skipRemaining -= take
                    if (skipRemaining == 0L) state = State.HEADER
                }

                State.CAPTURE -> {
                    val take = minOf(captureBuf.size - capturePos, end - index)
                    System.arraycopy(data, index, captureBuf, capturePos, take)
                    index += take
                    cursor += take
                    capturePos += take
                    if (capturePos == captureBuf.size) finishCapture()
                }

                State.HEADER -> {
                    if (headerLen >= headerBuf.size) {
                        done = true
                        return
                    }
                    headerBuf[headerLen++] = data[index++]
                    cursor++
                    tryParseHeader()
                }
            }
        }
    }

    fun skip(position: Long, length: Long) {
        if (done || length <= 0L) return
        val remaining: Long
        if (position < cursor) {
            val overlap = cursor - position
            if (overlap >= length) return
            remaining = length - overlap
        } else if (position > cursor) {
            done = true
            return
        } else {
            remaining = length
        }
        var left = remaining
        while (left > 0L && !done) {
            when (state) {
                State.SKIP -> {
                    val take = minOf(skipRemaining, left)
                    left -= take
                    cursor += take
                    skipRemaining -= take
                    if (skipRemaining == 0L) state = State.HEADER
                }

                State.CAPTURE -> {
                    // DefaultEbmlReader reads every child ID/size before calling skipFully on ignored
                    // sub-element payloads, so zero-filling preserves child element boundaries.
                    val take = minOf((captureBuf.size - capturePos).toLong(), left).toInt()
                    captureBuf.fill(0, capturePos, capturePos + take)
                    left -= take
                    cursor += take
                    capturePos += take
                    if (capturePos == captureBuf.size) finishCapture()
                }

                State.HEADER -> {
                    done = true
                    return
                }
            }
        }
    }

    private fun tryParseHeader() {
        val id = MkvEbml.readVarint(headerBuf, 0, headerLen, keepMarker = true) ?: run {
            if (headerLen >= 4) done = true
            return
        }
        val size = MkvEbml.readVarint(headerBuf, id.length, headerLen, keepMarker = false) ?: run {
            if (headerLen - id.length >= 8) done = true
            return
        }
        val elementStart = cursor - headerLen
        val bodyStart = cursor
        headerLen = 0
        val elementId = id.value.toInt()
        val elementSize = size.value

        if (!seenEbml) {
            if (elementId != ID_EBML || elementSize < 0L) {
                done = true
                return
            }
            seenEbml = true
            isMatroska = true
            enterSkip(elementSize)
            return
        }

        if (!inSegment) {
            if (elementId == ID_SEGMENT) {
                inSegment = true
                segmentContentPosition = bodyStart
                state = State.HEADER
            } else if (elementSize >= 0L) {
                enterSkip(elementSize)
            } else {
                done = true
            }
            return
        }

        when (elementId) {
            ID_CLUSTER -> {
                firstClusterPosition = elementStart
                done = true
            }

            ID_SEEK_HEAD, ID_INFO -> {
                if (elementSize in 1..MAX_HEADER_ELEMENT_BYTES) {
                    enterCapture(elementId, elementSize.toInt())
                } else if (elementSize >= 0L) {
                    enterSkip(elementSize)
                } else {
                    done = true
                }
            }

            ID_TRACKS -> {
                if (elementSize in 1..MAX_TRACKS_ELEMENT_BYTES) {
                    enterCapture(elementId, elementSize.toInt())
                } else if (elementSize >= 0L) {
                    enterSkip(elementSize)
                } else {
                    done = true
                }
            }

            else -> {
                if (elementSize >= 0L) enterSkip(elementSize) else done = true
            }
        }
    }

    private fun enterSkip(size: Long) {
        if (size <= 0L) {
            state = State.HEADER
        } else {
            skipRemaining = size
            state = State.SKIP
        }
    }

    private fun enterCapture(id: Int, size: Int) {
        captureId = id
        captureBuf = ByteArray(size)
        capturePos = 0
        state = State.CAPTURE
    }

    private fun finishCapture() {
        when (captureId) {
            ID_SEEK_HEAD -> parseSeekHead(captureBuf)
            ID_INFO -> parseInfo(captureBuf)
            ID_TRACKS -> parseTracks(captureBuf)
        }
        captureBuf = ByteArray(0)
        capturePos = 0
        state = State.HEADER
    }

    private fun parseSeekHead(bytes: ByteArray) {
        var pos = 0
        while (pos < bytes.size) {
            val id = MkvEbml.readVarint(bytes, pos, bytes.size, keepMarker = true) ?: return
            pos += id.length
            val size = MkvEbml.readVarint(bytes, pos, bytes.size, keepMarker = false) ?: return
            pos += size.length
            if (size.value < 0L || pos + size.value > bytes.size) return
            val end = pos + size.value.toInt()
            if (id.value.toInt() == ID_SEEK) parseSeekEntry(bytes, pos, end)
            pos = end
        }
    }

    private fun parseSeekEntry(bytes: ByteArray, start: Int, end: Int) {
        var seekId = -1
        var seekPosition = -1L
        var pos = start
        while (pos < end) {
            val id = MkvEbml.readVarint(bytes, pos, end, keepMarker = true) ?: return
            pos += id.length
            val size = MkvEbml.readVarint(bytes, pos, end, keepMarker = false) ?: return
            pos += size.length
            if (size.value < 0L || pos + size.value > end) return
            val len = size.value.toInt()
            when (id.value.toInt()) {
                ID_SEEK_ID -> if (len in 1..4) seekId = MkvEbml.readUnsignedInt(bytes, pos, len).toInt()
                ID_SEEK_POSITION -> if (len in 1..8) seekPosition = MkvEbml.readUnsignedInt(bytes, pos, len)
            }
            pos += len
        }
        if (seekId == ID_CUES && seekPosition >= 0L && segmentContentPosition >= 0L && cuesPosition == null) {
            cuesPosition = segmentContentPosition + seekPosition
        }
    }

    private fun parseInfo(bytes: ByteArray) {
        var pos = 0
        while (pos < bytes.size) {
            val id = MkvEbml.readVarint(bytes, pos, bytes.size, keepMarker = true) ?: return
            pos += id.length
            val size = MkvEbml.readVarint(bytes, pos, bytes.size, keepMarker = false) ?: return
            pos += size.length
            if (size.value < 0L || pos + size.value > bytes.size) return
            val len = size.value.toInt()
            if (id.value.toInt() == ID_TIMECODE_SCALE && len in 1..8) {
                val scale = MkvEbml.readUnsignedInt(bytes, pos, len)
                if (scale > 0L) timecodeScaleNs = scale
            }
            pos += len
        }
    }

    private fun parseTracks(bytes: ByteArray) {
        var pos = 0
        while (pos < bytes.size && videoTrackNumber == null) {
            val id = MkvEbml.readVarint(bytes, pos, bytes.size, keepMarker = true) ?: return
            pos += id.length
            val size = MkvEbml.readVarint(bytes, pos, bytes.size, keepMarker = false) ?: return
            pos += size.length
            if (size.value < 0L || pos + size.value > bytes.size) return
            val end = pos + size.value.toInt()
            if (id.value.toInt() == ID_TRACK_ENTRY) parseTrackEntry(bytes, pos, end)
            pos = end
        }
    }

    private fun parseTrackEntry(bytes: ByteArray, start: Int, end: Int) {
        var number = -1
        var type = -1L
        var pos = start
        while (pos < end) {
            val id = MkvEbml.readVarint(bytes, pos, end, keepMarker = true) ?: return
            pos += id.length
            val size = MkvEbml.readVarint(bytes, pos, end, keepMarker = false) ?: return
            pos += size.length
            if (size.value < 0L || pos + size.value > end) return
            val len = size.value.toInt()
            when (id.value.toInt()) {
                ID_TRACK_NUMBER -> if (len in 1..4) number = MkvEbml.readUnsignedInt(bytes, pos, len).toInt()
                ID_TRACK_TYPE -> if (len in 1..4) type = MkvEbml.readUnsignedInt(bytes, pos, len)
            }
            pos += len
        }
        if (type == TRACK_TYPE_VIDEO && number >= 0 && videoTrackNumber == null) {
            videoTrackNumber = number
        }
    }
}

internal data class CuesElementHeader(val headerSize: Int, val payloadSize: Long)

internal data class ParsedMkvCues(val seekMap: IndexSeekMap, val pointCount: Int)

internal object MkvCuesParser {
    fun parseHeader(bytes: ByteArray, length: Int): CuesElementHeader? {
        val id = MkvEbml.readVarint(bytes, 0, length, keepMarker = true) ?: return null
        if (id.value.toInt() != ID_CUES) return null
        val size = MkvEbml.readVarint(bytes, id.length, length, keepMarker = false) ?: return null
        return CuesElementHeader(id.length + size.length, size.value)
    }

    fun parse(
        bytes: ByteArray,
        length: Int,
        segmentContentPosition: Long,
        timecodeScaleNs: Long,
        videoTrackNumber: Int?,
        durationUs: Long
    ): ParsedMkvCues? {
        if (segmentContentPosition < 0L || timecodeScaleNs <= 0L || durationUs <= 0L) return null
        val header = parseHeader(bytes, length) ?: return null
        val cuesEnd = if (header.payloadSize >= 0L) {
            minOf(length.toLong(), header.headerSize.toLong() + header.payloadSize).toInt()
        } else {
            length
        }
        val perTrack = LinkedHashMap<Int, MutableList<Pair<Long, Long>>>()
        var pos = header.headerSize
        while (pos < cuesEnd) {
            val id = MkvEbml.readVarint(bytes, pos, cuesEnd, keepMarker = true) ?: break
            pos += id.length
            val size = MkvEbml.readVarint(bytes, pos, cuesEnd, keepMarker = false) ?: break
            pos += size.length
            if (size.value < 0L || pos + size.value > cuesEnd) break
            val end = pos + size.value.toInt()
            if (id.value.toInt() == ID_CUE_POINT) {
                parseCuePoint(bytes, pos, end, segmentContentPosition, timecodeScaleNs, perTrack)
            }
            pos = end
        }
        val chosen = videoTrackNumber?.let { perTrack[it] }?.takeIf { it.isNotEmpty() }
            ?: perTrack.values.firstOrNull { it.isNotEmpty() }
            ?: return null
        chosen.sortBy { it.first }
        val times = ArrayList<Long>(chosen.size)
        val positions = ArrayList<Long>(chosen.size)
        for ((timeUs, bytePos) in chosen) {
            if (times.isNotEmpty() && times.last() == timeUs) continue
            times.add(timeUs)
            positions.add(bytePos)
        }
        if (times.isEmpty()) return null
        return ParsedMkvCues(IndexSeekMap(positions.toLongArray(), times.toLongArray(), durationUs), times.size)
    }

    private fun parseCuePoint(
        bytes: ByteArray,
        start: Int,
        end: Int,
        segmentContentPosition: Long,
        timecodeScaleNs: Long,
        perTrack: MutableMap<Int, MutableList<Pair<Long, Long>>>
    ) {
        var cueTime = -1L
        val trackPositions = mutableListOf<Pair<Int, Long>>()
        var pos = start
        while (pos < end) {
            val id = MkvEbml.readVarint(bytes, pos, end, keepMarker = true) ?: return
            pos += id.length
            val size = MkvEbml.readVarint(bytes, pos, end, keepMarker = false) ?: return
            pos += size.length
            if (size.value < 0L || pos + size.value > end) return
            val childEnd = pos + size.value.toInt()
            when (id.value.toInt()) {
                ID_CUE_TIME -> if (size.value in 1..8) cueTime = MkvEbml.readUnsignedInt(bytes, pos, size.value.toInt())
                ID_CUE_TRACK_POSITIONS -> parseCueTrackPositions(bytes, pos, childEnd)?.let(trackPositions::add)
            }
            pos = childEnd
        }
        if (cueTime < 0L || trackPositions.isEmpty()) return
        val timeUs = Util.scaleLargeTimestamp(cueTime, timecodeScaleNs, 1_000L)
        for ((track, clusterRelPos) in trackPositions) {
            perTrack.getOrPut(track) { mutableListOf() }.add(timeUs to (segmentContentPosition + clusterRelPos))
        }
    }

    private fun parseCueTrackPositions(bytes: ByteArray, start: Int, end: Int): Pair<Int, Long>? {
        var track = -1
        var clusterPosition = -1L
        var pos = start
        while (pos < end) {
            val id = MkvEbml.readVarint(bytes, pos, end, keepMarker = true) ?: return null
            pos += id.length
            val size = MkvEbml.readVarint(bytes, pos, end, keepMarker = false) ?: return null
            pos += size.length
            if (size.value < 0L || pos + size.value > end) return null
            val len = size.value.toInt()
            when (id.value.toInt()) {
                ID_CUE_TRACK -> if (len in 1..4) track = MkvEbml.readUnsignedInt(bytes, pos, len).toInt()
                ID_CUE_CLUSTER_POSITION -> if (len in 1..8) clusterPosition = MkvEbml.readUnsignedInt(bytes, pos, len)
            }
            pos += len
        }
        return if (track >= 0 && clusterPosition >= 0L) track to clusterPosition else null
    }
}

/** Bounded in-memory LRU cache of parsed MKV SeekMaps so warm plays and resumes skip end-of-file cue reads. */
internal object MkvCuesCache {
    private const val MAX_ENTRIES = 16
    private data class Entry(val contentLength: Long, val seekMap: SeekMap)

    private val entries = object : LinkedHashMap<String, Entry>(MAX_ENTRIES + 1, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Entry>?): Boolean = size > MAX_ENTRIES
    }

    @Synchronized
    fun has(key: String): Boolean = entries.containsKey(key)

    @Synchronized
    fun get(key: String, contentLength: Long): SeekMap? {
        if (contentLength <= 0L) return null
        val entry = entries[key] ?: return null
        return entry.seekMap.takeIf { entry.contentLength == contentLength }
    }

    @Synchronized
    fun put(key: String, contentLength: Long, seekMap: SeekMap) {
        if (contentLength <= 0L || !seekMap.isSeekable) return
        entries[key] = Entry(contentLength, seekMap)
    }

    @Synchronized
    fun clear() = entries.clear()
}

/**
 * Keeps end-of-file MKV Cues off the playback start critical path when playing from 0:00 (or on cache hit).
 * After first ready, fetches the Cues element asynchronously, parses it into an [IndexSeekMap], and caches it.
 * If the viewer seeks before the background load finishes, [DeferredMkvSeekMap] awaits the load (bounded)
 * so [MatroskaExtractor.seek] always receives a real Cluster byte offset.
 */
internal class DeferredMkvCues(
    private val mediaUri: Uri,
    private val cacheKey: String,
    private val startPositionMs: Long,
    private val dataSourceFactory: DataSource.Factory,
    private val diagnostic: (String) -> Unit = {},
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val clock: () -> Long = SystemClock::elapsedRealtime
) {
    private val scope = CoroutineScope(SupervisorJob() + ioDispatcher)
    private val cancelled = AtomicBoolean(false)
    private val activeSource = AtomicReference<DataSource?>(null)
    private val deferredMap = AtomicReference<DeferredMkvSeekMap?>(null)

    /** True when MatroskaExtractor can skip its blocking startup seek-for-cues. */
    val disableStartupCueSeek: Boolean = startPositionMs <= 0L || MkvCuesCache.has(cacheKey)

    fun wrapExtractors(delegate: ExtractorsFactory): ExtractorsFactory = object : ExtractorsFactory {
        override fun setSubtitleParserFactory(
            subtitleParserFactory: androidx.media3.extractor.text.SubtitleParser.Factory
        ): ExtractorsFactory = apply {
            delegate.setSubtitleParserFactory(subtitleParserFactory)
        }

        override fun experimentalSetTextTrackTranscodingEnabled(textTrackTranscodingEnabled: Boolean): ExtractorsFactory =
            apply { delegate.experimentalSetTextTrackTranscodingEnabled(textTrackTranscodingEnabled) }

        override fun experimentalSetCodecsToParseWithinGopSampleDependencies(
            codecsToParseWithinGopSampleDependencies: Int
        ): ExtractorsFactory = apply {
            delegate.experimentalSetCodecsToParseWithinGopSampleDependencies(codecsToParseWithinGopSampleDependencies)
        }

        override fun setParseHagcMetadata(parseHagcMetadata: Boolean): ExtractorsFactory =
            apply { delegate.setParseHagcMetadata(parseHagcMetadata) }

        override fun createExtractors(): Array<Extractor> = wrap(delegate.createExtractors())

        override fun createExtractors(uri: Uri, responseHeaders: Map<String, List<String>>): Array<Extractor> =
            wrap(delegate.createExtractors(uri, responseHeaders))

        private fun wrap(extractors: Array<Extractor>): Array<Extractor> = extractors.map { extractor ->
            if (extractor !is MatroskaExtractor) return@map extractor
            val scanner = MkvHeaderScanner()
            var contentLength = C.LENGTH_UNSET.toLong()
            object : ForwardingExtractor(extractor) {
                override fun init(output: ExtractorOutput) {
                    super.init(object : ForwardingExtractorOutput(output) {
                        override fun seekMap(seekMap: SeekMap) {
                            if (seekMap.isSeekable) {
                                if (contentLength > 0L) MkvCuesCache.put(cacheKey, contentLength, seekMap)
                                super.seekMap(seekMap)
                                return
                            }
                            val cuesOffset = scanner.cuesPosition
                            if (seekMap.durationUs != C.TIME_UNSET &&
                                seekMap.durationUs > 0L &&
                                contentLength > 0L &&
                                cuesOffset != null &&
                                cuesOffset in 1 until contentLength
                            ) {
                                val cached = MkvCuesCache.get(cacheKey, contentLength)
                                if (cached != null) {
                                    diagnostic("event=cache-hit contentLength=$contentLength durationUs=${seekMap.durationUs}")
                                    super.seekMap(cached)
                                    return
                                }
                                val fallbackPos = scanner.firstClusterPosition.takeIf { it >= 0L } ?: 0L
                                val map = DeferredMkvSeekMap(
                                    durationUs = seekMap.durationUs,
                                    fallbackPosition = fallbackPos,
                                    cuesOffset = cuesOffset,
                                    segmentContentPosition = scanner.segmentContentPosition,
                                    timecodeScaleNs = scanner.timecodeScaleNs,
                                    videoTrackNumber = scanner.videoTrackNumber,
                                    contentLength = contentLength
                                )
                                deferredMap.set(map)
                                diagnostic(
                                    "event=deferred cuesOffset=$cuesOffset firstCluster=$fallbackPos " +
                                        "contentLength=$contentLength durationUs=${seekMap.durationUs}"
                                )
                                // Cache was stale on a resume seek: start loading immediately so getSeekPoints doesn't wait for ready.
                                if (startPositionMs > 0L) map.triggerLoad()
                                super.seekMap(map)
                                return
                            }
                            super.seekMap(seekMap)
                        }
                    })
                }

                override fun read(input: ExtractorInput, seekPosition: PositionHolder): Int {
                    if (contentLength == C.LENGTH_UNSET.toLong() && input.length != C.LENGTH_UNSET.toLong()) {
                        contentLength = input.length
                    }
                    val observed = if (scanner.done) {
                        input
                    } else {
                        ScanningExtractorInput(input, scanner)
                    }
                    return super.read(observed, seekPosition)
                }
            }
        }.toTypedArray()
    }

    /** Called once the player reaches STATE_READY so cue loading never contends with startup buffering. */
    fun onFirstReady() {
        if (cancelled.get()) return
        deferredMap.get()?.triggerLoad()
    }

    fun cancel() {
        if (!cancelled.compareAndSet(false, true)) return
        scope.cancel()
        runCatching { activeSource.getAndSet(null)?.close() }
        deferredMap.get()?.abort()
    }

    private inner class DeferredMkvSeekMap(
        private val durationUs: Long,
        private val fallbackPosition: Long,
        private val cuesOffset: Long,
        private val segmentContentPosition: Long,
        private val timecodeScaleNs: Long,
        private val videoTrackNumber: Int?,
        private val contentLength: Long
    ) : SeekMap {
        private val resolved = AtomicReference<SeekMap?>(null)
        private val loadStarted = AtomicBoolean(false)
        private val latch = CountDownLatch(1)

        override fun isSeekable(): Boolean = true

        override fun getDurationUs(): Long = durationUs

        override fun getSeekPoints(timeUs: Long): SeekMap.SeekPoints {
            resolved.get()?.let { return it.getSeekPoints(timeUs) }
            if (timeUs <= 0L) return SeekMap.SeekPoints(SeekPoint(0L, fallbackPosition))
            triggerLoad()
            val started = clock()
            val completed = try {
                latch.await(CUES_AWAIT_TIMEOUT_MS, TimeUnit.MILLISECONDS)
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
                false
            }
            val map = resolved.get()
            diagnostic(
                "event=await-seek timeUs=$timeUs waitMs=${(clock() - started).coerceAtLeast(0)} " +
                    "completed=$completed resolved=${map != null}"
            )
            return map?.getSeekPoints(timeUs) ?: SeekMap.SeekPoints(SeekPoint(0L, fallbackPosition))
        }

        fun triggerLoad() {
            if (cancelled.get() || !loadStarted.compareAndSet(false, true)) return
            scope.launch {
                val started = clock()
                var bytesRead = 0
                var points = 0
                var status = "empty"
                val source = dataSourceFactory.createDataSource()
                activeSource.set(source)
                try {
                    val data = readCuesElement(source)
                    bytesRead = data?.size ?: 0
                    val parsed = data?.let {
                        MkvCuesParser.parse(it, it.size, segmentContentPosition, timecodeScaleNs, videoTrackNumber, durationUs)
                    }
                    if (parsed != null) {
                        resolved.set(parsed.seekMap)
                        MkvCuesCache.put(cacheKey, contentLength, parsed.seekMap)
                        points = parsed.pointCount
                        status = "ok"
                    } else {
                        status = "unparsed"
                    }
                } catch (_: IOException) {
                    status = if (cancelled.get()) "cancelled" else "io-error"
                } catch (_: RuntimeException) {
                    status = "error"
                } finally {
                    activeSource.compareAndSet(source, null)
                    runCatching { source.close() }
                    latch.countDown()
                    diagnostic(
                        "event=loaded status=$status points=$points bytes=$bytesRead " +
                            "durationMs=${(clock() - started).coerceAtLeast(0)}"
                    )
                }
            }
        }

        fun abort() {
            latch.countDown()
        }

        private fun readCuesElement(source: DataSource): ByteArray? {
            if (cancelled.get()) return null
            val remainingInFile = (contentLength - cuesOffset).coerceAtMost(MAX_CUES_BYTES.toLong())
            if (remainingInFile <= 0L) return null
            val spec = DataSpec.Builder()
                .setUri(mediaUri)
                .setPosition(cuesOffset)
                .setLength(remainingInFile)
                .build()
            val opened = source.open(spec)
            val limit = if (opened > 0L) minOf(opened, remainingInFile).toInt() else remainingInFile.toInt()
            val head = ByteArray(minOf(16, limit))
            var headRead = 0
            while (headRead < head.size && !cancelled.get()) {
                val n = source.read(head, headRead, head.size - headRead)
                if (n == C.RESULT_END_OF_INPUT) break
                headRead += n
            }
            if (headRead == 0 || cancelled.get()) return null
            val header = MkvCuesParser.parseHeader(head, headRead) ?: return null
            val total = if (header.payloadSize >= 0L) {
                val declared = header.headerSize.toLong() + header.payloadSize
                if (declared > MAX_CUES_BYTES) return null
                minOf(declared, limit.toLong()).toInt()
            } else {
                limit
            }
            val result = ByteArray(total)
            val copy = minOf(headRead, total)
            System.arraycopy(head, 0, result, 0, copy)
            var offset = copy
            while (offset < total && !cancelled.get()) {
                val n = source.read(result, offset, total - offset)
                if (n == C.RESULT_END_OF_INPUT) break
                offset += n
            }
            if (cancelled.get()) return null
            return if (offset == result.size) result else result.copyOf(offset)
        }
    }

    private class ScanningExtractorInput(delegate: ExtractorInput, private val scanner: MkvHeaderScanner) :
        ForwardingExtractorInput(delegate) {
        override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
            val pos = position
            val n = super.read(buffer, offset, length)
            if (n > 0) scanner.feed(pos, buffer, offset, n)
            return n
        }

        override fun readFully(target: ByteArray, offset: Int, length: Int, allowEndOfInput: Boolean): Boolean {
            val pos = position
            val ok = super.readFully(target, offset, length, allowEndOfInput)
            if (ok) scanner.feed(pos, target, offset, length)
            return ok
        }

        override fun readFully(target: ByteArray, offset: Int, length: Int) {
            val pos = position
            super.readFully(target, offset, length)
            scanner.feed(pos, target, offset, length)
        }

        override fun skip(length: Int): Int {
            val pos = position
            val skipped = super.skip(length)
            if (skipped > 0) scanner.skip(pos, skipped.toLong())
            return skipped
        }

        override fun skipFully(length: Int, allowEndOfInput: Boolean): Boolean {
            val pos = position
            val ok = super.skipFully(length, allowEndOfInput)
            if (ok) scanner.skip(pos, length.toLong())
            return ok
        }

        override fun skipFully(length: Int) {
            val pos = position
            super.skipFully(length)
            scanner.skip(pos, length.toLong())
        }
    }
}
