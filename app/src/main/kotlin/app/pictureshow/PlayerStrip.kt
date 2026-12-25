/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import app.pictureshow.core.Account
import app.pictureshow.core.ChapterCard
import app.pictureshow.core.ClientResult
import app.pictureshow.core.MediaItem
import app.pictureshow.core.PlayerStrip
import app.pictureshow.core.chapterCards
import app.pictureshow.core.episodeMarker
import app.pictureshow.core.isMissing
import app.pictureshow.core.runtimeLabel
import app.pictureshow.core.tr
import app.pictureshow.ui.DarkLook
import app.pictureshow.ui.PlayerLook

/**
 * PLAY-67: what Down from the player's buttons opens over the running picture: the season's [episodes][PlayerStrip.Episodes],
 * the film's [chapters][PlayerStrip.Chapters] or, in a playlist or collection, its [titles][PlayerStrip.Titles], on the one
 * playing now. Up closes it, as Back does.
 */
@Composable
internal fun TvPlayerStrip(
    strip: PlayerStrip,
    account: Account,
    playing: MediaItem,
    positionMs: Long,
    session: CatalogSession,
    frames: (suspend (MediaItem, Long) -> android.graphics.Bitmap?)?,
    onEpisode: (MediaItem) -> Unit,
    onChapter: (Long) -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    list: PlayingList? = null
) {
    Column(
        modifier.fillMaxWidth()
            .background(
                Brush.verticalGradient(
                    0f to Color.Transparent,
                    .18f to PlayerLook.shade.copy(alpha = .82f),
                    1f to PlayerLook.shade.copy(alpha = .97f)
                )
            )
            .padding(top = STRIP_FADE, bottom = 28.dp)
            .onPreviewKeyEvent {
                if (it.key != Key.DirectionUp && it.key != Key.DirectionDown) return@onPreviewKeyEvent false
                if (it.key == Key.DirectionUp && it.type == KeyEventType.KeyDown) onClose()
                true
            }
            .focusProperties { onExit = { cancelFocusChange() } }.focusGroup()
            .testTag("player:strip"),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        // A held OK here is only OK: the card menu belongs to browsing.
        CompositionLocalProvider(LocalCardMenus provides null) {
            when (strip) {
                PlayerStrip.Episodes -> EpisodeStrip(account, playing, session, onEpisode)
                PlayerStrip.Chapters -> ChapterStrip(account, playing, positionMs, frames, onChapter)
                PlayerStrip.Titles -> list?.let { TitleStrip(account, playing, it, onEpisode) }
            }
        }
    }
}

@Composable
private fun StripHeading(text: String) = Text(
    text,
    color = DarkLook.text,
    style = MaterialTheme.typography.titleMedium,
    modifier = Modifier.padding(horizontal = TV_PLAYER_SIDE_INSET).semantics { heading() }
)

@Composable
private fun EpisodeStrip(account: Account, playing: MediaItem, session: CatalogSession, onEpisode: (MediaItem) -> Unit) {
    // The one playing is there at once; the rest of its season takes its place around it.
    var episodes by remember(playing.id) { mutableStateOf(listOf(playing)) }
    var failed by remember(playing.id) { mutableStateOf(false) }
    LaunchedEffect(playing.id) {
        when (val answer = session.call(account) { episodes(account, playing.seriesId.orEmpty(), playing.seasonId.orEmpty()) }) {
            is ClientResult.Success -> answer.value.items.filter { !it.isMissing }.takeIf { all -> all.any { it.id == playing.id } }
                ?.let { episodes = it }
            is ClientResult.Failure -> failed = true
        }
    }
    StripHeading(
        when (val season = playing.parentIndexNumber) {
            null -> tr("Episodes")
            0 -> tr("Specials")
            else -> tr("Season {n}", "n" to season)
        }
    )
    if (failed) {
        Text(tr("Couldn't load the other episodes."), Modifier.padding(horizontal = TV_PLAYER_SIDE_INSET), color = CatalogMuted)
    }
    StripRow(episodes, episodes.indexOfFirst { it.id == playing.id }, { it.id }) { episode, modifier ->
        val now = episode.id == playing.id
        CatalogCard(
            item = episode,
            account = account,
            wide = true,
            width = STRIP_CARD_WIDTH,
            onClick = { onEpisode(episode) },
            subtitle = listOfNotNull(
                if (now) tr("Playing now") else null,
                episodeMarker(episode),
                if (now) null else runtimeLabel(episode.runTimeTicks).takeIf(String::isNotBlank)
            ).joinToString(" · "),
            announceSubtitle = now,
            shelf = true,
            modifier = modifier.testTag("strip:episode:${episode.id}")
        )
    }
}

/** The list being played, by its name. A title may stand in it twice, so each card is known by its place. */
@Composable
private fun TitleStrip(account: Account, playing: MediaItem, list: PlayingList, onTitle: (MediaItem) -> Unit) {
    val current = remember(playing.id) { list.placeOf(playing.id) }
    StripHeading(playerStripName(PlayerStrip.Titles, list))
    StripRow(remember(list.titles) { list.titles.withIndex().toList() }, current, { it.index }) { (place, title), modifier ->
        val now = place == current
        CatalogCard(
            item = title,
            account = account,
            wide = true,
            width = STRIP_CARD_WIDTH,
            onClick = {
                if (!now) list.choose(place)
                onTitle(title)
            },
            subtitle = if (now) tr("Playing now") else stripTitleDetail(title),
            announceSubtitle = now,
            shelf = true,
            modifier = modifier.testTag("strip:title:$place")
        )
    }
}

/** "Bob's Burgers · S4 E8" under an episode's name, "1991 · 1h 41m" under a film's: a list can hold any show. */
private fun stripTitleDetail(title: MediaItem): String = if (title.type == "Episode") {
    listOfNotNull(title.seriesName?.takeIf(String::isNotBlank), episodeMarker(title))
} else {
    listOfNotNull(title.productionYear?.toString(), runtimeLabel(title.runTimeTicks).takeIf(String::isNotBlank))
}.joinToString(" · ")

/** What the strip holds, for its heading and for the label under the player's buttons. */
internal fun playerStripName(strip: PlayerStrip, list: PlayingList?): String = when (strip) {
    PlayerStrip.Episodes -> tr("Episodes")
    PlayerStrip.Chapters -> tr("Chapters")
    PlayerStrip.Titles -> list?.name?.takeIf(String::isNotBlank) ?: tr("In this list")
}

@Composable
private fun ChapterStrip(
    account: Account,
    playing: MediaItem,
    positionMs: Long,
    frames: (suspend (MediaItem, Long) -> android.graphics.Bitmap?)?,
    onChapter: (Long) -> Unit
) {
    val chapters = remember(playing.chapters) { chapterCards(playing.chapters) }
    val now = chapters.indexOfLast { it.startTicks / 10_000 <= positionMs }.coerceAtLeast(0)
    StripHeading(tr("Chapters"))
    StripRow(chapters, now, ChapterCard::index) { chapter, modifier ->
        CatalogCard(
            // Not shown: the item's kind.
            item = MediaItem("chapter-${chapter.index}", chapter.name, "Chapter"),
            account = account,
            wide = true,
            width = STRIP_CARD_WIDTH,
            onClick = { onChapter(chapter.startTicks / 10_000) },
            subtitle = if (chapter.index == now) tr("Playing now") + " · ${chapter.start}" else chapter.start,
            announceSubtitle = true,
            showProgress = false,
            showArtPlaceholder = false,
            artworkUrl = "",
            artworkOverlay = {
                ChapterCardArt(account, playing, chapter, frames?.let { read -> { title, at -> read(title, at)?.asImageBitmap() } })
            },
            shelf = true,
            modifier = modifier.testTag("strip:chapter:${chapter.index}")
        )
    }
}

/** A row that opens on [current], with the one before it showing that there is more to the left. */
@Composable
private fun <T> StripRow(items: List<T>, current: Int, key: (T) -> Any, card: @Composable (T, Modifier) -> Unit) {
    val first = remember { FocusRequester() }
    val opened = remember { current.coerceAtLeast(0) }
    val list = rememberLazyListState(initialFirstVisibleItemIndex = (opened - 1).coerceAtLeast(0))
    val start = items.getOrNull(current.coerceAtLeast(0))?.let(key)
    val target = remember { start }
    LazyRow(
        state = list,
        contentPadding = PaddingValues(horizontal = TV_PLAYER_SIDE_INSET, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        itemsIndexed(items, key = { _, item -> key(item) }) { _, item ->
            card(item, if (key(item) == target) Modifier.focusRequester(first) else Modifier)
        }
    }
    LaunchedEffect(Unit) { requestFocusWithin(first) }
    // The season arrives around the card in focus: bring its neighbour on the left into view.
    LaunchedEffect(items.size) {
        if (items.size > 1 && current > 0 && list.firstVisibleItemIndex == current) list.scrollToItem(current - 1)
    }
}

/** The picture fades into the strip over this much above its heading. */
internal val STRIP_FADE = 44.dp

private val STRIP_CARD_WIDTH = 196.dp

/** The trickplay width a strip card asks for. */
internal const val STRIP_FRAME_WIDTH = 320

/** Under the buttons: what one more Down opens. Not a stop of its own; a finger or a reader can still press it. */
@Composable
internal fun PlayerStripHint(label: String, modifier: Modifier = Modifier, onOpen: () -> Unit) {
    Row(
        modifier.playerTouchClick(onOpen).semantics {
            contentDescription = label
            onClick {
                onOpen()
                true
            }
        }.testTag("player:strip-hint"),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, color = OsdLineText, style = MaterialTheme.typography.labelLarge)
        Icon(touchActionIcon("arrow-down"), contentDescription = null, tint = OsdLineText, modifier = Modifier.size(14.dp))
    }
}
