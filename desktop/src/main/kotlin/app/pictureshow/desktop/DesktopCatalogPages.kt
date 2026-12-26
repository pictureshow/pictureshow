/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)


package app.pictureshow.desktop

import androidx.compose.ui.draw.alpha
import androidx.compose.ui.composed
import androidx.compose.foundation.*
import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import kotlinx.coroutines.launch
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.onPointerEvent
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import kotlinx.coroutines.delay
import androidx.compose.ui.*
import androidx.compose.ui.focus.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.inset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.*
import androidx.compose.ui.layout.*
import androidx.compose.ui.platform.*
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.input.*
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*

import app.pictureshow.core.*
import app.pictureshow.core.playback.*
import app.pictureshow.ui.*
import java.util.concurrent.ConcurrentHashMap

@OptIn(ExperimentalComposeUiApi::class)
@Composable
internal fun HomePage(state: DesktopState, c: DesktopController) {
    val account = state.account ?: return
    val listState = rememberLazyListState()
    val heading = remember { CatalogHeadingTarget() }
    val toTop = rememberCoroutineScope()
    val topAtFirst = remember { state.catalog.homeTop }
    LaunchedEffect(state.catalog.homeTop) { if (state.catalog.homeTop != topAtFirst) listState.animateScrollToItem(0) }
    val frames = remember(account) { c.homeFrames(account) }
    var rowKey by rememberSaveable(account.key) { mutableStateOf<String?>(null) }
    var cardId by rememberSaveable(account.key) { mutableStateOf<String?>(null) }
    val lost = state.catalog.homeNotice != null
    val front = LocalWindowInfo.current.isWindowFocused
    var attempts by remember(account.key) { mutableIntStateOf(0) }
    var reloads by remember(account.key) { mutableIntStateOf(0) }
    val pageKey = LocalDesktopPage.current
    val lastTarget = DesktopUiProbe.lastFocus[pageKey]
    LaunchedEffect(lost) {
        if (!lost && lastTarget == "home-notice-retry") {
            listState.scrollToItem(0)
            withFrameNanos { }
            desktopEntryTarget(state)?.let { DesktopUiProbe.requestFocus[it]?.requestFocus() }
        }
    }
    val busy by rememberUpdatedState(state.busy)
    LaunchedEffect(account.key, lost, front) {
        if (!lost) {
            if (!front) return@LaunchedEffect
            delay(60_000)
            attempts = 0
            reloads = 0
        } else while (true) {
            c.explainHome(account)
            // Beside another window too, only less often.
            delay(if (front) homeReachRetryMillis(attempts++) else 30_000)
            if (busy) continue
            val answer = c.client.me(account)
            if ((answer as? ClientResult.Failure)?.error?.kind == ErrorKind.NETWORK) reloads = 0
            else if (!busy && reloads < 3) {
                reloads++
                c.offline.engine.syncSoon()
                c.retryHome(account.key)
            }
        }
    }
    if (lost) LaunchedEffect(account.key) {
        withFrameNanos { }
        if (state.homeRows.isEmpty()) DesktopUiProbe.requestFocus["home-notice-retry"]?.requestFocus()
    }
    var along by remember(account.key) { mutableStateOf(false) }
    var seenFirst by rememberSaveable(account.key) { mutableStateOf<String?>(null) }
    var lastIndex by rememberSaveable(account.key) { mutableIntStateOf(0) }
    val watching = state.homeRows.firstOrNull { it.key == "watching" || it.key == "resume" }
    val ids = watching?.items.orEmpty().map { it.id }
    val place = watchingPlace(seenFirst, ids, cardId, lastIndex, along)
    LaunchedEffect(ids, along) {
        if (watching != null && ids.isNotEmpty() && !along) {
            if (place.fromStart || rowKey == watching.key && cardId !in ids) {
                if (rowKey == watching.key || rowKey == null) {
                    rowKey = watching.key
                    cardId = ids[place.index]
                    lastIndex = place.index
                }
            }
            seenFirst = ids.first()
        }
    }
    val row = state.homeRows.firstOrNull { it.key == rowKey && it.items.any { item -> item.id == cardId } }
        ?: state.homeRows.firstOrNull { it.items.isNotEmpty() && !it.library }
    val card = row?.items?.firstOrNull { it.id == cardId } ?: row?.items?.firstOrNull()
    val hero = card?.let { row?.heroItems?.get(it.id) ?: it }
    LaunchedEffect(account.key, listState) {
        snapshotFlow { listState.layoutInfo.visibleItemsInfo.mapNotNull { it.key as? String }.filter { it !in setOf("hero", "notice", "empty") && (along || (it != "watching" && it != "resume")) }.toSet() }
            .collect { c.homeViewport(account.key, it) }
    }
    DisposableEffect(account.key) { onDispose { c.homeViewport(account.key, emptySet()) } }
    CatalogTabScope(Modifier.fillMaxSize()) {
        BoxWithConstraints(Modifier.fillMaxSize().catalogPage()) {
            val page = maxWidth
            val density = LocalDensity.current
            val start = LocalMenuWidth.current + LocalPageInset.current
            val words = with(density) { androidx.compose.ui.geometry.Rect(start.toPx(), HERO_LOGO_FOOT.toPx(), (start + minOf(WideLook.textWidth, page - LocalPageInset.current * 2)).toPx(), (heroButtons() + WideLook.buttonHeight).toPx()) }
            if (hero != null) DesktopPagePicture(account, hero, Shade.bottomHome, words, underRows = .88f) {
                if (listState.firstVisibleItemIndex > 0) 1f else listState.firstVisibleItemScrollOffset / (listState.layoutInfo.visibleItemsInfo.firstOrNull()?.size ?: 1).coerceAtLeast(1).toFloat()
            }
            val waiting = state.busy && !lost && state.homeRows.isEmpty()
            if (waiting) LoadingShapes(LoadingPage.Home)
            LazyColumn(Modifier.fillMaxSize().fadeUnderHeader(listState).probe("home"), state = listState,
                contentPadding = PaddingValues(bottom = 32.dp), verticalArrangement = Arrangement.spacedBy(ROW_GAP)) {
                item(key = "hero") {
                    Box(Modifier.fillMaxWidth().padding(horizontal = LocalPageInset.current)) {
                        if (hero != null) {
                            DesktopHeroWords(account, hero, Modifier.probe("home-heading"))
                            HeroButtons(hero, c, heading, Modifier.padding(top = heroButtons(), bottom = 18.dp).onFocusChanged { if (it.hasFocus && DesktopInputMode.keyboard) toTop.launch { listState.animateScrollToItem(0) } })
                        } else Box(Modifier.padding(top = HEADER_HEIGHT).alpha(if (waiting) 0f else 1f)) { CatalogHeading(tr("Home"), Modifier.catalogHeadingTarget(heading).probe("home-heading")) }
                        if (LocalWindowEdges.current.fullscreen && state.settings.look.clock) HomeClock(Modifier.align(Alignment.TopEnd).padding(top = 14.dp, end = (LocalWindowEdges.current.buttons - LocalPageInset.current).coerceAtLeast(0.dp)))
                    }
                }
                state.catalog.homeNotice?.let { item(key = "notice") { HomeNotice(it, state, c) } }
                if (!state.busy && !lost && state.homeRows.isEmpty()) item(key = "empty") {
                    EmptyPage(app.pictureshow.tvIcon("movies"), tr("Nothing to watch yet"), tr("Films and shows appear here once the server has them."), Modifier.fillMaxWidth().height(420.dp)) {
                        QuietButton(c::refreshHome, Modifier.controlFocus().probe("home-refresh")) { Text(tr("Refresh")) }
                    }
                }
                val rows = state.homeRows
                items(rows, key = { it.key }) { shelf ->
                    DesktopHomeShelf(state, c, account, shelf, page, heading.takeIf { shelf.key == rows.first().key }, frames, onAlong = { along = it }) { item ->
                        if (shelf.key == watching?.key) lastIndex = ids.indexOf(item.id).coerceAtLeast(0)
                        rowKey = shelf.key
                        cardId = item.id
                    }
                }
                if (state.catalog.preferences != null && rows.isNotEmpty()) item(key = "edit") {
                    // For translators: a button: choose which rows the Home page has, and their order.
                    QuietButton(c::openHomeEditor, Modifier.padding(start = LocalPageInset.current).controlFocus().probe("home-customize"), enabled = canOpenHomeEditor(true)) { Text(tr("Edit Home")) }
                }
            }
            VerticalScrollbar(rememberScrollbarAdapter(listState), Modifier.align(Alignment.CenterEnd).fillMaxHeight().padding(top = HEADER_HEIGHT, bottom = 4.dp, end = 2.dp))
        }
    }
}

/** A lane keeps six dp above and below its cards for the keyboard's ring; these make up the rest of the look's distances. */
internal val HEADING_GAP = WideLook.headingToCards - 6.dp
internal val ROW_GAP = WideLook.rowToRow - 2.dp

/** Chosen by a mouse that stays: one on its way to the buttons above crosses other cards, and must not change what they are for. */
@OptIn(ExperimentalComposeUiApi::class)
internal fun Modifier.restingMouse(chosen: () -> Unit): Modifier = composed {
    var over by remember { mutableStateOf(false) }
    val now by rememberUpdatedState(chosen)
    if (over) LaunchedEffect(Unit) { delay(350); now() }
    onPointerEvent(PointerEventType.Enter) { if (DesktopInputMode.moved) over = true }.onPointerEvent(PointerEventType.Move) { if (DesktopInputMode.moved) over = true }.onPointerEvent(PointerEventType.Exit) { over = false }
}

/** What to do with the title in the picture. */
@Composable
private fun HeroButtons(item: MediaItem, c: DesktopController, above: CatalogHeadingTarget, modifier: Modifier) = Row(modifier, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
    // Up from the first row comes here, to the button that does what most people came for.
    DisposableEffect(above) { above.attached = true; onDispose { above.attached = false } }
    val first = Modifier.focusRequester(above.requester).focusProperties { up = FocusRequester.Cancel }
    if (item.playsFromCard()) MainButton(if (item.isResumable) tr("Resume") else tr("Play"), app.pictureshow.touchActionIcon("play"), first.probe("hero-play")) { c.play(item) }
    QuietButton({ c.open(item) }, (if (item.playsFromCard()) Modifier.focusProperties { up = FocusRequester.Cancel } else first).height(WideLook.buttonHeight).controlFocus().probe("hero-details")) {
        Icon(app.pictureshow.playerActionIcon("info"), null, Modifier.size(WideLook.buttonIcon))
        Text(tr("Details"), Modifier.padding(start = WideLook.buttonIconGap))
    }
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun DesktopHomeShelf(
    state: DesktopState, c: DesktopController, account: Account, row: HomeRow, page: Dp,
    up: CatalogHeadingTarget?, frames: DesktopHomeFrames, onAlong: (Boolean) -> Unit, onSelect: (MediaItem) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(HEADING_GAP)) {
        HomeRowHeading(row, state, c)
        CatalogLane(row.key, row.items.firstOrNull()?.id, up, Modifier.testTag("row:${row.key}")) {
            val watching = row.key == "watching" || row.key == "resume"
            val list = rememberLazyListState()
            val pageKey = LocalDesktopPage.current
            var first by rememberSaveable { mutableStateOf<String?>(null) }
            var focused by remember { mutableStateOf(false) }
            var pastFirst by remember { mutableStateOf(false) }
            // On return the old card can receive focus before the fresh row arrives.
            // Only actual navigation on this visit should defer that update.
            var navigated by remember { mutableStateOf(false) }
            var scrolled by remember { mutableStateOf(false) }
            if (watching) {
                LaunchedEffect(focused, pastFirst, navigated, scrolled, list.canScrollBackward) {
                    onAlong((navigated && focused && pastFirst) || (scrolled && list.canScrollBackward))
                }
                DisposableEffect(Unit) { onDispose { onAlong(false) } }
                LaunchedEffect(row.items.firstOrNull()?.id) {
                    val ids = row.items.map { it.id }
                    if (watchingPlace(first, ids, null, 0, false).fromStart) {
                        list.scrollToItem(0)
                        if (focused || DesktopUiProbe.lastFocus[pageKey]?.startsWith("card:${row.key}:") == true) {
                            withFrameNanos { }
                            DesktopUiProbe.requestFocus["card:${row.key}:${ids.first()}"]?.requestFocus()
                        }
                    }
                    first = ids.firstOrNull()
                }
            }
            DesktopLane(Modifier.onFocusChanged {
                focused = it.hasFocus
                if (!focused) navigated = false
            }.onPreviewKeyEvent { event ->
                if (event.type == KeyEventType.KeyDown && (event.key == Key.DirectionLeft || event.key == Key.DirectionRight)) {
                    navigated = true
                }
                false
            }.onPointerEvent(PointerEventType.Scroll) { scrolled = true }
                .onPointerEvent(PointerEventType.Exit) { scrolled = false },
                state = list) {
                items(row.items, key = { it.id }) { item ->
                    val subtitle = homeSubtitle(row, item)
                    val spoken = catalogAnnouncement(item)
                    val extra = listOfNotNull(row.libraryNames[item.id], row.captions[item.id])
                        .filterNot { spoken.contains(it, ignoreCase = true) }
                    val wide = row.wide || row.library
                    val frame = if (row.key in setOf("watching", "resume") && !artworkWithheld(item)) resumeTrickplayTarget(item) else null
                    val people = row.key == "personal:people"
                    DesktopCard(item, account, wide, { onSelect(item); c.open(item) },
                        Modifier.width(if (people) WideLook.personWidth else if (wide) WideLook.wideCardWidth else WideLook.posterWidth)
                            .restingMouse { onSelect(item) }
                            .onFocusChanged { if (it.isFocused) { pastFirst = item.id != row.items.firstOrNull()?.id; onSelect(item) } }
                            .catalogLaneItem(item.id).probe("card:${row.key}:${item.id}"),
                        announcement = commas(listOf(spoken) + extra), tag = "card:${row.key}:${item.id}",
                        subtitle = subtitle, round = people, inWatching = row.key in WATCHING_ROWS,
                        artwork = when {
                            frame != null -> { modifier -> DesktopResumeArt(frames, account, item, frame, wide, modifier) }
                            else -> collageArtwork(item, account, wide, c)
                        })
                }
            }
        }
    }
}

/** A playlist's or library's card art, drawn from what it holds (BROWSE-09, CAT-20); null for every other card. */
internal fun collageArtwork(item: MediaItem, account: Account, wide: Boolean, c: DesktopController): (@Composable (Modifier) -> Unit)? {
    // Not shown: server image tag.
    val bare = item.type == "BoxSet" && item.imageTags["Primary"].isNullOrBlank()
    if (!hasCollage(item) && !bare) return null
    return { modifier ->
        BoxWithConstraints(modifier) {
            CatalogArtwork(item, account, wide, Modifier.matchParentSize())
            val refs = if (bare) rememberCollectionPosters(item, account, c) else rememberCollage(item, account, c.client, c.client)
            val pixels = with(LocalDensity.current) { maxWidth.roundToPx() }
            if (refs.isNotEmpty()) CollageArt(refs, account, pixels, Modifier.matchParentSize())
        }
    }
}

/** A collection nobody gave a picture shows the posters of its first four titles. */
@Composable
private fun rememberCollectionPosters(item: MediaItem, account: Account, c: DesktopController): List<ImageRef> {
    val refs by produceState(CollageCache.get(account.key, item.id).orEmpty(), account.key, item.id) {
        if (value.isNotEmpty()) return@produceState
        val inside = (c.client.items(account, BrowseQuery(item.id, limit = 12)) as? ClientResult.Success)?.value?.items ?: return@produceState
        // Not shown: server image tag.
        val posters = inside.mapNotNull { title -> title.imageTags["Primary"]?.takeIf(String::isNotBlank)?.let { ImageRef(title.id, "Primary", it) } }
        // Three would leave one of them tall and narrow.
        value = posters.take(if (posters.size >= 4) 4 else 1).also { CollageCache.put(account.key, item.id, it) }
    }
    return refs
}

/**
 * D-7 (CAT-18 on a keyboard): a Home or detail shelf is one arrow lane and one Tab stop.
 * Left and Right stop at the shelf's ends instead of leaving for the window header. Tab and Shift+Tab leave a
 * shelf in one press and land on the card focused there last (the first card before any). This is a roving Tab
 * stop: while a Tab search runs, each shelf offers exactly one candidate card. Arrows use focus properties, so
 * they hold whether they arrive through the window key handler's `moveFocus` or Compose's own key handling.
 */
internal class CatalogTabState {
    /** True only while a Tab press inside this scope runs its focus search. */
    var tabbing = false
    /** Each shelf's last-focused card, kept here because a shelf scrolled off the page is disposed. */
    val lastKeys = mutableMapOf<String, String>()
}
internal val LocalCatalogTab = compositionLocalOf<CatalogTabState?> { null }

/** Holds the page's Tab presses, so shelves inside it act as single Tab stops. */
@Composable
internal fun CatalogTabScope(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val tab = remember { CatalogTabState() }
    val focus = LocalFocusManager.current
    Box(modifier.onPreviewKeyEvent { e ->
        if (e.key != Key.Tab || e.isCtrlPressed || e.isMetaPressed || e.isAltPressed) return@onPreviewKeyEvent false
        if (e.type == KeyEventType.KeyDown) {
            tab.tabbing = true
            try { focus.moveFocus(if (e.isShiftPressed) FocusDirection.Previous else FocusDirection.Next) } finally { tab.tabbing = false }
        }
        true
    }) {
        CompositionLocalProvider(LocalCatalogTab provides tab) { content() }
    }
}

internal class CatalogLaneState(val id: String, val up: CatalogHeadingTarget?, private val tab: CatalogTabState?) {
    var hasFocus = false
    private var ownLastKey: String? = null
    var lastKey: String?
        get() = tab?.lastKeys?.get(id) ?: ownLastKey
        set(value) { ownLastKey = value; if (tab != null && value != null) tab.lastKeys[id] = value }
    val attached = mutableSetOf<String>()
    var firstKey: String? = null
}
internal val LocalCatalogLane = compositionLocalOf<CatalogLaneState?> { null }

/** A focusable page heading, so Up from the first shelf has a home above it (D-7). */
internal class CatalogHeadingTarget {
    val requester = FocusRequester()
    var attached = false
}

@Composable
internal fun Modifier.catalogHeadingTarget(target: CatalogHeadingTarget): Modifier {
    DisposableEffect(target) { target.attached = true; onDispose { target.attached = false } }
    return focusRequester(target.requester)
        // The header's Back and window icons are reached by Tab only, never by arrows from the page.
        .focusProperties { up = FocusRequester.Cancel; right = FocusRequester.Cancel }
        .controlFocus(RoundedCornerShape(8.dp))
        .focusable()
}

/** Up, Down and Right never leave a catalog page for the window header or the sidebar's foot; Left and Tab may. */
internal fun Modifier.catalogPage(): Modifier = focusProperties {
    onExit = {
        if (requestedFocusDirection == FocusDirection.Up || requestedFocusDirection == FocusDirection.Down || requestedFocusDirection == FocusDirection.Right) cancelFocusChange()
    }
}.focusGroup()

@Composable
internal fun CatalogLane(id: String, firstKey: String?, up: CatalogHeadingTarget? = null, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val tab = LocalCatalogTab.current
    val lane = remember(id, up, tab) { CatalogLaneState(id, up, tab) }
    lane.firstKey = firstKey
    Box(
        modifier
            .onFocusChanged { lane.hasFocus = it.hasFocus }
            .focusProperties {
                onExit = {
                    if (requestedFocusDirection == FocusDirection.Left || requestedFocusDirection == FocusDirection.Right) cancelFocusChange()
                }
            }
            .focusGroup()
    ) {
        CompositionLocalProvider(LocalCatalogLane provides lane) { content() }
    }
}

/** Joins a card to the enclosing [CatalogLane]; outside one it changes nothing. */
@Composable
internal fun Modifier.catalogLaneItem(key: String): Modifier {
    val lane = LocalCatalogLane.current ?: return this
    val tab = LocalCatalogTab.current
    val self = remember { object { var focused = false } }
    // Registered during composition, not in an effect: a shelf composed by the Tab search itself (beyond the
    // visible page) must already count its cards when the same search asks which one is the candidate.
    remember(lane, key) { lane.attached += key; key }
    DisposableEffect(lane, key) { onDispose { lane.attached -= key } }
    return onFocusChanged { self.focused = it.isFocused; if (it.isFocused) lane.lastKey = key }.focusProperties {
        if (tab?.tabbing == true) {
            val candidate = when {
                lane.hasFocus -> null
                lane.lastKey != null && lane.lastKey in lane.attached -> lane.lastKey
                lane.firstKey != null && lane.firstKey in lane.attached -> lane.firstKey
                else -> key
            }
            if (if (lane.hasFocus) !self.focused else candidate != key) canFocus = false
        }
        val heading = lane.up
        if (heading != null && heading.attached) up = heading.requester
    }
}

@Composable
internal fun ColumnScope.AllTitles(state: DesktopState, c: DesktopController) {
    val account = state.account ?: return
    val grid = rememberLazyGridState()
    val rows = rememberLazyListState()
    LaunchedEffect(state.library?.id, state.sortBy, state.descending, state.catalog.filters) { grid.scrollToItem(0); rows.scrollToItem(0) }
    LaunchedEffect(grid, state.items.size) { snapshotFlow { grid.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0 }.collect { if(it >= state.items.size-12 && !state.busy && state.items.size < state.total) c.loadMore() } }
    LaunchedEffect(rows, state.items.size) { snapshotFlow { rows.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0 }.collect { if(state.catalog.listView && it >= state.items.size-12 && !state.busy && state.items.size < state.total) c.loadMore() } }
    LibraryJumpEffect(state, c) { index -> if (state.catalog.listView) rows.scrollToItem(index) else grid.scrollToItem(index) }
    LibraryToolbar(state, c)
    val inset = LocalPageInset.current
    state.catalog.queueMessage?.let { Text(it, Modifier.padding(horizontal = inset).semantics { liveRegion = LiveRegionMode.Polite }.probe("queue-message")) }
    if (state.items.isEmpty()) {
        if (state.busy) LoadingShapes(LoadingPage.Grid, Modifier.weight(1f))
        else EmptyPage(app.pictureshow.tvIcon(app.pictureshow.libraryIconKind(state.library?.collectionType, state.library?.name.orEmpty())), libraryEmptyLine(state), "", Modifier.weight(1f).fillMaxWidth().probe("library-empty"),
            if (state.catalog.filters.active) ({ QuietButton({ c.setLibraryFilters(LibraryFilters()) }, Modifier.controlFocus().probe("library-empty:clear")) { Text(tr("Clear filters")) } }) else null)
        return
    }
    BoxWithConstraints(Modifier.weight(1f)) {
        val wide = state.catalog.wideView
        val card = (if (wide) WideLook.wideCardWidth else WideLook.posterWidth) * state.catalog.posterSize.scale
        Row(Modifier.fillMaxSize()) {
            Box(Modifier.weight(1f)) {
                val around = PaddingValues(start = inset, end = 20.dp, top = 6.dp, bottom = 32.dp)
                if (state.catalog.listView) {
                    LazyColumn(Modifier.fillMaxSize(), state = rows, contentPadding = PaddingValues(start = inset - 8.dp, end = 20.dp, bottom = 32.dp)) {
                        items(state.items, key = { it.id }) { item -> LibraryListRow(item, account, c) }
                    }
                    VerticalScrollbar(rememberScrollbarAdapter(rows), Modifier.align(Alignment.CenterEnd).fillMaxHeight().padding(vertical = 4.dp))
                } else {
                    LazyVerticalGrid(GridCells.Adaptive(card), state = grid, modifier = Modifier.fillMaxSize(), contentPadding = around, horizontalArrangement = Arrangement.spacedBy(16.dp), verticalArrangement = Arrangement.spacedBy(20.dp)) {
                        items(state.items, key = { it.id }) { item ->
                            DesktopCard(item, account, wide, { c.open(item) }, Modifier.probe("grid:${item.id}"), announcement = catalogAnnouncement(item), tag = "grid:${item.id}", artwork = collageArtwork(item, account, wide, c))
                        }
                    }
                    VerticalScrollbar(rememberScrollbarAdapter(grid), Modifier.align(Alignment.CenterEnd).fillMaxHeight().padding(vertical = 4.dp))
                }
            }
            LetterRail(state, c)
        }
    }
}

/** The episode row's one announcement: the shared card announcement (identity, Watched or Resume), then runtime. */
internal fun episodeRowAnnouncement(episode: MediaItem): String =
    commas(listOf(catalogAnnouncement(episode), runtimeLabel(episode.runTimeTicks)).filter(String::isNotBlank))

/** Source range belongs beside title metadata, independently of the current display's output. */
internal fun titleHdrTag(item: MediaItem): String? = item.mediaStreams.firstOrNull { it.type == MediaStreamType.Video }
    ?.takeUnless { it.videoRangeType == null || it.videoRangeType == VideoRangeType.Unknown || it.videoRangeType == VideoRangeType.SDR }
    ?.let { PlaybackFormatInformation.range(it.videoRangeType, it.dvProfile) }
