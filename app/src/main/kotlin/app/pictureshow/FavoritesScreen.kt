/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.tv.material3.Button
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import app.pictureshow.core.Account
import app.pictureshow.core.BrowseQuery
import app.pictureshow.core.ClientResult
import app.pictureshow.core.HomeRow
import app.pictureshow.core.LibraryFilters
import app.pictureshow.core.MediaItem
import app.pictureshow.core.heroLogo
import app.pictureshow.core.homeHeroShowsFacts
import app.pictureshow.core.homeHeroSummary
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** State for the top-level Favorites destination (View 26). */
data class FavoritesState(val rows: List<HomeRow> = emptyList(), val loading: Boolean = true, val error: String? = null)

/** Loads the signed-in viewer's favorite movies, shows, episodes and people, refreshing on return and mutations. */
class FavoritesViewModel(val account: Account, private val session: CatalogSession) : ViewModel() {
    private val mutableState = MutableStateFlow(FavoritesState())
    val state = mutableState.asStateFlow()
    private var job: Job? = null
    private val readLifecycle = app.pictureshow.core.DetailReadLifecycle()

    init {
        load()
        viewModelScope.launch {
            var revision = session.changes.value.revision
            session.changes.collect { changes ->
                if (changes.revision != revision) {
                    revision = changes.revision
                    load(silent = true)
                }
            }
        }
    }

    fun resumed() {
        if (readLifecycle.resumed()) load(silent = true)
    }

    fun retry() = load(silent = false)

    private fun load(silent: Boolean = false) {
        job?.cancel()
        if (!silent || state.value.rows.isEmpty()) {
            mutableState.update { it.copy(loading = it.rows.isEmpty(), error = null) }
        }
        val favFilter = LibraryFilters(favorite = true)
        job = viewModelScope.launch {
            coroutineScope {
                val movies = async {
                    session.call(account) {
                        items(account, BrowseQuery("", includeItemTypes = "Movie", recursive = true, limit = 60, filters = favFilter))
                    }
                }
                val shows = async {
                    session.call(account) {
                        items(account, BrowseQuery("", includeItemTypes = "Series", recursive = true, limit = 60, filters = favFilter))
                    }
                }
                val episodes = async {
                    session.call(account) {
                        items(account, BrowseQuery("", includeItemTypes = "Episode", recursive = true, limit = 60, filters = favFilter))
                    }
                }
                val people = async { session.call(account) { favoritePeople(account, limit = 60) } }
                val m = movies.await()
                val s = shows.await()
                val e = episodes.await()
                val p = people.await()
                val built = buildList {
                    (m as? ClientResult.Success)?.value?.items?.takeIf { it.isNotEmpty() }?.let {
                        add(HomeRow("fav:movies", "Movies", it))
                    }
                    (s as? ClientResult.Success)?.value?.items?.takeIf { it.isNotEmpty() }?.let {
                        add(HomeRow("fav:shows", "TV Shows", it))
                    }
                    (e as? ClientResult.Success)?.value?.items?.takeIf { it.isNotEmpty() }?.let {
                        add(HomeRow("fav:episodes", "Episodes", it, wide = true))
                    }
                    (p as? ClientResult.Success)?.value?.items?.takeIf { it.isNotEmpty() }?.let {
                        add(HomeRow("fav:people", "People", it))
                    }
                }
                val failures = listOf(m, s, e, p).filterIsInstance<ClientResult.Failure>()
                mutableState.update { current ->
                    current.copy(
                        rows = if (built.isNotEmpty() || failures.isEmpty()) built else current.rows,
                        loading = false,
                        error = if (built.isEmpty() && failures.size == 4) failures.first().error.message else null
                    )
                }
            }
        }
    }
}

/** View 26: Favorites destination opened from the TV navigation rail. */
@Composable
internal fun TvFavoritesScreen(vm: FavoritesViewModel, onOpen: (MediaItem) -> Unit) {
    val state by vm.state.collectAsStateWithLifecycle()
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { vm.resumed() }
    TvFavoritesContent(vm.account, state, onOpen, vm::retry)
}

@Composable
internal fun TvFavoritesContent(account: Account, state: FavoritesState, onOpen: (MediaItem) -> Unit, onRetry: () -> Unit) {
    // HOME-29: the hero changes as one unit — the title and the backdrop read the same switch.
    val hero = rememberHeroSwitchState()
    HeroSwitchEffects(hero, account)
    // The card the viewer is on, remembered across the page rebuilding when they come back from a detail page.
    var savedFocus by rememberSaveable { mutableStateOf<String?>(null) }
    // Where that card sat (row, card), so a card gone by the time the page is back (unfavorited on its detail page)
    // gives way to the one now in its place.
    var savedRow by rememberSaveable { mutableIntStateOf(0) }
    var savedItem by rememberSaveable { mutableIntStateOf(0) }
    val firstKey = state.rows.firstOrNull()?.let { row -> row.items.firstOrNull()?.let { "${row.key}/${it.id}" } }
    // The card a restore focuses; until the switch shows a hero the page draws it, so the first frame describes it.
    val restoreKey = savedFocus?.let { shelfRestoreTarget(state.rows, it, savedRow, savedItem) } ?: firstKey
    val fallback = shelfHero(state.rows, restoreKey)
    val heroShown = hero.shown?.let { shown ->
        state.rows.firstNotNullOfOrNull { row -> row.items.firstOrNull { it.id == shown.id } } ?: shown
    }
        ?: fallback
    val firstFocus = remember { FocusRequester() }
    val restore = remember { FocusRequester() }
    var initialFocused by remember { mutableStateOf(false) }
    // While the page brings back a saved card, focus landing elsewhere by default must not take the saved card's place.
    var restoring by remember { mutableStateOf(savedFocus != null) }
    val list = rememberLazyListState()
    // The card a restore is reaching for: its shelf scrolls it into view so it is composed and can take focus.
    var restoreTo by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(state.rows.isNotEmpty(), state.error) {
        if (initialFocused || !(state.rows.isNotEmpty() || state.error != null)) return@LaunchedEffect

        // Brings the card's row and the card itself into the page (a card off the end of its shelf isn't composed and
        // can't take focus), then asks it for focus.
        suspend fun focusCard(key: String?): Boolean {
            val rowIndex = state.rows.indexOfFirst { row -> row.items.any { "${row.key}/${it.id}" == key } }
            if (key == null || rowIndex < 0) return false
            if (list.layoutInfo.visibleItemsInfo.none { it.index == rowIndex }) list.scrollToItem(rowIndex)
            restoreTo = key
            try {
                return requestFocusWithin(restore)
            } finally {
                restoreTo = null
            }
        }
        initialFocused = if (state.rows.isNotEmpty()) {
            // Coming back from a detail page, focus belongs to the card the viewer left (or the one now in its place),
            // wherever it sits. A page with nothing focused is worse than the wrong card: failing that card, the first.
            focusCard(restoreKey) || focusCard(firstKey)
        } else {
            requestFocusWithin(firstFocus)
        }
        restoring = false
    }
    val compactHero = LocalDensity.current.fontScale > 1.15f
    Box(Modifier.fillMaxSize().background(CatalogBackground).testTag("favorites")) {
        if (heroShown != null) {
            HeroBackdrop(
                heroShown,
                account,
                CatalogBackground,
                Modifier.align(Alignment.TopEnd).fillMaxWidth(0.74f).fillMaxHeight(0.8f),
                settleMillis = 0,
                readyMillis = HERO_SWITCH_READY_MILLIS,
                fadeMillis = HERO_SWITCH_FADE_MILLIS,
                switch = hero
            )
        }
        BrowseClockOverlay()
        Column(Modifier.fillMaxSize().padding(top = 24.dp)) {
            Text(
                "Favorites",
                style = MaterialTheme.typography.headlineLarge,
                modifier = Modifier.padding(horizontal = 48.dp).semantics { heading() }.testTag("favorites:heading")
            )
            when {
                state.loading && state.rows.isEmpty() -> Box(Modifier.padding(horizontal = 48.dp, vertical = 24.dp)) {
                    Text("Loading favorites…", color = CatalogMuted)
                }
                state.error != null && state.rows.isEmpty() -> Column(
                    Modifier.padding(horizontal = 48.dp, vertical = 24.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text(state.error, color = Color(0xFFFFCCB8))
                    Button(onClick = onRetry, modifier = Modifier.focusRequester(firstFocus).testTag("favorites:retry")) {
                        Text("Retry")
                    }
                }
                state.rows.isEmpty() -> Column(
                    Modifier.fillMaxWidth().padding(horizontal = 48.dp, vertical = 48.dp).testTag("favorites:empty"),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Icon(tvIcon("heart-outline"), contentDescription = null, tint = CatalogMuted, modifier = Modifier.size(36.dp))
                    Text("No favorites yet", style = MaterialTheme.typography.headlineSmall)
                    Text(
                        "Mark movies, shows, episodes or people as favorites from their detail page to find them here.",
                        color = CatalogMuted,
                        style = MaterialTheme.typography.bodyLarge,
                        modifier = Modifier.widthIn(max = 560.dp)
                    )
                }
                else -> {
                    if (heroShown != null) {
                        Box(
                            Modifier
                                .fillMaxWidth()
                                .height(if (compactHero) 96.dp else 172.dp)
                                .padding(start = 48.dp, end = 48.dp, top = 8.dp)
                                .clipToBounds(),
                            contentAlignment = Alignment.TopStart
                        ) {
                            HeroTitleBlock(
                                item = heroShown,
                                account = account,
                                summaryLines = if (compactHero) 0 else 2,
                                logoHeight = if (compactHero) 36.dp else 52.dp,
                                subtitle = heroSubtitle(heroShown).takeUnless { compactHero },
                                compact = compactHero,
                                summary = homeHeroSummary(heroShown),
                                titleMaxLines = 1,
                                showFacts = homeHeroShowsFacts(heroShown, System.currentTimeMillis()),
                                logoReady = heroLogo(heroShown)?.let { hero.image(it) } != null,
                                switch = hero,
                                modifier = Modifier.fillMaxWidth(.56f)
                            )
                        }
                    }
                    LazyColumn(
                        state = list,
                        modifier = Modifier.weight(1f).fillMaxWidth(),
                        contentPadding = PaddingValues(top = 8.dp, bottom = 28.dp),
                        verticalArrangement = Arrangement.spacedBy(16.dp)
                    ) {
                        itemsIndexed(state.rows, key = { _, row -> row.key }) { rowIndex, row ->
                            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text(
                                    row.title,
                                    style = MaterialTheme.typography.titleLarge,
                                    modifier = Modifier.padding(horizontal = 48.dp).semantics { heading() }
                                )
                                val rowState = rememberLazyListState()
                                LaunchedEffect(restoreTo) {
                                    val target = restoreTo ?: return@LaunchedEffect
                                    val index = row.items.indexOfFirst { "${row.key}/${it.id}" == target }
                                    if (index >= 0) rowState.revealForRestore(index)
                                }
                                LazyRow(
                                    state = rowState,
                                    contentPadding = PaddingValues(horizontal = 48.dp, vertical = 6.dp),
                                    horizontalArrangement = Arrangement.spacedBy(16.dp)
                                ) {
                                    itemsIndexed(row.items, key = { _, item -> item.id }) { itemIndex, item ->
                                        val key = "${row.key}/${item.id}"
                                        CatalogCard(
                                            item = item,
                                            account = account,
                                            wide = row.wide,
                                            width = if (row.wide) 224.dp else 124.dp,
                                            onClick = { onOpen(item) },
                                            modifier = (if (restoreTo == key) Modifier.focusRequester(restore) else Modifier)
                                                .testTag("favorites:${row.key}:${item.id}")
                                                .onFocusChanged {
                                                    if (it.isFocused) {
                                                        hero.focus(item, fallback)
                                                        if (!restoring) {
                                                            savedFocus = key
                                                            savedRow = rowIndex
                                                            savedItem = itemIndex
                                                        }
                                                    }
                                                }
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
}
