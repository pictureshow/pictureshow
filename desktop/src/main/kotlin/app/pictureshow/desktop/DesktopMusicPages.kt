/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class, androidx.compose.material3.ExperimentalMaterial3Api::class)
package app.pictureshow.desktop

import app.pictureshow.ui.WideLook
import app.pictureshow.ui.look.Slider
import app.pictureshow.ui.look.LinearProgressIndicator
import app.pictureshow.ui.look.OutlinedTextField
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.ui.draw.blur
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.sp
import androidx.compose.runtime.saveable.rememberSaveable
import app.pictureshow.core.*
import app.pictureshow.core.music.*
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.pictureshow.core.Account
import app.pictureshow.core.MediaItem
import app.pictureshow.core.music.ArtistRole
import app.pictureshow.core.music.MusicListState
import app.pictureshow.core.music.MusicSection
import app.pictureshow.core.music.albumArtistLine
import app.pictureshow.core.music.musicListState
import app.pictureshow.core.music.trackArtistLine
import app.pictureshow.core.music.trackIsAvailable
import app.pictureshow.core.playback.Ticks
import app.pictureshow.ui.CatalogArtwork
import app.pictureshow.ui.CatalogCard
import app.pictureshow.ui.CatalogHeading
import app.pictureshow.core.catalogAnnouncement
import coil3.compose.AsyncImage

// The music pages (MUS-01..03, MUS-09, MUS-11). Mouse and keyboard first: every control is a focusable button with a
// probe tag, every row's extra actions sit in its own menu, and the queue reorders with Move up and Move down.

@Composable
internal fun MusicIcon(glyph: ImageVector, label: String, tag: String, enabled: Boolean = true, selected: Boolean? = null, onClick: () -> Unit) {
    DesktopTooltip(label) {
        IconButton(onClick = onClick, enabled = enabled, modifier = Modifier.controlFocus().probe(tag).semantics {
            contentDescription = label
            if (selected != null) stateDescription = if (selected) tr("On") else tr("Off")
        }) {
            Icon(glyph, contentDescription = null, modifier = Modifier.size(22.dp),
                tint = if (selected == true) MaterialTheme.colorScheme.primary else LocalContentColor.current)
        }
    }
}

@Composable
private fun MusicMessage(text: String?, tag: String, onDismiss: () -> Unit) {
    if (text == null) return
    Surface(color = MaterialTheme.colorScheme.secondaryContainer, shape = RoundedCornerShape(8.dp), modifier = Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite }) {
        Row(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(text, Modifier.weight(1f), color = MaterialTheme.colorScheme.onSecondaryContainer)
            TextButton(onDismiss, Modifier.controlFocus().probe(tag)) { Text(tr("Dismiss")) }
        }
    }
}

@Composable
private fun MusicListNotice(state: MusicListState, emptyText: String, onRetry: () -> Unit) {
    val (title, retry) = when (state) {
        // While it loads the page shows its own shapes.
        MusicListState.LOADING, MusicListState.READY -> return
        MusicListState.EMPTY -> emptyText to false
        MusicListState.INACCESSIBLE -> tr("This isn't available to you on this server.") to false
        MusicListState.EXPIRED -> tr("This account needs to sign in again.") to false
        MusicListState.FAILED -> tr("Couldn't load this. Check the connection and try again.") to true
    }
    Column(Modifier.fillMaxWidth().padding(vertical = 24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(title, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (retry) QuietButton(onRetry, Modifier.controlFocus().probe("music:retry")) { Text(tr("Retry")) }
    }
}

/** MUS-01: the library's own page, tab by tab. */
@Composable
internal fun DesktopMusicLibraryPage(state: DesktopState, c: DesktopController) {
    val account = state.account ?: return
    val libraryItem = state.library ?: return
    val model = remember(account.key, libraryItem.id) { c.musicBrowse.library(account, libraryItem) }
    val s by model.state.collectAsState()
    val section = s.current
    val order = musicSorts(s.section)
    val inset = LocalPageInset.current
    Column(Modifier.fillMaxSize()) {
        PageHeader(libraryItem.name) {
            MusicSection.entries.forEach { tab -> PageTab(tab.title, s.section == tab, "music:tab:${tab.name}") { model.select(tab) } }
        }
        FlowRow(Modifier.fillMaxWidth().padding(start = inset, end = inset, bottom = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp), itemVerticalAlignment = Alignment.CenterVertically) {
            if (musicListState(section.loading, section.items.size, section.error) != MusicListState.LOADING) Text(desktopMusicCounted(s.section, section.page.total.coerceAtLeast(section.items.size)), Modifier.padding(end = 10.dp), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (order.size > 1) {
                var sorting by remember(s.section) { mutableStateOf(false) }
                val opener = remember { FocusRequester() }
                Box {
                    ToolButton(section.sort.title, app.pictureshow.touchActionIcon("sort"), "music:sort", Modifier.focusRequester(opener), opens = true) { sorting = true }
                    DesktopSheet(sorting, tr("Sort by"), opener, { sorting = false }, width = 280.dp, tag = "music:sort-sheet") {
                        order.forEach { SheetChoice(it.title, it == section.sort, "music:sort:$it") { sorting = false; model.browse(it, section.filter) } }
                    }
                }
            }
            if (s.section !in listOf(MusicSection.FAVORITES, MusicSection.GENRES, MusicSection.PLAYLISTS)) MusicFilterButton(model, s.section, section.filter) { model.browse(section.sort, it) }
            if (section.first > 0) TextButton({ model.browse(section.sort, section.filter, (section.first - MUSIC_PAGE).coerceAtLeast(0)) }, Modifier.controlFocus().probe("music:earlier")) { Text(tr("Previous page")) }
            Spacer(Modifier.weight(1f))
            val noMusic = s.section in listOf(MusicSection.ALBUMS, MusicSection.SONGS) && section.filter.count == 0 && !section.loading && section.items.isEmpty()
            if (!noMusic) ToolButton(if (s.shuffling) tr("Shuffling…") else tr("Shuffle all"), app.pictureshow.tvIcon("shuffle"), "music:shuffle-all", enabled = !s.shuffling) {
                model.shuffleAll { tracks -> account.desktopMusicPlay(tracks, null, "MusicLibrary:${libraryItem.id}", libraryItem.name, shuffle = true)?.let(c.music::request) }
            }
        }
        Box(Modifier.padding(horizontal = inset)) { MusicMessage(s.message, "music:library-message", model::dismissMessage) }
        val listState = musicListState(section.loading, section.items.size, section.error)
        if (listState == MusicListState.EMPTY) {
            val filtered = section.filter.count > 0
            EmptyPage(app.pictureshow.tvIcon("music"), if (filtered) tr("Nothing matches the filter") else desktopMusicNoneYet(s.section),
                if (filtered) tr("Change or clear the filter to see more.") else when (s.section) {
                    MusicSection.FAVORITES -> tr("Choose the heart on an album, artist or song to keep it here.")
                    MusicSection.PLAYLISTS -> tr("Open an album or a song and choose Add to playlist.")
                    else -> tr("Music shows here once the server has scanned it.")
                }, Modifier.fillMaxSize())
            return@Column
        }
        if (listState == MusicListState.LOADING) { LoadingShapes(if (s.section == MusicSection.SONGS) LoadingPage.List else LoadingPage.Covers, Modifier.weight(1f)); return@Column }
        Box(Modifier.padding(horizontal = inset)) { MusicListNotice(listState, "", model::retry) }
        if (section.items.isEmpty()) return@Column
        val open: (MediaItem) -> Unit = { item ->
            val role = if (s.section == MusicSection.ARTISTS) ArtistRole.ARTIST else null
            c.musicItem(item, role, libraryItem.id)
        }
        key(s.section, section.sort, section.filter) {
        Row(Modifier.weight(1f)) {
        Box(Modifier.weight(1f)) {
            if (s.section == MusicSection.SONGS) {
                val list = rememberLazyListState()
                LaunchedEffect(list, s.section) { snapshotFlow { list.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0 }.collect(model::nearEnd) }
                LazyColumn(Modifier.fillMaxSize(), state = list, contentPadding = PaddingValues(start = inset - 12.dp, end = 20.dp, bottom = 24.dp)) {
                    itemsIndexed(section.items, key = { _, it -> it.id }) { index, track ->
                        MusicTrackRow(c, account, track, "", null, mixed = true, album = LocalWindowInfo.current.containerSize.width.dp / LocalDensity.current.density > 1000.dp,
                            onPlay = { account.desktopMusicPlay(section.items, track, "MusicLibrary:${libraryItem.id}:songs", libraryItem.name)?.let(c.music::request) })
                    }
                }
                VerticalScrollbar(rememberScrollbarAdapter(list), Modifier.align(Alignment.CenterEnd).fillMaxHeight())
            } else {
                val grid = rememberLazyGridState()
                LaunchedEffect(section.first) { if (section.first > 0) grid.scrollToItem(0) }
                LaunchedEffect(grid, s.section) { snapshotFlow { grid.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0 }.collect(model::nearEnd) }
                LazyVerticalGrid(GridCells.Adaptive(COVER_WIDTH), state = grid, modifier = Modifier.fillMaxSize(), contentPadding = PaddingValues(start = inset, end = 20.dp, top = 6.dp, bottom = 32.dp),
                    horizontalArrangement = Arrangement.spacedBy(18.dp), verticalArrangement = Arrangement.spacedBy(20.dp)) {
                    items(section.items, key = { it.id }) { item ->
                        if (item.type == "Audio") MusicTrackRow(c, account, item, "", null, onPlay = { account.desktopMusicPlay(listOf(item), item, "Audio:${item.id}", item.name)?.let(c.music::request) })
                        else MusicCard(item, account, Modifier.fillMaxWidth().probe("music:card:${item.id}"), "music:card:${item.id}") { open(item) }
                    }
                }
                VerticalScrollbar(rememberScrollbarAdapter(grid), Modifier.align(Alignment.CenterEnd).fillMaxHeight())
            }
        }
        // Its place is kept from the first card on, or the covers would grow when the letters go and shrink when they come.
        if (musicHasLetters(s.section, section.sort) && section.items.isNotEmpty()) {
            val starts by produceState<Map<String, Int>>(emptyMap(), model, s.section, section.filter, section.page.total) {
                value = model.letters(s.section, section.filter, section.page.total)
            }
            val scroll = rememberScrollState()
            Box(Modifier.width(50.dp)) {
                Column(Modifier.verticalScroll(scroll).padding(end = 10.dp)) {
                    starts.forEach { (letter, index) ->
                        TextButton({ model.browse(section.sort, section.filter, index) },
                            modifier = Modifier.controlFocus().probe("music:letter:$letter").width(40.dp).heightIn(min = 24.dp),
                            contentPadding = PaddingValues(0.dp)) { Text(letter) }
                    }
                }
                VerticalScrollbar(rememberScrollbarAdapter(scroll), Modifier.align(Alignment.CenterEnd))
            }
        }
        }
        }
    }
}

private fun desktopMusicCounted(section: MusicSection, count: Int): String {
    val n = "n" to counted(count)
    return when (section) {
        MusicSection.ALBUMS -> trn(count, "{n} album", "{n} albums", n)
        MusicSection.ALBUM_ARTISTS -> trn(count, "{n} album artist", "{n} album artists", n)
        MusicSection.ARTISTS -> trn(count, "{n} artist", "{n} artists", n)
        MusicSection.SONGS -> trn(count, "{n} song", "{n} songs", n)
        MusicSection.GENRES -> trn(count, "{n} genre", "{n} genres", n)
        MusicSection.PLAYLISTS -> trn(count, "{n} playlist", "{n} playlists", n)
        MusicSection.FAVORITES -> trn(count, "{n} favorite", "{n} favorites", n)
    }
}

private fun desktopMusicNoneYet(section: MusicSection): String = when (section) {
    MusicSection.ALBUMS -> tr("No albums here yet.")
    MusicSection.ALBUM_ARTISTS -> tr("No album artists here yet.")
    MusicSection.ARTISTS -> tr("No artists here yet.")
    MusicSection.SONGS -> tr("No songs here yet.")
    MusicSection.GENRES -> tr("No genres here yet.")
    MusicSection.PLAYLISTS -> tr("No playlists here yet.")
    MusicSection.FAVORITES -> tr("No favorites here yet.")
}

// For translators: a decade of music: "1990s".
private fun desktopMusicDecade(decade: Int): String = tr("{year}s", "year" to decade)

/** A square cover, or an artist's round face, with its name and one line. */
@Composable
private fun MusicCard(item: MediaItem, account: Account, modifier: Modifier, tag: String, onClick: () -> Unit) {
    val artist = item.type == "MusicArtist"
    val align = if (artist) androidx.compose.ui.text.style.TextAlign.Center else androidx.compose.ui.text.style.TextAlign.Start
    DesktopTile(onClick, commas(listOf(item.name, musicCardLine(item)).filter(String::isNotBlank)), tag, if (artist) androidx.compose.foundation.shape.CircleShape else RoundedCornerShape(8.dp), 1f, modifier,
        art = { CatalogArtwork(item, account, false, Modifier.fillMaxSize()) }) {
        Text(item.name, Modifier.fillMaxWidth(), style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = align)
        if (!artist) Text(musicCardLine(item), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** Favorites, genre and decade in one sheet beside its button; each choice shows at once. */
@Composable
private fun MusicFilterButton(model: DesktopMusicLibrary, section: MusicSection, filter: MusicFilter, change: (MusicFilter) -> Unit) {
    var open by remember(section) { mutableStateOf(false) }
    var page by remember(section) { mutableStateOf<String?>(null) }
    val opener = remember { FocusRequester() }
    val genres by produceState<List<MediaItem>>(emptyList(), model, open) { if (open) value = model.genres() }
    val sheetTitle = when (page) {
        "genre" -> tr("Genre")
        "decade" -> tr("Decade")
        // For translators: the name of a filter on a library.
        else -> tr("Filter")
    }
    Box {
        ToolButton(if (filter.count == 0) tr("Filter") else trn(filter.count, "{n} filter", "{n} filters"), app.pictureshow.touchActionIcon("filter"), "music:filter", Modifier.focusRequester(opener), on = filter.count > 0) { open = true }
        DesktopSheet(open, sheetTitle, opener, { open = false; page = null }, width = WideLook.sheetWidth, side = true, tag = "music:filter-sheet", page = page ?: "all", onBack = if (page != null) ({ page = null }) else null) {
            when (page) {
                "genre" -> (listOf(null to trIn("genre", "Any")) + genres.map { it.id to it.name }).forEach { (id, name) -> SheetChoice(name, filter.genreId == id, "music:genre:$id") { change(filter.copy(genreId = id, genre = name.takeIf { id != null })); page = null } }
                "decade" -> (listOf(null to trIn("years", "Any")) + (java.time.Year.now().value / 10 * 10 downTo 1900 step 10).map { it to desktopMusicDecade(it) }).forEach { (decade, name) -> SheetChoice(name, filter.decade == decade, "music:decade:$decade") { change(filter.copy(decade = decade)); page = null } }
                else -> {
                    SheetSwitch(tr("Favorites"), filter.favorites, "music:favorites", entry = true) { change(filter.copy(favorites = it)) }
                    SheetRow(tr("Genre"), filter.genre ?: trIn("genre", "Any"), "music:genre") { page = "genre" }
                    if (section == MusicSection.ALBUMS || section == MusicSection.SONGS) SheetRow(tr("Decade"), filter.decade?.let(::desktopMusicDecade) ?: trIn("years", "Any"), "music:decade") { page = "decade" }
                    if (filter.count > 0) { SheetDivider(); SheetRow(tr("Clear all"), tag = "music:filter-clear", opens = false) { change(MusicFilter()) } }
                }
            }
        }
    }
}

private fun musicCardLine(item: MediaItem): String = when (item.type) {
    "MusicAlbum" -> listOfNotNull(albumArtistLine(item).ifBlank { null }, item.productionYear?.toString()).joinToString(" · ")
    "MusicArtist" -> tr("Artist")
    "MusicGenre" -> tr("Genre")
    "Playlist" -> item.childCount?.let { trn(it, "{n} track", "{n} tracks", "n" to counted(it)) } ?: tr("Playlist")
    else -> ""
}

/** One song: click (or Enter) plays from here; its menu queues it, adds it to a playlist, or edits the playlist it's in. */
@Composable
private fun MusicTrackRow(
    c: DesktopController,
    account: Account,
    track: MediaItem,
    number: String,
    albumArtist: String?,
    onPlay: () -> Unit,
    playlistEdit: Boolean = false,
    index: Int = 0,
    count: Int = 0,
    onMove: (Int) -> Unit = {},
    onRemove: () -> Unit = {},
    /** Songs from many albums: each brings its cover, and in a wide window its album. */
    mixed: Boolean = false,
    album: Boolean = false
) {
    val available = trackIsAvailable(track)
    val playing = c.music.state.collectAsState().value.current?.track?.id == track.id
    var menu by remember { mutableStateOf(false) }
    var picker by remember { mutableStateOf(false) }
    val opener = remember { FocusRequester() }
    val first = remember { FocusRequester() }
    val tag = "music:track:${track.playlistItemId ?: track.id}"
    var at by remember { mutableStateOf<androidx.compose.ui.geometry.Offset?>(null) }
    val choices: @Composable ColumnScope.() -> Unit = {
        val item = account.desktopMusicTrack(track)
        DropdownMenuItem({ Text(tr("Play next")) }, { menu = false; at = null; c.music.playNext(account, listOf(item)) }, enabled = available,
            modifier = Modifier.focusRequester(first).menuItemFocus().probe("$tag:play-next"))
        DropdownMenuItem({ Text(tr("Add to queue")) }, { menu = false; at = null; c.music.append(account, listOf(item)) }, enabled = available,
            modifier = Modifier.menuItemFocus().probe("$tag:append"))
        DropdownMenuItem({ Text(tr("Add to playlist")) }, { menu = false; at = null; picker = true }, modifier = Modifier.menuItemFocus().probe("$tag:playlist"))
        if (track.albumId != null) DropdownMenuItem({ Text(tr("Go to album")) }, {
            menu = false; at = null; c.musicItem(MediaItem(track.albumId!!, track.album.orEmpty(), "MusicAlbum"))
        }, modifier = Modifier.menuItemFocus().probe("$tag:album"))
        if (playlistEdit) {
            DropdownMenuItem({ Text(tr("Move up")) }, { menu = false; at = null; onMove(index - 1) }, enabled = index > 0, modifier = Modifier.menuItemFocus().probe("$tag:up"))
            DropdownMenuItem({ Text(tr("Move down")) }, { menu = false; at = null; onMove(index + 1) }, enabled = index < count - 1, modifier = Modifier.menuItemFocus().probe("$tag:down"))
            DropdownMenuItem({ Text(tr("Remove from playlist")) }, { menu = false; at = null; onRemove() }, modifier = Modifier.menuItemFocus().probe("$tag:remove"))
        }
    }
    Box {
    Row(Modifier.fillMaxWidth().height(with(LocalDensity.current) { 44.sp.toDp().coerceAtLeast(if (mixed) 56.dp else 52.dp) }).padding(vertical = 2.dp)
        .onPointerEvent(PointerEventType.Press) { e -> if (e.button == PointerButton.Secondary) { e.changes.forEach { it.consume() }; at = e.changes.first().position } }, verticalAlignment = Alignment.CenterVertically) {
        Surface(onClick = onPlay, enabled = available, shape = RoundedCornerShape(8.dp),
            color = if (playing) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent,
            modifier = Modifier.weight(1f).fillMaxHeight().pressed().controlFocus(RoundedCornerShape(8.dp), insetRing = true).probe(tag)
                .semantics {
                    contentDescription = commas(listOfNotNull(
                        track.name,
                        trackArtistLine(track, albumArtist),
                        // For translators: follows a song's name and artist in a screen reader: "Song, Artist, unavailable".
                        if (!available) tr("unavailable") else null,
                        // For translators: follows a song's name and artist in a screen reader: "Song, Artist, playing".
                        if (playing) tr("playing") else null
                    ))
                }) {
            Row(Modifier.padding(horizontal = 12.dp).alpha(if (available) 1f else 0.5f), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                if (number.isNotEmpty() || !mixed) Text(number, Modifier.width(32.dp), color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                if (mixed) MusicArt(imageUrl(account.server, track, 128), Modifier.size(40.dp))
                Column(Modifier.weight(1f)) {
                    Text(track.name, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = if (playing) FontWeight.SemiBold else null, color = if (playing) app.pictureshow.ui.LocalLook.current.amber else Color.Unspecified)
                    trackArtistLine(track, albumArtist)?.let { Text(it, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                }
                if (album) Text(track.album.orEmpty(), Modifier.weight(.7f), color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (track.userData.isFavorite) Icon(DesktopGlyph.Favorite, contentDescription = trIn("title", "Favorite"), modifier = Modifier.size(16.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(track.runTimeTicks?.let { formatDesktopMusicTime(it / Ticks.PER_MILLISECOND) }.orEmpty(), color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        Box {
            val moreLabel = tr("More for {name}", "name" to track.name)
            DesktopTooltip(moreLabel) {
                IconButton(onClick = { menu = true }, modifier = Modifier.focusRequester(opener).controlFocus().probe("$tag:more").semantics { contentDescription = moreLabel }) {
                    Icon(DesktopGlyph.More, contentDescription = null, modifier = Modifier.size(20.dp))
                }
            }
            DesktopDropdownMenu(menu, { menu = false }, opener, first, content = choices)
        }
    }
    // The right button opens the same choices where the mouse is.
    at?.let { p -> Box(Modifier.offset { androidx.compose.ui.unit.IntOffset(p.x.roundToInt(), p.y.roundToInt()) }) { DesktopDropdownMenu(true, { at = null }, opener, first, content = choices) } }
    }
    if (picker) DesktopMusicPickerDialog(c, account, listOf(track.id), opener) { picker = false }
}

/** MUS-02: an album, artist, genre, playlist or single song, with its actions. */
@Composable
internal fun DesktopMusicItemPage(state: DesktopState, c: DesktopController) {
    val account = state.account ?: return
    val item = state.detail ?: return
    val role = desktopMusicRole(state.musicRole)
    val model = remember(account.key, item.id, role, state.detailLibrary) { c.musicBrowse.detail(account, item, role, state.detailLibrary) }
    val s by model.state.collectAsState()
    var picker by remember { mutableStateOf(false) }
    var rename by remember { mutableStateOf(false) }
    // Both dialogs open from More, so focus goes back there.
    val moreOpener = remember { FocusRequester() }
    val head = s.item
    val albumArtist = albumArtistLine(head).ifBlank { null }
    fun play(tracks: List<MediaItem>, start: MediaItem? = null, shuffle: Boolean = false) {
        account.desktopMusicPlay(tracks, start, s.context, head.name, shuffle)?.let(c.music::request)
    }
    fun withAll(action: (List<MediaItem>) -> Unit) = model.allTracks(action)
    val list = rememberLazyListState()
    val music by c.music.state.collectAsState()
    val current = music.outputActive && music.context == s.context
    var more by remember(head.id) { mutableStateOf(false) }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val wide = maxWidth >= 1050.dp && LocalDensity.current.fontScale < 1.5f
        val rise = maxHeight * .49f
        ArtistBackground(c, account, head.id, musicPhotoArtists(head), imageUrl(account.server, head, 256))
        val header: @Composable () -> Unit = {
            Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(18.dp)) {
                    CatalogArtwork(head, account, false, Modifier.size(if (wide) 142.dp else 112.dp).clip(RoundedCornerShape(8.dp)))
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(when (head.type) { "MusicAlbum" -> tr("Album"); "MusicArtist" -> tr("Artist"); "MusicGenre" -> tr("Genre"); "Playlist" -> tr("Playlist"); else -> tr("Song") },
                            style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(head.name, style = MaterialTheme.typography.headlineMedium, modifier = Modifier.semantics { heading() })
                        val total = s.tracks.sumOf { it.runTimeTicks ?: 0 } / Ticks.PER_MILLISECOND
                        val facts = listOfNotNull(
                            albumArtist.takeIf { s.isAlbum },
                            head.productionYear?.toString(),
                            s.tracks.size.takeIf { it > 0 && s.tracksComplete }?.let { trn(it, "{n} song", "{n} songs", "n" to counted(it)) },
                            total.takeIf { it > 0 && s.tracksComplete }?.let(::desktopMusicLength),
                            head.genres.takeIf { it.isNotEmpty() && s.isAlbum }?.take(3)?.let(::commas)
                        )
                        if (facts.isNotEmpty()) Text(facts.joinToString(" · "), color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                val playable = s.tracks.any(::trackIsAvailable) || !s.tracksComplete
                FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalArrangement = Arrangement.spacedBy(8.dp), itemVerticalAlignment = Alignment.Top) {
                    Button({ if (current) c.nowPlaying() else withAll { play(it) } }, enabled = playable && !s.busy, contentPadding = PaddingValues(start = 20.dp, end = 26.dp),
                        modifier = Modifier.padding(end = 10.dp).controlFocus().heightIn(min = 48.dp).probe("music:play")) {
                        Icon(if (current) app.pictureshow.tvIcon("music") else DesktopGlyph.Play, null, Modifier.size(20.dp)); Spacer(Modifier.width(10.dp)); Text(if (current) tr("Now playing") else tr("Play"), style = MaterialTheme.typography.titleSmall)
                    }
                    TitleAction(app.pictureshow.tvIcon("shuffle"), tr("Shuffle"), "music:shuffle", enabled = playable && !s.busy) { withAll { play(it, shuffle = true) } }
                    val favorite = head.userData.isFavorite
                    if (!s.isGenre) TitleAction(app.pictureshow.touchActionIcon(if (favorite) "heart" else "heart-outline"), tr("Favorite"), "music:favorite", on = favorite,
                        spoken = if (favorite) tr("Remove from favorites") else tr("Add to favorites"), state = if (favorite) tr("On") else tr("Off")) { model.favorite() }
                    if (s.isAlbum || s.isArtist || s.isGenre || s.isTrack) TitleAction(app.pictureshow.tvIcon("music"), tr("Instant mix"), "music:mix", enabled = !s.busy) { model.instantMix(head.id) { play(it) } }
                    DesktopMusicDownload(c, account, s)
                    Box {
                        TitleAction(DesktopGlyph.More, tr("More"), "music:more", Modifier.focusRequester(moreOpener)) { more = true }
                        DesktopSheet(more, head.name, moreOpener, { more = false }, width = 320.dp, tag = "music:more-sheet") {
                            val ready = playable && !s.busy
                            SheetRow(tr("Play next"), tag = "music:play-next", opens = false, enabled = ready, entry = true) { more = false; withAll { tracks -> c.music.playNext(account, tracks.filter(::trackIsAvailable).map(account::desktopMusicTrack)) } }
                            SheetRow(tr("Add to queue"), tag = "music:append", opens = false, enabled = ready) { more = false; withAll { tracks -> c.music.append(account, tracks.filter(::trackIsAvailable).map(account::desktopMusicTrack)) } }
                            if (!s.isPlaylist) SheetRow(tr("Add to playlist"), tag = "music:add-playlist", opens = false, enabled = !s.busy) { more = false; picker = true }
                            if (s.isPlaylist && s.canEdit) SheetRow(tr("Rename"), tag = "music:rename", opens = false, enabled = !s.busy) { more = false; rename = true }
                        }
                    }
                }
                if (s.isPlaylist && !s.loading && !s.canEdit) Text(tr("You can play this playlist, but only its owner can change it."), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                head.overview?.takeIf { it.isNotBlank() && s.isArtist }?.let { Text(it, maxLines = 4, overflow = TextOverflow.Ellipsis) }
            }
        }
        if (wide) Column(Modifier.fillMaxHeight().fillMaxWidth(.53f).verticalScroll(rememberScrollState()).padding(32.dp),
            verticalArrangement = Arrangement.Bottom) {
            Spacer(Modifier.height(rise))
            header()
        }
        Box(Modifier.align(Alignment.CenterEnd).fillMaxHeight().fillMaxWidth(if (wide) .62f else 1f)
            .background(if (wide) Brush.horizontalGradient(0f to Color.Transparent, .24f to MusicInk.copy(alpha = .80f), 1f to MusicInk.copy(alpha = .86f)) else SolidColor(MusicInk.copy(alpha = .62f))))
        Box(Modifier.align(Alignment.CenterEnd).fillMaxHeight().fillMaxWidth(if (wide) .47f else 1f)) {
        LazyColumn(Modifier.fillMaxSize().probe("music:item"), state = list, contentPadding = PaddingValues(start = 20.dp, end = 28.dp, top = 64.dp, bottom = 32.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            if (!wide) item { Spacer(Modifier.height(48.dp)); header() }
            item { MusicMessage(s.message, "music:item-message", model::dismissMessage) }
            if (s.albums.isNotEmpty()) {
                item { Text(tr("Albums"), Modifier.padding(start = 12.dp, top = 8.dp).semantics { heading() }, style = MaterialTheme.typography.titleMedium) }
                item {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(16.dp), contentPadding = PaddingValues(vertical = 8.dp)) {
                        items(s.albums, key = { it.id }) { album ->
                            MusicCard(album, account, Modifier.width(168.dp).probe("music:album:${album.id}"), "music:album:${album.id}") { c.musicItem(album, library = s.library) }
                        }
                    }
                }
            }
            val listState = musicListState(s.loading, s.tracks.size + s.albums.size, s.error)
            if (listState == MusicListState.EMPTY) item {
                EmptyPage(app.pictureshow.tvIcon("music"), if (s.isPlaylist) tr("This playlist is empty.") else tr("No songs here yet."),
                    if (s.isPlaylist) tr("Open an album or a song and choose Add to playlist.") else tr("Songs show here once the server has them."), Modifier.fillMaxWidth().fillParentMaxHeight(if (wide) .8f else .45f))
            } else if (listState == MusicListState.LOADING) item { CompositionLocalProvider(LocalPageInset provides 12.dp) { LoadingShapes(LoadingPage.List, Modifier.fillMaxWidth().height(520.dp)) } }
            else if (listState != MusicListState.READY) item { MusicListNotice(listState, "", model::reload) }
            if (s.tracks.isNotEmpty() && (s.isArtist || s.isGenre)) item { Text(tr("Songs"), Modifier.padding(start = 12.dp, top = 8.dp).semantics { heading() }, style = MaterialTheme.typography.titleMedium) }
            if (s.isAlbum && s.discs.size > 1) {
                val byId = s.tracks.associateBy(MediaItem::id)
                s.discs.forEach { disc ->
                    item(key = "disc:${disc.disc}") { Text(tr("Disc {n}", "n" to (disc.disc ?: 1)), style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 12.dp, bottom = 4.dp).semantics { heading() }) }
                    items(disc.tracks.mapNotNull(byId::get), key = { it.id }) { track ->
                        MusicTrackRow(c, account, track, track.indexNumber?.toString().orEmpty(), albumArtist, onPlay = { play(s.tracks, track) })
                    }
                }
            } else {
                itemsIndexed(s.tracks, key = { _, it -> it.playlistItemId ?: it.id }) { index, track ->
                    val number = when { s.isPlaylist -> (index + 1).toString(); s.isAlbum -> track.indexNumber?.toString().orEmpty(); else -> "" }
                    val entry = track.playlistItemId ?: track.id
                    MusicTrackRow(c, account, track, number, albumArtist.takeIf { s.isAlbum }, onPlay = { play(s.tracks, track) },
                        playlistEdit = s.isPlaylist && s.canEdit && s.edit.phase == "idle", index = index, count = s.tracks.size,
                        onMove = { to -> model.moveEntry(entry, to) }, onRemove = { model.removeEntry(entry) }, mixed = !s.isAlbum)
                }
            }
            if (!s.tracksComplete && s.isArtist) item {
                TextButton({ model.allTracks { } }, enabled = !s.busy, modifier = Modifier.controlFocus().probe("music:all-songs")) { Text(tr("Show all songs")) }
            }
        }
        VerticalScrollbar(rememberScrollbarAdapter(list), Modifier.align(Alignment.CenterEnd).fillMaxHeight())
    }
    }
    if (picker) DesktopMusicPickerDialog(c, account, if (s.isTrack) listOf(head.id) else emptyList(), moreOpener, fromItem = model.takeIf { !s.isTrack }) { picker = false }
    if (rename) DesktopMusicNameDialog(tr("Rename playlist"), head.name, tr("Rename"), "music:rename", moreOpener, onConfirm = { model.rename(it); rename = false }) { rename = false }
}

/** A small text dialog: rename a playlist, or name a new one. Escape and Cancel close it; Enter confirms. */
@Composable
private fun DesktopMusicNameDialog(title: String, initial: String, confirm: String, tag: String, opener: FocusRequester, onConfirm: (String) -> Unit, onDismiss: () -> Unit) {
    var name by remember { mutableStateOf(initial) }
    val field = remember { FocusRequester() }
    val keys = DesktopMenuRegistration(true, opener, onDismiss)
    DesktopDialog(onDismissRequest = onDismiss, modifier = Modifier.onPreviewKeyEvent(keys), title = { Text(title) },
        text = {
            OutlinedTextField(name, { name = it }, singleLine = true, label = { Text(tr("Name")) },
                modifier = Modifier.fillMaxWidth().focusRequester(field).probe("$tag:field"),
                keyboardActions = androidx.compose.foundation.text.KeyboardActions(onDone = { if (name.isNotBlank()) onConfirm(name) }))
        },
        dismissButton = { TextButton(onDismiss, Modifier.controlFocus(allowInModal = true).probe("$tag:cancel")) { Text(tr("Cancel")) } },
        confirmButton = { TextButton({ onConfirm(name) }, enabled = name.isNotBlank(), modifier = Modifier.controlFocus(allowInModal = true).probe("$tag:confirm")) { Text(confirm) } })
    LaunchedEffect(Unit) { withFrameNanos { }; runCatching { field.requestFocus() } }
}

/** MUS-09: add to one of the viewer's playlists, or make a new one with these tracks. */
@Composable
private fun DesktopMusicPickerDialog(c: DesktopController, account: Account, ids: List<String>, opener: FocusRequester, fromItem: DesktopMusicDetail? = null, onDismiss: () -> Unit) {
    // An album, artist or genre adds every one of its playable songs; those may need reading first.
    var resolved by remember { mutableStateOf(ids.takeIf { it.isNotEmpty() }) }
    LaunchedEffect(fromItem) { if (resolved == null) fromItem?.allTracks { tracks -> resolved = tracks.filter(::trackIsAvailable).map(MediaItem::id) } }
    val tracks = resolved
    val keys = DesktopMenuRegistration(true, opener, onDismiss)
    if (tracks == null) {
        DesktopDialog(onDismissRequest = onDismiss, modifier = Modifier.onPreviewKeyEvent(keys), title = { Text(tr("Add to playlist")) }, text = { Text(tr("Loading…"), color = MaterialTheme.colorScheme.onSurfaceVariant) },
            confirmButton = { TextButton(onDismiss, Modifier.controlFocus(allowInModal = true).probe("music:picker:cancel")) { Text(tr("Cancel")) } })
        return
    }
    val picker = remember(tracks) { c.musicBrowse.picker(account, tracks) }
    val s by picker.state.collectAsState()
    var naming by remember { mutableStateOf(false) }
    val first = remember { FocusRequester() }
    val newOpener = remember { FocusRequester() }
    DesktopDialog(onDismissRequest = onDismiss, modifier = Modifier.onPreviewKeyEvent(keys), title = { Text(tr("Add to playlist")) },
        text = {
            Column(Modifier.widthIn(min = 320.dp).heightIn(max = 360.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                s.message?.let { Text(it, Modifier.semantics { liveRegion = LiveRegionMode.Polite }, color = MaterialTheme.colorScheme.primary) }
                s.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                if (s.loading) Text(tr("Loading…"), color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (!s.done) {
                    TextButton({ naming = true }, enabled = !s.busy, modifier = Modifier.focusRequester(newOpener).focusRequester(first).controlFocus(allowInModal = true).probe("music:picker:new")) { Text(tr("New playlist")) }
                    LazyColumn(Modifier.weight(1f, fill = false)) {
                        items(s.playlists, key = { it.id }) { playlist ->
                            TextButton({ picker.add(playlist) }, enabled = !s.busy, modifier = Modifier.fillMaxWidth().controlFocus(allowInModal = true).probe("music:picker:${playlist.id}")) {
                                Text(playlist.name, Modifier.fillMaxWidth(), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onDismiss, Modifier.controlFocus(allowInModal = true).probe("music:picker:close")) { Text(if (s.done) tr("Done") else tr("Cancel")) } })
    LaunchedEffect(Unit) { withFrameNanos { }; runCatching { first.requestFocus() } }
    if (naming) DesktopMusicNameDialog(tr("New playlist"), "", tr("Create"), "music:new-playlist", newOpener, onConfirm = { picker.create(it); naming = false }) { naming = false }
}

/** MUS-03: the bar at the bottom of the window while music is queued. Click the title for Now playing. */
@Composable
internal fun DesktopMusicMiniBar(c: DesktopController) {
    val ui by c.music.state.collectAsState()
    val row = ui.current ?: return
    Surface(color = MaterialTheme.colorScheme.surfaceContainer, tonalElevation = 3.dp, modifier = Modifier.fillMaxWidth().semantics { contentDescription = tr("Music player") }) {
        Column {
            val duration = ui.durationMs ?: 0
            LinearProgressIndicator({ if (duration > 0) (ui.positionMs.toFloat() / duration).coerceIn(0f, 1f) else 0f }, Modifier.fillMaxWidth().height(3.dp))
            Row(Modifier.fillMaxWidth().height(with(LocalDensity.current) { 50.sp.toDp().coerceAtLeast(64.dp) }).padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Surface(onClick = c::nowPlaying, shape = RoundedCornerShape(8.dp), color = MaterialTheme.colorScheme.surfaceContainer,
                    modifier = Modifier.weight(1f).pressed().controlFocus(RoundedCornerShape(8.dp), insetRing = true).probe("music:mini:open")
                        .semantics { contentDescription = musicMiniDescription(row.track.title, row.track.artist, ui.message) }) {
                    Row(Modifier.padding(4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        MusicArt(row.track.artUrl, Modifier.size(48.dp))
                        Column(Modifier.weight(1f)) {
                            Text(row.track.title, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.SemiBold)
                            // Pilot 172 D6: a failure ("None of the tracks left…") gets the line to itself, in the accent colour and
                            // announced, as on Now playing; it no longer trails the artist in grey where it was easy to miss.
                            val message = ui.message
                            if (message != null) Text(message, Modifier.semantics { liveRegion = LiveRegionMode.Polite }.probe("music:mini:message"),
                                maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                            else Text(row.track.artist ?: ui.contextName.orEmpty(),
                                maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
                if (LocalDensity.current.fontScale < 1.5f) Text("${formatDesktopMusicTime(ui.positionMs)} / ${formatDesktopMusicTime(duration)}", style = MaterialTheme.typography.bodySmall.clock(), color = MaterialTheme.colorScheme.onSurfaceVariant)
                MusicIcon(app.pictureshow.touchActionIcon("previous"), tr("Previous"), "music:mini:previous", onClick = c.music::previous)
                val playing = ui.outputActive && ui.queue?.paused == false
                MusicIcon(if (playing) DesktopGlyph.Pause else DesktopGlyph.Play, if (playing) tr("Pause") else tr("Play"), "music:mini:toggle", onClick = c.music::toggle)
                MusicIcon(app.pictureshow.touchActionIcon("next"), tr("Next"), "music:mini:next", onClick = c.music::next)
                if (ui.message != null) TextButton(c.music::dismissMessage, Modifier.controlFocus().probe("music:mini:dismiss")) { Text(tr("Dismiss")) }
                if (ui.canRetrySave) TextButton(c.music::retrySave, Modifier.controlFocus().probe("music:mini:retry-save")) { Text(tr("Retry save")) }
            }
        }
    }
}

@Composable
internal fun MusicArt(url: String?, modifier: Modifier) {
    Box(modifier.clip(RoundedCornerShape(6.dp)).background(MaterialTheme.colorScheme.surfaceContainerHigh), contentAlignment = Alignment.Center) {
        if (url != null) AsyncImage(model = url, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        else Icon(DesktopGlyph.Audio, contentDescription = null, modifier = Modifier.size(24.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** Asked only while something the listener lined up by hand is still to come (QUE-02). */
@Composable
internal fun DesktopMusicReplacePrompt(c: DesktopController, play: DesktopMusicPlay) {
    val opener = remember { FocusRequester() }
    val cancel = remember { FocusRequester() }
    val keys = DesktopMenuRegistration(true, opener, c.music::dismissPrompt)
    DesktopDialog(onDismissRequest = c.music::dismissPrompt, modifier = Modifier.onPreviewKeyEvent(keys), title = { Text(tr("Replace the queue?")) },
        text = { Text(tr("The songs you added are still waiting to play.")) },
        dismissButton = { TextButton(c.music::dismissPrompt, Modifier.focusRequester(cancel).controlFocus(allowInModal = true).probe("music:replace:cancel")) { Text(tr("Cancel")) } },
        confirmButton = { TextButton(c.music::confirm, Modifier.controlFocus(allowInModal = true).probe("music:replace:confirm")) { Text(tr("Replace queue")) } })
    LaunchedEffect(Unit) { withFrameNanos { }; runCatching { cancel.requestFocus() } }
}

/** MUS-03: Now playing, with the transport, volume, and the queue to reorder, remove from and clear. */
@Composable
internal fun DesktopMusicNowPage(c: DesktopController) {
    val ui by c.music.state.collectAsState()
    val row = ui.current
    val list = rememberLazyListState()
    if (row == null) {
        EmptyPage(app.pictureshow.tvIcon("music"), tr("Nothing is playing."), tr("Play an album, playlist or song from a music library."), Modifier.fillMaxSize())
        return
    }
    val account = ui.account ?: return
    var panel by rememberSaveable { mutableStateOf("") }
    val track = row.track
    var sound by remember { mutableIntStateOf(80) }
    var activity by remember { mutableLongStateOf(0) }
    var asleep by remember { mutableStateOf(false) }
    fun wake() { activity = System.nanoTime(); asleep = false }
    LaunchedEffect(activity, ui.isPlaying, panel) {
        asleep = false
        if (ui.isPlaying && panel != "queue") { delay(10_000); asleep = true }
    }
    val opacity by androidx.compose.animation.core.animateFloatAsState(if (asleep) 0f else 1f, moving(260))
    BoxWithConstraints(Modifier.fillMaxSize()
        .onPointerEvent(PointerEventType.Move) { wake() }
        .onPointerEvent(PointerEventType.Press) { wake() }
        .onPreviewKeyEvent { key ->
            if (key.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
            val hidden = asleep
            wake()
            if (key.isCtrlPressed || key.isMetaPressed || key.isAltPressed) return@onPreviewKeyEvent false
            when (key.key) {
                Key.M -> {
                    if (ui.volume > 0) {
                        sound = ui.volume
                        c.music.setVolume(0)
                    } else c.music.setVolume(sound)
                    true
                }
                Key.J, Key.L -> {
                    val next = ui.positionMs + if (key.key == Key.J) -10_000L else 10_000L
                    c.music.seekTo(next.coerceIn(0, ui.durationMs ?: Long.MAX_VALUE))
                    true
                }
                Key.Spacebar -> { c.music.toggle(); true }
                // Reveal the focused control before activating it. Playback shortcuts still act immediately.
                Key.Enter, Key.NumPadEnter -> hidden
                else -> false
            }
    }) {
        ArtistBackground(c, account, track.id, musicPhotoArtists(track.albumArtistId, track.artistId), track.artUrl)
        val compact = maxWidth < 960.dp || LocalDensity.current.fontScale >= 1.5f
        val side = panel.isNotEmpty() && !compact
        val panelHeight = maxHeight
        LaunchedEffect(panel) {
            if (panel.isNotEmpty() && compact) {
                withFrameNanos { }
                DesktopUiProbe.requestFocus["music:close"]?.requestFocus()
            }
        }
        val mainWidth = if (side) .58f else 1f
        Column(Modifier.fillMaxWidth(mainWidth).align(Alignment.BottomStart).verticalScroll(rememberScrollState())
            .padding(horizontal = if (compact) 22.dp else 46.dp, vertical = 24.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            MusicMessage(ui.message, "music:now:message", c.music::dismissMessage)
            Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                MusicArt(track.artUrl, Modifier.size(if (compact) 96.dp else 156.dp))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(track.title, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    track.artist?.let { Text(it, style = MaterialTheme.typography.titleLarge, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                    track.album?.let { Text(it, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                    ui.output?.let { Text(it.label, style = MaterialTheme.typography.labelMedium, modifier = Modifier.probe("music:now:output")) }
                }
                if (!compact && !side) ui.upNext.firstOrNull()?.let { next ->
                    Column(Modifier.widthIn(max = 270.dp), horizontalAlignment = Alignment.End) {
                        Text(trIn("the song after this one", "Next"), style = MaterialTheme.typography.labelMedium)
                        Text(next.track.title, textAlign = androidx.compose.ui.text.style.TextAlign.End, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
            Column(Modifier.fillMaxWidth().alpha(opacity), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                val duration = (ui.durationMs ?: 0).coerceAtLeast(0)
                var dragging by remember(track.id) { mutableStateOf<Float?>(null) }
                val focus = androidx.compose.ui.platform.LocalFocusManager.current
                val grip = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
                val held by grip.collectIsDraggedAsState()
                val over by grip.collectIsHoveredAsState()
                val ringed by grip.collectIsFocusedAsState()
                val at = dragging ?: ui.positionMs.toFloat().coerceIn(0f, duration.toFloat().coerceAtLeast(1f))
                Slider(value = at,
                    onValueChange = { dragging = it }, onValueChangeFinished = { dragging?.let { c.music.seekTo(it.toLong()) }; dragging = null },
                    valueRange = 0f..duration.toFloat().coerceAtLeast(1f), enabled = duration > 0,
                    interactionSource = grip, thumb = { SeekThumb(ringed && DesktopInputMode.keyboard, held || over) },
                    track = { SeekTrack(if (duration > 0) at / duration else 0f, held = held || over || ringed && DesktopInputMode.keyboard) },
                    modifier = Modifier.fillMaxWidth().height(44.dp).hoverable(grip).onPreviewKeyEvent { e ->
                        // Up and Down leave the bar, as in the film player.
                        val away = when (e.key) { Key.DirectionUp -> androidx.compose.ui.focus.FocusDirection.Up; Key.DirectionDown -> androidx.compose.ui.focus.FocusDirection.Down; else -> return@onPreviewKeyEvent false }
                        if (e.type == KeyEventType.KeyDown) focus.moveFocus(away)
                        true
                    }.probe("music:now:seek").semantics { contentDescription = tr("Position") })
                Row(Modifier.fillMaxWidth()) {
                    Text(formatDesktopMusicTime(dragging?.toLong() ?: ui.positionMs), style = MaterialTheme.typography.bodySmall.clock())
                    Spacer(Modifier.weight(1f))
                    Text(formatDesktopMusicTime(duration), style = MaterialTheme.typography.bodySmall.clock())
                }

                val lyrics = remember { FocusRequester() }
                val queue = remember { FocusRequester() }
                DesktopMenuRegistration(panel.isNotEmpty(), if (panel == "lyrics") lyrics else queue) { panel = "" }
                val heart = rememberSongHeart(c, account, track.id)
                val modes: @Composable () -> Unit = {
                    if (heart != null) MusicIcon(app.pictureshow.touchActionIcon(if (heart.on) "heart" else "heart-outline"), if (heart.on) tr("Remove from favorites") else tr("Add to favorites"),
                        "music:now:favorite", selected = heart.on, onClick = heart.toggle)
                    MusicIcon(app.pictureshow.tvIcon("shuffle"), if (ui.shuffled) tr("Shuffle on") else tr("Shuffle off"), "music:now:shuffle", selected = ui.shuffled, onClick = c.music::toggleShuffle)
                    MusicIcon(app.pictureshow.tvIcon(if (ui.repeat == "one") "repeat-one" else "repeat"), desktopMusicRepeatLabel(ui.repeat), "music:now:repeat", selected = ui.repeat != "off", onClick = c.music::cycleRepeat)
                }
                val panels: @Composable () -> Unit = {
                    var volume by remember(ui.volume) { mutableStateOf(ui.volume.toFloat()) }
                    MusicIcon(if (ui.volume > 0) app.pictureshow.playerActionIcon("audio") else DesktopGlyph.VolumeOff, if (ui.volume > 0) tr("Mute") else tr("Sound on"), "music:now:mute") { if (ui.volume > 0) { sound = ui.volume; c.music.setVolume(0) } else c.music.setVolume(sound) }
                    Slider(volume, { volume = it }, onValueChangeFinished = { c.music.setVolume(volume.toInt()) }, valueRange = 0f..100f,
                        thumb = { VolumeThumb() }, track = { VolumeTrack(volume.toInt()) },
                        modifier = Modifier.width(112.dp).controlFocus(androidx.compose.foundation.shape.CircleShape).probe("music:now:volume").semantics { contentDescription = tr("Music volume") })
                    if (c.casting != null) Box {
                        val devices = remember { FocusRequester() }
                        var choosing by remember { mutableStateOf(false) }
                        Box(Modifier.focusRequester(devices)) { MusicIcon(app.pictureshow.touchActionIcon("cast"), tr("Play on another device"), "music:play-on") { choosing = true } }
                        DesktopMusicPlayOnSheet(c, choosing, devices) { choosing = false }
                    }
                    Box(Modifier.focusRequester(lyrics)) { MusicIcon(app.pictureshow.tvIcon("lyrics"), tr("Lyrics"), "music:lyrics", selected = panel == "lyrics") { panel = if (panel == "lyrics") "" else "lyrics" } }
                    Box(Modifier.focusRequester(queue)) { MusicIcon(app.pictureshow.tvIcon("queue"), tr("Up next"), "music:queue", selected = panel == "queue") { panel = if (panel == "queue") "" else "queue" } }
                    SongMenu(c, account, track)
                }
                Box(Modifier.fillMaxWidth()) {
                    // Beside the transport while there is room for them, else on a line of their own.
                    val oneLine = !compact && !side
                    if (oneLine) Row(Modifier.align(Alignment.CenterStart), verticalAlignment = Alignment.CenterVertically) { modes() }
                    Row(Modifier.align(Alignment.Center), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        MusicIcon(app.pictureshow.touchActionIcon("previous"), tr("Previous"), "music:now:previous", onClick = c.music::previous)
                        val playing = ui.outputActive && ui.queue?.paused == false
                        DesktopTooltip(if (playing) tr("Pause") else tr("Play")) {
                            FilledIconButton(c.music::toggle, Modifier.size(60.dp).controlFocus(androidx.compose.foundation.shape.CircleShape).probe("music:now:toggle").semantics { contentDescription = if (playing) tr("Pause") else tr("Play") },
                                colors = IconButtonDefaults.filledIconButtonColors(containerColor = Color.White, contentColor = Color.Black)) {
                                Icon(if (playing) DesktopGlyph.Pause else DesktopGlyph.Play, contentDescription = null, modifier = Modifier.size(30.dp))
                            }
                        }
                        MusicIcon(app.pictureshow.touchActionIcon("next"), tr("Next"), "music:now:next", onClick = c.music::next)
                    }
                    if (oneLine) Row(Modifier.align(Alignment.CenterEnd), verticalAlignment = Alignment.CenterVertically) { panels() }
                }
                if (compact || side) FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center, itemVerticalAlignment = Alignment.CenterVertically) { modes(); panels() }
            }
        }
        if (panel.isNotEmpty()) Column(Modifier.align(Alignment.CenterEnd).fillMaxWidth(if (compact) 1f else .42f)
            .height(panelHeight).background(SheetColor.copy(alpha = if (compact) .98f else .92f)).padding(start = 18.dp, end = 12.dp, top = if (LocalWindowEdges.current.end > 0.dp) 48.dp else 12.dp)) {
            Row(Modifier.padding(start = 8.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(if (panel == "queue") tr("Up next") else tr("Lyrics"), Modifier.weight(1f).semantics { heading() }, style = MaterialTheme.typography.titleLarge)
                if (panel == "queue") {
                    TextButton(c.music::clearUpcoming, enabled = ui.upNext.isNotEmpty(), modifier = Modifier.controlFocus().probe("music:now:clear-upcoming")) { Text(tr("Clear up next")) }
                }
                MusicIcon(app.pictureshow.touchActionIcon("close"), tr("Close"), "music:close") { panel = "" }
            }
            if (panel == "lyrics") SongLyrics(c, account, track.id, ui.positionMs)
            else UpNextList(c, ui, Modifier.weight(1f))
        }
    }
}

private class SongHeart(val on: Boolean, val toggle: () -> Unit)

/** The playing song's favorite mark, read from the server for each song. None for a song the server doesn't answer for. */
@Composable
private fun rememberSongHeart(c: DesktopController, account: Account, id: String): SongHeart? {
    val scope = rememberCoroutineScope()
    var on by remember(account.key, id) { mutableStateOf<Boolean?>(null) }
    LaunchedEffect(account.key, id) { on = (c.client.item(account, id) as? ClientResult.Success)?.value?.userData?.isFavorite }
    return on?.let { now ->
        SongHeart(now) {
            on = !now
            scope.launch { on = (c.client.favorite(account, id, !now) as? ClientResult.Success)?.value?.isFavorite ?: now }
        }
    }
}

/** What else the playing song offers, in the order Android has it. */
@Composable
private fun SongMenu(c: DesktopController, account: Account, track: DesktopMusicTrack) {
    var open by remember { mutableStateOf(false) }
    var picker by remember { mutableStateOf(false) }
    val opener = remember { FocusRequester() }
    Box {
        Box(Modifier.focusRequester(opener)) { MusicIcon(DesktopGlyph.More, tr("More"), "music:now:more") { open = true } }
        DesktopSheet(open, track.title, opener, { open = false }, width = 320.dp, tag = "music:now:sheet") {
            fun then(action: () -> Unit) { open = false; action() }
            val artist = track.artistId ?: track.albumArtistId
            track.albumId?.let { id -> SheetRow(tr("Go to album"), tag = "music:now:album", opens = false, entry = true) { then { c.musicItem(MediaItem(id, track.album.orEmpty(), "MusicAlbum")) } } }
            if (artist != null) SheetRow(tr("Go to artist"), tag = "music:now:artist", opens = false, entry = track.albumId == null) {
                then { c.musicItem(MediaItem(artist, track.artist.orEmpty(), "MusicArtist"), if (track.artistId != null) ArtistRole.ARTIST else ArtistRole.ALBUM_ARTIST) }
            }
            SheetRow(tr("Add to playlist"), tag = "music:now:playlist", opens = false, entry = track.albumId == null && artist == null) { then { picker = true } }
            SheetRow(tr("Stop and clear"), tag = "music:now:clear", opens = false) { then(c.music::clear) }
        }
    }
    if (picker) DesktopMusicPickerDialog(c, account, listOf(track.id), opener) { picker = false }
}

/** The mini bar's spoken name: the track, then any message, so a reader hears a failure without opening Now playing. */
internal fun musicMiniDescription(title: String, artist: String?, message: String?): String = when {
    artist != null && message != null -> tr("Now playing: {title}, {artist}. {message}", "title" to title, "artist" to artist, "message" to message)
    artist != null -> tr("Now playing: {title}, {artist}", "title" to title, "artist" to artist)
    message != null -> tr("Now playing: {title}. {message}", "title" to title, "message" to message)
    else -> tr("Now playing: {title}", "title" to title)
}

private val MusicInk = Color(0xFF080A13)

@Composable
internal fun ArtistBackground(c: DesktopController, account: Account, id: String, artists: List<String>, cover: String?) {
    key(account.key) {
        var art by remember { mutableStateOf<Pair<String?, Boolean>>(null to false) }
        LaunchedEffect(id, artists, cover) {
            val credits = artists.ifEmpty {
                (c.client.item(account, id) as? ClientResult.Success)?.value?.let(::musicPhotoArtists).orEmpty()
            }
            val photo = credits.firstNotNullOfOrNull { artist ->
                (c.client.item(account, artist) as? ClientResult.Success)?.value?.let(::artistPhoto)
            }
            art = if (photo != null) imageRefUrl(account.server, photo, 1920) to true else cover to false
        }
        Crossfade(art, animationSpec = moving(500)) { (image, photo) ->
            AsyncImage(image, null, Modifier.fillMaxSize().then(if (photo) Modifier else Modifier.blur(52.dp)),
                contentScale = ContentScale.Crop, alignment = Alignment.TopCenter)
        }
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0f to Color.Black.copy(alpha = .30f), .11f to Color.Black.copy(alpha = .14f),
            .33f to Color.Black.copy(alpha = .20f), .67f to MusicInk.copy(alpha = .93f), 1f to MusicInk)))
    }
}

@Composable
private fun SongLyrics(c: DesktopController, account: Account, id: String, position: Long) {
    var retry by remember(id) { mutableIntStateOf(0) }
    val result by produceState<ClientResult<Lyrics?>?>(null, account, id, retry) {
        value = null
        value = c.client.lyrics(account, id)
    }
    if (result == null) { Text(tr("Loading…"), color = MaterialTheme.colorScheme.onSurfaceVariant); return }
    if (result is ClientResult.Failure) {
        TextButton({ retry++ }) { Text(tr("Couldn’t load lyrics · Retry")) }
        return
    }
    val lyrics = (result as? ClientResult.Success)?.value
    if (lyrics == null) { Text(tr("No lyrics for this song.")); return }
    val starts = remember(lyrics) { lyrics.lines.map { it.startMs } }
    val now = lyricLineAt(starts, position)
    val list = rememberLazyListState()
    var scrolled by remember(id) { mutableLongStateOf(0L) }
    LaunchedEffect(scrolled) {
        if (scrolled > 0) { delay(4000); scrolled = 0L }
    }
    val still = LocalLessMotion.current
    LaunchedEffect(id, now, scrolled) {
        if (now >= 0 && scrolled == 0L) { val up = -list.layoutInfo.viewportSize.height / 3; if (still) list.scrollToItem(now, up) else list.animateScrollToItem(now, up) }
    }
    Box {
        LazyColumn(state = list, modifier = Modifier.fillMaxSize().padding(end = 16.dp)
            .onPointerEvent(PointerEventType.Scroll) { scrolled = System.currentTimeMillis() }
            .onPreviewKeyEvent { if (it.key == Key.DirectionDown || it.key == Key.DirectionUp) scrolled = System.currentTimeMillis(); false }) {
            itemsIndexed(lyrics.lines) { index, line ->
                val start = line.startMs
                Text(if (lyrics.synced && line.text.isBlank()) "♪" else line.text, style = MaterialTheme.typography.titleLarge,
                    fontWeight = if (index == now) FontWeight.Bold else FontWeight.Normal,
                    color = Color.White.copy(alpha = if (!lyrics.synced || index == now) 1f else .56f),
                    modifier = Modifier.fillMaxWidth().then(if (start == null) Modifier else Modifier
                        .focusOutline().probe("lyric:$index").clickable { c.music.seekTo(start); scrolled = 0 })
                        .padding(12.dp))
            }
        }
        VerticalScrollbar(rememberScrollbarAdapter(list), Modifier.align(Alignment.CenterEnd))
    }
}
