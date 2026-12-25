/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.pictureshow.core.Account
import app.pictureshow.core.MediaItem
import app.pictureshow.core.collectionRows
import app.pictureshow.core.defaultSortDescending
import app.pictureshow.core.episodeMarker
import app.pictureshow.core.heroBackdrop
import app.pictureshow.core.listCountLabel
import app.pictureshow.core.playsInList
import app.pictureshow.core.runtimeLabel
import app.pictureshow.core.sortHasDirection
import app.pictureshow.core.summaryWithoutLinks
import app.pictureshow.core.tr
import app.pictureshow.ui.CatalogResumeBar
import app.pictureshow.ui.CatalogWatchedBadge
import app.pictureshow.ui.TouchLook
import app.pictureshow.ui.look.CircularProgressIndicator
import app.pictureshow.ui.look.TopAppBar

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TouchListBar(name: String?, onBack: () -> Unit) {
    TopAppBar(
        title = { if (name != null) TouchCatalogHeading(name, section = true) },
        navigationIcon = {
            IconButton(onClick = onBack, modifier = Modifier.testTag("touch:back")) { Icon(touchActionIcon("back"), tr("Back")) }
        }
    )
}

/** A list's page on a phone or tablet: the bar takes the name once the page's own has scrolled under it. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TouchListPage(
    name: String,
    tag: String,
    spacing: Int,
    onBack: () -> Unit,
    alignment: Alignment.Horizontal = Alignment.CenterHorizontally,
    /** The title whose picture fills the top of the page, from edge to edge, as a film's does. */
    picture: MediaItem? = null,
    account: Account? = null,
    content: LazyListScope.() -> Unit
) {
    val list = rememberLazyListState()
    val headGone by remember { derivedStateOf { list.firstVisibleItemIndex > 0 } }
    if (picture != null && account != null) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val height = touchHeroHeight(maxWidth, maxHeight)
            TouchHeroArt(picture, account, list, height, loading = false)
            val line = with(LocalDensity.current) { MaterialTheme.typography.headlineMedium.lineHeight.toDp() }
            LazyColumn(
                state = list,
                modifier = Modifier.fillMaxSize().testTag(tag),
                contentPadding = PaddingValues(top = (touchHeroLogoLine(height, false, 0.dp) - line).coerceAtLeast(56.dp), bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(spacing.dp),
                horizontalAlignment = alignment,
                content = content
            )
            if (headGone) {
                TouchListBar(name, onBack)
            } else {
                IconButton(onClick = onBack, modifier = Modifier.padding(4.dp).testTag("touch:back")) {
                    TouchOverPicture(touchActionIcon("back"), tr("Back"))
                }
            }
        }
        return
    }
    Column(Modifier.fillMaxSize()) {
        TouchListBar(name.takeIf { headGone }, onBack)
        LazyColumn(
            state = list,
            modifier = Modifier.fillMaxSize().testTag(tag),
            contentPadding = PaddingValues(top = 4.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(spacing.dp),
            horizontalAlignment = alignment,
            content = content
        )
    }
}

@Composable
private fun TouchListPlay(starting: Boolean, onPlay: () -> Unit) {
    Button(onPlay, Modifier.fillMaxWidth().heightIn(min = 52.dp).testTag("touch:list:play")) {
        if (starting) {
            CircularProgressIndicator(Modifier.size(20.dp), color = LocalContentColor.current, strokeWidth = 2.dp)
        } else {
            Icon(touchActionIcon("play"), null, Modifier.size(20.dp))
        }
        Text(tr("Play"), Modifier.padding(start = 8.dp))
    }
}

@Composable
private fun TouchListActions(state: TitleListState, onShuffle: () -> Unit, onFavorite: () -> Unit, onSort: ((String, Boolean) -> Unit)?) {
    val favorite = state.parent.userData.isFavorite
    val sorted = PLAYLIST_SORTS.firstOrNull { it.first == state.sortBy }?.second ?: tr("Sort")
    val cells = when {
        state.empty -> 1
        onSort == null -> 2
        else -> 3
    }
    TouchHeroIconRow(listOf(tr("Shuffle"), tr("Sort"), tr("Favorite")), cells) {
        val cell = Modifier.weight(1f)
        if (!state.empty) {
            TouchHeroIcon(tvIcon("shuffle"), tr("Shuffle"), tr("Shuffle"), true, cell.testTag("touch:list:shuffle"), onClick = onShuffle)
        }
        if (onSort != null && !state.empty) {
            Box(cell) {
                var open by remember { mutableStateOf(false) }
                TouchHeroIcon(
                    tvIcon("sort"),
                    tr("Sort"),
                    tr("Sort"),
                    true,
                    Modifier.fillMaxWidth().testTag("touch:list:sort").semantics { stateDescription = sorted },
                    onClick = { open = true }
                )
                TouchListSort(open, state, onSort) { open = false }
            }
        }
        TouchHeroIcon(
            touchActionIcon(if (favorite) "heart" else "heart-outline"),
            tr("Favorite"),
            if (favorite) tr("Unfavorite") else tr("Favorite"),
            true,
            cell.testTag("touch:list:favorite"),
            on = favorite,
            onClick = onFavorite
        )
    }
}

@Composable
private fun TouchListSort(open: Boolean, state: TitleListState, onSort: (String, Boolean) -> Unit, onClose: () -> Unit) {
    DropdownMenu(expanded = open, onDismissRequest = onClose) {
        PLAYLIST_SORTS.forEach { (key, title) ->
            val current = key == state.sortBy
            DropdownMenuItem(
                text = { Text(title) },
                onClick = {
                    onClose()
                    // The order in force, picked again, turns around; a new one starts the way it is meant.
                    onSort(key, if (current) sortHasDirection(key) && !state.descending else defaultSortDescending(key))
                },
                trailingIcon = if (current) {
                    {
                        val arrow = if (state.descending) "arrow-down" else "arrow-up"
                        Icon(touchActionIcon(if (sortHasDirection(key)) arrow else "check"), null, Modifier.size(18.dp))
                    }
                } else {
                    null
                },
                modifier = Modifier.heightIn(min = 48.dp).semantics { stateDescription = if (current) tr("Selected") else "" }
            )
        }
    }
}

/** BROWSE-06 on touch: the playlist's picture, name, count, length and buttons, then its titles numbered in order. */
@Composable
internal fun TouchPlaylistPage(
    state: TitleListState,
    onPlay: (Int) -> Unit,
    onShuffle: () -> Unit,
    onSort: (String, Boolean) -> Unit,
    onFavorite: () -> Unit,
    onOpen: (MediaItem) -> Unit,
    onRetry: () -> Unit,
    onBack: () -> Unit
) {
    TouchListPage(state.parent.name, "touch:playlist", 4, onBack) {
        item(key = "head") {
            Column(
                Modifier.widthIn(max = TOUCH_LIST_WIDTH).fillMaxWidth().padding(start = 20.dp, end = 20.dp, bottom = 12.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
                    TouchCatalogArtwork(
                        state.parent,
                        state.account,
                        false,
                        Modifier.width(112.dp).aspectRatio(1f).clip(RoundedShape)
                    )
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            state.parent.name,
                            style = MaterialTheme.typography.headlineMedium,
                            maxLines = 3,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.semantics { heading() }
                        )
                        listFacts(state)?.let {
                            Text(
                                it,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                style = MaterialTheme.typography.bodyMedium,
                                modifier = Modifier.testTag("touch:list:facts")
                            )
                        }
                    }
                }
                if (!state.empty) TouchListPlay(state.starting == "play") { onPlay(0) }
                TouchListActions(state, onShuffle, onFavorite, onSort)
            }
        }
        itemsIndexed(state.items, key = { index, it -> "$index:${it.id}" }) { index, title ->
            TouchListRow(
                index + 1,
                title,
                state.account,
                onPlay = { if (title.playsInList) onPlay(index) else onOpen(title) },
                onOpen = { onOpen(title) },
                modifier = Modifier.widthIn(max = TOUCH_LIST_WIDTH).testTag("touch:list:row:$index")
            )
        }
        touchListNotice(state, tr("This playlist is empty."), onRetry)
    }
}

private val TOUCH_LIST_WIDTH = 840.dp
private val RoundedShape = androidx.compose.foundation.shape.RoundedCornerShape(TouchLook.panelRadius)

private fun LazyListScope.touchListNotice(state: TitleListState, empty: String, onRetry: () -> Unit) {
    if (state.error == null && (state.items.isNotEmpty() && !state.loading)) return
    item(key = "notice") {
        Column(Modifier.widthIn(max = TOUCH_LIST_WIDTH).fillMaxWidth().padding(20.dp)) {
            when {
                state.error != null -> TouchCatalogError(state.error, onRetry)
                state.loading -> TouchCatalogLoading(tr("Loading titles…"), Arriving.Rows.takeIf { state.items.isEmpty() })
                else -> EmptyPage(tvIcon(emptyGridIcon(state.parent)), empty, tv = false)
            }
        }
    }
}

/** One title: a tap plays the list from it, a long press opens its short menu, the button at its end its own page. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun TouchListRow(number: Int, item: MediaItem, account: Account, onPlay: () -> Unit, onOpen: () -> Unit, modifier: Modifier) {
    val menu = LocalCardMenus.current?.hold(item, inWatching = false)
    Row(modifier.fillMaxWidth().padding(start = 8.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Row(
            Modifier.weight(1f).clip(MaterialTheme.shapes.medium)
                .combinedClickable(
                    onLongClick = menu ?: onOpen,
                    onLongClickLabel = if (menu == null) tr("Open details") else tr("Options"),
                    role = Role.Button,
                    onClick = onPlay
                )
                .semantics(mergeDescendants = true) { contentDescription = "$number, ${catalogAnnouncement(item)}" }
                .padding(horizontal = 8.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                number.toString(),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.End,
                maxLines = 1,
                modifier = Modifier.widthIn(min = 24.dp).clearAndSetSemantics {}
            )
            Box(Modifier.width(104.dp).aspectRatio(16f / 9f).clip(MaterialTheme.shapes.small)) {
                TouchCatalogArtwork(item, account, true, Modifier.matchParentSize())
                if (appearance().ticks) CatalogWatchedBadge(item, Modifier.align(Alignment.TopEnd))
                CatalogResumeBar(item, modifier = Modifier.align(Alignment.BottomStart))
            }
            Column(Modifier.weight(1f).clearAndSetSemantics {}, verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(listRowTitle(item), style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                val line = listOfNotNull(listRowDetail(item), runtimeLabel(item.runTimeTicks).takeIf { item.type != "Episode" })
                    .filter(String::isNotBlank).joinToString(" · ")
                if (line.isNotBlank()) {
                    Text(
                        line,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
        IconButton(onOpen, Modifier.testTag("touch:list:open:$number")) {
            Icon(tvIcon("info"), tr("Open {title}", "title" to listRowTitle(item)), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun CollectionPicture(account: Account, art: app.pictureshow.core.ImageRef, modifier: Modifier) {
    coil3.compose.AsyncImage(
        model = app.pictureshow.core.imageRefUrl(account.server, art, 1280),
        contentDescription = null,
        contentScale = androidx.compose.ui.layout.ContentScale.Crop,
        modifier = modifier.aspectRatio(16f / 9f).clip(RoundedShape)
    )
}

@Composable
private fun CollectionWords(state: TitleListState, onPlay: () -> Unit, onShuffle: () -> Unit, onFavorite: () -> Unit, modifier: Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(
            state.parent.name,
            style = MaterialTheme.typography.headlineMedium,
            modifier = Modifier.semantics { heading() }
        )
        if (state.items.isNotEmpty()) {
            Text(
                listCountLabel(state.items, state.total),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.testTag("touch:list:facts")
            )
        }
        if (!state.empty) TouchListPlay(state.starting == "play", onPlay)
        TouchListActions(state, onShuffle, onFavorite, null)
        state.parent.overview?.let(::summaryWithoutLinks)?.takeIf(String::isNotBlank)?.let { TouchDetailSummary(it) }
    }
}

/** BROWSE-12 on touch: the collection's picture, name, count, text and buttons, then its titles in rows by kind. */
@Composable
internal fun TouchCollectionPage(
    state: TitleListState,
    onPlay: () -> Unit,
    onShuffle: () -> Unit,
    onFavorite: () -> Unit,
    onOpen: (MediaItem) -> Unit,
    onOpenKind: (String) -> Unit,
    onRetry: () -> Unit,
    onBack: () -> Unit
) {
    val rows = remember(state.items) { collectionRows(state.items) }
    val picture = (state.parent.takeIf { heroBackdrop(it) != null } ?: state.items.firstOrNull { heroBackdrop(it) != null })
        .takeIf { appearance().backdrops }
    val art = picture?.let(::heroBackdrop)
    val sideways = isSidewaysTouchWindow() || isShortTouchWindow()
    // Its rows start at the left edge of a wide window, so its head does too.
    TouchListPage(
        state.parent.name,
        "touch:collection",
        24,
        onBack,
        Alignment.Start,
        picture.takeUnless { sideways },
        state.account
    ) {
        item(key = "head") {
            if (sideways && art != null) {
                // As a film's page does on its side: the words at the left, the picture beside them, the first row under both.
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = touchMargin()),
                    horizontalArrangement = Arrangement.spacedBy(32.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    CollectionWords(state, onPlay, onShuffle, onFavorite, Modifier.weight(1f))
                    CollectionPicture(state.account, art, Modifier.weight(1f))
                }
            } else {
                Column(
                    Modifier.widthIn(max = 560.dp).fillMaxWidth().padding(horizontal = touchMargin()),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    CollectionWords(state, onPlay, onShuffle, onFavorite, Modifier.fillMaxWidth())
                }
            }
        }
        items(rows, key = { "row:${it.key}" }) { row ->
            val more = row.items.size > KIND_ROW_MOST && row.key != "more"
            TouchCatalogShelf(
                row.title,
                row.items.take(KIND_ROW_MOST),
                state.account,
                wide = row.wide,
                onTitle = if (more) ({ onOpenKind(row.key) }) else null,
                subtitle = {
                    if (it.type != "Episode") {
                        null
                    } else {
                        listOfNotNull(it.seriesName, episodeMarker(it)).joinToString(" · ").takeIf(String::isNotBlank)
                    }
                },
                onOpen = onOpen
            )
        }
        touchListNotice(state, tr("This collection is empty."), onRetry)
    }
}
