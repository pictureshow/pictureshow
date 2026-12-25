/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.Icon
import androidx.tv.material3.LocalContentColor
import androidx.tv.material3.Text
import app.pictureshow.core.Account
import app.pictureshow.core.MediaItem
import app.pictureshow.core.counted
import app.pictureshow.core.imageUrl
import app.pictureshow.core.music.ArtistRole
import app.pictureshow.core.music.MusicListState
import app.pictureshow.core.music.MusicSection
import app.pictureshow.core.music.albumArtistLine
import app.pictureshow.core.music.musicCarriesOn
import app.pictureshow.core.music.musicListState
import app.pictureshow.core.music.trackArtistLine
import app.pictureshow.core.music.trackIsAvailable
import app.pictureshow.core.playback.Ticks
import app.pictureshow.core.tr
import app.pictureshow.core.trn
import app.pictureshow.tv.Rest
import app.pictureshow.tv.Surface
import app.pictureshow.tv.pictureFocus
import app.pictureshow.ui.DarkLook
import app.pictureshow.ui.TvLook
import kotlinx.coroutines.delay

/** "54m", or "1h 37m" for a long one, as film lengths are written, to the nearest minute; null when the server gives no lengths. */
internal fun musicLength(ticks: Long): String? {
    val minutes = ((ticks + 300_000_000L) / 600_000_000L).toInt()
    return when {
        ticks <= 0 -> null
        // For translators: how long an album plays, kept short: "54m", "1h 37m". h is hours, m is minutes.
        minutes < 60 -> tr("{m}m", "m" to minutes.coerceAtLeast(1))
        minutes % 60 == 0 -> tr("{h}h", "h" to minutes / 60)
        else -> tr("{h}h {m}m", "h" to minutes / 60, "m" to minutes % 60)
    }
}

internal fun albumsCounted(count: Int): String = trn(count, "{n} album", "{n} albums", "n" to counted(count))

internal fun songsCounted(count: Int): String = trn(count, "{n} song", "{n} songs", "n" to counted(count))

/** What a list holds, in words: "3,863 albums". */
internal fun musicCounted(section: MusicSection, count: Int): String {
    val n = "n" to counted(count)
    return when (section) {
        MusicSection.ALBUMS -> albumsCounted(count)
        MusicSection.ALBUM_ARTISTS -> trn(count, "{n} album artist", "{n} album artists", n)
        MusicSection.ARTISTS -> trn(count, "{n} artist", "{n} artists", n)
        MusicSection.SONGS -> songsCounted(count)
        MusicSection.GENRES -> trn(count, "{n} genre", "{n} genres", n)
        MusicSection.PLAYLISTS -> trn(count, "{n} playlist", "{n} playlists", n)
        MusicSection.FAVORITES -> trn(count, "{n} favorite", "{n} favorites", n)
    }
}

internal fun musicNoneYet(section: MusicSection): String = when (section) {
    MusicSection.ALBUMS -> tr("No albums here yet.")
    MusicSection.ALBUM_ARTISTS -> tr("No album artists here yet.")
    MusicSection.ARTISTS -> tr("No artists here yet.")
    MusicSection.SONGS -> tr("No songs here yet.")
    MusicSection.GENRES -> tr("No genres here yet.")
    MusicSection.PLAYLISTS -> tr("No playlists here yet.")
    MusicSection.FAVORITES -> tr("No favorites here yet.")
}

/** The line under a page's name: its year, how much is on it and how long that plays. */
internal fun musicPageFacts(state: MusicDetailState): String = listOfNotNull(
    state.item.productionYear?.toString()?.takeIf { state.isAlbum },
    state.albums.size.takeIf { it > 0 }?.let(::albumsCounted),
    state.tracks.size.takeIf { it > 0 && state.tracksComplete }?.let(::songsCounted),
    state.tracks.sumOf { it.runTimeTicks ?: 0L }.takeIf { state.tracksComplete && !state.isArtist }?.let(::musicLength)
).joinToString(", ")

private sealed interface SongLine {
    data class Disc(val number: Int?) : SongLine

    data class Song(val index: Int, val item: MediaItem) : SongLine
}

/**
 * Every music page on TV: an album, an artist, a playlist or a genre. The artist's photo and the name at left over the
 * page's buttons, the songs or the albums at right. Play is where the remote lands; while this page's music plays the
 * same button is Now playing and opens the player.
 */
@Composable
internal fun TvMusicDetail(
    vm: MusicDetailViewModel,
    host: MusicHost,
    openDownloads: () -> Unit = {},
    onNow: () -> Unit = {},
    onOpen: (MediaItem, ArtistRole?) -> Unit
) {
    val state by vm.state.collectAsStateWithLifecycle()
    val ui by host.state.collectAsStateWithLifecycle()
    val account = state.account
    val item = state.item
    val download = rememberMusicDownload(state, tv = true, openDownloads)
    var renaming by rememberSaveable { mutableStateOf(false) }
    var picking by rememberSaveable { mutableStateOf(false) }
    var pickingSong by rememberSaveable { mutableStateOf<String?>(null) }
    var editing by rememberSaveable { mutableStateOf(false) }
    var more by rememberSaveable { mutableStateOf(false) }
    var saved by remember { mutableStateOf(false) }
    var about by remember { mutableStateOf(false) }
    var songMenu by remember { mutableStateOf<MediaItem?>(null) }
    val play = remember { FocusRequester() }
    val songs = remember { FocusRequester() }
    val here = ui.current != null && ui.context == state.context
    val sounding = here && ui.sounding
    val canPlay = state.isGenre || state.tracks.any(::trackIsAvailable)

    var landed by remember { mutableStateOf(false) }
    LaunchedEffect(state.loading, canPlay) {
        if (state.loading || landed) return@LaunchedEffect
        repeat(8) {
            withFrameNanos { }
            if (play.requestIfAttached()) {
                landed = true
                return@LaunchedEffect
            }
        }
    }
    fun start(shuffle: Boolean, from: MediaItem? = null) {
        vm.allTracks { tracks -> account.musicPlay(tracks, from, state.context, item.name, shuffle)?.let(host::request) }
    }

    // A playlist and a genre have no artist of their own: they stand on the one that opens them.
    val face = when {
        state.isPlaylist -> ui.current?.track?.id?.takeIf { here }?.let { id -> state.tracks.firstOrNull { it.id == id } }
            ?: state.tracks.firstOrNull()
        state.isGenre -> state.albums.firstOrNull()
        else -> item
    }
    val photo = rememberMusicPhoto(account, remember(face) { face?.let(account::photoSource) })
    val cover = remember(item) { imageUrl(account.server, item, MUSIC_COVER_PIXELS) }
    TvMusicStage(
        photo,
        account,
        cover,
        Modifier.testTag("music:detail"),
        songs = {
            Column(Modifier.fillMaxSize()) {
                var tab by rememberSaveable { mutableStateOf("albums") }
                val both = state.albums.isNotEmpty() && state.tracks.isNotEmpty()
                val albums = state.albums.isNotEmpty() && (!both || tab == "albums")
                if (both) {
                    Spacer(Modifier.height(STAGE_TOP))
                    TvTabBar(
                        tabs = remember(state.albums.size) {
                            listOf(
                                TvTabItem("albums", tr("Albums"), "music:page:albums"),
                                TvTabItem("songs", tr("Songs"), "music:page:songs")
                            )
                        },
                        selected = tab,
                        onSelect = { tab = it },
                        rowTag = "music:page:tabs"
                    )
                }
                MusicPageState(state, vm)
                if (albums) {
                    MusicAlbumGrid(state.albums, account, Modifier.focusRequester(songs), top = if (both) 10.dp else STAGE_TOP + 6.dp) {
                        onOpen(it, null)
                    }
                } else if (state.tracks.isNotEmpty()) {
                    MusicSongList(
                        state = state,
                        ui = ui,
                        editing = editing,
                        modifier = Modifier.focusRequester(songs),
                        top = if (both) 8.dp else STAGE_TOP,
                        onPlay = { start(false, it) },
                        onMenu = { songMenu = it },
                        onMove = vm::moveEntry,
                        onRemove = vm::removeEntry
                    )
                }
            }
        }
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(18.dp)) {
            Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                if (state.isPlaylist || state.isGenre) {
                    if (state.isPlaylist) {
                        Box(Modifier.size(112.dp).clip(RoundedCornerShape(TvLook.pictureRadius))) {
                            CatalogArtwork(item, account, false, Modifier.fillMaxSize())
                        }
                    }
                } else if (!state.isArtist) {
                    MusicCover(cover, item.name, 112.dp, seed = item.id)
                } else if (photo is MusicPhoto.Cover && cover != null) {
                    Box(Modifier.size(112.dp).clip(CircleShape)) { CatalogArtwork(item, account, false, Modifier.fillMaxSize()) }
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(
                        item.name,
                        Modifier.testTag("music:title").semantics { heading() },
                        style = MusicType.title(item.name),
                        color = DarkLook.text,
                        maxLines = if (item.name.length > 52) 7 else 3,
                        overflow = TextOverflow.Ellipsis
                    )
                    val artist = when {
                        state.isAlbum -> albumArtistLine(item)
                        state.isTrack -> trackArtistLine(item).orEmpty()
                        else -> ""
                    }
                    if (artist.isNotBlank()) {
                        Text(artist, style = MusicType.line, color = DarkLook.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    val facts = musicPageFacts(state)
                    if (facts.isNotBlank()) Text(facts, style = MusicType.facts, color = MusicSoft)
                    val said = state.message?.let { it to true } ?: download?.status?.let { it.text to it.error }
                    said?.let { (text, loud) ->
                        Text(
                            text,
                            Modifier.testTag(if (state.message != null) "music:page:message" else "music:download-status")
                                .semantics { liveRegion = LiveRegionMode.Polite },
                            style = MusicType.facts,
                            color = if (loud) MusicWarm else MusicSoft
                        )
                    }
                }
            }
            Row(
                Modifier.focusProperties { up = songs }.focusRestorer(play).focusGroup().testTag("music:actions").height(48.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(11.dp)
            ) {
                if (editing) {
                    MusicMainButton(tr("Done"), { editing = false }, Modifier.focusRequester(play).testTag("music:edit")) {
                        Icon(tvIcon("check"), null, Modifier.size(22.dp))
                    }
                } else {
                    MusicMainButton(
                        if (sounding) {
                            tr("Now playing")
                        } else if (here && musicCarriesOn(ui.queue, host.positionMs() * Ticks.PER_MILLISECOND)) {
                            // For translators: the button that plays this album on from where it was paused.
                            tr("Continue")
                        } else {
                            tr("Play")
                        },
                        onClick = {
                            when {
                                sounding -> onNow()
                                here -> {
                                    host.play()
                                    onNow()
                                }
                                else -> start(false)
                            }
                        },
                        modifier = Modifier.focusRequester(play).testTag("music:play"),
                        enabled = canPlay && !state.busy
                    ) {
                        if (sounding) MusicBars(true, LocalContentColor.current) else Icon(tvIcon("play"), null, Modifier.size(22.dp))
                    }
                }
                MusicIconButton(tvIcon("shuffle"), tr("Shuffle"), "music:shuffle", { start(true) }, enabled = canPlay && !state.busy)
                if (!state.isGenre) {
                    val loved = item.userData.isFavorite
                    MusicIconButton(
                        tvIcon(if (loved) "heart" else "heart-outline"),
                        if (loved) tr("Remove from favorites") else tr("Add to favorites"),
                        "music:favorite",
                        { vm.favorite() },
                        on = false
                    )
                }
                download?.let { held ->
                    val status = held.status
                    MusicIconButton(
                        tvIcon(if (status?.ready == true) "check" else "download"),
                        if (status == null) {
                            tr("Download")
                        } else if (status.ready) {
                            tr("Downloaded")
                        } else {
                            tr("Downloading")
                        },
                        "music:page:download",
                        {
                            if (status == null) held.actions(state).firstOrNull { it.enabled }?.run?.invoke() else saved = true
                        }
                    )
                }
                MusicIconButton(tvIcon("more"), tr("More"), "music:more", { more = true })
            }
        }
    }
    LaunchedEffect(state.message) {
        if (state.message != null && state.edit.phase != "unknown") {
            delay(TV_MUSIC_MESSAGE_MS * 2)
            vm.dismissMessage()
        }
    }

    if (more) {
        val actions = musicPageActions(
            state,
            canPlay,
            playNext = { vm.allTracks { host.playNext(account, playableMusic(account, it)) } },
            addToQueue = { vm.allTracks { host.append(account, playableMusic(account, it)) } },
            addToPlaylist = { picking = true },
            instantMix = {
                vm.instantMix(item.id) { mix ->
                    account.musicPlay(mix, null, "mix:${item.id}", tr("Instant mix of {name}", "name" to item.name))?.let(host::request)
                }
            },
            rename = { renaming = true }
        ) + buildList {
            if (state.isPlaylist && state.canEdit) {
                add(MusicPageAction(tr("Move or remove songs"), "music:edit", state.tracks.isNotEmpty()) { editing = true })
            }
            if (state.isPlaylist &&
                state.edit.phase == "unknown"
            ) {
                add(MusicPageAction(tr("Check the playlist"), "music:check", true, vm::reload))
            }
            item.albumArtists.firstOrNull()?.id?.takeIf { state.isAlbum }?.let { id ->
                add(
                    MusicPageAction(tr("Go to artist"), "music:artist-page", true) {
                        onOpen(MediaItem(id = id, name = albumArtistLine(item), type = "MusicArtist"), ArtistRole.ALBUM_ARTIST)
                    }
                )
            }
            // For translators: opens the album's or artist's own text.
            if (!item.overview.isNullOrBlank()) add(MusicPageAction(tr("About"), "music:about", true) { about = true })
        }
        TvMusicMenu(item.name, actions) { more = false }
    }
    if (saved) TvMusicMenu(item.name, download?.actions(state).orEmpty(), facts = download?.status?.text) { saved = false }
    if (about) {
        TvDialog(item.name, { about = false }) {
            val ok = remember { FocusRequester() }
            Text(item.overview.orEmpty(), style = MusicType.facts, maxLines = 14, overflow = TextOverflow.Ellipsis)
            app.pictureshow.tv.Button({ about = false }, Modifier.focusRequester(ok)) { Text(tr("OK")) }
            LaunchedEffect(Unit) { ok.requestIfAttached() }
        }
    }
    songMenu?.let { song ->
        TvMusicMenu(
            song.name,
            musicRowActions(song, account, host, onOpen, { pickingSong = song.id }, { vm.favorite(song.id) }, page = item)
        ) { songMenu = null }
    }
    pickingSong?.let { id -> TvPlaylistPicker(account, listOf(id)) { pickingSong = null } }
    if (picking) TvPlaylistPicker(account, state.tracks.filter(::trackIsAvailable).map(MediaItem::id)) { picking = false }
    if (renaming) TvRenamePlaylist(item.name, vm::rename) { renaming = false }
    download?.controller?.let { TvMusicDownloadAsk(it) }
}

internal val MusicWarm = DarkLook.error

/** What holding OK on a song offers, wherever the song is listed. [page] is the page it's on, which needs no link to itself. */
internal fun musicRowActions(
    song: MediaItem,
    account: Account,
    host: MusicHost,
    onOpen: (MediaItem, ArtistRole?) -> Unit,
    onPlaylist: () -> Unit,
    onFavorite: (() -> Unit)?,
    page: MediaItem? = null
): List<MusicPageAction> = buildList {
    val track = account.musicTrack(song)
    add(MusicPageAction(tr("Play next"), "music:song:next", true) { host.playNext(account, listOf(track)) })
    add(MusicPageAction(tr("Add to queue"), "music:song:queue", true) { host.append(account, listOf(track)) })
    add(MusicPageAction(tr("Add to playlist"), "music:song:playlist", true, onPlaylist))
    onFavorite?.let {
        val label = if (song.userData.isFavorite) tr("Remove from favorites") else tr("Add to favorites")
        add(MusicPageAction(label, "music:song:favorite", true, it))
    }
    song.albumId?.takeIf { it != page?.id }?.let { album ->
        add(
            MusicPageAction(tr("Go to album"), "music:song:album", true) {
                onOpen(
                    MediaItem(
                        id = album,
                        name = song.album.orEmpty(),
                        type = "MusicAlbum",
                        albumArtist = song.albumArtist,
                        albumArtists = song.albumArtists
                    ),
                    null
                )
            }
        )
    }
    song.artistItems.firstOrNull()?.takeIf { it.id != page?.id }?.let { artist ->
        add(
            MusicPageAction(tr("Go to {artist}", "artist" to artist.name), "music:song:artist", true) {
                onOpen(MediaItem(id = artist.id, name = artist.name, type = "MusicArtist"), ArtistRole.ARTIST)
            }
        )
    }
}

@Composable
private fun MusicPageState(state: MusicDetailState, vm: MusicDetailViewModel) {
    val words = when (musicListState(state.loading, state.tracks.size + state.albums.size, state.error)) {
        MusicListState.LOADING -> tr("Loading…")
        MusicListState.INACCESSIBLE -> tr("This account can't open this music.")
        MusicListState.EXPIRED -> tr("Your session has expired. Sign in again.")
        MusicListState.FAILED -> state.error?.message ?: tr("Couldn't load this.")
        MusicListState.EMPTY -> musicEmptyDetail(state.isAlbum)
        MusicListState.READY -> state.error?.message
    } ?: return
    val failed = state.error != null && !state.loading
    val retry = remember { FocusRequester() }
    Column(Modifier.padding(top = STAGE_TOP + 10.dp, start = 14.dp, bottom = 8.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        // A page that answers at once never flashes the word.
        if (!state.loading || rememberAfterDelay(state.loading, 500)) {
            Text(words, style = MusicType.song, color = if (failed) MusicWarm else MusicSoft)
        }
        if (failed) {
            MusicMainButton(tr("Try again"), vm::reload, Modifier.focusRequester(retry)) {
                Icon(tvIcon("restart"), null, Modifier.size(22.dp))
            }
            LaunchedEffect(Unit) { if (state.tracks.isEmpty()) retry.requestIfAttached() }
        }
    }
}

/**
 * The songs of a page, the playing one lit. Coming in from the page's buttons lands on the song the viewer left, else
 * the playing one, else the first; the list opens with the playing song in view.
 */
@Composable
private fun MusicSongList(
    state: MusicDetailState,
    ui: MusicUi,
    editing: Boolean,
    modifier: Modifier,
    top: androidx.compose.ui.unit.Dp,
    onPlay: (MediaItem) -> Unit,
    onMenu: (MediaItem) -> Unit,
    onMove: (String, Int) -> Unit,
    onRemove: (String) -> Unit
) {
    var lift by remember { mutableStateOf<MusicLift?>(null) }
    val tracks = state.tracks.withLift(lift) { it.playlistItemId ?: it.id }
    val lines = remember(tracks, state.discs) {
        val discs = state.discs.takeIf { state.isAlbum && it.size > 1 }
        if (discs == null) {
            tracks.mapIndexed(SongLine::Song)
        } else {
            val byId = tracks.associateBy(MediaItem::id)
            var at = 0
            discs.flatMap { disc -> listOf(SongLine.Disc(disc.disc)) + disc.tracks.mapNotNull(byId::get).map { SongLine.Song(at++, it) } }
        }
    }
    val playing = ui.current?.track?.id
    val playingLine = lines.indexOfFirst { it is SongLine.Song && it.item.id == playing }
    val list = rememberLazyListState(initialFirstVisibleItemIndex = (playingLine - 2).coerceAtLeast(0))
    val focus = remember { mutableMapOf<Int, FocusRequester>() }
    var last by rememberSaveable { mutableStateOf(-1) }
    val credit = remember(state.item) { if (state.isArtist) state.item.name else albumArtistLine(state.item).ifBlank { null } }
    var spoken by remember { mutableStateOf("") }
    fun hold() = list.requestScrollToItem(list.firstVisibleItemIndex, list.firstVisibleItemScrollOffset)
    LaunchedEffect(lift, state.tracks, state.edit.phase) {
        val moved = lift ?: return@LaunchedEffect
        if (moved.dropped) {
            val there = state.tracks.getOrNull(moved.index)?.let { it.playlistItemId ?: it.id } == moved.entry
            if (!there) delay(6_000)
            lift = null
        }
    }
    BackHandler(enabled = lift?.dropped == false) {
        hold()
        lift = null
    }
    LazyColumn(
        modifier.fillMaxSize().fadesUnder(top) { list.canScrollBackward }.testTag("music:songs")
            .musicLiftKeys(
                { lift },
                tracks.lastIndex,
                onMove = { to ->
                    hold()
                    lift = lift?.copy(index = to)
                    spoken = placeOf(to, tracks.size)
                },
                onDrop = {
                    lift?.let { moved ->
                        if (state.tracks.getOrNull(moved.index)?.playlistItemId == moved.entry) {
                            lift = null
                        } else {
                            lift = moved.copy(dropped = true)
                            onMove(moved.entry, moved.index)
                        }
                    }
                }
            )
            .focusProperties {
                onEnter = {
                    val seen = list.layoutInfo.visibleItemsInfo.map { it.index }
                    val target = listOf(last, playingLine).firstOrNull { it in seen && focus.containsKey(it) }
                        ?: seen.firstOrNull(focus::containsKey)
                    target?.let { focus[it]?.requestFocus() }
                }
            }.focusGroup(),
        state = list,
        contentPadding = PaddingValues(top = top, bottom = 44.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        itemsIndexed(
            lines,
            key = { index, line ->
                when (line) {
                    is SongLine.Disc -> "disc:${line.number}"
                    is SongLine.Song -> line.item.playlistItemId ?: "${line.item.id}:$index"
                }
            }
        ) { index, line ->
            when (line) {
                is SongLine.Disc -> Text(
                    tr("Disc {n}", "n" to (line.number ?: 1)),
                    Modifier.padding(start = 14.dp, top = if (index == 0) 4.dp else 18.dp, bottom = 6.dp).semantics { heading() },
                    style = MusicType.facts,
                    color = MusicSoft
                )
                is SongLine.Song -> {
                    val song = line.item
                    val entry = song.playlistItemId
                    val requester = remember { FocusRequester() }
                    DisposableEffect(index) {
                        focus[index] = requester
                        onDispose { if (focus[index] === requester) focus.remove(index) }
                    }
                    val lit = song.id == playing && !ui.putAway
                    val sounding = lit && ui.sounding
                    val open = trackIsAvailable(song)
                    val number = musicRowNumber(state.item, song, line.index)
                    val edits = editing && entry != null
                    MusicSongRow(
                        title = song.name,
                        tag = "music:track:${entry ?: song.id}",
                        beside = if (open) trackArtistLine(song, credit) else tr("Not available"),
                        time = song.runTimeTicks?.takeIf { it > 0 }?.let { formatMusicTime(it / 10_000) },
                        playing = lit,
                        sounding = sounding,
                        enabled = open || edits,
                        moving = lift?.entry == entry && lift?.dropped == false,
                        onClick = { if (open) onPlay(song) },
                        onHold = { onMenu(song) }.takeIf { !edits },
                        modifier = Modifier.focusRequester(requester),
                        outer = (if (edits) Modifier.animateItem(fadeInSpec = null, fadeOutSpec = null) else Modifier)
                            .onFocusChanged { if (it.hasFocus) last = index },
                        actions = if (entry != null && editing) {
                            listOf(
                                MusicRowAction(tvIcon("move"), tr("Move {name}", "name" to song.name), "music:edit:move:$entry") {
                                    lift = MusicLift(entry, line.index)
                                },
                                MusicRowAction(
                                    touchActionIcon("close"),
                                    tr("Remove {name}", "name" to song.name),
                                    "music:edit:remove:$entry"
                                ) {
                                    focus[index + 1]?.requestIfAttached() ?: focus[index - 1]?.requestIfAttached()
                                    onRemove(entry)
                                }
                            )
                        } else {
                            listOf(
                                MusicRowAction(
                                    tvIcon("more"),
                                    tr("More for {name}", "name" to song.name),
                                    "music:more:${entry ?: song.id}"
                                ) {
                                    onMenu(song)
                                }
                            )
                        },
                        readerActions = listOf(
                            CustomAccessibilityAction(tr("More")) {
                                onMenu(song)
                                true
                            }
                        ),
                        lead = { color ->
                            Box(Modifier.width(if (number.isBlank() && !lit) 0.dp else 38.dp)) {
                                if (lit) {
                                    MusicBars(sounding, color, size = 20.dp)
                                } else if (number.isNotBlank()) {
                                    Text(number, style = MusicType.time, color = color, maxLines = 1)
                                }
                            }
                        }
                    )
                }
            }
        }
    }
    Box(Modifier.semantics { liveRegion = LiveRegionMode.Polite }.semantics { if (spoken.isNotEmpty()) contentDescription = spoken })
}

// For translators: a song's place in a list: "3 of 12".
internal fun placeOf(index: Int, count: Int): String = tr("{n} of {total}", "n" to index + 1, "total" to count)

/** Albums at three across, the page's right side. */
@Composable
private fun MusicAlbumGrid(
    albums: List<MediaItem>,
    account: Account,
    modifier: Modifier,
    top: androidx.compose.ui.unit.Dp,
    onOpen: (MediaItem) -> Unit
) {
    val grid = rememberLazyGridState()
    LazyVerticalGrid(
        GridCells.Fixed(3),
        modifier.fillMaxSize().fadesUnder(top) { grid.canScrollBackward }.focusRestorer().focusGroup().testTag("music:albums"),
        state = grid,
        contentPadding = PaddingValues(start = 10.dp, end = 10.dp, top = top, bottom = 44.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        itemsIndexed(albums, key = { _, it -> it.id }) { _, album ->
            MusicCard(album, account, line = album.productionYear?.toString().orEmpty()) { onOpen(album) }
        }
    }
}

/**
 * An album, artist, playlist or genre as a cover with its name. Focus rings the cover; nothing is boxed. A null [item] is
 * a place still being read: it is the same control, so the remote stays on it when its cover arrives.
 */
@Composable
internal fun MusicCard(
    item: MediaItem?,
    account: Account,
    modifier: Modifier = Modifier,
    line: String = item?.let { albumArtistLine(it).ifBlank { it.productionYear?.toString().orEmpty() } }.orEmpty(),
    onHold: (() -> Unit)? = null,
    onClick: () -> Unit
) {
    val focused = remember { mutableStateOf(false) }
    val round = item?.type == "MusicArtist"
    val shape = if (round) CircleShape else CardArtShape
    Surface(
        onClick = onClick,
        onLongClick = onHold,
        modifier = modifier.fillMaxWidth().onFocusChanged { focused.value = it.isFocused }
            .testTag(if (round) "music:artist:${item?.id}" else "music:card:${item?.id}")
            .semantics { contentDescription = listOf(item?.name ?: tr("Loading"), line).filter(String::isNotBlank).joinToString(", ") },
        rest = Rest.Bare
    ) {
        Column(horizontalAlignment = if (round) Alignment.CenterHorizontally else Alignment.Start) {
            Box(
                Modifier.fillMaxWidth().aspectRatio(1f).pictureFocus(focused, round).clip(shape)
                    .background(DarkLook.quietButton)
            ) { item?.let { CatalogArtwork(it, account, false, Modifier.fillMaxSize()) } }
            Spacer(Modifier.height(TvLook.captionGap))
            MusicMarquee(item?.name.orEmpty(), focused.value, MusicType.songDetail, Modifier, strong = true)
            if (line.isNotBlank() || item == null) {
                Text(
                    line,
                    Modifier,
                    style = MusicType.caption,
                    color = MusicSoft,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
private fun TvRenamePlaylist(before: String, onSave: (String) -> Unit, onClose: () -> Unit) {
    var name by rememberSaveable { mutableStateOf(before) }
    TvDialog(tr("Rename playlist"), onClose) {
        TvTextEntry(name, tr("Name"), { name = it }, "music:rename-field")
        Row(Modifier.widthIn(max = 400.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            app.pictureshow.tv.Button({
                onSave(name)
                onClose()
            }, enabled = name.isNotBlank()) { Text(tr("Save")) }
            app.pictureshow.tv.Button(onClose) { Text(tr("Cancel")) }
        }
    }
}
