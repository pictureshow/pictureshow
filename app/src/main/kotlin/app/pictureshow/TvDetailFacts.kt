/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import app.pictureshow.core.DetailMediaFacts

private val FactChipShape = RoundedCornerShape(6.dp)
private val FactChipFill = Color(0x2EFFFFFF)
private val FactChipBorder = Color(0x40FFFFFF)
private val FactChipText = Color(0xFFE8EBF2)

/**
 * CAT-05a on TV: the file's facts as one row of quiet chips under the metadata line. Format badges (1080p, HEVC, SDR,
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
                    if (it.label ==
                        "Off"
                    ) {
                        "Subtitles off"
                    } else {
                        it.text
                    },
                    icon = tvIcon("captions"),
                    tag = "detail:facts-subtitle"
                )
            }
        },
        modifier = modifier.fillMaxWidth(.72f).testTag("detail:facts").clearAndSetSemantics { contentDescription = spoken }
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

/**
 * The facts row's height with nothing in it, for an episode whose file facts are still being read: the row arriving
 * would otherwise push the overview and the actions down under the viewer's eyes.
 */
@Composable
internal fun DetailFactsRowSpace() {
    Box(Modifier.alpha(0f).clearAndSetSemantics {}.testTag("detail:facts-space")) { FactChip("HD", bold = true) }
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
            style = MaterialTheme.typography.labelMedium.copy(fontWeight = if (bold) FontWeight.SemiBold else FontWeight.Medium),
            color = FactChipText,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

/**
 * CAT-05b: the Resume pill's progress, the cards' 4 dp rounded bar along the bottom of the pill. [fraction] in 0..1.
 * Drawn inside the pill's rounded ends so it reads as part of the button. Dark, not the cards' light accent: the Resume
 * pill is light whether focused or not, and the accent would vanish on it.
 */
@Composable
internal fun PillProgress(fraction: Float, inset: Dp, modifier: Modifier = Modifier) {
    Box(
        modifier
            .padding(horizontal = inset)
            .fillMaxWidth()
            .height(4.dp)
            .clip(RoundedCornerShape(50))
            .background(Color(0x33101420))
            .testTag("detail:play-progress")
    ) {
        Box(
            Modifier.fillMaxWidth(fraction.coerceIn(0f, 1f)).fillMaxHeight().background(Color(0xFF10131C))
        )
    }
}
