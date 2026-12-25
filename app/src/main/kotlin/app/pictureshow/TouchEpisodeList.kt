/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.pictureshow.core.Account
import app.pictureshow.core.MediaItem
import app.pictureshow.core.counted
import app.pictureshow.core.detailPlayLabel
import app.pictureshow.core.episodeMarker
import app.pictureshow.core.episodeNumber
import app.pictureshow.core.missingItemLabel
import app.pictureshow.core.nextCardOverview
import app.pictureshow.core.numberedEpisodeTitle
import app.pictureshow.core.runtimeLabel
import app.pictureshow.core.tr
import app.pictureshow.core.trn
import app.pictureshow.ui.CatalogResumeBar
import app.pictureshow.ui.CatalogWatchedBadge
import app.pictureshow.ui.look.OutlinedButton

/** Two columns from here: a tablet held sideways, where one row per episode would leave half the page empty. */
internal val TOUCH_EPISODES_TWO_ACROSS = 840.dp

/** A season this long or shorter is listed whole. */
private const val WHOLE_SEASON = 30

/** Of a longer season: this many from just before the episode to watch, with the rest a tap away. */
private const val SEASON_WINDOW = 20

/**
 * The part of a season of [size] episodes the page opens with: all of a short one, or a window that starts just before
 * the episode at [focus], the one Play starts. A long season otherwise opens on episodes watched years ago, and a saved
 * channel's season of thousands would put everything under it out of reach.
 */
internal fun touchEpisodeWindow(size: Int, focus: Int): IntRange {
    if (size <= WHOLE_SEASON) return 0 until size
    val start = (focus - 2).coerceIn(0, size - SEASON_WINDOW)
    return start until start + SEASON_WINDOW
}

/** What the page's episode list shows: the season's own rows, or the last season's held still while another loads. */
internal class TouchEpisodes(
    val episodes: List<MediaItem>,
    val window: IntRange,
    val loading: Boolean,
    val showEarlier: () -> Unit,
    val showLater: () -> Unit
)

/** The season last shown and where its list opened, so neither another season loading nor a watched episode moves the list. */
private class HeldSeason {
    var id: String? = null
    var episodes = emptyList<MediaItem>()
    var opened = IntRange.EMPTY
}

@Composable
internal fun rememberTouchEpisodes(state: CatalogDetailState): TouchEpisodes {
    val held = remember { HeldSeason() }
    if (state.episodes.isNotEmpty()) {
        if (held.id != state.selectedSeasonId || held.episodes.size != state.episodes.size) {
            held.opened = touchEpisodeWindow(state.episodes.size, touchEpisodeToWatch(state))
        }
        held.id = state.selectedSeasonId
        held.episodes = state.episodes
    }
    // Another season starts empty while it loads: the rows already here stay, dimmed, so the page under them holds still.
    val loading = state.episodes.isEmpty() && state.loading && held.episodes.isNotEmpty()
    val episodes = if (loading) held.episodes else state.episodes
    var earlier by rememberSaveable(held.id) { mutableStateOf(false) }
    var later by rememberSaveable(held.id) { mutableStateOf(false) }
    if (episodes.isEmpty()) return TouchEpisodes(episodes, IntRange.EMPTY, false, {}, {})
    val window = (if (earlier) 0 else held.opened.first)..(if (later) episodes.lastIndex else held.opened.last)
    return TouchEpisodes(episodes, window, loading, { earlier = true }, { later = true })
}

/** Where in the season the viewer is: its next-up episode, else one half watched, else the first not watched. */
internal fun touchEpisodeToWatch(state: CatalogDetailState): Int {
    val next = state.nextUp.firstOrNull()?.id
    return state.episodes.indexOfFirst { it.id == next }.takeIf { it >= 0 }
        ?: state.episodes.indexOfFirst { it.userData.playbackPositionTicks > 0 && !it.userData.played }.takeIf { it >= 0 }
        ?: state.episodes.indexOfFirst { !it.userData.played }.coerceAtLeast(0)
}

/** CAT-36: a season as a list, one episode to a row with its summary, as a viewer picks from it on a phone. */
internal fun LazyListScope.touchEpisodeList(
    list: TouchEpisodes,
    account: Account,
    columns: Int,
    seasonPlay: Pair<MediaItem, MediaItem>?,
    onPlay: (MediaItem) -> Unit,
    onOpen: (MediaItem) -> Unit,
    /** False where the season's name stands over the rows already, with its Play ([TouchSeasonPicker]). */
    heading: Boolean = true
) {
    if (list.episodes.isEmpty()) return
    if (heading) {
        item(key = "episodes") {
            // As tall with the season's Play as without, so choosing a season moves nothing under it.
            Row(
                Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(start = 20.dp, end = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                TouchCatalogHeading(tr("Episodes"), Modifier.weight(1f), section = true)
                seasonPlay?.let { TouchSeasonPlay(it, onPlay) }
            }
        }
    }
    if (list.window.first > 0) {
        item(key = "episodes:earlier") {
            val before = list.window.first
            TouchEpisodesMore(
                trn(before, "Show {n} earlier episode", "Show {n} earlier episodes", "n" to counted(before)),
                "touch:episodes:earlier",
                list.showEarlier
            )
        }
    }
    val shown = list.episodes.subList(list.window.first, list.window.last + 1)
    items(shown.chunked(columns), key = { row -> "episode:${row.first().id}" }) { row ->
        Row(
            Modifier.closerRows().fillMaxWidth().padding(horizontal = TOUCH_EPISODE_EDGE).alpha(if (list.loading) 0.4f else 1f),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            row.forEach { TouchEpisodeRow(it, account, !list.loading, Modifier.weight(1f)) { onOpen(it) } }
            repeat(columns - row.size) { Box(Modifier.weight(1f)) }
        }
    }
    val after = list.episodes.lastIndex - list.window.last
    if (after > 0) {
        item(key = "episodes:later") {
            TouchEpisodesMore(
                trn(after, "Show {n} more episode", "Show {n} more episodes", "n" to counted(after)),
                "touch:episodes:later",
                list.showLater
            )
        }
    }
}

/** A row's own padding, which its press shape needs, counts as part of the page's spacing instead of adding to it. */
private fun Modifier.closerRows() = layout { measurable, constraints ->
    val placed = measurable.measure(constraints)
    val edge = TOUCH_EPISODE_EDGE.roundToPx()
    layout(placed.width, (placed.height - edge * 2).coerceAtLeast(0)) { placed.place(0, -edge) }
}

private val TOUCH_EPISODE_EDGE = 8.dp

@Composable
private fun TouchEpisodesMore(label: String, tag: String, onClick: () -> Unit) {
    OutlinedButton(onClick, Modifier.padding(horizontal = touchMargin()).heightIn(min = 48.dp).testTag(tag)) { Text(label) }
}

/** The row's words for a screen reader: what the card says, and how long the episode is. */
internal fun episodeAnnouncement(item: MediaItem): String =
    listOf(catalogAnnouncement(item), app.pictureshow.core.runtimeLabel(item.runTimeTicks)).filter(String::isNotBlank).joinToString(", ")

@Composable
@OptIn(ExperimentalFoundationApi::class)
private fun TouchEpisodeRow(item: MediaItem, account: Account, enabled: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val menu = LocalCardMenus.current?.hold(item, inWatching = false)
    Box(
        modifier.clip(MaterialTheme.shapes.medium).testTag("touch:card:${item.id}")
            .combinedClickable(
                enabled = enabled,
                onLongClick = menu,
                onLongClickLabel = tr("Options"),
                role = Role.Button,
                onClick = onClick
            )
            .semantics(mergeDescendants = true) { contentDescription = episodeAnnouncement(item) }
            .padding(horizontal = touchMargin() - TOUCH_EPISODE_EDGE, vertical = TOUCH_EPISODE_EDGE)
    ) {
        Row(Modifier.clearAndSetSemantics {}, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Box(Modifier.width(144.dp).aspectRatio(16f / 9f).clip(MaterialTheme.shapes.small)) {
                TouchCatalogArtwork(item, account, true, Modifier.matchParentSize())
                if (appearance().ticks) CatalogWatchedBadge(item, Modifier.align(Alignment.TopEnd))
                CatalogResumeBar(item, modifier = Modifier.align(Alignment.BottomStart))
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                // The season is named above the list, so the number alone says which; a dated episode shows its date below.
                Text(
                    numberedEpisodeTitle(item),
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                val marker = episodeMarker(item).takeIf { episodeNumber(item) == null }
                val line = missingItemLabel(item, localToday())
                    ?: listOfNotNull(marker, runtimeLabel(item.runTimeTicks).takeIf(String::isNotBlank)).joinToString(" · ")
                if (line.isNotBlank()) Text(line, style = MaterialTheme.typography.bodySmall)
                nextCardOverview(item.overview)?.let {
                    Text(
                        it,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

/** Plays [play]'s season from where the viewer is in it, where the page's own Play goes to another one. */
@Composable
private fun TouchSeasonPlay(play: Pair<MediaItem, MediaItem>, onPlay: (MediaItem) -> Unit) {
    val (season, episode) = play
    val label = detailPlayLabel(season, episode)
    TextButton(
        { onPlay(episode) },
        Modifier.heightIn(min = 48.dp).testTag("touch:detail:season-play").semantics { contentDescription = label }
    ) {
        Icon(playerActionIcon("play"), null, Modifier.size(18.dp))
        // The list right below names the episode, so its number is enough here.
        val words = if (" · " in label) label.substringBefore(" · ") else tr("Play season")
        Text(words, Modifier.padding(start = 8.dp).clearAndSetSemantics {}, maxLines = 1)
    }
}

/** The head of a show's episodes: which season, and its own Play where it has one. As tall with it as without. */
@Composable
internal fun TouchSeasonHead(
    seasons: List<MediaItem>,
    selectedId: String?,
    onSeason: (MediaItem) -> Unit,
    seasonPlay: Pair<MediaItem, MediaItem>?,
    onPlay: (MediaItem) -> Unit
) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(end = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Box(Modifier.weight(1f, fill = false)) { TouchSeasonPicker(seasons, selectedId, onSeason) }
        seasonPlay?.let { TouchSeasonPlay(it, onPlay) }
    }
}

/** The season on show, over its episodes; a tap lists them all. One season is only a heading. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TouchSeasonPicker(seasons: List<MediaItem>, selectedId: String?, onSeason: (MediaItem) -> Unit) {
    val shown = seasons.firstOrNull { it.id == selectedId } ?: seasons.firstOrNull() ?: return
    if (seasons.size == 1) {
        TouchCatalogHeading(app.pictureshow.core.seasonTitle(shown), Modifier.padding(horizontal = touchMargin()), section = true)
        return
    }
    var open by rememberSaveable { mutableStateOf(false) }
    val change = tr("Change season")
    Row(
        Modifier.padding(horizontal = touchMargin()).heightIn(min = 48.dp).clip(MaterialTheme.shapes.small)
            .clickable(onClickLabel = change, role = Role.DropdownList) { open = true }.testTag("touch:season"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        TouchCatalogHeading(app.pictureshow.core.seasonTitle(shown), Modifier.weight(1f, fill = false), section = true)
        Icon(touchActionIcon("chevron-down"), contentDescription = null, modifier = Modifier.size(24.dp))
    }
    if (open) {
        ModalBottomSheet(onDismissRequest = { open = false }) {
            // Opens with the season on show in sight, however many come before it.
            LazyColumn(
                Modifier.padding(horizontal = touchMargin()),
                state = rememberLazyListState((seasons.indexOf(shown) - 1).coerceAtLeast(0))
            ) {
                items(seasons, key = MediaItem::id) { season ->
                    TouchRadioRow(
                        selected = season.id == shown.id,
                        modifier = Modifier.testTag("touch:season:${season.id}"),
                        onClick = {
                            open = false
                            if (season.id != selectedId) onSeason(season)
                        }
                    ) { Text(app.pictureshow.core.seasonTitle(season), Modifier.weight(1f)) }
                }
            }
        }
    }
}
