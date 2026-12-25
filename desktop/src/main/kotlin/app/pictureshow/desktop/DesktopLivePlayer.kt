/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.desktop

import app.pictureshow.ui.look.Slider
import app.pictureshow.ui.look.LinearProgressIndicator
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import app.pictureshow.core.playback.*
import app.pictureshow.core.tr
import kotlinx.serialization.json.*

/** Translate measured mpv timestamps into the shared observed-window model. No guide/runtime fallback. */
internal fun desktopLiveWindow(cache: String?, seekable: Boolean): ObservedLiveWindow? = runCatching {
    val state = Json.parseToJsonElement(cache ?: return null).jsonObject
    val ranges = state["seekable-ranges"]?.jsonArray ?: return null
    val range = ranges.mapNotNull { it as? JsonObject }.filter {
        val start = it["start"]?.jsonPrimitive?.doubleOrNull
        val end = it["end"]?.jsonPrimitive?.doubleOrNull
        start != null && end != null && start.isFinite() && end.isFinite() && end > start && start >= 0
    }.maxByOrNull { it["end"]!!.jsonPrimitive.double } ?: return null
    val start = range["start"]?.jsonPrimitive?.doubleOrNull ?: return null
    val end = range["end"]?.jsonPrimitive?.doubleOrNull ?: return null
    if (!start.isFinite() || !end.isFinite() || end <= start || start < 0) return null
    ObservedLiveWindow((start * 1000).toLong(), ((end - start) * 1000).toLong(), ((end - start) * 1000).toLong(), seekable)
}.getOrNull()

internal val DesktopPlaybackState.isLiveChannel: Boolean get() = liveChannel != null || decision.isLive
internal fun DesktopPlaybackState.canTimeShift(): Boolean = liveWindow?.canTimeShift == true && !bufferExpired

@Composable internal fun DesktopLiveTimeline(p: DesktopPlaybackState, c: DesktopController) {
    val w = p.liveWindow
    val position = ((p.positionSeconds * 1000).toLong() - (w?.offsetMs ?: 0)).coerceAtLeast(0)
    val behind = w?.behindLiveMs(position)
    val edge = w?.atLiveEdge(position, p.bufferExpired) == true && !p.paused
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text(when {
                p.bufferExpired -> tr("Buffer expired · Go live to resume")
                w == null || !w.canTimeShift -> tr("Time shift unavailable")
                p.paused -> if (w.atLiveEdge(position, p.bufferExpired)) tr("Paused · At live edge") else tr("Paused") + (behind?.let { " · −${clock(it / 1000.0)}" } ?: "")
                // For translators: {time} is how far behind the live broadcast, e.g. "0:15".
                behind != null && !edge -> tr("−{time} behind live", "time" to clock(behind / 1000.0))
                else -> tr("At live edge")
            }, style = MaterialTheme.typography.bodySmall)
            if (edge || w?.goLivePosition() == null) {
                // For translators: short badge shown on a live TV stream, uppercase like "LIVE".
                val liveBadge = tr("LIVE")
                Text("● $liveBadge", Modifier.semantics { contentDescription = if (edge) tr("Live, at live edge") else tr("Live stream") }, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelLarge)
            } else TextButton(c::goLive, modifier = Modifier.controlFocus().probe("live:go-live")) { Text(if (p.paused && !p.bufferExpired) tr("Resume live") else tr("Go live")) }
        }
        if (p.canTimeShift() && w != null) Slider(
            value = position.toFloat().coerceIn(0f, w.defaultPositionMs.toFloat()),
            onValueChange = { c.seek((w.offsetMs + it.toLong()) / 1000.0) },
            valueRange = 0f..w.defaultPositionMs.toFloat().coerceAtLeast(1f), modifier = Modifier.fillMaxWidth().controlFocus().probe("live:seek").semantics { contentDescription = tr("Position in live buffer") })
        else LinearProgressIndicator(progress = { if (edge) 1f else 0f }, modifier = Modifier.fillMaxWidth().height(3.dp).semantics { contentDescription = tr("Live stream has no verified seekable buffer") })
    }
}
