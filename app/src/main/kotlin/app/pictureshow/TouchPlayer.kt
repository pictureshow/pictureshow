/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package app.pictureshow

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.ActivityInfo
import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.OrientationEventListener
import android.view.ViewTreeObserver
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import app.pictureshow.core.Account
import app.pictureshow.core.MediaItem
import app.pictureshow.core.playback.PictureOrientation
import java.util.WeakHashMap
import org.koin.compose.koinInject

/** Touch owns presentation only; the same host as TV owns every playback transition. */
@Composable
internal fun TouchPlayer(
    account: Account,
    item: MediaItem,
    startMs: Long,
    catalog: CatalogSession,
    onCurrentItem: (MediaItem) -> Unit = {},
    onExit: () -> Unit
) {
    TouchPlayerWindow()
    val remote: RemoteTargetHost = koinInject()
    PlayerViewing(account, item, startMs, onCurrentItem, touchSleepCarry) { current, start, onNext ->
        val host = rememberPlaybackHost(account, current, start, catalog, onNext = onNext, onExit = onExit, remote = remote)
        TouchPlayerContent(account, host)
    }
}

internal fun Context.playerActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.playerActivity()
    else -> null
}

/**
 * What players on screen hold of the window. Two overlap while one route replaces another (the next downloaded episode,
 * a download moving to a stream): the first takes what to give back, and only the last gives it. Each keeping its own
 * copy made the second one's "what to give back" the first one's lock, so the screen stayed landscape after playback.
 */
internal class TouchPlayerWindowHold<T : Any> {
    private var holders = 0
    private var saved: T? = null

    fun acquire(read: () -> T, take: () -> Unit) {
        if (holders++ == 0) {
            saved = read()
            take()
        }
    }

    fun release(restore: (T) -> Unit) {
        if (--holders == 0) {
            saved?.let(restore)
            saved = null
        }
    }
}

/**
 * What a phone's player holds until it knows the picture's shape: the way the phone is turned now, so an upright video
 * opened from an upright phone never swings to landscape and back. The picture decides once it is known.
 */
internal const val TOUCH_PLAYER_OPENING_ORIENTATION = ActivityInfo.SCREEN_ORIENTATION_LOCKED

/**
 * TOUCH-10: what a phone's player asks of the window. The way to hold it is the viewer's toggle, else the picture's
 * own shape ([app.pictureshow.core.playback.pictureOrientation]); until either is known, the way the phone is turned
 * now. With auto-rotate on and the phone already held that way, the player asks only for the sensor, so turning the
 * phone turns the picture; until then, and always with rotation locked, it holds that way. Nothing here writes the
 * system's rotation setting.
 */
internal fun touchPlayerOrientationRequest(
    picture: PictureOrientation?,
    viewerChoice: PictureOrientation?,
    autoRotate: Boolean,
    heldThatWay: Boolean
): Int {
    val target = viewerChoice ?: picture ?: return TOUCH_PLAYER_OPENING_ORIENTATION
    if (autoRotate && heldThatWay) return ActivityInfo.SCREEN_ORIENTATION_USER
    return when (target) {
        PictureOrientation.Portrait -> ActivityInfo.SCREEN_ORIENTATION_USER_PORTRAIT
        PictureOrientation.Landscape -> ActivityInfo.SCREEN_ORIENTATION_USER_LANDSCAPE
    }
}

/** Which way a phone is held, from [OrientationEventListener]'s degrees; null near the diagonals and when lying flat. */
internal fun heldOrientation(degrees: Int): PictureOrientation? = when {
    degrees < 0 -> null
    degrees <= 30 || degrees >= 330 || degrees in 150..210 -> PictureOrientation.Portrait
    degrees in 60..120 || degrees in 240..300 -> PictureOrientation.Landscape
    else -> null
}

/**
 * Keeps the phone's player turned to [picture] (TOUCH-10), or to the viewer's toggle ([viewerChoice]), while [active].
 * Runs inside a [TouchPlayerWindow], which owns giving the window back when the player goes.
 */
@Composable
internal fun TouchPlayerOrientation(picture: PictureOrientation?, viewerChoice: PictureOrientation?, active: Boolean = true) {
    val context = LocalContext.current
    val activity = context.playerActivity() ?: return
    if (!touchPlayerLocksOrientation(LocalConfiguration.current.smallestScreenWidthDp)) return
    val target = viewerChoice ?: picture
    DisposableEffect(activity, target, viewerChoice, picture, active) {
        // Inactive (picture-in-picture): ask for nothing; coming back to the full player asks again.
        if (!active) {
            activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            return@DisposableEffect onDispose {}
        }
        val resolver = context.contentResolver

        // Read, never written: the viewer's own setting decides whether turning the phone may turn the picture.
        fun autoRotate() = Settings.System.getInt(resolver, Settings.System.ACCELEROMETER_ROTATION, 0) == 1
        var held: PictureOrientation? = null
        fun apply() {
            val request = touchPlayerOrientationRequest(picture, viewerChoice, autoRotate(), held == target)
            if (activity.requestedOrientation != request) activity.requestedOrientation = request
        }
        apply()
        val listener = object : OrientationEventListener(context) {
            override fun onOrientationChanged(degrees: Int) {
                val now = heldOrientation(degrees) ?: return
                // Once the phone has met the picture it is the viewer's to turn; only the first meeting matters.
                if (target == null || held == target) return
                held = now
                if (now == target) apply()
            }
        }
        if (listener.canDetectOrientation()) listener.enable()
        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) = apply()
        }
        resolver.registerContentObserver(Settings.System.getUriFor(Settings.System.ACCELEROMETER_ROTATION), false, observer)
        onDispose {
            listener.disable()
            resolver.unregisterContentObserver(observer)
        }
    }
}

private class TouchPlayerBars(val behavior: Int?, val status: Boolean, val navigation: Boolean)

private class TouchPlayerWindowHolds {
    val orientation = TouchPlayerWindowHold<Int>()
    val bars = TouchPlayerWindowHold<TouchPlayerBars>()
}

/** One per activity, touched only from composition's main thread. */
private val touchPlayerWindowHolds = WeakHashMap<Activity, TouchPlayerWindowHolds>()

@Composable
internal fun TouchPlayerWindow() {
    val activity = LocalContext.current.playerActivity()
    val configuration = LocalConfiguration.current
    val containerSize = LocalWindowInfo.current.containerSize
    // Its own effect, keyed on the rule: unfolding mid-play hands the lock back, and folding takes it up again (TOUCH-10).
    val locksOrientation = touchPlayerLocksOrientation(configuration.smallestScreenWidthDp)
    // What the player last asked for, the viewer's toggle included, so folding again takes up that rather than landscape.
    val request = remember { intArrayOf(TOUCH_PLAYER_OPENING_ORIENTATION) }
    val holds = activity?.let { touchPlayerWindowHolds.getOrPut(it) { TouchPlayerWindowHolds() } }
    DisposableEffect(activity, locksOrientation) {
        val hold = holds?.orientation?.takeIf { locksOrientation }
        // Always back to no request, never what's there now. Nothing else in the app asks for a rotation, and what's there can be this
        // player's own lock: Android keeps it across a process death, and the restored player would hand it back as if it came first.
        if (activity != null) hold?.acquire({ ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED }) { activity.requestedOrientation = request[0] }
        onDispose {
            if (activity != null) {
                hold?.release { before ->
                    request[0] = activity.requestedOrientation
                    activity.requestedOrientation = before
                }
            }
        }
    }
    DisposableEffect(activity) {
        val window = activity?.window
        val controller = window?.let { WindowCompat.getInsetsController(it, it.decorView) }
        holds?.bars?.acquire({
            val bars = window?.decorView?.let { ViewCompat.getRootWindowInsets(it) }
            TouchPlayerBars(
                controller?.systemBarsBehavior,
                bars?.isVisible(WindowInsetsCompat.Type.statusBars()) ?: true,
                bars?.isVisible(WindowInsetsCompat.Type.navigationBars()) ?: true
            )
        }) {}
        controller?.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        controller?.hide(WindowInsetsCompat.Type.systemBars())
        // Dialogs and background/foreground transitions can reveal bars on the same activity.
        val focusListener = ViewTreeObserver.OnWindowFocusChangeListener { focused ->
            if (focused) controller?.hide(WindowInsetsCompat.Type.systemBars())
        }
        window?.decorView?.viewTreeObserver?.addOnWindowFocusChangeListener(focusListener)
        onDispose {
            window?.decorView?.viewTreeObserver?.takeIf { it.isAlive }?.removeOnWindowFocusChangeListener(focusListener)
            holds?.bars?.release { before ->
                before.behavior?.let { controller?.systemBarsBehavior = it }
                if (before.status) {
                    controller?.show(
                        WindowInsetsCompat.Type.statusBars()
                    )
                } else {
                    controller?.hide(WindowInsetsCompat.Type.statusBars())
                }
                if (before.navigation) {
                    controller?.show(
                        WindowInsetsCompat.Type.navigationBars()
                    )
                } else {
                    controller?.hide(WindowInsetsCompat.Type.navigationBars())
                }
            }
        }
    }
    LaunchedEffect(
        activity,
        configuration.orientation,
        containerSize,
        configuration.densityDpi
    ) {
        androidx.compose.runtime.withFrameNanos { }
        activity?.window?.let { WindowCompat.getInsetsController(it, it.decorView).hide(WindowInsetsCompat.Type.systemBars()) }
    }
}
