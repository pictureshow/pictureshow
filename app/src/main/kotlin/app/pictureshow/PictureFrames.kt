/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import android.graphics.Bitmap
import android.media.MediaDataSource
import android.media.MediaMetadataRetriever
import android.net.Uri
import androidx.annotation.RequiresApi
import androidx.media3.common.C
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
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
internal class PictureFrameSource(val uri: Uri, val data: DataSource.Factory)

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
 * On a device with 2 GB or less, a screen copy makes the app's render thread import the video buffer, and when that
 * import runs out of memory the render thread aborts the whole app (the projector, 2026-12-17, twice: "GL error: Out of
 * memory!" a few copies into a vertical video). So such a device never copies the screen: it reads key frames from the
 * file through the system's media service (Android 8.1 and later, a file it can open), where a failure only means no
 * frame. Other devices copy the screen, which also covers server conversions the retriever can't read.
 */
internal fun pictureFrameRoute(lowEnd: Boolean, sdk: Int, hasSource: Boolean): PictureFrameRoute = when {
    !lowEnd -> PictureFrameRoute.Screen
    hasSource && sdk >= 27 -> PictureFrameRoute.File
    else -> PictureFrameRoute.None
}

/**
 * A frame from the file only counts if it has the shape the screen shows (within 4%): a rotation the retriever left
 * unapplied, or pixels that aren't square, would put the band in the wrong place.
 */
internal fun frameMatchesPicture(width: Int, height: Int, pictureAspect: Float): Boolean =
    width > 0 && height > 0 && pictureAspect > 0f && abs(width.toFloat() / height - pictureAspect) <= pictureAspect * 0.04f

/**
 * Key frames of the playing file, decoded by MediaMetadataRetriever (in the media service, not this app). One retriever
 * per viewing; its calls block, so they run one at a time off the main thread, and [close] waits for the last.
 */
internal class PictureFrameReader(private val source: PictureFrameSource) {
    private val lock = Mutex()
    private var retriever: MediaMetadataRetriever? = null
    private var unreadable = false

    /** The key frame nearest [positionMs], scaled to fit [width] x [height], or null when this file gives none. */
    @RequiresApi(27)
    suspend fun frame(positionMs: Long, width: Int, height: Int): Bitmap? = withContext(Dispatchers.IO) {
        lock.withLock {
            val current = retriever ?: open() ?: return@withLock null
            try {
                current.getScaledFrameAtTime(positionMs * 1_000, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, width, height)
            } catch (_: RuntimeException) {
                null
            }
        }
    }

    suspend fun close() = withContext(NonCancellable + Dispatchers.IO) {
        lock.withLock {
            runCatching { retriever?.release() }
            retriever = null
        }
    }

    private fun open(): MediaMetadataRetriever? {
        if (unreadable) return null
        val opened = MediaMetadataRetriever()
        return try {
            opened.setDataSource(ReaderDataSource(SourceReader(source.data, source.uri)))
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
 * Reads the file at any offset through [data]: one open request read onward while reads follow each other (a short
 * jump ahead is read through), a new request for any other position.
 */
internal class SourceReader(private val data: DataSource.Factory, private val uri: Uri) : Closeable {
    private var open: DataSource? = null
    private var at = 0L
    private var length = UNKNOWN
    private val skipped by lazy { ByteArray(SKIP_CHUNK) }

    /** The file's length in bytes, or -1 when the server doesn't say. */
    fun size(): Long {
        if (length == UNKNOWN && open == null) seek(0)
        return length
    }

    /** Up to [size] bytes from [position] into [buffer]; -1 at the end of the file. */
    fun read(position: Long, buffer: ByteArray, offset: Int, size: Int): Int {
        if (size == 0) return 0
        if (position < 0 || (length != UNKNOWN && position >= length)) return -1
        if (open == null || position < at || position - at > SKIP_THROUGH) seek(position)
        while (at < position) {
            val count = requireNotNull(open).read(skipped, 0, minOf(SKIP_CHUNK.toLong(), position - at).toInt())
            if (count == C.RESULT_END_OF_INPUT) return -1
            at += progress(count)
        }
        val source = requireNotNull(open)
        var read = 0
        while (read < size) {
            val count = source.read(buffer, offset + read, size - read)
            if (count == C.RESULT_END_OF_INPUT) break
            read += progress(count)
        }
        at += read
        return if (read == 0) -1 else read
    }

    override fun close() {
        open?.let { runCatching { it.close() } }
        open = null
    }

    /** A read that returns nothing without ending would loop forever while the media service waits. */
    private fun progress(count: Int): Int = if (count > 0) count else throw IOException("no bytes read")

    private fun seek(position: Long) {
        close()
        val source = data.createDataSource()
        val remaining = try {
            source.open(DataSpec.Builder().setUri(uri).setPosition(position).build())
        } catch (error: IOException) {
            runCatching { source.close() }
            throw error
        }
        if (length == UNKNOWN && remaining != C.LENGTH_UNSET.toLong()) length = position + remaining
        open = source
        at = position
    }

    companion object {
        const val UNKNOWN = -1L

        /** A jump ahead this short is read through rather than asking the server again. */
        const val SKIP_THROUGH = 256L * 1024
        private const val SKIP_CHUNK = 16 * 1024
    }
}
