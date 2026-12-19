/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Icon
import androidx.tv.material3.LocalContentColor
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import app.pictureshow.core.Account
import app.pictureshow.core.JUMP_LETTERS
import app.pictureshow.core.MediaItem
import app.pictureshow.core.imageUrl
import app.pictureshow.core.music.ArtistRole
import app.pictureshow.core.music.MusicListState
import app.pictureshow.core.music.MusicSection
import app.pictureshow.core.music.MusicSort
import app.pictureshow.core.music.albumArtistLine
import app.pictureshow.core.music.musicHasLetters
import app.pictureshow.core.music.musicListState
import app.pictureshow.core.music.trackArtistLine
import app.pictureshow.core.music.trackIsAvailable
import kotlinx.coroutines.launch

private const val RECOMMENDED = "RECOMMENDED"
private const val GRID_COLUMNS = 6

/** What a tab holds, in words: "3,863 albums". */
private fun shelfCount(section: MusicSection, total: Int): String = when (section) {
    MusicSection.ALBUMS -> musicCount(total, "album")
    MusicSection.ALBUM_ARTISTS -> musicCount(total, "album artist")
    MusicSection.ARTISTS -> musicCount(total, "artist")
    MusicSection.SONGS -> musicCount(total, "song")
    MusicSection.GENRES -> musicCount(total, "genre")
    MusicSection.PLAYLISTS -> musicCount(total, "playlist")
    MusicSection.FAVORITES -> musicCount(total, "favorite")
}

/**
 * A music library on TV: what's new and most played first, then every album, artist and song as covers with their count,
 * an order and, beside a long list by name, its letters.
 */
@Composable
internal fun TvMusicLibrary(vm: MusicLibraryViewModel, host: MusicHost, onNow: () -> Unit = {}, onOpen: (MediaItem, ArtistRole?) -> Unit) {
    val state by vm.state.collectAsStateWithLifecycle()
    val ui by host.state.collectAsStateWithLifecycle()
    val account = state.account
    var tab by rememberSaveable { mutableStateOf(RECOMMENDED) }
    val section = MusicSection.entries.firstOrNull { it.name == tab }
    val shelf = section?.let(vm.tvBrowse::shelf)
    val tabs = remember {
        listOf(TvTabItem(RECOMMENDED, "Recommended", "music:tab:RECOMMENDED")) +
            MusicSection.entries.map { TvTabItem(it.name, it.title, "music:tab:${it.name}") }
    }
    val tabFocus = remember { (listOf(RECOMMENDED) + MusicSection.entries.map(MusicSection::name)).associateWith { FocusRequester() } }
    var sorting by remember { mutableStateOf(false) }
    var songMenu by remember { mutableStateOf<MediaItem?>(null) }
    var pickingSong by rememberSaveable { mutableStateOf<String?>(null) }
    var trouble by remember { mutableStateOf<String?>(null) }
    var opened by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(tab) { if (section == null) vm.ensureLandingLoaded() }
    LaunchedEffect(Unit) {
        // Coming back from a page, the card it was opened from takes the remote; otherwise the tabs do.
        if (!opened) {
            repeat(8) {
                withFrameNanos { }
                if (tabFocus.getValue(tab).requestIfAttached()) return@LaunchedEffect
            }
        }
    }
    val open = { item: MediaItem, role: ArtistRole? ->
        opened = true
        onOpen(item, role)
    }

    Column(Modifier.fillMaxSize().background(MusicInk).testTag("music:library")) {
        Column(
            Modifier.fillMaxWidth().padding(start = 48.dp, end = 48.dp, top = 18.dp, bottom = 2.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                MusicHeading(state.library.name, style = MusicType.title("", 32.sp))
                val said = trouble ?: state.message ?: shelf?.total?.let { shelfCount(shelf.section, it) }.orEmpty()
                Text(
                    said,
                    Modifier.weight(1f).padding(start = 6.dp, top = 6.dp).testTag("music:count"),
                    style = MusicType.facts,
                    color = if (trouble != null || state.message != null) MusicWarm else MusicSoft,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (shelf != null && shelf.sorts.size > 1) {
                    HeaderPill("Sort: ${shelf.sort.title}", touchActionIcon("sort"), "music:sort") { sorting = true }
                }
                HeaderPill("Shuffle all", tvIcon("shuffle"), "music:shuffle-all", enabled = !state.shuffling) {
                    vm.shuffleAll { tracks ->
                        account.musicPlay(tracks, null, "shuffle:${state.library.id}", "Shuffle all", shuffle = true)?.let(host::request)
                    }
                }
                if (ui.visible) {
                    val sounding = ui.outputActive && ui.queue?.paused == false
                    HeaderPill(
                        if (sounding) "Now playing" else "Paused",
                        null,
                        "music:open-now",
                        bars = sounding,
                        description = "${if (sounding) "Now playing" else "Paused"}: ${ui.current?.track?.title.orEmpty()}",
                        onClick = onNow
                    )
                }
                HomeClock(Modifier.padding(start = 10.dp))
            }
            TvTabBar(
                tabs = tabs,
                selected = tab,
                onSelect = { tab = it },
                focus = tabFocus,
                selectOnFocus = true,
                rowTag = "music:tabs"
            )
        }
        LaunchedEffect(trouble) {
            if (trouble != null) {
                kotlinx.coroutines.delay(TV_MUSIC_MESSAGE_MS * 2)
                trouble = null
            }
        }
        val toTabs = { tabFocus.getValue(tab).requestIfAttached() }
        if (shelf == null) {
            MusicLanding(vm, state, host, opened, toTabs, { songMenu = it }) { item, role -> open(item, role) }
        } else {
            key(shelf.section, shelf.order) {
                MusicShelfGrid(
                    vm.tvBrowse,
                    shelf,
                    account,
                    ui,
                    returning = opened,
                    toTabs = toTabs,
                    onSong = { index ->
                        vm.tvBrowse.songsFrom(
                            shelf,
                            index,
                            onReady = { songs ->
                                // The order is part of where it came from: the same songs sorted another way are another list.
                                account.musicPlay(
                                    songs,
                                    songs.firstOrNull(),
                                    "SONGS:${state.library.id}:${shelf.sort.by}",
                                    "Songs"
                                )?.let(host::request)
                            },
                            onFailed = { trouble = it }
                        )
                    },
                    onFavoriteSong = { song ->
                        val listed = shelf.rows.toSortedMap().values.filter { it.type == "Audio" }
                        account.musicPlay(
                            listed,
                            song,
                            "${shelf.section.name}:${state.library.id}",
                            shelf.section.title
                        )?.let(host::request)
                    },
                    onSongMenu = { songMenu = it }
                ) { item ->
                    val role = when {
                        shelf.section == MusicSection.ARTISTS -> ArtistRole.ARTIST
                        item.type == "MusicArtist" -> ArtistRole.ALBUM_ARTIST
                        else -> null
                    }
                    open(item, role)
                }
            }
        }
    }
    if (sorting && shelf != null) {
        TvSettingsChoicePicker(
            "Sort ${shelf.section.title.lowercase()}",
            shelf.sort,
            shelf.sorts,
            MusicSort::title,
            onSelect = {
                opened = false
                vm.tvBrowse.sort(shelf, it)
                sorting = false
            },
            onClose = { sorting = false }
        )
    }
    songMenu?.let { song ->
        TvMusicMenu(song.name, musicRowActions(song, account, host, open, { pickingSong = song.id }, null)) { songMenu = null }
    }
    pickingSong?.let { id -> TvPlaylistPicker(account, listOf(id)) { pickingSong = null } }
}

@Composable
private fun HeaderPill(
    label: String,
    icon: ImageVector?,
    tag: String,
    enabled: Boolean = true,
    bars: Boolean = false,
    description: String = label,
    onClick: () -> Unit
) {
    Surface(
        onClick = onClick,
        enabled = enabled,
        shape = ClickableSurfaceDefaults.shape(CircleShape),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1f),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = Color(0x24FFFFFF),
            contentColor = Color.White,
            focusedContainerColor = MusicFocus,
            focusedContentColor = MusicInk,
            pressedContainerColor = MusicFocus,
            pressedContentColor = MusicInk,
            disabledContainerColor = Color(0x14FFFFFF),
            disabledContentColor = Color.White.copy(alpha = .5f)
        ),
        modifier = Modifier.testTag(tag).semantics { contentDescription = description }
    ) {
        Row(
            Modifier.heightIn(min = 38.dp).padding(horizontal = 15.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            if (bars) MusicBars(true, LocalContentColor.current, size = 18.dp) else icon?.let { Icon(it, null, Modifier.size(19.dp)) }
            Text(label, style = MusicType.songDetail, maxLines = 1)
        }
    }
}

/** Every place in a tab, filled in as the viewer reaches it. Songs are rows; everything else is covers, six across. */
@Composable
private fun MusicShelfGrid(
    browse: TvMusicBrowse,
    shelf: TvMusicShelf,
    account: Account,
    ui: MusicUi,
    returning: Boolean,
    toTabs: () -> Boolean,
    onSong: (Int) -> Unit,
    onFavoriteSong: (MediaItem) -> Unit,
    onSongMenu: (MediaItem) -> Unit,
    onOpen: (MediaItem) -> Unit
) {
    val songs = shelf.section == MusicSection.SONGS
    val columns = if (songs) 1 else GRID_COLUMNS
    val grid = rememberLazyGridState()
    val scope = rememberCoroutineScope()
    val focus = remember { mutableMapOf<Int, FocusRequester>() }
    val letterFocus = remember { JUMP_LETTERS.associateWith { FocusRequester() } }
    var railEntry by remember { mutableStateOf<String?>(null) }
    val total = shelf.total
    val letters = shelf.letters.takeIf { musicHasLetters(shelf.section, shelf.sort) }.orEmpty()
    val names = remember(letters) { letters.map { it.letter } }
    val here = letters.lastOrNull { it.index <= shelf.place.coerceAtLeast(0) }?.letter
    val currentLetter by rememberUpdatedState(here)

    suspend fun goTo(index: Int, top: Boolean): Boolean {
        val seen = grid.layoutInfo.visibleItemsInfo.any { it.index == index }
        if (top || !seen) grid.scrollToItem(index / columns * columns)
        // Before asking for focus: the grid sends whoever comes in to this place.
        shelf.place = index
        repeat(12) {
            withFrameNanos { }
            if (focus[index]?.requestIfAttached() == true) return true
        }
        return false
    }
    LaunchedEffect(Unit) { browse.show(shelf, 0, 0) }
    LaunchedEffect(grid, total) {
        if (total == null) return@LaunchedEffect
        snapshotFlow { grid.layoutInfo.visibleItemsInfo.let { (it.firstOrNull()?.index ?: 0) to (it.lastOrNull()?.index ?: 0) } }
            .collect { (first, last) -> browse.show(shelf, first, last) }
    }
    LaunchedEffect(total != null) { if (returning && total != null && shelf.place in 0 until total) goTo(shelf.place, top = false) }
    // Back from deep in a long list is the way up to the tabs; Back there leaves.
    BackHandler(enabled = shelf.place >= columns * 2) {
        scope.launch {
            shelf.place = -1
            grid.scrollToItem(0)
            withFrameNanos { }
            toTabs()
        }
    }
    MusicShelfState(shelf) { browse.retry(shelf, shelf.place.coerceAtLeast(0)) }
    if (total == null || total == 0) return
    Box(Modifier.fillMaxSize()) {
        LazyVerticalGrid(
            GridCells.Fixed(columns),
            Modifier.fillMaxSize().testTag("music:grid").focusProperties {
                onEnter = {
                    val seen = grid.layoutInfo.visibleItemsInfo.map { it.index }
                    val target = shelf.place.takeIf { it in seen } ?: seen.firstOrNull()
                    target?.let { focus[it]?.requestFocus() }
                }
            },
            state = grid,
            contentPadding = PaddingValues(
                start = if (songs) 34.dp else 48.dp,
                end = if (letters.isEmpty()) 48.dp else 66.dp,
                top = 12.dp,
                bottom = 36.dp
            ),
            verticalArrangement = Arrangement.spacedBy(if (songs) 2.dp else 18.dp),
            horizontalArrangement = Arrangement.spacedBy(20.dp)
        ) {
            items(total, key = { it }, contentType = { if (songs) "song" else "card" }) { index ->
                val requester = remember { FocusRequester() }
                DisposableEffect(index) {
                    focus[index] = requester
                    onDispose { if (focus[index] === requester) focus.remove(index) }
                }
                val edge = Modifier.focusRequester(requester).onFocusChanged { if (it.hasFocus) shelf.place = index }
                    .onPreviewKeyEvent {
                        if (it.type != KeyEventType.KeyDown) {
                            false
                        } else if (it.key == Key.DirectionUp && index < columns) {
                            toTabs()
                        } else if (!songs && it.key == Key.DirectionRight && (index % columns == columns - 1 || index == total - 1)) {
                            (railEntry?.takeIf(names::contains) ?: currentLetter)?.let { at ->
                                railEntry = currentLetter ?: at
                                letterFocus.getValue(railEntry ?: at).requestIfAttached()
                            }
                            true
                        } else {
                            false
                        }
                    }
                val item = shelf.rows[index]
                if (songs) {
                    MusicLibrarySong(item, account, ui, edge, { onSong(index) }) { item?.let(onSongMenu) }
                } else {
                    MusicCard(item, account, edge, onHold = { item?.let(onSongMenu) ?: Unit }.takeIf { item?.type == "Audio" }) {
                        if (item?.type == "Audio") onFavoriteSong(item) else item?.let(onOpen)
                    }
                }
            }
        }
        if (letters.isNotEmpty()) {
            LetterRail(
                names,
                here,
                { railEntry },
                { railEntry = it },
                letterFocus,
                onJump = { letter ->
                    letters.firstOrNull { it.letter == letter }?.let { scope.launch { goTo(it.index, top = true) } }
                },
                onLeave = { focus[shelf.place]?.requestIfAttached() ?: false },
                modifier = Modifier.align(Alignment.CenterEnd).padding(end = 12.dp, top = 4.dp, bottom = 14.dp)
            )
        }
    }
}

@Composable
private fun MusicLibrarySong(song: MediaItem?, account: Account, ui: MusicUi, modifier: Modifier, onPlay: () -> Unit, onMenu: () -> Unit) {
    val lit = song != null && ui.current?.track?.id == song.id
    val sounding = lit && ui.outputActive && ui.queue?.paused == false
    val open = song == null || trackIsAvailable(song)
    MusicSongRow(
        title = song?.name.orEmpty(),
        tag = "music:track:${song?.id}",
        below = if (song == null) {
            " "
        } else if (open) {
            listOfNotNull(trackArtistLine(song) ?: albumArtistLine(song), song.album).filter(String::isNotBlank).joinToString(", ")
        } else {
            "Not available"
        },
        belowAlways = true,
        time = song?.runTimeTicks?.takeIf { it > 0 }?.let { formatMusicTime(it / 10_000) },
        playing = lit,
        sounding = sounding,
        enabled = open,
        onClick = { if (song != null) onPlay() },
        onHold = onMenu,
        outer = modifier,
        actions = listOf(MusicRowAction(tvIcon("more"), "More for ${song?.name.orEmpty()}", "music:more:${song?.id}", run = onMenu)),
        lead = { color ->
            Box(Modifier.padding(end = 14.dp)) {
                if (song == null) {
                    Box(Modifier.size(42.dp).background(Color.White.copy(alpha = .06f), RoundedCornerShape(6.dp)))
                } else {
                    MusicCover(imageUrl(account.server, song, 160), song.album ?: song.name, 42.dp)
                }
                if (lit) {
                    Box(Modifier.size(42.dp).background(MusicInk.copy(alpha = .66f), RoundedCornerShape(6.dp)), Alignment.Center) {
                        MusicBars(sounding, if (color == MusicInk) Color.White else color, size = 22.dp)
                    }
                }
            }
        }
    )
}

@Composable
private fun MusicShelfState(shelf: TvMusicShelf, onRetry: () -> Unit) {
    val name = shelf.section.title.lowercase()
    val words = when (musicListState(shelf.total == null && shelf.error == null, shelf.total ?: 0, shelf.error)) {
        MusicListState.LOADING -> "Loading $name…"
        MusicListState.EMPTY -> "No $name here yet."
        MusicListState.INACCESSIBLE -> "This account can't open this music."
        MusicListState.EXPIRED -> "Your session has expired. Sign in again."
        MusicListState.FAILED -> shelf.error?.message ?: "Couldn't load this."
        MusicListState.READY -> shelf.error?.message
    } ?: return
    val loading = shelf.total == null && shelf.error == null
    if (loading && !rememberAfterDelay(loading, 500)) return
    MusicTrouble(words, shelf.error != null, onRetry)
}

@Composable
private fun MusicTrouble(words: String, failed: Boolean, onRetry: () -> Unit) {
    Row(
        Modifier.padding(horizontal = 48.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Text(words, Modifier.weight(1f, fill = false), style = MusicType.song, color = if (failed) MusicWarm else MusicSoft)
        if (failed) HeaderPill("Try again", tvIcon("restart"), "music:retry", onClick = onRetry)
    }
}

@Composable
private fun MusicLanding(
    vm: MusicLibraryViewModel,
    state: MusicLibraryState,
    host: MusicHost,
    returning: Boolean,
    toTabs: () -> Boolean,
    onSongMenu: (MediaItem) -> Unit,
    onOpen: (MediaItem, ArtistRole?) -> Unit
) {
    val landing = state.landing
    val account = state.account
    val shelves = remember(landing) {
        buildList {
            if (landing.recentlyAdded.isNotEmpty()) add(Triple("added", "Recently added albums", landing.recentlyAdded))
            if (landing.recentlyPlayed.isNotEmpty()) add(Triple("played", "Recently played", landing.recentlyPlayed))
            if (landing.mostPlayedAlbums.isNotEmpty()) add(Triple("top-albums", "Most played albums", landing.mostPlayedAlbums))
            if (landing.mostPlayedArtists.isNotEmpty()) add(Triple("top-artists", "Most played artists", landing.mostPlayedArtists))
            if (landing.instantMix.isNotEmpty()) add(Triple("mix", landing.instantMixTitle ?: "Instant mix", landing.instantMix))
            if (landing.recentlyReleased.isNotEmpty()) add(Triple("released", "Recently released", landing.recentlyReleased))
        }
    }
    val list = rememberLazyListState()
    val (listEnd, listEndPadding) = rememberShelfListEnd()
    var place by rememberSaveable { mutableStateOf("") }
    val back = remember { FocusRequester() }
    LaunchedEffect(shelves.isNotEmpty()) {
        if (!returning || place.isEmpty() || shelves.isEmpty()) return@LaunchedEffect
        repeat(12) {
            withFrameNanos { }
            if (back.requestIfAttached()) return@LaunchedEffect
        }
    }
    if (shelves.isEmpty()) {
        when {
            landing.error != null -> MusicTrouble(landing.error.message, true) { vm.ensureLandingLoaded(force = true) }
            landing.loading || !landing.loaded -> if (rememberAfterDelay(true, 500)) MusicTrouble("Loading music…", false) {}
            else -> MusicTrouble("No music here yet.", false) {}
        }
        return
    }
    ShelfPivot(list) {
        LazyColumn(
            state = list,
            modifier = Modifier.fillMaxSize().then(listEnd).testTag("music:recommended"),
            contentPadding = PaddingValues(top = 8.dp, bottom = listEndPadding),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            itemsIndexed(shelves, key = { _, it -> "shelf:${it.first}" }) { row, (name, title, items) ->
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    MusicHeading(title, Modifier.padding(horizontal = 48.dp), style = MusicType.line)
                    ShelfRowScrolling {
                        LazyRow(
                            contentPadding = PaddingValues(horizontal = 48.dp, vertical = 10.dp),
                            horizontalArrangement = Arrangement.spacedBy(20.dp)
                        ) {
                            itemsIndexed(items, key = { _, item -> item.id }) { _, item ->
                                val at = "$name:${item.id}"
                                MusicCard(
                                    item,
                                    account,
                                    Modifier.width(140.dp).then(if (place == at) Modifier.focusRequester(back) else Modifier)
                                        .onFocusChanged { if (it.isFocused) place = at }
                                        .onPreviewKeyEvent {
                                            row == 0 && it.type == KeyEventType.KeyDown && it.key == Key.DirectionUp && toTabs()
                                        },
                                    onHold = { onSongMenu(item) }.takeIf { item.type == "Audio" }
                                ) {
                                    if (item.type == "Audio") {
                                        account.musicPlay(
                                            items.filter { it.type == "Audio" },
                                            item,
                                            "recommended:$name:${state.library.id}",
                                            title
                                        )?.let(host::request)
                                    } else {
                                        onOpen(item, if (name == "top-artists") ArtistRole.ALBUM_ARTIST else null)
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
