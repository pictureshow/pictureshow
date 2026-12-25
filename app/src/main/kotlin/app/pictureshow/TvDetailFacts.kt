/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import app.pictureshow.core.DetailMediaFacts
import app.pictureshow.core.MediaItem
import app.pictureshow.core.tr
import app.pictureshow.ui.DarkLook
import app.pictureshow.ui.TvLook

private val FactChipShape = RoundedCornerShape(TvLook.pictureRadius)
private val FactChipFill = DarkLook.quietButton
private val FactChipBorder = DarkLook.track
private val FactChipText = DarkLook.text

/**
 * CAT-05a on TV: the file's facts as one row of quiet chips in About. Format badges (1080p, HEVC, SDR,
 * Atmos) keep their width; the audio and subtitle chips share what is left ([factsTrackWidths]) and end in an ellipsis
 * rather than wrap, so the header's height never depends on a track title. One node for a reader, read in the same order.
 */
@Composable
internal fun DetailFactsRow(facts: DetailMediaFacts, modifier: Modifier = Modifier) {
    if (facts.isEmpty) return
    val spoken = app.pictureshow.core.detailMediaFactsSpoken(facts)
    val tracks = listOfNotNull(facts.audio, facts.subtitle).size
    Layout(
        content = {
            facts.badges.forEach { FactChip(it, bold = true) }
            facts.audio?.let { FactChip(it.text, icon = playerActionIcon("audio"), tag = "detail:facts-audio") }
            facts.subtitle?.let {
                FactChip(
                    if (it.off) tr("Subtitles off") else it.text,
                    icon = tvIcon("captions"),
                    tag = "detail:facts-subtitle"
                )
            }
        },
        modifier = modifier.fillMaxWidth().testTag("detail:facts").clearAndSetSemantics { contentDescription = spoken }
    ) { measurables, constraints ->
        val gap = 8.dp.roundToPx()
        val loose = constraints.copy(minWidth = 0, minHeight = 0)
        val badgeCount = measurables.size - tracks
        val badges = measurables.take(badgeCount).map { it.measure(loose) }
        val room = constraints.maxWidth - badges.sumOf { it.width } - gap * (measurables.size - 1).coerceAtLeast(0)
        val trackMeasurables = measurables.drop(badgeCount)
        val wants = trackMeasurables.map { it.maxIntrinsicWidth(loose.maxHeight) }
        val (first, second) = factsTrackWidths(wants.getOrElse(0) { 0 }, wants.getOrElse(1) { 0 }, room)
        val trackPlaceables = trackMeasurables.mapIndexed { i, it ->
            it.measure(loose.copy(maxWidth = (if (i == 0) first else second).coerceAtLeast(0)))
        }
        val placeables = badges + trackPlaceables
        val height = placeables.maxOfOrNull { it.height } ?: 0
        layout(constraints.maxWidth, height) {
            var x = 0
            placeables.forEach {
                it.placeRelative(x, (height - it.height) / 2)
                x += it.width + gap
            }
        }
    }
}

/**
 * CAT-05a: the widths of the audio and subtitle chips in [room]. Both keep their own width when they fit together;
 * otherwise the shorter keeps its own up to half and the longer takes the rest, so a short "Off (+3)" never caps the audio
 * chip at half the row (review of Round 4, finding 12). A missing chip wants 0.
 */
internal fun factsTrackWidths(first: Int, second: Int, room: Int): Pair<Int, Int> {
    val space = room.coerceAtLeast(0)
    if (first + second <= space) return first to second
    val half = space / 2
    return when {
        first <= half -> first to space - first
        second <= half -> space - second to second
        else -> half to space - half
    }
}

@Composable
private fun FactChip(text: String, bold: Boolean = false, icon: ImageVector? = null, tag: String? = null) {
    Row(
        modifier = Modifier
            .then(if (tag != null) Modifier.testTag(tag) else Modifier)
            .clip(FactChipShape)
            .background(FactChipFill)
            .border(1.dp, FactChipBorder, FactChipShape)
            .padding(horizontal = 8.dp, vertical = 3.dp),
        horizontalArrangement = Arrangement.spacedBy(5.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        icon?.let { Icon(it, contentDescription = null, tint = FactChipText, modifier = Modifier.size(14.dp)) }
        Text(
            text,
            style = MaterialTheme.typography.labelMedium,
            color = FactChipText,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

/**
 * The foot of a title page: what the top has no room for. The tagline, who made it, its genres, when it would end if it
 * started now, and the file. There is nothing to press; it takes the remote so the page can be read to its end.
 */
@Composable
internal fun DetailAbout(item: MediaItem, facts: DetailMediaFacts, endsAt: Long?, modifier: Modifier = Modifier) {
    var focused by remember { mutableStateOf(false) }
    Column(
        modifier.fillMaxWidth().onFocusChanged { focused = it.isFocused }.focusable()
            .drawBehind {
                if (!focused) return@drawBehind
                val out = 12.dp.toPx()
                val corner = CornerRadius(TvLook.panelRadius.toPx())
                val room = Size(size.width + out * 2, size.height + out * 2)
                drawRoundRect(DarkLook.quietButton, Offset(-out, -out), room, corner)
                drawRoundRect(DarkLook.focus, Offset(-out, -out), room, corner, Stroke(TvLook.focusRingWidth.toPx()))
            }
            .semantics(mergeDescendants = true) {}.testTag("detail:about"),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        // For translators: a heading over facts about this film: its writers, genres and file.
        Text(
            tr("About"),
            style = MaterialTheme.typography.headlineSmall,
            modifier = Modifier.padding(bottom = 4.dp).semantics { heading() }
        )
        app.pictureshow.core.detailTagline(item)?.let {
            Text(it, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.widthIn(max = 600.dp).testTag("detail:tagline"))
        }
        val quiet = MaterialTheme.typography.bodyMedium
        app.pictureshow.core.detailCreditsChoices(item.people).firstOrNull()?.let {
            Text(
                it,
                style = quiet,
                color = DarkLook.second,
                maxLines = 2,
                modifier = Modifier.widthIn(max = 600.dp).testTag("detail:credits")
            )
        }
        item.genres.takeIf { it.isNotEmpty() }?.let {
            Text(
                it.joinToString(" · "),
                style = quiet,
                color = DarkLook.second,
                maxLines = 2,
                modifier = Modifier.widthIn(max = 600.dp).testTag("detail:genres")
            )
        }
        endsAt?.let { Text(endsAtLabel(it), style = quiet, color = DarkLook.second, modifier = Modifier.testTag("detail:ends-at")) }
        DetailFactsRow(facts, Modifier.padding(top = 4.dp))
    }
}
