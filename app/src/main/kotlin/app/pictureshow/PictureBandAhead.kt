// SPDX-License-Identifier: MPL-2.0
// Copyright (c) Legitimate LLC.
package app.pictureshow

import android.os.Build
import android.util.Log
import androidx.annotation.RequiresApi
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.core.net.toUri
import app.pictureshow.core.MediaItem
import app.pictureshow.core.playback.LumaFrame
import app.pictureshow.core.playback.PictureBandRules
import app.pictureshow.core.playback.PictureBandWatch
import kotlin.math.abs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/**
 * PLAY-63 across a run of clips: the frames the band watch looked at in the next video, read from its file while this
 * one plays. [start] is the key frame the next video opens on ([startMs]); [ahead] are frames after it, each different.
 */
internal class PictureLooksAhead(
    val aspect: Float,
    val startMs: Long,
    val start: LumaFrame,
    val ahead: List<LumaFrame>,
    val durationMs: Long? = null
)

/** The looks read ahead, by item: only the next few, a few kilobytes each. */
internal object PictureBandAhead {
    private const val KEPT = 3
    private val kept = object : LinkedHashMap<String, PictureLooksAhead>(KEPT, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, PictureLooksAhead>?): Boolean = size > KEPT
    }

    @Synchronized fun put(itemId: String, looks: PictureLooksAhead) {
        kept[itemId] = looks
    }

    @Synchronized fun get(itemId: String): PictureLooksAhead? = kept[itemId]
}

/**
 * How a viewing starts from looks read ahead: the frames to give its watch, in order, and whether the last of them is
 * what the screen opens on. Only then may a band they find zoom from the first frame (the screen-moment rule,
 * [pictureZoomTakes]); otherwise the watch has its answer and the first look at the screen confirms it. Null when the
 * picture isn't the shape that was read (another version, a conversion that changed it).
 */
internal class PictureAheadReplay(val frames: List<LumaFrame>, val confirmed: Boolean)

internal fun pictureAheadReplay(looks: PictureLooksAhead, aspect: Float, startMs: Long): PictureAheadReplay? {
    if (!pictureSameShape(looks.aspect, aspect)) return null
    val opensOnStart = abs(startMs - looks.startMs) <= AHEAD_START_SLACK_MS
    return PictureAheadReplay(if (opensOnStart) looks.ahead + looks.start else looks.ahead, opensOnStart)
}

/**
 * The next video's file at the same server, read the way this one is ([PictureFrameSource]): the original file, by id.
 * Null unless [current] is a whole-file address for [currentId] (a conversion or a live stream can't be read ahead).
 */
internal fun nextFileAddress(current: String, currentId: String, nextId: String): String? {
    if (nextId.isEmpty() || !nextId.all { it.isLetterOrDigit() || it == '-' }) return null
    val path = current.substringBefore('?')
    val marker = "/Videos/$currentId/"
    val at = path.lastIndexOf(marker)
    if (at < 0 || !path.substring(at + marker.length).startsWith("stream")) return null
    if (!current.substringAfter('?', "").split('&').contains("static=true")) return null
    return path.substring(0, at) + "/Videos/$nextId/stream?static=true&mediaSourceId=$nextId"
}

/** Where the next video opens: its own resume point, as the player moves on to it ([PlayerViewing]). */
internal fun pictureNextStartMs(next: MediaItem): Long = app.pictureshow.core.resumeStartPositionMs(next.userData.playbackPositionTicks)

/**
 * While a video plays from its file, reads the next one's ([next]) for the band watch, so a run of clips (a saved
 * TikTok folder) zooms each from its first frame: no zoom a few seconds in, no turn of the phone mid-clip. It waits
 * until the playing video's own watch has had its quick looks, reads one key frame at a time with a pause between
 * (the media service decodes them in software on a TV), and stops once the watch decides.
 */
@Composable
internal fun PictureBandLookAhead(frameSource: PictureFrameSource?, next: MediaItem?, zoomable: Boolean) {
    if (Build.VERSION.SDK_INT < 27 || !zoomable) return
    val context = LocalContext.current
    val memory = remember(context) { SampleMemory(context) }
    DisposableEffect(memory) {
        context.registerComponentCallbacks(memory)
        onDispose { context.unregisterComponentCallbacks(memory) }
    }
    LaunchedEffect(frameSource, next?.id) {
        if (Build.VERSION.SDK_INT < 27) return@LaunchedEffect
        val source = frameSource ?: return@LaunchedEffect
        val item = next ?: return@LaunchedEffect
        if (PictureBandAhead.get(item.id) != null) return@LaunchedEffect
        val address = source.itemId?.let { nextFileAddress(source.uri.toString(), it, item.id) } ?: return@LaunchedEffect
        delay(AHEAD_AFTER_MS)
        lookAhead(PictureFrameReader(PictureFrameSource(address.toUri(), source.data, item.id)), item, memory)
    }
}

@RequiresApi(27)
private suspend fun lookAhead(reader: PictureFrameReader, next: MediaItem, memory: SampleMemory) {
    try {
        val file = reader.picture() ?: return
        if (!PictureBandRules.appliesTo(file.aspect)) return
        val width = PictureBandRules.SAMPLE_WIDTH
        val height = PictureBandRules.sampleHeight(file.aspect)
        suspend fun look(atMs: Long, atOrBefore: Boolean): LumaFrame? {
            while (!memory.mayCopy()) delay(AHEAD_PAUSE_MS)
            val frame = reader.frame(atMs, width, height, atOrBefore) ?: return null
            val matches = frameMatchesPicture(frame.width, frame.height, file.aspect)
            val pixels = IntArray(frame.width * frame.height).takeIf { matches }
            pixels?.let { frame.getPixels(it, 0, frame.width, 0, 0, frame.width, frame.height) }
            frame.recycle()
            return pixels?.let { withContext(Dispatchers.Default) { lumaFrame(width, height, it) } }
        }
        val startMs = pictureNextStartMs(next)
        val start = look(startMs, atOrBefore = true) ?: return
        val watch = PictureBandWatch(file.aspect)
        watch.offer(start)
        val ahead = mutableListOf<LumaFrame>()
        var atMs = startMs
        var steps = 0
        while (steps++ < AHEAD_LOOKS) {
            if (watch.band != null) break
            atMs += AHEAD_STEP_MS
            if (file.durationMs != null && atMs >= file.durationMs) break
            delay(AHEAD_PAUSE_MS)
            val frame = look(atMs, atOrBefore = false) ?: break
            // The nearest key frame is often one already seen: a repeat is not a second look.
            if (frame.luma.contentEquals(start.luma) || ahead.any { it.luma.contentEquals(frame.luma) }) continue
            ahead += frame
            withContext(Dispatchers.Default) { watch.offer(frame) }
        }
        PictureBandAhead.put(next.id, PictureLooksAhead(file.aspect, startMs, start, ahead, file.durationMs))
        if (Log.isLoggable(ZOOM_TAG, Log.DEBUG)) {
            Log.d(ZOOM_TAG, "read ahead item=${next.id} band=${watch.band} looks=${ahead.size + 1} startMs=$startMs")
        }
    } finally {
        reader.close()
    }
}

/** How long the playing video plays before the next one is read: its own watch has its quick looks first. */
private const val AHEAD_AFTER_MS = 8_000L

/** The pause between two key frames read ahead, so the media service decodes one at a time. */
private const val AHEAD_PAUSE_MS = 1_000L

private const val AHEAD_STEP_MS = 2_000L
private const val AHEAD_LOOKS = 10

/** A start this close to the one read ahead opens on the same key frame (key frames are a second or more apart). */
internal const val AHEAD_START_SLACK_MS = 500L
