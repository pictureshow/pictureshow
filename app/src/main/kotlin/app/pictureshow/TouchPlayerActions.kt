/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.pictureshow.core.tr
import app.pictureshow.ui.DarkLook
import app.pictureshow.ui.PlayerLook
import app.pictureshow.ui.look.OutlinedButton
import app.pictureshow.ui.look.Slider

internal fun touchLiveSliderAvailable(window: app.pictureshow.core.playback.ObservedLiveWindow?, expired: Boolean): Boolean =
    window != null && window.canTimeShift && !expired

internal const val LIVE_SEEK_DISABLED_ALPHA = .38f
internal const val LIVE_SEEK_SCRIM_ALPHA = .4f

@Composable
internal fun touchPlayerToggleColors(live: Boolean): androidx.compose.material3.IconButtonColors = if (live) {
    IconButtonDefaults.filledIconButtonColors(
        containerColor = PlayerLook.shade.copy(alpha = LIVE_SEEK_SCRIM_ALPHA),
        contentColor = DarkLook.text,
        disabledContainerColor = PlayerLook.shade.copy(alpha = LIVE_SEEK_SCRIM_ALPHA),
        disabledContentColor = DarkLook.text.copy(alpha = LIVE_SEEK_DISABLED_ALPHA)
    )
} else {
    IconButtonDefaults.filledIconButtonColors()
}

@Composable
internal fun PlayerIconButton(
    icon: String,
    label: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    state: String? = null,
    liveSeek: Boolean = false,
    videoSeekBacking: Boolean = false,
    size: Dp = 48.dp,
    iconSize: Dp = 24.dp,
    /** What a Back or Forward mark says inside its ring. */
    seconds: Int = 10,
    onClick: () -> Unit
) {
    IconButton(
        onClick,
        modifier.size(size)
            .then(
                if (liveSeek || videoSeekBacking) {
                    Modifier.background(PlayerLook.shade.copy(alpha = LIVE_SEEK_SCRIM_ALPHA), CircleShape)
                } else {
                    Modifier
                }
            )
            .semantics {
                contentDescription = label
                state?.let { stateDescription = it }
            },
        enabled = enabled,
        colors = if (liveSeek || videoSeekBacking) {
            IconButtonDefaults.iconButtonColors(
                contentColor = DarkLook.text,
                disabledContentColor = DarkLook.text.copy(alpha = LIVE_SEEK_DISABLED_ALPHA)
            )
        } else {
            IconButtonDefaults.iconButtonColors()
        }
    ) {
        if ((liveSeek || videoSeekBacking) && icon in setOf("back10", "forward10")) {
            LiveSeekMark(icon == "forward10", seconds, liveSeek, size / 48.dp)
        } else {
            Icon(playerActionIcon(icon), null, Modifier.size(iconSize))
        }
    }
}

/** The live action/status has one reserved slot beside the measured position range. */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
internal fun TouchLivePlayerTimeline(host: PlaybackHostState, ui: TouchControlsState, paused: Boolean) {
    val window = host.liveWindow
    val position = ui.scrubMs ?: host.position
    val readout = liveTimelineReadout(window, position, paused, host.liveBufferExpired, host.liveCanTimeShift)
    val atEdge = window?.atLiveEdge(position, host.liveBufferExpired) == true
    val announced = key(window?.canTimeShift, window?.goLivePosition() != null) {
        rememberAnnouncedPosition(
            paused = paused,
            seekRequest = ui.scrubMs ?: host.seekPreview ?: host.state.seekTargetMs,
            // A growing live window is a decoder tick, not a deliberate seek or a reason to speak again.
            durationMs = 0,
            ended = false,
            positionMs = host.position
        )
    }
    val spoken = remember(paused, announced, host.liveBufferExpired, host.liveCanTimeShift, window?.goLivePosition() != null) {
        liveTimelineLabel(paused, host.liveCanTimeShift, host.liveBufferExpired, window?.behindLiveMs(announced))
    }
    CurrentPositionAccessibility(setOf("touch:scrubber", "touch:live-status")) {
        liveTimelineLabel(
            paused,
            host.liveCanTimeShift,
            host.liveBufferExpired,
            host.liveWindow?.behindLiveMs(ui.scrubMs ?: host.position)
        )
    }
    val accent = MaterialTheme.colorScheme.tertiary
    Column(Modifier.semantics { testTagsAsResourceId = true }, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row(
            Modifier.fillMaxWidth().testTag("touch:live-position"),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            if (window != null && touchLiveSliderAvailable(window, host.liveBufferExpired)) {
                Slider(
                    value = liveBufferSliderPosition(window, position, host.liveBufferExpired),
                    valueRange = 0f..liveBufferScrubEnd(window).toFloat(),
                    enabled = window.canTimeShift && !host.liveBufferExpired,
                    onValueChange = {
                        ui.scrubMs = it.toLong()
                        ui.interact()
                    },
                    onValueChangeFinished = {
                        ui.scrubMs?.let(host::seekTo)
                        ui.scrubMs = null
                    },
                    track = { LivePlayerTrack(window, position, accent, expired = host.liveBufferExpired) },
                    modifier = Modifier.weight(1f).testTag("touch:scrubber").semantics {
                        contentDescription = tr("Live playback position")
                        stateDescription = spoken
                    }
                )
            } else {
                LivePlayerTrack(window, position, accent, Modifier.weight(1f), expired = host.liveBufferExpired)
            }
            Box(Modifier.width(liveControlWidth()).heightIn(min = 48.dp).testTag("touch:live-slot"), contentAlignment = Alignment.Center) {
                if (atEdge && !paused) {
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("touch:go-live")
                            .semantics(mergeDescendants = true) { contentDescription = tr("Live") },
                        horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.End),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Canvas(Modifier.size(6.dp).clearAndSetSemantics {}) { drawCircle(DarkLook.error) }
                        Text(tr("Live"), color = DarkLook.text, modifier = Modifier.clearAndSetSemantics {})
                    }
                } else {
                    OutlinedButton(
                        onClick = {
                            host.goLive()
                            ui.interact()
                        },
                        enabled = window?.goLivePosition() != null,
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("touch:go-live")
                    ) { Text(tr("Go live")) }
                }
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(
                readout.status,
                color = DarkLook.second,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.testTag("touch:live-status").clearAndSetSemantics {
                    contentDescription = tr("Live playback status")
                    stateDescription = spoken
                }
            )
            Text(
                readout.clock,
                color = DarkLook.text,
                style = MaterialTheme.typography.labelMedium,
                modifier = Modifier.testTag("touch:behind-live").clearAndSetSemantics {}
            )
        }
    }
}
