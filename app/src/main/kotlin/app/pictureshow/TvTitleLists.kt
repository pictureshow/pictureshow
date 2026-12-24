/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Border
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import app.pictureshow.core.Account
import app.pictureshow.core.MediaItem
import app.pictureshow.core.TitleKindRow
import app.pictureshow.core.cardProgress
import app.pictureshow.core.collectionRows
import app.pictureshow.core.episodeMarker
import app.pictureshow.core.episodeTitle
import app.pictureshow.core.heroBackdrop
import app.pictureshow.core.isWatched
import app.pictureshow.core.listCountLabel
import app.pictureshow.core.listLengthLabel
import app.pictureshow.core.missingItemLabel
import app.pictureshow.core.playsInList
import app.pictureshow.core.runtimeLabel
import app.pictureshow.core.summaryWithoutLinks
import kotlinx.coroutines.launch

/** What a list row says: a film's name over its year, an episode's show over its number and name. */
internal fun listRowTitle(item: MediaItem): String =
    if (item.type == "Episode") item.seriesName?.takeIf(String::isNotBlank) ?: episodeTitle(item) else item.name

internal fun listRowDetail(item: MediaItem): String? = missingItemLabel(item, localToday()) ?: if (item.type == "Episode") {
    listOfNotNull(episodeMarker(item), episodeTitle(item).takeIf { !item.seriesName.isNullOrBlank() }).joinToString(" · ")
} else {
    item.productionYear?.toString()
}?.takeIf(String::isNotBlank)

/** "21 movies · 33h 44m"; a page still being read says its count and leaves the length until it knows it. */
internal fun listFacts(state: TitleListState): String? {
    if (state.items.isEmpty()) return null
    val length = listLengthLabel(state.length).takeIf { !state.loading && it.isNotBlank() }
    return listOfNotNull(listCountLabel(state.items, state.total), length).joinToString(" · ")
}

/** How many titles a collection's row holds before its last card opens the whole row as a page. */
internal const val KIND_ROW_MOST = 20

/** A key pressed on a title: the viewer is there now, no longer at the button they started from. */
private fun Modifier.onPressed(then: () -> Unit) = onPreviewKeyEvent {
    if (it.type == KeyEventType.KeyDown) then()
    false
}

/** Focus goes back where the viewer left it once the page is drawn again: a row they played, a card they opened. */
@Composable
private fun RestoreListFocus(key: String?, ready: Boolean, empty: Boolean, requester: FocusRequester, fallback: FocusRequester) {
    // An empty page takes its Play away, so its focus moves on to the button that is left.
    LaunchedEffect(ready, empty) {
        repeat(8) {
            withFrameNanos { }
            if ((if (key != null && ready) requester else fallback).requestIfAttached()) return@LaunchedEffect
        }
        fallback.requestIfAttached()
    }
}

/**
 * BROWSE-06: a video playlist on TV. Its name, count, length and buttons stay on the left; its titles run down the right,
 * numbered in the order they play. OK on one plays the list from there, and Right reaches the title's own page.
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
internal fun TvPlaylistPage(
    state: TitleListState,
    onPlay: (Int) -> Unit,
    onShuffle: () -> Unit,
    onSort: (String, Boolean) -> Unit,
    onFavorite: () -> Unit,
    onOpen: (MediaItem) -> Unit,
    onRetry: () -> Unit
) {
    val play = remember { FocusRequester() }
    val left = remember { FocusRequester() }
    var place by rememberSaveable { mutableStateOf<Int?>(null) }
    // The button that started the last viewing: Back from it returns there, not to a row (BROWSE-06).
    var started by rememberSaveable { mutableStateOf("") }
    val shuffle = remember { FocusRequester() }
    var sorting by remember { mutableStateOf(false) }
    // Only what the page opened with: rows that arrive later never pull focus off a button.
    val leftOn = LocalLeftOn.current
    val returning = remember {
        if (started.isNotEmpty()) return@remember null
        val places = state.items.indices
        // Played on to another title: the row of that one, looking on from the row it was started from.
        val reached = leftOn?.let { id -> places.filter { state.items[it].id == id } }.orEmpty()
        reached.firstOrNull { it >= (place ?: 0) } ?: reached.firstOrNull() ?: place?.takeIf { it in places }
    }
    val list = rememberLazyListState()
    LaunchedEffect(list) {
        val rows = list.layoutInfo.visibleItemsInfo
        if (returning != null && rows.none { it.index == returning }) list.jumpTo((returning - 2).coerceAtLeast(0))
    }
    // From the buttons, Right goes to the row last left, else to the first one, not to whichever is level with Play.
    val backToShuffle = remember { started == "shuffle" && !state.empty }
    val firstRow = remember { FocusRequester() }
    val titles = remember { FocusRequester() }
    RestoreListFocus(returning?.toString(), returning != null, state.empty, left, if (backToShuffle) shuffle else play)
    if (sorting) CatalogSortPicker(state.sortBy, state.descending, PLAYLIST_SORTS, onSort) { sorting = false }
    Row(
        Modifier.fillMaxSize().background(CatalogBackground).testTag("playlist"),
        horizontalArrangement = Arrangement.spacedBy(36.dp)
    ) {
        Column(
            Modifier.padding(start = 48.dp, top = 40.dp).width(276.dp).fillMaxHeight()
                .focusRestorer(if (backToShuffle) shuffle else play).focusGroup(),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Box(Modifier.width(PlaylistPicture).aspectRatio(1f).clip(RoundedCornerShape(12.dp))) {
                CatalogArtwork(state.parent, state.account, false, Modifier.fillMaxSize())
            }
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    state.parent.name,
                    style = MaterialTheme.typography.headlineMedium,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.semantics { heading() }.testTag("playlist:name")
                )
                Text(
                    listFacts(state) ?: if (state.loading) "Loading…" else "",
                    color = CatalogMuted,
                    modifier = Modifier.testTag("playlist:facts")
                )
            }
            Column(Modifier.onFocusChanged { if (it.hasFocus) place = null }, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (!state.empty) {
                    DetailPillButton(
                        label = "Play",
                        icon = "play",
                        primary = true,
                        enabled = true,
                        onClick = {
                            started = "play"
                            onPlay(0)
                        },
                        modifier = Modifier.focusRequester(play)
                            .focusProperties { if (state.items.isNotEmpty()) right = titles }.testTag("playlist:play"),
                        working = state.starting == "play"
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (!state.empty) {
                        DetailIconActionButton(
                            "Shuffle",
                            "shuffle",
                            true,
                            onClick = {
                                started = "shuffle"
                                onShuffle()
                            },
                            modifier = Modifier.focusRequester(shuffle).testTag("playlist:shuffle")
                        )
                        DetailIconActionButton(
                            "Sort",
                            "sort",
                            true,
                            onClick = { sorting = true },
                            modifier = Modifier.testTag("playlist:sort")
                        )
                    }
                    DetailIconActionButton(
                        if (state.parent.userData.isFavorite) "Unfavorite" else "Favorite",
                        if (state.parent.userData.isFavorite) "heart" else "heart-outline",
                        true,
                        active = state.parent.userData.isFavorite,
                        onClick = onFavorite,
                        modifier = (if (state.empty) Modifier.focusRequester(play) else Modifier).testTag("playlist:favorite")
                    )
                }
            }
        }
        LazyColumn(
            state = list,
            // Asking for a row by name passes through here too, so the row to return to has to be the way in.
            modifier = Modifier.weight(1f).fillMaxHeight().onPressed { started = "" }.focusRequester(titles)
                .focusRestorer(if (returning != null) left else firstRow).testTag("playlist:titles"),
            contentPadding = PaddingValues(top = 36.dp, bottom = 36.dp, end = 48.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            itemsIndexed(state.items, key = { index, it -> "$index:${it.id}" }) { index, title ->
                TvListRow(
                    index + 1,
                    title,
                    state.account,
                    onPlay = { if (title.playsInList) onPlay(index) else onOpen(title) },
                    onOpen = { onOpen(title) },
                    modifier = (if (index == returning) Modifier.focusRequester(left) else Modifier)
                        .then(if (index == 0) Modifier.focusRequester(firstRow) else Modifier).focusProperties { this.left = play }
                        .testTag("playlist:row:$index"),
                    onFocused = { place = index }
                )
            }
            if (state.error != null || state.empty) {
                item(key = "notice") { TvListNotice(state.error, "This playlist is empty.", onRetry) }
            }
        }
    }
}

private val PlaylistPicture = 200.dp

@Composable
private fun TvListNotice(error: String?, empty: String, onRetry: () -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(error ?: empty, color = CatalogMuted, modifier = Modifier.testTag("list:notice"))
        if (error != null) androidx.tv.material3.Button(onRetry, Modifier.testTag("list:retry")) { Text("Retry") }
    }
}

/** One title of a playlist. The row with focus turns white, as a song does, and shows its button for the title's page. */
@Composable
private fun TvListRow(
    number: Int,
    item: MediaItem,
    account: Account,
    onPlay: () -> Unit,
    onOpen: () -> Unit,
    modifier: Modifier,
    onFocused: () -> Unit
) {
    val menu = LocalCardMenus.current?.hold(item, inWatching = false)
    var held by remember { mutableStateOf(false) }
    var onTitle by remember { mutableStateOf(false) }
    val ink = if (held) MusicInk else Color.White
    val soft = if (held) MusicInk.copy(alpha = .74f) else CatalogMuted
    Row(
        Modifier.fillMaxWidth().onFocusChanged {
            held = it.hasFocus
            if (it.hasFocus) onFocused()
        }.background(if (held) MusicFocus else Color.Transparent, RoundedCornerShape(10.dp)),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Surface(
            onClick = onPlay,
            onLongClick = menu ?: onOpen,
            shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(10.dp)),
            scale = ClickableSurfaceDefaults.scale(focusedScale = 1f),
            colors = plainSurface(ink),
            border = ClickableSurfaceDefaults.border(focusedBorder = Border.None),
            modifier = modifier.weight(1f).onFocusChanged { onTitle = it.isFocused }.opensWithMenuKey(menu).semantics {
                role = Role.Button
                contentDescription = "$number, ${catalogAnnouncement(item)}"
            }
        ) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp).clearAndSetSemantics {},
                horizontalArrangement = Arrangement.spacedBy(14.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    number.toString(),
                    color = soft,
                    style = MaterialTheme.typography.bodyMedium,
                    textAlign = TextAlign.End,
                    maxLines = 1,
                    modifier = Modifier.widthIn(min = 28.dp)
                )
                Box(Modifier.width(104.dp).aspectRatio(16f / 9f).clip(RoundedCornerShape(6.dp))) {
                    CatalogArtwork(item, account, true, Modifier.fillMaxSize())
                    if (appearance().ticks && item.isWatched) {
                        Box(
                            Modifier.align(Alignment.TopEnd).padding(5.dp).size(20.dp).background(AccentMark, CircleShape),
                            contentAlignment = Alignment.Center
                        ) { Icon(touchActionIcon("check"), null, Modifier.size(14.dp), tint = CatalogBackground) }
                    }
                    cardProgress(item, null)?.let { CardProgressLine(it, Modifier.align(Alignment.BottomStart)) }
                }
                Column(Modifier.weight(1f)) {
                    MusicMarquee(listRowTitle(item), onTitle, MaterialTheme.typography.titleMedium)
                    listRowDetail(item)?.let {
                        Text(it, color = soft, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                Text(runtimeLabel(item.runTimeTicks), color = soft, style = MaterialTheme.typography.bodyMedium, maxLines = 1)
            }
        }
        if (held) {
            Surface(
                onClick = onOpen,
                shape = ClickableSurfaceDefaults.shape(CircleShape),
                scale = ClickableSurfaceDefaults.scale(focusedScale = 1f),
                colors = ClickableSurfaceDefaults.colors(
                    containerColor = MusicInk.copy(alpha = .13f),
                    contentColor = MusicInk,
                    focusedContainerColor = MusicInk,
                    focusedContentColor = Color.White,
                    pressedContainerColor = MusicInk,
                    pressedContentColor = Color.White
                ),
                border = ClickableSurfaceDefaults.border(focusedBorder = Border.None),
                modifier = Modifier.padding(end = 12.dp).size(38.dp).testTag("playlist:open")
                    .semantics { contentDescription = "Open ${listRowTitle(item)}" }
            ) {
                Box(Modifier.size(38.dp), contentAlignment = Alignment.Center) { Icon(tvIcon("info"), null, Modifier.size(21.dp)) }
            }
        }
    }
}

@Composable
private fun plainSurface(ink: Color) = ClickableSurfaceDefaults.colors(
    containerColor = Color.Transparent,
    contentColor = ink,
    focusedContainerColor = Color.Transparent,
    focusedContentColor = ink,
    pressedContainerColor = Color.Transparent,
    pressedContentColor = ink
)

/**
 * BROWSE-12: a collection on TV, laid out as a series is: its picture behind its name, count, text and buttons, then its
 * films, shows, episodes and the rest as rows. A long row ends in a card that opens all of it.
 */
@OptIn(ExperimentalComposeUiApi::class, ExperimentalFoundationApi::class)
@Composable
internal fun TvCollectionPage(
    state: TitleListState,
    onPlay: () -> Unit,
    onShuffle: () -> Unit,
    onFavorite: () -> Unit,
    onOpen: (MediaItem) -> Unit,
    onOpenKind: (String) -> Unit,
    onRetry: () -> Unit
) {
    val rows = remember(state.items) { collectionRows(state.items) }
    val play = remember { FocusRequester() }
    val left = remember { FocusRequester() }
    var place by rememberSaveable { mutableStateOf<String?>(null) }
    var started by rememberSaveable { mutableStateOf("") }
    val shuffle = remember { FocusRequester() }
    val backToShuffle = remember { started == "shuffle" && !state.empty }
    val returning = remember {
        if (started.isNotEmpty()) return@remember null
        val keys = rows.flatMap { row -> row.shown().map { "${row.key}:${it.id}" } + row.allKey }
        place?.takeIf { it in keys }
    }
    val list = rememberLazyListState()
    RestoreListFocus(returning, returning != null, state.empty, left, if (backToShuffle) shuffle else play)
    val scope = rememberCoroutineScope()

    fun Modifier.card(key: String) = (if (key == returning) focusRequester(left) else this)
        .onFocusChanged { if (it.isFocused) place = key }.onPressed { started = "" }
    Box(Modifier.fillMaxSize().background(CatalogBackground).testTag("collection")) {
        // Without a picture of its own (or one the server only guessed), its first film with one stands in.
        val picture = state.parent.takeIf { heroBackdrop(it) != null } ?: state.items.firstOrNull { heroBackdrop(it) != null }
        HeroBackdrop(picture, state.account, CatalogBackground, Modifier.align(Alignment.TopEnd).fillMaxWidth(.86f).fillMaxHeight(.8f))
        Box(
            Modifier.align(Alignment.TopEnd).fillMaxWidth(.86f).fillMaxHeight(.8f).drawBehind {
                drawRect(CatalogBackground, alpha = detailBackdropShade(list, size.height))
            }
        )
        HeadKeeping(list, 28.dp) {
            LazyColumn(
                state = list,
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 48.dp, end = 48.dp, top = 40.dp, bottom = 40.dp + RowHeadingRoom),
                verticalArrangement = Arrangement.spacedBy(20.dp)
            ) {
                item(key = "head") {
                    Column(
                        Modifier.fillMaxWidth(.62f).onFocusChanged {
                            if (it.hasFocus) {
                                place = null
                                // The head fits the screen, so back on any of it the page shows all of it. A frame later, so
                                // this outlasts the smaller scroll that brings the focused button into view.
                                scope.launch {
                                    withFrameNanos { }
                                    list.animateScrollToItem(0)
                                }
                            }
                        },
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Text(
                            state.parent.name,
                            style = MaterialTheme.typography.displaySmall,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.semantics { heading() }.testTag("collection:name")
                        )
                        Text(
                            state.items.takeIf { it.isNotEmpty() }?.let { listCountLabel(it, state.total) }
                                ?: if (state.loading) "Loading…" else "",
                            color = DetailCreditText,
                            modifier = Modifier.testTag("collection:facts")
                        )
                        state.parent.overview?.let(::summaryWithoutLinks)?.takeIf(String::isNotBlank)?.let {
                            TvLongText(it, state.parent.name, maxLines = 3, modifier = Modifier.testTag("collection:text"))
                        }
                        Row(
                            Modifier.padding(top = 6.dp).focusRestorer(if (backToShuffle) shuffle else play).focusGroup(),
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            if (!state.empty) {
                                DetailPillButton(
                                    label = "Play",
                                    icon = "play",
                                    primary = true,
                                    enabled = true,
                                    onClick = {
                                        started = "play"
                                        onPlay()
                                    },
                                    modifier = Modifier.focusRequester(play).testTag("collection:play"),
                                    working = state.starting == "play"
                                )
                                DetailIconActionButton(
                                    "Shuffle",
                                    "shuffle",
                                    true,
                                    onClick = {
                                        started = "shuffle"
                                        onShuffle()
                                    },
                                    modifier = Modifier.focusRequester(shuffle).testTag("collection:shuffle")
                                )
                            }
                            DetailIconActionButton(
                                if (state.parent.userData.isFavorite) "Unfavorite" else "Favorite",
                                if (state.parent.userData.isFavorite) "heart" else "heart-outline",
                                true,
                                active = state.parent.userData.isFavorite,
                                onClick = onFavorite,
                                modifier = (if (state.empty) Modifier.focusRequester(play) else Modifier).testTag("collection:favorite")
                            )
                        }
                    }
                }
                rows.forEach { row ->
                    item(key = "row:${row.key}") {
                        TvKindRow(row, state.account, onOpen, onOpenKind) { key -> Modifier.card(key) }
                    }
                }
                if (state.error != null || state.empty) {
                    item(key = "notice") { TvListNotice(state.error, "This collection is empty.", onRetry) }
                }
            }
        }
    }
}

private fun TitleKindRow.shown() = items.take(KIND_ROW_MOST)
private val TitleKindRow.allKey get() = "$key:all"

/** Rows whose pictures are wide: an episode's still, a video's frame. */
internal val TitleKindRow.wide: Boolean get() = key in setOf("episodes", "videos")

@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun TvKindRow(
    row: TitleKindRow,
    account: Account,
    onOpen: (MediaItem) -> Unit,
    onOpenKind: (String) -> Unit,
    card: @Composable (String) -> Modifier
) {
    val shown = row.shown()
    val more = row.items.size > shown.size && row.key != "more"
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            row.title,
            style = MaterialTheme.typography.headlineSmall,
            modifier = Modifier.semantics { heading() }.testTag("collection:row:${row.key}")
        )
        ShelfRowScrolling {
            LazyRow(
                modifier = Modifier.fillMaxWidth().remembersCard(),
                horizontalArrangement = Arrangement.spacedBy(18.dp),
                contentPadding = PaddingValues(vertical = 12.dp, horizontal = 4.dp)
            ) {
                itemsIndexed(shown, key = { index, it -> "$index:${it.id}" }) { index, title ->
                    CatalogCard(
                        title,
                        account,
                        wide = row.wide,
                        onClick = { onOpen(title) },
                        width = if (row.wide) 208.dp else 132.dp,
                        subtitle = if (title.type == "Episode") {
                            listOfNotNull(title.seriesName, episodeMarker(title)).joinToString(" · ").takeIf(String::isNotBlank)
                        } else {
                            null
                        },
                        shelf = true,
                        modifier = card("${row.key}:${title.id}").testTag("collection:${title.id}")
                            .staysInRow(index == 0, index == shown.lastIndex && !more)
                    )
                }
                if (more) {
                    item(key = "all") {
                        Surface(
                            onClick = { onOpenKind(row.key) },
                            shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(8.dp)),
                            scale = ClickableSurfaceDefaults.scale(focusedScale = 1f),
                            colors = ClickableSurfaceDefaults.colors(
                                containerColor = Color(0x1FFFFFFF),
                                contentColor = Color.White,
                                focusedContainerColor = Color.White,
                                focusedContentColor = CatalogBackground,
                                pressedContainerColor = Color.White,
                                pressedContentColor = CatalogBackground
                            ),
                            modifier = card(row.allKey).staysInRow(false, true).testTag("collection:all:${row.key}")
                                .width(if (row.wide) 208.dp else 132.dp).aspectRatio(if (row.wide) 16f / 9f else 2f / 3f)
                        ) {
                            Box(Modifier.fillMaxSize().padding(12.dp), contentAlignment = Alignment.Center) {
                                Text(
                                    "All ${row.items.size}",
                                    style = MaterialTheme.typography.titleMedium,
                                    textAlign = TextAlign.Center,
                                    modifier = Modifier.semantics { contentDescription = "All ${row.items.size} ${row.title.lowercase()}" }
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/** Nothing on the page can be played: said once, where the press was. */
@Composable
internal fun rememberListFailure(): (String) -> Unit {
    val context = LocalContext.current
    return remember(context) {
        { android.widget.Toast.makeText(context, it, android.widget.Toast.LENGTH_LONG).show() }
    }
}
