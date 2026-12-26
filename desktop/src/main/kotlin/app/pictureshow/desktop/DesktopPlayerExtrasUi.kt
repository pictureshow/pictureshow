/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.desktop

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.dp
import app.pictureshow.core.*
import app.pictureshow.core.playback.*
import kotlinx.coroutines.delay

/** PLAY-15 Ask: one named Skip button while a marked segment plays. */
@Composable
internal fun SkipSegmentButton(p: DesktopPlaybackState, c: DesktopController, modes: Map<SegmentType, SegmentMode>) {
    val action = desktopSegmentAction(p.extras, (p.positionSeconds * 1000).toLong(), modes)
    if (action !is DesktopSegmentAction.Ask || p.end != null) return
    Button(onClick = c::skipSegment, modifier = Modifier.controlFocus().heightIn(min = 48.dp).probe("skip-segment"), contentPadding = PaddingValues(horizontal = 24.dp)) {
        Text(desktopSkipLabel(action.segment.type), style = MaterialTheme.typography.titleMedium, maxLines = 1)
    }
}

/** PLAY-17/30: the next episode over the credits or the last seconds, with Play now and a way to be rid of it. */
@Composable
internal fun CreditsCard(p: DesktopPlaybackState, c: DesktopController) {
    if (p.extras.nextCard == NextCard.None) return
    val next = p.nextEpisode ?: return
    PlayerPanel(Modifier.probe("credits-card")) {
        // Only the card's coming is read out, not every second.
        Row {
            Text(if (next.type == "Episode") tr("Next episode") else tr("Next title"), Modifier.semantics { liveRegion = LiveRegionMode.Polite }, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            // For translators: seconds until the next episode starts automatically.
            p.extras.creditsSecondsLeft?.let { Text(" · " + tr("Playing in {n} s", "n" to it), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
        Text(nextLine(next), style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Row(Modifier.padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Button(onClick = c::nextEpisode, modifier = Modifier.controlFocus().heightIn(min = 44.dp).probe("credits-play-now")) { Text(tr("Play now")) }
            if (p.extras.nextCard == NextCard.Quiet) QuietButton(tr("Not now"), "credits-not-now", c::putNextAway)
            else QuietButton(tr("Cancel"), "credits-cancel", c::cancelCreditsCountdown)
        }
    }
}

/** PLAY-30: the question in the end card's place. Keep watching takes focus, so Enter answers it. */
@Composable
internal fun StillWatchingCard(end: DesktopEndCard, c: DesktopController) {
    val next = end.next ?: return
    LaunchedEffect(next.id) { withFrameNanos { }; DesktopUiProbe.requestFocus["still-watching-continue"]?.let { runCatching { it.requestFocus() } } }
    PlayerPanel(Modifier.width(440.dp).probe("still-watching")) {
        Text(tr("Are you still watching?"), Modifier.semantics { liveRegion = LiveRegionMode.Assertive }, style = MaterialTheme.typography.titleLarge)
        Text(tr("Next: {title}", "title" to nextLine(next)), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Button(onClick = c::continueWatching, modifier = Modifier.controlFocus().heightIn(min = 44.dp).probe("still-watching-continue")) { Text(tr("Keep watching")) }
            QuietButton(tr("Stop"), "still-watching-stop", c::stopPlayback)
        }
    }
}

/** SUB-DL is offered for server titles of these types (not Live TV). */
internal fun subtitleDownloadOffered(p: DesktopPlaybackState) =
    // Not shown: server item types.
    !p.isLiveChannel && !p.decision.isLive && p.item.type in setOf("Movie", "Episode", "Video", "MusicVideo")

/**
 * PLAY-14: where a click on the seek bar lands: the picture there with its time and chapter. The picture goes away 2 s
 * after the pointer stops, and one that fails to load never takes the time or the seek with it.
 */
@Composable
internal fun SeekPreview(p: DesktopPlaybackState, c: DesktopController, fraction: Float, x: Float, trackWidth: Int) {
    val seconds = fraction * p.durationSeconds
    val words = listOfNotNull(clock(seconds), chapterAt(p.extras.chapters, (seconds * 1000).toLong())?.name?.takeIf(String::isNotBlank)).joinToString(" · ")
    val info = p.extras.trickplay
    val tile = info?.let { trickplayTile(it, (seconds * 1000).toLong()) }
    val sheets = remember(p.item.id, info) { mutableStateMapOf<Int, ImageBitmap?>() }
    var visible by remember { mutableStateOf(true) }
    LaunchedEffect((seconds * 1000).toLong() / (info?.interval ?: 1000).coerceAtLeast(1)) { visible = true; delay(2000); visible = false }
    LaunchedEffect(tile?.sheet) {
        val sheet = tile?.sheet ?: return@LaunchedEffect
        if (sheet !in sheets) sheets[sheet] = c.trickplaySheet(sheet)?.let { bytes ->
            runCatching { org.jetbrains.skia.Image.makeFromEncoded(bytes).toComposeImageBitmap() }.getOrNull()
        }
    }
    val image = tile?.let { sheets[it.sheet] }?.takeIf { visible }
    SeekPreviewFrame(image, info, tile, words, x, trackWidth)
}

/** The preview itself, over the window so nothing around the seek bar can cut it off. */
@Composable
internal fun SeekPreviewFrame(image: ImageBitmap?, info: TrickplayInfo?, tile: TrickplayTile?, words: String, x: Float, trackWidth: Int) {
    val gap = with(androidx.compose.ui.platform.LocalDensity.current) { 6.dp.roundToPx() }
    DesktopHoverOver({ anchor, window, own -> trickplayFramePosition(anchor, window, x, trackWidth, own.width, own.height, gap) }) {
        Column(Modifier.background(SheetColor.copy(alpha = .96f), RoundedCornerShape(10.dp)).padding(4.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            if (image != null && info != null && tile != null) Canvas(Modifier.width(240.dp).aspectRatio(info.width.toFloat() / info.height.coerceAtLeast(1)).clip(RoundedCornerShape(7.dp))
                // For translators: {time} is a position in the video, e.g. "12:34" or "12:34 · Opening".
                .semantics { contentDescription = tr("Preview at {time}", "time" to words) }.probe("trickplay-preview")) {
                drawImage(image, srcOffset = IntOffset(tile.column * info.width, tile.row * info.height), srcSize = IntSize(info.width, info.height), dstSize = IntSize(size.width.toInt(), size.height.toInt()))
            }
            Text(words, Modifier.widthIn(max = 240.dp).padding(horizontal = 10.dp, vertical = 4.dp), color = androidx.compose.ui.graphics.Color.White, style = MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings = "tnum"), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** Window position of the frame: centred on the pointer within the track, [gap] above the track, inside the window. */
internal fun trickplayFramePosition(anchor: IntRect, window: IntSize, x: Float, trackWidth: Int, w: Int, h: Int, gap: Int): IntOffset {
    val left = anchor.left + (x - w / 2f).toInt().coerceIn(0, (trackWidth - w).coerceAtLeast(0))
    return IntOffset(left.coerceIn(0, (window.width - w).coerceAtLeast(0)), (anchor.top - h - gap).coerceAtLeast(0))
}
