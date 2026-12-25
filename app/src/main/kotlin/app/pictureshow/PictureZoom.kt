/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import android.app.ActivityManager
import android.content.ComponentCallbacks2
import android.content.Context
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.PixelCopy
import android.view.SurfaceControl
import android.view.SurfaceView
import android.window.SurfaceSyncGroup
import androidx.annotation.RequiresApi
import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.graphics.createBitmap
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.compose.state.rememberPresentationState
import app.pictureshow.core.playback.LumaFrame
import app.pictureshow.core.playback.MediaStreamType
import app.pictureshow.core.playback.PictureBand
import app.pictureshow.core.playback.PictureBandRules
import app.pictureshow.core.playback.PictureBandWatch
import app.pictureshow.core.playback.PlayDecision
import app.pictureshow.core.playback.SubtitleDeliveryMethod
import app.pictureshow.core.playback.pictureZoomFrame
import app.pictureshow.ui.PlayerLook
import kotlin.coroutines.resume
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext

/**
 * PLAY-63 for one viewing: the band the watch has found, and whether the picture is zoomed to it. The viewer's own
 * choice ([choose]) holds for the rest of the viewing; until then the watch decides.
 */
@Stable
internal class PictureZoomState {
    /** The band found in the playing video, or null. Kept after a zoom out, so the button can zoom back in. */
    var band by mutableStateOf<PictureBand?>(null)
        private set

    /** Whether the watch currently wants the zoom. */
    var automatic by mutableStateOf(false)
        private set

    /** The viewer's choice for this viewing, once they make one. */
    var chosen by mutableStateOf<Boolean?>(null)
        private set

    val zoomed: Boolean get() = band != null && (chosen ?: automatic)

    /** Whether a zoom button belongs in the controls: only for a video where a band has been seen. */
    val offered: Boolean get() = band != null

    /**
     * Whether frames still need copying: until the viewer chooses, and after a choice while there is no band (a new
     * picture shape, or zoom off for a while), so the choice applies again once the band is found.
     */
    val watching: Boolean get() = chosen == null || band == null

    internal var watch: PictureBandWatch? = null
        private set

    fun decide(found: PictureBand?) {
        if (found != null) band = found
        automatic = found != null
    }

    fun choose(zoom: Boolean) {
        chosen = zoom
    }

    fun toggle() = choose(!zoomed)

    /**
     * A new picture shape (a different video): start over. A quality change rounds the frame to new even sizes, which
     * moves the aspect a little; that is the same picture, so the band and the viewer's choice stay.
     */
    fun restart(frameAspect: Float) {
        val current = watch?.frameAspect
        if (current != null && pictureSameShape(current, frameAspect)) return
        watch = PictureBandWatch(frameAspect)
        band = null
        automatic = false
    }

    /**
     * No zoom for now (mpv draws its own subtitles into the frame; the server burns subtitles in): forget the band so no
     * button shows. The viewer's choice stays, and the watch finds the band again when zoom is allowed back.
     */
    fun clear() {
        watch = null
        band = null
        automatic = false
    }
}

/**
 * Whether the server burns the chosen subtitles into the picture. They are drawn at the bottom of the whole frame, often
 * in the bar a zoom would cut off, so there is no zoom while they are on (PLAY-63).
 */
internal fun subtitlesBurnedIn(decision: PlayDecision?, subtitleIndex: Int?): Boolean {
    if (decision == null || subtitleIndex == null || subtitleIndex < 0) return false
    return decision.mediaSource.mediaStreams.any {
        it.index == subtitleIndex && it.type == MediaStreamType.Subtitle && it.deliveryMethod == SubtitleDeliveryMethod.Encode
    }
}

/** Silent unless a device turns it on: `adb shell setprop log.tag.PsZoom DEBUG`. */
internal const val ZOOM_TAG = "PsZoom"

/** How long the picture takes to zoom in or out. */
internal const val PICTURE_ZOOM_MILLIS = 450

/**
 * The video surface: Media3's ContentFrame (fit, a black shutter until the first frame), plus PLAY-63. The surface
 * is our own SurfaceView so the band watch can copy its picture, and its layout moves between the fitted frame and the
 * band filling the screen. [zoomable] is false on the mpv engine, which draws subtitles into the frame itself, so a
 * zoom would push them off screen.
 */
@androidx.annotation.OptIn(UnstableApi::class)
@Composable
internal fun PictureSurface(
    player: Player?,
    zoom: PictureZoomState?,
    modifier: Modifier = Modifier,
    zoomable: Boolean = true,
    frameSource: PictureFrameSource? = null
) {
    val presentation = rememberPresentationState(player)
    val videoSize = presentation.videoSizeDp
    var surface by remember { mutableStateOf<SurfaceView?>(null) }
    val active = zoom?.takeIf { zoomable }
    if (zoom != null && !zoomable) LaunchedEffect(zoom) { zoom.clear() }
    val target = if (active?.zoomed == true) 1f else 0f
    // Decided before the first frame shows: the picture opens zoomed, it doesn't grow into place.
    val motion: AnimationSpec<Float> =
        if (presentation.coverSurface) snap() else tween(PICTURE_ZOOM_MILLIS, easing = FastOutSlowInEasing)
    val progress = animateFloatAsState(target, motion, label = "picture-zoom")
    val band = active?.band
    Box(modifier) {
        AndroidView(
            factory = ::VideoSurfaceView,
            onReset = {},
            update = { surface = it },
            modifier = Modifier.layout { measurable, constraints ->
                val width = constraints.maxWidth
                val height = constraints.maxHeight
                if (videoSize == null || videoSize.width <= 0f || videoSize.height <= 0f) {
                    val placeable = measurable.measure(Constraints.fixed(width, height))
                    return@layout layout(width, height) { placeable.place(0, 0) }
                }
                val frame = pictureZoomFrame(width.toFloat(), height.toFloat(), videoSize.width, videoSize.height, band, progress.value)
                val placeable = measurable.measure(
                    Constraints.fixed(frame[2].roundToInt().coerceAtLeast(1), frame[3].roundToInt().coerceAtLeast(1))
                )
                layout(width, height) { placeable.place(frame[0].roundToInt(), frame[1].roundToInt()) }
            }
        )
        if (presentation.coverSurface) Box(Modifier.fillMaxSize().background(PlayerLook.shade))
    }
    val view = surface
    if (view != null) {
        DisposableEffect(view, player) {
            player?.setVideoSurfaceView(view)
            onDispose { player?.clearVideoSurfaceView(view) }
        }
    }
    val aspect = videoSize?.let { it.width / it.height }?.takeIf { it.isFinite() && it > 0f }
    if (active != null && view != null && player != null && Build.VERSION.SDK_INT >= 24) {
        PictureBandSampler(player, view, active, aspect, presentation.coverSurface, frameSource)
    }
}

/**
 * Media3's PlayerSurface works around a resize flash that only API 34 has (https://github.com/androidx/media/issues/1237):
 * hold the next draw in a SurfaceSyncGroup with the root surface. Kept here because this surface replaces it.
 */
private class VideoSurfaceView(context: Context) : SurfaceView(context) {
    private var syncGroup: Any? = null

    override fun dispatchDraw(canvas: Canvas) {
        super.dispatchDraw(canvas)
        if (Build.VERSION.SDK_INT == 34) {
            (syncGroup as? SurfaceSyncGroup)?.markSyncReady()
            syncGroup = null
        }
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (Build.VERSION.SDK_INT == 34 && w > 0 && h > 0) post { holdNextDraw() }
    }

    override fun onDetachedFromWindow() {
        if (Build.VERSION.SDK_INT == 34) release()
        super.onDetachedFromWindow()
    }

    @RequiresApi(34)
    private fun release() {
        (syncGroup as? SurfaceSyncGroup)?.markSyncReady()
        syncGroup = null
    }

    @RequiresApi(34)
    private fun holdNextDraw() {
        // During the zoom the size changes every frame: let the last hold go before taking the next.
        release()
        if (!isAttachedToWindow) return
        val root = rootSurfaceControl ?: return
        val group = SurfaceSyncGroup("pictureshow-surface")
        if (!group.add(root) {}) return
        syncGroup = group
        invalidate()
        root.applyTransactionOnDraw(SurfaceControl.Transaction())
    }
}

/**
 * Feeds the band watch frames of the video: from the file when it can be read, from the screen otherwise
 * ([pictureFrameRoute]). A file can be read before the player shows its first frame, so the watch decides from it
 * straight away, from the shape the file states until the picture's own size is known: a band found by then is zoomed
 * to from the first frame, with no shrunken picture first and no turn of the phone in the middle of the video.
 */
@RequiresApi(24)
@Composable
private fun PictureBandSampler(
    player: Player,
    view: SurfaceView,
    zoom: PictureZoomState,
    shownAspect: Float?,
    covered: Boolean,
    frameSource: PictureFrameSource?
) {
    val currentCovered by rememberUpdatedState(covered)
    val shown by rememberUpdatedState(shownAspect)
    val context = LocalContext.current
    val memory = remember(context) { SampleMemory(context) }
    DisposableEffect(memory) {
        context.registerComponentCallbacks(memory)
        onDispose { context.unregisterComponentCallbacks(memory) }
    }
    // A new shape once one is known (not its first appearance, which the running watch takes over from the file's)
    // starts the watch over, also after the viewer's choice ended it.
    val shapes = remember(player, frameSource) { PictureShapeChanges() }.of(shownAspect)
    LaunchedEffect(player, view, zoom, frameSource, shapes) {
        val route = pictureFrameRoute(memory.lowEnd, Build.VERSION.SDK_INT, frameSource != null)
        if (Log.isLoggable(ZOOM_TAG, Log.DEBUG)) Log.d(ZOOM_TAG, "frames from $route")
        if (route == PictureFrameRoute.None) return@LaunchedEffect
        val reader = frameSource?.takeIf { route == PictureFrameRoute.File && Build.VERSION.SDK_INT >= 27 }?.let(::PictureFrameReader)
        try {
            // Read while the video before it played: the shape is known, so nothing waits for this file to open.
            val looks = frameSource?.sourceId?.let(PictureBandAhead::get)
            val file = if (looks == null && reader != null && Build.VERSION.SDK_INT >= 27) reader.picture() else null
            var aspect = shown ?: file?.aspect ?: looks?.aspect ?: snapshotFlow { shown }.filterNotNull().first()
            zoom.restart(aspect)
            var watch = zoom.watch ?: return@LaunchedEffect
            val width = PictureBandRules.SAMPLE_WIDTH
            // Never recycled: a copy cancelled with this effect may still be writing into it. It is a few kilobytes.
            var screen = if (reader == null) createBitmap(width, PictureBandRules.sampleHeight(aspect)) else null
            var previous: IntArray? = null
            var lookAhead = 0
            var repeats = 0
            var failures = 0
            var last: PictureBand? = null
            var offered: PictureBand? = null
            // A band found from frames ahead, waiting for a frame of what the screen shows before the zoom starts.
            var unconfirmed = false
            // Set only right after a frame was looked at: a skipped turn (paused, covered, memory low) always waits.
            var hurry = false
            // Every key frame in reach is the same one: the next look decodes the frame on screen itself.
            var exact = false
            var exactLooks = 0
            // Frames of this video read while the one before it played ([PictureBandLookAhead]): the watch starts with
            // its answer, and zooms from the first frame when the last of them is the key frame the screen opens on.
            val replay = looks?.let { pictureAheadReplay(it, aspect, player.currentPosition) }
            if (replay != null && watch.applies && replay.frames.isNotEmpty()) {
                val decided = withContext(Dispatchers.Default) { replay.frames.map(watch::offer).last() }
                previous = replay.frames.last().luma
                offered = decided
                last = decided
                if (replay.confirmed && watch.agrees) {
                    zoom.decide(decided)
                } else {
                    unconfirmed = decided != null
                    hurry = unconfirmed
                }
                if (Log.isLoggable(ZOOM_TAG, Log.DEBUG)) {
                    Log.d(
                        ZOOM_TAG,
                        "band=$decided samples=${watch.samples} from=ahead confirmed=${replay.confirmed} " +
                            "positionMs=${player.currentPosition} firstFrameShown=${!currentCovered}"
                    )
                }
            }
            // Once the viewer has chosen and the band is known, the choice holds for this viewing: nothing left to watch for.
            while (isActive && zoom.watching) {
                // The picture's own size, once known, is the shape: a new one (not the file's, or a new video) starts over.
                val now = shown
                if (now != null && !pictureSameShape(aspect, now)) {
                    aspect = now
                    zoom.restart(aspect)
                    watch = zoom.watch ?: break
                    if (screen != null) screen = createBitmap(width, PictureBandRules.sampleHeight(aspect))
                    previous = null
                    lookAhead = 0
                    repeats = 0
                    last = null
                    offered = null
                    unconfirmed = false
                }
                if (!watch.applies) break
                val quick = watch.band == null &&
                    watch.samples < PictureBandWatch.QUICK_SAMPLES &&
                    (reader == null || lookAhead < FILE_QUICK_TRIES)
                delay(if (hurry) 0 else pictureSamplePause(quick, memory.lowEnd))
                hurry = false
                if (!zoom.watching) break
                if (!pictureSampleTurn(reader != null, quick, lookAhead, player.isPlaying, currentCovered)) continue
                if (screen != null && !view.holder.surface.isValid) continue
                if (!memory.mayCopy()) continue
                val atScreen = reader == null || unconfirmed || exact || pictureFileLooksAtScreen(quick, lookAhead)
                val height = PictureBandRules.sampleHeight(aspect)
                val frame = when {
                    reader != null && Build.VERSION.SDK_INT >= 27 -> {
                        val duration = player.duration.takeIf { it > 0 } ?: file?.durationMs ?: looks?.durationMs ?: 0L
                        val at = pictureFileSampleMs(player.currentPosition, duration, quick && !atScreen, lookAhead++)
                        reader.frame(at, width, height, atOrBefore = atScreen, exact = exact)?.let { decoded ->
                            if (frameMatchesPicture(decoded.width, decoded.height, aspect)) decoded else null.also { decoded.recycle() }
                        }
                    }
                    screen != null && copyPicture(view, screen) -> screen
                    else -> null
                }
                exact = false
                if (frame == null) {
                    // A surface this device can't copy (a protected stream, say), or a file it can't decode, never zooms.
                    if (++failures >= 5) {
                        if (Log.isLoggable(ZOOM_TAG, Log.DEBUG)) Log.d(ZOOM_TAG, "frames failing ($route); no zoom for this viewing")
                        break
                    }
                    continue
                }
                failures = 0
                val frameWidth = frame.width
                val frameHeight = frame.height
                val pixels = IntArray(frameWidth * frameHeight)
                frame.getPixels(pixels, 0, frameWidth, 0, 0, frameWidth, frameHeight)
                if (frame !== screen) frame.recycle()
                val luma = withContext(Dispatchers.Default) { lumaFrame(frameWidth, frameHeight, pixels) }
                // The file gives the nearest key frame, often the same one again: a repeat is not a second look, and two
                // looks at one dark frame must not agree on a band in a video that has none.
                if (previous?.contentEquals(luma.luma) == true) {
                    repeats++
                    hurry = reader != null && pictureFilePause(quick, memory.lowEnd, repeats, lookAhead) == 0L
                    if (repeats >= FILE_LOOK_STEPS) {
                        repeats = 0
                        exact = reader != null && quick && exactLooks++ < FILE_EXACT_LOOKS
                    }
                    // What the screen shows is the newest look the watch has: its answer stands for the screen too.
                    if (atScreen && offered != null && pictureZoomTakes(offered, reader != null, true, watch.agrees)) zoom.decide(offered)
                    if (atScreen) unconfirmed = false
                    continue
                }
                repeats = 0
                previous = luma.luma
                val decision = withContext(Dispatchers.Default) { watch.offer(luma) }
                offered = decision
                if (decision != last && Log.isLoggable(ZOOM_TAG, Log.DEBUG)) {
                    Log.d(
                        ZOOM_TAG,
                        "band=$decision samples=${watch.samples} positionMs=${player.currentPosition} from=$route " +
                            "firstFrameShown=${!currentCovered}"
                    )
                }
                last = decision
                val takes = pictureZoomTakes(decision, reader != null, atScreen, watch.agrees)
                if (takes) zoom.decide(decision)
                unconfirmed = !takes
                hurry = unconfirmed || (reader != null && pictureFilePause(quick, memory.lowEnd, 0, lookAhead) == 0L)
            }
        } finally {
            reader?.close()
        }
    }
}

/**
 * Each copy of the playing picture makes the render thread import the video buffer, and on a TV short of memory that
 * import can fail; hwui then aborts the whole app on the GL error (the projector, 2026-12-17: "GL error: Out of
 * memory!" in RenderThread while the system was killing apps for memory). So on a device with 2 GB or less the watch
 * copies less often once it has settled, and no device copies while the system says memory is low (checked before
 * every copy) or for 30 s after a running-low trim warning (delivered to apps up to Android 13; the projector is 11).
 */
internal class SampleMemory(context: Context) : ComponentCallbacks2 {
    private val activities = context.getSystemService(ActivityManager::class.java)
    private val info = ActivityManager.MemoryInfo()
    private var trimmedUntil = 0L

    val lowEnd: Boolean = lowEndDevice(context)

    private var allowed = true

    fun mayCopy(): Boolean {
        val low = activities?.let {
            it.getMemoryInfo(info)
            info.lowMemory
        } ?: false
        val now = pictureCopyAllowed(low, trimmedUntil, SystemClock.elapsedRealtime())
        if (now != allowed && Log.isLoggable(ZOOM_TAG, Log.DEBUG)) {
            val state = if (now) "resume" else "paused"
            Log.d(ZOOM_TAG, "copies $state: lowMemory=$low availMb=${info.availMem shr 20} thresholdMb=${info.threshold shr 20}")
        }
        allowed = now
        return now
    }

    override fun onTrimMemory(level: Int) {
        if (pictureCopyTrimPauses(level)) trimmedUntil = SystemClock.elapsedRealtime() + TRIM_PAUSE_MS
    }

    override fun onConfigurationChanged(newConfig: Configuration) = Unit

    @Deprecated("Deprecated in Java")
    override fun onLowMemory() {
        trimmedUntil = SystemClock.elapsedRealtime() + TRIM_PAUSE_MS
    }

    companion object {
        /** 2 GB and a little under (what the system reports as total is less than the RAM fitted). */
        const val LOW_END_TOTAL_BYTES = 2_300L * 1024 * 1024
        const val TRIM_PAUSE_MS = 30_000L
    }
}

/** 2 GB or less, as the projector has. */
internal fun lowEndDevice(context: Context): Boolean = context.getSystemService(ActivityManager::class.java)?.let { manager ->
    manager.isLowRamDevice ||
        ActivityManager.MemoryInfo().also(manager::getMemoryInfo).totalMem <= SampleMemory.LOW_END_TOTAL_BYTES
} ?: false

/** Time between picture copies: quick until the watch decides, then settled, and slower still on a low-memory device. */
internal const val LOW_END_SETTLED_MS = 5_000L

internal fun pictureSamplePause(quick: Boolean, lowEnd: Boolean): Long = when {
    quick -> PictureBandWatch.SAMPLE_EVERY_MS
    lowEnd -> maxOf(PictureBandWatch.SAMPLE_SETTLED_MS, LOW_END_SETTLED_MS)
    else -> PictureBandWatch.SAMPLE_SETTLED_MS
}

internal fun pictureCopyAllowed(lowMemory: Boolean, trimmedUntilMs: Long, nowMs: Long): Boolean = !lowMemory && nowMs >= trimmedUntilMs

/**
 * A foreground app hears RUNNING_LOW and RUNNING_CRITICAL (and any level added between them and UI_HIDDEN) before the
 * system starts killing what it can see; UI_HIDDEN and above mean the app is in the background, where nothing is copied.
 */
@Suppress("DEPRECATION")
internal fun pictureCopyTrimPauses(level: Int): Boolean =
    level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW && level < ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN

@RequiresApi(24)
private suspend fun copyPicture(view: SurfaceView, bitmap: Bitmap): Boolean = suspendCancellableCoroutine { done ->
    try {
        PixelCopy.request(view, bitmap, { result -> if (done.isActive) done.resume(result == PixelCopy.SUCCESS) }, mainHandler)
    } catch (_: IllegalArgumentException) {
        // The surface went away between the check and the request.
        if (done.isActive) done.resume(false)
    }
}

private val mainHandler by lazy { Handler(Looper.getMainLooper()) }

/** Grey from ARGB with BT.601 weights; the band rules only compare values, so the exact weights don't matter. */
internal fun lumaFrame(width: Int, height: Int, argb: IntArray): LumaFrame = LumaFrame(
    width,
    height,
    IntArray(width * height) { index ->
        val pixel = argb[index]
        ((pixel shr 16 and 0xFF) * 299 + (pixel shr 8 and 0xFF) * 587 + (pixel and 0xFF) * 114) / 1000
    }
)

/**
 * The part of the screen the band covers when zoomed, for subtitles: they keep to the picture rather than the whole
 * frame, much of which is off screen.
 */
internal fun pictureZoomSubtitleFrame(width: Int, height: Int, frameAspect: Float, band: PictureBand): android.graphics.Rect {
    val frame = pictureZoomFrame(width.toFloat(), height.toFloat(), frameAspect, 1f, band, 1f)
    val top = frame[1] + band.top * frame[3]
    val bottom = frame[1] + band.bottom * frame[3]
    return android.graphics.Rect(
        frame[0].roundToInt().coerceIn(0, width),
        top.roundToInt().coerceIn(0, height),
        (frame[0] + frame[2]).roundToInt().coerceIn(0, width),
        bottom.roundToInt().coerceIn(0, height)
    )
}
