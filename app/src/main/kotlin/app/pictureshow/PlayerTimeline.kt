/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.semantics.traversalIndex
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import app.pictureshow.core.Chapter
import app.pictureshow.core.displayRuntimeMillis
import app.pictureshow.core.playback.ObservedLiveWindow
import app.pictureshow.core.tr
import app.pictureshow.ui.DarkLook
import app.pictureshow.ui.TvLook
import app.pictureshow.ui.look.PanelShape
import app.pictureshow.ui.look.drawSeekBar

/** Only deliberate interactions update the spoken position, so a focused timeline never chatters on every tick. */
@Composable
internal fun PlayerTimeline(
    positionMs: Long,
    announcedPositionMs: Long,
    durationMs: Long,
    modifier: Modifier = Modifier,
    paused: Boolean = false,
    ended: Boolean = false,
    arrowsSeek: Boolean = false,
    seeking: Boolean = false,
    chapters: List<Chapter> = emptyList(),
    live: Boolean = false,
    liveCanTimeShift: Boolean = false,
    liveExpired: Boolean = false,
    liveEdgeAvailable: Boolean = false,
    liveWindow: ObservedLiveWindow? = null,
    /** The remote's seek bar: its focus and keys, and whether it has focus now. Null leaves the bar a picture. */
    bar: Modifier? = null,
    barFocused: Boolean = false,
    onGoLive: () -> Unit = {},
    /** The clocks under the bar; music sets them larger, for a player read from across the room. */
    timeStyle: androidx.compose.ui.text.TextStyle = MaterialTheme.typography.bodyMedium,
    /** What stands over the bar's right end, with the position over its left; null keeps the clocks under it. */
    over: String? = null,
    onOpenSeek: () -> Unit = {}
) {
    if (live) {
        val readout = liveTimelineReadout(liveWindow, positionMs, paused, liveExpired, liveCanTimeShift)
        val spoken = remember(paused, announcedPositionMs, liveExpired, liveCanTimeShift, liveWindow?.goLivePosition() != null) {
            liveTimelineLabel(paused, liveCanTimeShift, liveExpired, liveWindow?.behindLiveMs(announcedPositionMs))
        }
        CurrentPositionAccessibility(setOf("player:position")) {
            liveTimelineLabel(paused, liveCanTimeShift, liveExpired, liveWindow?.behindLiveMs(positionMs))
        }
        Column(modifier.fillMaxWidth().semantics { testTagsAsResourceId = true }, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                val endpoints = liveBufferEndpointLabels(liveWindow, positionMs, liveExpired)
                Text(endpoints.first, style = androidx.tv.material3.MaterialTheme.typography.labelMedium)
                if (endpoints.second.isNotEmpty()) {
                    Text(
                        endpoints.second,
                        style = androidx.tv.material3.MaterialTheme.typography.labelMedium
                    )
                }
            }
            LivePlayerTrack(liveWindow, positionMs, DarkLook.amber, expired = liveExpired)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(
                    liveTimelineVisualStatus(readout, liveWindow?.behindLiveMs(positionMs)),
                    modifier = Modifier.clearAndSetSemantics {}
                )
                Box(
                    modifier = Modifier.widthIn(min = 48.dp).testTag("player:position")
                        .clickable(
                            enabled = liveCanTimeShift && !liveExpired,
                            onClickLabel = tr("Seek in live buffer"),
                            onClick = onOpenSeek
                        )
                        .semantics {
                            contentDescription = tr("Live playback position")
                            stateDescription = spoken
                        },
                    contentAlignment = Alignment.CenterEnd
                ) { Text(readout.clock, modifier = Modifier.clearAndSetSemantics {}) }
            }
        }
        return
    }
    CurrentPositionAccessibility(setOf("player:position")) {
        spokenPlaybackPosition(if (ended) completedPlaybackPosition(positionMs, durationMs) else positionMs, durationMs)
    }
    val accessibleControls = rememberAssistiveServiceInUse()
    val timelinePosition = if (ended) completedPlaybackPosition(positionMs, durationMs) else playbackEndPosition(positionMs, durationMs)
    var spokenPosition by remember(announcedPositionMs, ended) { mutableLongStateOf(if (ended) timelinePosition else announcedPositionMs) }
    val spokenTimelinePosition = playbackEndPosition(spokenPosition, durationMs)
    val total = displayRuntimeMillis(durationMs)
    val fraction = if (total != null) (timelinePosition.toFloat() / total).coerceIn(0f, 1f) else 0f
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    Column(modifier.fillMaxWidth().semantics { testTagsAsResourceId = true }, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        // A screen reader uses the position control below instead, so only a plain remote lands on the bar.
        val track = if (bar != null && !accessibleControls) {
            Modifier.semantics { contentDescription = tr("Seek bar") }.testTag("player:seek-bar").then(bar).focusable()
        } else {
            Modifier.clearAndSetSemantics {}
        }
        val times: @Composable () -> Unit = {
            TimelineClocks(timelinePosition, total, ended, timeStyle, over) {
                Box(
                    Modifier.testTag("player:position").focusProperties { canFocus = accessibleControls }
                        .onFocusChanged { if (it.isFocused) spokenPosition = timelinePosition }
                        .clickable(onClickLabel = tr("Seek"), onClick = onOpenSeek).semantics {
                            role = Role.Button
                            // Late screen-reader recovery after Done encounters the position before the title.
                            traversalIndex = -1f
                            contentDescription = tr("Playback position")
                            onClick(label = tr("Seek")) {
                                onOpenSeek()
                                true
                            }
                            stateDescription =
                                if (total !=
                                    null
                                ) {
                                    positionOf(playerTime(spokenTimelinePosition), playerTime(total))
                                } else {
                                    playerTime(spokenTimelinePosition)
                                }
                        }
                ) {
                    Text(
                        playerTime(timelinePosition),
                        style = timeStyle,
                        color = if (over == null) DarkLook.second else DarkLook.text,
                        modifier = Modifier.clearAndSetSemantics {}
                    )
                }
            }
        }
        if (over != null) times()
        Canvas(Modifier.fillMaxWidth().height(20.dp).then(track)) {
            drawSeekBar(
                played = fraction,
                marks = if (total == null || total <= 0L) emptyList() else chapters.map { it.startMs.toFloat() / total },
                thickness = if (barFocused || seeking) TvLook.seekBarActive else TvLook.seekBar,
                knob = TvLook.seekKnob,
                gap = TvLook.chapterGap,
                least = TvLook.chapterMinimum,
                lit = barFocused,
                rtl = rtl,
                knobShown = total != null && total > 0L
            )
        }
        if (over == null) times()
    }
}

/** The position, its button for a screen reader included ([position]), and at the other end [over] or what is left. */
@Composable
private fun TimelineClocks(
    at: Long,
    total: Long?,
    ended: Boolean,
    style: androidx.compose.ui.text.TextStyle,
    over: String?,
    position: @Composable () -> Unit
) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        // The clock's compact bounds align with the controls below; a full-width bar target is
        // skipped by TV TalkBack's directional distance scoring.
        position()
        Spacer(Modifier.weight(1f))
        val end = over ?: total?.takeUnless { ended }?.let { "-${playerTime((it - at).coerceAtLeast(0L))}" }
        if (end != null) {
            Text(
                end,
                style = style,
                color = if (over == null) DarkLook.second else DarkLook.text,
                modifier = Modifier.testTag("player:ends-at").clearAndSetSemantics {}
            )
        }
    }
}

/**
 * What the position control says until the viewer acts again: captured on pause or resume, and once per seek.
 * The caller composes this only while the controls are up, so hiding them forgets it and opening captures anew.
 * A seek's preview expiring or the player finishing the seek is not news, and a changed state description on
 * the focused control is read aloud, so neither captures a new position.
 *
 * [seekRequest] is the newest target the viewer asked for, or null with none in flight. A new value is a new seek,
 * and so is the same value after none, such as Left at the start a second time.
 */
@Composable
internal fun rememberAnnouncedPosition(paused: Boolean, seekRequest: Long?, durationMs: Long, ended: Boolean, positionMs: Long): Long {
    val seeks = remember { SeekCount() }
    if (seekRequest != seeks.request) {
        if (seekRequest != null) seeks.count++
        seeks.request = seekRequest
    }
    return remember(paused, seeks.count, durationMs, ended) { seekRequest ?: positionMs }
}

private class SeekCount {
    var request: Long? = null
    var count = 0
}

/** Status labels may appear over the last decoded frame while an output is replaced. */
@Composable
internal fun PlaybackStatus(label: String, modifier: Modifier = Modifier) {
    Text(label, modifier = modifier.background(DarkLook.panel, PanelShape).padding(16.dp))
}

internal fun liveTimelineLabel(paused: Boolean, canTimeShift: Boolean, expired: Boolean, behindMs: Long? = null): String = when {
    expired -> tr("Paused · Buffer expired. Go live to resume.")
    !canTimeShift -> tr("Live · Time shift unavailable")
    behindMs == null -> tr("Live position unavailable")
    paused && behindMs != null && behindMs > 2_000 -> tr("Paused") + " · " + liveBehindDescription(behindMs)
    paused -> tr("Paused · At live edge")
    behindMs != null && behindMs > 2_000 -> liveBehindDescription(behindMs)
    else -> tr("Live")
}

/** Keep the compact negative clock, with explicit units nearby to distinguish seconds from programme minutes. */
internal fun liveTimelineVisualStatus(readout: LiveTimelineReadout, behindMs: Long?): String =
    if (readout.clock.isNotEmpty() && behindMs != null) {
        listOf(readout.status, liveBehindDescription(behindMs)).filter(String::isNotBlank).joinToString(" · ")
    } else {
        readout.status
    }

/** Endpoint words never claim an available live target when the decoder cannot establish it. */
internal fun liveBufferEndpointLabels(window: ObservedLiveWindow?, positionMs: Long, expired: Boolean): Pair<String, String> = when {
    expired -> tr("Buffer expired") to ""
    window?.canTimeShift != true -> tr("Time shift unavailable") to ""
    liveTrackPositionFraction(window, positionMs, expired) != null -> tr("Available buffer · start") to tr("Live edge")
    else -> tr("Measured buffer") to tr("Live edge unavailable")
}
