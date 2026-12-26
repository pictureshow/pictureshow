/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.*
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import app.pictureshow.core.*
import app.pictureshow.touchActionIcon
import app.pictureshow.ui.*

/** PLAY-67: what this title's button in the player's bar opens; null when there is nothing beside it to go to. */
internal fun DesktopController.stripOf(p: DesktopPlaybackState): PlayerStrip? = if (p.isLiveChannel || p.end != null) null else
    playerStrip(p.item, p.extras.chapters, alone = p.decision.localFile() == null && together?.sync?.participating != true, inList = catalogSession.queueName != null && catalogSession.queue.size > 1)

internal fun DesktopController.stripName(strip: PlayerStrip): String = when (strip) {
    PlayerStrip.Episodes -> tr("Episodes")
    // For translators: the parts a film is divided into.
    PlayerStrip.Chapters -> tr("Chapters")
    PlayerStrip.Titles -> catalogSession.queueName?.takeIf(String::isNotBlank) ?: tr("In this list")
}

/**
 * The season, the list or the chapters over the foot of the running picture, on the one playing. A click plays another from
 * where the viewer left it; the one playing, Escape and a click on the picture close it.
 */
@Composable
internal fun DesktopPlayerStrip(strip: PlayerStrip, p: DesktopPlaybackState, account: Account, c: DesktopController, page: Dp, modifier: Modifier, onClose: () -> Unit) {
    val ground = Color(0xFF090A0E)
    val width = (page * .16f).coerceIn(184.dp, 300.dp)
    Column(modifier.fillMaxWidth().background(Brush.verticalGradient(0f to Color.Transparent, .2f to ground.copy(alpha = .82f), 1f to ground.copy(alpha = .96f))).padding(top = 52.dp, bottom = 22.dp).probe("player-strip")) {
        var heading by remember { mutableStateOf(c.stripName(strip)) }
        var failed by remember { mutableStateOf(false) }
        Row(Modifier.fillMaxWidth().padding(start = LocalPageInset.current, end = LocalPageInset.current - 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(heading, Modifier.weight(1f).semantics { heading() }, style = MaterialTheme.typography.titleLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            DesktopTooltip(tr("Close"), above = true) { IconButton(onClose, Modifier.controlFocus(CircleShape).size(40.dp).probe("strip-close")) { Icon(touchActionIcon("close"), tr("Close"), Modifier.size(22.dp)) } }
        }
        if (failed) Text(tr("Couldn't load the other episodes."), Modifier.padding(horizontal = LocalPageInset.current, vertical = 4.dp), style = MaterialTheme.typography.bodyMedium, color = Color.White.copy(alpha = .76f))
        when (strip) {
            PlayerStrip.Episodes -> {
                // The one playing is there at once; the rest of its season takes its place around it.
                var episodes by remember(p.item.id) { mutableStateOf(listOf(p.item)) }
                LaunchedEffect(p.item.id) {
                    heading = when (val season = p.item.parentIndexNumber) { null -> tr("Episodes"); 0 -> tr("Specials"); else -> tr("Season {n}", "n" to season) }
                    when (val answer = c.client.episodes(account, p.item.seriesId.orEmpty(), p.item.seasonId.orEmpty())) {
                        is ClientResult.Success -> answer.value.items.filter { !it.isMissing }.takeIf { all -> all.any { it.id == p.item.id } }?.let { episodes = it }
                        is ClientResult.Failure -> failed = true
                    }
                }
                StripRow(episodes, episodes.indexOfFirst { it.id == p.item.id }) { i, episode, now ->
                    val line = listOfNotNull(tr("Playing now").takeIf { now }, episodeCode(episode), runtimeLabel(episode.runTimeTicks).takeIf { !now && it.isNotBlank() }).joinToString(" · ")
                    DesktopCard(episode, account, true, { if (now) onClose() else c.playBeside(episode) }, Modifier.width(width).catalogLaneItem("$i").probe("strip:$i"), announcement = "${episodeTitle(episode)}, $line", tag = "strip:$i", subtitle = line)
                }
            }
            PlayerStrip.Titles -> {
                val queue = c.catalogSession.queue
                StripRow(queue, c.catalogSession.queueAt) { i, title, now ->
                    val line = if (now) tr("Playing now") else if (title.type == "Episode") listOfNotNull(title.seriesName?.takeIf(String::isNotBlank), episodeCode(title)).joinToString(" · ")
                        else listOfNotNull(title.productionYear?.toString(), runtimeLabel(title.runTimeTicks).takeIf(String::isNotBlank)).joinToString(" · ")
                    DesktopCard(title, account, true, { if (now) onClose() else c.playBeside(title, i) }, Modifier.width(width).catalogLaneItem("$i").probe("strip:$i"), announcement = "${episodeTitle(title)}, $line", tag = "strip:$i", subtitle = line)
                }
            }
            PlayerStrip.Chapters -> {
                val chapters = remember(p.extras.chapters) { chapterCards(p.extras.chapters) }
                StripRow(chapters, chapters.indexOfLast { it.startTicks / 10_000_000.0 <= p.positionSeconds }) { i, chapter, now ->
                    val line = if (now) tr("Playing now") + " · ${chapter.start}" else chapter.start
                    DesktopTile({ c.seekChapter(i); onClose() }, "${chapter.name}, $line", "strip:$i", RoundedCornerShape(8.dp), 16f / 9f, Modifier.width(width).catalogLaneItem("$i").probe("strip:$i"), art = {
                        Box(Modifier.matchParentSize().background(Color.White.copy(alpha = .09f)), contentAlignment = Alignment.Center) { Text(chapter.start, Modifier.clearAndSetSemantics {}, style = MaterialTheme.typography.titleMedium, color = Color.White.copy(alpha = .6f)) }
                        p.extras.chapters.getOrNull(i)?.imageTag?.let { coil3.compose.AsyncImage(chapterImageUrl(account.server, p.item.id, chapter.index, it), null, Modifier.matchParentSize(), contentScale = ContentScale.Crop) }
                    }) {
                        Text(chapter.name, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(line, style = MaterialTheme.typography.bodySmall, color = Color.White.copy(alpha = .76f), maxLines = 1)
                    }
                }
            }
        }
    }
}

/** Opens on [current], with the one before it in view: there is more to the left. */
@Composable
private fun <T> StripRow(items: List<T>, current: Int, card: @Composable (Int, T, Boolean) -> Unit) {
    val list = rememberLazyListState((current - 1).coerceAtLeast(0))
    LaunchedEffect(items.size) {
        list.scrollToItem((current - 1).coerceAtLeast(0))
        if (DesktopInputMode.keyboard) { withFrameNanos { }; withFrameNanos { }; runCatching { DesktopUiProbe.requestFocus["strip:${current.coerceAtLeast(0)}"]?.requestFocus() } }
    }
    // A right click here is only a click: the card menu belongs to browsing.
    CompositionLocalProvider(LocalCardMenus provides null) { CatalogTabScope { CatalogLane("player-strip", "${current.coerceAtLeast(0)}") { DesktopLane(state = list) { itemsIndexed(items) { i, item -> card(i, item, i == current) } } } } }
}
