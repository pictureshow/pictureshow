/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)


package app.pictureshow.desktop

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
        if (!front) return@LaunchedEffect
        if (!lost) {
            delay(60_000)
            attempts = 0
            reloads = 0
        } else while (true) {
            delay(homeReachRetryMillis(attempts++))
            if (busy) continue
            val answer = c.client.me(account)
            if ((answer as? ClientResult.Failure)?.error?.kind == ErrorKind.NETWORK) reloads = 0
            else if (!busy && reloads < 3) {
                reloads++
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
        snapshotFlow { listState.layoutInfo.visibleItemsInfo.mapNotNull { it.key as? String }.filter { along || (it != "watching" && it != "resume") }.toSet() }
            .collect { c.homeViewport(account.key, it) }
    }
    DisposableEffect(account.key) { onDispose { c.homeViewport(account.key, emptySet()) } }
    CatalogTabScope(Modifier.fillMaxSize()) {
        BoxWithConstraints(Modifier.fillMaxSize().catalogPage()) {
            val heroHeight = (maxHeight * .26f).coerceIn(92.dp, 180.dp)
            Column(Modifier.fillMaxSize()) {
                Column(Modifier.fillMaxWidth().padding(start = 24.dp, end = 36.dp, top = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    HomeHeadingRow(state, c, Modifier.catalogHeadingTarget(heading).probe("home-heading"))
                    if (hero != null) DesktopHomeHero(account, hero, heroHeight)
                }
                Box(Modifier.weight(1f)) {
                    LazyColumn(Modifier.fillMaxSize().padding(end = 12.dp).probe("home"), state = listState,
                        contentPadding = PaddingValues(horizontal = 24.dp, vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(16.dp)) {
                        if (!state.busy && !lost && state.homeRows.isEmpty()) item { Text("Nothing to show yet. Add media in Jellyfin, then refresh."); InlineTextAction("Refresh", "home-refresh", c::refreshHome) }
                        val rows = state.homeRows
                        items(rows, key = { it.key }) { shelf ->
                            DesktopHomeShelf(state, c, account, shelf, heading.takeIf { shelf.key == rows.first().key }, frames, onAlong = { along = it }) { item ->
                                if (shelf.key == watching?.key) lastIndex = ids.indexOf(item.id).coerceAtLeast(0)
                                rowKey = shelf.key
                                cardId = item.id
                            }
                        }
                    }
                    VerticalScrollbar(rememberScrollbarAdapter(listState), Modifier.align(Alignment.CenterEnd).fillMaxHeight())
                }
            }
        }
    }
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun DesktopHomeShelf(
    state: DesktopState, c: DesktopController, account: Account, row: HomeRow,
    up: CatalogHeadingTarget?, frames: DesktopHomeFrames, onAlong: (Boolean) -> Unit, onSelect: (MediaItem) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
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
            LazyRow(Modifier.onFocusChanged {
                focused = it.hasFocus
                if (!focused) navigated = false
            }.onPreviewKeyEvent { event ->
                if (event.type == KeyEventType.KeyDown && (event.key == Key.DirectionLeft || event.key == Key.DirectionRight)) {
                    navigated = true
                }
                false
            }.onPointerEvent(PointerEventType.Scroll) { scrolled = true }
                .onPointerEvent(PointerEventType.Exit) { scrolled = false },
                state = list, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                items(row.items, key = { it.id }) { item ->
                    val subtitle = homeSubtitle(row, item)
                    val spoken = catalogAnnouncement(item)
                    val extra = listOfNotNull(row.libraryNames[item.id], row.captions[item.id])
                        .filterNot { spoken.contains(it, ignoreCase = true) }
                    val wide = row.wide || row.library
                    val frame = if (row.key in setOf("watching", "resume") && !artworkWithheld(item)) resumeTrickplayTarget(item) else null
                    CatalogCard(item, account, wide, { onSelect(item); c.open(item) },
                        Modifier.width(if (wide) 232.dp else 156.dp)
                            .onPointerEvent(PointerEventType.Enter) { onSelect(item) }
                            .onFocusChanged { if (it.isFocused) { pastFirst = item.id != row.items.firstOrNull()?.id; onSelect(item) } }
                            .catalogLaneItem(item.id).focusOutline().probe("card:${row.key}:${item.id}"),
                        announcement = (listOf(spoken) + extra).joinToString(", "), tag = "card:${row.key}:${item.id}",
                        subtitle = subtitle,
                        artwork = when {
                            frame != null -> { modifier -> DesktopResumeArt(frames, account, item, frame, wide, modifier) }
                            row.key == "personal:people" -> { _ ->
                                CatalogArtwork(item, account, false, Modifier.fillMaxWidth().aspectRatio(1f)
                                    .padding(8.dp).clip(androidx.compose.foundation.shape.CircleShape))
                            }
                            else -> collageArtwork(item, account, wide, c)
                        })
                }
            }
        }
    }
}

/** A playlist's or library's card art, drawn from what it holds (BROWSE-09, CAT-20); null for every other card. */
internal fun collageArtwork(item: MediaItem, account: Account, wide: Boolean, c: DesktopController): (@Composable (Modifier) -> Unit)? {
    if (!hasCollage(item)) return null
    return { modifier ->
        BoxWithConstraints(modifier) {
            CatalogArtwork(item, account, wide, Modifier.matchParentSize())
            val refs = rememberCollage(item, account, c.client, c.client)
            val pixels = with(LocalDensity.current) { maxWidth.roundToPx() }
            if (refs.isNotEmpty()) CollageArt(refs, account, pixels, Modifier.matchParentSize())
        }
    }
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
    state.catalog.queueMessage?.let { Text(it, Modifier.semantics { liveRegion = LiveRegionMode.Polite }.probe("queue-message")) }
    if (state.items.isEmpty() && !state.busy) Text(libraryEmptyLine(state), Modifier.probe("library-empty"))
    Row(Modifier.weight(1f)) {
        Box(Modifier.weight(1f)) {
            if (state.catalog.listView) {
                LazyColumn(Modifier.fillMaxSize().padding(end = 20.dp), state = rows, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(state.items, key = { it.id }) { item -> LibraryListRow(item, account, c) }
                }
                VerticalScrollbar(rememberScrollbarAdapter(rows), Modifier.align(Alignment.CenterEnd).fillMaxHeight())
            } else {
                LazyVerticalGrid(GridCells.FixedSize(156.dp), state = grid, modifier = Modifier.fillMaxSize().padding(end = 20.dp), horizontalArrangement = Arrangement.spacedBy(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    items(state.items, key = { it.id }) { item -> CatalogCard(item,account,false,{c.open(item)},Modifier.focusOutline().probe("grid:${item.id}"), announcement = catalogAnnouncement(item), tag = "grid:${item.id}", artwork = collageArtwork(item, account, false, c)) }
                }
                VerticalScrollbar(rememberScrollbarAdapter(grid), Modifier.align(Alignment.CenterEnd).fillMaxHeight())
            }
        }
        LetterRail(state, c)
    }
}


@Composable
internal fun DetailPage(state: DesktopState, c: DesktopController) {
    val item = state.detail ?: return
    val account = state.account ?: return
    BoxWithConstraints(Modifier.fillMaxSize()) {
    // Detail content width excludes the persistent sidebar and top chrome; this
    // breakpoint corresponds to a full window around 1440 dp wide.
    val expansive = maxWidth >= 1120.dp
    val compact = maxWidth < 740.dp || LocalDensity.current.fontScale >= 1.6f
    val bannerHeight = minOf(260.dp, maxWidth * .44f, maxHeight * .38f)
    var selection by rememberSaveable(item.id, stateSaver = DesktopSelectionSaver) { mutableStateOf(DesktopSelection()) }
    var more by remember(item.id) { mutableStateOf(false) }
    val detailState = rememberLazyListState()
    Box(Modifier.fillMaxSize()) {
    CatalogTabScope(Modifier.fillMaxSize()) {
    LazyColumn(Modifier.fillMaxSize().padding(end = 20.dp).probe("detail"), state = detailState, contentPadding = PaddingValues(start = if (expansive) 40.dp else 24.dp, top = if (expansive) 40.dp else 24.dp, end = if (expansive) 40.dp else 24.dp, bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(24.dp)) {
        item {
            val base = MaterialTheme.colorScheme.surface
            Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(base)) {
                val art = Modifier.fillMaxWidth().then(if (compact) Modifier.height(bannerHeight) else Modifier.matchParentSize())
                key(item.id) {
                    if (heroBackdrop(item) != null) DesktopHomeBackdrop(account, item, art)
                    else CatalogArtwork(item, account, true, art)
                }
                Box(art.background(if (compact) androidx.compose.ui.graphics.Brush.verticalGradient(listOf(Color.Transparent, base))
                    else androidx.compose.ui.graphics.Brush.horizontalGradient(listOf(base, base.copy(alpha = .93f), base.copy(alpha = .10f)))))
                Column(Modifier.fillMaxWidth(if (compact) 1f else .61f).padding(start = 16.dp, end = 16.dp,
                    top = if (compact) (bannerHeight - 78.dp).coerceAtLeast(8.dp) else 32.dp, bottom = 24.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    DesktopTitle(item, account, selection, state)
                    // PLAY-17: the return from a viewing that played to its end says so, above the actions.
                    state.finished?.takeIf { it.itemId == item.id }?.let { Text(it.line, Modifier.semantics { liveRegion = LiveRegionMode.Polite }.probe("finished")) }
                    FlowRow(horizontalArrangement=Arrangement.spacedBy(12.dp),verticalArrangement=Arrangement.spacedBy(8.dp)) {
                        LaunchedEffect(state.returnFocus, state.busy, item.id) { if (state.returnFocus == "play" && !state.busy) { withFrameNanos { }; DesktopUiProbe.requestFocus["play"]?.requestFocus(); c.returnFocusDone() } }
                        val target = if (item.type == "Series") state.seriesNext else detailPlayItem(item, emptyList(), state.episodes)
                        val (playLabel, playFromStart) = if (item.type in setOf("Series", "Season"))
                            detailPrimaryLabel(item, target) to false else desktopDetailPlay(item, state.finished)
                        val resume = target?.takeUnless { playFromStart }?.let(::resumeProgress)
                        Button(onClick={c.play(item, playFromStart, selection = selection)},enabled=!state.busy && !item.isMissing,modifier = Modifier.widthIn(min = 180.dp).controlFocus().heightIn(min=48.dp).probe("play")) {
                            Column(Modifier.width(IntrinsicSize.Max).semantics { resume?.remaining?.let { stateDescription = it } }) {
                                Text(playLabel)
                                if (resume != null) LinearProgressIndicator(progress = { resume.fraction }, modifier = Modifier.fillMaxWidth().height(3.dp))
                            }
                        }
                        if(resume != null) OutlinedButton(onClick={c.play(item,true, selection = selection)},modifier = Modifier.controlFocus().heightIn(min=48.dp).probe("play-start")) { Text("Play from start") }
                        TextButton(onClick = { more = !more }, modifier = Modifier.controlFocus()) { Text(if (more) "Less" else "More…") }
                    }
                    TitleTracks(item, selection) { selection = it }
                    FlowRow(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                        DesktopTooltip(if (item.isWatched) "Mark unwatched" else "Mark watched") {
                            IconToggleButton(checked = item.isWatched, onCheckedChange = { c.toggleWatched() }, modifier = Modifier.controlFocus().probe("watched").semantics { contentDescription = "Watched"; stateDescription = if (item.isWatched) "Watched" else "Not watched" }) {
                                Icon(if (item.isWatched) DesktopGlyph.Watched else DesktopGlyph.WatchedOutline, contentDescription = null, tint = if (item.isWatched) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                        DesktopTooltip(if (item.userData.isFavorite) "Remove favorite" else "Add to favorites") {
                            IconToggleButton(checked = item.userData.isFavorite, onCheckedChange = { c.toggleFavorite() }, modifier = Modifier.controlFocus().probe("favorite").semantics { contentDescription = "Favorite"; stateDescription = if (item.userData.isFavorite) "Favorite" else "Not favorite" }) {
                                Icon(if (item.userData.isFavorite) DesktopGlyph.Favorite else DesktopGlyph.FavoriteOutline, contentDescription = null, tint = if (item.userData.isFavorite) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                        }
                    }
                    // OFF-04a: this title's own download, and the way to start one (OFF-01).
                    val offlineState by c.offline.state.collectAsState()
                    if (more) {
                        if (item.type in setOf("Series", "Season")) OutlinedButton(
                            onClick = { c.play(item, true, returnToOpener = true, allEpisodes = true) }, enabled = !state.busy,
                            modifier = Modifier.controlFocus()) { Text("Play all from episode one") }
                        if (!item.isFolder && item.type in DESKTOP_REMOTE_VIDEO_TYPES + "Audio") DesktopPlayOnButton(c, item)
                        DesktopDetailDownload(item, offlineState, c.offline)
                    }
                    detailTagline(item)?.let { Text(it, fontStyle = androidx.compose.ui.text.font.FontStyle.Italic) }
                    item.overview?.let { Text(it, Modifier.widthIn(max = 640.dp), style=MaterialTheme.typography.bodyLarge,
                        maxLines = if (more) Int.MAX_VALUE else 4, overflow = TextOverflow.Ellipsis) }
                    val credits = (item.genres + listOfNotNull(detailCreditsLine(item.people))).joinToString(" · ")
                    if (credits.isNotBlank()) Text(credits, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        if(state.seasons.isNotEmpty()) item {
            Column(verticalArrangement=Arrangement.spacedBy(12.dp)) {
                CatalogHeading("Seasons",section=true)
                CatalogLane("seasons", state.selectedSeason?.id ?: state.seasons.firstOrNull()?.id) { DesktopShelf(10) { items(state.seasons, key={it.id}) { s -> FilterChip(selected=state.selectedSeason?.id==s.id,onClick={c.selectSeason(s)},label={Text(s.name)},modifier=Modifier.catalogLaneItem(s.id).probe("season:${s.id}")) } } }
            }
        }
        if(state.episodes.isNotEmpty()) item { CatalogHeading("Episodes",section=true) }
        items(state.episodes,key={it.id}) { episode ->
            // D-10 (CAT-02): an episode row shows and announces watched and resume state, as catalog cards do.
            OutlinedCard(onClick={c.detail(episode)},modifier=Modifier.fillMaxWidth().focusOutline().probe("episode:${episode.id}").semantics(mergeDescendants = true) { contentDescription = episodeRowAnnouncement(episode) }) {
                Row(Modifier.padding(12.dp).clearAndSetSemantics {},horizontalArrangement=Arrangement.spacedBy(20.dp),verticalAlignment=Alignment.CenterVertically) {
                    Box(Modifier.width(160.dp).height(90.dp).clip(RoundedCornerShape(6.dp))) {
                        CatalogArtwork(episode,account,true,Modifier.fillMaxSize())
                        CatalogWatchedBadge(episode, Modifier.align(Alignment.TopEnd).padding(6.dp))
                        CatalogResumeBar(episode, modifier = Modifier.align(Alignment.BottomStart).height(4.dp))
                    }
                    Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(6.dp)) { Text("${episodeLabel(episode)} · ${episode.name}",style=MaterialTheme.typography.titleMedium); Text(episode.overview.orEmpty(),maxLines=2,overflow=TextOverflow.Ellipsis,color=MaterialTheme.colorScheme.onSurfaceVariant) }
                    Text(runtimeLabel(episode.runTimeTicks))
                }
            }
        }
        item(key = "title-rows") { TitleRows(item, account, c, selection) }
        item(key = "discovery") { DetailDiscoveryRows(state, c) }
    }
    }
    VerticalScrollbar(rememberScrollbarAdapter(detailState), Modifier.align(Alignment.CenterEnd).fillMaxHeight())
    }
    }
}

/** The episode row's one announcement: the shared card announcement (identity, Watched or Resume), then runtime. */
internal fun episodeRowAnnouncement(episode: MediaItem): String =
    listOf(catalogAnnouncement(episode), runtimeLabel(episode.runTimeTicks)).filter(String::isNotBlank).joinToString(", ")

/** Source range belongs beside title metadata, independently of the current display's output. */
internal fun titleHdrTag(item: MediaItem): String? = item.mediaStreams.firstOrNull { it.type == MediaStreamType.Video }
    ?.let { PlaybackFormatInformation.range(it.videoRangeType, it.dvProfile) }
    ?.takeUnless { it == "SDR" || it == "Not reported" }
