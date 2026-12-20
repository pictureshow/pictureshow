/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package app.pictureshow

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconToggleButton
import androidx.compose.material3.InputChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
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
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import app.pictureshow.core.Account
import app.pictureshow.core.HomeNotice
import app.pictureshow.core.HomeNoticeKind
import app.pictureshow.core.HomeRow
import app.pictureshow.core.MediaItem
import app.pictureshow.core.MediaPerson
import app.pictureshow.core.constraintKeys
import app.pictureshow.core.detailReadBandText
import app.pictureshow.core.detailRetryDescription
import app.pictureshow.core.homeNotice
import app.pictureshow.core.homeRowDestination
import app.pictureshow.core.isMissing
import app.pictureshow.core.jumpLetter
import app.pictureshow.core.missingItemLabel
import app.pictureshow.core.runtimeLabel
import app.pictureshow.core.showDetailEmptyState
import app.pictureshow.core.sortDirectionLabel
import kotlin.math.ceil
import kotlinx.coroutines.launch

/** TOUCH-06 and CAT-04: the same three sorts as TV, with touch's word for the first. */
internal val TOUCH_LIBRARY_SORTS = listOf("SortName" to "Title", "DateCreated" to "Date added", "PremiereDate" to "Release date")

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
    serverLabel: String = account.server.name,
    onSwitchUser: (() -> Unit)? = null,
    onSignOut: (() -> Unit)? = null,
    onHeaderSettings: (() -> Unit)? = null,
    /** HOME-24: false when the server has nothing to tune, or this viewer has no Live TV access. */
    liveTv: Boolean = true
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
                onHeaderSettings
            )
        }
        return
    }
    val notice = homeNotice(state.unreachable, state.error, rows.isNotEmpty(), onWatchDownloads != null, account.server.name)
    PullToRefreshBox(state.refreshing, onRefresh, Modifier.fillMaxSize()) {
        LazyColumn(
            state = rememberLazyListState(),
            modifier = Modifier.fillMaxSize().testTag("touch:home"),
            contentPadding = PaddingValues(vertical = if (shortWindow) 12.dp else 20.dp),
            verticalArrangement = Arrangement.spacedBy(if (shortWindow) 16.dp else 24.dp)
        ) {
            item(key = "heading") {
                Column(Modifier.padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    var homeMenu by remember { mutableStateOf(false) }
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        TouchCatalogHeading("Pictureshow", Modifier.weight(1f))
                        if (onSwitchUser != null && onSignOut != null) {
                            TouchAccountMenu(account.user.name, serverLabel, state.busy, onSwitchUser, onSignOut)
                        }
                        if (onCustomize != null) {
                            Box {
                                IconButton(
                                    enabled = app.pictureshow.core.canOpenHomeEditor(state.preferencesReady),
                                    onClick = { if (app.pictureshow.core.canOpenHomeEditor(state.preferencesReady)) homeMenu = true },
                                    modifier = Modifier.testTag("touch:home-menu")
                                ) {
                                    Icon(touchActionIcon("more"), contentDescription = "Home options")
                                }
                                DropdownMenu(homeMenu, { homeMenu = false }) {
                                    DropdownMenuItem(
                                        enabled = app.pictureshow.core.canOpenHomeEditor(state.preferencesReady),
                                        text = { Text("Customize home") },
                                        onClick = {
                                            homeMenu = false
                                            if (app.pictureshow.core.canOpenHomeEditor(state.preferencesReady)) onCustomize()
                                        },
                                        modifier = Modifier.testTag("touch:customize")
                                    )
                                }
                            }
                        }
                    }
                    if (!shortWindow) Text("What would you like to watch?", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (state.loading) TouchCatalogLoading("Loading your library…")
                    TouchHomeNotice(notice, onWatchDownloads, onRetry, state.error, onHeaderSettings)
                    if (!state.loading && rows.isEmpty() && state.error == null) {
                        Text("Your library is ready for something new.")
                        TextButton(onClick = onRetry, modifier = Modifier.heightIn(min = 48.dp)) { Text("Refresh") }
                    }
                }
            }
            items(rows, key = HomeRow::key) { row ->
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
                    onOpen = onOpen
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
    onHeaderSettings: (() -> Unit)?
) {
    val shortWindow = isShortTouchWindow()
    val narrowPhone = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.width.toDp() < 360.dp }
    val notice = homeNotice(state.unreachable, state.error, libraries.isNotEmpty(), onWatchDownloads != null, account.server.name)
    LazyVerticalGrid(
        // Two across on every phone, down to the 320 dp ones, so Movies isn't a screen down.
        columns = GridCells.Adaptive(if (narrowPhone) 128.dp else 148.dp),
        state = rememberLazyGridState(),
        modifier = Modifier.fillMaxSize().testTag("touch:home"),
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = if (shortWindow) 12.dp else 20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item(key = "heading", span = { GridItemSpan(maxLineSpan) }) {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                TouchCatalogHeading("Libraries")
                if (state.loading) TouchCatalogLoading("Loading your library…")
                TouchHomeNotice(notice, onWatchDownloads, onRetry, state.error, onHeaderSettings)
                if (!state.loading && libraries.isEmpty() && state.error == null) {
                    Text("No libraries are available for this account.")
                    TextButton(onClick = onRetry, modifier = Modifier.heightIn(min = 48.dp)) { Text("Refresh") }
                }
            }
        }
        if (onLiveTv != null) {
            item(key = "destination:live-tv") {
                TouchCatalogCard(
                    MediaItem("destination:live-tv", "Live TV", type = "CollectionFolder", collectionType = "livetv"),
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
    }
}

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
    onDisplayList: (Boolean) -> Unit,
    onClearFilters: (() -> Unit)? = null,
    onRemoveFilter: ((String) -> Unit)? = null,
    onJump: ((String) -> Unit)? = null,
    onJumpDone: () -> Unit = {},
    onShuffle: (() -> Unit)? = null,
    onBack: () -> Unit
) {
    TouchMediaGrid(
        state, onOpen, onNearEnd, onRetry, onBack, onSort = onSort, onFilters = onFilters, onDisplayList = onDisplayList,
        onClearFilters = onClearFilters, onRemoveFilter = onRemoveFilter, onJump = onJump, onJumpDone = onJumpDone,
        onShuffle = onShuffle
    )
}

@Composable
internal fun TouchPersonScreen(
    state: PersonState,
    onOpen: (MediaItem) -> Unit,
    onNearEnd: (Int) -> Unit,
    onRetry: () -> Unit,
    onBack: () -> Unit
) {
    TouchMediaGrid(state.grid.copy(parent = state.person), onOpen, onNearEnd, onRetry, onBack, person = state.person)
}

@Composable
private fun TouchMediaGrid(
    state: CatalogGridState,
    onOpen: (MediaItem) -> Unit,
    onNearEnd: (Int) -> Unit,
    onRetry: () -> Unit,
    onBack: () -> Unit,
    onSort: ((String, Boolean) -> Unit)? = null,
    person: MediaItem? = null,
    onFilters: (() -> Unit)? = null,
    onDisplayList: ((Boolean) -> Unit)? = null,
    onClearFilters: (() -> Unit)? = null,
    onRemoveFilter: ((String) -> Unit)? = null,
    onJump: ((String) -> Unit)? = null,
    onJumpDone: () -> Unit = {},
    onShuffle: (() -> Unit)? = null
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
    val cellMinimum = touchGridCellMinimum(windowWidth, shortWindow)
    BoxWithConstraints(Modifier.fillMaxSize()) {
        // One artwork height per grid: columns round to different pixels, and an aspect ratio would inherit that wobble.
        val railWidth = if (railRoom) TOUCH_LETTER_RAIL_WIDTH - 12.dp else 0.dp
        val artHeight = touchGridArtHeight(maxWidth - railWidth, cellMinimum, if (shortWindow) 9f / 16f else 3f / 2f)
        Column(Modifier.fillMaxSize()) {
            TopAppBar(modifier = Modifier.testTag("touch:library-appbar"), title = {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    TouchCatalogHeading(state.parent.name, Modifier.weight(1f, fill = false).alignByBaseline(), section = true)
                    if (person == null && state.total > 0) {
                        val count = java.text.NumberFormat.getIntegerInstance().format(state.total)
                        Text(
                            count,
                            Modifier.alignByBaseline().testTag("touch:count")
                                .semantics { contentDescription = itemCountLabel(state.total, state.parent, count) },
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            softWrap = false
                        )
                    }
                }
            }, navigationIcon = {
                IconButton(onClick = onBack, modifier = Modifier.testTag("touch:back")) { Icon(touchActionIcon("back"), "Back") }
            }, actions = {
                if (onShuffle != null && state.items.isNotEmpty()) {
                    IconButton(onClick = onShuffle, modifier = Modifier.testTag("touch:shuffle")) {
                        Icon(tvIcon("shuffle"), "Shuffle: play something from here", Modifier.size(24.dp))
                    }
                }
            })
            Box(Modifier.weight(1f)) {
                LazyVerticalGrid(
                    columns = if (state.list) GridCells.Fixed(1) else GridCells.Adaptive(cellMinimum),
                    state = grid,
                    modifier = Modifier.fillMaxSize().testTag("touch:grid"),
                    contentPadding = PaddingValues(
                        start = 20.dp,
                        end = 20.dp + railWidth,
                        top = if (shortWindow) 12.dp else 20.dp,
                        bottom = if (shortWindow) 12.dp else 20.dp
                    ),
                    verticalArrangement = Arrangement.spacedBy(if (shortWindow) 12.dp else 20.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    item(key = "header", span = { GridItemSpan(maxLineSpan) }) {
                        Column(verticalArrangement = Arrangement.spacedBy(if (shortWindow) 8.dp else 12.dp)) {
                            if (person != null) {
                                Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
                                    TouchCatalogArtwork(
                                        person,
                                        state.account,
                                        false,
                                        Modifier.width(if (shortWindow) 48.dp else 112.dp).aspectRatio(if (shortWindow) 1f else 2f / 3f)
                                    )
                                    Text(
                                        person.overview?.takeIf(String::isNotBlank) ?: "Titles featuring ${person.name}",
                                        modifier = Modifier.weight(1f)
                                    )
                                }
                            }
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
                                        label = { Text(filterChipLabel(state.filters)) }
                                    )
                                }
                                if (onDisplayList != null) {
                                    IconToggleButton(
                                        checked = state.list,
                                        onCheckedChange = onDisplayList,
                                        modifier = Modifier.testTag("touch:display")
                                    ) {
                                        Icon(
                                            touchActionIcon(if (state.list) "list" else "grid"),
                                            if (state.list) "List view. Switch to grid" else "Grid view. Switch to list"
                                        )
                                    }
                                }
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
                                                    "Remove ${filterConstraintLabel(state.filters, key)}",
                                                    Modifier.size(16.dp)
                                                )
                                            }
                                        )
                                    }
                                }
                            }
                            state.preferenceStatus?.let { Text(it) }
                            TouchCatalogError(state.error ?: state.refreshError, onRetry)
                            if (state.loading && state.items.isEmpty()) TouchCatalogLoading("Loading titles…")
                            if (!state.loading && state.items.isEmpty() && state.error == null) {
                                Text(emptyGridLabel(state.parent, state.filters))
                                if (state.filters.active && onClearFilters != null) {
                                    Button(
                                        onClick = onClearFilters,
                                        modifier = Modifier.testTag("touch:clear-filters")
                                    ) { Text("Clear filters") }
                                }
                            }
                        }
                    }
                    itemsIndexed(state.items, key = { _, item -> item.id }) { _, item ->
                        if (state.list) {
                            TouchCatalogListRow(item, state.account, { onOpen(item) })
                        } else {
                            TouchCatalogCard(item, state.account, shortWindow, {
                                onOpen(item)
                            }, Modifier.fillMaxWidth(), artHeight = artHeight)
                        }
                    }
                    if (state.loading && state.items.isNotEmpty()) {
                        item(key = "progress", span = { GridItemSpan(maxLineSpan) }) { TouchCatalogLoading("Loading more titles…") }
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
internal fun touchGridCellMinimum(windowWidth: Dp, shortWindow: Boolean): Dp = when {
    shortWindow -> 160.dp
    windowWidth < TOUCH_SHELF_ADAPTIVE -> 92.dp
    else -> 120.dp
}

/** The same cell count GridCells.Adaptive arrives at, under the grid's 20 dp margins and 12 dp gaps. */
internal fun touchGridArtHeight(gridWidth: Dp, cellMinimum: Dp, heightPerWidth: Float): Dp {
    val content = gridWidth - 40.dp
    val columns = ((content + 12.dp) / (cellMinimum + 12.dp)).toInt().coerceAtLeast(1)
    val cell = (content - 12.dp * (columns - 1)) / columns
    return ceil((cell * heightPerWidth).value).dp
}

@Composable
private fun TouchCatalogSort(state: CatalogGridState, onSort: (String, Boolean) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    val options = TOUCH_LIBRARY_SORTS
    val label = options.firstOrNull { it.first == state.sortBy }?.second ?: "Title"
    // Sort and its direction are equal in rank, so they match; the menu shows its current choice to everyone.
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        Box {
            AssistChip(
                onClick = { expanded = true },
                modifier = Modifier.heightIn(min = 48.dp).testTag("touch:sort")
                    .touchMenuButton(expanded, "Show sort options", sortDirectionLabel(state.descending)) { expanded = true },
                label = {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(label)
                        Icon(touchActionIcon(if (state.descending) "arrow-down" else "arrow-up"), null, Modifier.size(18.dp))
                    }
                },
                trailingIcon = { Icon(touchActionIcon("chevron-down"), contentDescription = null, modifier = Modifier.size(18.dp)) }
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
                        modifier = Modifier.heightIn(min = 48.dp).semantics { stateDescription = if (current) "Selected" else "" }
                    )
                }
                listOf(false to "Ascending", true to "Descending").forEach { (descending, title) ->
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
    val episode = app.pictureshow.core.detailPlayItem(season.copy(type = "Season"), emptyList(), state.episodes) ?: return null
    return season to episode
}

internal fun touchDetailPlayItem(state: CatalogDetailState): MediaItem? {
    if (state.playbackPending || state.loading || state.error != null && state.item == null) return null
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
    onPlayOnTv: (MediaItem, Boolean) -> Unit = { _, _ -> },
    onPlayNext: (MediaItem) -> Unit = {},
    onAddToQueue: (MediaItem) -> Unit = {},
    origin: MediaItem? = null,
    onPlayedRequest: () -> Unit = {},
    onDownload: ((MediaItem, String?, String?) -> Unit)? = null,
    offerTvQueue: Boolean = true,
    download: TouchDetailDownload? = null,
    /** Trailers, Extras and More like this (CAT-30..32): they arrive after the page and never hold it. */
    discovery: List<DiscoveryRow> = emptyList(),
    onDiscovery: (DiscoveryEntry) -> Unit = {},
    /** SUB-DL: open the subtitle download dialog; null hides Find subtitles. */
    onSubtitleDownload: ((MediaItem) -> Unit)? = null
) {
    val page = rememberTouchDetailPresentation(
        state,
        origin,
        onPlayed,
        onFavorite,
        onRetry,
        onPlay,
        onPlayOnTv,
        onPlayNext,
        onAddToQueue,
        onPlayedRequest,
        offerTvQueue,
        download?.local,
        download?.server ?: app.pictureshow.core.offline.OfflineServerReach.unknown
    )
    // Back abandons at once, before the navigation transition has released this composition.
    val leave = {
        page.abandon()
        onBack()
    }
    BackHandler(onBack = leave)
    val item = page.header
    val shortWindow = isShortTouchWindow()
    val density = LocalDensity.current
    var bandHeight by remember { mutableIntStateOf(0) }
    // The same top as a library page, so Back doesn't shift between screens.
    val pageTop = if (shortWindow) 12.dp else 20.dp
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val pageHeight = maxHeight
        val list = rememberLazyListState()
        val startDownload: () -> Unit = {
            item?.let {
                val season = if (it.type == "Season") it else state.seasons.firstOrNull { season -> season.id == state.selectedSeasonId }
                onDownload?.invoke(it, season?.id, season?.name)
            }
        }
        val downloadOffered = item != null && download?.offline == null && onDownload != null && offlineOffersDownload(item)
        val findSubtitles: (() -> Unit)? = onSubtitleDownload
            ?.takeIf { item != null && subtitleDownloadOffered(item.type) && !item.isMissing }
            ?.let { find -> { item?.let(find) } }
        val heroPage = item != null && item.type in TOUCH_PLAYABLE_DETAILS && !shortWindow && maxWidth < TOUCH_HERO_MAX_WIDTH
        // One height whatever art there is: a card can open this page before the read that names its art, and nothing may move.
        val heroHeight = if (heroPage) touchHeroHeight(maxWidth, pageHeight) else 0.dp
        if (heroPage) {
            TouchDetailHeroArt(requireNotNull(item), state.account, list, heroHeight, state.loading)
            TouchDetailHeroStrip(list, heroHeight)
        }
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
                Column(Modifier.padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    // A phone's actions, held either way up.
                    val phoneActions: @Composable () -> Unit = {
                        TouchDetailHeroActions(
                            page.actions,
                            startDownload.takeIf { downloadOffered },
                            !state.busy && !state.loading,
                            findSubtitles,
                            !state.loading
                        )
                    }
                    if (heroPage && item != null) {
                        val show = discovery.firstOrNull { it.key == "season" }?.entries?.firstOrNull()
                        TouchDetailHeroTitle(item, state.account, heroHeight - pageTop, leave, show?.let { { onDiscovery(it) } })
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
                        // An importer's id in place of a summary ("vid:v12044gd…") is left out, as on TV.
                        app.pictureshow.core.nextCardOverview(item.overview)?.let { TouchDetailSummary(it) }
                        TouchDetailGenresAndAdditions(item, page.additions)
                        return@Column
                    }
                    TouchBack(leave)
                    if (item != null) {
                        BoxWithConstraints {
                            val information: @Composable () -> Unit = {
                                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                    Text(
                                        app.pictureshow.core.episodeTitle(item),
                                        style = MaterialTheme.typography.headlineMedium,
                                        fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold,
                                        modifier = Modifier.semantics { heading() }
                                    )
                                    if (item.type ==
                                        "Episode"
                                    ) {
                                        Text(listOfNotNull(item.seriesName, app.pictureshow.core.episodeCode(item)).joinToString(" · "))
                                    }
                                    touchDetailFacts(item).takeIf(String::isNotBlank)?.let {
                                        Text(it, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                    if (item.type in listOf("Movie", "Episode", "Video", "Series", "Season")) {
                                        if (shortWindow) phoneActions() else TouchDetailActionGrid(page.actions)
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
                                        val downloadButton: (@Composable (Modifier) -> Unit)? =
                                            if (downloadOffered) {
                                                { modifier ->
                                                    OutlinedButton(
                                                        onClick = startDownload,
                                                        enabled = !state.busy && !state.loading,
                                                        modifier = modifier.heightIn(min = 48.dp).testTag("touch:detail:download")
                                                    ) { Text("Download") }
                                                }
                                            } else {
                                                null
                                            }
                                        val subtitlesButton: (@Composable (Modifier) -> Unit)? =
                                            if (findSubtitles != null) {
                                                { modifier ->
                                                    OutlinedButton(
                                                        onClick = findSubtitles,
                                                        enabled = !state.loading,
                                                        modifier = modifier.heightIn(min = 48.dp).testTag("touch:detail:subtitles")
                                                    ) { Text(androidx.compose.ui.res.stringResource(R.string.subtitle_find_action)) }
                                                }
                                            } else {
                                                null
                                            }
                                        if (!shortWindow) TouchDetailMoreActions(downloadButton, subtitlesButton)
                                    }
                                    // An importer's id in place of a summary ("vid:v12044gd…") is left out, as on TV.
                                    app.pictureshow.core.nextCardOverview(item.overview)?.let { Text(it, Modifier.widthIn(max = 640.dp)) }
                                    TouchDetailGenresAndAdditions(item, page.additions)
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
            val nextUp = state.nextUp.filter { playing == null || it.id != playing.id }
            if (item?.type == "Series" && nextUp.isNotEmpty() && playing != null) {
                item(key = "next") { TouchCatalogShelf("Next up", nextUp, state.account, true, onOpen = onOpen) }
            }
            if (item?.type == "Series" && state.seasons.isNotEmpty()) {
                item(key = "seasons") {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        TouchCatalogHeading("Seasons", Modifier.padding(horizontal = 20.dp), section = true)
                        val chips = rememberLazyListState()
                        // A show opens on the viewer's own season, which can be far along the row: its chip comes into view.
                        LaunchedEffect(state.selectedSeasonId, state.seasons.size) {
                            val index = state.seasons.indexOfFirst { it.id == state.selectedSeasonId }
                            val window = chips.layoutInfo
                            val whole = window.visibleItemsInfo.any {
                                it.index == index && it.offset >= 0 && it.offset + it.size <= window.viewportEndOffset
                            }
                            if (index >= 0 && !whole) chips.scrollToItem(index)
                        }
                        LazyRow(
                            state = chips,
                            contentPadding = PaddingValues(horizontal = 20.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            items(state.seasons, key = MediaItem::id) { season ->
                                FilterChip(
                                    selected = season.id == state.selectedSeasonId,
                                    onClick = { onSeason(season) },
                                    label = { Text(season.name) },
                                    modifier = Modifier.heightIn(min = 48.dp)
                                )
                            }
                        }
                    }
                }
            }
            if (item?.type in listOf("Series", "Season")) {
                // Play the chosen season: its first episode the library has and the viewer hasn't finished, resumed from its
                // saved point (as Jellyfin plays a season; CAT-06, CAT-21). The page's own Play covers the season it is in.
                val seasonPlay = touchSeasonPlay(state)?.takeIf { (season, episode) ->
                    episode.id != playing?.id && season.id != playing?.seasonId
                }
                touchEpisodeList(episodeList, state.account, episodeColumns, seasonPlay, { onPlay(it, resumesOnPress(it)) }, onOpen)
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
                item(key = "empty") { Text("No episodes are available.", modifier = Modifier.padding(horizontal = 20.dp)) }
            }
            // Trailers and extras sit with the title they belong to; More like this leads away from it, so it comes last.
            val discoveryShown = if (state.loading || state.error != null) emptyList() else discovery
            discoveryShown.filter {
                it.key != "similar"
            }.forEach { row -> item(key = row.key) { TouchDiscoveryShelf(row, state.account, onDiscovery) } }
            // Episodes come first on every width: on a series page they are what the viewer came for.
            // The frozen header can be a route card, which has no credits: the fresh read's credits still appear.
            val people = (state.item ?: item)?.people.orEmpty().filter { it.id.isNotBlank() }.distinctBy(MediaPerson::id)
            if (people.isNotEmpty()) {
                item(key = "people") {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        TouchCatalogHeading("Cast & crew", Modifier.padding(horizontal = 20.dp), section = true)
                        LazyRow(
                            state = rememberLazyListState(),
                            contentPadding = PaddingValues(horizontal = 20.dp),
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            items(people, key = MediaPerson::id) { person ->
                                val linkedItem = person.touchPersonItem()
                                val credit = app.pictureshow.core.personCredit(person)
                                Card(
                                    onClick = { onOpen(linkedItem) },
                                    modifier = Modifier.width(136.dp).heightIn(min = 48.dp)
                                        .testTag("touch:person:${person.id}").semantics(mergeDescendants = true) {
                                            contentDescription = listOfNotNull(person.name, credit).joinToString(", ")
                                        },
                                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)
                                ) {
                                    TouchCatalogArtwork(linkedItem, state.account, false, Modifier.fillMaxWidth().aspectRatio(2f / 3f))
                                    Column(
                                        Modifier.padding(12.dp).clearAndSetSemantics {},
                                        verticalArrangement = Arrangement.spacedBy(4.dp)
                                    ) {
                                        Text(
                                            person.name,
                                            style = MaterialTheme.typography.titleSmall,
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        if (credit != null) {
                                            Text(
                                                credit,
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
            discoveryShown.filter {
                it.key == "similar"
            }.forEach { row -> item(key = row.key) { TouchDiscoveryShelf(row, state.account, onDiscovery) } }
        }
        // Both overlays have no layout footprint: status and failure cannot move the action under a finger.
        page.status?.let { status ->
            // Level with Back, whatever the wrap, so it reads as the page's state and not as a stray pill.
            Box(
                // Saving or reading on its own is drawn as nothing, as on TV: it stays readable to a screen reader.
                Modifier.align(Alignment.TopEnd).alpha(if (page.statusPassive) 0f else 1f).padding(top = pageTop, end = 20.dp)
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
        val failure = page.failure ?: page.writeFailure?.let { "Change failed. $it" }
        if (failure != null) {
            val retrying = page.recovery && page.retryWorking
            val retryTag = if (page.recovery) "touch:detail:retry" else "touch:detail:write-retry"
            // A floating card: where it overlaps the page it reads as deliberate. Retry stays pinned while a long reason scrolls.
            Surface(
                Modifier.align(Alignment.BottomCenter).widthIn(max = 720.dp).fillMaxWidth().onSizeChanged { bandHeight = it.height }
                    .padding(12.dp).heightIn(max = pageHeight * 0.5f).testTag("touch:detail:recovery"),
                color = MaterialTheme.colorScheme.surfaceContainerHighest,
                shape = RoundedCornerShape(12.dp)
            ) {
                Row(
                    Modifier.padding(start = 16.dp, end = 12.dp, top = 8.dp, bottom = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text(
                        when {
                            page.recovery && page.localPlay && !retrying -> failure.trimEnd() + " Your download still plays."
                            page.recovery -> detailReadBandText(retrying, failure)
                            else -> failure
                        },
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.weight(1f).verticalScroll(rememberScrollState())
                            .testTag(if (page.recovery) "touch:detail:read-error" else "touch:detail:write-error")
                    )
                    val retryModifier = Modifier.heightIn(min = 48.dp).testTag(retryTag).semantics {
                        if (page.recovery) {
                            stateDescription = if (retrying) "Loading item. Please wait." else detailRetryDescription(failure)
                        }
                    }
                    val retryLabel = if (retrying) "Retrying…" else "Retry"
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
 * One primary, the pair that changes this title's state, and the TV's actions gathered behind one control, so the
 * title and overview stay near the top. Every cell is as tall as its longest wording: pending, requested and fresh
 * labels never reflow it.
 */
@Composable
private fun TouchDetailActionGrid(actions: List<TouchDetailAction>) {
    val primary = actions.first { it.target == "primary" }
    val fromStart = actions.firstOrNull { it.target == "from-start" }?.takeIf(TouchDetailAction::visible)
    val played = actions.first { it.target == "played" }
    val favorite = actions.first { it.target == "favorite" }
    val tv = actions.filter { it.target in TOUCH_TV_ACTIONS }
    val cell = Modifier.fillMaxHeight()
    BoxWithConstraints(Modifier.fillMaxWidth().testTag("touch:detail:actions")) {
        // Five cells only with the room to hold "Resume from 0:35" on a line; a portrait tablet's 640 dp doesn't.
        if (maxWidth >= 720.dp) {
            Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(Modifier.weight(2f).fillMaxHeight(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TouchDetailActionButton(primary, cell.weight(1f))
                    fromStart?.let { TouchDetailActionButton(it, cell.weight(1f)) }
                }
                TouchDetailActionButton(played, cell.weight(1f))
                TouchDetailActionButton(favorite, cell.weight(1f))
                TouchDetailTvActions(tv, cell.weight(1f))
            }
        } else {
            val threeAcross = maxWidth >= TOUCH_DETAIL_THREE_ACROSS
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TouchDetailActionButton(primary, cell.weight(1f))
                    fromStart?.let { TouchDetailActionButton(it, cell.weight(1f)) }
                }
                // A tablet's column holds the three secondary cells on one line, so the overview stays in the first screen.
                if (threeAcross) {
                    Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TouchDetailActionButton(played, cell.weight(1f))
                        TouchDetailActionButton(favorite, cell.weight(1f))
                        TouchDetailTvActions(tv, cell.weight(1f))
                    }
                } else {
                    Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TouchDetailActionButton(played, cell.weight(1f))
                        TouchDetailActionButton(favorite, cell.weight(1f))
                    }
                    TouchDetailTvActions(tv, Modifier.fillMaxWidth(), centerOnButton = true)
                }
            }
        }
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
    item.officialRating,
    item.communityRating?.let(::communityRatingLabel),
    runtimeLabel(item.runTimeTicks).takeIf(String::isNotBlank)
).joinToString(" · ")

@Composable
private fun TouchDetailGenresAndAdditions(item: MediaItem, additions: List<String>) {
    if (item.genres.isNotEmpty()) Text(item.genres.joinToString(" · "), color = MaterialTheme.colorScheme.onSurfaceVariant)
    if (additions.isNotEmpty()) {
        Text("More details", style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
        additions.forEach { Text(it) }
    }
}

/**
 * A phone's Play line. Play from start takes what its words need and Play the rest, so both stay on one line; every
 * wording is at most two short lines, which the row's height already holds, so no state moves what is below.
 */
@Composable
internal fun TouchDetailPlayRow(primary: TouchDetailAction, fromStart: TouchDetailAction?) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val half = (maxWidth - 8.dp) / 2
        Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            val cell = Modifier.fillMaxHeight().heightIn(min = 52.dp)
            TouchDetailActionButton(primary.copy(reserve = listOf("Play when ready")), cell.weight(1f), compact = true)
            fromStart?.let {
                val wordings = listOf("Play from start when ready", "Start requested", "Start unavailable")
                TouchDetailActionButton(it.copy(reserve = wordings, requested = false), cell.widthIn(max = half), compact = true)
            }
        }
    }
}

/**
 * Download and Find subtitles share a line where the column has the room, each as wide as its words: stretched over a
 * tablet's column, Download alone was the widest thing on the page. On a phone each keeps its own line.
 */
@Composable
private fun TouchDetailMoreActions(download: (@Composable (Modifier) -> Unit)?, subtitles: (@Composable (Modifier) -> Unit)?) {
    if (download == null && subtitles == null) return
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        if (maxWidth >= TOUCH_DETAIL_TWO_ACROSS) {
            Row(
                Modifier.fillMaxWidth().height(IntrinsicSize.Min).testTag("touch:detail:more-actions"),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                val cell = Modifier.widthIn(min = TOUCH_DETAIL_MORE_MIN).fillMaxHeight()
                download?.invoke(cell)
                subtitles?.invoke(cell)
            }
        } else {
            Column(Modifier.testTag("touch:detail:more-actions"), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                download?.invoke(Modifier.fillMaxWidth())
                subtitles?.invoke(Modifier.fillMaxWidth())
            }
        }
    }
}

/** Room for Mark unwatched, Favorite and Play on TV side by side, each with its icon or chevron. */
internal val TOUCH_DETAIL_THREE_ACROSS = 560.dp

/** Room for Download and Find subtitles side by side. */
internal val TOUCH_DETAIL_TWO_ACROSS = 440.dp
private val TOUCH_DETAIL_MORE_MIN = 176.dp

internal val TOUCH_TV_ACTIONS = setOf("on-tv", "play-next", "add-to-queue", "on-tv-start")

/** State on its own quiet line, so a whole grid of "when ready" matches. A reader gets the one wording, unchanged. */
@Composable
private fun TouchDetailWording(wording: String, modifier: Modifier = Modifier, spoken: Boolean = true) {
    val name = wording.removeSuffix(" when ready")
    Column(
        modifier.clearAndSetSemantics { if (spoken) text = AnnotatedString(wording) },
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(name, textAlign = TextAlign.Center)
        if (name != wording) {
            Text(
                "when ready",
                style = MaterialTheme.typography.labelSmall,
                textAlign = TextAlign.Center,
                color = LocalContentColor.current.copy(alpha = 0.8f)
            )
        }
    }
}

@Composable
private fun TouchDetailReservedWording(label: String, reserve: List<String>) {
    Box(contentAlignment = Alignment.Center) {
        reserve.forEach { wording -> TouchDetailWording(wording, Modifier.alpha(0f), spoken = false) }
        TouchDetailWording(label)
    }
}

@Composable
private fun TouchDetailActionButton(action: TouchDetailAction, modifier: Modifier, compact: Boolean = false) {
    val icon = action.icon ?: "check".takeIf { action.requested }
    val content: @Composable RowScope.() -> Unit = {
        // The reserve is measured beside an icon's width, so a check arriving cannot wrap the label and move the row.
        Box(contentAlignment = Alignment.Center) {
            action.reserve.forEach { wording ->
                TouchDetailWording(wording, Modifier.alpha(0f).padding(start = if (compact) 0.dp else 24.dp), spoken = false)
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (icon != null) {
                    Icon(touchActionIcon(icon), contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                }
                TouchDetailWording(action.label)
            }
        }
    }
    val sized = modifier.heightIn(min = 48.dp).testTag("touch:detail:${action.target}").semantics {
        action.state?.let { stateDescription = it }
    }
    val padding = PaddingValues(horizontal = if (compact) 8.dp else 12.dp, vertical = 8.dp)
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
            border = touchOutlineBorder(action.enabled),
            colors = ButtonDefaults.outlinedButtonColors(disabledContentColor = disabledLabel),
            content = content
        )
    }
}

private val TOUCH_CHEVRON_END = 16.dp

/** The chevron and the gap before it. */
private val TOUCH_CHEVRON_ROOM = 22.dp

/** A button that opens a menu says so: a reader hears whether it is open and what a double tap will do. */
internal fun Modifier.touchMenuButton(expanded: Boolean, openLabel: String, statePrefix: String? = null, open: () -> Unit) = semantics {
    stateDescription = listOfNotNull(statePrefix, if (expanded) "Expanded" else "Collapsed").joinToString(", ")
    onClick(label = openLabel) {
        open()
        true
    }
}

/** The TV's four actions behind one control. Its wording follows whichever request was accepted. */
@Composable
private fun TouchDetailTvActions(actions: List<TouchDetailAction>, modifier: Modifier, centerOnButton: Boolean = false) {
    var expanded by remember { mutableStateOf(false) }
    val lead = actions.firstOrNull(TouchDetailAction::requested) ?: actions.first()
    val enabled = actions.any(TouchDetailAction::enabled)
    val density = LocalDensity.current
    var buttonWidth by remember { mutableStateOf(0.dp) }
    Box(modifier.onSizeChanged { buttonWidth = with(density) { it.width.toDp() } }) {
        OutlinedButton(
            onClick = { expanded = true },
            enabled = enabled,
            modifier = Modifier.fillMaxWidth().fillMaxHeight().heightIn(min = 48.dp).testTag("touch:detail:tv")
                .touchMenuButton(expanded, "Show TV actions") { expanded = true },
            // On a line of its own the label balances the chevron, so it shares a centre with Play above. A narrow cell can't spare that.
            contentPadding = PaddingValues(
                start = if (centerOnButton) TOUCH_CHEVRON_END + TOUCH_CHEVRON_ROOM else 12.dp,
                end = TOUCH_CHEVRON_END,
                top = 8.dp,
                bottom = 8.dp
            ),
            border = touchOutlineBorder(enabled),
            colors = ButtonDefaults.outlinedButtonColors(disabledContentColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f))
        ) {
            // The wording takes what's left, so the chevron stays at the button's end whatever it says.
            Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                // Room for "from start" too: that action arrives with a resume point, and must not grow the button then.
                val fromStart = "Play on TV from start"
                TouchDetailReservedWording(
                    lead.label,
                    actions.flatMap(TouchDetailAction::reserve) + listOf("$fromStart when ready", "$fromStart requested")
                )
            }
            Spacer(Modifier.width(TOUCH_CHEVRON_ROOM - 18.dp))
            Icon(
                touchActionIcon("chevron-down"),
                contentDescription = null,
                modifier = Modifier.size(18.dp).testTag("touch:detail:tv:chevron")
            )
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }, modifier = Modifier.width(buttonWidth)) {
            actions.forEach { action -> TouchTvMenuItem(action) { expanded = false } }
        }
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
    onOpen: (MediaItem) -> Unit
) {
    val shortWindow = isShortTouchWindow()
    val shelf = rememberLazyListState()
    if (fromStartOnNewFirst) ShowWatchingFromStart(shelf, items.map(MediaItem::id))
    Column(verticalArrangement = Arrangement.spacedBy(if (shortWindow) 8.dp else 12.dp)) {
        if (onTitle == null) {
            TouchCatalogHeading(title, Modifier.padding(horizontal = 20.dp), section = true)
        } else {
            // The whole row is the target, 48 dp high, as a list header with an action is.
            Row(
                Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("touch:shelf-link:$title")
                    .clickable(onClickLabel = "Open $title", role = Role.Button, onClick = onTitle)
                    .padding(horizontal = 20.dp),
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
                if (wide) 244.dp else 136.dp
            }
            val width = touchShelfCardWidth(maxWidth, minimum, items.size)
            LazyRow(
                state = shelf,
                contentPadding = PaddingValues(horizontal = TOUCH_SHELF_EDGE),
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
                        artworkUrl = artworkUrl(item)
                    )
                }
            }
        }
    }
}

private val TOUCH_SHELF_EDGE = 20.dp
private val TOUCH_SHELF_GAP = 12.dp

/** A tablet-wide row, where a phone's fixed card would leave the row's end empty. */
internal val TOUCH_SHELF_ADAPTIVE = 600.dp

/**
 * A row's card width. A phone keeps [minimum]. A wider row fits as many cards as [minimum] allows: a row with more
 * cards than that shows a quarter of the next one, so it reads as scrollable; a shorter row stretches its cards to fill
 * the width, up to half again their size, so three cards don't sit in the first half of a tablet.
 */
internal fun touchShelfCardWidth(rowWidth: Dp, minimum: Dp, count: Int): Dp {
    if (rowWidth < TOUCH_SHELF_ADAPTIVE || count <= 0) return minimum
    val usable = rowWidth - TOUCH_SHELF_EDGE * 2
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
    artworkUrl: String? = null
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
    }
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
internal fun TouchCatalogLoading(label: String) {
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
            Text("Watch downloads")
        }
        TextButton(onClick = onRetry, modifier = Modifier.heightIn(min = 48.dp).testTag("home:retry")) { Text("Retry") }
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
                    TextButton(onClick = onWatchDownloads, modifier = Modifier.heightIn(min = 48.dp)) { Text("Watch downloads") }
                }
                TextButton(onClick = onHeaderSettings, modifier = Modifier.heightIn(min = 48.dp)) { Text("Custom headers") }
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
                        Text("Watch downloads")
                    }
                }
                TextButton(onClick = onRetry, modifier = Modifier.heightIn(min = 48.dp).testTag("home:retry")) { Text("Retry") }
            }
        }
    }
}

@Composable
internal fun TouchCatalogError(message: String?, onRetry: () -> Unit) {
    if (message != null) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(message, color = MaterialTheme.colorScheme.error, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
            TextButton(onClick = onRetry, modifier = Modifier.heightIn(min = 48.dp)) { Text("Retry") }
        }
    }
}

/** AUTH-10 on phones: who is signed in, Switch user, and Sign out after a question that starts on Cancel. */
@Composable
private fun TouchAccountMenu(user: String, server: String, busy: Boolean, onSwitchUser: () -> Unit, onSignOut: () -> Unit) {
    var open by remember { mutableStateOf(false) }
    var confirm by rememberSaveable { mutableStateOf(false) }
    Box {
        Box(
            Modifier.size(48.dp).clip(androidx.compose.foundation.shape.CircleShape)
                .clickable(enabled = !busy, onClickLabel = "Account") { open = true }
                .semantics { contentDescription = "Account: $user" }
                .testTag("touch:account"),
            contentAlignment = Alignment.Center
        ) {
            Box(
                Modifier.size(34.dp)
                    .background(MaterialTheme.colorScheme.secondaryContainer, androidx.compose.foundation.shape.CircleShape),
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
                Text("Signed in on $server", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            DropdownMenuItem(
                text = { Text("Switch user") },
                onClick = {
                    open = false
                    onSwitchUser()
                },
                modifier = Modifier.testTag("touch:account:switch-user")
            )
            DropdownMenuItem(
                text = { Text("Sign out") },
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
                ) { Text("Sign out") }
            },
            dismissButton = {
                TextButton(onClick = { confirm = false }, modifier = Modifier.heightIn(min = 48.dp)) { Text("Cancel") }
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
