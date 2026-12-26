/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package app.pictureshow

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.coerceAtLeast
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import app.pictureshow.core.Account
import app.pictureshow.core.DetailMediaFacts
import app.pictureshow.core.HomeNotice
import app.pictureshow.core.HomeNoticeKind
import app.pictureshow.core.HomeRow
import app.pictureshow.core.MediaItem
import app.pictureshow.core.MediaPerson
import app.pictureshow.core.constraintKeys
import app.pictureshow.core.counted
import app.pictureshow.core.detailReadBandText
import app.pictureshow.core.detailRetryDescription
import app.pictureshow.core.heroFacts
import app.pictureshow.core.homeNotice
import app.pictureshow.core.homeRowDestination
import app.pictureshow.core.isMissing
import app.pictureshow.core.jumpLetter
import app.pictureshow.core.missingItemLabel
import app.pictureshow.core.runtimeLabel
import app.pictureshow.core.sentences
import app.pictureshow.core.showDetailEmptyState
import app.pictureshow.core.sortDirectionLabel
import app.pictureshow.core.tr
import app.pictureshow.core.trn
import app.pictureshow.ui.LocalLook
import app.pictureshow.ui.TouchLook
import app.pictureshow.ui.WideLook
import app.pictureshow.ui.look.AssistChip
import app.pictureshow.ui.look.FilterChip
import app.pictureshow.ui.look.InputChip
import app.pictureshow.ui.look.LinearProgressIndicator
import app.pictureshow.ui.look.OutlinedButton
import app.pictureshow.ui.look.TopAppBar
import app.pictureshow.ui.titleStyle
import kotlin.math.ceil
import kotlinx.coroutines.launch

/** TOUCH-06 and CAT-04: the same three sorts as TV, with touch's word for the first. */
internal val TOUCH_LIBRARY_SORTS: List<Pair<String, String>>
    get() = listOf("SortName" to tr("Title"), "DateCreated" to tr("Date added"), "PremiereDate" to tr("Release date"))

/** What a library tab's titles are called beside how many there are. */
internal enum class TouchTitleNoun {
    Movies,
    Shows,
    Collections;

    fun count(total: Int): String = when (this) {
        Movies -> trn(total, "{n} movie", "{n} movies", "n" to counted(total))
        Shows -> trn(total, "{n} show", "{n} shows", "n" to counted(total))
        Collections -> trn(total, "{n} collection", "{n} collections", "n" to counted(total))
    }
}

@Composable
internal fun TouchCatalogHome(
    state: CatalogHomeState,
    account: Account,
    onOpen: (MediaItem) -> Unit,
    onRetry: () -> Unit,
    onResume: () -> Unit = {},
    librariesOnly: Boolean = false,
    onLiveTv: () -> Unit = {},
    onCustomize: (() -> Unit)? = null,
    onWatchDownloads: (() -> Unit)? = null,
    onRefresh: () -> Unit = onRetry,
    onLibraries: (() -> Unit)? = null,
    serverLabel: String? = account.server.name,
    onSwitchUser: (() -> Unit)? = null,
    onSignOut: (() -> Unit)? = null,
    onHeaderSettings: (() -> Unit)? = null,
    /** The one device button: other places to play on and control, and watching together. */
    onDevices: (() -> Unit)? = null,
    devicesActive: Boolean = false,
    /** HOME-24: false when the server has nothing to tune, or this viewer has no Live TV access. */
    liveTv: Boolean = true,
    /** OFF-15: the viewer's downloads, a card of their own on Libraries. */
    downloads: DownloadsCard? = null,
    onDownloads: () -> Unit = {},
    /** Plays the title at the top of Home from where it stopped; null leaves the page without one. */
    onPlay: ((MediaItem) -> Unit)? = null
) {
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { onResume() }
    HomeRefreshOnWindowFocus(onResume)
    // HOME-09: a network arriving, leaving or being swapped may change whether the server answers; read again.
    TouchNetworkChanges(onRetry)
    val shortWindow = isShortTouchWindow()
    val rows = state.rows.filter { it.items.isNotEmpty() && (!librariesOnly || it.library) }
    if (librariesOnly) {
        PullToRefreshBox(state.refreshing, onRefresh, Modifier.fillMaxSize()) {
            TouchLibrariesGrid(
                state,
                state.libraries,
                account,
                onOpen,
                onRetry,
                onLiveTv.takeIf {
                    liveTv
                },
                onWatchDownloads,
                onHeaderSettings,
                downloads,
                onDownloads
            )
        }
        return
    }
    val hero = if (shortWindow || onPlay == null) null else touchHomeHero(rows)
    // The title at the top is the first of Continue watching: its row goes on from the next one.
    val shelves = rows.mapNotNull { row ->
        if (hero == null ||
            !row.isWatching()
        ) {
            row
        } else {
            row.copy(items = row.items.filter { it.id != hero.id }).takeIf { it.items.isNotEmpty() }
        }
    }
    val notice = homeNotice(
        state.unreachable,
        state.error,
        rows.isNotEmpty(),
        onWatchDownloads != null,
        account.server.name,
        rememberServerReach(state.unreachable, account.server),
        thisDevice(touch = true)
    )
    PullToRefreshBox(state.refreshing, onRefresh, Modifier.fillMaxSize()) {
        val list = rememberLazyListState()
        val rail = isRailTouchWindow()
        val edge = touchMargin()
        val pageTop = 12.dp
        // Before the first rows come the hero's place is kept, so they arrive where they will stay.
        val heroShown = hero != null || (state.loading && rows.isEmpty() && !shortWindow && onPlay != null)
        if (heroShown) {
            TouchHeroArt(hero, account, list, TOUCH_HOME_HERO, loading = hero == null, Modifier.testTag("touch:home:backdrop"))
            TouchHeroStrip(list, TOUCH_HOME_HERO / 2)
        }
        val corner: @Composable RowScope.() -> Unit = {
            if (onDevices != null) {
                IconButton(onClick = onDevices, modifier = Modifier.testTag("touch:devices")) {
                    Icon(
                        touchActionIcon("cast"),
                        contentDescription = if (devicesActive) tr("Devices, connected") else tr("Devices"),
                        tint = if (devicesActive) MaterialTheme.colorScheme.tertiary else LocalContentColor.current
                    )
                }
            }
            if (onSwitchUser != null && onSignOut != null) {
                TouchAccountMenu(
                    account.user.name,
                    serverLabel,
                    state.busy,
                    onSwitchUser,
                    onSignOut,
                    onCustomize,
                    app.pictureshow.core.canOpenHomeEditor(state.preferencesReady)
                )
            }
        }
        LazyColumn(
            state = list,
            modifier = Modifier.fillMaxSize().testTag("touch:home"),
            contentPadding = PaddingValues(top = pageTop, bottom = if (shortWindow) 12.dp else 20.dp),
            verticalArrangement = Arrangement.spacedBy(if (shortWindow) 16.dp else TouchLook.rowToRow)
        ) {
            item(key = "heading") {
                Column(Modifier.padding(horizontal = edge), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    if (heroShown) {
                        TouchHomeHero(
                            hero,
                            account,
                            touchHeroLogoLine(TOUCH_HOME_LOGO + 12.dp, false, pageTop),
                            rail,
                            corner,
                            inWatching = rows.any { row -> row.isWatching() && row.items.any { it.id == hero?.id } },
                            plays = hero?.let { touchHomeHeroPlays(it, rows) },
                            onOpen = onOpen
                        ) {
                            onPlay?.invoke(it)
                        }
                    } else {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Spacer(Modifier.weight(1f))
                            corner()
                        }
                    }
                    if (state.loading && !heroShown) {
                        TouchCatalogLoading(tr("Loading your library…"), Arriving.Shelves.takeIf { rows.isEmpty() })
                    }
                    TouchHomeNotice(notice, onWatchDownloads, onRetry, state.error, onHeaderSettings)
                    if (!state.loading && rows.isEmpty() && state.error == null) {
                        EmptyPage(tvIcon("libraries"), tr("There is nothing in your library yet."), tv = false) {
                            TextButton(onClick = onRetry, modifier = Modifier.heightIn(min = 48.dp)) { Text(tr("Refresh")) }
                        }
                    }
                }
            }
            items(shelves, key = HomeRow::key) { row ->
                // HOME-10: a heading that leads somewhere is a link with a chevron; the others are plain headings.
                val onTitle = when (val destination = homeRowDestination(row.key)) {
                    null -> null
                    "libraries" -> onLibraries
                    else -> state.libraries.firstOrNull { "library:${it.id}" == destination }?.let { library -> { onOpen(library) } }
                }
                TouchCatalogShelf(
                    row.title,
                    row.items,
                    account,
                    row.wide || row.library,
                    !row.library,
                    onTitle,
                    subtitle = { item -> homeRowSubtitle(row, item) },
                    fromStartOnNewFirst = row.key == "watching" || row.key == "resume",
                    watching = row.key == "watching" || row.key == "resume",
                    onOpen = onOpen
                )
            }
        }
    }
}

private fun HomeRow.isWatching() = key == "watching" || key == "resume"

/** What Home opens on: the title last watched, or the newest film when nothing is under way, or the first thing there is. */
internal fun touchHomeHero(rows: List<HomeRow>): MediaItem? = rows.firstOrNull { it.isWatching() }?.items?.firstOrNull()
    // The rows of what is new are newest first.
    ?: rows.filter { !it.library }.flatMap(HomeRow::items).let { items ->
        items.firstOrNull { it.type == "Movie" } ?: items.firstOrNull { it.type in PLAY_CHOICE_TYPES || it.type == "Series" }
    }

/** What the button under [hero] plays: the title, or a show's next episode where Home has it; null when it only opens the show. */
internal fun touchHomeHeroPlays(hero: MediaItem, rows: List<HomeRow>): MediaItem? = if (hero.type in PLAY_CHOICE_TYPES) {
    hero
} else {
    rows.firstOrNull { it.key == "nextup" }?.items?.firstOrNull { it.seriesId == hero.id && it.type == "Episode" }
}

private val TOUCH_HOME_HERO = 480.dp
private val TOUCH_HOME_LOGO = 372.dp

/**
 * The top of Home on a phone and a tablet: the title to go on with over its own picture, with one button. The logo and the
 * facts open its page, and holding them opens its menu, as on the card this stands in for (HOME-02a).
 */
@Composable
private fun TouchHomeHero(
    item: MediaItem?,
    account: Account,
    logoLine: Dp,
    rail: Boolean,
    corner: @Composable RowScope.() -> Unit,
    /** The title stands in Continue watching, begun or not, and its menu can take it out. */
    inWatching: Boolean,
    plays: MediaItem?,
    onOpen: (MediaItem) -> Unit,
    onPlay: (MediaItem) -> Unit
) {
    // The logo's line, the facts and the button under it, and what is left of the picture; large text makes it taller.
    Column(Modifier.fillMaxWidth().heightIn(min = logoLine + 92.dp)) {
        val open = if (item == null) {
            Modifier
        } else {
            Modifier.combinedClickable(
                interactionSource = null,
                indication = null,
                onClickLabel = tr("Open"),
                onLongClickLabel = tr("Options"),
                role = Role.Button,
                onLongClick = LocalCardMenus.current?.hold(item, inWatching)
            ) { onOpen(item) }
        }
        Box(Modifier.fillMaxWidth().heightIn(min = logoLine)) {
            // The account's circle stands on the margin; its target reaches past it.
            Row(Modifier.align(Alignment.TopEnd).offset(x = 7.dp), verticalAlignment = Alignment.CenterVertically) { corner() }
            if (item != null) {
                val name = if (item.type == "Episode") item.seriesName ?: item.name else item.name
                val logo = shownLogo(item)
                Box(Modifier.align(Alignment.BottomStart).padding(top = 56.dp).then(open).testTag("touch:home:hero")) {
                    if (logo != null) {
                        TouchHeroLogo(logo, account, name, heading = true, if (rail) WideLook.logo else TouchLook.logo)
                    } else {
                        Text(
                            name,
                            style = titleStyle(),
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.semantics {
                                heading()
                            }
                        )
                    }
                }
            }
        }
        if (item != null) {
            val left = app.pictureshow.core.detailPillTimeLeft(item)
            val facts = if (item.type == "Episode") {
                listOfNotNull(app.pictureshow.core.episodeCode(item), app.pictureshow.core.episodeTitle(item), left)
            } else {
                listOfNotNull(
                    item.productionYear?.toString(),
                    left ?: runtimeLabel(item.runTimeTicks).takeIf(String::isNotBlank),
                    item.officialRating,
                    item.communityRating?.let(::communityRatingLabel)
                )
            }
            Text(
                touchFactsLine(facts),
                Modifier.padding(top = 12.dp).then(open),
                style = MaterialTheme.typography.bodyMedium,
                maxLines = if (LocalDensity.current.fontScale > 1.3f) 2 else 1,
                overflow = TextOverflow.Ellipsis
            )
            Button(
                onClick = { if (plays != null) onPlay(plays) else onOpen(item) },
                modifier = (if (rail) Modifier.widthIn(min = 200.dp) else Modifier.fillMaxWidth()).padding(top = 12.dp)
                    .heightIn(min = TouchLook.buttonHeight).testTag("touch:home:play")
            ) {
                if (plays != null) {
                    Icon(touchActionIcon("play"), contentDescription = null, modifier = Modifier.size(TouchLook.buttonIcon))
                    Spacer(Modifier.width(TouchLook.buttonIconGap))
                }
                Text(
                    when {
                        plays == null -> tr("Open")
                        app.pictureshow.core.detailPillTimeLeft(plays) != null -> tr("Resume")
                        else -> tr("Play")
                    }
                )
            }
        }
    }
}

/** The tab's one job: every library in view, with no sideways scrolling to find the last one. */
@Composable
private fun TouchLibrariesGrid(
    state: CatalogHomeState,
    libraries: List<MediaItem>,
    account: Account,
    onOpen: (MediaItem) -> Unit,
    onRetry: () -> Unit,
    onLiveTv: (() -> Unit)?,
    onWatchDownloads: (() -> Unit)?,
    onHeaderSettings: (() -> Unit)?,
    downloads: DownloadsCard?,
    onDownloads: () -> Unit
) {
    val shortWindow = isShortTouchWindow()
    val narrowPhone = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.width.toDp() < 360.dp }
    val notice = homeNotice(
        state.unreachable,
        state.error,
        libraries.isNotEmpty(),
        onWatchDownloads != null,
        account.server.name,
        rememberServerReach(state.unreachable, account.server),
        thisDevice(touch = true)
    )
    val tablet = isRailTouchWindow() && !shortWindow
    val phoneCard = if (narrowPhone) 128.dp else 148.dp
    LazyVerticalGrid(
        // Two across on every phone, down to the 320 dp ones, so Movies isn't a screen down. A tablet has room for big cards.
        columns = if (tablet) TwoOrMoreAcross(cardMinimum(240.dp)) else GridCells.Adaptive(cardMinimum(phoneCard)),
        state = rememberLazyGridState(),
        modifier = Modifier.fillMaxSize().testTag("touch:home"),
        contentPadding = PaddingValues(horizontal = touchMargin(), vertical = if (shortWindow) 12.dp else 20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item(key = "heading", span = { GridItemSpan(maxLineSpan) }) {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                TouchCatalogHeading(tr("Libraries"))
                if (state.loading) {
                    val cell = cardMinimum(if (tablet) 240.dp else phoneCard)
                    TouchCatalogLoading(tr("Loading your library…"), Arriving.Wide.takeIf { libraries.isEmpty() }, cell)
                }
                TouchHomeNotice(notice, onWatchDownloads, onRetry, state.error, onHeaderSettings)
                if (!state.loading && libraries.isEmpty() && state.error == null) {
                    EmptyPage(tvIcon("libraries"), tr("No libraries are available for this account."), tv = false) {
                        TextButton(onClick = onRetry, modifier = Modifier.heightIn(min = 48.dp)) { Text(tr("Refresh")) }
                    }
                }
            }
        }
        if (onLiveTv != null) {
            item(key = "destination:live-tv") {
                TouchCatalogCard(
                    MediaItem("destination:live-tv", tr("Live TV"), type = "CollectionFolder", collectionType = "livetv"),
                    account,
                    true,
                    onLiveTv,
                    Modifier.fillMaxWidth(),
                    reserveLines = false
                )
            }
        }
        items(liveOrdinaryLibraries(libraries), key = MediaItem::id) { library ->
            TouchCatalogCard(library, account, true, { onOpen(library) }, Modifier.fillMaxWidth(), reserveLines = false)
        }
        if (downloads != null) {
            item(key = "destination:downloads") { TouchDownloadsCard(downloads, account, onDownloads) }
        }
    }
}

/** [GridCells.Adaptive], but never a single column of huge cards on a small tablet. */
private data class TwoOrMoreAcross(val minimum: Dp) : GridCells {
    override fun Density.calculateCrossAxisCellSizes(availableSize: Int, spacing: Int): List<Int> {
        val count = maxOf(2, (availableSize + spacing) / (minimum.roundToPx() + spacing))
        val room = availableSize - spacing * (count - 1)
        return List(count) { room / count + if (it < room % count) 1 else 0 }
    }
}

/** Large type gets wider cards, one across on a phone, so a name like Collections isn't broken in the middle. */
@Composable
internal fun cardMinimum(usual: Dp): Dp = if (LocalDensity.current.fontScale > 1.3f) usual * 1.6f else usual

/** Preserve the existing catalog call surface for screens and regression harnesses. */
@Composable
internal fun TouchCatalogGrid(
    state: CatalogGridState,
    onOpen: (MediaItem) -> Unit,
    onNearEnd: (Int) -> Unit,
    onSort: (String, Boolean) -> Unit,
    onRetry: () -> Unit,
    onBack: () -> Unit
) {
    TouchMediaGrid(state, onOpen, onNearEnd, onRetry, onBack, onSort = onSort)
}

@Composable
internal fun TouchCatalogGrid(
    state: CatalogGridState,
    onOpen: (MediaItem) -> Unit,
    onNearEnd: (Int) -> Unit,
    onSort: (String, Boolean) -> Unit,
    onRetry: () -> Unit,
    onFilters: () -> Unit,
    onDisplay: (LibraryView) -> Unit,
    onClearFilters: (() -> Unit)? = null,
    onRemoveFilter: ((String) -> Unit)? = null,
    onJump: ((String) -> Unit)? = null,
    onJumpDone: () -> Unit = {},
    onShuffle: (() -> Unit)? = null,
    noun: TouchTitleNoun? = null,
    onBack: () -> Unit
) {
    TouchMediaGrid(
        state, onOpen, onNearEnd, onRetry, onBack, onSort = onSort, onFilters = onFilters, onDisplay = onDisplay,
        onClearFilters = onClearFilters, onRemoveFilter = onRemoveFilter, onJump = onJump, onJumpDone = onJumpDone,
        onShuffle = onShuffle,
        noun = noun
    )
}

@Composable
private fun TouchMediaGrid(
    state: CatalogGridState,
    onOpen: (MediaItem) -> Unit,
    onNearEnd: (Int) -> Unit,
    onRetry: () -> Unit,
    onBack: () -> Unit,
    onSort: ((String, Boolean) -> Unit)? = null,
    onFilters: (() -> Unit)? = null,
    onDisplay: ((LibraryView) -> Unit)? = null,
    onClearFilters: (() -> Unit)? = null,
    onRemoveFilter: ((String) -> Unit)? = null,
    onJump: ((String) -> Unit)? = null,
    onJumpDone: () -> Unit = {},
    onShuffle: (() -> Unit)? = null,
    /** What the titles are called, inside a page that has its own title and back button. */
    noun: TouchTitleNoun? = null
) {
    val shortWindow = isShortTouchWindow()
    val grid = rememberLazyGridState()
    val scope = rememberCoroutineScope()
    // The rail's room is there from the first page, so its letters arriving move nothing.
    val railRoom = onJump != null && state.sortBy == "SortName" && state.total >= app.pictureshow.core.LETTER_RAIL_MIN_TITLES
    val railLetters = remember(state.railIds, state.railNames, state.sortBy) { state.railLetters }
    var awaitedLetter by remember { mutableStateOf<String?>(null) }
    val currentNearEnd by androidx.compose.runtime.rememberUpdatedState(onNearEnd)
    val windowWidth = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.width.toDp() }
    val wide = shortWindow || state.wide
    val cellMinimum = touchGridCellMinimum(windowWidth, wide) * state.size.scale
    BoxWithConstraints(Modifier.fillMaxSize()) {
        // One artwork height per grid: columns round to different pixels, and an aspect ratio would inherit that wobble.
        val railWidth = if (railRoom) TOUCH_LETTER_RAIL_WIDTH - 12.dp else 0.dp
        val side = touchMargin()
        val artHeight = touchGridArtHeight(maxWidth - railWidth, cellMinimum, if (wide) 9f / 16f else 3f / 2f, side)
        Column(Modifier.fillMaxSize()) {
            if (noun == null) {
                TopAppBar(modifier = Modifier.testTag("touch:library-appbar"), title = {
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        TouchCatalogHeading(state.parent.name, Modifier.weight(1f, fill = false).alignByBaseline())
                        TouchCount(state, Modifier.alignByBaseline())
                    }
                }, navigationIcon = {
                    IconButton(onClick = onBack, modifier = Modifier.testTag("touch:back")) { Icon(touchActionIcon("back"), tr("Back")) }
                }, actions = {
                    if (onShuffle != null) TouchShuffle(state.items.isNotEmpty(), onShuffle)
                })
            }
            Box(Modifier.weight(1f)) {
                LazyVerticalGrid(
                    columns = if (state.list) GridCells.Fixed(1) else GridCells.Adaptive(cellMinimum),
                    state = grid,
                    modifier = Modifier.fillMaxSize().testTag("touch:grid"),
                    contentPadding = PaddingValues(
                        start = side,
                        end = side + railWidth,
                        top = if (shortWindow) 8.dp else 12.dp,
                        bottom = if (shortWindow) 12.dp else 20.dp
                    ),
                    verticalArrangement = Arrangement.spacedBy(if (shortWindow) 12.dp else 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    item(key = "header", span = { GridItemSpan(maxLineSpan) }) {
                        Column(verticalArrangement = Arrangement.spacedBy(if (shortWindow) 8.dp else 12.dp)) {
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                                itemVerticalAlignment = Alignment.CenterVertically
                            ) {
                                if (onSort != null) TouchCatalogSort(state, onSort)
                                if (onFilters != null) {
                                    FilterChip(
                                        selected = state.filters.active,
                                        onClick = onFilters,
                                        modifier = Modifier.heightIn(min = 48.dp).testTag("touch:filters"),
                                        label = { Text(filterChipLabel(state.filters)) },
                                        leadingIcon = { Icon(touchActionIcon("filter"), null, Modifier.size(18.dp)) }
                                    )
                                }
                                if (onDisplay != null) TouchLibraryViewMenu(state.view, onDisplay)
                                if (noun != null) TouchCount(state, noun = noun)
                            }
                            if (onRemoveFilter != null && state.filters.active) {
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    state.filters.constraintKeys().forEach { key ->
                                        InputChip(
                                            selected = true,
                                            onClick = { onRemoveFilter(key) },
                                            label = { Text(filterConstraintLabel(state.filters, key)) },
                                            trailingIcon = {
                                                Icon(
                                                    touchActionIcon("close"),
                                                    tr("Remove {filter}", "filter" to filterConstraintLabel(state.filters, key)),
                                                    Modifier.size(16.dp)
                                                )
                                            }
                                        )
                                    }
                                }
                            }
                            state.preferenceStatus?.let { Text(it) }
                            TouchCatalogError(state.error ?: state.refreshError, onRetry)
                            if (state.loading && state.items.isEmpty()) {
                                val coming = if (wide) Arriving.Wide else Arriving.Posters
                                TouchCatalogLoading(tr("Loading titles…"), if (state.list) Arriving.Rows else coming, cellMinimum)
                            }
                            if (!state.loading && state.items.isEmpty() && state.error == null) {
                                val clear = onClearFilters?.takeIf { state.filters.active }
                                EmptyPage(tvIcon(emptyGridIcon(state.parent)), emptyGridLabel(state.parent, state.filters), tv = false) {
                                    if (clear != null) {
                                        Button(onClick = clear, modifier = Modifier.testTag("touch:clear-filters")) {
                                            Text(tr("Clear filters"))
                                        }
                                    }
                                }
                            }
                        }
                    }
                    itemsIndexed(state.items, key = { _, item -> item.id }) { _, item ->
                        if (state.list) {
                            TouchCatalogListRow(item, state.account, { onOpen(item) })
                        } else {
                            TouchCatalogCard(item, state.account, wide, {
                                onOpen(item)
                            }, Modifier.fillMaxWidth(), artHeight = artHeight)
                        }
                    }
                    if (state.loading && state.items.isNotEmpty()) {
                        item(key = "progress", span = { GridItemSpan(maxLineSpan) }) { TouchCatalogLoading(tr("Loading more titles…")) }
                    }
                }
                if (railRoom && railLetters.isNotEmpty() && onJump != null) {
                    val filed = remember(state.railIds, state.railNames) {
                        state.railIds.zip(state.railNames.map(::jumpLetter)).toMap()
                    }
                    val items by rememberUpdatedState(state.items)
                    val current by remember(filed) {
                        derivedStateOf { items.getOrNull((grid.firstVisibleItemIndex - 1).coerceAtLeast(0))?.let { filed[it.id] } }
                    }
                    TouchLetterRail(
                        railLetters,
                        current,
                        awaitedLetter,
                        onLetter = { letter, settled ->
                            val target = state.railIds.getOrNull(app.pictureshow.core.letterJump(state.railNames, letter).index)
                            val loaded = state.items.indexOfFirst { it.id == target }
                            // The header is the grid's first entry.
                            if (loaded >= 0) scope.launch { grid.scrollToItem(loaded + 1) }
                            if (settled) {
                                awaitedLetter = letter.takeIf { loaded < 0 }
                                onJump(letter)
                            }
                        },
                        modifier = Modifier.align(Alignment.CenterEnd).padding(vertical = 12.dp)
                    )
                }
            }
        }
    }
    // A letter whose titles had to be loaded first. A viewer who scrolls meanwhile has moved on, and keeps their place.
    LaunchedEffect(state.jumpTarget) {
        val target = state.jumpTarget ?: return@LaunchedEffect
        val index = state.items.indexOfFirst { it.id == target }
        if (awaitedLetter != null && index >= 0) grid.scrollToItem(index + 1)
        awaitedLetter = null
        onJumpDone()
    }
    LaunchedEffect(grid) {
        grid.interactionSource.interactions.collect { if (it is DragInteraction.Start) awaitedLetter = null }
    }
    LaunchedEffect(awaitedLetter, state.loading) {
        if (awaitedLetter != null && !state.loading) {
            kotlinx.coroutines.delay(1_500)
            awaitedLetter = null
        }
    }
    LaunchedEffect(grid, state.items.size) {
        snapshotFlow { grid.layoutInfo.visibleItemsInfo.lastOrNull()?.index }.collect { index ->
            if (index != null && state.items.isNotEmpty()) currentNearEnd((index - 1).coerceAtLeast(0))
        }
    }
}

/**
 * A poster's least width in a library grid. Three across on a phone from 360 dp, as the official Jellyfin and Plex phone
 * apps show them, and two on the narrowest (320 dp, with the letter rail); a tablet's cells stay larger; a landscape
 * phone (short window) shows wide art.
 */
internal fun touchGridCellMinimum(windowWidth: Dp, wide: Boolean): Dp = when {
    wide -> 160.dp
    windowWidth < TOUCH_SHELF_ADAPTIVE -> 92.dp
    else -> 120.dp
}

/** How many titles there are, or how many match what's filtered. */
@Composable
private fun TouchCount(state: CatalogGridState, modifier: Modifier = Modifier, noun: TouchTitleNoun? = null) {
    if (state.total <= 0) return
    val count = counted(state.total)
    val named = noun?.count(state.total)
    val spoken = named ?: itemCountLabel(state.total, state.parent, count)
    Text(
        named ?: count,
        modifier.testTag("touch:count").semantics { contentDescription = spoken },
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = 1,
        softWrap = false
    )
}

/** The same cell count GridCells.Adaptive arrives at, between the grid's margins ([side]) and under its 12 dp gaps. */
internal fun touchGridArtHeight(gridWidth: Dp, cellMinimum: Dp, heightPerWidth: Float, side: Dp = 20.dp): Dp {
    val content = gridWidth - side * 2
    val columns = ((content + 12.dp) / (cellMinimum + 12.dp)).toInt().coerceAtLeast(1)
    val cell = (content - 12.dp * (columns - 1)) / columns
    return ceil((cell * heightPerWidth).value).dp
}

@Composable
private fun TouchCatalogSort(state: CatalogGridState, onSort: (String, Boolean) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    val options = TOUCH_LIBRARY_SORTS
    val label = options.firstOrNull { it.first == state.sortBy }?.second ?: tr("Title")
    // Sort and its direction are equal in rank, so they match; the menu shows its current choice to everyone.
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        Box {
            AssistChip(
                onClick = { expanded = true },
                modifier = Modifier.heightIn(min = 48.dp).testTag("touch:sort")
                    .touchMenuButton(expanded, tr("Show sort options"), sortDirectionLabel(state.descending)) { expanded = true },
                label = {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(label)
                        // Said only when it isn't the way this order usually runs.
                        if (state.descending != app.pictureshow.core.defaultSortDescending(state.sortBy)) {
                            Icon(touchActionIcon(if (state.descending) "arrow-down" else "arrow-up"), null, Modifier.size(18.dp))
                        }
                    }
                },
                leadingIcon = { Icon(touchActionIcon("sort"), contentDescription = null, modifier = Modifier.size(18.dp)) }
            )
            DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                options.forEach { (key, title) ->
                    val current = state.sortBy == key
                    DropdownMenuItem(
                        text = { Text(title) },
                        onClick = {
                            expanded = false
                            // A new order starts the way it is meant: newest, longest or best first. The same one again changes nothing.
                            onSort(key, if (current) state.descending else app.pictureshow.core.defaultSortDescending(key))
                        },
                        trailingIcon = if (current) {
                            { Icon(touchActionIcon("check"), contentDescription = null, modifier = Modifier.size(18.dp)) }
                        } else {
                            null
                        },
                        modifier = Modifier.heightIn(min = 48.dp).semantics { stateDescription = if (current) tr("Selected") else "" }
                    )
                }
                listOf(false to tr("Ascending"), true to tr("Descending")).forEach { (descending, title) ->
                    DropdownMenuItem(
                        text = { Text(title) },
                        onClick = {
                            expanded = false
                            onSort(state.sortBy, descending)
                        },
                        trailingIcon = { if (descending == state.descending) Icon(touchActionIcon("check"), null) }
                    )
                }
            }
        }
    }
}

/** TV's playback choice, withholding a stale target until the report and every dependent read settle. */
/** The selected season and what its Play starts, once its episodes have loaded; null while loading or with nothing to play. */
internal fun touchSeasonPlay(state: CatalogDetailState): Pair<MediaItem, MediaItem>? {
    if (state.item?.type != "Series" || state.playbackPending || state.loading || state.error != null) return null
    val season = state.seasons.firstOrNull { it.id == state.selectedSeasonId } ?: return null
    val episode = app.pictureshow.core.detailPlayItem(season.copy(type = "Season"), state.nextUp, state.episodes) ?: return null
    return season to episode
}

internal fun touchDetailPlayItem(state: CatalogDetailState, heldEpisode: String? = null): MediaItem? {
    if (state.playbackPending || state.loading || state.error != null && state.item == null) return null
    app.pictureshow.core.seasonPageEpisode(state.item, state.episodes, heldEpisode, state.nextUp)?.let { return it }
    return app.pictureshow.core.detailPlayItem(state.item, state.nextUp, state.episodes)
}

@Composable
internal fun TouchCatalogDetail(
    state: CatalogDetailState,
    onOpen: (MediaItem) -> Unit,
    onSeason: (MediaItem) -> Unit,
    onPlayed: () -> Unit,
    onFavorite: () -> Unit,
    onRetry: () -> Unit,
    onPlay: (MediaItem, Boolean) -> Unit,
    onBack: () -> Unit,
    onPlayOnTv: (MediaItem) -> Unit = {},
    origin: MediaItem? = null,
    onPlayedRequest: () -> Unit = {},
    onDownload: ((MediaItem, String?, String?) -> Unit)? = null,
    download: TouchDetailDownload? = null,
    /** Trailers, Extras and More like this (CAT-30..32): they arrive after the page and never hold it. */
    discovery: List<DiscoveryRow> = emptyList(),
    onDiscovery: (DiscoveryEntry) -> Unit = {},
    /** SUB-DL: open the subtitle download dialog; null hides Find subtitles. */
    onSubtitleDownload: ((MediaItem) -> Unit)? = null,
    /** PLAY-65: what Play will open and what it could open instead; null shows no line. */
    choice: PlayChoiceState? = null,
    menu: TitleMenuState? = null,
    /** CAT-33: play from a chapter's start; null shows no chapters. */
    onPlayAt: ((MediaItem, Long) -> Unit)? = null,
    chapterFrame: (suspend (MediaItem, Long) -> androidx.compose.ui.graphics.ImageBitmap?)? = null,
    /** CAT-06b: marks the episode a Season page's Play names; null marks the season. */
    onEpisodeMark: ((MediaItem, Boolean) -> Unit)? = null
) {
    val page = rememberTouchDetailPresentation(
        state,
        origin,
        onPlayed,
        onFavorite,
        onRetry,
        onPlay,
        onPlayOnTv,
        onPlayedRequest,
        download?.local,
        download?.server ?: app.pictureshow.core.offline.OfflineServerReach.unknown,
        onEpisodeMark
    )
    // Back abandons at once, before the navigation transition has released this composition.
    val leave = {
        page.abandon()
        onBack()
    }
    BackHandler(onBack = leave)
    val item = page.header
    val endsAt = item?.let { touchDetailEndsAt(it, state.item) }
    val shortWindow = isShortTouchWindow()
    val density = LocalDensity.current
    var bandHeight by remember { mutableIntStateOf(0) }
    // The same top as a library page, so Back doesn't shift between screens.
    val pageTop = if (shortWindow) 12.dp else 20.dp
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val pageHeight = maxHeight
        val list = rememberLazyListState()
        val startDownload: () -> Unit = {
            page.marked?.let { episode -> onDownload?.invoke(episode, state.selectedSeasonId, null) } ?: item?.let {
                val season = if (it.type == "Season") it else state.seasons.firstOrNull { season -> season.id == state.selectedSeasonId }
                onDownload?.invoke(it, season?.id, season?.let { shown -> app.pictureshow.core.seasonTitle(shown) })
            }
        }
        val downloadOffered = item != null && download?.offline == null && onDownload != null && offlineOffersDownload(page.marked ?: item)
        val findSubtitles: (() -> Unit)? = onSubtitleDownload
            ?.takeIf { item != null && subtitleDownloadOffered(item.type) && !item.isMissing }
            ?.let { find -> { item?.let(find) } }
        val heroPage = item != null && item.type in TOUCH_PLAYABLE_DETAILS && !shortWindow
        val rail = isRailTouchWindow()
        val sideways = rail && maxWidth > pageHeight
        // One height whatever art there is: a card can open this page before the read that names its art, and nothing may move.
        val heroHeight = if (heroPage) touchHeroHeight(maxWidth, pageHeight) else 0.dp
        val logoLine = touchHeroLogoLine(heroHeight, sideways, pageTop)
        if (heroPage) {
            TouchHeroArt(
                item,
                state.account,
                list,
                if (sideways) pageHeight else heroHeight,
                state.loading,
                Modifier.testTag("touch:detail:hero"),
                whole = sideways
            )
            TouchHeroStrip(list, logoLine)
        }
        val edge = touchMargin()
        // Never past the middle of the picture, where its shade ends.
        val heroWords = if (sideways) minOf(TOUCH_SIDEWAYS_WORDS, maxWidth * TOUCH_SIDEWAYS_END - edge) else Dp.Unspecified
        val episodeList = rememberTouchEpisodes(state)
        val episodeColumns = if (maxWidth >= TOUCH_EPISODES_TWO_ACROSS) 2 else 1
        LazyColumn(
            state = list,
            modifier = Modifier.fillMaxSize().testTag("touch:detail"),
            // The bottom band covers the page without moving it; this keeps the page's end reachable above it.
            contentPadding = PaddingValues(top = pageTop, bottom = 16.dp + with(density) { bandHeight.toDp() }),
            verticalArrangement = Arrangement.spacedBy(24.dp)
        ) {
            item(key = "body") {
                Column(Modifier.padding(horizontal = edge), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    // A phone's actions, held either way up.
                    val phoneActions: @Composable () -> Unit = {
                        TouchDetailHeroActions(
                            page.actions,
                            startDownload.takeIf { downloadOffered },
                            !state.busy && !state.loading,
                            findSubtitles,
                            !state.loading,
                            choice,
                            menu,
                            beside = heroPage && rail,
                            castInCorner = heroPage
                        )
                    }
                    // An importer's id in place of a summary ("vid:v12044gd…") is left out, as on TV.
                    val summary: @Composable () -> Unit = {
                        app.pictureshow.core.nextCardOverview(item?.overview)?.let { text ->
                            Box(Modifier.widthIn(max = if (sideways) heroWords else 640.dp)) {
                                TouchDetailSummary(text, if (sideways) 3 else TOUCH_SUMMARY_LINES)
                            }
                        }
                    }
                    if (heroPage && item != null) {
                        val show = discovery.firstOrNull { it.key == "season" }?.entries?.firstOrNull()
                        val facts = detailFacts(item)
                        TouchDetailHeroTitle(
                            item,
                            state.account,
                            logoLine,
                            leave,
                            if (rail) WideLook.logo else TouchLook.logo,
                            heroWords,
                            show?.let { { onDiscovery(it) } },
                            facts.picture,
                            page.actions.firstOrNull { it.target == "on-tv" }
                        )
                        // A sideways tablet reads like the TV: what it is about, then the buttons.
                        if (sideways) summary()
                        phoneActions()
                        // PLAY-17: under the actions, so the line moves none of them.
                        state.finishedLine?.let { line ->
                            Text(
                                line,
                                modifier = Modifier.testTag("touch:detail:finished").semantics { liveRegion = LiveRegionMode.Polite }
                            )
                        }
                        // A download already here shows itself: state, Remove, streaming instead.
                        if (download?.offline != null) {
                            TouchDetailDownloadPanel(
                                item.name,
                                download,
                                page.streamInstead,
                                !state.busy && !state.loading,
                                startDownload
                            )
                        }
                        // A show's page is about its episodes: what the show is about stands under them.
                        if (!sideways && item.type != "Series") summary()
                        TouchDetailAdditions(page.additions)
                        return@Column
                    }
                    TouchBack(leave)
                    if (item == null && state.loading) ArrivingShapes(Arriving.Page, null, tv = false)
                    if (item != null) {
                        BoxWithConstraints {
                            val information: @Composable () -> Unit = {
                                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                    Text(
                                        app.pictureshow.core.episodeTitle(item),
                                        style = MaterialTheme.typography.headlineMedium,
                                        modifier = Modifier.semantics { heading() }
                                    )
                                    if (item.type ==
                                        "Episode"
                                    ) {
                                        Text(listOfNotNull(item.seriesName, app.pictureshow.core.episodeCode(item)).joinToString(" · "))
                                    }
                                    val facts = listOfNotNull(touchDetailFacts(item).takeIf(String::isNotBlank)) + detailFacts(item).picture
                                    if (facts.isNotEmpty()) {
                                        Text(facts.joinToString(" · "), style = MaterialTheme.typography.bodyMedium)
                                    }
                                    if (item.type in listOf("Movie", "Episode", "Video", "Series", "Season")) {
                                        phoneActions()
                                        // PLAY-17: under the grid, so the line moves none of its actions.
                                        state.finishedLine?.let { line ->
                                            Text(
                                                line,
                                                modifier = Modifier.testTag("touch:detail:finished")
                                                    .semantics { liveRegion = LiveRegionMode.Polite }
                                            )
                                        }
                                        // Under the grid, so it moves none of the actions the grid holds still.
                                        // A download already here shows itself in Download's place: state, Remove, streaming instead.
                                        if (download?.offline != null) {
                                            TouchDetailDownloadPanel(
                                                item.name,
                                                download,
                                                page.streamInstead,
                                                !state.busy && !state.loading,
                                                startDownload
                                            )
                                        }
                                    }
                                    summary()
                                    TouchDetailAdditions(page.additions)
                                }
                            }
                            if (maxWidth >= 720.dp || shortWindow && maxWidth >= 520.dp) {
                                Row(horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                                    TouchCatalogArtwork(
                                        touchPosterItem(item),
                                        state.account,
                                        false,
                                        Modifier.width(if (shortWindow) 140.dp else 200.dp).aspectRatio(2f / 3f)
                                            .clip(MaterialTheme.shapes.medium)
                                    )
                                    Box(Modifier.weight(1f)) { information() }
                                }
                            } else {
                                Column(verticalArrangement = Arrangement.spacedBy(20.dp)) {
                                    val backdrop = item.takeIf { it.backdropImageTags.isEmpty() && it.parentBackdropImageTags.isEmpty() }
                                        ?: item.copy(imageTags = emptyMap())
                                    TouchCatalogArtwork(
                                        backdrop,
                                        state.account,
                                        true,
                                        Modifier.fillMaxWidth().aspectRatio(16f / 9f).clip(MaterialTheme.shapes.medium)
                                    )
                                    information()
                                }
                            }
                        }
                    }
                }
            }
            // Play already names the episode to watch next, so Next up shows only what Play doesn't.
            val playing = touchDetailPlayItem(state)
            val nextUp = app.pictureshow.core.seriesNextUp(state.nextUp, playing)
            if (item?.type == "Series" && nextUp.isNotEmpty() && playing != null) {
                item(key = "next") { TouchCatalogShelf(tr("Next up"), nextUp, state.account, true, onOpen = onOpen) }
            }
            if (item?.type in listOf("Series", "Season")) {
                // Play the chosen season: its first episode the library has and the viewer hasn't finished, resumed from its
                // saved point (as Jellyfin plays a season; CAT-06, CAT-21). The page's own Play covers the season it is in.
                val seasonPlay = touchSeasonPlay(state)?.takeIf { (season, episode) ->
                    episode.id != playing?.id && season.id != playing?.seasonId
                }
                val play = { episode: MediaItem -> onPlay(episode, resumesOnPress(episode)) }
                val named = item?.type == "Series" && state.seasons.isNotEmpty()
                if (named) {
                    item(key = "seasons") { TouchSeasonHead(state.seasons, state.selectedSeasonId, onSeason, seasonPlay, play) }
                }
                touchEpisodeList(episodeList, state.account, episodeColumns, seasonPlay, play, onOpen, heading = !named)
            }
            if (
                showDetailEmptyState(
                    item?.type,
                    state.loading,
                    state.readSucceeded,
                    state.readFailed,
                    state.episodes.size,
                    state.seasons.size
                )
            ) {
                item(key = "empty") {
                    EmptyPage(tvIcon("shows"), tr("No episodes are available."), tv = false, Modifier.padding(horizontal = touchMargin()))
                }
            }
            if (heroPage && !sideways && item?.type == "Series") {
                app.pictureshow.core.nextCardOverview(item.overview)?.let { text ->
                    item(key = "about-show") {
                        Box(Modifier.padding(horizontal = edge).widthIn(max = 640.dp)) { TouchDetailSummary(text, TOUCH_SUMMARY_LINES) }
                    }
                }
            }
            // The frozen header can be a route card, which has no credits: the fresh read's credits still appear.
            val people = (state.item ?: item)?.people.orEmpty().filter { it.id.isNotBlank() }.distinctBy(MediaPerson::id)
            if (people.isNotEmpty()) {
                item(key = "people") {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        TouchCatalogHeading(tr("Cast & crew"), Modifier.padding(horizontal = edge), section = true)
                        LazyRow(
                            state = rememberLazyListState(),
                            contentPadding = PaddingValues(horizontal = edge),
                            horizontalArrangement = Arrangement.spacedBy(TouchLook.cardGap)
                        ) {
                            items(people, key = MediaPerson::id) { person ->
                                TouchPersonFace(person, state.account) { onOpen(person.touchPersonItem()) }
                            }
                        }
                    }
                }
            }
            val chaptered = item?.takeIf { it.type in PLAY_CHOICE_TYPES && onPlayAt != null && !state.loading }
            val chapters = app.pictureshow.core.chapterCards(chaptered?.chapters.orEmpty())
            if (chaptered != null && chapters.isNotEmpty()) {
                item(key = "chapters") {
                    TouchChapterShelf(chaptered, chapters, state.account, chapterFrame) { onPlayAt?.invoke(chaptered, it) }
                }
            }
            // Trailers and extras sit with the title they belong to; More like this leads away from it, so it comes last.
            val discoveryShown = if (state.loading || state.error != null) emptyList() else discovery
            discoveryShown.filter {
                it.key != "similar"
            }.forEach { row -> item(key = row.key) { TouchDiscoveryShelf(row, state.account, onDiscovery) } }
            // Episodes come first on every width: on a series page they are what the viewer came for.
            discoveryShown.filter {
                it.key == "similar"
            }.forEach { row -> item(key = row.key) { TouchDiscoveryShelf(row, state.account, onDiscovery) } }
            if (item != null && item.type in TOUCH_PLAYABLE_DETAILS && !state.loading) {
                item(key = "about") {
                    TouchDetailAbout(state.item ?: item, detailFacts(item), endsAt, Modifier.padding(horizontal = edge))
                }
            }
        }
        // Both overlays have no layout footprint: status and failure cannot move the action under a finger.
        page.status?.let { status ->
            // Level with Back, whatever the wrap, so it reads as the page's state and not as a stray pill.
            Box(
                // Saving or reading on its own is drawn as nothing, as on TV: it stays readable to a screen reader.
                Modifier.align(Alignment.TopEnd).alpha(if (page.statusPassive || item == null && state.loading) 0f else 1f)
                    .padding(top = pageTop, end = 20.dp)
                    .heightIn(min = 48.dp).widthIn(max = maxWidth * 0.6f),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    status,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.background(MaterialTheme.colorScheme.surfaceContainerHigh, MaterialTheme.shapes.small)
                        .padding(horizontal = 12.dp, vertical = 8.dp).testTag("touch:detail:status")
                )
            }
        }
        val failure = page.failure ?: page.writeFailure?.let { tr("Change failed. {reason}", "reason" to it) }
        if (failure != null) {
            val retrying = page.recovery && page.retryWorking
            val retryTag = if (page.recovery) "touch:detail:retry" else "touch:detail:write-retry"
            // A floating card: where it overlaps the page it reads as deliberate. Retry stays pinned while a long reason scrolls.
            Surface(
                Modifier.align(Alignment.BottomCenter).widthIn(max = 720.dp).fillMaxWidth().onSizeChanged { bandHeight = it.height }
                    .padding(12.dp).heightIn(max = pageHeight * 0.5f).testTag("touch:detail:recovery"),
                color = MaterialTheme.colorScheme.surfaceContainerHighest,
                shape = RoundedCornerShape(TouchLook.panelRadius)
            ) {
                Row(
                    Modifier.padding(start = 16.dp, end = 12.dp, top = 8.dp, bottom = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text(
                        when {
                            page.recovery && page.localPlay && !retrying -> sentences(
                                listOf(failure.trimEnd(), tr("Your download still plays."))
                            )
                            page.recovery -> detailReadBandText(retrying, failure)
                            else -> failure
                        },
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.weight(1f).verticalScroll(rememberScrollState())
                            .testTag(if (page.recovery) "touch:detail:read-error" else "touch:detail:write-error")
                    )
                    val retryModifier = Modifier.heightIn(min = 48.dp).testTag(retryTag).semantics {
                        if (page.recovery) {
                            stateDescription = if (retrying) tr("Loading item. Please wait.") else detailRetryDescription(failure)
                        }
                    }
                    val retryLabel = if (retrying) tr("Retrying…") else tr("Retry")
                    // A read failure has disabled Play, so Retry is the page's one primary; a write failure has Play beside it,
                    // and so does a read failure when Play uses the download.
                    if (page.recovery && !page.localPlay) {
                        Button(onClick = page.onRetry, modifier = retryModifier) { Text(retryLabel) }
                    } else {
                        FilledTonalButton(onClick = page.onRetry, modifier = retryModifier) { Text(retryLabel) }
                    }
                }
            }
        } else {
            SideEffect { bandHeight = 0 }
        }
        // Spoken through one hidden, always-present polite region: a new node would not announce its first text.
        Text(
            page.cue,
            modifier = Modifier.align(Alignment.TopStart).size(1.dp).alpha(0f).testTag("touch:detail:cue").semantics {
                liveRegion = LiveRegionMode.Polite
            }
        )
    }
}

/**
 * What a poster beside the text shows: a show's episode has only a wide still, which a poster's frame cuts to a sliver,
 * so it shows the show's own. A saved clip (no show artwork behind it) keeps its upright picture.
 */
internal fun touchPosterItem(item: MediaItem): MediaItem {
    val series = item.seriesId
    val tag = item.seriesPrimaryImageTag
    if (item.type != "Episode" || series == null || tag.isNullOrBlank() || item.parentBackdropImageTags.isEmpty()) return item
    return MediaItem(series, item.seriesName ?: item.name, "Series", imageTags = mapOf("Primary" to tag))
}

private val TOUCH_PLAYABLE_DETAILS = setOf("Movie", "Episode", "Video", "Series", "Season")

internal fun touchDetailFacts(item: MediaItem): String = listOfNotNull(
    item.productionYear?.toString(),
    // A show says how many seasons it has; its rows say how long an episode is.
    item.childCount?.takeIf { item.type == "Series" && it > 0 }?.let { trn(it, "{n} season", "{n} seasons") }
        ?: runtimeLabel(item.runTimeTicks).takeIf(String::isNotBlank),
    item.officialRating,
    item.communityRating?.let(::communityRatingLabel)
).joinToString(" · ")

/** HOME-21 on Detail, by the TV's rule: from the freshest place in the title. Its words stay on one line together. */
@Composable
internal fun touchDetailEndsAt(published: MediaItem, fresh: MediaItem?): String? {
    // Read so the line moves on while the page stays open.
    rememberMinute().value
    val ends = heroFacts(detailEndsAtItem(published, fresh), System.currentTimeMillis()).endsAtEpochMillis
    return ends?.let { endsAtLabel(it).replace(' ', '\u00A0') }
}

/** CAT-05a: the file's facts, from the version Play opens. */
@Composable
private fun detailFacts(item: MediaItem): DetailMediaFacts = remember(item) {
    app.pictureshow.core.playback.detailMediaFacts(item, java.util.Locale.getDefault().language)
}

@Composable
private fun TouchDetailAdditions(additions: List<String>) {
    if (additions.isEmpty()) return
    Text(tr("More details"), style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
    additions.forEach { Text(it) }
}

/** The foot of a title page: its tagline, who made it, its genres, when it would end if it started now, and the file. */
@Composable
private fun TouchDetailAbout(item: MediaItem, facts: DetailMediaFacts, endsAt: String?, modifier: Modifier) {
    val tagline = app.pictureshow.core.detailTagline(item)
    val lines = listOfNotNull(
        app.pictureshow.core.detailCreditsChoices(item.people).firstOrNull(),
        item.genres.joinToString(" · ").takeIf(String::isNotEmpty),
        facts.badges.joinToString(" · ").takeIf(String::isNotEmpty),
        endsAt
    )
    if (tagline == null && lines.isEmpty()) return
    Column(modifier.fillMaxWidth().testTag("touch:detail:about"), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        // For translators: heading over a film's or show's tagline, makers and genres.
        TouchCatalogHeading(tr("About"), Modifier.padding(bottom = 4.dp), section = true)
        tagline?.let { Text(it) }
        lines.forEach { Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
    }
}

/** A round face with the name and the part under it. */
@Composable
private fun TouchPersonFace(person: MediaPerson, account: Account, onClick: () -> Unit) {
    val credit = app.pictureshow.core.personCredit(person)
    Column(
        Modifier.width(TouchLook.personWidth).clip(MaterialTheme.shapes.small).clickable(role = Role.Button, onClick = onClick)
            .testTag("touch:person:${person.id}").semantics(mergeDescendants = true) {
                contentDescription = listOfNotNull(person.name, credit).joinToString(", ")
            },
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        TouchCatalogArtwork(
            person.touchPersonItem(),
            account,
            false,
            Modifier.size(TouchLook.personWidth).clip(androidx.compose.foundation.shape.CircleShape)
        )
        Column(Modifier.padding(top = TouchLook.captionGap).clearAndSetSemantics {}, horizontalAlignment = Alignment.CenterHorizontally) {
            Text(person.name, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (credit != null) {
                Text(
                    credit,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

/** A sideways tablet's words: past this the picture beside them is bare. */
private val TOUCH_SIDEWAYS_WORDS = 560.dp

/**
 * A phone's Play line. Play from start takes what its words need and Play the rest, so both stay on one line; every
 * wording is at most two short lines, which the row's height already holds, so no state moves what is below.
 */
@Composable
internal fun TouchDetailPlayRow(primary: TouchDetailAction, fromStart: TouchDetailAction?) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        // At large type half a phone holds one word a line, so the two sit under each other instead.
        if (fromStart != null && maxWidth / LocalDensity.current.fontScale < TOUCH_PLAY_SIDE_BY_SIDE) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                val cell = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                TouchDetailActionButton(primary.copy(reserve = emptyList()), cell)
                TouchDetailActionButton(fromStart.copy(reserve = emptyList(), requested = false), cell)
            }
            return@BoxWithConstraints
        }
        val half = ((maxWidth - 8.dp) / 2).coerceAtLeast(0.dp)
        Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            val cell = Modifier.fillMaxHeight().heightIn(min = 48.dp)
            TouchDetailActionButton(primary.copy(reserve = listOf(TouchWording(tr("Play when ready"), tr("Play")))), cell.weight(1f))
            fromStart?.let {
                val wordings = listOf(
                    TouchWording(tr("Play from start when ready"), tr("Play from start")),
                    TouchWording(app.pictureshow.core.detailRequestedActionLabel("from-start", true)),
                    TouchWording(app.pictureshow.core.detailUnavailableActionLabel("from-start"))
                )
                TouchDetailActionButton(it.copy(reserve = wordings, requested = false), cell.widthIn(max = half))
            }
        }
    }
}

private val TOUCH_PLAY_SIDE_BY_SIDE = 240.dp

/** State on its own quiet line, so a whole grid of "when ready" matches. A reader gets the one wording, unchanged. */
@Composable
private fun TouchDetailWording(wording: TouchWording, modifier: Modifier = Modifier, spoken: Boolean = true) {
    Column(
        modifier.clearAndSetSemantics { if (spoken) text = AnnotatedString(wording.text) },
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(wording.name, textAlign = TextAlign.Center)
        if (wording.name != wording.text) {
            Text(
                // For translators: a small second line under a button's name while the page loads: "Play", then "when ready".
                tr("when ready"),
                style = MaterialTheme.typography.labelSmall,
                textAlign = TextAlign.Center,
                color = LocalContentColor.current.copy(alpha = 0.8f)
            )
        }
    }
}

@Composable
internal fun TouchDetailActionButton(action: TouchDetailAction, modifier: Modifier, side: Dp = 8.dp) {
    val icon = action.icon ?: "check".takeIf { action.requested }
    val content: @Composable RowScope.() -> Unit = {
        // The longest wording holds the button's size, so no label moves the row.
        Box(contentAlignment = Alignment.Center) {
            action.reserve.forEach { wording ->
                TouchDetailWording(wording, Modifier.alpha(0f), spoken = false)
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (icon != null) {
                    Icon(touchActionIcon(icon), contentDescription = null, modifier = Modifier.size(TouchLook.buttonIcon))
                    Spacer(Modifier.width(TouchLook.buttonIconGap))
                }
                TouchDetailWording(TouchWording(action.label, action.waiting ?: action.label))
            }
        }
    }
    val sized = modifier.heightIn(min = 48.dp).testTag("touch:detail:${action.target}").semantics {
        action.state?.let { stateDescription = it }
    }
    // Its two-line wait ("Play", "when ready") fits the height it has otherwise.
    val padding = PaddingValues(horizontal = side, vertical = 5.dp)
    val disabledLabel = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f)
    if (action.target == "primary") {
        Button(
            onClick = action.onClick,
            enabled = action.enabled,
            modifier = sized,
            contentPadding = padding,
            colors = ButtonDefaults.buttonColors(disabledContentColor = disabledLabel),
            content = content
        )
    } else {
        OutlinedButton(
            onClick = action.onClick,
            enabled = action.enabled,
            modifier = sized,
            contentPadding = padding,
            content = content
        )
    }
}

/** A button that opens a menu says so: a reader hears whether it is open and what a double tap will do. */
internal fun Modifier.touchMenuButton(expanded: Boolean, openLabel: String, statePrefix: String? = null, open: () -> Unit) = semantics {
    stateDescription = listOfNotNull(statePrefix, if (expanded) tr("Expanded") else tr("Collapsed")).joinToString(", ")
    onClick(label = openLabel) {
        open()
        true
    }
}

/** A credit kind such as Actor or Director must open a Person route. */
internal fun MediaPerson.touchPersonItem() = MediaItem(
    id = id,
    name = name,
    type = "Person",
    imageTags = primaryImageTag?.takeIf(String::isNotBlank)?.let { mapOf("Primary" to it) }.orEmpty()
)

@Composable
internal fun TouchCatalogShelf(
    title: String,
    items: List<MediaItem>,
    account: Account,
    wide: Boolean,
    reserveLines: Boolean = true,
    onTitle: (() -> Unit)? = null,
    subtitle: (MediaItem) -> String? = { null },
    /** Reads the subtitle with the card, where it says what the card is (a trailer's source, an extra's kind). */
    announceSubtitle: Boolean = false,
    /** A card's own picture from outside the server (a YouTube trailer's thumbnail); null draws the item's art. */
    artworkUrl: (MediaItem) -> String? = { null },
    /** HOME-30: Continue watching shows from its start when what it shows first changes. */
    fromStartOnNewFirst: Boolean = false,
    /** The row is Continue watching, so its cards can be taken out of it (CAT-40). */
    watching: Boolean = false,
    onOpen: (MediaItem) -> Unit
) {
    val shortWindow = isShortTouchWindow()
    val shelf = rememberLazyListState()
    if (fromStartOnNewFirst) ShowWatchingFromStart(shelf, items.map(MediaItem::id)) else StaysAtItsStart(shelf, items.firstOrNull()?.id)
    Column(verticalArrangement = Arrangement.spacedBy(if (shortWindow) 8.dp else 12.dp)) {
        if (onTitle == null) {
            TouchCatalogHeading(title, Modifier.padding(horizontal = touchMargin()), section = true)
        } else {
            // The whole row is the target, 48 dp high, as a list header with an action is.
            Row(
                Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("touch:shelf-link:$title")
                    .clickable(onClickLabel = tr("Open {title}", "title" to title), role = Role.Button, onClick = onTitle)
                    .padding(horizontal = touchMargin()),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                TouchCatalogHeading(title, Modifier.weight(1f, fill = false), section = true)
                Icon(touchActionIcon("chevron-right"), contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val minimum = if (shortWindow) {
                if (wide) 200.dp else 116.dp
            } else {
                if (wide) TouchLook.wideCardWidth else TouchLook.posterWidth
            }
            val width = touchShelfCardWidth(maxWidth, minimum, items.size)
            LazyRow(
                modifier = Modifier.testTag("touch:shelf-row:$title"),
                state = shelf,
                contentPadding = PaddingValues(horizontal = touchMargin()),
                horizontalArrangement = Arrangement.spacedBy(TOUCH_SHELF_GAP)
            ) {
                items(items, key = MediaItem::id) { item ->
                    TouchCatalogCard(
                        item,
                        account,
                        wide,
                        { onOpen(item) },
                        Modifier.width(width),
                        reserveLines = reserveLines,
                        subtitle = subtitle(item),
                        announceSubtitle = announceSubtitle,
                        artworkUrl = artworkUrl(item),
                        watching = watching
                    )
                }
            }
        }
    }
}

private val TOUCH_SHELF_GAP = TouchLook.cardGap

/** A tablet-wide row, where a phone's fixed card would leave the row's end empty. */
internal val TOUCH_SHELF_ADAPTIVE = 600.dp

/**
 * A row's card width. A phone keeps [minimum]. A wider row fits as many cards as [minimum] allows: a row with more
 * cards than that shows a quarter of the next one, so it reads as scrollable; a shorter row stretches its cards to fill
 * the width, up to half again their size, so three cards don't sit in the first half of a tablet.
 */
internal fun touchShelfCardWidth(rowWidth: Dp, minimum: Dp, count: Int): Dp {
    if (rowWidth < TOUCH_SHELF_ADAPTIVE || count <= 0) return minimum
    val usable = rowWidth - TouchLook.tabletMargin * 2
    val fit = ((usable + TOUCH_SHELF_GAP) / (minimum + TOUCH_SHELF_GAP)).toInt().coerceAtLeast(1)
    if (count <= fit) {
        val filled = (usable - TOUCH_SHELF_GAP * (count - 1)) / count
        return filled.coerceIn(minimum, minimum * 1.5f)
    }
    var shown = fit
    while (true) {
        val peeking = (usable - TOUCH_SHELF_GAP * shown) / (shown + 0.25f)
        if (peeking >= minimum || shown == 1) return peeking.coerceAtLeast(minimum.coerceAtMost(usable))
        shown--
    }
}

@Composable
internal fun TouchCatalogListRow(item: MediaItem, account: Account, open: () -> Unit) {
    Card(
        onClick = open,
        modifier = Modifier.fillMaxWidth().heightIn(min = 100.dp).testTag("touch:card:${item.id}")
            .semantics(mergeDescendants = true) { contentDescription = catalogAnnouncement(item) },
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)
    ) {
        Row(Modifier.padding(8.dp), horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
            TouchCatalogArtwork(item, account, false, Modifier.width(56.dp).height(84.dp))
            Column(Modifier.weight(1f).clearAndSetSemantics {}, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    app.pictureshow.core.episodeTitle(item),
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    listOfNotNull(
                        item.productionYear?.toString(),
                        runtimeLabel(item.runTimeTicks).takeIf(String::isNotBlank),
                        item.officialRating
                    ).joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
internal fun TouchCatalogCard(
    item: MediaItem,
    account: Account,
    wide: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    artHeight: Dp? = null,
    reserveLines: Boolean = true,
    caption: (@Composable () -> Unit)? = null,
    artworkProgress: Float? = null,
    showProgress: Boolean = true,
    subtitle: String? = null,
    announceSubtitle: Boolean = false,
    artworkUrl: String? = null,
    /** The card stands in Continue watching (CAT-40). */
    watching: Boolean = false
) = app.pictureshow.ui.CatalogCard(
    item,
    account,
    wide,
    onClick,
    modifier,
    artHeight,
    reserveLines,
    if (announceSubtitle && !subtitle.isNullOrBlank()) "${catalogAnnouncement(item)}, $subtitle" else catalogAnnouncement(item),
    caption = caption,
    artworkProgress = artworkProgress,
    showProgress = showProgress,
    subtitle = subtitle ?: missingItemLabel(item, localToday()),
    artworkUrl = artworkUrl,
    artwork = if (artworkUrl == null && app.pictureshow.ui.hasCollage(item)) {
        { art -> TouchCatalogArtwork(item, account, wide, art) }
    } else {
        null
    },
    ticks = appearance().ticks,
    onHold = if (artworkUrl == null) LocalCardMenus.current?.hold(item, watching) else null
)

@Composable
internal fun TouchCatalogArtwork(
    item: MediaItem,
    account: Account,
    wide: Boolean,
    modifier: Modifier = Modifier,
    contentScale: ContentScale = ContentScale.Crop
) {
    if (!app.pictureshow.ui.hasCollage(item)) {
        app.pictureshow.ui.CatalogArtwork(item, account, wide, modifier, contentScale)
        return
    }
    // BROWSE-09 and CAT-20 on the phone too: the card is drawn from what it holds, over the neutral surface.
    BoxWithConstraints(modifier) {
        app.pictureshow.ui.CatalogArtwork(item, account, wide, Modifier.matchParentSize(), contentScale)
        val collage = rememberCollage(item, account)
        val pixels = with(LocalDensity.current) { maxWidth.roundToPx() }
        if (collage.isNotEmpty()) app.pictureshow.ui.CollageArt(collage, account, pixels, Modifier.matchParentSize())
    }
}

@Composable
internal fun TouchCatalogHeading(title: String, modifier: Modifier = Modifier, section: Boolean = false) =
    app.pictureshow.ui.CatalogHeading(title, modifier, section)

@Composable
internal fun TouchCatalogLoading(label: String, coming: Arriving? = null, cell: Dp? = null) {
    // With something on the page already a line says more is on its way; an empty page shows what is coming.
    if (coming != null) return ArrivingShapes(coming, label, tv = false, cell = cell)
    Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }) {
        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
        Text(label, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** Home's error when the server is out of reach and saved films aren't: the way to them comes first. */
@Composable
private fun TouchDownloadsOffer(text: String, onWatchDownloads: () -> Unit, onRetry: () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            text,
            color = MaterialTheme.colorScheme.error,
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }
        )
        Button(onClick = onWatchDownloads, modifier = Modifier.heightIn(min = 48.dp).testTag("home:watch-downloads")) {
            Text(tr("Watch downloads"))
        }
        TextButton(onClick = onRetry, modifier = Modifier.heightIn(min = 48.dp).testTag("home:retry")) { Text(tr("Retry")) }
    }
}

/** HOME-09's one notice: the read's error, ready downloads first, or the page kept from earlier with a way to them. */
@Composable
private fun TouchHomeNotice(
    notice: HomeNotice,
    onWatchDownloads: (() -> Unit)?,
    onRetry: () -> Unit,
    error: String?,
    onHeaderSettings: (() -> Unit)?
) {
    if (onHeaderSettings != null && error != null) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(error, color = MaterialTheme.colorScheme.error, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (onWatchDownloads != null) {
                    TextButton(onClick = onWatchDownloads, modifier = Modifier.heightIn(min = 48.dp)) { Text(tr("Watch downloads")) }
                }
                TextButton(onClick = onHeaderSettings, modifier = Modifier.heightIn(min = 48.dp)) { Text(tr("Custom headers")) }
            }
        }
        return
    }
    when (notice.kind) {
        HomeNoticeKind.None -> Unit
        HomeNoticeKind.Error -> TouchCatalogError(notice.text, onRetry)
        HomeNoticeKind.DownloadsFirst -> TouchDownloadsOffer(notice.text.orEmpty(), requireNotNull(onWatchDownloads), onRetry)
        HomeNoticeKind.ShowingEarlier -> Column(
            verticalArrangement = Arrangement.spacedBy(4.dp),
            modifier = Modifier.testTag("home:reach")
        ) {
            Text(
                notice.text.orEmpty(),
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }
            )
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (notice.watchDownloads && onWatchDownloads != null) {
                    FilledTonalButton(
                        onClick = onWatchDownloads,
                        modifier = Modifier.heightIn(min = 48.dp).testTag("home:watch-downloads")
                    ) {
                        Text(tr("Watch downloads"))
                    }
                }
                TextButton(onClick = onRetry, modifier = Modifier.heightIn(min = 48.dp).testTag("home:retry")) { Text(tr("Retry")) }
            }
        }
    }
}

@Composable
internal fun TouchCatalogError(message: String?, onRetry: () -> Unit) {
    if (message != null) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(message, color = MaterialTheme.colorScheme.error, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
            TextButton(onClick = onRetry, modifier = Modifier.heightIn(min = 48.dp)) { Text(tr("Retry")) }
        }
    }
}

/** AUTH-10 on phones: who is signed in, Switch user, and Sign out after a question that starts on Cancel. */
@Composable
private fun TouchAccountMenu(
    user: String,
    server: String?,
    busy: Boolean,
    onSwitchUser: () -> Unit,
    onSignOut: () -> Unit,
    onCustomize: (() -> Unit)? = null,
    customizeReady: Boolean = true
) {
    var open by remember { mutableStateOf(false) }
    var confirm by rememberSaveable { mutableStateOf(false) }
    Box {
        Box(
            Modifier.size(48.dp).clip(androidx.compose.foundation.shape.CircleShape)
                .clickable(enabled = !busy, onClickLabel = tr("Account")) { open = true }
                .semantics { contentDescription = tr("Account: {user}", "user" to user) }
                .testTag("touch:account"),
            contentAlignment = Alignment.Center
        ) {
            Box(
                Modifier.size(34.dp)
                    .background(LocalLook.current.raised, androidx.compose.foundation.shape.CircleShape),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    user.trim().take(1).uppercase().ifEmpty { "?" },
                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                    style = MaterialTheme.typography.titleMedium
                )
            }
        }
        DropdownMenu(open, { open = false }) {
            Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                Text(user, style = MaterialTheme.typography.titleMedium)
                if (server != null) {
                    Text(tr("Signed in on {server}", "server" to server), color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            if (onCustomize != null) {
                DropdownMenuItem(
                    enabled = customizeReady,
                    text = { Text(tr("Edit Home")) },
                    onClick = {
                        // A screen reader can press a dimmed row: it stays open and does nothing until the layout is read.
                        if (customizeReady) {
                            open = false
                            onCustomize()
                        }
                    },
                    modifier = Modifier.testTag("touch:customize")
                )
            }
            DropdownMenuItem(
                text = { Text(tr("Switch user")) },
                onClick = {
                    open = false
                    onSwitchUser()
                },
                modifier = Modifier.testTag("touch:account:switch-user")
            )
            DropdownMenuItem(
                text = { Text(tr("Sign out")) },
                enabled = !busy,
                onClick = {
                    open = false
                    confirm = true
                },
                modifier = Modifier.testTag("touch:account:sign-out")
            )
        }
    }
    if (confirm) {
        val device = if (LocalConfiguration.current.smallestScreenWidthDp >= 600) "tablet" else "phone"
        AlertDialog(
            onDismissRequest = { confirm = false },
            title = { Text(signOutQuestion(user)) },
            text = { Text(signOutConsequence(device)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirm = false
                        onSignOut()
                    },
                    modifier = Modifier.heightIn(min = 48.dp).testTag("touch:confirm-sign-out")
                ) { Text(tr("Sign out")) }
            },
            dismissButton = {
                TextButton(onClick = { confirm = false }, modifier = Modifier.heightIn(min = 48.dp)) { Text(tr("Cancel")) }
            }
        )
    }
}

@Composable
private fun TouchDiscoveryShelf(row: DiscoveryRow, account: Account, onDiscovery: (DiscoveryEntry) -> Unit) {
    val byId = row.entries.associateBy { it.card.id }
    TouchCatalogShelf(
        row.title,
        row.entries.map(DiscoveryEntry::card),
        account,
        row.wide,
        subtitle = { byId[it.id]?.subtitle },
        announceSubtitle = row.key != "similar",
        artworkUrl = { byId[it.id]?.artworkUrl }
    ) { card ->
        byId[card.id]?.let(onDiscovery)
        Unit
    }
}
