/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package app.pictureshow

import android.content.Context
import android.os.Build
import android.view.accessibility.AccessibilityManager
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.media3.common.Player
import androidx.media3.common.util.Util
import androidx.tv.material3.Button
import androidx.tv.material3.ButtonDefaults
import androidx.tv.material3.ButtonScale
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Icon
import androidx.tv.material3.LocalContentColor
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.ProvideTextStyle
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import kotlinx.coroutines.delay

/**
 * How long the controls stay on screen without a key press. Media3's touch-oriented control view hides after five
 * seconds; on TV every button is several D-pad presses away, so the bar stays for ten, and any key restarts the
 * count. Paused playback pins the bar instead (see [ControlsAutoHide]).
 */
internal const val CONTROLS_TIMEOUT_MS = 10_000L

/** The system's "Time to take action" and "Time to read" settings (API 29+) can lengthen the wait, never shorten it. */
private fun recommendedControlsTimeout(context: Context, timeoutMs: Long): Long {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return timeoutMs
    val manager = context.getSystemService(Context.ACCESSIBILITY_SERVICE) as AccessibilityManager
    val controlsAndText = AccessibilityManager.FLAG_CONTENT_CONTROLS or
        AccessibilityManager.FLAG_CONTENT_ICONS or
        AccessibilityManager.FLAG_CONTENT_TEXT
    return manager.getRecommendedTimeoutMillis(timeoutMs.toInt(), controlsAndText).toLong()
}

/** The two playback facts the controls render, refreshed from player events rather than a polling loop. */
internal data class PlayerPlayback(val paused: Boolean, val showPlayButton: Boolean, val buffering: Boolean = false)

/**
 * Follows play/pause, buffering and end-of-stream transitions as they happen, including media keys delivered
 * through the session, which never pass through Compose keys. [onPause] lets the screen show and pin the controls;
 * [onResume] restarts the idle count so they hide again.
 */
@Composable
internal fun rememberPlayerPlayback(
    player: Player?,
    onPause: () -> Unit,
    onResume: () -> Unit,
    revealPause: Boolean = true
): PlayerPlayback {
    val latestPause by rememberUpdatedState(onPause)
    val latestResume by rememberUpdatedState(onResume)
    val latestRevealPause by rememberUpdatedState(revealPause)
    var paused by remember(player) { mutableStateOf(player?.let { !it.playWhenReady } ?: false) }
    var buffering by remember(player) {
        mutableStateOf(
            player == null || player.playbackState == Player.STATE_BUFFERING || player.playbackState == Player.STATE_IDLE
        )
    }
    var showPlayButton by remember(player) { mutableStateOf(player?.let { Util.shouldShowPlayButton(it) } ?: true) }
    DisposableEffect(player) {
        if (player == null) return@DisposableEffect onDispose {}
        val listener = object : Player.Listener {
            override fun onEvents(player: Player, events: Player.Events) {
                val wasPaused = paused
                paused = !player.playWhenReady
                buffering = player.playbackState == Player.STATE_BUFFERING || player.playbackState == Player.STATE_IDLE
                showPlayButton = Util.shouldShowPlayButton(player)
                if (paused && !wasPaused && latestRevealPause) {
                    latestPause()
                } else if (!paused && wasPaused) {
                    latestResume()
                }
            }
        }
        player.addListener(listener)
        // The player may have changed state between composition and attaching the listener without another event.
        paused = !player.playWhenReady
        buffering = player.playbackState == Player.STATE_BUFFERING || player.playbackState == Player.STATE_IDLE
        showPlayButton = Util.shouldShowPlayButton(player)
        if (paused && latestRevealPause) latestPause()
        onDispose { player.removeListener(listener) }
    }
    return PlayerPlayback(paused, showPlayButton, buffering)
}

/** Hides the controls after an idle [timeoutMs] unless pinned (paused playback, an open panel or focused actions). */
@Composable
internal fun ControlsAutoHide(
    visible: Boolean,
    pinned: Boolean,
    interaction: Long,
    timeoutMs: Long = CONTROLS_TIMEOUT_MS,
    onHide: () -> Unit
) {
    val context = LocalContext.current
    LaunchedEffect(visible, pinned, interaction, timeoutMs) {
        if (visible && !pinned) {
            delay(recommendedControlsTimeout(context, timeoutMs))
            onHide()
        }
    }
}

/** Keep player pills inside TalkBack's native outline; remote-only focus retains TV enlargement. */
@Composable
internal fun playerButtonScale() = ButtonDefaults.scale(focusedScale = if (rememberAssistiveServiceInUse()) 1f else 1.1f)

internal fun playbackToggleState(paused: Boolean, showPlayButton: Boolean): String = if (paused) {
    "Paused"
} else if (showPlayButton) {
    "Not playing"
} else {
    "Playing"
}

/** The label names the next action; the state names what playback is doing now. */
@Composable
internal fun PlaybackToggle(
    paused: Boolean,
    showPlayButton: Boolean,
    modifier: Modifier = Modifier,
    ended: Boolean = false,
    enabled: Boolean = true,
    liveStyle: Boolean = false,
    primaryState: String? = null,
    actionLabel: String? = null,
    onClick: () -> Unit
) {
    val current = primaryState ?: playbackToggleState(paused, showPlayButton)
    // The end of the video stops the player, which isn't the viewer pausing. A changed state on the
    // focused button is read aloud, so keep it still until focus moves; a later visit reads the real state.
    // The end sets `ended` in the same main-thread turn that releases the player, so anything the release
    // changes composes after it. A pause composed before the end was a real pause and has already been read.
    val beforeEnd = remember { arrayOf(current) }
    if (!ended) beforeEnd[0] = current
    var focused by remember { mutableStateOf(false) }
    if (!liveStyle) {
        // The anchor of the transport row: larger, no caption (the icon is universal); its words stay in semantics.
        TvChromeButton(
            touchActionIcon(if (showPlayButton) "play" else "pause"),
            actionLabel ?: if (showPlayButton) "Play" else "Pause",
            onClick = onClick,
            modifier = modifier.onFocusChanged { focused = it.isFocused }.semantics {
                stateDescription = if (ended && focused && primaryState == null) beforeEnd[0] else current
            },
            enabled = enabled,
            primary = true,
            caption = false
        )
        return
    }
    PlayerActionButton(
        onClick = onClick,
        enabled = enabled,
        liveStyle = liveStyle,
        fillContentWidth = liveStyle,
        scale = playerButtonScale(),
        icon = if (liveStyle) null else playerActionIcon(if (showPlayButton) "play" else "pause"),
        modifier = modifier.onFocusChanged { focused = it.isFocused }.semantics {
            stateDescription = if (ended && focused && primaryState == null) beforeEnd[0] else current
        }
    ) {
        if (liveStyle) {
            Icon(touchActionIcon(if (showPlayButton) "play" else "pause"), null, Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
        }
        Text(actionLabel ?: if (showPlayButton) "Play" else "Pause", maxLines = 1, softWrap = false)
    }
}

/** Media events reveal controls outside Compose's key path; do not steal an existing control's focus. */
internal fun livePauseRequestsControlFocus(live: Boolean, surfaceFocused: Boolean): Boolean = live && surfaceFocused

/**
 * TV player actions: round icon badge with always-visible word caption below (PLAY-03). Live TV keeps its pill row
 * unchanged via [liveStyle].
 */
@Composable
internal fun PlayerActionButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    liveStyle: Boolean = false,
    fillContentWidth: Boolean = false,
    scale: ButtonScale = playerButtonScale(),
    icon: ImageVector? = null,
    content: @Composable RowScope.() -> Unit
) {
    if (!liveStyle && icon != null) {
        var focused by remember { mutableStateOf(false) }
        val accessible = rememberAssistiveServiceInUse()
        Surface(
            onClick = onClick,
            enabled = enabled,
            modifier = modifier
                .wholePlayerActionPaint()
                .widthIn(min = 56.dp)
                .onFocusChanged { focused = it.isFocused },
            shape = ClickableSurfaceDefaults.shape(shape = RoundedCornerShape(14.dp)),
            colors = ClickableSurfaceDefaults.colors(
                containerColor = Color.Transparent,
                contentColor = Color(0xFFD0D5E2),
                focusedContainerColor = Color.Transparent,
                focusedContentColor = Color.White,
                pressedContainerColor = Color.Transparent,
                pressedContentColor = Color.White,
                disabledContainerColor = Color.Transparent,
                disabledContentColor = Color(0xFF7A8090)
            ),
            scale = ClickableSurfaceDefaults.scale(focusedScale = if (accessible) 1f else 1.08f)
        ) {
            Column(
                modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                val circleBg = when {
                    !enabled -> Color.White.copy(alpha = 0.08f)
                    focused -> Color.White
                    else -> Color.White.copy(alpha = 0.14f)
                }
                val circleBorder = when {
                    !enabled -> Color.White.copy(alpha = 0.10f)
                    focused -> Color.White
                    else -> Color.White.copy(alpha = 0.24f)
                }
                val iconTint = when {
                    !enabled -> Color.White.copy(alpha = 0.35f)
                    focused -> Color(0xFF10131C)
                    else -> Color(0xFFF0F3FA)
                }
                Box(
                    modifier = Modifier
                        .size(48.dp)
                        .background(circleBg, CircleShape)
                        .border(1.dp, circleBorder, CircleShape),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(icon, contentDescription = null, tint = iconTint, modifier = Modifier.size(22.dp))
                }
                val captionColor = when {
                    !enabled -> Color(0xFF7A8090)
                    focused -> Color.White
                    else -> Color(0xFFD0D5E2)
                }
                CompositionLocalProvider(LocalContentColor provides captionColor) {
                    ProvideTextStyle(
                        MaterialTheme.typography.labelMedium.copy(
                            fontWeight = if (focused) FontWeight.SemiBold else FontWeight.Normal
                        )
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.Center,
                            content = content
                        )
                    }
                }
            }
        }
        return
    }
    Button(
        onClick = onClick,
        modifier = modifier.wholePlayerActionPaint().then(if (liveStyle) Modifier.height(48.dp) else Modifier),
        enabled = enabled,
        scale = scale,
        contentPadding = if (liveStyle) PaddingValues(horizontal = 16.dp) else ButtonDefaults.ContentPadding
    ) {
        if (liveStyle) {
            Row(
                Modifier.fillMaxHeight().then(if (fillContentWidth) Modifier.fillMaxWidth() else Modifier),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center,
                content = content
            )
        } else {
            content()
        }
    }
}

/** PLAY-03: remembers the TV action that last had focus and when the controls hid, for [restoresLastAction]. */
internal class PlayerLastAction<T : Any> {
    private var last: T? = null
    private var hiddenAt: Long? = null
    fun focused(action: T) {
        last = action
    }
    fun hidden(nowMs: Long) {
        hiddenAt = nowMs
    }
    fun restorable(nowMs: Long): T? = last.takeIf { app.pictureshow.core.playback.restoresLastAction(hiddenAt, nowMs) }

    /** The action that holds (or last held) focus, e.g. the opener of a sheet a key opened. */
    fun current(): T? = last
}

/** What a Back or Forward button is called: the seconds it really moves (SET-25). */
internal fun skipLabel(forward: Boolean, milliseconds: Long): String =
    "${if (forward) "Forward" else "Back"} ${milliseconds / 1_000} seconds"
