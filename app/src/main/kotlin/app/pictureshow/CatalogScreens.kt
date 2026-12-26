/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import androidx.activity.compose.BackHandler
import androidx.activity.compose.ReportDrawnWhen
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.gestures.ScrollableState
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed as gridItemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.onFocusedBoundsChanged
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameMillis
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.focus.focusTarget
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.findRootCoordinates
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.semantics.traversalIndex
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.offset
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import androidx.tv.material3.Card
import androidx.tv.material3.Icon
import androidx.tv.material3.LocalTextStyle
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import app.pictureshow.core.Account
import app.pictureshow.core.GRID_HOLD_CAP_MILLIS
import app.pictureshow.core.GridSorts
import app.pictureshow.core.GridVerticalMove
import app.pictureshow.core.JUMP_LETTERS
import app.pictureshow.core.MediaItem
import app.pictureshow.core.UNBOUNDED_TITLE_FONT_SCALE
import app.pictureshow.core.blurHashFor
import app.pictureshow.core.cardImage
import app.pictureshow.core.gridHoldRelease
import app.pictureshow.core.gridPositionLabel
import app.pictureshow.core.gridStripDetail
import app.pictureshow.core.gridVerticalMove
import app.pictureshow.core.heroLogo
import app.pictureshow.core.homeHeroShowsFacts
import app.pictureshow.core.homeHeroSummary
import app.pictureshow.core.homeUnreachableDownloadsText
import app.pictureshow.core.imageUrl
import app.pictureshow.core.isEmptyContainer
import app.pictureshow.core.isMissing
import app.pictureshow.core.isWatched
import app.pictureshow.core.jumpLetter
import app.pictureshow.core.runtimeLabel
import app.pictureshow.core.sortDirectionLabel
import app.pictureshow.core.summaryWithoutLinks
import app.pictureshow.core.tr
import app.pictureshow.core.trIn
import app.pictureshow.tv.Button
import app.pictureshow.tv.CountBadge
import app.pictureshow.tv.PictureCard
import app.pictureshow.tv.PictureShape
import app.pictureshow.tv.ProgressLine
import app.pictureshow.tv.WatchedBadge
import app.pictureshow.tv.pictureFocus
import app.pictureshow.tv.toScreenEdges
import app.pictureshow.ui.DarkLook
import app.pictureshow.ui.TvLook
import app.pictureshow.ui.TvType
import app.pictureshow.ui.rememberPictureInMemory
import coil3.compose.AsyncImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

internal val CatalogBackground = DarkLook.page
internal val CatalogMuted = DarkLook.second
private val HEADER_ROWS = setOf("account", "search", "favorites", "settings", "live-tv", "requests", "customize", "profile")

/** The TV home header (account, Search, Settings, Requests, Downloads); it scrolls sideways when the actions outgrow the screen. */
/** How long Home may load with nothing on it before its account buttons are drawn. */
private const val HOME_ACTIONS_DELAY_MS = 3_000L

internal const val HOME_ACTIONS_TAG = "home:actions"

/** HOME-20: how long focus rests on a card before the hero changes to it. */
internal const val HOME_HERO_SETTLE_MILLIS = 140L

// HOME-22/25/28: logo, facts and two lines of summary, then room for a shelf of posters whole with its heading.
private val HOME_HERO_HEIGHT = 212.dp
private val HOME_HERO_TOP = 33.dp
private val HOME_HERO_HEIGHT_LARGE_TYPE = 96.dp

// The title page's hero ends, logo and all, 230 dp down; larger type gives up empty picture so the buttons stay on screen.
private val DETAIL_TOP = 32.dp
private val DETAIL_HERO_HEIGHT = 230.dp - DETAIL_TOP
private val DETAIL_HERO_LARGE_TYPE = 140.dp
private val DETAIL_TITLE_WIDTH = 600.dp

/** As far as [HeroShade.TITLE] darkens the picture for words that start at the page's edge. */
private val DETAIL_SHADED_WIDTH = 400.dp
private val HOME_INSET = TvLook.marginBesideMenu - RailCollapsedWidth

private const val LIBRARY_HERO = "LibraryHero"

/** What a film's page says about a change it can't make yet. A notice is taken down by which of these it is, so each is written once. */
private val changesLater get() = tr("Changes will be available when loading finishes.")
private val changeNotSaved get() = tr("The request could not be saved. Reload the item and try again.")
private val reloadFirst get() = tr("Reload the item before changing it.")

/**
 * CAT-20: a library over the wide picture its tile shows, which came from this viewer's own read; the server's picture of a
 * library stays withheld (ACCESS-01). Null for anything else, and for a library whose tile has no wide picture (yet).
 */
internal fun libraryHero(item: MediaItem, account: Account): MediaItem? {
    if (app.pictureshow.core.libraryArtQuery(item) == null) return null
    val art = app.pictureshow.ui.CollageCache.get(account.key, item.id)?.firstOrNull { it.type == "Backdrop" } ?: return null
    return MediaItem(
        item.id,
        item.name,
        type = LIBRARY_HERO,
        parentBackdropItemId = art.itemId,
        parentBackdropImageTags = listOf(art.tag)
    )
}

/** Holds the focused Home card outside CatalogHome's composition scope so D-pad travel doesn't recompose every shelf. */
private class HomeHeroState {
    var candidate by mutableStateOf<MediaItem?>(null)

    /** HOME-29: the card the hero changes to, as one unit — the title and the backdrop read the same switch. */
    val hero = HeroSwitchState()

    /** Focus rested on [item]: [candidate] feeds ReportDrawnWhen, [hero] keeps the art and the title together. */
    fun focus(item: MediaItem, fallback: MediaItem?) {
        candidate = item
        hero.focus(item, fallback)
    }
}

@Composable
private fun rememberHomeHeroShown(heroState: HomeHeroState, rows: List<app.pictureshow.core.HomeRow>, fallback: MediaItem?): MediaItem? {
    ReportDrawnWhen { heroState.candidate != null }
    return heroState.hero.shown?.let { shown ->
        if (shown.type == LIBRARY_HERO) shown else rows.firstNotNullOfOrNull { row -> row.items.firstOrNull { it.id == shown.id } } ?: shown
    }
        ?: fallback
}

@Composable
private fun BoxScope.HomeHeroBackdropLayer(
    heroState: HomeHeroState,
    rows: List<app.pictureshow.core.HomeRow>,
    fallback: MediaItem?,
    account: Account,
    music: HomeMusic?
) {
    val heroShown = rememberHomeHeroShown(heroState, rows, fallback)
    HeroBackdrop(
        heroShown,
        account,
        CatalogBackground,
        Modifier.fillMaxSize()
            .testTag("home:backdrop"),
        settleMillis = 0,
        readyMillis = HERO_SWITCH_READY_MILLIS,
        fadeMillis = HERO_SWITCH_FADE_MILLIS,
        switch = heroState.hero
    )
    if (music != null && heroShown?.id == HOME_MUSIC_ID) {
        HomeMusicWash(
            music,
            account,
            { heroState.hero.fade },
            Modifier.fillMaxSize()
        )
    }
}

@Composable
private fun HomeHeroHeaderBlock(
    heroState: HomeHeroState,
    rows: List<app.pictureshow.core.HomeRow>,
    fallback: MediaItem?,
    account: Account,
    handoff: Boolean,
    music: HomeMusic?,
    arriving: Boolean
) {
    val heroShown = rememberHomeHeroShown(heroState, rows, fallback)
    val largeType = LocalDensity.current.fontScale > UNBOUNDED_TITLE_FONT_SCALE
    Box(
        Modifier.fillMaxWidth().height(if (largeType) HOME_HERO_HEIGHT_LARGE_TYPE else HOME_HERO_HEIGHT)
            .padding(start = HOME_INSET, top = if (largeType) 12.dp else HOME_HERO_TOP, end = 48.dp)
            // Whatever a long title or a large font adds is cut here, never drawn over the shelf below.
            .clipToBounds()
            .catalogFocusTarget(!handoff).testTag("home:hero"),
        contentAlignment = Alignment.TopStart
    ) {
        if (heroShown?.id == HOME_MUSIC_ID) {
            music?.let {
                HomeMusicHero(it, heroState.hero.fade, largeType, Modifier.fillMaxWidth(.5f).padding(top = if (largeType) 0.dp else 12.dp))
            }
        } else if (heroShown != null) {
            val subtitle = heroSubtitle(heroShown).takeUnless { largeType }
            HeroTitleBlock(
                heroShown,
                account,
                Modifier.width(TvLook.textWidth),
                summaryLines = if (largeType) 0 else 2,
                logoHeight = if (largeType) 36.dp else TvLook.homeLogo.maxHeight,
                subtitle = subtitle,
                compact = largeType,
                summary = homeHeroSummary(heroShown),
                titleMaxLines = 1,
                showFacts = homeHeroShowsFacts(heroShown, System.currentTimeMillis()),
                logoReady = heroLogo(heroShown)?.let { heroState.hero.image(it) } != null,
                switch = heroState.hero
            )
        } else if (!arriving) {
            CatalogHeading("Pictureshow")
        }
    }
}

/** What a TV shows for the second or so its first Home takes: the shapes of the shelves that are coming, where they will be. */
@Composable
private fun HomeArriving(modifier: Modifier) = ArrivingShapes(Arriving.Shelves, tr("Loading your home…"), tv = true, modifier)

/** The hero's second line: an episode's own name under its series' logo or name. */
internal fun heroSubtitle(item: MediaItem): String? =
    if (item.type == "Episode" && item.seriesName != null) app.pictureshow.core.episodeTitle(item) else null

/** Each navigation entry owns its saveable focus identity and lazy-list scroll positions. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun CatalogHome(
    state: CatalogHomeState,
    account: Account,
    onOpen: (MediaItem) -> Unit,
    onRetry: () -> Unit,
    onSwitchUser: () -> Unit,
    onSignOut: () -> Unit,
    onResume: () -> Unit = {},
    onSearch: () -> Unit = {},
    onSettings: () -> Unit = {},
    onCustomize: (() -> Unit)? = null,
    onDownloads: (() -> Unit)? = null,
    onWatchDownloads: (() -> Unit)? = null,
    /** SHELL-01 display name; null hides the server line (a lone server whose name is a machine id). */
    serverLabel: String? = account.server.name,
    onLiveTv: () -> Unit = {},
    /** HOME-24: false when the server has no tuner, which drops Live TV from the rail. */
    liveTv: Boolean = true,
    /** Seerr's Discover and Requests; null (not connected to Seerr) hides the button. */
    onRequests: (() -> Unit)? = null,
    /** View 26: Favorites destination in the navigation rail. */
    onFavorites: (() -> Unit)? = null,
    /** F1c, HOME-30: whether the viewer is along Continue watching with Home in front, so a change to it waits. */
    onWatchingInView: (Boolean) -> Unit = {},
    onHeaderSettings: (() -> Unit)? = null,
    onRowsInView: (Set<String>) -> Unit = {},
    /** MUS-14: the playing or paused song's card in the first row; null when nothing is queued or it was put away. */
    music: HomeMusic? = null
) {
    val requestsLabel = tr("Requests")
    val homeLifecycle by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    // Navigation supplies this destination's lifecycle, so Back refreshes without restarting the Activity.
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        StartupProbe.first("home:resumed")
        onResume()
    }
    var selectedRow by rememberSaveable { mutableStateOf("") }
    var selectedItem by rememberSaveable { mutableStateOf("") }
    var selectedRowIndex by rememberSaveable { mutableStateOf(0) }
    var rowSelections by rememberSaveable { mutableStateOf(mapOf<String, String>()) }
    var rowPositions by rememberSaveable { mutableStateOf(mapOf<String, Int>()) }
    val videoRows = state.rows.filter { it.items.isNotEmpty() }
    val musicHost = videoRows.musicRow()
    var musicShown by rememberSaveable { mutableStateOf(false) }
    // It never moves the card under the remote: a song that starts while the viewer is along the row waits until they leave it.
    val inTheWay = !musicShown && musicHost != null && selectedRow == musicHost.key && (rowPositions[musicHost.key] ?: 0) > 0
    val homeMusic = music?.takeIf { !inTheWay && (musicHost != null || (!state.loading && !state.settling)) && videoRows.isNotEmpty() }
    SideEffect { musicShown = homeMusic != null }
    val rows = videoRows.withMusic(homeMusic)
    if (rows.isNotEmpty()) StartupProbe.first("home:compose-rows")
    // HOME-30: what was just watched is first in Continue watching, and Home shows it there. The viewer is "along" the
    // row only once they have pressed a key since Home came to the front and their focus is past its first card.
    var engaged by remember { mutableStateOf(false) }
    SideEffect { if (homeLifecycle != Lifecycle.State.RESUMED) engaged = false }
    var seenWatchingFirst by rememberSaveable { mutableStateOf<String?>(null) }
    val watchingRow = rows.firstOrNull { it.key == "watching" || it.key == "resume" }
    val watchingIds = watchingRow?.items?.map(MediaItem::id).orEmpty()
    val alongWatching = homeLifecycle == Lifecycle.State.RESUMED &&
        engaged &&
        watchingRow != null &&
        selectedRow == watchingRow.key &&
        (rowPositions[watchingRow.key] ?: 0) > 0
    val watchingPlace = watchingRow?.let {
        app.pictureshow.core.watchingPlace(seenWatchingFirst, watchingIds, rowSelections[it.key], rowPositions[it.key] ?: 0, alongWatching)
    }
    val watchingFromStart = watchingRow != null && watchingPlace?.fromStart == true
    // The place Home restores and moves to: from the row's start when what it shows first has changed.
    val placeSelections = if (watchingFromStart) rowSelections + (watchingRow.key to watchingIds.first()) else rowSelections
    val placePositions = if (watchingFromStart) rowPositions + (watchingRow.key to 0) else rowPositions
    val list = rememberLazyListState()
    val currentRowsInView by rememberUpdatedState(onRowsInView)
    val currentWatchingInView by rememberUpdatedState(onWatchingInView)
    LaunchedEffect(homeLifecycle, list) {
        if (homeLifecycle == Lifecycle.State.RESUMED) {
            snapshotFlow { list.layoutInfo.visibleItemsInfo.mapNotNull { it.key as? String }.toSet() }.collect { keys ->
                currentRowsInView(keys)
            }
        }
    }
    DisposableEffect(homeLifecycle) {
        onDispose {
            currentRowsInView(emptySet())
            currentWatchingInView(false)
        }
    }
    var restored by remember { mutableStateOf(false) }
    // The remote is on a shelf, rather than in the rail; and a shelf's card is about to get it back (see cardLeft).
    var onShelves by remember { mutableStateOf(false) }
    var refocusing by remember { mutableStateOf(false) }
    val search = remember { FocusRequester() }
    var initialNavigation by remember { mutableStateOf(false) }
    val returning = remember {
        if (BuildConfig.DEBUG) {
            android.util.Log.d(
                "CatalogFocus",
                // Not shown: for the log.
                "home-entry saved=${selectedRow.isNotEmpty()} " +
                    "header=${selectedRow.takeIf { it in HEADER_ROWS } ?: "card"} " +
                    // Not shown: for the log.
                    "rowIndex=$selectedRowIndex rows=${rows.size} loading=${state.loading}"
            )
        }
        selectedRow.isNotEmpty()
    }
    val restoreRowIndex = rows.indexOfFirst { it.key == selectedRow }.takeIf { it >= 0 }
        ?: selectedRowIndex.coerceIn(0, rows.lastIndex.coerceAtLeast(0))
    val restoreRow = rows.getOrNull(restoreRowIndex)
    val restoreItem = restoreRow?.items?.let { items ->
        items.firstOrNull { it.id == placeSelections[restoreRow.key] }
            ?: items[(placePositions[restoreRow.key] ?: 0).coerceIn(0, items.lastIndex)]
    }
    // A new try after an error keeps the error's buttons while the remote is on one of them. Taken away under it, the
    // remote fell to the rail's first entry, the account, and Home took that for the viewer's choice (rc71, on a TV).
    val reach = rememberServerReach(state.unreachable, account.server)
    val errorText = when {
        // HOME-09: why the server can't be read, and that what the page still shows is from earlier.
        state.unreachable && (rows.isNotEmpty() || onHeaderSettings == null) -> app.pictureshow.core.homeNotice(
            true,
            state.error,
            rows.isNotEmpty(),
            onWatchDownloads != null,
            account.server.name,
            reach,
            thisDevice(touch = false)
        ).text
        onWatchDownloads != null && onHeaderSettings == null -> homeUnreachableDownloadsText
        else -> state.error
    }
    var onErrorAction by remember { mutableStateOf(false) }
    val heldError = remember { HeldHomeError() }
    val askingAgain = errorText == null && onErrorAction && heldError.text != null
    val shownError = if (askingAgain) heldError.text else errorText
    val shownWatchDownloads = if (askingAgain) heldError.onWatchDownloads else onWatchDownloads
    SideEffect {
        if (errorText != null) {
            heldError.text = errorText
            heldError.onWatchDownloads = onWatchDownloads
        }
    }
    // The answer is in, and the remote is still on a button that has nothing left to do.
    val answered = askingAgain && !state.loading
    var firstLiveTv by remember { mutableStateOf<Boolean?>(null) }
    var firstRequests by remember { mutableStateOf<Boolean?>(null) }
    val railLiveTv = firstLiveTv ?: liveTv
    val railRequests = firstRequests ?: (onRequests != null)
    val restoreAction = when {
        state.busy && selectedRow in listOf("account", "settings", "profile") -> "search"
        selectedRow == "favorites" && onFavorites == null -> "search"
        selectedRow == "live-tv" && (!railLiveTv || !liveTv) -> "search"
        selectedRow == "requests" && (!railRequests || onRequests == null) -> "search"
        selectedRow == "customize" && (onCustomize == null || !app.pictureshow.core.canOpenHomeEditor(state.preferencesReady)) -> "search"
        selectedRow == "profile" && rows.isNotEmpty() -> null
        selectedRow in listOf("account", "search", "favorites", "settings", "live-tv", "requests", "customize", "profile") -> selectedRow
        rows.isEmpty() && !state.loading -> if (state.error != null) "retry" else "profile"
        else -> null
    }
    val restoreTarget = when (restoreAction) {
        "search" -> tr("Search")
        "favorites" -> tr("Favorites")
        "settings" -> tr("Settings")
        "live-tv" -> tr("Live TV")
        "requests" -> requestsLabel
        "customize" -> tr("Edit Home")
        "profile" -> tr("Switch user")
        "account" -> account.user.name
        "retry" -> if (onWatchDownloads != null) {
            tr("Watch downloads")
        } else if (onHeaderSettings != null) {
            tr("Custom headers")
        } else {
            tr("Retry")
        }
        else -> restoreItem?.let(::catalogAnnouncement)
    }
    var openerHasInput by remember { mutableStateOf(false) }
    val handoff = rememberCatalogFocusHandoff(returning, restoreTarget, restored && openerHasInput, initialNavigation)
    fun target(modifier: Modifier, matches: Boolean) = modifier.catalogFocusTarget(
        exposed = !handoff || matches,
        inputReady = { !returning || (restored && !handoff) || initialNavigation || matches }
    ).onFocusChanged {
        if (matches) {
            openerHasInput = it.isFocused
            if (BuildConfig.DEBUG && returning) {
                // Not shown: for the log.
                android.util.Log.d("CatalogFocus", "home-opener-focus focused=${it.isFocused} restored=$restored viewer=$initialNavigation")
            }
            if (returning && it.isFocused && homeLifecycle == Lifecycle.State.RESUMED) restored = true
        }
    }
    // The shelf the viewer was last on keeps its number when a fresh Home puts another above it, for the way out of the rail.
    var placeRow by remember { mutableStateOf<String?>(null) }
    SideEffect { rows.indexOfFirst { it.key == placeRow }.let { if (it >= 0 && it != selectedRowIndex) selectedRowIndex = it } }
    fun select(rowIndex: Int, itemIndex: Int) {
        val row = rows[rowIndex]
        val item = row.items[itemIndex]
        selectedRow = row.key
        selectedRowIndex = rowIndex
        selectedItem = item.id
        rowSelections = rowSelections + (row.key to item.id)
        rowPositions = rowPositions + (row.key to itemIndex)
        placeRow = row.key
        refocusing = false
    }
    // HOME-20: the hero follows the focused card via HomeHeroState so focus moves only recompose the hero, not the shelves.
    val heroState = remember { HomeHeroState() }
    // A face's hero is the title its caption names, from the first frame back as well as on focus.
    val heroFallback = restoreItem?.let { restoreRow?.heroItems?.get(it.id) ?: it } ?: rows.firstOrNull()?.items?.firstOrNull()
    // HOME-29: the backdrop and the header read one switch, so the hero changes as a unit.
    HeroSwitchEffects(heroState.hero, account)
    val railHome = remember { FocusRequester() }
    val profile = remember { FocusRequester() }
    val accountFocus = remember { FocusRequester() }
    var accountMenu by rememberSaveable { mutableStateOf(false) }
    // AUTH-10: Sign out asks first; the opener ("account" chip or the "profile" button) gets focus back on Cancel.
    var confirmSignOut by rememberSaveable { mutableStateOf<String?>(null) }
    val signOutFocus = remember { FocusRequester() }
    val settingsFocus = remember { FocusRequester() }
    val favoritesFocus = remember { FocusRequester() }
    val liveFocus = remember { FocusRequester() }
    val requestsFocus = remember { FocusRequester() }
    val customizeFocus = remember { FocusRequester() }
    val retry = remember { FocusRequester() }
    val scope = rememberCoroutineScope()
    var movement by remember { mutableStateOf<Job?>(null) }
    var puttingAway by remember { mutableStateOf<String?>(null) }
    val rowStates = mutableMapOf<String, LazyListState>()
    val requesters = mutableMapOf<String, FocusRequester>()
    rows.forEach { row ->
        key(row.key) {
            rowStates[row.key] = rememberLazyListState()
            row.items.forEach { item ->
                key(item.id) { requesters["${row.key}:${item.id}"] = remember { FocusRequester() } }
            }
        }
    }
    // Capture the intended selection before applying row changes. Automatic focus fallback can update the
    // saveable state while a removed card detaches, before the restoration coroutine reaches its next frame.
    val savedRowSelections = placeSelections
    val savedRowPositions = placePositions
    val savedRow = selectedRow
    val savedItem = if (watchingFromStart && selectedRow == watchingRow.key) watchingIds.first() else selectedItem
    val savedRowIndex = selectedRowIndex
    // The card under the remote has left its row with Home in front (finished in another room). Its focus falls to the first
    // thing on the page, the account in the rail: that is not the viewer's choice, and the rail stays closed while the
    // effects below put the remote on the card that is there now. Noticed here, before the layout that drops the focus.
    val cardLeft = onShelves &&
        restored &&
        homeLifecycle == Lifecycle.State.RESUMED &&
        rows.isNotEmpty() &&
        selectedItem.isNotEmpty() &&
        selectedRow !in HEADER_ROWS &&
        rows.none { row -> row.key == selectedRow && row.items.any { it.id == selectedItem } }
    SideEffect { if (cardLeft) refocusing = true }
    // The header slot above the shelves holds only the loading line and the error (with its Retry); it is empty otherwise.
    var firstCardFocused by remember { mutableStateOf(false) }
    var firstHeaderShown by remember { mutableStateOf<Boolean?>(null) }
    // What the first focus found stays, so nothing late pushes the shelves down; a server out of reach is said all the same.
    val outOfReach = (state.unreachable || askingAgain) && shownError != null
    val headerShown = outOfReach || (firstHeaderShown ?: (state.loading || shownError != null || shownWatchDownloads != null))
    val headerItems = if (headerShown || rows.isEmpty()) 1 else 0
    val libraryRowIndex = rows.indexOfFirst { it.library }
    val railLibraryItems = state.railLibraries ?: rows.getOrNull(libraryRowIndex)?.items.orEmpty()
    var firstRailLibraries by remember { mutableStateOf<List<MediaItem>?>(null) }
    suspend fun focusRow(
        rowIndex: Int,
        selections: Map<String, String> = rowSelections,
        positions: Map<String, Int> = rowPositions
    ): Boolean {
        if (rowIndex !in rows.indices) return false
        val row = rows[rowIndex]
        val itemIndex = row.items.indexOfFirst { it.id == selections[row.key] }.takeIf { it >= 0 }
            ?: (positions[row.key] ?: 0).coerceIn(0, row.items.lastIndex)
        val horizontal = rowStates.getValue(row.key)
        if (rowIndex == 0) {
            // A shown header belongs with the first shelf, including when returning from a lower shelf; an empty one
            // isn't jumped to only for the pivot to scroll it away again (review-f1 #11).
            list.jumpTo(0)
        } else if (list.layoutInfo.visibleItemsInfo.none { it.key == row.key }) {
            list.jumpTo(rowIndex + headerItems)
        }
        val focused = withTimeoutOrNull(1_500) {
            snapshotFlow { list.layoutInfo.visibleItemsInfo.any { it.key == row.key } }.first { it }
            // A card before the row's first whole one can show as a sliver in the start padding: that isn't in view either
            // (HOME-30: a row that kept its old first card when a new one came in front of it).
            if (horizontal.firstVisibleItemIndex > itemIndex || horizontal.layoutInfo.visibleItemsInfo.none { it.index == itemIndex }) {
                horizontal.jumpTo(itemIndex)
            }
            snapshotFlow { horizontal.layoutInfo.visibleItemsInfo.any { it.index == itemIndex } }.first { it }
            while (true) {
                withFrameNanos { }
                if (withContext(Dispatchers.Main.immediate) {
                        requesters.getValue("${row.key}:${row.items[itemIndex].id}").requestFocus()
                    }
                ) {
                    return@withTimeoutOrNull true
                }
            }
        } == true
        if (BuildConfig.DEBUG) {
            // Not shown: for the log.
            android.util.Log.d("CatalogFocus", "home-request rowIndex=$rowIndex itemIndex=$itemIndex success=$focused")
        }
        if (focused) select(rowIndex, itemIndex)
        return focused
    }
    suspend fun focusAction(key: String, index: Int, requester: FocusRequester, jump: Boolean = true): Boolean {
        if (jump) list.jumpTo(index)
        return withTimeoutOrNull(1_500) {
            snapshotFlow { list.layoutInfo.visibleItemsInfo.any { it.key == key } }.first { it }
            while (true) {
                withFrameNanos { }
                if (withContext(Dispatchers.Main.immediate) { requester.requestFocus() }) return@withTimeoutOrNull true
            }
        } == true
    }

    // Account, Search, Settings and the rest live in the rail, which is always composed beside the shelves. Giving one of
    // them the remote leaves the shelves where the viewer left them (this used to jump Home to its header first, so
    // every Back from Settings scrolled the page to the top).
    suspend fun focusRail(requester: FocusRequester): Boolean = withTimeoutOrNull(1_500) {
        while (true) {
            withFrameNanos { }
            if (withContext(Dispatchers.Main.immediate) { requester.requestFocus() }) return@withTimeoutOrNull true
        }
    } == true

    // Switch user and Sign out stand under an empty Home only; with shelves the account in the rail and Settings have them.
    suspend fun focusFooter(requester: FocusRequester): Boolean = rows.isEmpty() && focusAction("profile", headerItems, requester)
    // The row a second quick press counts from: where the first one is still going, or it would be lost.
    var movingTo by remember { mutableStateOf<Pair<Job?, Int>?>(null) }
    fun leavingFrom(row: Int): Int = movingTo?.takeIf { (move, _) -> move?.isActive == true && move === movement }?.second ?: row
    fun moveRow(index: Int) {
        // Nothing is below the last shelf.
        if (rows.isNotEmpty() && index >= rows.size) return
        movement?.cancel()
        movement = scope.launch {
            when {
                index in rows.indices -> focusRow(index)

                index >= rows.size -> focusFooter(profile)

                else -> {
                    if (headerShown) list.jumpTo(0)
                    // The message over the shelves has buttons of its own; the rail is one further.
                    if (!outOfReach || !focusAction("header", 0, retry)) focusRail(search)
                }
            }
        }
        movingTo = movement to index
    }
    // Back below the first shelf returns to the top of home, where it opened. Along the first shelf it returns to that
    // shelf's first card: twenty cards into Continue watching, one press used to close the app. Back there leaves it.
    val belowTop =
        rows.isNotEmpty() &&
            selectedRow.isNotEmpty() &&
            selectedRow !in listOf("account", "search", "favorites", "settings", "live-tv", "requests", "customize", rows.first().key)
    val alongTop = rows.isNotEmpty() && selectedRow == rows.first().key && (rowPositions[selectedRow] ?: 0) > 0
    val pendingReturn = returning && !restored
    var entryBackSwallowed by remember { mutableStateOf(false) }
    BackHandler(
        enabled = if (pendingReturn) !entryBackSwallowed else (belowTop || alongTop) && homeLifecycle == Lifecycle.State.RESUMED
    ) {
        // Not shown: for the log.
        if (BuildConfig.DEBUG) android.util.Log.d("CatalogFocus", "home-back lifecycle=$homeLifecycle pending=$pendingReturn")
        // One physical Back can finish after the destination it reveals has attached. Absorb
        // one dispatch during arrival; another Back can still exit if loading never completes.
        when {
            pendingReturn -> entryBackSwallowed = true

            alongTop -> {
                movement?.cancel()
                movement = scope.launch { focusRow(0, selections = emptyMap(), positions = emptyMap()) }
            }

            else -> moveRow(0)
        }
    }
    fun leaveRail() = moveRow(selectedRowIndex.coerceIn(0, rows.lastIndex.coerceAtLeast(0)))
    val railEntries = buildList {
        add(
            RailEntry(
                "account", account.user.name, null, "home:account",
                onClick = {
                    selectedRow = "account"
                    accountMenu = true
                },
                enabled = !state.busy,
                description = tr("Account: {user}", "user" to account.user.name),
                avatar = account.user.name.trim().take(1).uppercase().ifEmpty { "?" },
                modifier = target(Modifier, restoreAction == "account").focusRequester(accountFocus)
                    .onFocusChanged { if (it.isFocused && !refocusing && (restored || initialNavigation)) selectedRow = "account" }
            )
        )
        add(
            RailEntry(
                "search",
                tr("Search"),
                tvIcon("search"),
                "home:search",
                onClick = {
                    selectedRow = "search"
                    onSearch()
                },
                groupStart = true,
                modifier = target(Modifier, restoreAction == "search").focusRequester(search)
                    // The first attached target during the first load, like the profile actions below.
                    .onFocusChanged { if (it.isFocused && (restored || initialNavigation)) selectedRow = "search" }
            )
        )
        add(
            RailEntry(
                "home",
                // For translators: the app's first page, with the viewer's own rows.
                tr("Home"),
                tvIcon("home"),
                "home:home",
                // Not ::leaveRail: two references to it count as equal, and the entry kept the one from before the rows came.
                onClick = { leaveRail() },
                selected = true,
                modifier = Modifier.focusRequester(railHome)
            )
        )
        if (onFavorites != null) {
            add(
                RailEntry(
                    "favorites",
                    tr("Favorites"),
                    tvIcon("heart-outline"),
                    "home:favorites",
                    onClick = {
                        selectedRow = "favorites"
                        onFavorites()
                    },
                    modifier = target(Modifier, restoreAction == "favorites").focusRequester(favoritesFocus)
                        .onFocusChanged { if (it.isFocused && (restored || initialNavigation)) selectedRow = "favorites" }
                )
            )
        }
        (firstRailLibraries ?: railLibraryItems).forEachIndexed { index, library ->
            add(
                RailEntry(
                    "library:${library.id}",
                    library.name,
                    tvIcon(libraryIconKind(library.collectionType, library.name)),
                    "home:library:${library.id}",
                    onClick = {
                        // Back from a library opened on the rail lands on the card the viewer left Home's shelves from,
                        // as leaving the rail does, not on its tile in the Libraries row at the bottom of Home.
                        rows.getOrNull(selectedRowIndex.coerceIn(0, rows.lastIndex.coerceAtLeast(0)))?.let { selectedRow = it.key }
                        onOpen(library)
                    },
                    groupStart = index == 0
                )
            )
        }
        if (railLiveTv) {
            add(
                RailEntry(
                    "live-tv",
                    tr("Live TV"),
                    tvIcon("live-tv"),
                    "home:live-tv",
                    onClick = {
                        selectedRow = "live-tv"
                        onLiveTv()
                    },
                    groupStart = true,
                    enabled = liveTv,
                    modifier = target(Modifier, restoreAction == "live-tv").focusRequester(liveFocus)
                        .onFocusChanged { if (it.isFocused && (restored || initialNavigation)) selectedRow = "live-tv" }
                )
            )
        }
        if (railRequests) {
            add(
                RailEntry(
                    "requests",
                    requestsLabel,
                    tvIcon("requests"),
                    "home:requests",
                    onClick = {
                        selectedRow = "requests"
                        onRequests?.invoke()
                    },
                    // Without Live TV, the next entry opens the group the libraries end before.
                    groupStart = !railLiveTv,
                    enabled = onRequests != null,
                    modifier = target(Modifier, restoreAction == "requests").focusRequester(requestsFocus)
                        .onFocusChanged { if (it.isFocused && (restored || initialNavigation)) selectedRow = "requests" }
                )
            )
        }
        // Reachable with the server down: the home error never hides the way to saved media.
        if (onDownloads != null) {
            add(
                RailEntry(
                    "downloads",
                    tr("Downloads"),
                    tvIcon("downloads"),
                    "home:downloads",
                    onClick = onDownloads,
                    groupStart = !railLiveTv && !railRequests
                )
            )
        }
        if (onCustomize != null) {
            add(
                RailEntry(
                    "customize",
                    // For translators: a button: choose which rows the Home page has, and their order.
                    tr("Edit Home"),
                    tvIcon("customize"),
                    "home:customize",
                    onClick = {
                        if (app.pictureshow.core.canOpenHomeEditor(state.preferencesReady)) {
                            selectedRow = "customize"
                            onCustomize()
                        }
                    },
                    enabled = app.pictureshow.core.canOpenHomeEditor(state.preferencesReady),
                    groupStart = true,
                    modifier = target(Modifier, restoreAction == "customize").focusRequester(customizeFocus)
                        .onFocusChanged { if (it.isFocused && (restored || initialNavigation)) selectedRow = "customize" }
                )
            )
        }
        add(
            RailEntry(
                "settings",
                tr("Settings"),
                tvIcon("settings"),
                "home:settings",
                onClick = {
                    selectedRow = "settings"
                    onSettings()
                },
                enabled = !state.busy,
                foot = true,
                modifier = target(Modifier, restoreAction == "settings").focusRequester(settingsFocus)
                    .onFocusChanged { if (it.isFocused && (restored || initialNavigation)) selectedRow = "settings" }
            )
        )
    }
    val reveal = Modifier.revealFocusAfterFontChange(list)
    // While the header shows a message, the first shelf sits under it rather than pivoting it off the top (review-f1 #11).
    ShelfPivot(list, pivots = { it != "profile" && !(headerShown && it == rows.firstOrNull()?.key) }) {
        CatalogLoadingFocus(returning && !restored) {
            initialNavigation = true
            restored = true
            selectedRow = "search"
            scope.launch { focusRail(search) }
        }
        // The window behind Home is this same colour (app_background), so at rest Home skips one full-screen fill a frame
        // (TV GPUs are fill-bound). It paints its own while it isn't resumed: navigation fades it over or under a page.
        val opaque = if (homeLifecycle == Lifecycle.State.RESUMED) Modifier else Modifier.background(CatalogBackground)
        val coming = rows.isEmpty() && state.loading && shownError == null
        val arriving = coming && !rememberAfterDelay(coming, HOME_ACTIONS_DELAY_MS)
        Box(Modifier.fillMaxSize().then(opaque).clipToBounds()) {
            HomeHeroBackdropLayer(heroState, rows, heroFallback, account, homeMusic)
            // Over the backdrop, whose shading would cut through the shapes.
            if (arriving) {
                val largeType = LocalDensity.current.fontScale > UNBOUNDED_TITLE_FONT_SCALE
                val hero = if (largeType) HOME_HERO_HEIGHT_LARGE_TYPE else HOME_HERO_HEIGHT
                HomeArriving(
                    Modifier.wrapContentSize(Alignment.TopStart, unbounded = true)
                        .padding(start = RailCollapsedWidth + HOME_INSET, top = hero)
                )
            }
            // HOME-28: the time, top right in the corner the hero's shade darkens.
            BrowseClockOverlay()
            Column(Modifier.fillMaxSize().padding(start = RailCollapsedWidth).onFocusChanged { onShelves = it.hasFocus }) {
                // HOME-20..22: the focused title's logo or name, facts and summary, above the shelves.
                HomeHeroHeaderBlock(heroState, rows, heroFallback, account, handoff, homeMusic, arriving)
                LazyColumn(
                    state = list,
                    modifier = reveal.fillMaxWidth().weight(1f).testTag("home").accessibilityGroup().onPreviewKeyEvent {
                        if (it.type == KeyEventType.KeyDown) {
                            if (BuildConfig.DEBUG && returning) {
                                // Not shown: for the log.
                                android.util.Log.d("CatalogFocus", "home-key key=${it.key} lifecycle=$homeLifecycle restored=$restored")
                            }
                            // The Back that reveals this destination is not a new catalog selection.
                            if (it.key != Key.Back && it.key != Key.Escape) {
                                initialNavigation = true
                                engaged = true
                                if (returning) restored = true
                            }
                        }
                        false
                    },
                    // HOME-28: no side padding here, so a shelf clips at the rail edge and the screen edge, not 24 dp inside them;
                    // headings and buttons carry their own inset, and a shelf's content padding lines its first card up.
                    contentPadding = PaddingValues(start = 0.dp, end = 0.dp, top = 0.dp, bottom = ShelfListEnd),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(count = headerItems, key = { "header" }) {
                        // Navigation lives in the rail (HOME-24); this slot keeps loading, error and empty states above the shelves.
                        Column(
                            modifier = Modifier.padding(start = HOME_INSET, end = 48.dp).accessibilityGroup(),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            if (state.loading && !askingAgain && !arriving) {
                                Text(tr("Loading your home…"), modifier = Modifier.catalogFocusTarget(!handoff))
                            }
                            CatalogError(
                                shownError,
                                if (askingAgain) ({}) else onHeaderSettings ?: onRetry,
                                target(Modifier, restoreAction == "retry").focusRequester(retry).onPreviewKeyEvent {
                                    if (it.key == Key.DirectionDown && it.type == KeyEventType.KeyDown && rows.isNotEmpty()) {
                                        moveRow(0)
                                        true
                                    } else {
                                        false
                                    }
                                },
                                announceMessage = !handoff,
                                onWatchDownloads = shownWatchDownloads,
                                secondary = target(Modifier, false),
                                retryLabel = if (askingAgain) {
                                    tr("Retrying…")
                                } else if (onHeaderSettings != null) {
                                    tr("Custom headers")
                                } else {
                                    tr("Retry")
                                },
                                // The shelves take the message's place at once; the remote follows on the next frames.
                                container = Modifier.collapsed(answered && rows.isNotEmpty()).onFocusChanged {
                                    onErrorAction = it.hasFocus
                                    if (it.hasFocus && selectedRow in HEADER_ROWS) selectedRow = ""
                                }
                            )
                            if (!state.loading && rows.isEmpty() && shownError == null) {
                                Text(
                                    tr("There are no libraries or videos available for this user yet."),
                                    modifier = Modifier.catalogFocusTarget(!handoff)
                                )
                            }
                        }
                    }
                    rows.forEachIndexed { rowIndex, row ->
                        item(key = row.key) {
                            Column(modifier = Modifier.accessibilityGroup(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Box(Modifier.padding(start = HOME_INSET).catalogFocusTarget(!handoff)) {
                                    CatalogHeading(row.title, large = false)
                                }
                                // Only the outer vertical list changes its pivot; shelves retain platform scrolling.
                                ShelfRowScrolling {
                                    ShelfWithEnds(row.title, rowStates.getValue(row.key), row.items.lastIndex) { endCard, rowSemantics ->
                                        LazyRow(
                                            state = rowStates.getValue(row.key),
                                            // Explicit stable-ID restoration in focusRow owns shelf entry. A focusRestorer
                                            // here can intercept its request after lazy disposal and select another child.
                                            modifier = Modifier.fillMaxWidth().then(rowSemantics),
                                            // Reserve the 1.06x focus scale and border inside the shelf clip; the start
                                            // inset lines the first card up with the heading (HOME-28).
                                            contentPadding = PaddingValues(
                                                start = HOME_INSET,
                                                top = 10.dp,
                                                end = 48.dp,
                                                bottom = 14.dp
                                            ),
                                            horizontalArrangement = Arrangement.spacedBy(TvLook.cardGap)
                                        ) {
                                            itemsIndexed(row.items, key = { _, item -> item.id }) { itemIndex, item ->
                                                endCard(itemIndex) { endModifier ->
                                                    val cardModifier = target(
                                                        Modifier,
                                                        restoreAction == null &&
                                                            row.key == restoreRow?.key &&
                                                            item.id == restoreItem?.id
                                                    ).focusRequester(requesters.getValue("${row.key}:${item.id}"))
                                                        .testTag("home:${row.key}:${item.id}")
                                                        // HOME-24: Left at a shelf's start opens the rail on Home.
                                                        .then(if (itemIndex == 0) Modifier.leadsToRail(railHome) else Modifier)
                                                        .staysInRow(itemIndex == 0, itemIndex == row.items.lastIndex)
                                                        .then(endModifier)
                                                        .onFocusChanged {
                                                            // A face keeps the hero on the title its caption names.
                                                            if (it.isFocused) {
                                                                heroState.focus(
                                                                    row.heroItems[item.id] ?: libraryHero(item, account) ?: item,
                                                                    heroFallback
                                                                )
                                                                if (!firstCardFocused) {
                                                                    StartupProbe.first("home:first-focus")
                                                                    firstCardFocused = true
                                                                    val visible = list.layoutInfo.visibleItemsInfo.mapNotNull {
                                                                        it.key as? String
                                                                    }.toSet()
                                                                    currentRowsInView(visible)
                                                                    if (!returning) firstHeaderShown = headerShown
                                                                    // A kept Home's rail follows the fresh one.
                                                                    if (!state.kept) {
                                                                        firstRailLibraries = railLibraryItems
                                                                        firstLiveTv = railLiveTv
                                                                        firstRequests = railRequests
                                                                    }
                                                                }
                                                            }
                                                            if (it.isFocused &&
                                                                (restored || initialNavigation)
                                                            ) {
                                                                select(rowIndex, itemIndex)
                                                            }
                                                        }.onPreviewKeyEvent {
                                                            if (it.type != KeyEventType.KeyDown) {
                                                                false
                                                            } else if (it.key == Key.DirectionDown) {
                                                                moveRow(leavingFrom(rowIndex) + 1)
                                                                true
                                                            } else if (it.key == Key.DirectionUp) {
                                                                // The hero takes no focus: Up from the first shelf
                                                                // opens the rail on Search.
                                                                moveRow(leavingFrom(rowIndex) - 1)
                                                                true
                                                            } else {
                                                                false
                                                            }
                                                        }
                                                    if (item.id == HOME_MUSIC_ID) {
                                                        homeMusic?.let { playing ->
                                                            HomeMusicCard(
                                                                playing.copy(
                                                                    onOpen = {
                                                                        select(rowIndex, itemIndex)
                                                                        playing.onOpen()
                                                                    },
                                                                    onPutAway = {
                                                                        puttingAway = row.key
                                                                        playing.onPutAway()
                                                                    }
                                                                ),
                                                                row.wide,
                                                                cardModifier
                                                            )
                                                        }
                                                    } else if (item.type == "Person") {
                                                        DetailPersonCard(
                                                            person = item,
                                                            account = account,
                                                            role = row.captions[item.id],
                                                            onClick = {
                                                                select(rowIndex, itemIndex)
                                                                onOpen(item)
                                                            },
                                                            modifier = cardModifier
                                                        )
                                                    } else {
                                                        CatalogCard(
                                                            item = item,
                                                            account = account,
                                                            wide = row.wide || row.library || item.type == "Episode",
                                                            subtitle = homeRowSubtitle(row, item),
                                                            // A library's name sits inside its tile's top edge, so a row peeking at the
                                                            // bottom of the first screen still says what it is (T-15).
                                                            nameInArtwork = row.library,
                                                            showResumeFrame = firstCardFocused &&
                                                                (row.key == "resume" || row.key == "watching"),
                                                            shelf = true,
                                                            watching = row.key == "resume" || row.key == "watching",
                                                            onClick = {
                                                                select(rowIndex, itemIndex)
                                                                onOpen(item)
                                                            },
                                                            modifier = cardModifier
                                                        )
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                    item(key = "profile") {
                        if (state.settling || rows.isNotEmpty()) return@item
                        // While the first rows are on their way these hold the remote's focus, but two account buttons
                        // flashing up on an empty page say nothing: they show once the wait is long enough to want them,
                        // and answer OK only once they can be seen.
                        val arriving = rows.isEmpty() && state.loading
                        val drawn = !arriving || rememberAfterDelay(arriving, HOME_ACTIONS_DELAY_MS)
                        Row(
                            Modifier.padding(start = HOME_INSET).alpha(if (drawn) 1f else 0f),
                            horizontalArrangement = Arrangement.spacedBy(16.dp)
                        ) {
                            Button(
                                onClick = click@{
                                    if (!drawn) return@click
                                    selectedRow = "profile"
                                    onSwitchUser()
                                },
                                enabled = !state.busy,
                                modifier = target(Modifier, restoreAction == "profile").focusRequester(profile).testTag("home:switch-user")
                                    .staysInRow(first = true, last = false)
                                    .onFocusChanged {
                                        // During the first load these are the only attached targets. Automatic focus is
                                        // not a saved user choice and must not outrank the first arriving catalog card.
                                        if (it.isFocused && BuildConfig.DEBUG) {
                                            val callers = Throwable().stackTrace.filter {
                                                it.className.startsWith("app.pictureshow") ||
                                                    it.className.contains("Accessibility") ||
                                                    it.className.contains("Focus")
                                            }.take(24).joinToString(" <- ") { "${it.className}.${it.methodName}" }
                                            android.util.Log.d(
                                                "CatalogFocus",
                                                // Not shown: for the log.
                                                "home-profile-focus restored=$restored viewer=$initialNavigation " +
                                                    // Not shown: for the log.
                                                    "handoff=$handoff callers=$callers"
                                            )
                                        }
                                        if (it.isFocused && (restored || initialNavigation)) selectedRow = "profile"
                                    }
                                    .onPreviewKeyEvent {
                                        if (it.key == Key.DirectionUp && it.type == KeyEventType.KeyDown && rows.isNotEmpty()) {
                                            moveRow(rows.lastIndex)
                                            true
                                        } else {
                                            false
                                        }
                                    }
                            ) { Text(tr("Switch user")) }
                            Button(
                                onClick = { if (drawn) confirmSignOut = "profile" },
                                enabled = !state.busy,
                                modifier = target(Modifier, false).focusRequester(signOutFocus).testTag("home:sign-out")
                                    .staysInRow(first = false, last = true)
                                    .onFocusChanged {
                                        if (it.isFocused && (restored || initialNavigation)) selectedRow = "profile"
                                    }.onPreviewKeyEvent {
                                        if (it.key == Key.DirectionUp && it.type == KeyEventType.KeyDown && rows.isNotEmpty()) {
                                            moveRow(rows.lastIndex)
                                            true
                                        } else {
                                            false
                                        }
                                    }
                            ) { Text(if (state.busy) tr("Please wait…") else tr("Sign out")) }
                        }
                    }
                }
            }
            TvNavRail(
                railEntries,
                onExit = { leaveRail() },
                modifier = Modifier.align(Alignment.CenterStart),
                openOnBack = !pendingReturn && !belowTop && !alongTop && homeLifecycle == Lifecycle.State.RESUMED,
                waiting = (rows.isEmpty() && state.loading) || cardLeft || refocusing,
                onUsed = { refocusing = false }
            )
        }
    }
    if (accountMenu) {
        AccountMenu(
            user = account.user.name,
            server = serverLabel,
            busy = state.busy,
            onDismiss = {
                accountMenu = false
                scope.launch { focusRail(accountFocus) }
            },
            onSwitchUser = {
                accountMenu = false
                onSwitchUser()
            },
            onSignOut = {
                accountMenu = false
                confirmSignOut = "account"
            },
            onSettings = {
                accountMenu = false
                onSettings()
            }
        )
    }
    confirmSignOut?.let { opener ->
        SignOutConfirmation(
            user = account.user.name,
            onCancel = {
                confirmSignOut = null
                scope.launch {
                    if (opener == "account") {
                        focusRail(accountFocus)
                    } else {
                        focusFooter(signOutFocus)
                    }
                }
            },
            onConfirm = {
                confirmSignOut = null
                onSignOut()
            }
        )
    }
    // The offer comes and goes with each load. Each return puts the remote on it, unless the viewer went to another action.
    // Beside shelves it waits for them to come to it.
    val offered = shownWatchDownloads != null && headerShown && rows.isEmpty()
    LaunchedEffect(offered) {
        if (offered && homeLifecycle == Lifecycle.State.RESUMED && selectedRow !in listOf("account", "search", "settings", "profile")) {
            focusAction("header", 0, retry)
        }
    }
    // Put away, the remote goes to the card that took its place, or to the first row when it had a row to itself.
    LaunchedEffect(homeMusic == null, puttingAway) {
        val from = puttingAway ?: return@LaunchedEffect
        if (homeMusic != null) return@LaunchedEffect
        puttingAway = null
        movement?.cancel()
        movement = scope.launch { focusRow(rows.indexOfFirst { it.key == from }.coerceAtLeast(0), emptyMap(), mapOf(from to 1)) }
    }
    LaunchedEffect(alongWatching) { currentWatchingInView(alongWatching) }
    HomeRefreshOnWindowFocus(onResume)
    // HOME-30: once Home is in front, a Continue watching that now starts with something else shows from its start, and
    // a viewer at its start (or returning to it) is put on that first title. The restore below already aims there.
    val watchingFirst = watchingIds.firstOrNull()
    LaunchedEffect(homeLifecycle, watchingRow?.key, watchingFirst, alongWatching) {
        if (homeLifecycle != Lifecycle.State.RESUMED || watchingRow == null || watchingFirst == null) return@LaunchedEffect
        if (watchingFromStart) {
            rowSelections = rowSelections + (watchingRow.key to watchingFirst)
            rowPositions = rowPositions + (watchingRow.key to 0)
            val rowIndex = rows.indexOf(watchingRow)
            // Asked for before the row's next layout, which would otherwise keep its old first card in place.
            rowStates[watchingRow.key]?.requestScrollToItem(0)
            if (selectedRow == watchingRow.key) {
                selectedItem = watchingFirst
                // A viewer in the rail stays there; their place in the row is the new first title.
                if (restored && (onShelves || refocusing)) {
                    movement?.cancel()
                    movement = scope.launch {
                        withFrameNanos { }
                        focusRow(rowIndex, rowSelections, rowPositions)
                    }
                }
            }
        }
        if (!alongWatching) seenWatchingFirst = watchingFirst
    }
    // The message comes in over the first shelf, which would otherwise keep its place and leave it out of sight.
    LaunchedEffect(outOfReach) {
        if (outOfReach && selectedRow == rows.firstOrNull()?.key) list.requestScrollToItem(0)
    }
    // Back in reach while the remote was on one of the message's buttons: it goes to the first shelf, then they leave.
    LaunchedEffect(homeLifecycle, answered) {
        if (answered && outOfReach && savedRow.isNotEmpty() && homeLifecycle == Lifecycle.State.RESUMED) focusRow(0)
    }
    // HOME-31: a shelf standing at its start shows what a fresh Home puts there, unless the remote is on that shelf.
    val shelfFirsts = remember { mutableMapOf<String, String>() }
    SideEffect {
        rows.forEach { row ->
            val first = row.items.first().id
            val before = shelfFirsts.put(row.key, first)
            val shelf = rowStates.getValue(row.key)
            if (before != null &&
                before != first &&
                row.key != selectedRow &&
                shelf.firstVisibleItemIndex == 0 &&
                shelf.firstVisibleItemScrollOffset == 0
            ) {
                shelf.requestScrollToItem(0)
            }
        }
    }
    // The first stable key owns the request. Slower shelves can append while its layout attaches.
    val firstRow = rows.firstOrNull()
    val firstCard = firstRow?.items?.firstOrNull()
    var arrivedOn by remember { mutableStateOf<Pair<String, String>?>(null) }
    var headedFor by remember { mutableStateOf<String?>(null) }
    val firstCardEntry =
        !returning && !initialNavigation && (!restored || askingAgain) && savedRow.isEmpty() && firstCard != null
    LaunchedEffect(homeLifecycle, firstCardEntry, firstRow?.key, firstCard?.id) {
        if (homeLifecycle != Lifecycle.State.RESUMED || !firstCardEntry) return@LaunchedEffect
        val horizontal = rowStates.getValue(firstRow.key)
        snapshotFlow {
            list.layoutInfo.visibleItemsInfo.any { it.key == firstRow.key } &&
                horizontal.layoutInfo.visibleItemsInfo.any { it.key == firstCard.id }
        }.first { it }
        StartupProbe.first("home:first-row-laid-out")
        val requester = requesters.getValue("${firstRow.key}:${firstCard.id}")
        StartupProbe.first("home:first-focus-request")
        while (!requester.requestFocus()) withFrameNanos { }
        select(0, 0)
        restored = true
        arrivedOn = firstRow.key to firstCard.id
    }
    // HOME-31: until the viewer presses something, Home's first card is the first card, also when the fresh Home starts
    // with another shelf or title than the kept one. Continue watching's own first title is HOME-30's, above.
    LaunchedEffect(homeLifecycle, firstRow?.key, firstCard?.id) {
        val (row, card) = arrivedOn ?: return@LaunchedEffect
        if (homeLifecycle != Lifecycle.State.RESUMED || firstRow == null || firstCard == null) return@LaunchedEffect
        if (initialNavigation || (selectedRow != row && selectedRow != headedFor) || (rowPositions[selectedRow] ?: 0) > 0) {
            arrivedOn = null
            return@LaunchedEffect
        }
        if (firstRow.key == row && (firstCard.id == card || firstRow.key == watchingRow?.key)) {
            arrivedOn = row to firstCard.id
            return@LaunchedEffect
        }
        headedFor = firstRow.key
        list.requestScrollToItem(0)
        rowStates.getValue(firstRow.key).requestScrollToItem(0)
        movement?.cancel()
        movement = scope.launch {
            // It has arrived only once it is there. A TV that just started or updated can be too slow for one try, which
            // left the remote a shelf down (rc80), and the reads can change the first card again on the way.
            var tries = 0
            while (!initialNavigation && tries++ < ARRIVAL_TRIES) {
                if (focusRow(0, emptyMap(), emptyMap())) {
                    arrivedOn = firstRow.key to firstCard.id
                    break
                }
            }
        }
    }
    LaunchedEffect(
        homeLifecycle,
        firstCardEntry,
        state.loading,
        state.settling,
        state.busy,
        state.error,
        answered,
        rows.map { it.key to it.items.map(MediaItem::id) }
    ) {
        // Navigation can draw Home while its outgoing detail still owns the resumed destination.
        // Requesting focus then produces an accessibility event that TalkBack cannot use yet.
        if (homeLifecycle != Lifecycle.State.RESUMED || firstCardEntry) return@LaunchedEffect
        // HOME-14: a restored row that is still being read is waited for, not traded for the first row to arrive.
        if (!restored && restoreAction == null && state.settling && savedRow.isNotEmpty() && rows.none { it.key == savedRow }) {
            return@LaunchedEffect
        }
        if (BuildConfig.DEBUG && returning) {
            android.util.Log.d(
                "CatalogFocus",
                // Not shown: for the log.
                "home-restore-effect loading=${state.loading} rows=${rows.size} restored=$restored openerInput=$openerHasInput"
            )
        }
        if ((!state.loading || restoreAction != null) &&
            (!restored || answered || rows.isNotEmpty() && savedRow.isEmpty() && savedItem.isEmpty())
        ) {
            // Empty startup content can temporarily leave only profile actions attached. Keep the first
            // card intent pending until a real row arrives, unless the user deliberately chose profile.
            withFrameNanos { }
            val focused = when {
                restoreAction in listOf("account", "search", "favorites", "settings", "customize", "live-tv", "requests") -> {
                    focusRail(
                        when (restoreAction) {
                            "account" -> accountFocus
                            "favorites" -> favoritesFocus
                            "settings" -> settingsFocus
                            "live-tv" -> liveFocus
                            "requests" -> requestsFocus
                            "customize" -> customizeFocus
                            else -> search
                        }
                    )
                }

                restoreAction == "profile" -> {
                    if (!initialNavigation || answered) focusFooter(profile) else false
                }

                rows.isNotEmpty() -> {
                    val rowIndex = rows.indexOfFirst { it.key == savedRow }.takeIf { it >= 0 }
                        ?: savedRowIndex.coerceIn(0, rows.lastIndex)
                    if (savedItem.isNotEmpty()) rowSelections = rowSelections + (savedRow to savedItem)
                    focusRow(rowIndex, savedRowSelections, savedRowPositions)
                }

                state.error != null -> focusAction("header", 0, retry)

                else -> focusFooter(profile)
            }
            restored = focused
            if (!focused && !initialNavigation) {
                // A disabled or detached opener must not leave the remote on the silent receiver.
                // Release both gates, then offer the always available Search action.
                selectedRow = "search"
                initialNavigation = true
                restored = true
                focusRail(search)
            }
        } else if ((refocusing || !state.loading && onShelves) &&
            restored &&
            savedRow !in listOf("account", "profile", "search", "settings", "live-tv", "requests", "customize") &&
            savedItem.isNotEmpty() &&
            rows.none { row -> row.key == savedRow && row.items.any { it.id == savedItem } }
        ) {
            // A watched item can leave Continue watching while this entry is being restored.
            // Focus an existing visible card; never request the removed card's detached target.
            if (rows.isNotEmpty()) {
                focusRow(savedRowIndex.coerceAtMost(rows.lastIndex), savedRowSelections, savedRowPositions)
            } else {
                focusFooter(profile)
            }
        }
    }
}

/** The words every Android sign-out question uses (AUTH-10); [device] is "TV", "phone" or "tablet". */
internal fun signOutQuestion(user: String) = tr("Sign out of {user}?", "user" to user)

internal fun signOutConsequence(device: String) = when (device) {
    "TV" -> tr("You'll have to sign in again. Your account stays saved on this TV.")
    "tablet" -> tr("You'll have to sign in again. Your account stays saved on this tablet.")
    else -> tr("You'll have to sign in again. Your account stays saved on this phone.")
}

/** AUTH-10: Sign out asks first, starting on Cancel. Back is Cancel. */
@Composable
internal fun SignOutConfirmation(user: String, onCancel: () -> Unit, onConfirm: () -> Unit) {
    val cancel = remember { FocusRequester() }
    androidx.compose.ui.window.Dialog(onDismissRequest = onCancel) {
        Column(
            Modifier.width(480.dp).background(DarkLook.panel, RoundedCornerShape(TvLook.panelRadius)).padding(24.dp)
                .testTag("sign-out:confirm"),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(signOutQuestion(user), style = MaterialTheme.typography.headlineSmall, modifier = Modifier.semantics { heading() })
            Text(signOutConsequence("TV"), color = CatalogMuted)
            Spacer(Modifier.height(4.dp))
            Button(
                onClick = onCancel,
                modifier = Modifier.fillMaxWidth().focusRequester(cancel).testTag("sign-out:cancel")
            ) { Text(tr("Cancel")) }
            Button(
                onClick = onConfirm,
                modifier = Modifier.fillMaxWidth().testTag("sign-out:confirm-button")
            ) { Text(tr("Sign out")) }
        }
        LaunchedEffect(Unit) {
            withFrameNanos { }
            cancel.requestFocus()
        }
    }
}

/** Switch user · Sign out · Settings, opened from the account chip. Back closes it and returns to the chip. */
@Composable
private fun AccountMenu(
    user: String,
    server: String?,
    busy: Boolean,
    onDismiss: () -> Unit,
    onSwitchUser: () -> Unit,
    onSignOut: () -> Unit,
    onSettings: () -> Unit
) {
    val first = remember { FocusRequester() }
    androidx.compose.ui.window.Dialog(onDismissRequest = onDismiss) {
        Column(
            Modifier.width(420.dp).background(DarkLook.panel, RoundedCornerShape(TvLook.panelRadius)).padding(24.dp)
                .testTag("home:account-menu"),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(user, style = MaterialTheme.typography.headlineSmall, modifier = Modifier.semantics { heading() })
            server?.let { Text(tr("Signed in on {server}", "server" to it), color = CatalogMuted) }
            Spacer(Modifier.height(4.dp))
            Button(
                onClick = onSwitchUser,
                enabled = !busy,
                modifier = Modifier.fillMaxWidth().focusRequester(first).testTag("home:account:switch-user")
            ) { Text(tr("Switch user")) }
            Button(
                onClick = onSignOut,
                enabled = !busy,
                modifier = Modifier.fillMaxWidth().testTag("home:account:sign-out")
            ) { Text(if (busy) tr("Please wait…") else tr("Sign out")) }
            Button(
                onClick = onSettings,
                modifier = Modifier.fillMaxWidth().testTag("home:account:settings")
            ) { Text(tr("Settings")) }
        }
        LaunchedEffect(Unit) {
            withFrameNanos { }
            first.requestFocus()
        }
    }
}

@OptIn(ExperimentalFoundationApi::class, ExperimentalLayoutApi::class, androidx.tv.material3.ExperimentalTvMaterial3Api::class)
@Composable
fun CatalogGrid(
    state: CatalogGridState,
    onOpen: (MediaItem) -> Unit,
    onNearEnd: (Int) -> Unit,
    onSort: (String, Boolean) -> Unit,
    onRetry: () -> Unit,
    showSort: Boolean = true,
    stripTitle: String? = state.parent.name,
    pinStrip: Boolean = false,
    head: (@Composable () -> Unit)? = null,
    headFocus: FocusRequester? = null,
    revealKey: Any? = null,
    grid: LazyGridState = rememberLazyGridState(),
    onFilters: (() -> Unit)? = null,
    onDisplay: ((LibraryView) -> Unit)? = null,
    onClearFilters: (() -> Unit)? = null,
    /** BROWSE-05: a letter on the rail; null leaves the rail out. */
    onJump: ((String) -> Unit)? = null,
    onJumpDone: () -> Unit = {},
    /** BROWSE-08: the library page's tabs, above its title. */
    tabs: (@Composable () -> Unit)? = null,
    /** BROWSE-08: what the grid is showing (a tab). A change swaps the cards under a focused tab without moving focus. */
    contentKey: Any? = null,
    /** View 07: landscape 16:9 tiles (e.g. Genres tab), four across on 1080p TV. */
    wideCards: Boolean = false,
    /** BROWSE-06 / FEEDBACK #103: Shuffle action for Movies/TV libraries and Collections. */
    onShuffle: (() -> Unit)? = null,
    /** Keep focus in the caller's tab bar instead of jumping to the first card while browsing tabs. */
    suppressInitialFocus: Boolean = false,
    /** Heading shown beside the item count (e.g. "Collections" or "Genres" on library tabs). */
    headerTitle: String = state.parent.name,
    /** Push the top-right position readout below the browse clock when no tab bar reserves the top row. */
    clockOffset: Boolean = false,
    /** Optional per-item artwork URL overrides (e.g. Genre tiles backed by their top item's still). */
    artworkUrls: Map<String, String> = emptyMap(),
    /** Above the header; less where a tab bar already keeps it off the screen's edge. */
    topPadding: Dp = 32.dp,
    /**
     * BROWSE-08: a page with its own name and tabs stands over this much of the top. The controls then go on the line of the
     * tabs, right, and the page says the count and place itself.
     */
    underTabs: Dp? = null,
    onControlsWidth: (Int) -> Unit = {},
    onPosition: (String?) -> Unit = {},
    /** Counts Down presses from a tab bar above: each one goes past Sort to the title the viewer was on, or the first. */
    cardRequests: Int = 0
) {
    var selectedId by rememberSaveable { mutableStateOf("") }
    var restored by remember { mutableStateOf(false) }
    var retryFocusRequest by remember { mutableIntStateOf(0) }
    val firstSort = remember { FocusRequester() }
    val clearFiltersFocus = remember { FocusRequester() }
    var sorting by remember { mutableStateOf(false) }
    var viewing by remember { mutableStateOf(false) }
    if (viewing && onDisplay != null) TvLibraryViewPanel(state.view, onDisplay) { viewing = false }
    val retry = remember { FocusRequester() }
    val requests = remember { mutableMapOf<String, FocusRequester>() }
    val scope = rememberCoroutineScope()
    var moving by remember { mutableStateOf<Job?>(null) }
    var movingDown by remember { mutableStateOf(false) }
    // Back from what Shuffle started returns to Shuffle, until a card has been opened or rested on since (BROWSE-06).
    var shuffled by rememberSaveable { mutableStateOf(false) }
    val backToShuffle = remember { shuffled }
    val shuffleFocus = remember { FocusRequester() }
    var focusedIndex by remember { mutableIntStateOf(-1) }
    // BROWSE-07: whether a card holds focus now; focusedIndex outlives it so Left from the rail returns to the card.
    var cardFocused by remember { mutableStateOf(false) }
    // BROWSE-05: the rail letter that takes focus next; the rail is one tab stop, so only it is focusable from outside.
    var railEntry by remember { mutableStateOf<String?>(null) }
    var headerFocused by remember { mutableStateOf(false) }
    val sortBottoms = remember { mutableMapOf<Int, Float>() }
    var focusedSort by remember { mutableIntStateOf(-1) }
    val sortRequests = remember { mutableMapOf<String, FocusRequester>() }
    // The card a Down is waiting on the next page from. Released by the page, a failure, an empty page or the cap; dropped
    // by a newer key, a sort change or focus moving.
    var heldDownFrom by remember { mutableIntStateOf(-1) }
    // The card a footer Retry was pressed from, until that retry has landed or failed.
    var retryingFrom by remember { mutableIntStateOf(-1) }
    val focusManager = LocalFocusManager.current
    val items by rememberUpdatedState(state.items)
    val loadingMore by rememberUpdatedState(state.loading)
    val pageFailed by rememberUpdatedState(state.error != null && state.items.isNotEmpty())
    val scrolled by remember { derivedStateOf { grid.firstVisibleItemIndex > 0 } }
    // Once per sort and name list, not on every focus move (review of Round 3, finding 9).
    val railLetters = remember(onJump != null, state.sortBy, state.railIds, state.railNames) {
        if (onJump != null) state.railLetters else emptyList()
    }
    // No cards, no rail: a rail beside a loading or failed page would hold focus with nowhere to return to (finding 5).
    val railShown = railLetters.isNotEmpty() && state.items.isNotEmpty()
    val letterRequests = remember { JUMP_LETTERS.associateWith { FocusRequester() } }
    val letterById = remember(state.railIds, state.railNames) { state.railIds.zip(state.railNames.map(::jumpLetter)).toMap() }
    val currentLetter = items.getOrNull(focusedIndex)?.id?.let(letterById::get)
    var shownContent by remember { mutableStateOf(contentKey) }
    if (shownContent != contentKey) {
        // Another tab's cards: nothing of this one's position, hold or retry carries over.
        shownContent = contentKey
        focusedIndex = -1
        cardFocused = false
        heldDownFrom = -1
        retryingFrom = -1
        moving?.cancel()
    }

    // Right from the last column goes to the rail, onto the letter of the card it came from.
    fun focusRail(): Boolean {
        val letter = currentLetter?.takeIf { it in railLetters } ?: railLetters.firstOrNull() ?: return false
        moving?.cancel()
        heldDownFrom = -1
        railEntry = letter
        return letterRequests.getValue(letter).requestFocus()
    }

    // There is never a second job to replace: a key cancels the last one first, and a hold only starts with none running.
    fun startMove(down: Boolean, block: suspend () -> Unit) {
        movingDown = down
        moving = scope.launch { block() }
    }

    // A newer press replaces whatever the last one left waiting: the viewer gets the press they just made.
    fun dropWaitingMoves() {
        moving?.cancel()
        heldDownFrom = -1
    }

    // The footer is the grid's last item, and may be further down than anything composed.
    fun focusPageRetry() {
        startMove(down = true) {
            val position = items.size + GRID_HEADER_ITEMS
            val layout = grid.layoutInfo
            if (layout.visibleItemsInfo.none { it.index == position }) {
                grid.requestScrollToItem(position, -(layout.viewportSize.height * GRID_ARRIVAL_FRACTION).toInt())
            }
            requestAttached(requests, GRID_PAGE_RETRY)
        }
    }

    // The header is the grid's item 0, so a card's grid index is its position in the list plus one.
    fun focusCard(index: Int, direction: FocusDirection): Boolean {
        val item = items.getOrNull(index) ?: return false
        val position = index + GRID_HEADER_ITEMS
        val layout = grid.layoutInfo
        val visible = layout.visibleItemsInfo.any { it.index == position }
        if (visible) {
            // No frame to wait for, and a held key repeats faster than a frame can be spared.
            requests[item.id]?.let { return it.requestFocus() }
        }
        startMove(direction == FocusDirection.Down) {
            // A row that isn't composed can't be a focus target. The bring-into-view spec settles the rest. Requested
            // rather than scrollToItem, which a bring-into-view still running would cancel, losing the move.
            if (!visible) grid.requestScrollToItem(position, -(layout.viewportSize.height * GRID_ARRIVAL_FRACTION).toInt())
            landOnCard(
                card = item.id,
                holdingThePlaceNow = { items.getOrNull(index)?.id },
                request = { requestAttached(requests, it) },
                lookAround = { focusManager.moveFocus(direction) }
            )
        }
        return true
    }

    // Up from the first row lands on what's selected, wherever the card was.
    fun focusSelectedSort(): Boolean {
        // A failed first load has no cards to come from, and a failed later page shows after the last card. A refresh error's
        // Retry is in the header, next above the first row, and is what the viewer has to act on.
        if (state.refreshError != null) return false
        if (!showSort) {
            val above = headFocus ?: return false
            startMove(down = false) {
                if (grid.layoutInfo.visibleItemsInfo.none { it.index == 0 }) grid.requestScrollToItem(0)
                if (!awaitCatalogFocus(above)) focusManager.moveFocus(FocusDirection.Up)
            }
            return true
        }
        startMove(down = false) {
            if (grid.layoutInfo.visibleItemsInfo.none { it.index == 0 }) grid.requestScrollToItem(0)
            if (!requestAttached(sortRequests, state.sortBy)) focusManager.moveFocus(FocusDirection.Up)
        }
        return true
    }

    /**
     * Compose's focus search only sees composed cards. The row below a focused card usually isn't composed when the card
     * fills the viewport, and the grid composes one more item at a time to look for a target, so the first card of the
     * next row won: Down from column 4 landed in column 1. Moving by index holds the column whatever is composed.
     */
    fun moveVertically(index: Int, down: Boolean): Boolean {
        // A repeat of the key being carried out is part of that move. The other direction replaces it.
        if (moving?.isActive == true && movingDown == down) return true
        moving?.cancel()
        if (!down) heldDownFrom = -1
        return when (val move = gridVerticalMove(index, grid.layoutInfo.maxSpan, items.size, down, loadingMore, pageFailed)) {
            is GridVerticalMove.Card -> focusCard(move.index, if (down) FocusDirection.Down else FocusDirection.Up)

            // The page on its way lands in this column if focus is still here. A repeat doesn't restart the cap.
            GridVerticalMove.Hold -> {
                heldDownFrom = index
                true
            }

            GridVerticalMove.Stay -> true

            GridVerticalMove.Above -> focusSelectedSort()

            GridVerticalMove.PageRetry -> {
                focusPageRetry()
                true
            }
        }
    }

    // A hold ends in a plain Down on what's loaded by then, whichever way it ended.
    fun releaseHold() {
        val from = heldDownFrom
        if (from < 0) return
        heldDownFrom = -1
        when (val landing = gridHoldRelease(from, grid.layoutInfo.maxSpan, items.size, pageFailed)) {
            is GridVerticalMove.Card -> focusCard(landing.index, FocusDirection.Down)
            GridVerticalMove.PageRetry -> focusPageRetry()
            else -> Unit
        }
    }

    // A retry that fails again leaves focus on Retry. One that succeeds is a plain Down from the card the viewer left, or a
    // return to it if nothing new came. The footer stays until focus has left it, so focus never falls out of the grid.
    fun settlePageRetry() {
        val from = retryingFrom
        if (from < 0) return
        if (state.error != null) {
            retryingFrom = -1
            return
        }
        val landing = gridHoldRelease(from, grid.layoutInfo.maxSpan, items.size) as? GridVerticalMove.Card
        focusCard(landing?.index ?: from, FocusDirection.Down)
        scope.launch {
            moving?.join()
            retryingFrom = -1
        }
    }

    val platformBringIntoView = LocalBringIntoViewSpec.current
    val focusMargin = with(LocalDensity.current) { FocusedCardMargin.toPx() }
    // Nothing is pinned over the grid where the page's own bar stands above it.
    val pinnedHeight = if (underTabs == null) ContextStripHeight else 0.dp
    val stripInset = with(LocalDensity.current) { pinnedHeight.toPx() }
    val gridBringIntoView = remember(platformBringIntoView, focusMargin, stripInset) {
        object : BringIntoViewSpec {
            override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float): Float = focusedCardScrollDistance(
                offset,
                size,
                containerSize,
                focusMargin,
                platformBringIntoView.calculateScrollDistance(offset, size, containerSize),
                // The first row and the sort controls stay with the header while everything fits.
                scrollToTop = grid.firstVisibleItemScrollOffset.toFloat().takeIf {
                    (headerFocused || focusedIndex in 0 until grid.layoutInfo.maxSpan) && grid.firstVisibleItemIndex == 0
                },
                topInset = stripInset
            )
        }
    }
    // Grid headings/card focus provide context. A navigation destination is not a pane:
    // late pane events from this departing grid would speak its title over detail focus.
    // Large type has no room for the words beside the marks; the spoken names never change.
    val worded = LocalDensity.current.fontScale <= UNBOUNDED_TITLE_FONT_SCALE
    val controls: @Composable () -> Unit = {
        FlowRow(
            modifier = Modifier.accessibilityGroup().semantics {
                traversalIndex = 1f
            }.then(
                // Keep the visual/input controls while withholding their early accessibility targets.
                if (!restored) Modifier.clearAndSetSemantics { hideFromAccessibility() } else Modifier
            ).onPreviewKeyEvent {
                // Down from the controls returns to the card Up left, in its column. A control on
                // an upper wrapped line goes to the line below it first.
                if (it.type != KeyEventType.KeyDown) {
                    false
                } else if (it.key == Key.DirectionUp && underTabs != null && headFocus != null) {
                    // On the tabs' own line, so Up goes to them as it does from a line of their own.
                    dropWaitingMoves()
                    headFocus.requestFocus()
                } else if (it.key == Key.DirectionDown &&
                    items.isNotEmpty() &&
                    sortBottoms[focusedSort] == sortBottoms.values.maxOrNull()
                ) {
                    moving?.isActive == true || focusCard(focusedIndex.coerceAtLeast(0), FocusDirection.Down)
                } else {
                    dropWaitingMoves()
                    false
                }
            },
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            itemVerticalAlignment = Alignment.CenterVertically
        ) {
            fun sortControl(index: Int) = Modifier.onFocusChanged { if (it.isFocused) focusedSort = index }
                .onGloballyPositioned { sortBottoms[index] = it.positionInParent().y + it.size.height }
            DisposableEffect(state.sortBy) {
                sortRequests[state.sortBy] = firstSort
                onDispose { sortRequests.remove(state.sortBy) }
            }
            val sortName = GridSorts.firstOrNull { it.first == state.sortBy }?.second ?: tr("Name")
            val hasDirection = app.pictureshow.core.sortHasDirection(state.sortBy)
            app.pictureshow.tv.AssistChip(
                onClick = { sorting = true },
                modifier = Modifier.focusRequester(
                    firstSort
                ).then(sortControl(0)).testTag("grid:sort:${state.sortBy}").semantics {
                    // BROWSE-08: the spoken name says what the control is, not just its value.
                    contentDescription = tr("Sort: {order}", "order" to sortName)
                    if (hasDirection) stateDescription = sortDirectionLabel(state.descending)
                }
            ) {
                val sortArrow = when {
                    !hasDirection -> null
                    state.descending -> "arrow-down"
                    else -> "arrow-up"
                }
                SortChipContent(sortName, sortArrow, leading = "sort")
            }
            if (onFilters != null) {
                // A funnel, and the number of filters on when there are any; the words are its spoken name.
                app.pictureshow.tv.FilterChip(
                    selected = state.filters.active,
                    onClick = onFilters,
                    modifier = sortControl(1).testTag("grid:filters").semantics {
                        contentDescription = filterChipLabel(state.filters)
                    }
                ) { SortChipContent(filterSummary(state.filters) ?: tr("Filter").takeIf { worded }, null, leading = "filter") }
            }
            if (onDisplay != null) {
                app.pictureshow.tv.AssistChip(
                    onClick = { viewing = true },
                    modifier = sortControl(2).testTag("grid:display").semantics {
                        contentDescription = tr("View: {look}", "look" to state.view.spoken)
                    }
                ) {
                    SortChipContent(tr("View").takeIf { worded }, null, leading = if (state.list) "list" else "grid")
                }
            }
            if (onShuffle != null && state.items.isNotEmpty()) {
                app.pictureshow.tv.AssistChip(
                    onClick = {
                        shuffled = true
                        onShuffle()
                    },
                    modifier = Modifier.focusRequester(
                        shuffleFocus
                    ).then(sortControl(3)).testTag("grid:shuffle").semantics {
                        contentDescription = tr("Shuffle")
                    }
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        val size = with(LocalDensity.current) { LocalTextStyle.current.fontSize.toDp() }
                        Icon(tvIcon("shuffle"), contentDescription = null, modifier = Modifier.size(size * 1.25f))
                        if (worded) Text(tr("Shuffle"), Modifier.clearAndSetSemantics {})
                    }
                }
            }
        }
    }
    val reveal = Modifier.revealFocusAfterFontChange(grid, pinnedHeight, revealKey)
    Box(
        modifier = Modifier.fillMaxSize().then(if (underTabs == null) Modifier.background(CatalogBackground) else Modifier)
            .testTag("grid").accessibilityGroup()
    ) {
        CompositionLocalProvider(LocalBringIntoViewSpec provides gridBringIntoView) {
            LazyVerticalGrid(
                // Six posters across a 1080p TV (Round 3, leg 194), or four wide tiles for Genres; the rail takes its own column.
                columns = when {
                    state.list -> GridCells.Fixed(1)
                    wideCards -> GridCells.Adaptive(GridWideMinWidth)
                    state.wide -> GridCells.Adaptive(GridWideMinWidth * state.size.scale)
                    else -> GridCells.Adaptive(GridPosterMinWidth * state.size.scale)
                },
                state = grid,
                modifier = Modifier.padding(top = underTabs ?: 0.dp).then(reveal).fillMaxSize().focusRestorer().testTag("grid:items")
                    .semantics { traversalIndex = 0f },
                // The grid reaches the screen's edges, so only the screen clips a focused card's 1.1x scale.
                contentPadding = PaddingValues(
                    // The first poster stands on the page's margin, under its name; the last leaves the rail its room.
                    start = TvLook.margin,
                    end = GridEndPadding + if (railShown) LetterRailWidth else 0.dp,
                    top = when {
                        underTabs != null -> 0.dp
                        pinStrip -> ContextStripHeight + 8.dp
                        else -> topPadding
                    },
                    bottom = 32.dp
                ),
                horizontalArrangement = Arrangement.spacedBy(if (state.list) 20.dp else 16.dp),
                verticalArrangement = Arrangement.spacedBy(if (state.list) 24.dp else 20.dp)
            ) {
                // The header scrolls with the cards: fixed above them it left 325 dp of a 540 dp screen, less than a
                // focused card with a three-line title needs at the largest system font.
                item(key = "grid:header", span = { GridItemSpan(maxLineSpan) }) {
                    Column(
                        Modifier.padding(bottom = if (underTabs == null) 12.dp else 0.dp).onFocusChanged {
                            headerFocused = it.hasFocus
                            if (it.hasFocus) {
                                heldDownFrom = -1
                                // A viewer who has moved on, by key or by a reader, isn't pulled back when a retry lands.
                                retryingFrom = -1
                            }
                        },
                        verticalArrangement = Arrangement.spacedBy(16.dp)
                    ) {
                        head?.invoke()
                        tabs?.invoke()
                        // Where the page's own bar has them already, the grid starts with its titles.
                        // Title, count and controls share one line, so the second row of posters starts on the first screen;
                        // large type puts the controls on a line of their own.
                        if (underTabs == null) {
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(28.dp),
                                verticalArrangement = Arrangement.spacedBy(16.dp),
                                itemVerticalAlignment = Alignment.CenterVertically
                            ) {
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                                    itemVerticalAlignment = Alignment.Bottom
                                ) {
                                    CatalogHeading(headerTitle, large = tabs == null)
                                    Text(
                                        itemCountLabel(state.total, state.parent, kind = contentKey as? app.pictureshow.core.LibraryTab),
                                        color = CatalogMuted,
                                        style = MaterialTheme.typography.titleMedium,
                                        modifier = Modifier.padding(bottom = 4.dp).testTag("grid:count")
                                    )
                                }
                                if (showSort) controls()
                            }
                        }
                        CatalogError(state.error.takeIf { state.items.isEmpty() } ?: state.refreshError, {
                            restored = false
                            if (state.error == null) retryFocusRequest++
                            onRetry()
                        }, Modifier.focusRequester(retry).testTag("grid:retry"))
                        if (state.loading && state.items.isEmpty()) {
                            val coming = if (wideCards || state.wide) Arriving.Wide else Arriving.Posters
                            val least = if (coming == Arriving.Wide) GridWideMinWidth else GridPosterMinWidth
                            val cell = if (wideCards) least else least * state.size.scale
                            ArrivingShapes(if (state.list) Arriving.Rows else coming, tr("Loading…"), tv = true, cell = cell)
                        }
                        if (!state.loading && state.items.isEmpty() && state.error == null) {
                            val clear = onClearFilters?.takeIf { state.filters.active }
                            EmptyPage(tvIcon(emptyGridIcon(state.parent)), emptyGridLabel(state.parent, state.filters), tv = true) {
                                if (clear != null) {
                                    Button(
                                        onClick = clear,
                                        modifier = Modifier.focusRequester(clearFiltersFocus).testTag("grid:clear-filters")
                                    ) {
                                        Text(tr("Clear filters"))
                                    }
                                }
                            }
                        }
                    }
                }
                gridItemsIndexed(state.items, key = { _, item -> item.id }) { index, item ->
                    val requester = remember(item.id) { FocusRequester() }
                    DisposableEffect(item.id) {
                        requests[item.id] = requester
                        onDispose { requests.remove(item.id) }
                    }
                    CatalogCard(
                        item = item,
                        account = state.account,
                        wide = state.list || wideCards || state.wide || item.type == "Episode",
                        width = null,
                        compact = state.list,
                        artworkUrl = artworkUrls[item.id],
                        onClick = { onOpen(item) },
                        modifier = Modifier.focusRequester(requester).testTag("grid:${item.id}").onFocusChanged {
                            if (!it.isFocused && focusedIndex == index) cardFocused = false
                            if (it.isFocused) {
                                cardFocused = true
                                selectedId = item.id
                                shuffled = false
                                focusedIndex = index
                                onNearEnd(index)
                                heldDownFrom = -1
                                retryingFrom = -1
                            }
                        }.onPreviewKeyEvent {
                            when {
                                it.type != KeyEventType.KeyDown -> false

                                it.key == Key.DirectionDown || it.key == Key.DirectionUp ->
                                    moveVertically(index, it.key == Key.DirectionDown)

                                it.key == Key.DirectionRight && railShown && lastInRow(index, grid.layoutInfo.maxSpan, items.size) ->
                                    focusRail()

                                else -> {
                                    dropWaitingMoves()
                                    false
                                }
                            }
                        }
                    )
                }
                if (pageFailed || retryingFrom >= 0) {
                    item(key = GRID_PAGE_RETRY, span = { GridItemSpan(maxLineSpan) }) {
                        val requester = remember { FocusRequester() }
                        DisposableEffect(Unit) {
                            requests[GRID_PAGE_RETRY] = requester
                            onDispose { requests.remove(GRID_PAGE_RETRY) }
                        }
                        GridPageFailure(
                            state.error,
                            onRetry = {
                                if (state.error != null) {
                                    retryingFrom = focusedIndex.coerceAtLeast(0)
                                    onRetry()
                                }
                            },
                            modifier = Modifier.focusRequester(requester).testTag("grid:page-retry").onPreviewKeyEvent {
                                when {
                                    it.type != KeyEventType.KeyDown -> false

                                    it.key == Key.DirectionUp -> {
                                        retryingFrom = -1
                                        moving?.cancel()
                                        focusCard(focusedIndex.coerceAtLeast(0), FocusDirection.Up)
                                    }

                                    // Nothing is below, and a platform search must not wrap anywhere.
                                    it.key == Key.DirectionDown -> true

                                    else -> false
                                }
                            }
                        )
                    }
                }
            }
        }
        val position = gridPositionLabel(if (cardFocused) focusedIndex else -1, state.total)
        if (underTabs != null) LaunchedEffect(position) { onPosition(position) }
        if (underTabs != null && showSort) {
            // The controls stand on the line of the page's tabs and stay while the titles scroll.
            Box(
                Modifier.align(Alignment.TopEnd).padding(end = TvLook.margin).height(underTabs - LibraryTabsGap)
                    .onSizeChanged { onControlsWidth(it.width) }
                    .onFocusChanged {
                        headerFocused = it.hasFocus
                        if (it.hasFocus) {
                            heldDownFrom = -1
                            retryingFrom = -1
                        }
                    },
                contentAlignment = Alignment.BottomEnd
            ) { controls() }
        }
        if (underTabs == null && stripTitle != null && (pinStrip || scrolled)) {
            ContextStrip(
                stripTitle,
                gridStripDetail(state.sortBy, state.descending).takeIf { showSort },
                Modifier.testTag("grid:strip"),
                // The strip's words end before the position counter rather than run under it (finding 7).
                trailingReserve = if (position != null) GridPositionReserve else 0.dp
            )
        }
        // Where the focused card is in the whole library, "12 / 330" (Round 3, leg 194).
        position?.takeIf { underTabs == null }?.let { position ->
            Text(
                position,
                color = CatalogMuted,
                style = MaterialTheme.typography.labelLarge,
                modifier = Modifier.align(Alignment.TopEnd)
                    .padding(top = ContextStripTopPadding + if (clockOffset) 40.dp else 8.dp, end = 48.dp)
                    .testTag("grid:position").semantics { hideFromAccessibility() }
            )
        }
        if (railShown) {
            LetterRail(
                railLetters,
                currentLetter,
                { railEntry },
                { railEntry = it },
                letterRequests,
                onJump = { letter -> onJump?.invoke(letter) },
                onLeave = { focusCard(focusedIndex.coerceIn(0, (items.size - 1).coerceAtLeast(0)), FocusDirection.Left) },
                modifier = Modifier.align(Alignment.CenterEnd).padding(top = ContextStripHeight, end = 12.dp, bottom = 16.dp)
            )
        }
    }
    var answeredRequest by remember { mutableIntStateOf(cardRequests) }
    LaunchedEffect(cardRequests) {
        if (cardRequests == answeredRequest) return@LaunchedEffect
        answeredRequest = cardRequests
        val index = focusedIndex.coerceIn(0, items.lastIndex.coerceAtLeast(0))
        focusCard(index, FocusDirection.Down)
        moving?.join()
        // The grid's restorer sends whoever comes in from outside to its last stop, which can be Sort. From there it's a plain move.
        if (!cardFocused) focusCard(index, FocusDirection.Down)
    }
    if (sorting) CatalogSortPicker(state, onSort) { sorting = false }
    // A letter jump has loaded through its title: it takes focus once, wherever the grid was.
    LaunchedEffect(state.jumpTarget) {
        val target = state.jumpTarget ?: return@LaunchedEffect
        val index = items.indexOfFirst { it.id == target }
        if (index >= 0) {
            dropWaitingMoves()
            focusCard(index, FocusDirection.Down)
        }
        onJumpDone()
    }
    // Keyed on the state rather than the chips' clicks, so a reader's click and anything else that changes the sort count.
    LaunchedEffect(state.sortBy, state.descending, state.filters, state.view) {
        dropWaitingMoves()
        retryingFrom = -1
        // A new list: Down from the header starts at its first card, not the old list's place (finding 7).
        if (!cardFocused) focusedIndex = -1
    }
    // The error is a key too: an instant answer can take a retry from failed back to not loading within one frame.
    LaunchedEffect(state.loading, state.items.size, state.error) {
        if (!state.loading) {
            releaseHold()
            settlePageRetry()
        }
    }
    LaunchedEffect(heldDownFrom) {
        if (heldDownFrom >= 0) {
            // In frames, so a repeat of the key can't starve it and it stops with the screen.
            val pressed = withFrameMillis { it }
            do {
                val now = withFrameMillis { it }
            } while (now - pressed < GRID_HOLD_CAP_MILLIS)
            releaseHold()
        }
    }
    LaunchedEffect(state.filters, state.items.isEmpty(), state.loading, state.error) {
        if (!state.loading && state.items.isEmpty() && state.error == null && state.filters.active && onClearFilters != null) {
            grid.requestScrollToItem(0)
            withFrameNanos { }
            clearFiltersFocus.requestFocus()
            restored = true
        }
    }
    LaunchedEffect(state.items.isNotEmpty()) {
        if (!backToShuffle || state.items.isEmpty()) return@LaunchedEffect
        restored = true
        grid.requestScrollToItem(0)
        repeat(8) {
            withFrameNanos { }
            if (shuffleFocus.requestIfAttached()) return@LaunchedEffect
        }
    }
    LaunchedEffect(state.items.map(MediaItem::id), state.loading, retryFocusRequest, suppressInitialFocus) {
        if (suppressInitialFocus) {
            restored = true
            return@LaunchedEffect
        }
        if (!state.loading && !restored) {
            withFrameNanos { }
            val focused = if (state.items.isNotEmpty()) {
                val index = state.items.indexOfFirst { it.id == selectedId }.coerceAtLeast(0)
                val position = index + GRID_HEADER_ITEMS
                if (grid.layoutInfo.visibleItemsInfo.none { it.index == position }) grid.requestScrollToItem(position)
                withFrameNanos { }
                requestAttached(requests, state.items[index].id)
            } else if (state.error != null) {
                retry.requestFocus()
            } else if (state.filters.active && onClearFilters != null) {
                clearFiltersFocus.requestFocus()
            } else {
                if (showSort) firstSort.requestFocus() else true
            }
            // A failed card request uses the existing sort fallback instead of leaving controls hidden. The header is an
            // item now, and is detached when the restored card is far down the grid.
            if (!focused && showSort && grid.layoutInfo.visibleItemsInfo.none { it.index == 0 }) {
                grid.requestScrollToItem(0)
                withFrameNanos { }
            }
            restored = focused || (showSort && firstSort.requestFocus())
        }
    }
    LaunchedEffect(grid, state.items.size) {
        snapshotFlow { grid.layoutInfo.visibleItemsInfo.lastOrNull()?.index }.collect { index ->
            if (index != null && index >= GRID_HEADER_ITEMS) onNearEnd(index - GRID_HEADER_ITEMS)
        }
    }
}

/** The grid's items before its first card: the header. */
private const val GRID_HEADER_ITEMS = 1

/** The key of the footer shown after the last card when the next page failed, and of its Retry's focus requester. */
private const val GRID_PAGE_RETRY = "grid:page-failure"

/**
 * Above the focused card's lifted top at the 30% pivot, so a strip over the content never covers it. The same at every font
 * size, so its text clears the overscan margin (space.tv.safeTop) with [ContextStripTopPadding] above it.
 */
internal val ContextStripHeight = 56.dp

private val ContextStripTopPadding = 20.dp

/**
 * One line saying what a scrolled grid or a collapsed head took off the screen. The name gives way to the [detail] when
 * there's no room for both. Marked as not for a screen reader, since the viewer hears where they are from the card, but TV
 * TalkBack still stops on it when nothing is above it. So a fixed head doesn't collapse under a reader (fixedHeadCollapses).
 */
/** The card at [index] has nothing to its right: the last column, or the last card. */
internal fun lastInRow(index: Int, span: Int, count: Int): Boolean = index % span.coerceAtLeast(1) == span - 1 || index == count - 1

/** A grid poster's least width: six across a 960 dp (1080p) TV with the letter rail beside them. */
private val GridPosterMinWidth = 118.dp

/** A landscape genre tile's least width: four across a 960 dp (1080p) TV. */
private val GridWideMinWidth = 190.dp

/** The letter rail's column at the grid's right edge. */
internal val LetterRailWidth = 32.dp

/** 27 entries fill 459 dp: the screen's 540 under the strip, with letters ~13 sp tall enough to read from a couch. */
private val LetterRailEntryHeight = 17.dp

/**
 * BROWSE-05 on TV: # and A–Z down the right edge. Letters with titles take focus; the rest are drawn dim and are skipped.
 * Up and Down move between letters and hold at the ends, OK jumps, Left goes back to the card the viewer came from.
 */
@Composable
internal fun LetterRail(
    letters: List<String>,
    current: String?,
    entry: () -> String?,
    onEntry: (String) -> Unit,
    requests: Map<String, FocusRequester>,
    onJump: (String) -> Unit,
    onLeave: () -> Boolean,
    modifier: Modifier = Modifier
) {
    Column(
        // The whole of # to Z always fits: under a library's tabs and strip there is less than 27 full entries' height,
        // and fixed entries ran the bar off the bottom (X cut, Y and Z gone), so each takes its share, up to its full height.
        modifier.width(LetterRailWidth).fillMaxHeight().testTag("grid:rail").semantics { traversalIndex = 2f },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        // One tab stop (finding 10): only one letter is focusable at a time, the one last moved to, else the current
        // card's, else the first. Tab and a header's Right land on it; Up and Down move it.
        // Read when focus asks, so a move set just before its requestFocus counts.
        fun stop() = entry()?.takeIf { it in letters } ?: current?.takeIf { it in letters } ?: letters.firstOrNull()
        fun move(to: String?) {
            if (to == null) return
            onEntry(to)
            requests.getValue(to).requestFocus()
        }
        JUMP_LETTERS.forEach { letter ->
            val enabled = letter in letters
            var focused by remember { mutableStateOf(false) }
            val position = letters.indexOf(letter)
            Box(
                Modifier.width(LetterRailWidth).weight(1f, fill = false).heightIn(max = LetterRailEntryHeight)
                    .then(
                        if (enabled) {
                            Modifier.focusRequester(requests.getValue(letter))
                                .focusProperties { canFocus = letter == stop() }
                                .onFocusChanged { focused = it.isFocused }
                                .onPreviewKeyEvent {
                                    val click = it.key == Key.DirectionCenter || it.key == Key.Enter || it.key == Key.NumPadEnter
                                    when {
                                        click -> {
                                            if (it.type == KeyEventType.KeyUp) onJump(letter)
                                            true
                                        }

                                        it.type != KeyEventType.KeyDown -> false

                                        it.key == Key.DirectionUp -> {
                                            move(letters.getOrNull(position - 1))
                                            true
                                        }

                                        it.key == Key.DirectionDown -> {
                                            move(letters.getOrNull(position + 1))
                                            true
                                        }

                                        // Back to the card; if there is none to take focus, the platform's own Left search.
                                        it.key == Key.DirectionLeft -> onLeave()

                                        it.key == Key.DirectionRight -> true

                                        else -> false
                                    }
                                }
                                // Focusable in every input mode: clickable alone is focusable only outside touch mode.
                                .semantics {
                                    role = Role.Button
                                    onClick {
                                        onJump(letter)
                                        true
                                    }
                                }
                                .focusable()
                        } else {
                            Modifier
                        }
                    )
                    .background(if (focused) DarkLook.focus else Color.Transparent, CircleShape)
                    .semantics {
                        contentDescription = if (letter == "#") {
                            tr("Jump to titles starting with a number or symbol")
                        } else {
                            tr("Jump to {letter}", "letter" to letter)
                        }
                        if (!enabled) disabled()
                    }
                    .testTag("grid:rail:$letter"),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    letter,
                    style = TvType.small,
                    color = when {
                        focused -> CatalogBackground
                        !enabled -> CatalogMuted.copy(alpha = .3f)
                        letter == current -> DarkLook.amber
                        else -> CardTitle
                    }
                )
            }
        }
    }
}

@Composable
internal fun ContextStrip(title: String, detail: String?, modifier: Modifier = Modifier, trailingReserve: Dp = 0.dp) {
    Row(
        modifier.fillMaxWidth().height(ContextStripHeight).background(CatalogBackground)
            .semantics(mergeDescendants = true) { hideFromAccessibility() }
            .padding(start = 48.dp, end = 48.dp + trailingReserve, top = ContextStripTopPadding),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(title, modifier = Modifier.weight(1f, fill = false), maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (detail != null) Text(" · $detail", color = CatalogMuted, maxLines = 1, softWrap = false)
    }
}

/**
 * Text and a mark drawn as a shape. As characters, the check and arrows come from a fallback font whose taller line made
 * those chips higher than their neighbours at large sizes.
 */
@Composable
private fun SortChipContent(title: String?, icon: String?, leading: String? = null) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        val size = with(LocalDensity.current) { LocalTextStyle.current.fontSize.toDp() }
        // The leading mark says what the control is (sort, filter, view) at a glance; it is a touch larger than the text.
        if (leading != null) Icon(touchActionIcon(leading), contentDescription = null, modifier = Modifier.size(size * 1.25f))
        // Every chip speaks its whole name ("Sort: Name", "Filters (2)"); the visible word or count is not said again.
        if (title != null) Text(title, Modifier.clearAndSetSemantics {})
        if (icon != null) Icon(touchActionIcon(icon), contentDescription = null, modifier = Modifier.size(size))
    }
}

/** Room the strip leaves at its end for the position counter, "9,999 / 9,999" at the largest font. */
private val GridPositionReserve = 160.dp

/** How far down the viewport a card lands when a move has to scroll to reach it; the TV pivot's 30%. */
private const val GRID_ARRIVAL_FRACTION = .3f

/** Right of the last poster: clear of the letter rail's own margin, and what keeps six posters at the drawn 128 dp. */
private val GridEndPadding = 64.dp

/** From the foot of a library's tabs to its first poster's room. */
internal val LibraryTabsGap = 6.dp

/** Clear space kept outside a focused card's scaled edge and its border. */
internal val FocusedCardMargin = 8.dp

/**
 * Moves a fixed header off the screen, still composed and focusable, so the content below it gets its height. A card
 * whose title has unbounded lines (see CatalogCard above 1.15) would not fit under the header otherwise.
 */
internal fun Modifier.collapsedOffScreen(collapsed: Boolean): Modifier = layout { measurable, constraints ->
    val placeable = measurable.measure(constraints)
    val height = if (collapsed) 0 else placeable.height
    layout(placeable.width, height) {
        placeable.placeRelative(0, if (collapsed) -placeable.height - CollapsedHeaderClearance.roundToPx() else 0)
    }
}

/**
 * Spreads a strip over the screen padding around it, up to the screen's top. It reports only the height that reaches past
 * [topPadding] and [gapBelow], so whatever follows after that gap starts exactly at the strip's bottom.
 */
internal fun Modifier.pinnedToScreenTop(horizontalPadding: Dp, topPadding: Dp, gapBelow: Dp): Modifier = layout { measurable, constraints ->
    val horizontal = horizontalPadding.roundToPx()
    val width = constraints.maxWidth + 2 * horizontal
    val placeable = measurable.measure(constraints.copy(minWidth = width, maxWidth = width))
    val reported = (placeable.height - topPadding.roundToPx() - gapBelow.roundToPx()).coerceAtLeast(0)
    layout(constraints.maxWidth, reported) { placeable.placeRelative(-horizontal, -topPadding.roundToPx()) }
}

/** More than any screen padding above a collapsed header, so no sliver of it shows. */
private val CollapsedHeaderClearance = 64.dp

/** Tracks the scroller's viewport and its focused descendant. Layout data, so no recomposition when they change. */
private class FocusedInScroller {
    var viewport: LayoutCoordinates? = null
    var focused: LayoutCoordinates? = null
}

/**
 * For a TV scroller's modifier. A font change keeps the activity (fontScale is in configChanges), and the platform only
 * re-reveals a focused child when the viewport shrinks, not when the child or what's above it grows, so a focused control
 * low on the page would end up below the screen.
 *
 * onFocusedBoundsChanged is deprecated with a note that it will become a no-op. Its replacement is on
 * FocusTargetModifierNode, which would add a focus level to every scroller. If it does go, the inPlaceFontChange tests fail.
 * A change of [key] reveals the same way: the caller's way of saying a head moved in or out of the scroller.
 */
@Suppress("DEPRECATION")
@OptIn(ExperimentalFoundationApi::class)
internal fun Modifier.revealFocusAfterFontChange(scroller: ScrollableState, topInset: Dp = 0.dp, key: Any? = null): Modifier = composed {
    val density = LocalDensity.current
    val margin = with(density) { FocusedCardMargin.toPx() }
    val inset = with(density) { topInset.toPx() }
    val tracked = remember { FocusedInScroller() }
    var revealedFor by remember { mutableStateOf(density.fontScale to key) }
    LaunchedEffect(density.fontScale, key) {
        if ((density.fontScale to key) == revealedFor) return@LaunchedEffect
        revealedFor = density.fontScale to key
        // The grown layout is in place after the frame this composition belongs to.
        repeat(2) { withFrameNanos { } }
        val viewport = tracked.viewport?.takeIf { it.isAttached } ?: return@LaunchedEffect
        val focused = tracked.focused?.takeIf { it.isAttached } ?: return@LaunchedEffect
        val bounds = viewport.localBoundingBoxOf(focused, clipBounds = false)
        val viewportHeight = viewport.size.height.toFloat()
        scroller.scrollBy(focusedCardScrollDistance(bounds.top, bounds.height, viewportHeight, margin, 0f, topInset = inset))
    }
    Modifier.onGloballyPositioned { tracked.viewport = it }.onFocusedBoundsChanged { tracked.focused = it }
}

/** tv-material draws a focused card at 1.1x about its centre, so 5% of its height lies past each layout edge. */
private const val FOCUS_SCALE_OVERHANG = .05f

/**
 * Scroll distance that shows the whole focused card, its focus scale included, keeping [wanted], the platform's distance,
 * when that does. The platform counts only the layout bounds: on TV it puts a card that doesn't fit below its 30% pivot
 * flush with the viewport's end, so the scale's overhang was cut there. A card that can't fit shows from its top.
 * [scrollToTop] is the current scroll when the focus belongs with the header: the distance back to the top if the card
 * fits there. [topInset] is what's pinned over the top of the viewport.
 */
/** A focused card's scaled edges and [margin] lie inside the list without scrolling. */
internal fun fitsWithFocusOverhang(offset: Float, size: Float, containerSize: Float, margin: Float): Boolean {
    val overhang = size * FOCUS_SCALE_OVERHANG + margin
    return offset >= overhang && offset + size + overhang <= containerSize
}

internal fun focusedCardScrollDistance(
    offset: Float,
    size: Float,
    containerSize: Float,
    margin: Float,
    wanted: Float,
    scrollToTop: Float? = null,
    topInset: Float = 0f
): Float {
    val overhang = size * FOCUS_SCALE_OVERHANG + margin
    if (size + 2 * overhang + topInset >= containerSize) return offset - overhang - topInset
    if (scrollToTop != null && offset + scrollToTop + size + overhang <= containerSize) return -scrollToTop
    val top = offset - wanted
    return when {
        top < overhang + topInset -> offset - overhang - topInset
        top + size + overhang > containerSize -> offset + size + overhang - containerSize
        else -> wanted
    }
}

/**
 * A shelf's section title sits [above] the card's top and ends [gap] above it. After [distance], the title is whole in the list
 * or wholly out of it, never cut by the top edge into half a word. It comes into view with the card when both fit; when they
 * don't, it goes wholly under the edge, unless the card's own scaled edge would follow it, which only a card taller than
 * the screen can do: then the title comes into view whole above the card.
 */
internal fun sectionTitleScrollDistance(
    distance: Float,
    offset: Float,
    size: Float,
    containerSize: Float,
    margin: Float,
    above: Float,
    gap: Float
): Float {
    val top = offset - distance
    if (top >= above || top <= gap) return distance
    if (above + size + size * FOCUS_SCALE_OVERHANG + margin <= containerSize) return offset - above
    val overhang = size * FOCUS_SCALE_OVERHANG
    // An overhang deeper than the gap would leave part of the title above it: bring the title whole instead, as a card
    // this tall passes the list's end either way.
    return if (overhang <= gap) offset - gap else offset - maxOf(above, overhang)
}

@OptIn(ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)
@Composable
internal fun CatalogDetail(
    state: CatalogDetailState,
    onOpen: (MediaItem) -> Unit,
    onSeason: (MediaItem) -> Unit,
    onPlayed: () -> Unit,
    onFavorite: () -> Unit,
    onRetry: () -> Unit,
    onPlay: (MediaItem, Boolean) -> Unit = { _, _ -> },
    onFocusRestored: (String, Boolean) -> Unit = { _, _ -> },
    onPendingAction: ((() -> Unit) -> Boolean)? = null,
    onPendingFocus: () -> Unit = {},
    origin: MediaItem? = null,
    onPendingControlsReady: (Boolean) -> Unit = {},
    onControlsShown: () -> Unit = {},
    onPendingQueueNeeded: () -> Unit = {},
    onPendingQueueExpired: (() -> Boolean)? = null,
    onPlayedRequest: () -> Unit = {},
    recordingContext: Boolean = false,
    onDownload: ((MediaItem, String?, String?) -> Unit)? = null,
    /** Trailers, Extras and More like this under the title (CAT-30..32); they arrive after the page and never hold it. */
    discovery: List<DiscoveryRow> = emptyList(),
    onDiscovery: (DiscoveryEntry) -> Unit = {},
    /** SUB-DL: open the subtitle download panel for this title; null hides Find subtitles. */
    onSubtitleDownload: ((MediaItem) -> Unit)? = null,
    /** CAT-33: play from a chapter's start, in milliseconds; null starts it through [onPlay] instead. */
    onPlayAt: ((MediaItem, Long) -> Unit)? = null,
    /** CAT-06b: the Season page's header now describes this episode; the model reads its file facts once. */
    onEpisodeShown: (MediaItem) -> Unit = {},
    /**
     * CAT-33: the title's trickplay frame at a position in milliseconds, for a chapter the server has no still of; null
     * (or a null frame) leaves the chapter's quiet tile.
     */
    chapterFrame: (suspend (MediaItem, Long) -> ImageBitmap?)? = null,
    /** CAT-05: Shuffle on a Series page plays a random episode; null hides it. */
    onShuffle: (() -> Unit)? = null,
    /** PLAY-65: what Play will open and what it could open instead; null shows no line. */
    choice: PlayChoiceState? = null,
    /** Everything else this title offers; Find subtitles is in it. */
    menu: TitleMenuState? = null,
    /** CAT-06b: marks the episode a Season page names watched (true) or a favorite (false); null marks the season. */
    onEpisodeMark: ((MediaItem, Boolean) -> Unit)? = null
) {
    val lifecycleState by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    DisposableEffect(Unit) {
        detailTiming("composition-first")
        onDispose { }
    }
    val reportFocus by rememberUpdatedState(onFocusRestored)
    val focusHost = LocalView.current
    val list = rememberLazyListState()
    val initial = remember { FocusRequester() }
    val retry = remember { FocusRequester() }
    var selectedSection by rememberSaveable { mutableStateOf("header") }
    var selectedId by rememberSaveable { mutableStateOf("") }
    // Sticky for this page: once the actions have wrapped, the hero stays short, so the page never jumps back.
    var actionsWrapped by rememberSaveable { mutableStateOf(false) }
    var restored by remember { mutableStateOf(false) }
    var arrivalPending by remember { mutableStateOf(true) }
    var playbackReturn by remember { mutableStateOf(state.playbackPending) }
    var playbackLayout by rememberSaveable { mutableStateOf(state.playbackPending) }
    var playbackHeader by remember { mutableStateOf<MediaItem?>(null) }
    var pendingFailed by remember { mutableStateOf(false) }
    var commandNotice by remember { mutableStateOf<String?>(null) }
    var pendingExpired by remember { mutableStateOf(false) }
    var expiryReported by remember { mutableStateOf(false) }
    var recoveryMessage by remember { mutableStateOf<String?>(null) }
    var retryWorking by remember { mutableStateOf(false) }
    var retryCueBaseline by remember { mutableStateOf<Long?>(null) }
    var recoveryFocusOwned by remember { mutableStateOf(false) }
    var recoveryTarget by remember { mutableStateOf<String?>(null) }
    var recoveryTargetInputRevision by remember { mutableIntStateOf(-1) }
    var retryFocused by remember { mutableStateOf(false) }
    var recoverySelectKey by remember { mutableStateOf<Key?>(null) }
    var mutationDataReady by remember {
        mutableStateOf(!state.loading && !state.playbackPending && state.error == null && state.item != null)
    }
    // Report acknowledgement can precede this model's authoritative read. Keep its
    // existing header live until loading and item readiness agree on the fresh state.
    val coldWaiting = app.pictureshow.core.detailNeedsPendingControls(
        state.loading,
        arrivalPending,
        onPendingAction != null,
        playbackReturn || state.playbackPending
    )
    val playbackWaiting = state.playbackPending ||
        coldWaiting ||
        (playbackReturn && state.error == null && state.loading)
    var semanticsRevealed by remember { mutableStateOf(false) }
    var pendingSemanticsRevealed by remember { mutableStateOf(false) }
    val pendingPresentationVisible = app.pictureshow.core.detailPendingPresentationVisible(
        playbackWaiting,
        lifecycleState == Lifecycle.State.RESUMED,
        pendingSemanticsRevealed
    )
    var presentHeldLabels by remember(pendingPresentationVisible) { mutableStateOf(false) }
    LaunchedEffect(pendingPresentationVisible) {
        if (pendingPresentationVisible) {
            delay(app.pictureshow.core.DETAIL_PENDING_LABEL_GRACE_MILLIS)
            presentHeldLabels = true
        }
    }
    var pendingFocusRestored by remember { mutableStateOf(false) }
    val pendingFocus = remember { FocusRequester() }
    val playedFocus = remember { FocusRequester() }
    val favoriteFocus = remember { FocusRequester() }
    val fromStartFocus = remember { FocusRequester() }
    var pendingHeaderTarget by remember { mutableStateOf("primary") }

    // A page opened from More brings the remote back to More.
    val moreFocus = remember { FocusRequester() }
    var leftFromMore by rememberSaveable { mutableStateOf(false) }
    var headerInputTarget by remember { mutableStateOf<String?>(null) }
    var pendingViewerMoved by remember { mutableStateOf(false) }
    val readiness = remember { app.pictureshow.core.DetailReadyFeedback() }
    val pendingFeedback = remember { app.pictureshow.core.DetailPendingFeedback() }
    var readyDeliveryTarget by remember { mutableStateOf<String?>(null) }
    var readyDeliveryLabel by remember { mutableStateOf<String?>(null) }
    // TalkBack keeps one waiting content-change utterance: a newer one replaces it. Give a
    // pending cue queued behind arrival speech its turn before Ready can replace it.
    var pendingCueRevision by remember { mutableIntStateOf(0) }
    var pendingCueQueued by remember { mutableStateOf(false) }
    LaunchedEffect(pendingCueRevision) {
        if (pendingCueRevision > 0) {
            delay(app.pictureshow.core.DETAIL_READY_AFTER_PENDING_CUE_MILLIS)
            pendingCueQueued = false
        }
    }
    val feedbackChannel =
        rememberDetailFeedbackChannel(playbackWaiting && pendingSemanticsRevealed && lifecycleState == Lifecycle.State.RESUMED) { target ->
            if (target == headerInputTarget) readiness.presented(target)
        }
    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) {
        retryCueBaseline = null
        feedbackChannel.clearReaderFocus()
    }
    val readerMovement = remember { PlaybackReaderMovement() }
    val reportLive by rememberUpdatedState(onPendingControlsReady)
    DisposableEffect(Unit) {
        onDispose {
            reportLive(false)
            recoverySelectKey = null
        }
    }
    // A failed authoritative read (unlike a failed write) cannot expose stale commands.
    // The action budget ends in this same recovery state, before the transport timer fires.
    val readFailure = app.pictureshow.core.detailReadHasFailure(state.readFailed, state.error, mutationDataReady)
    val readSettled = !state.loading &&
        state.error == null &&
        !state.readFailed &&
        (!state.playbackPending || state.readSucceeded)
    // Derive settlement in this composition: an effect with the previous recovery value
    // must not re-arm pendingFailed after the successful read's SideEffect clears it.
    val recoveryActive = !readSettled && (recoveryMessage != null || readFailure || (pendingExpired && playbackWaiting))
    // A second refresh may start while focus is being acknowledged. Retain the
    // same recovery node until that read settles too; readiness still uses the model.
    val recoveryHandoff = !recoveryActive && recoveryFocusOwned && state.error == null && !state.readFailed
    val showRecovery = recoveryActive || recoveryHandoff
    DetailFeedbackEvents(recoveryActive && !retryFocused && lifecycleState == Lifecycle.State.RESUMED)
    val pendingControlsLive = !recoveryActive &&
        playbackWaiting &&
        lifecycleState == Lifecycle.State.RESUMED &&
        pendingSemanticsRevealed &&
        pendingFocusRestored &&
        headerInputTarget != null &&
        state.error == null
    SideEffect {
        arrivalPending = app.pictureshow.core.detailArrivalStillPending(arrivalPending, restored)
        if (!showRecovery) retryFocused = false
        if (readFailure && state.error != null) recoveryMessage = state.error
        if (readSettled) {
            if (pendingExpired && recoveryMessage != null) commandNotice = null
            recoveryMessage = null
            pendingExpired = false
            pendingFailed = false
        }
        // A write error can be retried against the last fresh item; a failed playback
        // reload cannot. Loading invalidates this marker until an error-free read lands.
        if (state.loading || playbackWaiting || state.readFailed) {
            mutationDataReady = false
        } else if (state.error == null && state.item != null) {
            mutationDataReady = true
            if (commandNotice == changesLater) commandNotice = null
        }
        if (state.playbackPending && state.error == null && !pendingFailed) playbackReturn = true
        if (playbackWaiting && !coldWaiting) {
            playbackLayout = true
            if (playbackHeader == null) playbackHeader = state.item ?: origin
        }
        if (playbackWaiting && !recoveryActive && !pendingFailed && state.error == null && lifecycleState == Lifecycle.State.RESUMED) {
            onPendingQueueNeeded()
        }
        reportLive(pendingControlsLive)
    }
    val cueAccessibility = focusHost.context.getSystemService(android.content.Context.ACCESSIBILITY_SERVICE)
        as android.view.accessibility.AccessibilityManager
    DisposableEffect(cueAccessibility) {
        val listener = android.view.accessibility.AccessibilityManager.AccessibilityStateChangeListener { enabled ->
            if (!enabled) {
                readiness.cancel()
                readyDeliveryTarget = null
            }
        }
        cueAccessibility.addAccessibilityStateChangeListener(listener)
        onDispose { cueAccessibility.removeAccessibilityStateChangeListener(listener) }
    }
    val reportPendingFocus by rememberUpdatedState(onPendingFocus)
    var focusInputRevision by remember { mutableIntStateOf(0) }
    val requests = remember { mutableMapOf<String, FocusRequester>() }
    val scope = rememberCoroutineScope()
    var movement by remember { mutableStateOf<Job?>(null) }
    var rowSelections by rememberSaveable { mutableStateOf(mapOf<String, String>()) }
    val item = state.item ?: origin.takeIf { playbackWaiting || recoveryActive }
    // Route cards can have less metadata than the authoritative item. During a return,
    // keep the published presentation; only fresh command data may change underneath it.
    val headerItem = playbackHeader ?: item
    // CAT-06b: a Season page shows one episode at a time. It starts as the one Play would start (the next unfinished);
    // focusing a strip card makes that card's episode the shown one, and leaving the strip keeps it, so the header, the
    // Play label and what Play starts always agree ("Play S1 E3 · Prisoners of Love" after resting on E3).
    // A show opens as the same page on the season the viewer is in, so its page is about an episode too.
    val seasonEpisodes = item?.type in listOf("Series", "Season") && !recordingContext
    var shownEpisodeId by rememberSaveable(item?.id) { mutableStateOf<String?>(null) }
    // Back from an episode reached inside the player, the page names that one and not the one the viewer started from.
    val leftOn = LocalLeftOn.current
    LaunchedEffect(leftOn, item?.id) {
        if (leftOn == null || !seasonEpisodes) return@LaunchedEffect
        shownEpisodeId = leftOn
        // Its card takes the focus too: OK there plays the episode the page names.
        rowSelections = rowSelections + ("episodes" to leftOn)
        if (selectedSection == "episodes") selectedId = leftOn
    }
    // The player ran on into another season: the page opens that one's tab.
    val leftIn = LocalLeftInSeason.current
    var followed by rememberSaveable(leftIn) { mutableStateOf(false) }
    LaunchedEffect(leftIn, state.seasons, state.selectedSeasonId, state.loading) {
        if (leftIn == null || followed || state.loading || state.seasons.isEmpty() || !seasonEpisodes) return@LaunchedEffect
        followed = true
        if (leftIn != state.shownSeason?.id) state.seasons.firstOrNull { it.id == leftIn }?.let(onSeason)
    }
    // A whole season or show was marked: the episode kept on the page has nothing to take back any more.
    var wholeMarks by rememberSaveable(item?.id) { mutableIntStateOf(state.wholeMarks) }
    LaunchedEffect(state.wholeMarks) {
        if (state.wholeMarks != wholeMarks) shownEpisodeId = null
        wholeMarks = state.wholeMarks
    }
    fun playEpisode(nextUp: List<MediaItem>) = if (seasonEpisodes) {
        app.pictureshow.core.showPageEpisode(item, state.shownSeason, state.episodes, shownEpisodeId, nextUp)
    } else {
        app.pictureshow.core.detailPlayItem(item, nextUp, state.episodes)
    }
    // The episode the page is about, for its header, Play and the round buttons alike. While a viewing's read lands, the
    // one just finished is passed over, as the header does.
    val pageEpisode = playEpisode(if (playbackWaiting) state.nextUp.filterNot { it.userData.played } else state.nextUp)
    val playItem = if (playbackWaiting) null else pageEpisode
    // What Favorite, Download and Mark watched act on, and whose state they show: the episode a Season page names, else the
    // title itself.
    val marked = if (seasonEpisodes && onEpisodeMark != null) {
        // A show's next episode can be one its seasons don't list; then the buttons are the show's own.
        pageEpisode?.takeIf { next -> item?.type == "Season" || state.episodes.any { it.id == next.id } }
    } else {
        null
    }
    val latestEpisodes by rememberUpdatedState(state.episodes)

    /** The fresh copy of the episode a button [named] when it was pressed; null once it is gone or was watched meanwhile. */
    fun stillNamed(named: MediaItem?): MediaItem? = named?.let { before ->
        latestEpisodes.firstOrNull { it.id == before.id && !it.isMissing && (before.isWatched || !it.isWatched) }
    }

    // The episode is the one the page named when the button was pressed, which a press that waits its turn keeps.
    // A lambda, not a local fun: two references to one local fun count as equal, so rememberUpdatedState would keep the
    // first, and a press accepted while the page loaded would find it loading for ever.
    val mark: (MediaItem?, Boolean) -> Unit = { episode, watched ->
        if (state.loading && seasonEpisodes) {
            commandNotice = changesLater
        } else if (episode != null) {
            // Marking it moves nothing: the page goes on naming this episode, so the same button takes the mark back.
            if (watched) shownEpisodeId = episode.id
            onEpisodeMark?.invoke(episode, watched)
        } else if (watched && menu != null && item?.type == "Series") {
            menu.askWholeShow()
        } else if (watched) {
            onPlayed()
        } else {
            onFavorite()
        }
    }
    val reportShown by rememberUpdatedState(onControlsShown)
    LaunchedEffect(readSettled, lifecycleState, item?.id) {
        // Play or Resume stands on the page from this composition's frame; its focus follows a few frames later.
        if (readSettled && lifecycleState == Lifecycle.State.RESUMED && playItem != null) reportShown()
    }
    // A new returning model deliberately clears stale data. The route still identifies its
    // capabilities; queued actions below continue to require the authoritative fresh state.
    val pendingItem = state.item ?: origin
    val pendingCanPlay = when (pendingItem?.type) {
        "Movie", "Episode", "Video" -> pendingItem?.isMissing != true
        "Series" -> state.nextUp.isNotEmpty() || state.episodes.isNotEmpty() || pendingItem?.isEmptyContainer == false
        "Season" -> state.episodes.isNotEmpty() || pendingItem?.isEmptyContainer == false
        else -> false
    }
    // PLAY-17: back from this title's natural end, Play reads "Play again" and starts at the beginning.
    val playsAgain = pendingItem?.let { app.pictureshow.core.detailPlaysAgain(it, state.finishedLine != null) } == true
    val latestPlaysAgain by rememberUpdatedState(playsAgain)
    val latestPlaybackReady by rememberUpdatedState(!recoveryActive && !state.loading && !playbackWaiting && state.error == null)
    val latestPlayItem by rememberUpdatedState(playItem)
    val latestOnPlay by rememberUpdatedState(onPlay)
    val latestItem by rememberUpdatedState(state.item)
    val latestBusy by rememberUpdatedState(state.busy)
    val latestMark by rememberUpdatedState(mark)
    val reportPlayedRequest by rememberUpdatedState(onPlayedRequest)
    val queuePendingAction by rememberUpdatedState(onPendingAction)
    // The handoff releases intents in order. Mutations can remain busy across frames;
    // serialize them here so a following intent cannot be silently dropped by the VM.
    // This composition owns the consumer, so navigation cancels any work not yet started.
    var commandGeneration by remember { mutableIntStateOf(0) }
    var readyQueuedTargets by remember { mutableStateOf(emptySet<String>()) }
    var requestCueTarget by remember { mutableStateOf<String?>(null) }
    var requestCueVersion by remember { mutableStateOf(0L) }
    val requestFeedback = remember { app.pictureshow.core.DetailRequestFeedback() }
    val freshCommands = remember { kotlinx.coroutines.channels.Channel<DetailCommand>(32) }
    val latestError by rememberUpdatedState(state.error)
    val latestLifecycle by rememberUpdatedState(lifecycleState)
    val latestMutationReady by rememberUpdatedState(
        !recoveryActive && !state.readFailed && mutationDataReady && !state.loading && !playbackWaiting && state.item != null
    )
    LaunchedEffect(Unit) {
        for ((generation, mutationTarget, command) in freshCommands) {
            androidx.compose.runtime.snapshotFlow {
                generation != commandGeneration ||
                    (latestError != null && (mutationTarget == null || !latestMutationReady)) ||
                    (
                        (if (mutationTarget != null) latestMutationReady else latestPlaybackReady) &&
                            !latestBusy &&
                            latestLifecycle == Lifecycle.State.RESUMED
                        )
            }.first { it }
            if (generation == commandGeneration) {
                if (latestError == null || (mutationTarget != null && latestMutationReady)) {
                    command()
                } else {
                    commandNotice = changeNotSaved
                }
                mutationTarget?.let { readyQueuedTargets = readyQueuedTargets - it }
            }
            // Give optimistic busy/loading state a composition before taking another command.
            repeat(2) { withFrameNanos { } }
        }
    }
    var waitHadRequest by remember { mutableStateOf(false) }
    val rawRecoveryReason = (state.error ?: recoveryMessage ?: tr("The server has not finished loading. Retry to reload the item.")) +
        if (waitHadRequest && pendingExpired) " " + tr("The previous request expired and will not run.") else ""
    var previousFailure by remember { mutableStateOf<app.pictureshow.core.DetailFailurePresentation?>(null) }
    val failureKey = app.pictureshow.core.detailFailureKey(
        readRecovery = recoveryActive,
        retrying = retryWorking,
        writeAttempt = state.writeAttempt.takeIf { !showRecovery && state.error != null }
    )
    val presentedFailure = app.pictureshow.core.presentDetailFailure(
        previousFailure,
        failureKey,
        if (showRecovery) rawRecoveryReason else state.error
    )
    SideEffect { previousFailure = presentedFailure }
    val recoveryReason = presentedFailure?.message ?: rawRecoveryReason
    SideEffect {
        if (app.pictureshow.core.detailRetryAttemptSucceeded(
                retryCueBaseline,
                state.readAttempt,
                state.loading,
                readFailure || state.error != null
            )
        ) {
            retryCueBaseline = null
        }
    }
    val writeFailure = presentedFailure?.message?.takeIf { failureKey?.startsWith("write:") == true }
    fun requestReadRetry() {
        if (!retryWorking && !recoveryHandoff) {
            previousFailure = null
            retryCueBaseline = state.readAttempt
            retryWorking = true
            onRetry()
        }
    }
    LaunchedEffect(retryCueBaseline, state.readAttempt, state.loading, readFailure, recoveryReason, lifecycleState) {
        if (app.pictureshow.core.detailRetryFailureNeedsCue(
                retryCueBaseline,
                state.readAttempt,
                state.loading,
                readFailure,
                lifecycleState == Lifecycle.State.RESUMED
            )
        ) {
            val baseline = retryCueBaseline
            val started = android.os.SystemClock.uptimeMillis()
            val reason = recoveryReason.trim().trimEnd('.', '。')
            try {
                while (app.pictureshow.core.detailRetryCueCanWait(
                        feedbackChannel.accessibilityEnabled,
                        android.os.SystemClock.uptimeMillis() - started
                    )
                ) {
                    if (feedbackChannel.sendReadFailure(tr("Loading failed. {reason}. Retry is available.", "reason" to reason))) break
                    delay(50)
                }
            } finally {
                // Timeout, disabled accessibility and cancellation also end this Retry episode.
                if (retryCueBaseline == baseline) retryCueBaseline = null
            }
        }
    }
    fun queueFresh(target: String, command: () -> Unit): Boolean {
        val generation = commandGeneration
        val accepted = !pendingExpired &&
            !expiryReported &&
            queuePendingAction?.invoke {
                if (generation == commandGeneration && freshCommands.trySend(DetailCommand(generation, null, command)).isFailure) {
                    commandNotice = tr("The request could not be saved. Try again.")
                }
            } == true
        if (accepted) {
            waitHadRequest = true
            requestCueVersion++
            requestCueTarget = target
        }
        if (!accepted) {
            commandNotice = tr("The request expired. Try again when the item loads.")
            pendingExpired = true
        }
        return accepted
    }

    // Returning controls keep focus while an accepted mutation is busy. A fresh press
    // joins the same ordered consumer with the desired state its current label offers.
    fun queueReadyMutation(watched: Boolean) {
        if (!mutationDataReady) {
            commandNotice = if (state.error != null) {
                reloadFirst
            } else {
                changesLater
            }
            return
        }
        val episode = marked
        val offered = episode ?: state.item ?: return
        val target = if (watched) "played" else "favorite"
        if (target in readyQueuedTargets) return
        val desired = if (watched) !offered.isWatched else !offered.userData.isFavorite
        val generation = commandGeneration
        val command: () -> Unit = {
            val fresh = if (episode != null) latestEpisodes.firstOrNull { it.id == episode.id } else latestItem
            if (fresh != null) {
                if (watched && !fresh.isEmptyContainer) {
                    val notice = app.pictureshow.core.detailPlayedRequestNotice(desired, fresh.isWatched)
                    if (notice == null) latestMark(episode, true) else commandNotice = notice
                }
                if (!watched && fresh.userData.isFavorite != desired) latestMark(episode, false)
            }
        }
        if (freshCommands.trySend(DetailCommand(generation, target, command)).isFailure) {
            commandNotice = tr("The request could not be saved. Try again.")
        } else {
            readyQueuedTargets = readyQueuedTargets + target
            if (watched) reportPlayedRequest()
            if (latestBusy) {
                requestCueVersion++
                requestCueTarget = target
            }
            commandNotice = null
        }
    }
    var playQueued by remember { mutableStateOf<String?>(null) }
    var pendingQueuedTargets by remember { mutableStateOf(emptySet<String>()) }
    LaunchedEffect(playbackWaiting) {
        if (playbackWaiting) {
            commandGeneration++
            readyQueuedTargets = emptySet()
            waitHadRequest = false
            commandNotice = null
            pendingExpired = false
            expiryReported = false
            if (!pendingFailed && !coldWaiting) playbackReturn = true
            pendingSemanticsRevealed = false
            readerMovement.reset()
            pendingFocusRestored = false
            pendingHeaderTarget = "primary"
            pendingViewerMoved = false
        } else {
            playQueued = null
            pendingQueuedTargets = emptySet()
        }
    }
    val latestHasRequest by rememberUpdatedState(waitHadRequest)
    fun expirePending() {
        // Invalidate even commands already handed to this composition's ready-state gate.
        // Standalone consumers without an owner getter use the same local request budget.
        commandGeneration++
        readyQueuedTargets = emptySet()
        expiryReported = true
        playQueued = null
        pendingQueuedTargets = emptySet()
        pendingExpired = true
        recoveryMessage = tr("The server has not finished loading. Retry to reload the item.")
        commandNotice = if (latestHasRequest) {
            tr("The request expired. Try again when the item loads.")
        } else {
            tr("Actions will be available when the item loads.")
        }
    }
    SideEffect {
        if (playbackWaiting && !expiryReported && onPendingQueueExpired?.invoke() == true) expirePending()
    }
    LaunchedEffect(playbackWaiting) {
        if (playbackWaiting) {
            delay(app.pictureshow.core.ApiTimeouts.REQUEST_MILLIS)
            // A destination may become RESUMED after composition. Its owner is the
            // deadline authority; do not label still-acceptable actions unavailable.
            while (latestError == null) {
                val expired = onPendingQueueExpired?.invoke() ?: true
                if (expired) {
                    if (!expiryReported) expirePending()
                    break
                }
                delay(250)
            }
        }
    }
    LaunchedEffect(state.loading, state.error, state.readAttempt) {
        if (!state.loading || state.error != null) retryWorking = false
    }
    LaunchedEffect(commandNotice) {
        if (commandNotice != null) {
            delay(6_000)
            commandNotice = null
        }
    }
    LaunchedEffect(state.error) {
        if (state.error == null &&
            commandNotice in setOf(
                changeNotSaved,
                reloadFirst
            )
        ) {
            commandNotice = null
        }
    }
    fun pendingTarget(target: String) {
        // Not shown: for the log.
        if (BuildConfig.DEBUG) PlaybackDiagnostics.write("detail-pending-focus target=$target")
        pendingHeaderTarget = target
        if (target != "primary") {
            pendingViewerMoved = true
            reportPendingFocus()
        }
    }
    val pendingEnabled =
        !recoveryActive && playbackWaiting && !pendingFailed && state.error == null && pendingCanPlay && queuePendingAction != null
    val pendingMarked = marked ?: pendingItem
    val pendingActions = if (pendingEnabled) {
        PendingDetailActions(
            available = !pendingExpired && !expiryReported,
            requestedTargets = pendingQueuedTargets + if (playQueued != null) setOf("primary", "from-start") else emptySet(),
            queuedPlay = playQueued,
            playLabel = when {
                pendingExpired || expiryReported -> app.pictureshow.core.detailUnavailableActionLabel("primary")
                playQueued == "resume" -> app.pictureshow.core.detailRequestedActionLabel("primary", requestCueTarget == "primary")
                playQueued == "start" -> tr("Start already requested")
                playsAgain -> tr("Play again when ready")
                else -> tr("Play when ready")
            },
            fromStartLabel = when {
                pendingExpired || expiryReported -> app.pictureshow.core.detailUnavailableActionLabel("from-start")
                playQueued == "start" -> app.pictureshow.core.detailRequestedActionLabel("from-start", requestCueTarget == "from-start")
                playQueued == "resume" -> tr("Play already requested")
                else -> tr("Play from start when ready")
            },
            playedLabel = if (pendingExpired || expiryReported) {
                app.pictureshow.core.detailUnavailableActionLabel("played")
            } else if ("played" in pendingQueuedTargets) {
                app.pictureshow.core.detailRequestedActionLabel("played", requestCueTarget == "played")
            } else if (pendingMarked?.isWatched == true) {
                tr("Mark unwatched when ready")
            } else {
                tr("Mark watched when ready")
            },
            favoriteLabel = if (pendingExpired || expiryReported) {
                app.pictureshow.core.detailUnavailableActionLabel("favorite")
            } else if ("favorite" in pendingQueuedTargets) {
                app.pictureshow.core.detailRequestedActionLabel("favorite", requestCueTarget == "favorite")
            } else if (pendingMarked?.userData?.isFavorite == true) {
                tr("Unfavorite when ready")
            } else {
                tr("Favorite when ready")
            },
            onPlay = {
                pendingViewerMoved = true
                if (playQueued == null) {
                    val named = pageEpisode?.takeIf { seasonEpisodes }
                    val accepted = queueFresh("primary") {
                        if (latestPlaybackReady) {
                            val fresh = stillNamed(named) ?: latestPlayItem
                            if (fresh != null) {
                                latestOnPlay(fresh, resumesOnPress(fresh, latestPlaysAgain))
                            } else {
                                commandNotice = tr("No playable episodes are available.")
                            }
                        }
                    }
                    if (accepted) playQueued = "resume"
                }
            },
            onFromStart = {
                pendingViewerMoved = true
                if (playQueued == null) {
                    val named = pageEpisode?.takeIf { seasonEpisodes }
                    val accepted = queueFresh("from-start") {
                        val fresh = stillNamed(named) ?: latestPlayItem
                        if (latestPlaybackReady && fresh != null) {
                            latestOnPlay(fresh, false)
                        } else if (latestPlaybackReady) {
                            commandNotice = tr("No playable episodes are available.")
                        }
                    }
                    if (accepted) playQueued = "start"
                }
            },
            onPlayed = {
                pendingViewerMoved = true
                if ("played" !in pendingQueuedTargets) {
                    val episode = marked
                    val wanted = pendingMarked?.isWatched != true
                    if (queueFresh("played") {
                            val fresh = if (episode != null) latestEpisodes.firstOrNull { it.id == episode.id } else latestItem
                            if (latestPlaybackReady &&
                                !latestBusy &&
                                fresh != null &&
                                !fresh.isEmptyContainer
                            ) {
                                val notice = app.pictureshow.core.detailPlayedRequestNotice(wanted, fresh.isWatched)
                                if (notice == null) latestMark(episode, true) else commandNotice = notice
                            }
                        }
                    ) {
                        pendingQueuedTargets = pendingQueuedTargets + "played"
                        reportPlayedRequest()
                    }
                }
            },
            onFavorite = {
                pendingViewerMoved = true
                if ("favorite" !in pendingQueuedTargets) {
                    val episode = marked
                    val wanted = pendingMarked?.userData?.isFavorite != true
                    if (queueFresh("favorite") {
                            val fresh = if (episode != null) latestEpisodes.firstOrNull { it.id == episode.id } else latestItem
                            if (latestPlaybackReady &&
                                !latestBusy &&
                                fresh != null &&
                                fresh.userData.isFavorite != wanted
                            ) {
                                latestMark(episode, false)
                            }
                        }
                    ) {
                        pendingQueuedTargets = pendingQueuedTargets + "favorite"
                    }
                }
            }
        ).let { actions ->
            fun label(target: String, pending: String) = app.pictureshow.core.detailPendingPresentationLabel(
                presentHeldLabels,
                target in actions.requestedTargets,
                actions.available,
                if (target == "primary" && playsAgain) {
                    tr("Play again")
                } else {
                    app.pictureshow.core.detailPendingPlainLabel(
                        target,
                        state.item != null,
                        pendingMarked?.isWatched == true,
                        pendingMarked?.userData?.isFavorite == true
                    )
                },
                pending
            )
            actions.copy(
                playLabel = label("primary", actions.playLabel),
                fromStartLabel = label("from-start", actions.fromStartLabel),
                playedLabel = label("played", actions.playedLabel),
                favoriteLabel = label("favorite", actions.favoriteLabel)
            )
        }
    } else {
        null
    }
    val requestedCueTargets = readyQueuedTargets + pendingActions?.requestedTargets.orEmpty()
    val cueRequested = requestCueTarget?.let { it in requestedCueTargets } == true
    SideEffect {
        // Consumption ends this acceptance episode even when input and reader focus stay put.
        if (!app.pictureshow.core.detailRequestCueRemainsActive(requestCueTarget != null, false, cueRequested)) {
            requestCueTarget = null
        }
    }
    fun headerFocus(target: String, focused: Boolean) {
        if (!focused && requestCueTarget == target) requestCueTarget = null
        if (focused) {
            headerInputTarget = target
            pendingFeedback.update(
                playbackWaiting,
                presentHeldLabels,
                target,
                lifecycleState == Lifecycle.State.RESUMED && cueAccessibility.isEnabled,
                recoveryActive || state.error != null || waitHadRequest
            )
            if (playbackWaiting) pendingTarget(target)
        } else if (headerInputTarget == target) {
            headerInputTarget = null
        }
    }
    val latestPendingActions by rememberUpdatedState(pendingActions)
    val latestHeldLabels by rememberUpdatedState(presentHeldLabels)
    // Reader navigation can select static text without changing Compose input focus.
    LaunchedEffect(playbackWaiting, pendingSemanticsRevealed, lifecycleState, requestCueTarget, requestCueVersion, readyDeliveryTarget) {
        val accessibility = focusHost.context.getSystemService(android.content.Context.ACCESSIBILITY_SERVICE)
            as android.view.accessibility.AccessibilityManager
        val observingPendingFocus = playbackWaiting && pendingSemanticsRevealed
        pendingFeedback.update(
            observingPendingFocus,
            latestHeldLabels,
            headerInputTarget,
            lifecycleState == Lifecycle.State.RESUMED && accessibility.isEnabled,
            latestError != null || waitHadRequest
        )
        if ((observingPendingFocus || requestCueTarget != null || readyDeliveryTarget != null) &&
            lifecycleState == Lifecycle.State.RESUMED &&
            accessibility.isEnabled
        ) {
            val started = android.os.SystemClock.uptimeMillis()
            var requestPresented = false
            while (android.os.SystemClock.uptimeMillis() - started < app.pictureshow.core.ApiTimeouts.REQUEST_MILLIS &&
                (observingPendingFocus || requestCueTarget != null || readyDeliveryTarget != null) &&
                accessibility.isEnabled
            ) {
                val readerTarget = playbackReaderTarget(focusHost)
                val pendingTarget = pendingFeedback.update(
                    observingPendingFocus,
                    latestHeldLabels,
                    headerInputTarget,
                    true,
                    latestError != null ||
                        waitHadRequest ||
                        readerTarget != PlaybackReaderTarget.ACTION ||
                        !detailReaderFocusMatches(focusHost, headerInputTarget)
                )
                if (pendingTarget != null) {
                    val actions = latestPendingActions
                    val label = when (pendingTarget) {
                        "primary" -> actions?.playLabel
                        "from-start" -> actions?.fromStartLabel
                        "played" -> actions?.playedLabel
                        else -> actions?.favoriteLabel
                    }
                    if (label != null && feedbackChannel.send(pendingTarget, label)) {
                        pendingFeedback.submitted()
                        readiness.presented(pendingTarget)
                        pendingCueQueued = true
                        pendingCueRevision++
                    }
                }
                if (readerTarget == PlaybackReaderTarget.ACTION && detailReaderFocusMatches(focusHost, requestCueTarget)) {
                    requestPresented = true
                    val target = requestCueTarget
                    if (target != null &&
                        latestError == null &&
                        requestFeedback.shouldSend(requestCueVersion, true) &&
                        feedbackChannel.send(target, app.pictureshow.core.detailRequestedActionLabel(target, true))
                    ) {
                        requestFeedback.submitted(requestCueVersion)
                    }
                }
                readyDeliveryTarget?.let { target ->
                    if (headerInputTarget != target ||
                        latestError != null ||
                        waitHadRequest ||
                        readyQueuedTargets.isNotEmpty() ||
                        !detailReaderFocusMatches(focusHost, target)
                    ) {
                        readiness.cancel()
                        readyDeliveryTarget = null
                    } else if (!pendingCueQueued &&
                        feedbackChannel.send(
                            target,
                            app.pictureshow.core.detailReadyCue(
                                readyDeliveryLabel ?: app.pictureshow.core.detailHeldActionLabel(target)
                            )
                        )
                    ) {
                        readiness.submitted()
                        readyDeliveryTarget = null
                    }
                }
                if (!app.pictureshow.core.detailRequestCueRemainsActive(
                        requestCueTarget != null,
                        (
                            readerTarget in setOf(PlaybackReaderTarget.TEXT, PlaybackReaderTarget.OTHER_ACTION) ||
                                (readerTarget == PlaybackReaderTarget.ACTION && !detailReaderFocusMatches(focusHost, requestCueTarget))
                            ),
                        presented = requestPresented
                    )
                ) {
                    requestCueTarget = null
                }
                if (observingPendingFocus &&
                    (
                        readerTarget in setOf(PlaybackReaderTarget.TEXT, PlaybackReaderTarget.OTHER_ACTION) ||
                            (readerTarget == PlaybackReaderTarget.ACTION && !detailReaderFocusMatches(focusHost, headerInputTarget))
                        )
                ) {
                    readiness.cancel()
                }
                if (observingPendingFocus && readerMovement.observe(readerTarget)) {
                    pendingViewerMoved = true
                    reportPendingFocus()
                }
                delay(50)
            }
        }
    }
    val focusManager = LocalFocusManager.current
    val hasActions = item?.type in listOf("Movie", "Episode", "Video", "Series", "Season")
    // Removing pending shelves can send a final focus callback from their previous
    // composition. Judge it against current readiness, not that disposed row's state.
    val trackSelection by rememberUpdatedState(!state.loading && !playbackWaiting && restored)
    // Cast & crew, as on touch: the fresh read's credits, each opening the person's page.
    val cast = item?.people.orEmpty().filter { it.id.isNotBlank() }.distinctBy(app.pictureshow.core.MediaPerson::id)
    // CAT-06b: a Season page is about its episodes. Its header describes the episode in focus on the strip below, or the one
    // Play would start, with that episode's own facts; its tabs switch to the series' other seasons in place.
    // A show's own page is the same page, with the rest of the show under the strip.
    val seasonPage = seasonEpisodes
    // A page back from playback keeps what it showed (rows, tabs, actions) while its fresh read lands, then updates in
    // place: the rows don't hold the progress being saved, and hiding them made the Seasons row pop back in (play-through
    // tv31). The page is recomposed on the way back, so "already shown" is the model still holding its item; only a cold
    // arrival with nothing read yet waits with the reduced set.
    val pageOnScreen = playbackLayout || state.item != null
    val rowsShown = !playbackWaiting || pageOnScreen
    // Display only: while the read lands, the labels say what Play would start as the page now knows it, with the stop
    // the player just reported ("Resume from 15:55", or a finished episode ticked and the next one named). Presses
    // still queue behind the read, and the read's answer replaces this whenever they differ.
    val displayPlayItem = playItem ?: pageEpisode.takeIf { playbackWaiting && pageOnScreen }
    val seasonTabs = if (seasonPage && rowsShown && state.seasons.size > 1) state.seasons else emptyList()
    // The tabs stand between the actions and the strip. The actions keep Up and Down to themselves (they route shelf
    // exits), so the page moves between the three.
    val tabsFocus = remember { FocusRequester() }
    var tabsFocused by remember { mutableStateOf(false) }
    // The tabs can go from under the remote: a refresh that couldn't read the seasons, or another title on this page.
    var tabsLeft by remember { mutableStateOf(false) }
    val tabsShown by rememberUpdatedState(seasonTabs.isNotEmpty())
    // CAT-41: a description that is cut takes the remote above the actions.
    val textFocus = remember { FocusRequester() }
    var textCut by remember { mutableStateOf(false) }
    var textFocused by remember { mutableStateOf(false) }
    // A Season page back from playback describes an episode as it did before (play-through r8: it came back with no
    // episode above Play). While the fresh read lands it keeps the episode it last showed; then it moves, in place, to
    // the one Play would start. A page that first opened while a report was pending published no episode, and keeps
    // the header it published (its rows may change below it, never the lines above Play).
    var lastShownEpisodeId by rememberSaveable(item?.id) { mutableStateOf<String?>(null) }
    val describesEpisode = playbackHeader == null || lastShownEpisodeId != null
    val shownEpisode = if (seasonPage && describesEpisode && (!playbackWaiting || pageOnScreen)) {
        val held = if (playbackWaiting) state.episodes.firstOrNull { it.id == lastShownEpisodeId } else null
        val chosen = state.episodes.firstOrNull { it.id == shownEpisodeId } ?: displayPlayItem ?: held ?: state.episodes.firstOrNull()
        chosen?.let { episode ->
            state.episodeDetails[episode.id]?.copy(userData = episode.userData) ?: episode
        }
    } else {
        null
    }
    SideEffect { shownEpisode?.let { lastShownEpisodeId = it.id } }
    shownEpisode?.let { episode -> LaunchedEffect(episode.id) { onEpisodeShown(episode) } }
    // CAT-33: a title with chapters gets a row of them; OK plays from that chapter's start.
    val chapters = if (item?.type in listOf("Movie", "Episode", "Video")) {
        app.pictureshow.core.chapterCards(item?.chapters.orEmpty())
    } else {
        emptyList()
    }
    val sections = buildList {
        if (rowsShown &&
            item?.type in listOf("Series", "Season") &&
            state.episodes.isNotEmpty()
        ) {
            add("episodes" to state.episodes)
        }
        if (rowsShown && (!state.loading || pageOnScreen) && state.error == null) {
            // CAT-36: an episode's way on to its show and its next episodes comes first; the show's card is there with the page.
            discovery.filter { it.key == "season" }.forEach { row -> add(row.key to row.entries.map(DiscoveryEntry::card)) }
            // CAT-05: cast and crew come before extras and the other discovery shelves.
            if (cast.isNotEmpty()) add("people" to cast.map { it.touchPersonItem() })
            if (chapters.isNotEmpty()) add("chapters" to chapters.map { it.chapterItem(item!!) })
            discovery.filter { it.key !in listOf("similar", "season") }
                .forEach { row -> add(row.key to row.entries.map(DiscoveryEntry::card)) }
            discovery.filter { it.key == "similar" }.forEach { row -> add(row.key to row.entries.map(DiscoveryEntry::card)) }
        }
    }
    val aboutShown = rowsShown && !recordingContext && headerItem != null && item != null && !state.loading && state.error == null
    val discoveryByKey = discovery.associateBy(DiscoveryRow::key)
    val rowStates = mutableMapOf<String, LazyListState>()
    sections.forEach { (section, _) -> key(section) { rowStates[section] = rememberLazyListState() } }
    // CAT-06b: a Season page's strip shows the episode the page names, before the viewer is on it.
    LaunchedEffect(seasonPage, playItem?.id, rowStates.containsKey("episodes")) {
        val strip = rowStates["episodes"]
        if (!seasonPage || strip == null || selectedSection == "episodes") return@LaunchedEffect
        withFrameNanos { }
        val place = state.episodes.indexOfFirst { it.id == playItem?.id }
        val shown = strip.layoutInfo.visibleItemsInfo.firstOrNull { it.index == place }
        val whole = shown != null && shown.offset >= 0 && shown.offset + shown.size <= strip.layoutInfo.viewportEndOffset
        if (place >= 0 && !whole) strip.jumpTo(place)
    }
    LaunchedEffect(tabsLeft, state.loading, hasActions) {
        if (!tabsLeft || state.loading || !hasActions) return@LaunchedEffect
        repeat(2) { withFrameNanos { } }
        initial.requestFocus()
        tabsLeft = false
    }
    // As on Home: a second quick press counts from the row the first is still going to ("header" above them all).
    var movingTo by remember { mutableStateOf<String?>(null) }
    fun moveSection(index: Int) {
        movement?.cancel()
        movingTo = if (index == sections.size) ABOUT_SECTION else sections.getOrNull(index)?.first ?: "header"
        movement = scope.launch {
            if (index < 0) {
                list.jumpTo(0)
                selectedSection = "header"
                restored = initial.requestFocus()
            } else if (index in sections.indices) {
                val (section, items) = sections[index]
                // A card remembered from another season isn't in this row.
                val target = rowSelections[section]?.takeIf { id -> items.any { it.id == id } }
                    ?: playItem?.id?.takeIf { seasonPage && section == "episodes" }
                val itemIndex = items.indexOfFirst { it.id == target }.coerceAtLeast(0)
                // A visible shelf heading does not mean its lazy cards are attached. A Season page's strip sits whole under
                // its header, which describes the episode in focus, so the page stays at its top (CAT-06b).
                list.jumpTo(if (seasonPage && section == "episodes") 0 else index + 1)
                val horizontal = rowStates.getValue(section)
                if (horizontal.layoutInfo.visibleItemsInfo.none { it.index == itemIndex }) horizontal.jumpTo(itemIndex)
                selectedSection = section
                selectedId = items[itemIndex].id
                rowSelections = rowSelections + (section to selectedId)
                // As for a card the viewer goes to: the header, Favorite and Mark watched are about the one in focus.
                if (seasonPage && section == "episodes" && !items[itemIndex].isMissing) shownEpisodeId = selectedId
                restored = requestAttached(requests, "$section:$selectedId")
            } else if (aboutShown) {
                // The foot of the page: nothing to press, but the remote has to reach it to read it.
                list.jumpTo(sections.size + 1)
                selectedSection = ABOUT_SECTION
                restored = requestAttached(requests, ABOUT_KEY)
            }
        }
    }
    val platformBringIntoView = LocalBringIntoViewSpec.current
    val headerFocused by rememberUpdatedState(selectedSection == "header")

    /** Where Up or Down goes between the actions, the season tabs and the strip; null leaves the press to the page. */
    fun pageStep(down: Boolean): String? {
        val moving = movingTo.takeIf { movement?.isActive == true }?.let { if (it == "header") "actions" else it }
        val from = moving ?: when {
            tabsFocused -> "tabs"
            headerFocused -> "actions"
            else -> selectedSection
        }
        // Actions on two lines: the second line comes before the tabs.
        return showPageStep(from, down).takeUnless { it == "tabs" && moving == null && headerFocused && actionsWrapped }
    }
    val seasonStripFocused by rememberUpdatedState(seasonPage && selectedSection == "episodes")
    val cardFocusMargin = with(LocalDensity.current) { FocusedCardMargin.toPx() }
    val reveal = Modifier.revealFocusAfterFontChange(list)
    val detailBringIntoView = remember(platformBringIntoView, cardFocusMargin) {
        object : BringIntoViewSpec {
            override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float): Float =
                // An already-visible header action must not pivot the hero/title above the screen.
                if (headerFocused && offset >= 0f && offset + size <= containerSize) {
                    0f
                } else if (seasonStripFocused && fitsWithFocusOverhang(offset, size, containerSize, cardFocusMargin)) {
                    // A Season strip card already whole with its focus growth keeps the header on screen above it.
                    0f
                } else if (headerFocused) {
                    platformBringIntoView.calculateScrollDistance(offset, size, containerSize)
                } else {
                    focusedCardScrollDistance(
                        offset,
                        size,
                        containerSize,
                        cardFocusMargin,
                        platformBringIntoView.calculateScrollDistance(offset, size, containerSize)
                    )
                }
        }
    }
    val arrivalMetadataHidden = app.pictureshow.core.detailMetadataAwaitsHandoff(
        hasActions,
        restored || pendingFocusRestored || !arrivalPending,
        playbackReturn || state.playbackPending,
        recoveryActive || state.error != null || state.readFailed
    )
    val arrivalMetadataSemantics = if (arrivalMetadataHidden) Modifier.clearAndSetSemantics { hideFromAccessibility() } else Modifier
    PlaybackExitFocusEvents(
        app.pictureshow.core.detailSuppressesEmptyHostFocus(
            hasActions && arrivalPending,
            restored,
            playbackReturn || playbackWaiting,
            recoveryHandoff,
            recoveryActive || state.error != null
        )
    )
    CompositionLocalProvider(LocalBringIntoViewSpec provides detailBringIntoView) {
        if (!restored) {
            // Hold input away from hidden semantics. focusTarget adds no accessibility node.
            Box(
                Modifier.width(0.dp).height(0.dp).focusRequester(pendingFocus).onPreviewKeyEvent {
                    if (it.type == KeyEventType.KeyDown) {
                        focusInputRevision++
                        if (semanticsRevealed) restored = true
                    }
                    false
                }.focusTarget()
            )
        }
        var longTitle by remember(headerItem?.id) { mutableStateOf(false) }
        val shadedWidth = with(LocalDensity.current) { DETAIL_SHADED_WIDTH.toPx() }
        val titleLaidOut = { layout: TextLayoutResult ->
            longTitle = (0 until layout.lineCount).any { layout.getLineRight(it) - layout.getLineLeft(it) > shadedWidth }
        }
        Box(Modifier.fillMaxSize().background(CatalogBackground)) {
            if (recordingContext && headerItem != null) {
                RecordingDetailBackdrop(
                    headerItem,
                    state.account,
                    Modifier.align(Alignment.TopStart).fillMaxWidth().fillMaxHeight(.64f).testTag("detail:recording-backdrop")
                )
            } else if (headerItem != null) {
                // CAT-05: the title's backdrop fills the page behind its header and fades into the shelves below.
                HeroBackdrop(
                    headerItem,
                    state.account,
                    CatalogBackground,
                    Modifier.fillMaxSize().testTag("detail:backdrop"),
                    shade = when {
                        seasonPage -> HeroShade.SHOW
                        longTitle -> HeroShade.LONG_TITLE
                        else -> HeroShade.TITLE
                    }
                )
            }
            if (headerItem != null) {
                // The backdrop stays put while the page scrolls, so once the header leaves, the cast names, chapter
                // titles and shelves would sit straight on bright art. Shade it in as the header scrolls away; the
                // alpha is read at draw time, so scrolling repaints this one rectangle and recomposes nothing.
                Box(
                    Modifier.fillMaxSize().drawBehind {
                        val shade = detailBackdropShade(list, size.height)
                        if (shade > 0f) drawRect(CatalogBackground.copy(alpha = shade))
                    }
                )
            }
            LazyColumn(
                state = list,
                modifier = reveal.fillMaxSize()
                    .testTag("detail").semantics { testTagsAsResourceId = true }
                    // A returning page must expose its restored input target before TalkBack can
                    // choose a heading or overview as a replacement for the departing player.
                    .then(
                        if (lifecycleState != Lifecycle.State.RESUMED ||
                            (
                                !recoveryActive &&
                                    state.error == null &&
                                    (
                                        app.pictureshow.core.detailArrivalAwaitsAction(
                                            state.loading,
                                            semanticsRevealed || pendingSemanticsRevealed,
                                            playbackWaiting
                                        ) ||
                                            (playItem != null && !semanticsRevealed && !pendingSemanticsRevealed) ||
                                            (pendingEnabled && !pendingSemanticsRevealed)
                                        )
                                )
                        ) {
                            Modifier.clearAndSetSemantics { hideFromAccessibility() }
                        } else {
                            Modifier
                        }
                    ).accessibilityGroup().onPreviewKeyEvent {
                        if (it.key in listOf(Key.DirectionCenter, Key.Enter, Key.NumPadEnter)) {
                            // Own the complete Select gesture that started on Retry. Moving
                            // input focus must not deliver its repeats/UP to the fresh Play.
                            if (it.type == KeyEventType.KeyDown &&
                                it.nativeKeyEvent.repeatCount == 0 &&
                                !(retryFocused && showRecovery)
                            ) {
                                recoverySelectKey = null
                            }
                            if ((retryFocused && showRecovery) || recoverySelectKey == it.key) {
                                if (it.type == KeyEventType.KeyDown && it.nativeKeyEvent.repeatCount == 0 && recoverySelectKey == null) {
                                    recoverySelectKey = it.key
                                    requestReadRetry()
                                } else if (it.type == KeyEventType.KeyUp && recoverySelectKey == it.key) {
                                    recoverySelectKey = null
                                }
                                return@onPreviewKeyEvent true
                            }
                        }
                        if (it.type == KeyEventType.KeyDown) {
                            focusInputRevision++
                            if (!playbackWaiting) commandNotice = null
                            if (playbackWaiting &&
                                it.key in listOf(Key.DirectionUp, Key.DirectionDown, Key.DirectionLeft, Key.DirectionRight)
                            ) {
                                pendingViewerMoved = true
                            }
                            // A viewer's first move owns focus even during the brief visible handoff.
                            if (semanticsRevealed) restored = true
                        }
                        if (it.key in listOf(Key.MediaPlay, Key.MediaPlayPause) && pendingActions != null) {
                            if (it.type == KeyEventType.KeyDown && it.nativeKeyEvent.repeatCount == 0) pendingActions.onPlay()
                            true
                        } else if (it.key in listOf(Key.MediaPlay, Key.MediaPlayPause) &&
                            !recoveryActive &&
                            state.error == null &&
                            !state.loading &&
                            playItem != null
                        ) {
                            if (it.type == KeyEventType.KeyDown && it.nativeKeyEvent.repeatCount == 0) {
                                onPlay(playItem, resumesOnPress(playItem, playsAgain))
                            }
                            true
                        } else if (it.type == KeyEventType.KeyDown && it.key == Key.DirectionDown && textFocused) {
                            initial.requestFocus()
                            true
                        } else if (it.type == KeyEventType.KeyDown &&
                            it.key == Key.DirectionUp &&
                            textCut &&
                            headerFocused &&
                            !textFocused &&
                            !tabsFocused &&
                            !recoveryActive
                        ) {
                            // A second line of actions goes to the first line before it goes to the text.
                            if (!focusManager.moveFocus(FocusDirection.Up)) textFocus.requestFocus()
                            true
                        } else if (it.type == KeyEventType.KeyDown &&
                            it.key in listOf(Key.DirectionUp, Key.DirectionDown) &&
                            seasonTabs.isNotEmpty() &&
                            !recoveryActive &&
                            pageStep(it.key == Key.DirectionDown) != null
                        ) {
                            // CAT-06b: the actions, the season tabs, the strip.
                            when (pageStep(it.key == Key.DirectionDown)) {
                                "tabs" -> {
                                    movement?.cancel()
                                    movingTo = "tabs"
                                    movement = scope.launch {
                                        list.jumpTo(0)
                                        tabsFocus.requestFocus()
                                    }
                                }
                                "actions" -> moveSection(-1)
                                // While another season is read there is no strip to go to yet.
                                else -> if (sections.firstOrNull()?.first == "episodes") moveSection(0)
                            }
                            true
                        } else if (it.type == KeyEventType.KeyDown &&
                            it.key in listOf(Key.DirectionUp, Key.DirectionDown) &&
                            hasActions &&
                            !playbackWaiting &&
                            !recoveryActive
                        ) {
                            val moving = movingTo.takeIf { movement?.isActive == true }
                            val from = moving ?: selectedSection
                            val index = if (from == ABOUT_SECTION) {
                                sections.size
                            } else {
                                sections.indexOfFirst { section -> section.first == from }
                            }
                            val target = index + if (it.key == Key.DirectionUp) -1 else 1
                            if (headerFocused &&
                                moving == null &&
                                focusManager.moveFocus(if (it.key == Key.DirectionDown) FocusDirection.Down else FocusDirection.Up)
                            ) {
                                true
                            } else if (target < sections.size || (target == sections.size && aboutShown)) {
                                moveSection(target)
                                true
                            } else {
                                false
                            }
                        } else {
                            false
                        }
                    },
                contentPadding = PaddingValues(horizontal = TvLook.margin, vertical = DETAIL_TOP),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                item(key = "body") {
                    Box(Modifier.fillMaxWidth()) {
                        // The time, where Home has it; it leaves with the picture.
                        HomeClock(Modifier.align(Alignment.TopEnd).offset(y = TvLook.marginTop - DETAIL_TOP))
                        Column(modifier = Modifier.accessibilityGroup(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (!playbackWaiting && state.loading && item == null) {
                                ArrivingShapes(Arriving.Page, tr("Loading item…"), tv = true, Modifier.padding(top = 120.dp))
                            }
                            if (item != null && headerItem != null) {
                                // Whether the series logo drew; the episode line below then leaves the show's name out.
                                var logoShown by remember(headerItem.id) { mutableStateOf(false) }
                                if (seasonPage) {
                                    // CAT-06b: the show's logo (its name until that loads), low enough for the whole strip to
                                    // stand on the first screen.
                                    DetailShowHero(headerItem, shownLogo(headerItem), state.account, arrivalMetadataSemantics)
                                } else if (!recordingContext) {
                                    // The hero is the open top of the page over the backdrop, holding the title's logo; the
                                    // name stands in until the logo loads and stays the spoken heading (CAT-05).
                                    // Actions that wrap get the room back from the hero, so the second line stays on screen (T-8).
                                    // An episode or season wears its series' logo above its own name; a film or series is its logo.
                                    val childOfSeries = headerItem.type in setOf("Episode", "Season")
                                    val logo = shownLogo(headerItem)
                                    Column(
                                        // At least this tall: an episode's own name under the logo is never cut to fit.
                                        Modifier.fillMaxWidth().heightIn(
                                            min = when {
                                                actionsWrapped -> 84.dp
                                                LocalDensity.current.fontScale >= 1.15f -> DETAIL_HERO_LARGE_TYPE
                                                else -> DETAIL_HERO_HEIGHT
                                            }
                                        ).testTag("detail:hero"),
                                        verticalArrangement = Arrangement.spacedBy(8.dp, Alignment.Bottom)
                                    ) {
                                        Box(contentAlignment = Alignment.BottomStart) {
                                            if (logo != null) {
                                                val most = when {
                                                    childOfSeries && actionsWrapped -> 40.dp
                                                    childOfSeries || actionsWrapped -> 56.dp
                                                    else -> TvLook.logo.maxHeight
                                                }
                                                HeroLogo(logo, state.account, TvLook.logo.within(most)) {
                                                    logoShown = it
                                                    // The name only holds the logo's place now.
                                                    if (it && !childOfSeries) longTitle = false
                                                }
                                            }
                                            if (!childOfSeries) {
                                                Text(
                                                    app.pictureshow.core.episodeTitle(headerItem),
                                                    style = TvTitle,
                                                    maxLines = 2,
                                                    overflow = TextOverflow.Ellipsis,
                                                    onTextLayout = { if (!logoShown) titleLaidOut(it) },
                                                    modifier = arrivalMetadataSemantics.width(DETAIL_TITLE_WIDTH)
                                                        .alpha(if (logoShown) 0f else 1f)
                                                        .testTag("detail:title").semantics { heading() }
                                                )
                                            }
                                        }
                                        if (childOfSeries) {
                                            CatalogHeading(
                                                app.pictureshow.core.episodeTitle(headerItem),
                                                modifier = arrivalMetadataSemantics.width(DETAIL_TITLE_WIDTH).testTag("detail:title"),
                                                maxLines = 2,
                                                onTextLayout = titleLaidOut
                                            )
                                        }
                                    }
                                } else {
                                    CatalogHeading(
                                        app.pictureshow.core.episodeTitle(headerItem),
                                        modifier = arrivalMetadataSemantics.testTag("detail:title")
                                    )
                                }
                                val described = shownEpisode ?: headerItem
                                if (shownEpisode != null) {
                                    // CAT-06b: "3. Slumber Party Panic", the episode OK on the strip (or Play) starts.
                                    Text(
                                        app.pictureshow.core.numberedEpisodeTitle(shownEpisode),
                                        style = MaterialTheme.typography.titleLarge,
                                        color = DarkLook.text,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = arrivalMetadataSemantics.fillMaxWidth(.72f).testTag("detail:episode-title")
                                            .semantics { heading() }
                                    )
                                } else if (headerItem.type == "Episode") {
                                    // A date-numbered episode (a channel's upload) has no code, and no "Episode" in its place.
                                    val spoken = listOfNotNull(headerItem.seriesName, app.pictureshow.core.episodeCode(headerItem))
                                        .joinToString(" · ")
                                    // The series logo above already names the show; the line keeps it only when no logo drew.
                                    val shown = listOfNotNull(
                                        headerItem.seriesName.takeUnless { logoShown },
                                        app.pictureshow.core.episodeCode(headerItem)
                                    ).joinToString(" · ")
                                    // A logo arriving never takes the line away: the page below would jump up, and readers would
                                    // lose the show's name (the logo is silent). The line keeps its place, unseen (review-f1 #12).
                                    if (spoken.isNotEmpty()) {
                                        Text(
                                            shown.ifEmpty { spoken },
                                            modifier = arrivalMetadataSemantics.alpha(if (shown.isEmpty()) 0f else 1f)
                                                .semantics { contentDescription = spoken }
                                                .testTag("detail:episode-show")
                                        )
                                    }
                                }
                                // CAT-21: an episode the library doesn't have says so, with its air date, and offers no Play.
                                app.pictureshow.core.missingItemLabel(headerItem, localToday())?.let { missing ->
                                    Text(missing, color = CatalogMuted, modifier = arrivalMetadataSemantics.testTag("detail:missing"))
                                }
                                // CAT-06a: a series gives its run ("2010 – 2018") and its network; an episode its air date.
                                val facts = remember(described, state.captionLanguage) {
                                    app.pictureshow.core.playback.detailMediaFacts(
                                        described,
                                        java.util.Locale.getDefault().language,
                                        state.captionLanguage
                                    )
                                }
                                // CAT-05a: the picture's resolution and range end the line, from the published header's own
                                // version; the rest of the file is in About at the foot of the page.
                                val metadata = listOfNotNull(
                                    when (described.type) {
                                        "Series" -> app.pictureshow.core.seriesYears(described)
                                        "Episode" -> app.pictureshow.core.airDateLabel(described) ?: described.productionYear?.toString()
                                        else -> described.productionYear?.toString()
                                    },
                                    described.runTimeTicks?.let(::runtimeLabel)?.takeIf(String::isNotBlank),
                                    app.pictureshow.core.seriesNetwork(described)?.takeIf { described.type == "Series" },
                                    described.officialRating,
                                    described.communityRating?.let(::communityRatingLabel)
                                ) + facts.picture.takeUnless { recordingContext }.orEmpty()
                                if (metadata.isNotEmpty()) {
                                    Text(
                                        metadata.joinToString(" · "),
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = if (recordingContext) CatalogMuted else DarkLook.text,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = arrivalMetadataSemantics
                                            // An episode's facts stand right under its name.
                                            .then(if (shownEpisode != null) Modifier.drawnUp(8.dp) else Modifier.padding(top = 8.dp))
                                            .testTag("detail:metadata")
                                    )
                                }
                                // At 1.15x type (or once the actions wrap) the header gives up an overview line, so the actions
                                // and the tracks still land on screen together (CAT-05a).
                                val compactHeader = actionsWrapped || LocalDensity.current.fontScale >= 1.15f
                                // PLAY-17: the return from a viewing that played to its end says so, above the actions.
                                state.finishedLine?.let { line ->
                                    Text(
                                        line,
                                        modifier = Modifier.testTag("detail:finished")
                                            .semantics { liveRegion = LiveRegionMode.Polite }
                                    )
                                }
                                // CAT-05 / HOME-22: links left out; a TV can't follow them.
                                // A Season page keeps the episode's to two lines, so its strip sits whole on the first screen.
                                val overview = described.overview?.let(::summaryWithoutLinks)
                                if (overview == null) {
                                    SideEffect {
                                        textCut = false
                                        textFocused = false
                                    }
                                } else {
                                    TvLongText(
                                        overview,
                                        title = listOfNotNull(
                                            shownEpisode?.let { shown -> app.pictureshow.core.episodeCode(shown) },
                                            app.pictureshow.core.episodeTitle(described)
                                        ).joinToString(" · "),
                                        // Three lines (two in large type), so the cast row stays above the fold; the full text is
                                        // still the node's text.
                                        maxLines = if (compactHeader || shownEpisode != null) 2 else 3,
                                        modifier = arrivalMetadataSemantics.width(TvLook.textWidth)
                                            .then(if (shownEpisode != null) Modifier.height(48.dp) else Modifier),
                                        focus = textFocus,
                                        onCut = { cut -> textCut = cut },
                                        onFocused = { on ->
                                            textFocused = on
                                            if (on && trackSelection) selectedSection = "header"
                                        }
                                    )
                                }
                                // CAT-05/06: Movie, Episode, Video, Series and Season share the same header order and action bar.
                                if (hasActions && (!playbackWaiting || pendingEnabled || recoveryActive || recoveryHandoff)) {
                                    // The buttons stand clear of the words, at every text size: with 8 dp on both sides, 22 dp.
                                    if (!seasonPage) Spacer(Modifier.height(6.dp))
                                    val firstTrailer = discovery.firstOrNull { it.key == "trailers" }?.entries?.firstOrNull()
                                    DetailActions(
                                        if (recoveryActive) {
                                            headerItem
                                        } else {
                                            app.pictureshow.core.detailSeasonShownWatched(
                                                seasonTabs.firstOrNull { it.id == state.selectedSeasonId && it.id != item.id } ?: item,
                                                state.episodes,
                                                playbackWaiting
                                            )
                                        },
                                        playItem, state.busy, initial,
                                        if (playbackLayout) {
                                            { queueReadyMutation(true) }
                                        } else {
                                            { mark(marked, true) }
                                        },
                                        if (playbackLayout) {
                                            { queueReadyMutation(false) }
                                        } else {
                                            { mark(marked, false) }
                                        },
                                        onPlay,
                                        playedFocus, favoriteFocus, pendingActions, ::headerFocus,
                                        compact = recordingContext,
                                        stableLayout = playbackLayout,
                                        keepActions = pageOnScreen,
                                        readyQueuedTargets = readyQueuedTargets,
                                        requestCueTarget = requestCueTarget.takeIf { it == headerInputTarget },
                                        readiness = readiness,
                                        onReadyCue = { target, label ->
                                            readyDeliveryTarget = target
                                            readyDeliveryLabel = label
                                        },
                                        readyCancelled =
                                        state.error != null || waitHadRequest || readyQueuedTargets.isNotEmpty() || state.busy,
                                        fromStartFocus = fromStartFocus,
                                        moreFocus = moreFocus,
                                        marked = marked,
                                        onDownload = onDownload?.takeIf { offlineOffersDownload(marked ?: item) }?.let { open ->
                                            {
                                                leftFromMore = menu != null
                                                open(
                                                    marked
                                                        ?: seasonTabs.firstOrNull { it.id == state.selectedSeasonId && it.id != item.id }
                                                        ?: item,
                                                    state.selectedSeasonId,
                                                    state.seasons.firstOrNull {
                                                        it.id ==
                                                            state.selectedSeasonId
                                                    }?.name
                                                )
                                            }
                                        },
                                        blocked = recoveryActive || (playbackWaiting && pendingActions == null),
                                        onWrapped = { if (it) actionsWrapped = true },
                                        playsAgain = playsAgain,
                                        displayPlayItem = displayPlayItem,
                                        stopUnknown = playbackLayout && state.item == null,
                                        onSubtitles = onSubtitleDownload
                                            ?.takeIf { menu == null && subtitleDownloadOffered(item.type) && !item.isMissing }
                                            ?.let { open -> { open(item) } },
                                        onTrailer = firstTrailer?.let { entry ->
                                            {
                                                leftFromMore = menu != null
                                                onDiscovery(entry)
                                            }
                                        },
                                        choice = choice,
                                        menu = menu,
                                        onShuffle = onShuffle?.takeIf {
                                            // Not offered for a show with nothing to play (review-f1 #8).
                                            item.type == "Series" &&
                                                !item.isMissing &&
                                                !item.isEmptyContainer &&
                                                (playItem != null || (playbackWaiting && pageOnScreen))
                                        }
                                    ) {
                                        if (trackSelection) selectedSection = "header"
                                    }
                                }
                                if (seasonTabs.isNotEmpty()) {
                                    // CAT-06b: the seasons, over the episodes they fill.
                                    DisposableEffect(Unit) {
                                        onDispose {
                                            if (tabsFocused) tabsLeft = true
                                            tabsFocused = false
                                        }
                                    }
                                    DetailSeasonTabs(
                                        seasonTabs,
                                        state.selectedSeasonId,
                                        onSelect = { season -> if (season.id != state.selectedSeasonId) onSeason(season) },
                                        focusRequester = tabsFocus,
                                        onFocused = {
                                            tabsFocused = it
                                            tabsLeft = !it && !tabsShown
                                            if (it && trackSelection) selectedSection = "header"
                                        }
                                    )
                                }
                                // Add authoritative metadata below the published header instead of
                                // inserting lines above its focused buttons or reader text nodes.
                                if (!playbackWaiting && playbackHeader != null) {
                                    val additions = buildList {
                                        if (item.name != headerItem.name) add(item.name)
                                        if (item.productionYear != headerItem.productionYear) {
                                            item.productionYear?.let { add(it.toString()) }
                                        }
                                        if (item.officialRating != headerItem.officialRating) item.officialRating?.let { add(it) }
                                        if (item.communityRating != headerItem.communityRating) {
                                            item.communityRating?.let { add(communityRatingLabel(it)) }
                                        }
                                        if (item.runTimeTicks != headerItem.runTimeTicks) {
                                            item.runTimeTicks?.let(::runtimeLabel)?.takeIf(String::isNotBlank)?.let { add(it) }
                                        }
                                        if (item.overview != headerItem.overview) {
                                            app.pictureshow.core.nextCardOverview(item.overview)?.let { add(it) }
                                        }
                                        if (item.genres != headerItem.genres && item.genres.isNotEmpty()) {
                                            add(item.genres.joinToString(" · "))
                                        }
                                    }
                                    if (additions.isNotEmpty()) {
                                        Text(
                                            tr("More details"),
                                            style = MaterialTheme.typography.titleMedium,
                                            modifier = Modifier.semantics { heading() }
                                        )
                                        additions.forEach { Text(it) }
                                    }
                                }
                                if (state.loading &&
                                    !playbackWaiting
                                ) {
                                    Text(
                                        if (item.type in
                                            listOf("Series", "Season")
                                        ) {
                                            tr("Loading episodes…")
                                        } else {
                                            tr("Loading item…")
                                        }
                                    )
                                }
                            }
                        }
                        // An overlay has no layout footprint: status publication, changed wording and
                        // removal cannot move the hero or the reader's selected action underneath it.
                        if (showRecovery) {
                            Column(
                                Modifier.align(Alignment.TopEnd).width(420.dp).background(CatalogBackground).padding(12.dp)
                                    .accessibilityGroup(),
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                if (showRecovery) {
                                    Button(
                                        onClick = { requestReadRetry() },
                                        modifier = Modifier.width(200.dp).heightIn(min = 72.dp).focusRequester(retry)
                                            .testTag("detail:retry").onFocusChanged { retryFocused = it.isFocused }
                                            .detailFocusDiagnostic("retry").semantics {
                                                // TalkBack TV speaks state before the button label. Lead with
                                                // Retry so a long reason cannot defer the usable action cue.
                                                // Focus/state events suffice; a live region queues duplicate
                                                // loading cues behind which a fresh-action announcement waits.
                                                stateDescription = if (retryWorking || recoveryHandoff) {
                                                    tr("Loading item. Please wait.")
                                                } else {
                                                    app.pictureshow.core.detailRetryDescription(recoveryReason)
                                                }
                                            }
                                    ) { Text(if (retryWorking || recoveryHandoff) tr("Retrying…") else tr("Retry")) }
                                    Text(
                                        app.pictureshow.core.detailReadBandText(retryWorking || recoveryHandoff, recoveryReason),
                                        color = DarkLook.error,
                                        modifier = Modifier.testTag("detail:read-error")
                                    )
                                }
                            }
                        } else if (commandNotice != null || (playbackWaiting && state.error == null)) {
                            val status = commandNotice ?: when {
                                state.readSucceeded && !state.loading && state.playbackPending && !state.playbackReportFinished ->
                                    tr("Item loaded. Saving progress…")

                                !state.playbackPending || state.playbackReportFinished -> tr("Loading item…")

                                else -> tr("Saving progress…")
                            }
                            // A passive phase over a page already on screen is drawn as nothing (play-through tv31: a
                            // "Loading item…" box sat over the returned page while it updated). It stays readable to a
                            // screen reader; a viewer's own command still gets its visible notice.
                            val passiveOverPage = commandNotice == null && item != null
                            Box(
                                Modifier.align(Alignment.TopEnd).alpha(if (passiveOverPage) 0f else 1f).background(CatalogBackground)
                                    .padding(8.dp)
                            ) {
                                if (commandNotice == null) {
                                    // Passive phases remain readable, without queuing speech ahead
                                    // of the focused request, failure or Ready state.
                                    // Before the read succeeds, preserve the existing hidden status;
                                    // after it succeeds, retain its readable focus surface and geometry.
                                    if (pendingEnabled && !state.readSucceeded) {
                                        Text(status, modifier = Modifier.clearAndSetSemantics {})
                                    } else {
                                        StatusLine(status, announce = false)
                                    }
                                } else {
                                    StatusLine(status)
                                }
                            }
                        }
                    }
                }
                sections.forEach { (section, items) ->
                    val discoveryRow = discoveryByKey[section]
                    val playsEpisodes = discoveryRow == null &&
                        seasonPage &&
                        section == "episodes"
                    item(key = section) {
                        DetailRow(
                            title = discoveryRow?.title ?: when (section) {
                                "people" -> tr("Cast & crew")
                                // For translators: the parts a film is divided into.
                                "chapters" -> tr("Chapters")
                                else -> tr("Episodes")
                            },
                            section = section,
                            items = items,
                            account = state.account,
                            // CAT-06b: OK on an episode of the strip plays it (resumed if started); Info opens its page.
                            onOpen = when {
                                discoveryRow != null -> { card ->
                                    discoveryRow.entries.firstOrNull { it.card.id == card.id }?.let(onDiscovery)
                                    Unit
                                }
                                playsEpisodes -> { episode ->
                                    if (episode.isMissing) {
                                        onOpen(episode)
                                    } else {
                                        // PLAY-62: a saved resume unless watched; the player reads where the viewer really stopped,
                                        // since this page's copy may predate watching on another device.
                                        onPlay(episode, resumesOnPress(episode))
                                    }
                                }
                                section == "chapters" -> { card ->
                                    val chapter = chapters.firstOrNull { it.chapterItemId() == card.id }
                                    if (item != null && chapter != null) {
                                        if (onPlayAt != null) {
                                            onPlayAt(item, chapter.startTicks / 10_000)
                                        } else {
                                            onPlay(item, false)
                                        }
                                    }
                                }
                                else -> onOpen
                            },
                            onDetails = if (playsEpisodes) onOpen else null,
                            actionLabel = { card ->
                                when {
                                    section == "chapters" -> tr("Play from here")
                                    !playsEpisodes || card.isMissing -> null
                                    resumesOnPress(card) && card.userData.playbackPositionTicks > 0 -> tr("Resume")
                                    else -> tr("Play")
                                }
                            },
                            heading = !(seasonPage && section == "episodes"),
                            cardWidth = if (seasonPage && section == "episodes") SeasonStripCardWidth else null,
                            showResumeFrames = playsEpisodes,
                            timePills = if (section == "chapters" && item != null && app.pictureshow.core.chapterRowTimesOnly(item)) {
                                chapters.associateBy { it.chapterItemId() }
                            } else {
                                null
                            },
                            artworkOverlays = if (section == "chapters" && item != null) {
                                { card ->
                                    chapters.firstOrNull { it.chapterItemId() == card.id }
                                        ?.let { chapter -> ChapterCardArt(state.account, item, chapter, chapterFrame) }
                                }
                            } else {
                                null
                            },
                            artworkUrls = if (section == "chapters" && item != null) {
                                chapters.associate { it.chapterItemId() to "" }
                            } else {
                                discoveryRow?.entries?.mapNotNull { entry -> entry.artworkUrl?.let { entry.card.id to it } }
                                    ?.toMap()?.takeIf { it.isNotEmpty() }
                            },
                            subtitles = if (playsEpisodes) {
                                // The page names the show and the season, and the card's title starts with the episode's number,
                                // so its length is all that is left to say (a dated episode adds its date).
                                items.associate { episode ->
                                    episode.id to listOfNotNull(
                                        app.pictureshow.core.episodeMarker(episode)
                                            .takeIf { app.pictureshow.core.episodeNumber(episode) == null },
                                        app.pictureshow.core.runtimeLabel(episode.runTimeTicks).takeIf(String::isNotBlank)
                                    ).joinToString(" · ")
                                }
                            } else if (section == "chapters") {
                                chapters.associate { it.chapterItemId() to it.start }
                            } else if (section == "people") {
                                cast.mapNotNull { person ->
                                    app.pictureshow.core.personCredit(person)?.let { person.id to it }
                                }.toMap()
                            } else {
                                discoveryRow?.entries?.mapNotNull { entry -> entry.subtitle?.let { entry.card.id to it } }?.toMap()
                            },
                            names = if (playsEpisodes) {
                                items.associate { it.id to app.pictureshow.core.numberedEpisodeTitle(it) }
                            } else {
                                null
                            },
                            wide = discoveryRow?.wide ?: (section != "people"),
                            rowState = rowStates.getValue(section),
                            requests = requests,
                            onFocus = { focused ->
                                // While the page itself moves focus, a card can hold it for a moment on the way: not the viewer's.
                                if (trackSelection && movement?.isActive != true) {
                                    selectedSection = section
                                    selectedId = focused.id
                                    rowSelections = rowSelections + (section to focused.id)
                                    // The header names what Play would start, so an episode the library lacks (its card says so)
                                    // leaves it as it is.
                                    if (seasonPage && section == "episodes" && !focused.isMissing) shownEpisodeId = focused.id
                                }
                            }
                        )
                    }
                }
                if (aboutShown) {
                    item(key = "about") {
                        val aboutFocus = remember { FocusRequester() }
                        val described = shownEpisode ?: headerItem!!
                        DetailAbout(
                            described,
                            remember(described, state.captionLanguage) {
                                app.pictureshow.core.playback.detailMediaFacts(
                                    described,
                                    java.util.Locale.getDefault().language,
                                    state.captionLanguage
                                )
                            },
                            // HOME-21 on Detail: when it would end if started now, from what is left of it.
                            app.pictureshow.core.heroFacts(detailEndsAtItem(described, state.item), System.currentTimeMillis())
                                .endsAtEpochMillis,
                            Modifier.focusRequester(requests.getOrPut(ABOUT_KEY) { aboutFocus }).onFocusChanged {
                                if (it.isFocused && trackSelection) selectedSection = ABOUT_SECTION
                            }
                        )
                    }
                }
                if (app.pictureshow.core.showDetailEmptyState(
                        item?.type,
                        state.loading,
                        state.readSucceeded,
                        state.readFailed,
                        state.episodes.size,
                        state.seasons.size
                    )
                ) {
                    item(key = "empty") { EmptyPage(tvIcon("shows"), tr("No episodes are available."), tv = true) }
                }
            }
            if (writeFailure != null) {
                Column(
                    Modifier.align(Alignment.TopEnd).padding(horizontal = 48.dp, vertical = 32.dp)
                        .width(420.dp).background(CatalogBackground).padding(12.dp)
                        .then(
                            if (lifecycleState != Lifecycle.State.RESUMED) {
                                Modifier.clearAndSetSemantics { hideFromAccessibility() }
                            } else {
                                Modifier
                            }
                        ).accessibilityGroup(),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    // This one failure event reaches the reader even when a lower action owns
                    // focus. Keep the visible reason and spoken reason on the same stable node.
                    Text(
                        tr("Change failed. {reason}", "reason" to writeFailure),
                        color = DarkLook.error,
                        modifier = Modifier.testTag("detail:write-error").semantics {
                            contentDescription = tr("Change failed. {reason} Retry is available.", "reason" to writeFailure)
                            liveRegion = LiveRegionMode.Assertive
                        }
                    )
                    Button(onClick = onRetry, modifier = Modifier.focusRequester(retry).testTag("detail:write-retry")) {
                        Text(tr("Retry"))
                    }
                }
            }
        }
    }
    LaunchedEffect(
        lifecycleState,
        state.loading,
        state.readSucceeded,
        semanticsRevealed,
        pendingSemanticsRevealed,
        pendingFocusRestored,
        restored
    ) {
        val fields = "loading=${state.loading} succeeded=${state.readSucceeded} revealed=$semanticsRevealed " +
            // Not shown: for the log.
            "pendingRevealed=$pendingSemanticsRevealed pendingFocused=$pendingFocusRestored restored=$restored " +
            // Not shown: for the log.
            "metadataHidden=$arrivalMetadataHidden lifecycle=$lifecycleState"
        // Release builds have no timing sink; the device timeline reads this one line per change
        // (debug builds get the same line, so it is not also sent to the sink).
        // Not shown: for the log.
        PlaybackDiagnostics.write("detail-handoff phase=publication uptime=${android.os.SystemClock.uptimeMillis()} $fields")
    }
    LaunchedEffect(
        lifecycleState,
        state.loading,
        playbackWaiting,
        pendingCanPlay,
        pendingEnabled,
        onPendingAction != null,
        item?.id,
        state.error,
        recoveryActive,
        sections.map {
            it.first to
                it.second.map(MediaItem::id)
        }
    ) {
        PlaybackDiagnostics.write(
            // Not shown: for the log.
            "detail-handoff phase=restore-start uptime=${android.os.SystemClock.uptimeMillis()} " +
                // Not shown: for the log.
                "lifecycle=$lifecycleState loading=${state.loading} waiting=$playbackWaiting " +
                // Not shown: for the log.
                "pendingPublished=$pendingSemanticsRevealed focused=${headerInputTarget != null}"
        )
        // Navigation composes the returning page before its transition has finished. A focus
        // event then is hidden from TalkBack, which falls back to the heading/overview instead.
        if (lifecycleState != Lifecycle.State.RESUMED) {
            restored = false
            semanticsRevealed = false
            pendingSemanticsRevealed = false
            readerMovement.reset()
            pendingFocusRestored = false
            recoverySelectKey = null
            return@LaunchedEffect
        }
        if (recoveryActive) {
            recoveryTarget = null
            selectedSection = "header"
            commandGeneration++
            readyQueuedTargets = emptySet()
            pendingFailed = true
            pendingSemanticsRevealed = false
            readerMovement.reset()
            pendingFocusRestored = false
            playbackReturn = false
            semanticsRevealed = true
            restored = false
            if (list.firstVisibleItemIndex != 0 || list.firstVisibleItemScrollOffset != 0) list.requestScrollToItem(0)
            repeat(2) { withFrameNanos { } }
            restored = retry.requestFocus()
            recoveryFocusOwned = restored
            reportFocus("retry", restored)
            return@LaunchedEffect
        }
        if (recoveryFocusOwned) {
            pendingFailed = false
            if (state.error == null && !state.readFailed) {
                // Clearing the error publishes pending controls in the next composition.
                // Do not focus the temporary disabled fallback underneath their slot.
                if (playbackWaiting && pendingCanPlay && queuePendingAction != null && !pendingEnabled) return@LaunchedEffect
                // Retry remains a real visible target while the fresh actions publish.
                // Do not park focus or scroll back to a previously selected shelf here.
                semanticsRevealed = true
                // A successful read can publish guarded pending controls before reporting
                // finishes. Reveal that same target before the reader acknowledges focus.
                if (pendingEnabled) pendingSemanticsRevealed = true
                restored = true
                fun freshControlHasFocus() = !retryFocused &&
                    (headerInputTarget != null || playbackContentFocused(focusHost) == true)
                if (!readSettled && !freshControlHasFocus()) {
                    // A viewer can leave Retry after this second read has begun.
                    // Observe that choice without waiting for another model emission.
                    snapshotFlow { freshControlHasFocus() }.first { it }
                }
                repeat(2) { withFrameNanos { } }
                val freshControlFocused = freshControlHasFocus()
                if (!readSettled && !freshControlFocused) return@LaunchedEffect
                val targetAlreadyOwned = recoveryTarget != null && recoveryTargetInputRevision == focusInputRevision && freshControlFocused
                val viewerChoseControl = freshControlFocused && !targetAlreadyOwned
                val focused = freshControlFocused || runCatching { initial.requestFocus() }.getOrDefault(false)
                if (focused) {
                    if (!freshControlFocused) {
                        selectedSection = "header"
                        recoveryTarget = when {
                            playItem != null || pendingEnabled -> "primary"
                            item?.isEmptyContainer == true -> "favorite"
                            else -> "played"
                        }
                        recoveryTargetInputRevision = focusInputRevision
                    }
                    // Input focus must leave Retry even if the reader selected text:
                    // the error text disappears with this overlay. Static text alone
                    // cannot acknowledge that the new action has become selectable.
                    repeat(2) { withFrameNanos { } }
                    awaitPlaybackReaderInputFocus(focusHost)
                    recoveryFocusOwned = false
                    pendingFocusRestored = playbackWaiting
                    restored = true
                    playbackReturn = false
                    pendingHeaderTarget = "primary"
                    pendingViewerMoved = false
                    reportFocus(
                        if (viewerChoseControl ||
                            recoveryTargetInputRevision != focusInputRevision
                        ) {
                            "viewer"
                        } else {
                            recoveryTarget ?: "viewer"
                        },
                        true
                    )
                    recoveryTarget = null
                    return@LaunchedEffect
                }
            }
            // A detached target or an intervening write error must release the overlay
            // and use the normal restore in this same effect; no key change is needed.
            recoveryFocusOwned = false
            recoveryTarget = null
            restored = false
        }
        if (playbackWaiting) {
            restored = false
            semanticsRevealed = false
            if (state.error != null) {
                playbackReturn = false
                pendingFailed = true
                pendingSemanticsRevealed = false
                readerMovement.reset()
                pendingFocusRestored = false
                list.jumpTo(0)
                val focused = retry.requestFocus()
                reportFocus("retry", focused)
            } else if (pendingEnabled) {
                if (!pendingFocusRestored) {
                    list.jumpTo(0)
                    if (!pendingSemanticsRevealed) {
                        withFrameNanos { }
                        // An already-focused hidden control emits no new Focused change on publish.
                        // Use the same unfocused publication sequence as the fresh return below.
                        pendingFocus.requestFocus()
                        pendingSemanticsRevealed = true
                        // Not shown: for the log.
                        PlaybackDiagnostics.write("detail-handoff phase=pending-publish uptime=${android.os.SystemClock.uptimeMillis()}")
                    }
                    // A loading-phase update can cancel this effect between publication and focus.
                    repeat(2) { withFrameNanos { } }
                    // Not shown: for the log.
                    PlaybackDiagnostics.write("detail-handoff phase=pending-request uptime=${android.os.SystemClock.uptimeMillis()}")
                    pendingFocusRestored = when (pendingHeaderTarget) {
                        "played" -> playedFocus
                        "favorite" -> favoriteFocus
                        "from-start" -> fromStartFocus
                        else -> initial
                    }.requestFocus()
                    PlaybackDiagnostics.write(
                        // Not shown: for the log.
                        "detail-handoff phase=pending-result uptime=${android.os.SystemClock.uptimeMillis()} focused=$pendingFocusRestored"
                    )
                }
            } else {
                pendingSemanticsRevealed = false
                readerMovement.reset()
                pendingFocusRestored = false
            }
            return@LaunchedEffect
        }
        // A season's tab counts as the header, so choosing one is no arrival: its tab stays in the reader's tree for the read.
        if (state.loading && selectedSection != "header") {
            restored = false
            semanticsRevealed = false
        }
        if (!state.loading && !restored) {
            val readerMovedToText = pendingSemanticsRevealed && readerMovement.observe(playbackReaderTarget(focusHost))
            if (readerMovedToText) {
                pendingViewerMoved = true
                reportPendingFocus()
            }
            val headerValid = when (headerInputTarget) {
                "primary", "from-start" -> playItem != null
                "played" -> (playbackLayout || !state.busy) && item?.isEmptyContainer == false
                "favorite" -> (playbackLayout || !state.busy) && item != null
                else -> false
            }
            if (state.error == null &&
                pendingSemanticsRevealed &&
                pendingFocusRestored &&
                headerValid &&
                (selectedSection == "header" || pendingViewerMoved)
            ) {
                // These are the same text/actions, already published and focused. Clearing
                // and refocusing would override a reader's Up move onto the static metadata.
                semanticsRevealed = true
                restored = true
                playbackReturn = false
                if (pendingFailed) commandNotice = null
                pendingExpired = false
                pendingFailed = false
                pendingSemanticsRevealed = false
                readerMovement.reset()
                pendingFocusRestored = false
                val target = if (readerMovedToText) "viewer" else headerInputTarget ?: "none"
                selectedSection = "header"
                pendingHeaderTarget = "primary"
                pendingViewerMoved = false
                reportFocus(target, true)
                return@LaunchedEffect
            }
            pendingSemanticsRevealed = false
            readerMovement.reset()
            pendingFocusRestored = false
            val inputBeforeRestore = focusInputRevision
            withFrameNanos { }
            pendingFocus.requestFocus()
            val savedSectionIndex = sections.indexOfFirst { it.first == selectedSection }
            val sectionIndex = if (pendingViewerMoved || pendingHeaderTarget != "primary") {
                // The viewer explicitly chose a header action while the saved shelf was hidden.
                -1
            } else if (savedSectionIndex >= 0) {
                savedSectionIndex
            } else if (selectedSection == "header") {
                -1
            } else {
                sections.indices.firstOrNull() ?: -1
            }
            var targetKey: String? = null
            var target: FocusRequester? = null
            var targetSection: String? = null
            var targetId: String? = null
            var headerTarget: String? = null
            if (sectionIndex >= 0) {
                val (section, items) = sections[sectionIndex]
                val itemIndex = items.indexOfFirst { it.id == selectedId }.coerceAtLeast(0)
                val horizontal = rowStates.getValue(section)
                // As in moveSection: a Season page's strip sits whole under the header that describes its episode.
                list.jumpTo(if (seasonPage && section == "episodes") 0 else sectionIndex + 1)
                if (horizontal.layoutInfo.visibleItemsInfo.none { it.index == itemIndex }) horizontal.jumpTo(itemIndex)
                targetKey = "$section:${items[itemIndex].id}"
                targetSection = section
                targetId = items[itemIndex].id
            } else if (hasActions || state.error != null) {
                list.jumpTo(0)
                target = when {
                    state.error != null -> retry

                    leftFromMore && menu != null && pendingHeaderTarget == "primary" -> {
                        headerTarget = "more"
                        moreFocus
                    }

                    pendingHeaderTarget == "from-start" && playItem != null -> {
                        headerTarget = "from-start"
                        fromStartFocus
                    }

                    pendingHeaderTarget == "played" && (playbackLayout || !state.busy) && item?.isEmptyContainer == false -> {
                        headerTarget = "played"
                        playedFocus
                    }

                    pendingHeaderTarget == "favorite" && (playbackLayout || !state.busy) -> {
                        headerTarget = "favorite"
                        favoriteFocus
                    }

                    else -> initial
                }
            }
            // Publish the target unfocused before requesting it. Focusing a hidden/new node
            // produces no Focused property change for Compose's accessibility delegate. Clearing
            // owner focus cannot help on TV: View.clearFocus synchronously refocuses the first item.
            semanticsRevealed = true
            detailTiming("focus-publish")
            // Not shown: for the log.
            PlaybackDiagnostics.write("detail-handoff phase=fresh-publish uptime=${android.os.SystemClock.uptimeMillis()}")
            repeat(2) { withFrameNanos { } }
            detailTiming("focus-request")
            // Not shown: for the log.
            PlaybackDiagnostics.write("detail-handoff phase=fresh-request uptime=${android.os.SystemClock.uptimeMillis()}")
            var handoffTarget = "viewer"
            var handoffFocused = playbackContentFocused(focusHost) == true
            if (focusInputRevision == inputBeforeRestore) {
                handoffTarget = targetSection ?: headerTarget ?: if (state.error != null) {
                    "retry"
                } else if (target != null) {
                    when {
                        playItem != null -> "primary"
                        item?.isEmptyContainer == true -> "favorite"
                        else -> "played"
                    }
                } else {
                    "none"
                }
                val key = targetKey
                val focused = if (key != null) {
                    requestAttached(requests, key) { focusInputRevision == inputBeforeRestore }
                } else {
                    target?.requestFocus() ?: false
                }
                handoffFocused = focused
                if (focused) {
                    selectedSection = targetSection ?: "header"
                    targetId?.let {
                        selectedId = it
                        rowSelections = rowSelections + (selectedSection to it)
                        // As in moveSection: Mark watched is about the card in focus, also when that isn't the one left.
                        if (seasonPage && selectedSection == "episodes" && state.episodes.any { on -> on.id == it && !on.isMissing }) {
                            shownEpisodeId = it
                        }
                    }
                }
            }
            // Failure must still reveal the page and re-enable ordinary selection tracking.
            // Removing the temporary target also prevents an invisible input-focus trap.
            restored = true
            playbackReturn = false
            if (state.error == null) {
                if (pendingFailed) commandNotice = null
                pendingExpired = false
                pendingFailed = false
            }
            // This choice belongs to this pending return, not later lifecycle/shelf restores.
            leftFromMore = false
            pendingHeaderTarget = "primary"
            pendingViewerMoved = false
            reportFocus(handoffTarget, handoffFocused)
        }
    }

    // Play had the remote while the page loaded, when there was no More yet; from there it goes on to the More it left.
    LaunchedEffect(restored) {
        if (!restored || !leftFromMore) return@LaunchedEffect
        leftFromMore = false
        repeat(2) { withFrameNanos { } }
        if (headerInputTarget == "primary") moreFocus.requestIfAttached()
    }
}

private fun Modifier.detailFocusDiagnostic(target: String): Modifier = onFocusChanged {
    // Not shown: for the log.
    if (BuildConfig.DEBUG && it.isFocused) PlaybackDiagnostics.write("detail-focus target=$target")
}

private data class DetailCommand(val generation: Int, val mutationTarget: String?, val action: () -> Unit)

private data class PendingDetailActions(
    val available: Boolean,
    val requestedTargets: Set<String>,
    val playLabel: String,
    val fromStartLabel: String,
    val playedLabel: String,
    val favoriteLabel: String,
    val onPlay: () -> Unit,
    val onFromStart: () -> Unit,
    val onPlayed: () -> Unit,
    val onFavorite: () -> Unit,
    /** "resume" or "start" once a play press is queued behind the read. */
    val queuedPlay: String? = null
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DetailActions(
    item: MediaItem,
    playItem: MediaItem?,
    busy: Boolean,
    initial: FocusRequester,
    onPlayed: () -> Unit,
    onFavorite: () -> Unit,
    onPlay: (MediaItem, Boolean) -> Unit,
    playedFocus: FocusRequester? = null,
    favoriteFocus: FocusRequester? = null,
    pending: PendingDetailActions? = null,
    onHeaderFocus: (String, Boolean) -> Unit = { _, _ -> },
    stableLayout: Boolean = false,
    /** The page is already on screen (a return or a reload): every action it showed stays while the read lands. */
    keepActions: Boolean = stableLayout,
    compact: Boolean = false,
    readyQueuedTargets: Set<String> = emptySet(),
    requestCueTarget: String? = null,
    readiness: app.pictureshow.core.DetailReadyFeedback,
    onReadyCue: (String?, String?) -> Unit,
    readyCancelled: Boolean = false,
    fromStartFocus: FocusRequester? = null,
    moreFocus: FocusRequester? = null,
    blocked: Boolean = false,
    onDownload: (() -> Unit)? = null,
    /** CAT-06b: the episode Favorite and Mark watched act on and show the state of; null is [item] itself. */
    marked: MediaItem? = null,
    onWrapped: (Boolean) -> Unit = {},
    /** SUB-DL: Find subtitles, on titles the server can attach a subtitle file to. */
    onSubtitles: (() -> Unit)? = null,
    /** CAT-30: open or play the title's primary trailer directly from the action bar. */
    onTrailer: (() -> Unit)? = null,
    /** CAT-05: a random episode of this series. */
    onShuffle: (() -> Unit)? = null,
    choice: PlayChoiceState? = null,
    menu: TitleMenuState? = null,
    /** PLAY-17: the return from this title's natural end; Play reads "Play again", starts at 0, and From start goes. */
    playsAgain: Boolean = false,
    /**
     * Display only: what Play would start as this page last knew it (a return from the player shows the stop it
     * reported), while the authoritative [playItem] is still being read. Presses still queue behind the read.
     */
    displayPlayItem: MediaItem? = playItem,
    /**
     * A playback return on a page that has not read its item yet, so it can't know whether the stop left a resume
     * point: Play from start keeps its slot until the read lands. A page that knows the stop shows only a real one.
     */
    stopUnknown: Boolean = false,
    onFocus: () -> Unit
) {
    val subject = marked ?: item
    val bringIntoView = remember { BringIntoViewRequester() }
    val widePrimary = item.type in listOf("Series", "Season")
    var singleRowHeight by remember { mutableStateOf(0) }
    var choiceHeight by remember { mutableStateOf(0) }
    // A label on two lines makes a row taller than its Play button, but never by a whole button.
    val secondRow = with(LocalDensity.current) { TvLook.buttonHeight.roundToPx() }
    val scope = rememberCoroutineScope()
    val feedbackHost = LocalView.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle.currentStateAsState().value
    var focusedTarget by remember { mutableStateOf<String?>(null) }
    val position = displayPlayItem?.userData?.playbackPositionTicks
        ?: if (pending != null && !stableLayout) item.userData.playbackPositionTicks else 0L
    // CAT-21: a missing episode offers nothing that plays, including the returning layout's reserved Play from start.
    val offersFromStart = !item.isMissing && !playsAgain
    val resumes = !playsAgain && position > 0
    // CAT-05b: the Resume pill shows how far in the viewer is, and a reader hears what is left.
    val resumeBar = displayPlayItem
        ?.takeIf { resumes && (pending == null || stableLayout) }
        ?.let { app.pictureshow.core.resumeProgress(it) }
    val labels = mapOf(
        "primary" to (pending?.playLabel ?: app.pictureshow.core.detailPrimaryLabel(item, playItem, playsAgain)),
        "from-start" to (pending?.fromStartLabel ?: tr("Play from start")),
        "played" to (
            pending?.playedLabel ?: if (blocked) {
                app.pictureshow.core.detailUnavailableActionLabel("played")
            } else if ("played" in readyQueuedTargets) {
                app.pictureshow.core.detailRequestedActionLabel("played", requestCueTarget == "played")
            } else if (subject.isWatched) {
                tr("Mark unwatched")
            } else {
                tr("Mark watched")
            }
            ),
        "favorite" to (
            pending?.favoriteLabel ?: if (blocked) {
                app.pictureshow.core.detailUnavailableActionLabel("favorite")
            } else if ("favorite" in readyQueuedTargets) {
                app.pictureshow.core.detailRequestedActionLabel("favorite", requestCueTarget == "favorite")
            } else if (subject.userData.isFavorite) {
                tr("Unfavorite")
            } else {
                tr("Favorite")
            }
            )
    )
    // What the buttons show while a held read is on its way: the page's own labels, never "… when ready" (that
    // wording, "requested" and the rest stay in what a screen reader hears). A press still queues behind the read.
    val shownLabels = if (pending != null && pending.available) {
        mapOf(
            "primary" to app.pictureshow.core.detailPrimaryLabel(
                named(marked, displayPlayItem) ?: item,
                displayPlayItem,
                playsAgain
            ),
            // For translators: under a round button beside Resume: play this from its beginning.
            "from-start" to tr("From start"),
            "played" to if (subject.isWatched) tr("Watched") else tr("Mark watched"),
            "favorite" to tr("Favorite")
        )
    } else if (pending == null && !blocked) {
        // Under a round button stands what it is (its mark says whether it is on); a reader hears what a press does.
        labels + buildMap {
            named(marked, playItem)?.let { put("primary", app.pictureshow.core.detailPrimaryLabel(it, playItem, playsAgain)) }
            put("from-start", tr("From start"))
            if ("played" !in readyQueuedTargets) put("played", if (subject.isWatched) tr("Watched") else tr("Mark watched"))
            if ("favorite" !in readyQueuedTargets) put("favorite", tr("Favorite"))
        }
    } else {
        labels
    }
    // Observe selection during composition: reads made only inside SideEffect do not
    // subscribe this group to the focus callback's state changes.
    val readyTarget = focusedTarget
    val readyUsable = when (readyTarget) {
        "primary", "from-start" -> playItem != null
        "played" -> !subject.isEmptyContainer && (stableLayout || !busy)
        "favorite" -> stableLayout || !busy
        else -> false
    }
    val accessibility = feedbackHost.context.getSystemService(android.content.Context.ACCESSIBILITY_SERVICE)
        as android.view.accessibility.AccessibilityManager
    SideEffect {
        val active = lifecycle == Lifecycle.State.RESUMED && accessibility.isEnabled
        val cue = readiness.update(
            blocked || pending != null,
            readyTarget,
            active,
            readyUsable,
            cancelled = readyCancelled
        )
        if (cue != null && readyTarget != null && detailReaderFocusMatches(feedbackHost, readyTarget)) {
            onReadyCue(readyTarget, labels[readyTarget])
        } else {
            if (cue != null) readiness.cancel()
            onReadyCue(null, null)
        }
    }
    var focused by remember { mutableStateOf(false) }
    var scrolling by remember { mutableStateOf<Job?>(null) }
    val focusMargin = with(LocalDensity.current) { 8.dp.toPx() }
    val childBringIntoViews = remember {
        listOf("primary", "played", "favorite", "from-start").associateWith { BringIntoViewRequester() }
    }
    val focusedChildren = remember { mutableSetOf<String>() }
    val firstLayoutRecorded = remember { booleanArrayOf(false) }
    fun revealFocusedBounds(coordinates: LayoutCoordinates, requester: BringIntoViewRequester) {
        if (scrolling?.isActive == true) return
        val top = coordinates.positionInRoot().y
        val bottom = top + coordinates.size.height
        val viewport = coordinates.findRootCoordinates().size.height
        if (top < focusMargin || bottom > viewport - focusMargin) {
            scrolling = scope.launch {
                requester.bringIntoView(
                    Rect(-focusMargin, -focusMargin, coordinates.size.width + focusMargin, coordinates.size.height + focusMargin)
                )
            }
        }
    }
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(
            when {
                compact -> 16.dp
                else -> 0.dp
            }
        ),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier.bringIntoViewRequester(bringIntoView).onFocusChanged {
            focused = it.hasFocus
            if (it.hasFocus) onFocus()
        }.onGloballyPositioned { coordinates ->
            if (!firstLayoutRecorded[0]) {
                firstLayoutRecorded[0] = true
                detailTiming("actions-first-layout")
            }
            // Ordinary headers may gain metadata after focus. Returning headers freeze it and
            // reserve slots, so check their focused child instead: an unfocused second row must
            // not scroll an already-visible primary upward. Child checks also cover later errors
            // or label wrapping that move the focused button without another focus event.
            if (!stableLayout && focused) revealFocusedBounds(coordinates, bringIntoView)
            // More than one line of actions: the caller gives the room back by shrinking the hero (T-8).
            onWrapped(singleRowHeight > 0 && coordinates.size.height - choiceHeight > singleRowHeight + secondRow)
        }.focusProperties {
            // Let the parent route a shelf exit to its remembered card, after spatial navigation
            // has exhausted the wrapped action rows. Programmatic requests remain unrestricted.
            onExit = {
                if (requestedFocusDirection == FocusDirection.Up || requestedFocusDirection == FocusDirection.Down) cancelFocusChange()
            }
        }.focusGroup()
    ) {
        val suffix = if (pending != null) "-pending" else ""

        val requestedTargets = readyQueuedTargets + pending?.requestedTargets.orEmpty()
        val activeRequestCue = requestCueTarget?.takeIf { it in requestedTargets }

        // The parent supplies the plain action name and native disabled property.
        // Keep this wording visible without also merging it into TalkBack's label.
        fun labelSemantics(target: String): Modifier = when {
            blocked || pending?.available == false || target in requestedTargets -> Modifier.clearAndSetSemantics {}
            shownLabels[target] != labels[target] ->
                Modifier.semantics { contentDescription = labels.getValue(target) }
            else -> Modifier
        }

        fun actionModifier(target: String, tag: String, click: () -> Unit): Modifier {
            val childBringIntoView = childBringIntoViews.getValue(target)
            return Modifier
                .then(
                    if (stableLayout || compact) {
                        Modifier.bringIntoViewRequester(childBringIntoView).onGloballyPositioned { coordinates ->
                            if (target in focusedChildren) revealFocusedBounds(coordinates, childBringIntoView)
                        }.then(
                            if (compact) {
                                Modifier.heightIn(min = 48.dp)
                            } else {
                                Modifier
                            }
                        )
                    } else {
                        Modifier
                    }
                )
                .onFocusChanged {
                    if (it.isFocused) {
                        focusedChildren.add(target)
                        focusedTarget = target
                    } else {
                        focusedChildren.remove(target)
                        if (focusedTarget == target) focusedTarget = null
                    }
                    onHeaderFocus(target, it.isFocused)
                    // Not shown: for the log.
                    if (BuildConfig.DEBUG && it.isFocused) PlaybackDiagnostics.write("detail-focus target=$target")
                    if (it.isFocused) detailTiming("focus-acquired", "target=$target")
                }.testTag("detail:$tag$suffix").semantics {
                    // Identify this virtual action independently of an outgoing player node.
                    testTagsAsResourceId = true
                    // Keep Material input focus/geometry while exposing the real availability
                    // to services. Compose omits click actions for disabled semantics.
                    if (pending?.available == false) disabled()
                    val available = !blocked && pending?.available != false
                    if (!available) {
                        contentDescription = app.pictureshow.core.detailHeldActionLabel(target)
                        role = Role.Button
                    }
                    val pillTime = playItem?.let { app.pictureshow.core.detailPillTimeLeft(it) }
                    val currentState = when (target) {
                        // A Season or Series pill already shows the time left in its text (CAT-05d); saying it again,
                        // to the second, read two different times back to back (review-f1 #10).
                        "primary" -> resumeBar?.remaining?.takeUnless { pillTime != null && pillTime in labels["primary"].orEmpty() }
                        "played" -> if (subject.isWatched) tr("Watched") else tr("Unwatched")
                        "favorite" -> if (subject.userData.isFavorite) trIn("title", "Favorite") else tr("Not favorite")
                        else -> null
                    }
                    val requested = target in requestedTargets
                    // Acceptance is a one-shot event. Rediscovery exposes the outstanding request.
                    val requestedCue = requested
                    when {
                        requestedCue -> {
                            contentDescription = app.pictureshow.core.detailRequestedActionLabel(target, false)
                            role = Role.Button
                            if (activeRequestCue != target && available) currentState?.let { stateDescription = it }
                        }

                        else -> app.pictureshow.core.detailActionDescription(
                            currentState,
                            available && activeRequestCue != target
                        )?.let { stateDescription = it }
                    }
                }.onPreviewKeyEvent {
                    // Handle pending Select at DOWN, before a fresh callback can replace it.
                    // Activity's handoff owns the matching UP/repeats, even across completion.
                    if (!blocked &&
                        pending != null &&
                        it.type == KeyEventType.KeyDown &&
                        it.nativeKeyEvent.repeatCount == 0 &&
                        it.nativeKeyEvent.keyCode in listOf(
                            android.view.KeyEvent.KEYCODE_DPAD_CENTER,
                            android.view.KeyEvent.KEYCODE_ENTER,
                            android.view.KeyEvent.KEYCODE_NUMPAD_ENTER
                        )
                    ) {
                        click()
                        true
                    } else {
                        false
                    }
                }
        }
        if (compact) {
            // Only a real resume point: on a return, [position] is the stop the server will keep (play-through tv43).
            val showsFromStart = offersFromStart && (position > 0 || stopUnknown)
            recordingDetailActionOrder(showsFromStart, onDownload != null && pending == null).forEach { target ->
                key(target) {
                    when (target) {
                        "primary" -> {
                            val click: () -> Unit = pending?.onPlay ?: {
                                playItem?.let { onPlay(it, resumesOnPress(it, playsAgain)) }
                                Unit
                            }
                            Button(
                                onClick = { if (!blocked) click() },
                                enabled = !blocked && (pending != null || playItem != null),
                                modifier = (if (pending != null || playItem != null) Modifier.focusRequester(initial) else Modifier)
                                    .then(actionModifier("primary", "play", click)).align(Alignment.Top)
                            ) {
                                DetailActionLabel(
                                    labels.getValue("primary"),
                                    "primary",
                                    Modifier.testTag("detail:play$suffix-label").then(labelSemantics("primary")),
                                    compact = true
                                )
                            }
                        }
                        "from-start" -> {
                            val click: () -> Unit = pending?.onFromStart ?: {
                                playItem?.let { onPlay(it, false) }
                                Unit
                            }
                            Button(
                                onClick = { if (!blocked) click() },
                                enabled = !blocked && (pending != null || playItem != null),
                                modifier = (fromStartFocus?.let { Modifier.focusRequester(it) } ?: Modifier)
                                    .then(actionModifier("from-start", "from-start", click)).align(Alignment.Top)
                            ) {
                                DetailActionLabel(
                                    labels.getValue("from-start"),
                                    "from-start",
                                    Modifier.testTag("detail:from-start$suffix-label").then(labelSemantics("from-start")),
                                    compact = true
                                )
                            }
                        }
                        "download" -> Button(
                            onClick = { if (!blocked) onDownload?.invoke() },
                            enabled = !blocked,
                            modifier = Modifier.testTag("detail:download").heightIn(min = 48.dp).align(Alignment.Top)
                        ) { DetailActionLabel(tr("Download"), "download", Modifier.testTag("detail:download-label"), compact = true) }
                        "played", "favorite" -> {
                            val played = target == "played"
                            val click = if (played) pending?.onPlayed ?: onPlayed else pending?.onFavorite ?: onFavorite
                            val available = if (played) !subject.isEmptyContainer && (stableLayout || !busy) else stableLayout || !busy
                            val fallbackInitial =
                                pending == null && playItem == null && (if (played) !subject.isEmptyContainer else subject.isEmptyContainer)
                            val requester = if (played) playedFocus else favoriteFocus
                            RecordingDetailMutationButton(
                                target,
                                labels.getValue(target),
                                if (played) subject.isWatched else subject.userData.isFavorite,
                                focusedTarget == target,
                                !blocked && (pending != null || available),
                                (if (fallbackInitial) Modifier.focusRequester(initial) else Modifier)
                                    .then(requester?.let { Modifier.focusRequester(it) } ?: Modifier)
                                    .then(actionModifier(target, target, click)).semantics {
                                        if (!blocked && pending?.available != false && activeRequestCue != target) {
                                            val on = if (played) subject.isWatched else subject.userData.isFavorite
                                            toggleableState = ToggleableState(on)
                                        }
                                    },
                                containerModifier = Modifier.align(Alignment.Top),
                                onClick = { if (!blocked) click() }
                            )
                        }
                    }
                }
            }
        } else {
            val slots = app.pictureshow.core.detailActionSlots(
                itemType = item.type,
                isMissing = item.isMissing,
                hasProgress = position > 0,
                playsAgain = playsAgain,
                // Reserve the slot only while the stop is unknown; a known one shows what the server will do (tv43).
                playbackReturn = stopUnknown,
                canDownload = onDownload != null && menu == null,
                canFindSubtitles = onSubtitles != null && menu == null,
                hasTrailer = onTrailer != null && menu == null,
                // A playback return keeps the actions it showed: Download, subtitles, Trailer and Shuffle don't touch
                // the progress being saved, so they stay put (and work) instead of popping back in (play-through tv31).
                pending = pending != null && !keepActions,
                canShuffle = onShuffle != null && menu == null
            )
            val showsFromStart = slots.any { it.target == "from-start" }
            val recordHeight = Modifier.onSizeChanged { if (it.height > singleRowHeight) singleRowHeight = it.height }
            // TV Material raises the focused surface. Stable parents keep native traversal order
            // and node identities unchanged as pending labels become authoritative actions.
            slots.forEach { slot ->
                key(slot.target) {
                    when (slot.target) {
                        "primary" -> {
                            // The round buttons' cells are wider than their circles; the pill keeps its own distance.
                            Box(recordHeight.align(Alignment.Top).padding(end = 4.dp)) {
                                val click: () -> Unit = pending?.onPlay ?: {
                                    playItem?.let { onPlay(it, resumesOnPress(it, playsAgain)) }
                                    Unit
                                }
                                DetailPillButton(
                                    label = shownLabels.getValue("primary"),
                                    icon = "play",
                                    enabled = !blocked && (pending != null || playItem != null),
                                    onClick = { if (!blocked) click() },
                                    modifier = (if (pending != null || playItem != null) Modifier.focusRequester(initial) else Modifier)
                                        .then(actionModifier("primary", "play", click))
                                        .then(
                                            if (pending == null && playItem == null && item.type in listOf("Series", "Season")) {
                                                // Nothing to play: neither the reader nor the remote stops on it.
                                                Modifier.focusProperties { canFocus = false }
                                                    .clearAndSetSemantics { hideFromAccessibility() }
                                            } else {
                                                Modifier
                                            }
                                        ),
                                    labelModifier = Modifier.testTag("detail:play$suffix-label").then(labelSemantics("primary")),
                                    // A Resume label's width holds while the fresh read lands; a plain Play stays its own size.
                                    stableWidth = if (stableLayout && showsFromStart) {
                                        if (widePrimary) DETAIL_PRIMARY_WIDE_STABLE_WIDTH else DETAIL_PRIMARY_STABLE_WIDTH
                                    } else if (stableLayout) {
                                        DETAIL_PLAY_STABLE_WIDTH
                                    } else {
                                        null
                                    },
                                    maxWidth = if (widePrimary && showsFromStart) 310.dp else 360.dp,
                                    working = pending?.queuedPlay == "resume"
                                )
                            }
                        }
                        "from-start" -> {
                            Box(recordHeight.align(Alignment.Top)) {
                                val click: () -> Unit = pending?.onFromStart ?: {
                                    playItem?.let { onPlay(it, false) }
                                    Unit
                                }
                                DetailIconActionButton(
                                    label = shownLabels.getValue("from-start"),
                                    icon = "restart",
                                    enabled = !blocked && (pending != null || playItem != null),
                                    onClick = { if (!blocked) click() },
                                    modifier = (fromStartFocus?.let { Modifier.focusRequester(it) } ?: Modifier)
                                        .then(actionModifier("from-start", "from-start", click)),
                                    labelModifier = Modifier.testTag("detail:from-start$suffix-label").then(labelSemantics("from-start")),
                                    working = pending?.queuedPlay == "start"
                                )
                            }
                        }
                        "favorite" -> {
                            Box(recordHeight.align(Alignment.Top)) {
                                val click = pending?.onFavorite ?: onFavorite
                                DetailIconActionButton(
                                    label = shownLabels.getValue("favorite"),
                                    icon = if (subject.userData.isFavorite) "heart" else "heart-outline",
                                    enabled = !blocked && (pending != null || stableLayout || !busy),
                                    mark = if (subject.userData.isFavorite) DetailMark.Yours else DetailMark.None,
                                    onClick = { if (!blocked) click() },
                                    modifier = (
                                        if (pending == null && playItem == null && subject.isEmptyContainer) {
                                            Modifier.focusRequester(initial)
                                        } else {
                                            Modifier
                                        }
                                        )
                                        .then(favoriteFocus?.let { Modifier.focusRequester(it) } ?: Modifier)
                                        .then(actionModifier("favorite", "favorite", click)).semantics {
                                            if (!blocked && pending?.available != false && activeRequestCue != "favorite") {
                                                toggleableState = ToggleableState(subject.userData.isFavorite)
                                            }
                                        },
                                    labelModifier = Modifier.testTag("detail:favorite$suffix-label").then(labelSemantics("favorite"))
                                )
                            }
                        }
                        "download" -> {
                            Box(recordHeight.align(Alignment.Top)) {
                                DetailIconActionButton(
                                    label = tr("Download"),
                                    icon = "download",
                                    enabled = !blocked,
                                    onClick = { if (!blocked) onDownload?.invoke() },
                                    modifier = Modifier.testTag("detail:download").detailFocusDiagnostic("download"),
                                    labelModifier = Modifier.testTag("detail:download-label")
                                )
                            }
                        }
                        "subtitles" -> {
                            Box(recordHeight.align(Alignment.Top)) {
                                DetailIconActionButton(
                                    label = tr("Find subtitles"),
                                    icon = "captions",
                                    enabled = !blocked,
                                    onClick = { if (!blocked) onSubtitles?.invoke() },
                                    modifier = Modifier.testTag("detail:subtitles").detailFocusDiagnostic("subtitles"),
                                    labelModifier = Modifier.testTag("detail:subtitles-label")
                                )
                            }
                        }
                        "trailer" -> {
                            Box(recordHeight.align(Alignment.Top)) {
                                DetailIconActionButton(
                                    label = tr("Trailer"),
                                    icon = "movies",
                                    enabled = !blocked,
                                    onClick = { if (!blocked) onTrailer?.invoke() },
                                    modifier = Modifier.testTag("detail:trailer").detailFocusDiagnostic("trailer"),
                                    labelModifier = Modifier.testTag("detail:trailer-label")
                                )
                            }
                        }
                        "shuffle" -> {
                            Box(recordHeight.align(Alignment.Top)) {
                                DetailIconActionButton(
                                    label = tr("Shuffle"),
                                    icon = "shuffle",
                                    enabled = !blocked,
                                    onClick = { if (!blocked) onShuffle?.invoke() },
                                    modifier = Modifier.testTag("detail:shuffle").detailFocusDiagnostic("shuffle"),
                                    labelModifier = Modifier.testTag("detail:shuffle-label")
                                )
                            }
                        }
                        "played" -> {
                            Box(recordHeight.align(Alignment.Top)) {
                                val click = pending?.onPlayed ?: onPlayed
                                DetailIconActionButton(
                                    label = shownLabels.getValue("played"),
                                    icon = if (subject.isWatched) "check" else "eye",
                                    enabled = !blocked && (pending != null || (!subject.isEmptyContainer && (stableLayout || !busy))),
                                    mark = if (subject.isWatched) DetailMark.Watched else DetailMark.NotWatched,
                                    onClick = { if (!blocked) click() },
                                    modifier = (
                                        if (pending == null && playItem == null && !subject.isEmptyContainer) {
                                            Modifier.focusRequester(initial)
                                        } else {
                                            Modifier
                                        }
                                        )
                                        .then(playedFocus?.let { Modifier.focusRequester(it) } ?: Modifier)
                                        .then(actionModifier("played", "played", click)).semantics {
                                            if (!blocked && pending?.available != false && activeRequestCue != "played") {
                                                toggleableState = ToggleableState(subject.isWatched)
                                            }
                                        },
                                    labelModifier = Modifier.testTag("detail:played$suffix-label").then(labelSemantics("played"))
                                )
                            }
                        }
                    }
                }
            }
            menu?.let {
                Box(Modifier.align(Alignment.Top)) {
                    DetailIconActionButton(
                        // For translators: a menu with what else can be done with this title.
                        label = tr("More"),
                        icon = "more",
                        enabled = !blocked,
                        onClick = { if (!blocked) it.open() },
                        modifier = (moreFocus?.let { focus -> Modifier.focusRequester(focus) } ?: Modifier).testTag("detail:more")
                            .detailFocusDiagnostic("more"),
                        labelModifier = Modifier.testTag("detail:more-label")
                    )
                }
                TvTitleMenu(
                    it,
                    listOfNotNull(
                        onDownload?.let { open -> TitleMenuRow("download", tr("Download"), opens = true) { open() } },
                        onTrailer?.let { play -> TitleMenuRow("trailer", tr("Trailer")) { play() } },
                        onShuffle?.let { play -> TitleMenuRow("shuffle", tr("Shuffle")) { play() } }
                    )
                )
            }
            choice?.let {
                // Its own line under the buttons, however few of them there are.
                Box(Modifier.onSizeChanged { size -> choiceHeight = size.height }.fillMaxWidth().underDetailActions()) {
                    TvPlayChoiceLine(it, enabled = !blocked)
                }
            }
        }
    }
}

/** The episode the page's header names, when Play starts that very one: its button then needs no name of its own. */
private fun named(marked: MediaItem?, playing: MediaItem?): MediaItem? = marked?.takeIf { it.id == playing?.id }

/** Compact single-line action wording for recording details. */
@Composable
private fun DetailActionLabel(label: String, stableTarget: String?, modifier: Modifier, compact: Boolean = false, icon: String? = null) {
    Box(Modifier.heightIn(min = RECORDING_DETAIL_LABEL_MIN_HEIGHT_DP.dp), contentAlignment = Alignment.Center) {
        Text(label, modifier = modifier, maxLines = 1, softWrap = false)
    }
}

@Composable
private fun DetailRow(
    title: String,
    section: String,
    items: List<MediaItem>,
    account: Account,
    onOpen: (MediaItem) -> Unit,
    wide: Boolean,
    rowState: LazyListState,
    requests: MutableMap<String, FocusRequester>,
    onFocus: (MediaItem) -> Unit,
    /** A line under a card in place of its year, read with it (a trailer's source, an extra's kind and length). */
    subtitles: Map<String, String>? = null,
    /** A card's title in place of its item's own ("4. Code of Honor"). */
    names: Map<String, String>? = null,
    /** Long OK, Menu or Info on a card: its details, where OK itself does something else (plays an episode, CAT-06b). */
    onDetails: ((MediaItem) -> Unit)? = null,
    /** False leaves the row's heading out (the Season page's strip, which the header above already names). */
    heading: Boolean = true,
    /** The cards' width, where a row sets its own (the Season page's strip); null keeps the card's. */
    cardWidth: Dp? = null,
    /** Art from outside the server by card id; "" draws the card's named tint (CAT-30a). */
    artworkUrls: Map<String, String>? = null,
    /** Drawn over a card's art, by card (a chapter's trickplay frame, CAT-33). */
    artworkOverlays: (@Composable BoxScope.(MediaItem) -> Unit)? = null,
    /** CAT-02c: show the trickplay frame at each in-progress episode's resume point on the strip. */
    showResumeFrames: Boolean = false,
    /** CAT-33: chapters by card id, drawn as compact time pills when no chapter has a picture. */
    timePills: Map<String, app.pictureshow.core.ChapterCard>? = null,
    /** What a reader hears OK does on a card, where it isn't opening the title's page. */
    actionLabel: (MediaItem) -> String? = { null }
) {
    Column(
        // The strip ends the first screen of a show's page: the next heading starts below it, not in a sliver at its foot.
        modifier = Modifier.accessibilityGroup().padding(bottom = if (heading) 0.dp else 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        if (heading) CatalogHeading(title, large = false)
        ShelfWithEnds(title, rowState, items.lastIndex) { endCard, rowSemantics ->
            LazyRow(
                state = rowState,
                modifier = Modifier.toScreenEdges().fillMaxWidth().then(rowSemantics).remembersCard(),
                horizontalArrangement = Arrangement.spacedBy(TvLook.cardGap),
                contentPadding = PaddingValues(start = TvLook.margin, end = TvLook.margin, bottom = 12.dp)
            ) {
                itemsIndexed(items, key = { _, item -> item.id }) { index, item ->
                    val requester = remember(item.id) { FocusRequester() }
                    val focusKey = "$section:${item.id}"
                    DisposableEffect(focusKey) {
                        requests[focusKey] = requester
                        // A card the row composes again registers before its old composition leaves; only the
                        // registration still in the map is this one's to remove, or the card becomes unreachable.
                        onDispose { if (requests[focusKey] === requester) requests.remove(focusKey) }
                    }
                    endCard(index) { endModifier ->
                        val cardModifier = Modifier.focusRequester(requester).testTag("detail:$focusKey")
                            .staysInRow(index == 0, index == items.lastIndex)
                            .then(endModifier)
                            .onFocusChanged {
                                if (it.isFocused) onFocus(item)
                            }
                            .then(
                                if (onDetails == null) {
                                    Modifier
                                } else {
                                    Modifier.onPreviewKeyEvent { event ->
                                        if (event.key == Key.Info) {
                                            if (event.type == KeyEventType.KeyUp) onDetails(item)
                                            true
                                        } else {
                                            false
                                        }
                                    }.semantics {
                                        customActions = listOf(
                                            CustomAccessibilityAction(tr("Episode details")) {
                                                onDetails(item)
                                                true
                                            }
                                        )
                                    }
                                }
                            )
                        val pill = timePills?.get(item.id)
                        if (pill != null) {
                            ChapterTimePill(pill, onClick = { onOpen(item) }, modifier = cardModifier)
                        } else if (section == "people") {
                            // CAT-05c: people as round headshots with their name and role, as every TV client shows them.
                            DetailPersonCard(item, account, subtitles?.get(item.id), onClick = { onOpen(item) }, modifier = cardModifier)
                        } else {
                            CatalogCard(
                                item,
                                account,
                                wide,
                                onClick = { onOpen(item) },
                                width = cardWidth ?: if (wide) TvLook.wideCardWidth else TvLook.posterWidth,
                                subtitle = subtitles?.get(item.id),
                                name = names?.get(item.id),
                                announceSubtitle = subtitles != null,
                                artworkUrl = artworkUrls?.get(item.id),
                                showArtPlaceholder = section != "chapters",
                                showResumeFrame = showResumeFrames,
                                actionLabel = actionLabel(item),
                                artworkOverlay = if (section == "trailers") {
                                    { TrailerPlayMark() }
                                } else if (artworkOverlays != null) {
                                    { artworkOverlays(item) }
                                } else {
                                    null
                                },
                                modifier = cardModifier
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * A row entered with the remote goes on at the card left last. Unlike `focusRestorer`, a card that code asks for by name gets
 * the focus itself: the restorer sent such a request to whichever card had held focus last, so Back from a season's page
 * landed on another season.
 */
@Composable
internal fun Modifier.remembersCard(): Modifier {
    val row = remember { FocusRequester() }
    return focusRequester(row).focusProperties {
        onExit = { row.saveFocusedChild() }
        onEnter = { if (requestedFocusDirection != FocusDirection.Enter) row.restoreFocusedChild() }
    }
}

/**
 * Puts [index] at the viewport's start, for code about to move focus there. Not scrollToItem: a bring-into-view left running
 * by the last focus change holds the list's scroll mutex at a priority that makes scrollToItem throw CancellationException,
 * and `launch` swallows that, so everything after it, the focus request included, never runs and the press is lost.
 */
internal suspend fun LazyListState.jumpTo(index: Int) {
    // Already there: no frame to spend, which a reader's forward open into Detail counts.
    if (firstVisibleItemIndex == index && firstVisibleItemScrollOffset == 0) return
    requestScrollToItem(index)
    withFrameNanos { }
}

/**
 * Focus for a move's card once it's composed. The list may have changed under the move, so take what holds that place now,
 * and only then look around: asking the same card again would repeat frames it has already refused.
 */
internal suspend fun landOnCard(
    card: String,
    holdingThePlaceNow: () -> String?,
    request: suspend (String) -> Boolean,
    lookAround: () -> Unit
) {
    if (request(card)) return
    val now = holdingThePlaceNow()
    if (now == null || now == card || !request(now)) lookAround()
}

/** Lazy targets are registered only while attached, including across navigation restoration. */
private suspend fun requestAttached(requests: Map<String, FocusRequester>, key: String, stillWanted: () -> Boolean = { true }): Boolean {
    repeat(8) {
        withFrameNanos { }
        if (!stillWanted()) return false
        val requester = requests[key]
        if (requester != null && requester.requestFocus()) return true
    }
    return false
}

/** The remote's Menu key opens what holding OK does (CAT-40). */
internal fun Modifier.opensWithMenuKey(menu: (() -> Unit)?): Modifier = if (menu == null) {
    this
} else {
    onPreviewKeyEvent {
        if (it.key != Key.Menu) return@onPreviewKeyEvent false
        if (it.type == KeyEventType.KeyDown && it.nativeKeyEvent.repeatCount == 0) menu()
        true
    }
}

@Composable
internal fun CatalogCard(
    item: MediaItem,
    account: Account,
    wide: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    width: Dp? = if (wide) TvLook.wideCardWidth else TvLook.posterWidth,
    onLongClick: (() -> Unit)? = null,
    caption: (@Composable () -> Unit)? = null,
    artworkProgress: Float? = null,
    showProgress: Boolean = true,
    artworkOverlay: (@Composable BoxScope.() -> Unit)? = null,
    compact: Boolean = false,
    nameInArtwork: Boolean = false,
    /** Replaces the line under the title: Home's "Show · Library · Next · S1 E2" (HOME-12, HOME-13). */
    subtitle: String? = null,
    /** Replaces the title under the picture; a reader hears the item's own announcement either way. */
    name: String? = null,
    /** Reads [subtitle] after the card's own announcement, where the line says what the card is (a trailer's source). */
    announceSubtitle: Boolean = false,
    /** Art from outside the server (a Seerr title's TMDB poster), loaded without any server credentials. */
    artworkUrl: String? = null,
    /** False draws the art alone (search while typing); the card still announces its whole name and state. */
    showText: Boolean = true,
    /** False skips CatalogArtwork's icon placeholder when a custom fallback tile (CAT-33 chapters) owns it. */
    showArtPlaceholder: Boolean = true,
    /** CAT-02c: fade in the trickplay frame at the viewer's resume point over the ordinary art. */
    showResumeFrame: Boolean = false,
    /**
     * A shelf card (Home, Recommended): the line under its title is always held, so every card in a shelf is the same height and the year never drops below the screen.
     */
    shelf: Boolean = false,
    /** The card stands in Continue watching (CAT-40). */
    watching: Boolean = false,
    /** What a reader hears OK does, where it isn't opening the title's page (an episode or a chapter that plays). */
    actionLabel: String? = null
) {
    val onHold = onLongClick ?: if (artworkUrl == null) LocalCardMenus.current?.hold(item, watching) else null
    // Read only inside drawWithContent so moving focus never recomposes the card subtree.
    val focusState = remember { mutableStateOf(false) }
    // A missing episode says so wherever its card appears (CAT-21).
    val line = subtitle ?: app.pictureshow.core.missingItemLabel(item, localToday())
    val selection = Modifier.semantics {
        role = Role.Button
        contentDescription = if (announceSubtitle && !subtitle.isNullOrBlank()) {
            "${catalogAnnouncement(item)}, $subtitle"
        } else {
            catalogAnnouncement(item)
        }
        onClick(
            label = actionLabel ?: when {
                item.type == "Trailer" || item.extraType != null -> tr("Play")
                item.type == "Season" -> tr("Open season")
                item.type == "CollectionFolder" || item.type == "Folder" -> tr("Open library")
                item.type == "BoxSet" -> tr("Open collection")
                else -> tr("Open details")
            },
            action = null
        )
    }
    // CAT-02a: the picture is the card. The title and its quiet line sit in plain text under it and stay put; focus grows
    // the picture a little and puts a white ring round it, clear of its edge.
    PictureCard(
        onClick = onClick,
        onLongClick = onHold,
        modifier = modifier.onFocusChanged { focusState.value = it.isFocused }.then(selection).then(
            Modifier.opensWithMenuKey(onHold)
        ).then(
            if (width == null) Modifier.fillMaxWidth() else Modifier.width(width)
        )
    ) {
        if (compact) {
            Row(
                Modifier.fillMaxWidth().heightIn(min = 108.dp).padding(12.dp).clearAndSetSemantics {},
                horizontalArrangement = Arrangement.spacedBy(16.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                CatalogArtwork(item, account, false, Modifier.width(56.dp).height(84.dp))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(item.name, style = MaterialTheme.typography.titleSmall)
                    if (line != null) {
                        Text(line, style = MaterialTheme.typography.bodyMedium)
                    } else if (item.type ==
                        "Episode"
                    ) {
                        Text(
                            listOfNotNull(item.seriesName, app.pictureshow.core.episodeCode(item)).joinToString(" · "),
                            style = MaterialTheme.typography.bodyMedium
                        )
                    }
                    Text(
                        listOfNotNull(
                            item.productionYear?.toString(),
                            runtimeLabel(item.runTimeTicks),
                            item.officialRating
                        ).filter(String::isNotBlank).joinToString(" · "),
                        style = MaterialTheme.typography.bodyMedium
                    )
                    val status = listOfNotNull(
                        if (item.isWatched) tr("Watched") else null,
                        if (item.userData.isFavorite) trIn("title", "Favorite") else null
                    ).joinToString(" · ")
                    if (status.isNotEmpty()) Text(status, style = MaterialTheme.typography.labelSmall)
                }
            }
        } else {
            Column(Modifier.clearAndSetSemantics {}) {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .aspectRatio(if (wide) 16f / 9f else 2f / 3f)
                        .pictureFocus(focusState)
                        .clip(CardArtShape)
                ) {
                    CatalogArtwork(
                        item,
                        account,
                        wide,
                        Modifier.fillMaxSize(),
                        showPlaceholder = showArtPlaceholder,
                        // A trailer's play mark stands where the icon would.
                        placeholderName = !nameInArtwork && item.type != "Trailer",
                        artworkUrl = artworkUrl
                    )
                    if (showResumeFrame) ResumeFrameOverlay(item)
                    if (nameInArtwork) {
                        // A cover can be bright and lettered right where the name sits: shade the art, most at the top.
                        Box(Modifier.matchParentSize().background(DarkLook.page.copy(alpha = .20f)))
                        Text(
                            item.name,
                            modifier = Modifier.align(Alignment.TopStart).fillMaxWidth()
                                .background(
                                    Brush.verticalGradient(
                                        0f to DarkLook.page.copy(alpha = .95f),
                                        0.45f to DarkLook.page.copy(alpha = .80f),
                                        1f to DarkLook.page.copy(alpha = .00f)
                                    )
                                )
                                .padding(start = 12.dp, end = 12.dp, top = 10.dp, bottom = 30.dp),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            color = DarkLook.text,
                            style = MaterialTheme.typography.titleSmall
                        )
                    }
                    when (val badge = if (appearance().ticks) app.pictureshow.core.cardBadge(item) else null) {
                        app.pictureshow.core.CardBadge.Watched -> WatchedBadge(Modifier.align(Alignment.TopEnd))
                        null -> Unit
                        is app.pictureshow.core.CardBadge.Counted -> CountBadge(badge.label, Modifier.align(Alignment.TopEnd))
                    }
                    artworkOverlay?.invoke(this)
                    val fraction = if (showProgress) app.pictureshow.core.cardProgress(item, artworkProgress) else null
                    if (fraction != null) {
                        ProgressLine(fraction, Modifier.align(Alignment.BottomStart).testTag("card:progress"))
                    }
                }
                // Pure label tiles (Genre, MusicGenre, Studio) show their name centered over the tile art/tint with
                // nothing repeated under the tile; collections, titles, folders and playlists show the name under art.
                val nameOnArt = !nameInArtwork && item.type in PURE_LABEL_TILE_TYPES
                val quiet = line ?: app.pictureshow.core.cardCaption(item)
                if (caption != null && showText) {
                    caption()
                } else if (!nameInArtwork && showText && !(nameOnArt && quiet.isNullOrBlank())) {
                    val unbounded = LocalDensity.current.fontScale > UNBOUNDED_TITLE_FONT_SCALE
                    Column(
                        Modifier.padding(top = TvLook.captionGap),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        if (!nameOnArt && !unbounded) {
                            ShelfCardTitle(name ?: app.pictureshow.core.episodeTitle(item), focusState)
                        } else if (!nameOnArt) {
                            Text(
                                // CAT-35: "Mario's Paradox", not "2010-12-22 - Mario's Paradox" over its own air date.
                                name ?: app.pictureshow.core.episodeTitle(item),
                                style = MaterialTheme.typography.titleSmall
                            )
                        }
                        // The episode's length rides on the same line, so a series page says how long each one is (T-13).
                        if (!quiet.isNullOrBlank() || (shelf && !unbounded)) {
                            Text(
                                quiet.orEmpty(),
                                maxLines = if (unbounded) Int.MAX_VALUE else 1,
                                overflow = TextOverflow.Ellipsis,
                                color = CatalogMuted,
                                style = MaterialTheme.typography.labelMedium
                            )
                        }
                    }
                }
            }
        }
    }
}

/** A shelf card's one-line title; while its card has focus it scrolls to show the whole title (read only here). */
@Composable
internal fun ShelfCardTitle(title: String, focusState: androidx.compose.runtime.State<Boolean>) {
    var cut by remember(title) { mutableStateOf(false) }
    // A title that fits never scrolls, so it stays exactly above its year instead of stepping in for the fade.
    val focused = focusState.value && cut
    Text(
        title,
        onTextLayout = { if (!focusState.value) cut = it.hasVisualOverflow },
        maxLines = 1,
        overflow = if (focused) TextOverflow.Clip else TextOverflow.Ellipsis,
        style = MaterialTheme.typography.titleSmall,
        modifier = if (focused) {
            // The scrolling title fades out at the card's edges instead of being cut mid-letter there. The fades hang
            // outside the card, so the title starts whole and where it stood.
            Modifier.hangOut(MarqueeFade).marqueeEdges(MarqueeFade)
                .basicMarquee(iterations = Int.MAX_VALUE, initialDelayMillis = 900, repeatDelayMillis = 1_600)
                .padding(horizontal = MarqueeFade)
        } else {
            Modifier
        }
    )
}

/** The band at each end of a scrolling card title over which it fades out. */
internal val MarqueeFade = 6.dp

/** [by] wider on each side than its place, which stays as it was. */
internal fun Modifier.hangOut(by: Dp) = layout { measurable, constraints ->
    val out = by.roundToPx()
    val placeable = measurable.measure(constraints.offset(horizontal = out * 2))
    layout((placeable.width - out * 2).coerceAtLeast(0), placeable.height) { placeable.placeRelative(-out, 0) }
}

/** Fades a marquee's text out across [fade] at each end. One small offscreen layer, for the one focused title. */
internal fun Modifier.marqueeEdges(fade: Dp) = graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }.drawWithContent {
    drawContent()
    val edge = fade.toPx() / size.width
    drawRect(
        Brush.horizontalGradient(
            0f to Color.Transparent,
            edge to Color.Black,
            1f - edge to Color.Black,
            1f to Color.Transparent
        ),
        blendMode = BlendMode.DstIn
    )
}

internal val CardArtShape = PictureShape

/** A resting card's title: a step under white, so the focused one (white) stands out. */
internal val CardTitle = DarkLook.second
internal val AccentMark = DarkLook.amber

private const val ABOUT_SECTION = "about"
private const val ABOUT_KEY = "about:about"

/** How much of [CatalogBackground] covers a Detail backdrop: none with the header in place, most once it has scrolled off. */
internal fun detailBackdropShade(list: LazyListState, backdropHeight: Float): Float {
    val scrolled = if (list.firstVisibleItemIndex > 0) 1f else list.firstVisibleItemScrollOffset / (backdropHeight * .5f)
    return app.pictureshow.ui.Shade.titleUnderRows * scrolled.coerceIn(0f, 1f)
}

@Composable
internal fun CatalogArtwork(
    item: MediaItem,
    account: Account,
    wide: Boolean,
    modifier: Modifier = Modifier,
    alignment: Alignment = Alignment.Center,
    showPlaceholder: Boolean = true,
    placeholderName: Boolean = true,
    artworkUrl: String? = null
) {
    BoxWithConstraints(modifier.clearAndSetSemantics {}, contentAlignment = Alignment.Center) {
        val pixels = with(LocalDensity.current) { maxWidth.roundToPx() }
        // Outside art never falls back to the server: an empty override means none (a Seerr title without a poster).
        val url = if (artworkUrl != null) artworkUrl.takeIf(String::isNotBlank) else imageUrl(account.server, item, pixels, wide = wide)
        // A picture this device has at hand is there in the card's first frame, with no placeholder and no fade.
        val ready = rememberPictureInMemory(url)
        var loaded by remember(url) { mutableStateOf(ready != null) }
        // HOME-23: the tile's own BlurHash (or a tint) while the art loads, never flat grey.
        val ref = if (artworkUrl == null && url != null) cardImage(item, wide) else null
        val blurred = ref != null && blurHashFor(item, ref) != null
        // Fades in over its placeholder on the composition clock (Coil's own crossfade runs on wall time).
        val shown by androidx.compose.animation.core.animateFloatAsState(
            if (loaded || !showPlaceholder) 1f else 0f,
            androidx.compose.animation.core.tween(if (showPlaceholder) 200 else 0),
            label = "artwork"
        )
        val isLabelTile = item.type in PURE_LABEL_TILE_TYPES
        // BROWSE-09 and CAT-20: a playlist shows its first entries' art (Plex's 2x2) and a library its newest title's, from
        // the viewer's own read, over the neutral surface while they load.
        val collage = if (artworkUrl == null && showPlaceholder && app.pictureshow.ui.hasCollage(item)) {
            rememberCollage(item, account)
        } else {
            emptyList()
        }
        // The placeholder stays under the art until the fade has finished: removing it as the load lands showed the card's
        // own grey for the length of the fade (BlurHash, grey, art on the rc42 projector, leg 190).
        if (showPlaceholder && (shown < 1f || isLabelTile)) ArtPlaceholder(item, ref, Modifier.matchParentSize())
        if (collage.isNotEmpty()) app.pictureshow.ui.CollageArt(collage, account, pixels, Modifier.matchParentSize())
        if (!loaded && showPlaceholder && placeholderName && !blurred && !isLabelTile && collage.isEmpty()) {
            // View 06 / CAT-02a: missing or loading art shows a plain icon placeholder, never the name repeated.
            val iconSize = (maxWidth * 0.34f).coerceIn(24.dp, 52.dp)
            Icon(
                placeholderIcon(item),
                contentDescription = null,
                tint = DarkLook.quiet,
                modifier = Modifier.size(iconSize).testTag("card:placeholder-icon")
            )
        }
        if (ready != null) {
            Image(
                ready,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                alignment = alignment,
                modifier = Modifier.fillMaxSize()
            )
        } else if (url != null) {
            AsyncImage(
                model = url,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                alignment = alignment,
                // Paint alpha, not a layer: no offscreen buffer per arriving tile.
                alpha = shown,
                modifier = Modifier.fillMaxSize(),
                onSuccess = { loaded = true },
                onError = { loaded = false }
            )
        }
        if (isLabelTile && showPlaceholder && placeholderName) {
            if (loaded) {
                Box(Modifier.matchParentSize().alpha(0.62f).background(placeholderTint(item.id)))
                Box(Modifier.matchParentSize().background(DarkLook.page.copy(alpha = .30f)))
            }
            val narrow = maxWidth < 100.dp
            Text(
                item.name,
                modifier = Modifier.padding(if (narrow) 4.dp else 14.dp),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                color = DarkLook.text,
                style = (if (narrow) MaterialTheme.typography.labelMedium else MaterialTheme.typography.titleLarge).copy(
                    shadow = Shadow(Color.Black.copy(alpha = 0.75f), Offset(0f, 1.5f), blurRadius = 8f)
                )
            )
        }
    }
}

private val PURE_LABEL_TILE_TYPES = setOf("Genre", "MusicGenre", "Studio")

private fun placeholderIcon(item: MediaItem): androidx.compose.ui.graphics.vector.ImageVector {
    app.pictureshow.core.catalogPlaceholderKind(item)?.let { kind ->
        return app.pictureshow.ui.catalogTypeGlyph(kind)
    }
    return when (item.type) {
        // A chapter with no still of its own is a frame of the film, never a folder (CAT-33).
        "Movie", "Video", "MusicVideo", "Trailer", "Chapter" -> app.pictureshow.ui.CatalogGlyphs.Movies
        "Series", "Season", "Episode" -> app.pictureshow.ui.CatalogGlyphs.Shows
        "MusicAlbum", "MusicArtist", "Audio" -> app.pictureshow.ui.CatalogGlyphs.Music
        "Person" -> tvIcon("person")
        "Photo" -> app.pictureshow.ui.CatalogGlyphs.Photos
        else -> app.pictureshow.ui.CatalogGlyphs.Folder
    }
}

@Composable
private fun CatalogHeading(
    title: String,
    modifier: Modifier = Modifier,
    large: Boolean = true,
    maxLines: Int = Int.MAX_VALUE,
    onTextLayout: (TextLayoutResult) -> Unit = {}
) {
    Text(
        title,
        style = if (large) MaterialTheme.typography.headlineLarge else MaterialTheme.typography.headlineSmall,
        maxLines = maxLines,
        overflow = TextOverflow.Ellipsis,
        onTextLayout = onTextLayout,
        modifier = modifier.semantics { heading() }
    )
}

/** After the last card when the next page failed. It stays through a retry, so Retry never loses focus to the loading. */
@Composable
private fun GridPageFailure(message: String?, onRetry: () -> Unit, modifier: Modifier = Modifier) {
    Column(
        Modifier.padding(top = 8.dp).accessibilityGroup(),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Text(
            message ?: tr("Loading…"),
            color = if (message != null) DarkLook.error else CatalogMuted,
            modifier = Modifier.testTag("grid:page-failure").semantics { liveRegion = LiveRegionMode.Polite }
        )
        Button(onClick = onRetry, modifier = modifier) { Text(tr("Retry")) }
    }
}

@Composable
private fun CatalogError(
    message: String?,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
    announceMessage: Boolean = true,
    onWatchDownloads: (() -> Unit)? = null,
    secondary: Modifier = Modifier,
    retryLabel: String = tr("Retry"),
    container: Modifier = Modifier
) {
    if (message != null) {
        Column(modifier = container.accessibilityGroup(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(message, color = DarkLook.error, modifier = Modifier.catalogFocusTarget(announceMessage))
            // One Retry whether or not downloads are offered, so the offer arriving doesn't take it from under the remote.
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                if (onWatchDownloads != null) {
                    // The focused action takes Home's error focus target, so everything that lands on Retry lands here.
                    Button(onClick = onWatchDownloads, modifier = modifier.testTag("home:watch-downloads")) { Text(tr("Watch downloads")) }
                }
                Button(
                    onClick = onRetry,
                    modifier = (if (onWatchDownloads != null) secondary else modifier).testTag("home:retry")
                ) { Text(retryLabel) }
            }
        }
    }
}

/** Tries of up to a second and a half each at putting the remote on Home's first card. */
private const val ARRIVAL_TRIES = 20

/** The last error Home showed, for the time its next try takes. Plain fields: writing them never draws Home again. */
private class HeldHomeError {
    var text: String? = null
    var onWatchDownloads: (() -> Unit)? = null
}

/** Takes no height and paints nothing, but stays attached, so the remote can leave it for a card. */
private fun Modifier.collapsed(collapsed: Boolean) = if (!collapsed) {
    this
} else {
    layout { measurable, constraints ->
        val placeable = measurable.measure(constraints)
        layout(placeable.width, 0) { placeable.placeRelativeWithLayer(0, 0) { alpha = 0f } }
    }
}
