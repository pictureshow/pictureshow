/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package app.pictureshow

import android.graphics.Bitmap
import android.media.MediaDataSource
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.SystemClock
import android.util.Log
import androidx.annotation.RequiresApi
import androidx.media3.common.C
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import app.pictureshow.core.playback.PictureBand
import java.io.Closeable
import java.io.IOException
import kotlin.math.abs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * The file playing, for the band watch to read frames from without copying the screen (PLAY-63): its address and the
 * player's own data source, which carries the server's headers only to the server's origin.
 */
internal class PictureFrameSource(val uri: Uri, val data: DataSource.Factory, val itemId: String? = null, val sourceId: String? = itemId)

/** Where the band watch gets its frames. */
internal enum class PictureFrameRoute {
    /** A copy of the video surface (PixelCopy) on the app's render thread. */
    Screen,

    /** A key frame decoded from the file by the system's media service, outside the app. */
    File,

    /** No frames, so no zoom for this viewing. */
    None
}

/**
 * The file first, on every device that can read it (Android 8.1 and later, a file played as it is): its key frames are
 * decoded by the system's media service, where a failure only means no frame, and they can be read before the player
 * shows anything, so the watch decides before the first frame. A screen copy makes the app's render thread import the
 * video buffer, and on a device with 2 GB or less that import can run out of memory and abort the whole app (the
 * projector, 2026-12-17, twice: "GL error: Out of memory!" a few copies into a vertical video), so such a device never
 * copies the screen. Other devices copy it when there is no file to read (a server conversion, a stream).
 */
internal fun pictureFrameRoute(lowEnd: Boolean, sdk: Int, hasSource: Boolean): PictureFrameRoute = when {
    hasSource && sdk >= 27 -> PictureFrameRoute.File
    !lowEnd -> PictureFrameRoute.Screen
    else -> PictureFrameRoute.None
}

/**
 * Whether this turn may take a frame. A screen copy needs the picture playing and on screen. The file can be read
 * before the first frame and while paused, so for its first [FILE_EAGER_TRIES] looks the watch reads it whatever the
 * player is doing, and decides before the picture shows; after that it looks only while the video plays.
 */
internal fun pictureSampleTurn(fromFile: Boolean, quick: Boolean, tries: Int, playing: Boolean, covered: Boolean): Boolean =
    if (fromFile) playing || (quick && tries < FILE_EAGER_TRIES) else playing && !covered

/** Two frame shapes within 2% are one picture: a quality change rounds the frame to new even sizes. */
internal fun pictureSameShape(a: Float, b: Float): Boolean = abs(a - b) <= a * 0.02f

/**
 * Counts the times the picture took a new shape ([pictureSameShape] says when), not its first appearance: the watch
 * starts from the file's shape before the player has a size, and must not start over when that size arrives.
 */
internal class PictureShapeChanges {
    private var last: Float? = null
    private var count = 0

    fun of(aspect: Float?): Int {
        val before = last
        when {
            aspect == null -> Unit
            before == null -> last = aspect
            !pictureSameShape(before, aspect) -> {
                last = aspect
                count++
            }
        }
        return count
    }
}

/**
 * A frame from the file only counts if it has the shape the screen shows (within 4%): a rotation the retriever left
 * unapplied, or pixels that aren't square, would put the band in the wrong place.
 */
internal fun frameMatchesPicture(width: Int, height: Int, pictureAspect: Float): Boolean =
    width > 0 && height > 0 && pictureAspect > 0f && abs(width.toFloat() / height - pictureAspect) <= pictureAspect * 0.04f

/**
 * Where to take the next file frame. Until the watch decides, it looks ahead of the picture, cycling through the
 * position on screen and [FILE_LOOK_AHEAD_MS] steps after it ([attempt] counts from 0), so it needn't wait for playback
 * to reach each next key frame; once decided, it watches the picture as it plays. Never past the last second.
 */
internal fun pictureFileSampleMs(positionMs: Long, durationMs: Long, quick: Boolean, attempt: Int): Long {
    val wanted = if (quick) positionMs + (attempt % FILE_LOOK_STEPS) * FILE_LOOK_AHEAD_MS else positionMs
    return if (durationMs > 1_000) wanted.coerceAtMost(durationMs - 1_000).coerceAtLeast(0) else wanted.coerceAtLeast(0)
}

/** Whether this try looks at what the screen shows now (the key frame at or before it) rather than ahead. */
internal fun pictureFileLooksAtScreen(quick: Boolean, attempt: Int): Boolean = !quick || attempt % FILE_LOOK_STEPS == 0

/**
 * Whether to act on the watch's answer now. A frame from ahead can help the watch decide sooner but never starts a
 * zoom on its own: a zoom in waits for a frame of what the screen shows, which must have the bars too ([agrees]), so a real
 * vertical part keeps its whole frame. No band (stay or zoom out) is acted on at once.
 */
internal fun pictureZoomTakes(found: PictureBand?, fromFile: Boolean, atScreen: Boolean, agrees: Boolean): Boolean =
    found == null || !fromFile || (atScreen && agrees)

internal const val FILE_LOOK_STEPS = 4

/**
 * A short clip can have a single key frame, so every look gives the same one. After a full round of repeats the watch
 * decodes the exact frame on screen instead, at most this many times: it costs every frame since the key frame.
 */
internal const val FILE_EXACT_LOOKS = 3

/** Looks ahead for this many tries at most; a long upright video then settles rather than keep the decoder busy. */
internal const val FILE_QUICK_TRIES = 48

/**
 * The wait before the next file frame. While deciding, the first [FILE_EAGER_TRIES] looks follow each other with no
 * wait (each decode takes its own time, 50 ms to a second, in the media service), so a band is found around the first
 * frame; a look that found a key frame already seen also tries the next position straight away, but no more than
 * [FILE_LOOK_STEPS] - 1 times in a row. Otherwise the usual pause ([pictureSamplePause]), so a long upright video
 * doesn't keep the decoder busy.
 */
internal fun pictureFilePause(quick: Boolean, lowEnd: Boolean, repeats: Int, tries: Int): Long =
    if (quick && (tries < FILE_EAGER_TRIES || repeats in 1 until FILE_LOOK_STEPS)) 0 else pictureSamplePause(quick, lowEnd)

/** Looks taken one after another at the start (see [pictureFilePause]): enough for a band in two passes of the steps. */
internal const val FILE_EAGER_TRIES = FILE_LOOK_STEPS * 2
internal const val FILE_LOOK_AHEAD_MS = 2_000L

/** What the file says of its picture: the shape it shows (after its rotation) and its length when it states one. */
internal class FilePicture(val aspect: Float, val durationMs: Long?)

internal fun filePicture(width: Int?, height: Int?, rotation: Int, durationMs: Long?): FilePicture? {
    if (width == null || height == null || width <= 0 || height <= 0) return null
    val aspect = if (rotation % 180 != 0) height.toFloat() / width else width.toFloat() / height
    return FilePicture(aspect, durationMs?.takeIf { it > 0 })
}

/**
 * Key frames of the playing file, decoded by MediaMetadataRetriever (in the media service, not this app). One retriever
 * per viewing; its calls block, so they run one at a time off the main thread, and [close] waits for the last.
 */
internal class PictureFrameReader(private val source: PictureFrameSource) {
    // One for every reader: the playing video's and the next one's ([PictureBandLookAhead]) decode one at a time.
    private val lock = decoding
    private var retriever: MediaMetadataRetriever? = null
    private var reader: SourceReader? = null
    private var unreadable = false

    /** The picture's shape and length as the file states them, before the player has a frame; null when unreadable. */
    @RequiresApi(27)
    suspend fun picture(): FilePicture? = withContext(Dispatchers.IO) {
        lock.withLock {
            val current = retriever ?: open() ?: return@withLock null
            try {
                filePicture(
                    current.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull(),
                    current.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull(),
                    current.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0,
                    current.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()
                )
            } catch (_: RuntimeException) {
                null
            }
        }
    }

    /**
     * A key frame scaled to fit [width] x [height], or null when this file gives none: the last one at or before
     * [positionMs] when [atOrBefore] (what the screen shows now), else the nearest. [exact] decodes up to the frame at
     * [positionMs] itself.
     */
    @RequiresApi(27)
    suspend fun frame(positionMs: Long, width: Int, height: Int, atOrBefore: Boolean, exact: Boolean = false): Bitmap? =
        withContext(Dispatchers.IO) {
            lock.withLock {
                val started = SystemClock.elapsedRealtime()
                val current = retriever ?: open() ?: return@withLock null
                val opened = SystemClock.elapsedRealtime()
                val frame = try {
                    val option = when {
                        exact -> MediaMetadataRetriever.OPTION_CLOSEST
                        atOrBefore -> MediaMetadataRetriever.OPTION_PREVIOUS_SYNC
                        else -> MediaMetadataRetriever.OPTION_CLOSEST_SYNC
                    }
                    current.getScaledFrameAtTime(positionMs * 1_000, option, width, height)
                } catch (_: RuntimeException) {
                    null
                }
                if (Log.isLoggable(ZOOM_TAG, Log.DEBUG)) {
                    val done = SystemClock.elapsedRealtime()
                    Log.d(
                        ZOOM_TAG,
                        "file frame at ${positionMs}ms${if (exact) " exact" else ""}: ${frame?.width}x${frame?.height} " +
                            "open=${opened - started}ms decode=${done - opened}ms requests=${reader?.requests} bytes=${reader?.bytes}"
                    )
                }
                frame
            }
        }

    suspend fun close() = withContext(NonCancellable + Dispatchers.IO) {
        lock.withLock {
            runCatching { retriever?.release() }
            retriever = null
            reader?.close()
            reader = null
        }
    }

    private companion object {
        val decoding = Mutex()
    }

    private fun open(): MediaMetadataRetriever? {
        if (unreadable) return null
        val opened = MediaMetadataRetriever()
        return try {
            val bytes = SourceReader(source.data, source.uri).also { reader = it }
            opened.setDataSource(ReaderDataSource(bytes))
            opened.also { retriever = it }
        } catch (_: RuntimeException) {
            // Not a file the media service can open (a stream it has no extractor for, a server that refused).
            unreadable = true
            runCatching { opened.release() }
            null
        }
    }
}

/** The media service reads the file through this, on its own threads. */
private class ReaderDataSource(private val reader: SourceReader) : MediaDataSource() {
    override fun readAt(position: Long, buffer: ByteArray, offset: Int, size: Int): Int = synchronized(reader) {
        reader.read(position, buffer, offset, size)
    }

    override fun getSize(): Long = synchronized(reader) { reader.size() }

    override fun close() = synchronized(reader) { reader.close() }
}

/**
 * Reads the file at any offset through [data], in [BLOCK]-sized byte ranges kept for reuse (the newest [KEPT] of
 * them). The media service jumps between the file's sample tables and the frame it decodes many times per frame; with
 * one request per jump a frame took about 40 requests and 3 s on a TV emulator.
 */
internal class SourceReader(private val data: DataSource.Factory, private val uri: Uri) : Closeable {
    private var length = UNKNOWN
    private var sized = false
    private val blocks = object : LinkedHashMap<Long, ByteArray>(KEPT, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Long, ByteArray>?): Boolean = size > KEPT
    }

    /** Requests made and bytes fetched so far, for the debug log. */
    var requests = 0
        private set
    var bytes = 0L
        private set

    /** The file's length in bytes, or -1 when the server doesn't say. */
    fun size(): Long {
        if (!sized) {
            sized = true
            fetch(0, learnLength = true)
        }
        return length
    }

    /** Up to [size] bytes from [position] into [buffer]; -1 at the end of the file. */
    fun read(position: Long, buffer: ByteArray, offset: Int, size: Int): Int {
        if (size == 0) return 0
        if (position < 0 || (length != UNKNOWN && position >= length)) return -1
        var read = 0
        while (read < size) {
            val at = position + read
            val index = at / BLOCK
            val block = blocks[index] ?: fetch(index, learnLength = false)
            val within = (at - index * BLOCK).toInt()
            if (within >= block.size) break
            val count = minOf(size - read, block.size - within)
            System.arraycopy(block, within, buffer, offset + read, count)
            read += count
            if (block.size < BLOCK) break
        }
        return if (read == 0) -1 else read
    }

    override fun close() = blocks.clear()

    /** One block from the server; shorter than [BLOCK] only at the end of the file. */
    private fun fetch(index: Long, learnLength: Boolean): ByteArray {
        val start = index * BLOCK
        val wanted = if (length != UNKNOWN) minOf(BLOCK.toLong(), length - start) else BLOCK.toLong()
        if (wanted <= 0) return EMPTY
        val source = data.createDataSource()
        requests++
        try {
            val spec = DataSpec.Builder().setUri(uri).setPosition(start)
            if (!learnLength) spec.setLength(wanted)
            val remaining = source.open(spec.build())
            if (learnLength && remaining != C.LENGTH_UNSET.toLong()) length = start + remaining
            val block = ByteArray(wanted.toInt())
            var filled = 0
            while (filled < block.size) {
                val count = source.read(block, filled, block.size - filled)
                if (count == C.RESULT_END_OF_INPUT) break
                filled += progress(count)
            }
            bytes += filled
            return (if (filled == block.size) block else block.copyOf(filled)).also { blocks[index] = it }
        } finally {
            runCatching { source.close() }
        }
    }

    /** A read that returns nothing without ending would loop forever while the media service waits. */
    private fun progress(count: Int): Int = if (count > 0) count else throw IOException("no bytes read")

    companion object {
        const val UNKNOWN = -1L

        /** 64 KB: a key frame of a phone video is one to three of these; the sample tables of a short clip one or two. */
        const val BLOCK = 64 * 1024

        /** 2 MB of blocks kept. */
        const val KEPT = 32
        private val EMPTY = ByteArray(0)
    }
}
