/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import app.pictureshow.core.playback.ArrowKeys
import app.pictureshow.core.playback.SeekSteps

/** Throttles held D-pad seek repeats and computes time-held step tiers across recompositions. */
internal class HeldSeekTracker {
    private var lastStepAtMs: Long? = null
    var active = false
        private set

    fun stepMs(repeatCount: Int, downTimeMs: Long, eventTimeMs: Long, durationMs: Long, baseMs: Long = SeekSteps.BASE_STEP_MS): Long? {
        active = true
        if (!SeekSteps.allowRepeat(repeatCount, lastStepAtMs, eventTimeMs)) return null
        lastStepAtMs = eventTimeMs
        val heldMs = if (repeatCount <= 0) 0L else (eventTimeMs - downTimeMs).coerceAtLeast(0L)
        return SeekSteps.heldStepMs(heldMs, durationMs, baseMs)
    }

    fun reset() {
        lastStepAtMs = null
        active = false
    }
}

internal fun pauseFocusAllowed(rootFocused: Boolean, sheetOpen: Boolean, seeking: Boolean, restoring: Boolean): Boolean =
    rootFocused && !sheetOpen && !seeking && !restoring

/**
 * Direction keys seek only on the playback surface. OK on the surface shows the controls on Play/Pause without
 * changing playback ([showPlayPause]), so OK twice always pauses; UP/DOWN show them where the viewer last was. A visible Ask segment overrides surface OK to skip once.
 * Focused controls keep normal D-pad activation/navigation; on the seek bar ([barFocused]) Left and Right seek as they do on the
 * surface.
 */
internal fun Modifier.playerRemoteKeys(
    enabled: Boolean,
    rootFocused: Boolean,
    seek: (Long) -> Unit,
    showControls: () -> Unit,
    interact: () -> Unit,
    back: () -> Unit,
    skip: (() -> Unit)? = null,
    /** Focuses the next episode's card where it stands beside Skip credits; false when it isn't there. */
    toCard: () -> Boolean = { false },
    menu: (() -> Unit)? = null,
    durationMs: Long = 0L,
    heldSeek: HeldSeekTracker = HeldSeekTracker(),
    showPlayPause: () -> Unit = showControls,
    barFocused: Boolean = false,
    /**
     * True when the controls are up on the surface outside a seek run ([SurfaceSeekRun]): Left and Right then put focus
     * on Play/Pause instead of seeking, as on a row the viewer can see (rc66 play-through: Right seeked +10 s).
     */
    arrowsFocusControls: () -> Boolean = { false },
    /** SET-25: how far one press of Left or Right skips. */
    skipBackMs: Long = SeekSteps.BASE_STEP_MS,
    skipForwardMs: Long = SeekSteps.BASE_STEP_MS,
    /** SET-26: with [ArrowKeys.ShowControls] Left and Right on the picture bring up the controls; the seek bar still seeks. */
    arrows: ArrowKeys = ArrowKeys.Skip
): Modifier = onPreviewKeyEvent { event ->
    val key = event.key
    if (key == Key.Back) {
        if (event.type == KeyEventType.KeyUp) back()
        return@onPreviewKeyEvent true
    }
    val horizontal = key == Key.DirectionLeft || key == Key.DirectionRight
    if (horizontal && event.type == KeyEventType.KeyUp && heldSeek.active) {
        heldSeek.reset()
        return@onPreviewKeyEvent true
    }
    if (!enabled) return@onPreviewKeyEvent false
    if (BuildConfig.FIRE_TV && key == Key.Menu && menu != null) {
        if (event.type == KeyEventType.KeyUp) {
            menu()
            interact()
        }
        return@onPreviewKeyEvent true
    }
    val center = key == Key.DirectionCenter || key == Key.Enter || key == Key.NumPadEnter
    val freshSidePress = rootFocused && horizontal && event.type == KeyEventType.KeyDown && !heldSeek.active
    if (freshSidePress && (arrows == ArrowKeys.ShowControls || arrowsFocusControls())) {
        // Play/Pause, not the last action: that can be the seek bar, where the next Right would seek after all.
        showPlayPause()
        interact()
        true
    } else if ((rootFocused || barFocused) && horizontal) {
        if (event.type == KeyEventType.KeyDown) {
            val native = event.nativeKeyEvent
            val back = key == Key.DirectionLeft
            val base = if (back) skipBackMs else skipForwardMs
            val step = heldSeek.stepMs(native.repeatCount, native.downTime, native.eventTime, durationMs, base)
            if (step != null) seek(if (back) -step else step)
            return@onPreviewKeyEvent true
        }
        true
    } else if (center && rootFocused) {
        if (event.type == KeyEventType.KeyUp) {
            if (skip != null) skip() else showPlayPause()
            interact()
        }
        true
    } else if (rootFocused && event.type == KeyEventType.KeyDown && (key == Key.DirectionUp || key == Key.DirectionDown)) {
        if (!toCard()) showControls()
        interact()
        true
    } else {
        if (event.type == KeyEventType.KeyDown) interact()
        false
    }
}

/**
 * PLAY-03: the seek bar's own keys. OK plays or pauses, Down goes back to the control the viewer came from, and Up opens
 * Audio & subtitles (PLAY-32). Left and Right are [playerRemoteKeys]'.
 */
internal fun Modifier.playerSeekBarKeys(playPause: () -> Unit, down: () -> Unit, up: () -> Unit): Modifier = composed {
    var pressed by remember { mutableStateOf(false) }
    onPreviewKeyEvent { event ->
        val first = event.type == KeyEventType.KeyDown && event.nativeKeyEvent.repeatCount == 0
        when (event.key) {
            Key.DirectionCenter, Key.Enter, Key.NumPadEnter -> {
                // Only a press that began here counts, so the release of the key that brought focus does nothing.
                if (first) pressed = true
                if (event.type == KeyEventType.KeyUp && pressed) {
                    pressed = false
                    playPause()
                }
                true
            }

            Key.DirectionDown -> {
                if (first) down()
                true
            }

            Key.DirectionUp -> {
                if (first) up()
                true
            }

            else -> false
        }
    }
}

/**
 * One remote press seeks once, whichever way it reaches the player. With a screen reader on, an arrow on the
 * hidden-controls surface can arrive as a key event, as the reader's scroll action, or (on a reader or service
 * that forwards the key and also scrolls) as both. Each seek leaves a claim that absorbs exactly one later seek
 * from the other path in the same direction within [windowMs]; a claim never absorbs a seek from its own path.
 * So a real second press is never swallowed: when a reader consumes the keys, every press is an action and none
 * is absorbed; when it forwards them, each press brings its own key and action, which pair with each other.
 * Only a reader that sent one press as a key alone and the next, within the window, as an action alone could
 * lose one; both halves of one press come from one input dispatch, well inside 250 ms.
 */
internal class OnePressSeek(private val windowMs: Long = 250L, private val now: () -> Long = android.os.SystemClock::uptimeMillis) {
    enum class Path { Key, Reader }

    private data class Claim(val path: Path, val forward: Boolean, val atMs: Long)

    private var claim: Claim? = null

    /** True when this seek should run; false when it is the other half of a press that already seeked. */
    fun admit(path: Path, deltaMs: Long): Boolean {
        val at = now()
        val forward = deltaMs > 0
        val previous = claim
        if (previous != null && previous.path != path && previous.forward == forward && at - previous.atMs <= windowMs) {
            claim = null
            return false
        }
        claim = Claim(path, forward, at)
        return true
    }
}

/**
 * A surface seek shows the controls with focus left on the surface, so the next presses keep seeking. The run ends
 * [quietMs] after the last seek; from then on, while the controls are still up, Left and Right move into them.
 */
internal class SurfaceSeekRun(private val quietMs: Long = SURFACE_SEEK_RUN_MS) {
    private var lastSeekAt = Long.MIN_VALUE

    fun seeked(nowMs: Long) {
        lastSeekAt = nowMs
    }

    fun arrowsFocusControls(controlsVisible: Boolean, nowMs: Long): Boolean =
        controlsVisible && (lastSeekAt == Long.MIN_VALUE || nowMs - lastSeekAt >= quietMs)
}

internal const val SURFACE_SEEK_RUN_MS = 2_000L
