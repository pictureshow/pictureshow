/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import android.widget.Toast
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.pictureshow.core.Account
import app.pictureshow.core.MediaItem
import app.pictureshow.core.music.ArtistRole
import app.pictureshow.core.music.MusicListState
import app.pictureshow.core.music.albumArtistLine
import app.pictureshow.core.music.musicCarriesOn
import app.pictureshow.core.music.musicListState
import app.pictureshow.core.music.trackIsAvailable
import app.pictureshow.core.playback.Ticks
import app.pictureshow.core.tr
import app.pictureshow.ui.DarkLook
import app.pictureshow.ui.PlayerLook
import app.pictureshow.ui.look.LinearProgressIndicator
import app.pictureshow.ui.look.OutlinedButton
import app.pictureshow.ui.look.OutlinedTextField

internal fun musicFacts(state: MusicDetailState): String = listOfNotNull(
    state.item.productionYear?.toString(),
    state.albums.size.takeIf { it > 0 }?.let(::albumsCounted),
    state.tracks.size.takeIf { it > 0 && state.tracksComplete }?.let(::songsCounted),
    state.tracks.takeIf { state.tracksComplete && !state.isArtist }?.let { rows -> musicLength(rows.sumOf { it.runTimeTicks ?: 0 }) }
).joinToString(", ")

/**
 * An album, an artist, a playlist or a genre: the artist's photo at the top, one big Play, four icons, and the songs
 * with the playing one lit. The page's photo is the player's too, so opening the player carries it on.
 */
@Composable
internal fun TouchMusicDetail(
    vm: MusicDetailViewModel,
    host: MusicHost,
    onOpen: (MediaItem, ArtistRole?) -> Unit,
    onBack: () -> Unit,
    onPlayElsewhere: (MusicPlay) -> Unit = {},
    openDownloads: () -> Unit = {}
) {
    val state by vm.state.collectAsStateWithLifecycle()
    val ui by host.state.collectAsState()
    val context = LocalContext.current
    val account = state.account
    val download = rememberMusicDownload(state, tv = false, openDownloads)
    LaunchedEffect(state.message) {
        state.message?.let {
            Toast.makeText(context, it, Toast.LENGTH_LONG).show()
            vm.dismissMessage()
        }
    }
    var renaming by rememberSaveable { mutableStateOf(false) }
    var picking by rememberSaveable { mutableStateOf(false) }
    var editing by rememberSaveable { mutableStateOf(false) }
    fun ready(shuffle: Boolean, start: MediaItem? = null, then: (MusicPlay) -> Unit = host::request) {
        vm.allTracks { tracks -> account.musicPlay(tracks, start, state.context, state.item.name, shuffle)?.let(then) }
    }
    val canPlay = (state.isGenre || state.tracks.any(::trackIsAvailable)) && !state.busy
    val here = ui.current != null && ui.context == state.context && ui.account?.key == account.key
    // A playlist has no artist of its own, so its first song's stands for it.
    val photoSource = remember(state.item, state.isPlaylist, state.tracks.firstOrNull()?.id) {
        if (state.isPlaylist) state.tracks.firstOrNull()?.let(account::photoSource) else account.photoSource(state.item)
    }
    val photo = rememberMusicPhoto(account, photoSource)
    val list = rememberLazyListState()
    val density = LocalDensity.current
    val short = isShortTouchWindow()
    val rail = isRailTouchWindow()
    val windowHeight = with(density) { LocalWindowInfo.current.containerSize.height.toDp() }
    val photoHeight = if (short) 210.dp else (windowHeight * 0.36f).coerceIn(230.dp, 420.dp)
    val clock = with(density) { WindowInsets.statusBars.getTop(this).toDp() }
    var titleHeight by remember { mutableIntStateOf(0) }
    val ground = MaterialTheme.colorScheme.background

    BoxWithConstraints(Modifier.fillMaxSize().testTag("music:detail")) {
        val wide = maxWidth >= 600.dp
        val columns = musicColumns(maxWidth)
        val edge = if (wide) 24.dp else 16.dp
        // Sideways a photo as wide as the page is a strip that cuts off heads, so it stands beside the title and the buttons.
        val sideways = rail && !short && maxWidth > windowHeight
        val tall = if (sideways) photoHeight + 112.dp else photoHeight
        val across = if (sideways) touchHeroSidewaysWidth(tall, maxWidth) else maxWidth
        val words = if (sideways) touchHeroWordsWidth(across, maxWidth, edge) else Dp.Unspecified
        val passed = { if (list.firstVisibleItemIndex > 0) Float.MAX_VALUE else list.firstVisibleItemScrollOffset.toFloat() }
        MusicPhotoImage(
            photo,
            account,
            Modifier.align(Alignment.TopEnd).width(across).offset { IntOffset(0, -clock.roundToPx()) }.height(tall)
                .graphicsLayer {
                    // Slower than the page, and out of the way once the page has covered it.
                    val by = passed()
                    translationY = -minOf(by, size.height) * 0.6f
                    alpha = (1f - by / (size.height * 0.8f).coerceAtLeast(1f)).coerceIn(0f, 1f)
                }
                .drawWithCache {
                    // The clock's and the buttons' shade, then the page's own ground, up past however tall the title stands.
                    val shade = Brush.verticalGradient(0f to PlayerLook.shade.copy(alpha = 0.35f), 0.3f to Color.Transparent)
                    val above = if (sideways) size.height else size.height - titleHeight - 40.dp.toPx()
                    val from = above.coerceIn(0f, size.height * 0.5f) / size.height.coerceAtLeast(1f)
                    val solid = from + (1f - from) * 0.5f
                    val foot = Brush.verticalGradient(from to Color.Transparent, solid to ground.copy(alpha = 0.66f), 1f to ground)
                    val side = if (rail && !short) touchHeroSide(ground, sideways, layoutDirection) else null
                    onDrawWithContent {
                        drawContent()
                        drawRect(shade)
                        drawRect(foot)
                        side?.let { drawRect(it) }
                    }
                },
            cover = photoSource?.cover
        )
        LazyColumn(Modifier.fillMaxSize().testTag("music:detail:list"), state = list, contentPadding = PaddingValues(bottom = 20.dp)) {
            item(key = "header") {
                Column {
                    Box(
                        Modifier.fillMaxWidth().heightIn(min = photoHeight - clock).padding(start = edge, end = edge, top = 56.dp),
                        contentAlignment = Alignment.BottomStart
                    ) {
                        val title = Modifier.widthIn(max = words).onSizeChanged { titleHeight = it.height }
                        MusicDetailTitle(state, account, photo, short, title, onOpen)
                    }
                    MusicDetailActions(
                        state,
                        Modifier.padding(horizontal = edge).widthIn(max = 560.dp),
                        playing = here && ui.sounding,
                        paused = here && !ui.sounding && musicCarriesOn(ui.queue, host.positionMs() * Ticks.PER_MILLISECOND),
                        canPlay = canPlay,
                        download = download,
                        onPlay = { if (here) host.toggle() else ready(false) },
                        onShuffle = { ready(true) },
                        onFavorite = { vm.favorite() },
                        onElsewhere = { ready(false, then = onPlayElsewhere) },
                        onMix = {
                            vm.instantMix(state.item.id) { mix ->
                                account.musicPlay(
                                    mix,
                                    null,
                                    "mix:${state.item.id}",
                                    tr("Instant mix of {name}", "name" to state.item.name)
                                )?.let(host::request)
                            }
                        }
                    )
                    MusicDetailNotes(state, download, vm, Modifier.padding(horizontal = edge))
                }
            }
            if (state.albums.isNotEmpty()) {
                item(key = "albums") { MusicShelfHeading(tr("Albums")) }
                state.albums.chunked(columns).forEach { row ->
                    item(key = "row:${row.first().id}", contentType = "albums") {
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = edge, vertical = 7.dp),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            row.forEach { album -> MusicCard(album, account, Modifier.weight(1f)) { onOpen(album, null) } }
                            repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
                        }
                    }
                }
            }
            if (state.isArtist && state.tracks.isNotEmpty()) item(key = "songs") { MusicShelfHeading(tr("Songs")) }
            val discs = state.discs.takeIf { state.isAlbum && it.size > 1 }
            if (discs != null) {
                val byId = state.tracks.associateBy(MediaItem::id)
                discs.forEach { disc ->
                    item(key = "disc:${disc.disc}") {
                        Text(
                            tr("Disc {n}", "n" to disc.disc),
                            Modifier.padding(start = 16.dp, top = 16.dp, bottom = 6.dp).semantics { heading() },
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    songs(state, disc.tracks.mapNotNull(byId::get), account, host, onOpen, { ready(false, it) }, vm)
                }
            } else {
                songs(state, state.tracks, account, host, onOpen, { ready(false, it) }, vm, editing)
            }
        }
        // The page's name takes the photo's place as the cover reaches the buttons, so nothing slides under them bare.
        val covered by remember(photoHeight) {
            derivedStateOf {
                with(density) {
                    val block = maxOf((photoHeight - clock).toPx(), 56.dp.toPx() + titleHeight)
                    passed() > block - titleHeight - 60.dp.toPx()
                }
            }
        }
        val bar by animateFloatAsState(if (covered) 1f else 0f, label = "bar")
        Row(
            Modifier.fillMaxWidth()
                .drawWithContent {
                    drawRect(
                        ground.copy(alpha = bar),
                        topLeft = androidx.compose.ui.geometry.Offset(0f, -clock.toPx()),
                        size = size.copy(
                            height =
                            size.height + clock.toPx()
                        )
                    )
                    drawContent()
                }
                .padding(horizontal = 6.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            MusicDiscButton("back", tr("Back"), Modifier.testTag("touch:back"), fade = { 1f - bar }, onClick = onBack)
            Box(Modifier.weight(1f).padding(horizontal = 8.dp)) {
                if (covered) {
                    Text(
                        state.item.name,
                        Modifier.graphicsLayer { alpha = bar },
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            if (state.isPlaylist && state.canEdit && editing) {
                TextButton({ editing = false }, Modifier.heightIn(min = 48.dp).testTag("music:edit")) { Text(tr("Done")) }
            }
            MusicMenuButton(tr("More"), Modifier.testTag("music:more"), disc = true, fade = { 1f - bar }) {
                musicPageActions(
                    state,
                    canPlay,
                    playNext = { vm.allTracks { tracks -> host.playNext(account, playableMusic(account, tracks)) } },
                    addToQueue = { vm.allTracks { tracks -> host.append(account, playableMusic(account, tracks)) } },
                    addToPlaylist = { picking = true },
                    instantMix = {
                        vm.instantMix(state.item.id) { mix ->
                            val name = tr("Instant mix of {name}", "name" to state.item.name)
                            account.musicPlay(mix, null, "mix:${state.item.id}", name)?.let(host::request)
                        }
                    },
                    rename = { renaming = true },
                    download = download?.actions(state).orEmpty()
                ) + listOfNotNull(
                    MusicPageAction(if (editing) tr("Done editing") else tr("Edit songs"), "music:edit-songs", true) { editing = !editing }
                        .takeIf { state.isPlaylist && state.canEdit && state.tracks.isNotEmpty() },
                    state.item.albumArtists.firstOrNull()?.takeIf { state.isAlbum && it.id.isNotBlank() }?.let { artist ->
                        MusicPageAction(tr("Go to artist"), "music:go-artist", true) {
                            onOpen(MediaItem(id = artist.id, name = artist.name, type = "MusicArtist"), ArtistRole.ALBUM_ARTIST)
                        }
                    }
                )
            }
        }
    }
    if (renaming) {
        var name by rememberSaveable { mutableStateOf(state.item.name) }
        AlertDialog(
            onDismissRequest = { renaming = false },
            title = { Text(tr("Rename playlist")) },
            text = {
                OutlinedTextField(name, { name = it }, singleLine = true, modifier = Modifier.fillMaxWidth().testTag("music:rename-field"))
            },
            confirmButton = {
                TextButton(onClick = {
                    vm.rename(name)
                    renaming = false
                }, enabled = name.isNotBlank()) { Text(tr("Save")) }
            },
            dismissButton = { TextButton(onClick = { renaming = false }) { Text(tr("Cancel")) } }
        )
    }
    if (picking) TouchPlaylistPicker(account, state.tracks.filter(::trackIsAvailable).map(MediaItem::id)) { picking = false }
    download?.controller?.let { TouchMusicDownloadAsk(it) }
}

private fun LazyListScope.songs(
    state: MusicDetailState,
    rows: List<MediaItem>,
    account: Account,
    host: MusicHost,
    onOpen: (MediaItem, ArtistRole?) -> Unit,
    onPlay: (MediaItem) -> Unit,
    vm: MusicDetailViewModel,
    editing: Boolean = false
) {
    // A server can list one song twice on an album or a playlist; the place in the page keeps each key its own.
    val first = rows.firstOrNull()?.let { state.tracks.indexOf(it) } ?: 0
    items(
        rows.size,
        key = { at -> rows[at].let { "song:${it.playlistItemId ?: "${it.id}:${first + at}"}" } },
        contentType = { "song" }
    ) { at ->
        val row = rows[at]
        val entry = row.playlistItemId
        val edits = if (editing && entry != null) {
            listOf(
                MusicRowEdit("up", tr("Move up"), "chevron-up", at > 0) { vm.moveEntry(entry, at - 1) },
                MusicRowEdit("down", tr("Move down"), "chevron-down", at < rows.lastIndex) { vm.moveEntry(entry, at + 1) },
                MusicRowEdit("remove", tr("Remove from playlist"), "close", true) { vm.removeEntry(entry) }
            )
        } else {
            emptyList()
        }
        TouchMusicSongRow(
            row,
            if (state.isArtist) state.item.name else albumArtistLine(state.item).ifBlank { null },
            account,
            host,
            onPlay = { onPlay(row) },
            onOpen = onOpen,
            onFavorite = { vm.favorite(row.id) },
            // A mixed list shows whose record each song is from; an album's own songs are numbered.
            number = if (state.isAlbum) row.indexNumber?.toString() ?: (at + 1).toString() else "",
            inAlbum = state.isAlbum,
            edits = edits,
            modifier = Modifier.animateItem(fadeInSpec = null, fadeOutSpec = null)
        )
    }
}

@Composable
private fun MusicDetailTitle(
    state: MusicDetailState,
    account: Account,
    photo: MusicPhoto,
    short: Boolean,
    modifier: Modifier,
    onOpen: (MediaItem, ArtistRole?) -> Unit
) {
    val side = if (short) 92.dp else 104.dp
    Row(modifier.fillMaxWidth().padding(bottom = 4.dp), verticalAlignment = Alignment.Bottom) {
        val cover = Modifier.padding(end = 16.dp).size(side)
        when {
            // An artist's photo is their picture. One with none gets the round one their card has.
            state.isArtist -> if (photo is MusicPhoto.Cover) {
                MusicItemCover(state.item, account, cover.clip(CircleShape), shape = CircleShape, missing = "person")
            }
            state.isGenre -> Unit
            state.isPlaylist -> TouchCatalogArtwork(state.item, account, false, cover.clip(MaterialTheme.shapes.small))
            else -> MusicItemCover(
                state.item,
                account,
                cover.shadow(12.dp, MaterialTheme.shapes.small).testTag("music:detail:cover"),
                state.item.name
            )
        }
        Column(Modifier.weight(1f)) {
            val size = musicTitleSize(state.item.name, if (state.isArtist || state.isGenre) 36 else 28)
            Text(
                state.item.name,
                Modifier.testTag("music:detail:title").semantics { heading() },
                fontSize = size,
                lineHeight = size * 1.15f,
                color = DarkLook.text
            )
            val artist = albumArtistLine(state.item)
            if (artist.isNotBlank() && !state.isArtist) {
                val link = state.item.albumArtists.firstOrNull()?.takeIf { it.id.isNotBlank() }
                Text(
                    artist,
                    Modifier.padding(top = 4.dp).clip(MaterialTheme.shapes.extraSmall).clickable(link != null, tr("Go to artist")) {
                        link?.let { onOpen(MediaItem(id = it.id, name = it.name, type = "MusicArtist"), ArtistRole.ALBUM_ARTIST) }
                    },
                    style = MaterialTheme.typography.titleMedium,
                    color = DarkLook.text,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
            // Its line is kept while the songs are read, so the title doesn't step up when they land.
            Text(
                musicFacts(state),
                Modifier.padding(top = 2.dp).testTag("music:facts"),
                minLines = 1,
                style = MaterialTheme.typography.bodySmall,
                color = DarkLook.second
            )
        }
    }
}

@Composable
private fun MusicDetailActions(
    state: MusicDetailState,
    modifier: Modifier,
    playing: Boolean,
    paused: Boolean,
    canPlay: Boolean,
    download: MusicDownload?,
    onPlay: () -> Unit,
    onShuffle: () -> Unit,
    onFavorite: () -> Unit,
    onElsewhere: () -> Unit,
    onMix: () -> Unit
) {
    Column(modifier.padding(top = 12.dp).testTag("music:actions")) {
        Button(
            onClick = onPlay,
            enabled = canPlay,
            modifier = Modifier.fillMaxWidth().heightIn(min = 50.dp).testTag("music:play")
        ) {
            Icon(remember(playing) { musicIcon(if (playing) "pause" else "play") }, null, Modifier.size(22.dp))
            Text(
                // This album's song is paused: the button carries on from there, as on TV (MUS-13).
                when {
                    playing -> tr("Pause")
                    paused -> tr("Continue")
                    else -> tr("Play")
                },
                Modifier.padding(start = 10.dp),
                style = MaterialTheme.typography.titleMedium
            )
        }
        val status = download?.status
        val saved = when {
            status == null -> tr("Download")
            status.ready -> tr("Downloaded")
            // For translators: under an icon that stops a download that is still running.
            else -> tr("Stop")
        }
        val captions = listOfNotNull(tr("Shuffle"), tr("Favorite"), tr("Play on TV"), if (download != null) tr("Downloaded") else null)
        Box(Modifier.padding(top = 4.dp, bottom = 6.dp)) {
            TouchHeroIconRow(captions, cells = 4) {
                MusicDetailIcon("shuffle", tr("Shuffle"), tr("Shuffle"), canPlay, "music:shuffle", onClick = onShuffle)
                if (!state.isGenre) {
                    val favorite = state.item.userData.isFavorite
                    MusicDetailIcon(
                        if (favorite) "heart" else "heart-outline",
                        tr("Favorite"),
                        if (favorite) tr("Remove from favorites") else tr("Add to favorites"),
                        true,
                        "music:favorite",
                        on = favorite,
                        onClick = onFavorite
                    )
                }
                MusicDetailIcon("cast", tr("Play on TV"), tr("Play on TV"), canPlay, "music:elsewhere", onClick = onElsewhere)
                if (download != null) {
                    MusicDetailIcon(
                        when {
                            status == null -> "download"
                            status.ready -> "check"
                            else -> "close"
                        },
                        saved,
                        when {
                            status == null -> tr("Download")
                            status.ready -> tr("Downloaded. Remove download")
                            else -> tr("Stop download")
                        },
                        status != null || canPlay && state.tracksComplete,
                        "music:download-icon",
                        on = status?.ready == true
                    ) { if (status == null) download.controller.request(state) else download.controller.askRemove(state, status.ready) }
                } else {
                    // For translators: short for "Instant mix", songs like this one that the server picks. Under an icon.
                    MusicDetailIcon("note", tr("Mix"), tr("Instant mix"), !state.busy, "music:mix-icon", onClick = onMix)
                }
            }
        }
    }
}

@Composable
private fun RowScope.MusicDetailIcon(
    icon: String,
    caption: String,
    spoken: String,
    enabled: Boolean,
    tag: String,
    on: Boolean = false,
    onClick: () -> Unit
) = TouchHeroIcon(remember(icon) { musicIcon(icon) }, caption, spoken, enabled, Modifier.weight(1f).testTag(tag), on, onClick = onClick)

/** What isn't there every time: how a download is going, the album's own words, and what went wrong. */
@Composable
private fun MusicDetailNotes(state: MusicDetailState, download: MusicDownload?, vm: MusicDetailViewModel, modifier: Modifier) {
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        download?.status?.let { status ->
            Text(
                status.text,
                Modifier.testTag("music:download-status").semantics { liveRegion = LiveRegionMode.Polite },
                color = if (status.error) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodySmall
            )
            status.fraction?.takeIf {
                !status.ready
            }?.let { LinearProgressIndicator(progress = { it }, modifier = Modifier.fillMaxWidth()) }
        }
        state.item.overview?.takeIf(String::isNotBlank)?.let { words ->
            var open by rememberSaveable { mutableStateOf(false) }
            Text(
                words,
                Modifier.clip(MaterialTheme.shapes.extraSmall).clickable(onClickLabel = if (open) tr("Show less") else tr("Show more")) {
                    open =
                        !open
                }
                    .padding(vertical = 4.dp),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = if (open) Int.MAX_VALUE else 3,
                overflow = TextOverflow.Ellipsis
            )
        }
        if (state.isPlaylist && state.edit.phase == "unknown") {
            OutlinedButton(onClick = { vm.reload() }, modifier = Modifier.heightIn(min = 48.dp)) { Text(tr("Check the playlist")) }
        }
        if (state.loading) TouchCatalogLoading(tr("Loading…"))
        when (musicListState(state.loading, state.tracks.size + state.albums.size, state.error)) {
            MusicListState.INACCESSIBLE -> Text(tr("This account can't open this music."))
            MusicListState.EXPIRED -> Text(tr("Your session has expired. Sign in again."))
            MusicListState.FAILED -> TouchCatalogError(state.error?.message ?: tr("Couldn't load this."), vm::reload)
            MusicListState.EMPTY -> if (!state.isGenre) Text(musicEmptyDetail(state.isAlbum))
            else -> if (state.error != null) TouchCatalogError(state.error?.message, vm::reload)
        }
    }
}
