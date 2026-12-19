/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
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
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.Border
import androidx.tv.material3.Button
import androidx.tv.material3.ButtonBorder
import androidx.tv.material3.ButtonDefaults
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.ClickableSurfaceScale
import androidx.tv.material3.LocalContentColor
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import app.pictureshow.core.Account
import app.pictureshow.core.MediaItem
import app.pictureshow.core.imageUrl
import app.pictureshow.core.music.ArtistRole
import app.pictureshow.core.music.MusicListState
import app.pictureshow.core.music.MusicSection
import app.pictureshow.core.music.albumArtistLine
import app.pictureshow.core.music.musicListState
import app.pictureshow.core.music.trackArtistLine
import app.pictureshow.core.music.trackIsAvailable
import coil3.compose.AsyncImage
import kotlinx.coroutines.delay
import org.koin.androidx.compose.koinViewModel
import org.koin.compose.koinInject
import org.koin.core.parameter.parametersOf

private val MusicBackground = Color(0xFF10131C)
private val MusicMuted = Color(0xFFC3C9D8)

/**
 * Secondary text inside a focusable row or card. It follows the row's own content color, so it stays readable when focus
 * turns the row light; the fixed [MusicMuted] is for text on the page's dark background only.
 */
internal val musicMutedOnRow: Color
    @Composable get() = LocalContentColor.current.copy(alpha = 0.78f)

/**
 * A row as wide as the page doesn't grow on focus: it would cover its own More button and leave the safe area. Its fill
 * shows focus.
 */
internal val musicRowScale: ClickableSurfaceScale
    @Composable get() = ClickableSurfaceDefaults.scale(focusedScale = 1f)
private val MusicError = Color(0xFFFFCCB8)

/** Play/Pause keeps one width, so toggling it never moves the controls beside it. It fits "Pause" at 1.3 text scale. */
internal val MusicToggleWidth = 112.dp

/** The resting ring of a selected tab or a page's primary action: the app's selected-season outline. */
internal val musicSelectedBorder: ButtonBorder
    @Composable get() = ButtonDefaults.border(border = Border(BorderStroke(2.dp, SelectedSeasonOutline), shape = CircleShape))

@Composable
private fun TvHeading(title: String, modifier: Modifier = Modifier, large: Boolean = false) {
    Text(
        title,
        style = if (large) MaterialTheme.typography.headlineLarge else MaterialTheme.typography.headlineSmall,
        modifier = modifier.semantics { heading() }
    )
}

/** One strip under every TV screen but the player: Down from a screen's last row reaches it, and its first stop opens Now playing. */
@Composable
internal fun TvMusicBar(host: MusicHost, onOpen: () -> Unit) {
    val ui by host.state.collectAsStateWithLifecycle()
    val row = ui.current ?: return
    Row(
        Modifier.fillMaxWidth().background(Color(0xFF1B2130)).padding(horizontal = 48.dp, vertical = 8.dp).testTag("music:bar"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Surface(
            scale = musicRowScale,
            onClick = onOpen,
            modifier = Modifier.weight(1f).testTag("music:bar:open").semantics {
                contentDescription =
                    "Now playing: ${row.track.title}"
            }
        ) {
            Row(
                Modifier.padding(6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                MusicArtwork(
                    row.track.artUrl,
                    Modifier.size(44.dp).clip(MaterialTheme.shapes.small).background(Color(0xFF262D3D))
                )
                Column(Modifier.weight(1f)) {
                    Text(row.track.title, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    row.track.artist?.takeIf(String::isNotBlank)?.let {
                        Text(
                            it,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            color = musicMutedOnRow,
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                }
            }
        }
        Button(onClick = host::toggle, modifier = Modifier.width(MusicToggleWidth).testTag("music:bar:toggle")) {
            Text(if (ui.isPlaying) "Pause" else "Play")
        }
        Button(onClick = host::next, enabled = host.hasNext(), modifier = Modifier.testTag("music:bar:next")) { Text("Next") }
    }
}

@Composable
private fun TvDialog(title: String, onDismiss: () -> Unit, content: @Composable () -> Unit) {
    Dialog(onDismissRequest = onDismiss) {
        Column(
            Modifier.background(Color(0xFF1B2130), MaterialTheme.shapes.medium).padding(24.dp).widthIn(max = 560.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            TvHeading(title)
            content()
        }
    }
}

/**
 * Says what the queue did on its own, such as skipping a track it couldn't reach (MUS-10), wherever the viewer is: TV had no
 * place that showed these, so a skip went by in silence. Shown once for about as long as a long toast, then cleared. It is
 * drawn here rather than as a system toast because Android places a text toast itself (setGravity is ignored for them since
 * API 30), and its spot is on top of the music bar; [modifier] lifts it clear of whatever sits at the bottom.
 */
@Composable
internal fun TvMusicMessage(message: String?, onShown: () -> Unit, modifier: Modifier = Modifier) {
    var shown by remember { mutableStateOf<Pair<Long, String>?>(null) }
    var serial by remember { mutableLongStateOf(0L) }
    LaunchedEffect(message) {
        val text = message ?: return@LaunchedEffect
        serial += 1
        shown = serial to text
        onShown()
    }
    LaunchedEffect(shown) {
        if (shown == null) return@LaunchedEffect
        delay(TV_MUSIC_MESSAGE_MS)
        shown = null
    }
    val text = shown?.second ?: return
    Text(
        text,
        modifier
            .widthIn(max = 720.dp)
            .background(Color(0xFF262D3D), MaterialTheme.shapes.medium)
            .padding(horizontal = 20.dp, vertical = 12.dp)
            .semantics { liveRegion = LiveRegionMode.Polite }
            .testTag("music:message"),
        style = MaterialTheme.typography.bodyMedium
    )
}

/** About Android's long toast, so a message reads as it did before it moved into the app. */
internal const val TV_MUSIC_MESSAGE_MS = 4_000L

/**
 * The bottom of the TV screen: the sync reminder and the music bar when they show, with the queue's messages just above
 * them, never over the bar. [onHeight] reports the docked part's height so the screens above can sit clear of it.
 */
@Composable
internal fun TvMusicDock(
    host: MusicHost,
    barShown: Boolean,
    stayShown: Boolean,
    onHeight: (Int) -> Unit,
    onOpen: () -> Unit,
    stay: @Composable () -> Unit
) {
    val ui by host.state.collectAsStateWithLifecycle()
    TvMusicDockLayout(ui.message.takeIf { !ui.canRetrySave }, host::dismissMessage, barShown || stayShown, onHeight) {
        stay()
        if (barShown) TvMusicBar(host, onOpen)
    }
}

@Composable
internal fun TvMusicDockLayout(
    message: String?,
    onShown: () -> Unit,
    docked: Boolean,
    onHeight: (Int) -> Unit,
    dock: @Composable () -> Unit
) {
    var height by remember { mutableIntStateOf(0) }
    val lift = with(LocalDensity.current) { if (docked) height.toDp() else 0.dp }
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
        if (docked) {
            Column(
                Modifier.onSizeChanged {
                    height = it.height
                    onHeight(it.height)
                }
            ) { dock() }
        }
        TvMusicMessage(message, onShown, Modifier.padding(start = 48.dp, end = 48.dp, bottom = lift + 16.dp))
    }
}

@Composable
internal fun TvMusicPrompts(host: MusicHost, onDestination: (MusicPlay) -> Unit) {
    val ui by host.state.collectAsStateWithLifecycle()
    val first = remember { FocusRequester() }
    if (ui.canRetrySave) {
        TvDialog("Queue not saved", host::dismissMessage) {
            Text(ui.message ?: "Couldn't save the queue on this device.")
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Button(onClick = host::retrySave, modifier = Modifier.focusRequester(first)) { Text("Try again") }
                Button(onClick = host::dismissMessage) { Text("Not now") }
            }
            LaunchedEffect(Unit) { first.requestFocus() }
        }
    }
    val prompt = ui.prompt ?: return
    if (prompt.kind == "replace") {
        TvDialog("Replace the queue?", host::dismissPrompt) {
            Text("Playing ${prompt.play.contextName ?: "this"} clears your current queue.")
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Button(onClick = host::dismissPrompt, modifier = Modifier.focusRequester(first)) { Text("Keep queue") }
                Button(onClick = host::confirm, modifier = Modifier.testTag("music:replace")) { Text("Replace queue") }
            }
            LaunchedEffect(Unit) { first.requestFocus() }
        }
    } else {
        TvDialog("Play where?", host::dismissPrompt) {
            Text("You're connected to ${prompt.destination ?: "another device"}.")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = host::confirm, modifier = Modifier.focusRequester(first).testTag("music:here")) { Text("Play here") }
                Button(onClick = {
                    host.dismissPrompt()
                    onDestination(prompt.play)
                }) { Text("Play on ${prompt.destination ?: "that device"}") }
                Button(onClick = host::dismissPrompt) { Text("Cancel") }
            }
            LaunchedEffect(Unit) { first.requestFocus() }
        }
    }
}

/** A short note the TV shows in place, since a toast can't be reached or reread with a remote. */
@Composable
private fun TvNote(text: String?, onDismiss: () -> Unit) {
    if (text == null) return
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(text, Modifier.weight(1f, fill = false).semantics { liveRegion = LiveRegionMode.Polite }, color = MusicError)
        Button(onClick = onDismiss) { Text("OK") }
    }
}

@Composable
private fun TvRetry(message: String?, onRetry: () -> Unit) {
    if (message == null) return
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(message, color = MusicError)
        Button(onClick = onRetry) { Text("Retry") }
    }
}

@Composable
private fun TvMusicArtistCard(item: MediaItem, account: Account, modifier: Modifier = Modifier, onClick: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    val ring = if (focused) Modifier.border(CardRingWidth, Color.White, CircleShape) else Modifier
    Surface(
        onClick = onClick,
        shape = ClickableSurfaceDefaults.shape(CardArtShape),
        scale = ClickableSurfaceDefaults.scale(focusedScale = CARD_FOCUS_SCALE),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = Color.Transparent,
            contentColor = CardTitle,
            focusedContainerColor = Color.Transparent,
            focusedContentColor = Color.White,
            pressedContainerColor = Color.Transparent,
            pressedContentColor = Color.White
        ),
        modifier = modifier
            .onFocusChanged { focused = it.isFocused }
            .testTag("music:artist:${item.id}")
            .semantics { contentDescription = catalogAnnouncement(item) }
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Box(
                Modifier.fillMaxWidth().aspectRatio(1f).clip(CircleShape)
                    .background(Color(0xFF242A3A))
                    .then(ring),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    initials(item.name),
                    style = MaterialTheme.typography.headlineSmall,
                    color = Color.White.copy(alpha = 0.8f)
                )
                CatalogArtwork(
                    item,
                    account,
                    wide = false,
                    modifier = Modifier.fillMaxSize(),
                    alignment = Alignment.TopCenter,
                    showPlaceholder = false,
                    placeholderName = false
                )
            }
            Text(
                item.name,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center,
                style = MaterialTheme.typography.titleSmall,
                modifier = Modifier.padding(top = 8.dp, start = 2.dp, end = 2.dp)
            )
        }
    }
}

@Composable
private fun TvMusicCard(item: MediaItem, account: Account, modifier: Modifier = Modifier, onClick: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    val ring = if (focused) Modifier.border(CardRingWidth, Color.White, CardArtShape) else Modifier
    Surface(
        onClick = onClick,
        shape = ClickableSurfaceDefaults.shape(CardArtShape),
        scale = ClickableSurfaceDefaults.scale(focusedScale = CARD_FOCUS_SCALE),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = Color.Transparent,
            contentColor = CardTitle,
            focusedContainerColor = Color.Transparent,
            focusedContentColor = Color.White,
            pressedContainerColor = Color.Transparent,
            pressedContentColor = Color.White
        ),
        modifier = modifier
            .onFocusChanged { focused = it.isFocused }
            .testTag("music:card:${item.id}")
            .semantics { contentDescription = catalogAnnouncement(item) }
    ) {
        Column {
            Box(Modifier.fillMaxWidth().aspectRatio(1f).clip(CardArtShape).then(ring)) {
                CatalogArtwork(item, account, false, Modifier.fillMaxSize())
            }
            Column(Modifier.padding(top = 8.dp, start = 2.dp, end = 2.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(item.name, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleSmall)
                val line = albumArtistLine(item).ifBlank { item.productionYear?.toString().orEmpty() }
                if (line.isNotBlank()) {
                    Text(
                        line,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        color = MusicMuted,
                        style = MaterialTheme.typography.labelMedium
                    )
                }
            }
        }
    }
}

/** The row plays; its More button holds the rest, so a remote reaches everything with Right then Select. */
@Composable
private fun TvMusicTrackRow(
    item: MediaItem,
    albumArtist: String?,
    account: Account,
    host: MusicHost,
    onPlay: () -> Unit,
    onOpen: (MediaItem, ArtistRole?) -> Unit,
    onFavorite: (() -> Unit)?,
    extra: List<Pair<String, () -> Unit>> = emptyList(),
    number: String = item.indexNumber?.toString().orEmpty()
) {
    val available = trackIsAvailable(item)
    var menu by remember { mutableStateOf(false) }
    var picking by rememberSaveable { mutableStateOf(false) }
    val track = remember(item) { account.musicTrack(item) }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Surface(
            scale = musicRowScale,
            onClick = onPlay,
            enabled = available,
            modifier = Modifier.weight(1f).testTag("music:track:${item.playlistItemId ?: item.id}").semantics {
                if (!available) stateDescription = "Not available"
            }
        ) {
            Row(
                Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                // A mixed list has no numbers; its slot shows the track's art, which also tells songs from different albums apart.
                if (number.isBlank()) {
                    MusicTrackArt(item, account, 48.dp)
                } else {
                    Text(number, Modifier.widthIn(min = 32.dp), color = musicMutedOnRow)
                }
                Column(Modifier.weight(1f)) {
                    Text(item.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    val line = listOfNotNull(
                        trackArtistLine(item, albumArtist),
                        if (available) null else "Not available"
                    ).joinToString(" · ")
                    if (line.isNotBlank()) {
                        Text(
                            line,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            color = musicMutedOnRow,
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                }
                item.runTimeTicks?.takeIf { it > 0 }?.let { Text(formatMusicTime(it / 10_000), color = musicMutedOnRow) }
            }
        }
        Button(onClick = {
            menu = true
        }, enabled = available, modifier = Modifier.testTag("music:more:${item.playlistItemId ?: item.id}")) { Text("More") }
    }
    if (menu) {
        val first = remember { FocusRequester() }
        TvDialog(item.name, { menu = false }) {
            val actions = buildList {
                add("Play next" to { host.playNext(account, listOf(track)) })
                add("Add to queue" to { host.append(account, listOf(track)) })
                add("Add to playlist" to { picking = true })
                onFavorite?.let { add((if (item.userData.isFavorite) "Remove from favorites" else "Add to favorites") to it) }
                item.albumId?.let { album ->
                    add(
                        "Go to album" to
                            {
                                onOpen(
                                    MediaItem(id = album, name = item.album.orEmpty(), type = "MusicAlbum", albumArtist = item.albumArtist),
                                    null
                                )
                            }
                    )
                }
                addAll(extra)
            }
            LazyColumn(Modifier.heightIn(max = 360.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                itemsIndexed(actions) { index, (name, run) ->
                    Button(onClick = {
                        menu = false
                        run()
                    }, modifier = if (index == 0) Modifier.focusRequester(first) else Modifier) { Text(name) }
                }
            }
            LaunchedEffect(Unit) { first.requestFocus() }
        }
    }
    if (picking) TvPlaylistPicker(account, listOf(item.id)) { picking = false }
}

/** A track's album art at row size, on the app's artwork placeholder while it loads or when there is none. */
@Composable
internal fun MusicTrackArt(item: MediaItem, account: Account, size: Dp) {
    val pixels = with(LocalDensity.current) { size.roundToPx() }
    MusicArtwork(
        imageUrl(account.server, item, pixels),
        Modifier.size(size).clip(RoundedCornerShape(4.dp)).background(Color(0xFF262D3D)).testTag("music:art:${item.id}")
    )
}

/**
 * A song's or album's picture on the caller's surface, or the note a music card wears when there is none (or it fails).
 * The note waits for that answer, so art on its way never flashes one.
 */
@Composable
internal fun MusicArtwork(url: String?, modifier: Modifier = Modifier) {
    var missing by remember(url) { mutableStateOf(url == null) }
    BoxWithConstraints(modifier, contentAlignment = Alignment.Center) {
        if (missing) {
            androidx.compose.material3.Icon(
                app.pictureshow.ui.CatalogGlyphs.Music,
                contentDescription = null,
                tint = Color.White.copy(alpha = 0.58f),
                modifier = Modifier.size((maxWidth * 0.4f).coerceAtMost(72.dp)).testTag("music:no-art")
            )
        }
        if (url != null) {
            AsyncImage(
                url,
                null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
                onSuccess = { missing = false },
                onError = { missing = true }
            )
        }
    }
}

@Composable
private fun TvTextEntry(value: String, label: String, onValue: (String) -> Unit, tag: String) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(label, color = MusicMuted)
        BasicTextField(
            value,
            onValue,
            singleLine = true,
            textStyle = TextStyle(color = Color.White, fontSize = MaterialTheme.typography.bodyLarge.fontSize),
            cursorBrush = SolidColor(Color.White),
            modifier = Modifier.fillMaxWidth().background(Color(0xFF262D3D), MaterialTheme.shapes.small).padding(12.dp).testTag(tag)
        )
    }
}

@Composable
private fun TvPlaylistPicker(account: Account, items: List<String>, onClose: () -> Unit) {
    val vm: MusicPlaylistPickerViewModel =
        koinViewModel(key = "picker:${items.joinToString()}", parameters = { parametersOf(account, items) })
    val state by vm.state.collectAsStateWithLifecycle()
    var creating by rememberSaveable { mutableStateOf(false) }
    var name by rememberSaveable { mutableStateOf("") }
    val first = remember { FocusRequester() }
    TvDialog("Add to playlist", onClose) {
        state.message?.let {
            Text(it, Modifier.semantics { liveRegion = LiveRegionMode.Polite }, color = if (state.done) MusicMuted else MusicError)
        }
        if (state.done) {
            Button(onClick = onClose, modifier = Modifier.focusRequester(first)) { Text("OK") }
        } else if (creating) {
            TvTextEntry(name, "New playlist name", { name = it }, "music:playlist-name")
            Text("Only you can see a new playlist.", color = MusicMuted, style = MaterialTheme.typography.bodySmall)
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Button(onClick = {
                    vm.create(name)
                }, enabled = !state.busy && name.isNotBlank(), modifier = Modifier.testTag("music:playlist-create")) { Text("Create") }
                Button(onClick = onClose, modifier = Modifier.focusRequester(first)) { Text("Cancel") }
            }
        } else {
            if (state.loading) Text("Loading playlists…")
            TvRetry(state.error, vm::load)
            LazyColumn(Modifier.heightIn(max = 320.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                item {
                    Button(onClick = {
                        creating = true
                    }, modifier = Modifier.focusRequester(first).testTag("music:playlist-new")) { Text("New playlist") }
                }
                items(state.playlists, key = MediaItem::id) { playlist ->
                    Button(onClick = {
                        vm.add(playlist)
                    }, enabled = !state.busy) { Text(playlist.name, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                }
            }
            Button(onClick = onClose) { Text("Cancel") }
        }
        LaunchedEffect(state.done, creating) { runCatching { first.requestFocus() } }
    }
}

private const val MUSIC_TAB_RECOMMENDED = "RECOMMENDED"

@Composable
internal fun TvMusicLibrary(vm: MusicLibraryViewModel, host: MusicHost, onOpen: (MediaItem, ArtistRole?) -> Unit) {
    val state by vm.state.collectAsStateWithLifecycle()
    val section = state.current
    val account = state.account
    val grid = rememberLazyGridState()
    val nearEnd by rememberUpdatedState(vm::nearEnd)
    val tabKeys = remember { listOf(MUSIC_TAB_RECOMMENDED) + MusicSection.entries.map(MusicSection::name) }
    val tabItems = remember {
        listOf(TvTabItem(MUSIC_TAB_RECOMMENDED, "Recommended", "music:tab:RECOMMENDED")) +
            MusicSection.entries.map { TvTabItem(it.name, it.title, "music:tab:${it.name}") }
    }
    val tabFocus = remember { tabKeys.associateWith { FocusRequester() } }
    val selectedTabKey = if (state.onLanding) MUSIC_TAB_RECOMMENDED else state.section.name
    LaunchedEffect(state.onLanding) {
        if (state.onLanding) vm.ensureLandingLoaded()
    }
    LaunchedEffect(Unit) {
        runCatching { tabFocus[selectedTabKey]?.requestFocus() }
    }
    Column(Modifier.fillMaxSize().background(MusicBackground).testTag("music:library")) {
        // Heading + Shuffle all + unified TvTabBar stay permanently composed above both the Recommended landing
        // and every section grid, so moving across tabs (including Favorites) never clips or loses focus (View 27).
        Column(
            Modifier.fillMaxWidth().padding(start = 48.dp, end = 48.dp, top = 24.dp, bottom = 4.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                TvHeading(state.library.name, Modifier.weight(1f), large = true)
                Button(
                    onClick = {
                        vm.shuffleAll { tracks ->
                            account.musicPlay(
                                tracks,
                                null,
                                "shuffle:${state.library.id}",
                                "Shuffle all",
                                shuffle = true
                            )?.let(host::request)
                        }
                    },
                    enabled = !state.shuffling,
                    modifier = Modifier.testTag("music:shuffle-all")
                ) { Text("Shuffle all") }
                HomeClock(Modifier.padding(start = 16.dp))
            }
            TvNote(state.message, vm::dismissMessage)
            TvTabBar(
                tabs = tabItems,
                selected = selectedTabKey,
                onSelect = { key ->
                    if (key == MUSIC_TAB_RECOMMENDED) {
                        vm.selectLanding()
                    } else {
                        vm.select(MusicSection.valueOf(key))
                    }
                },
                focus = tabFocus,
                selectOnFocus = true,
                rowTag = "music:tabs"
            )
        }
        if (state.onLanding) {
            val landing = state.landing
            val shelves = remember(landing) {
                buildList {
                    if (landing.recentlyAdded.isNotEmpty()) add("added" to ("Recently added albums" to landing.recentlyAdded))
                    if (landing.instantMix.isNotEmpty()) {
                        add("mix" to ((landing.instantMixTitle ?: "Instant mix") to landing.instantMix))
                    }
                    if (landing.mostPlayedArtists.isNotEmpty()) add("top-artists" to ("Most played artists" to landing.mostPlayedArtists))
                    if (landing.mostPlayedAlbums.isNotEmpty()) add("top-albums" to ("Most played albums" to landing.mostPlayedAlbums))
                    if (landing.recentlyPlayed.isNotEmpty()) add("played" to ("Recently played" to landing.recentlyPlayed))
                    if (landing.recentlyReleased.isNotEmpty()) add("released" to ("Recently released" to landing.recentlyReleased))
                }
            }
            val shelfList = rememberLazyListState()
            val (listEnd, listEndPadding) = rememberShelfListEnd()
            ShelfPivot(shelfList) {
                LazyColumn(
                    state = shelfList,
                    modifier = Modifier.weight(1f).fillMaxWidth().then(listEnd).testTag("music:recommended"),
                    contentPadding = PaddingValues(top = 10.dp, bottom = listEndPadding),
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    when {
                        landing.loading && shelves.isEmpty() -> item(key = "loading") {
                            Text("Loading music…", color = MusicMuted, modifier = Modifier.padding(horizontal = 48.dp))
                        }
                        landing.error != null && shelves.isEmpty() -> item(key = "error") {
                            Box(Modifier.padding(horizontal = 48.dp)) {
                                TvRetry(landing.error.message) { vm.ensureLandingLoaded(force = true) }
                            }
                        }
                        shelves.isEmpty() -> item(key = "empty") {
                            Text("No music here yet.", color = MusicMuted, modifier = Modifier.padding(horizontal = 48.dp))
                        }
                        else -> shelves.forEachIndexed { rowIndex, (key, pair) ->
                            val (title, items) = pair
                            val isArtistsRow = key == "top-artists"
                            item(key = "shelf:$key") {
                                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    TvHeading(title, Modifier.padding(horizontal = 48.dp))
                                    ShelfRowScrolling {
                                        LazyRow(
                                            state = rememberLazyListState(),
                                            // Horizontal and vertical padding keep the 1.06x focus scale from clipping (View 27).
                                            contentPadding = PaddingValues(horizontal = 48.dp, vertical = 10.dp),
                                            horizontalArrangement = Arrangement.spacedBy(16.dp)
                                        ) {
                                            itemsIndexed(items, key = { _, item -> item.id }) { _, item ->
                                                val navMod = Modifier
                                                    .width(if (isArtistsRow) 136.dp else 148.dp)
                                                    .onPreviewKeyEvent {
                                                        if (rowIndex == 0 && it.type == KeyEventType.KeyDown && it.key == Key.DirectionUp) {
                                                            tabFocus[selectedTabKey]?.requestFocus()
                                                            true
                                                        } else {
                                                            false
                                                        }
                                                    }
                                                if (isArtistsRow) {
                                                    TvMusicArtistCard(item = item, account = account, modifier = navMod) {
                                                        onOpen(item, ArtistRole.ALBUM_ARTIST)
                                                    }
                                                } else {
                                                    TvMusicCard(item = item, account = account, modifier = navMod) {
                                                        if (item.type == "Audio") {
                                                            val tracks = items.filter { it.type == "Audio" }
                                                            account.musicPlay(
                                                                tracks,
                                                                item,
                                                                "recommended:$key:${state.library.id}",
                                                                title
                                                            )?.let(host::request)
                                                        } else {
                                                            onOpen(item, null)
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
                }
            }
        } else {
            LazyVerticalGrid(
                columns = GridCells.Adaptive(156.dp),
                state = grid,
                modifier = Modifier.weight(1f).fillMaxWidth(),
                contentPadding = PaddingValues(horizontal = 48.dp, vertical = 16.dp),
                verticalArrangement = Arrangement.spacedBy(20.dp),
                horizontalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                item(span = { GridItemSpan(maxLineSpan) }, key = "status") {
                    when (musicListState(section.loading, section.items.size, section.error)) {
                        MusicListState.LOADING -> Text("Loading ${state.section.title.lowercase()}…", color = MusicMuted)
                        MusicListState.EMPTY -> Text("No ${state.section.title.lowercase()} here yet.", color = MusicMuted)
                        MusicListState.INACCESSIBLE -> Text("This account can't open this music.", color = MusicMuted)
                        MusicListState.EXPIRED -> Text("Your session has expired. Sign in again.", color = MusicMuted)
                        MusicListState.FAILED -> TvRetry(section.error?.message ?: "Couldn't load this.", vm::retry)
                        MusicListState.READY -> TvRetry(section.error?.message, vm::retry)
                    }
                }
                itemsIndexed(section.items, key = { _, item -> item.id }, span = { _, item ->
                    if (item.type == "Audio") GridItemSpan(maxLineSpan) else GridItemSpan(1)
                }) { _, item ->
                    if (item.type == "Audio") {
                        TvMusicTrackRow(item, null, account, host, number = "", onPlay = {
                            val tracks = section.items.filter { it.type == "Audio" }
                            account.musicPlay(
                                tracks,
                                item,
                                "${state.section.name}:${state.library.id}",
                                state.section.title
                            )?.let(host::request)
                        }, onOpen = onOpen, onFavorite = null)
                    } else {
                        TvMusicCard(item, account, modifier = Modifier.fillMaxWidth()) {
                            val role = when {
                                state.section == MusicSection.ARTISTS -> ArtistRole.ARTIST
                                item.type == "MusicArtist" -> ArtistRole.ALBUM_ARTIST
                                else -> null
                            }
                            onOpen(item, role)
                        }
                    }
                }
            }
            LaunchedEffect(grid, section.items.size) {
                snapshotFlow { grid.layoutInfo.visibleItemsInfo.lastOrNull()?.index }.collect { index ->
                    if (index != null && section.items.isNotEmpty()) nearEnd(index)
                }
            }
        }
    }
}

@Composable
internal fun TvMusicDetail(
    vm: MusicDetailViewModel,
    host: MusicHost,
    openDownloads: () -> Unit = {},
    onOpen: (MediaItem, ArtistRole?) -> Unit
) {
    val state by vm.state.collectAsStateWithLifecycle()
    val account = state.account
    val download = rememberMusicDownload(state, tv = true, openDownloads)
    var renaming by rememberSaveable { mutableStateOf(false) }
    var picking by rememberSaveable { mutableStateOf(false) }
    var editing by rememberSaveable { mutableStateOf(false) }
    var more by rememberSaveable { mutableStateOf(false) }
    val play = remember { FocusRequester() }
    LaunchedEffect(state.loading) { if (!state.loading) runCatching { play.requestFocus() } }
    fun start(shuffle: Boolean, from: MediaItem? = null) {
        vm.allTracks { tracks -> account.musicPlay(tracks, from, state.context, state.item.name, shuffle)?.let(host::request) }
    }
    LazyVerticalGrid(
        columns = GridCells.Adaptive(168.dp),
        modifier = Modifier.fillMaxSize().background(MusicBackground).testTag("music:detail"),
        contentPadding = PaddingValues(horizontal = 48.dp, vertical = 27.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        item(span = { GridItemSpan(maxLineSpan) }, key = "header") {
            Row(horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                CatalogArtwork(state.item, account, false, Modifier.size(180.dp).clip(MaterialTheme.shapes.medium))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        TvHeading(state.item.name, Modifier.weight(1f), large = true)
                        if (state.isPlaylist && state.canEdit) {
                            Button(onClick = {
                                editing = !editing
                            }, modifier = Modifier.testTag("music:edit")) { Text(if (editing) "Done" else "Edit") }
                        }
                    }
                    val facts = listOfNotNull(
                        albumArtistLine(state.item).takeIf(String::isNotBlank),
                        state.item.productionYear?.toString(),
                        state.tracks.size.takeIf { it > 0 && state.tracksComplete }?.let { if (it == 1) "1 track" else "$it tracks" }
                    ).joinToString(" · ")
                    if (facts.isNotBlank()) Text(facts, color = MusicMuted)
                    download?.status?.let { status ->
                        Text(
                            status.text,
                            Modifier.testTag("music:download-status").semantics { liveRegion = LiveRegionMode.Polite },
                            color = if (status.error) MusicError else MusicMuted
                        )
                    }
                    state.item.overview?.takeIf(String::isNotBlank)?.let {
                        Text(it, maxLines = 3, overflow = TextOverflow.Ellipsis, color = MusicMuted)
                    }
                    TvNote(state.message, vm::dismissMessage)
                    val canPlay = state.isGenre || state.tracks.any(::trackIsAvailable)
                    // Play is the page's primary action: first, focused on entry, ringed at rest. The rest wait behind More.
                    Row(Modifier.testTag("music:actions"), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Button(
                            onClick = { start(false) },
                            enabled = canPlay && !state.busy,
                            border = musicSelectedBorder,
                            modifier = Modifier.focusRequester(play).testTag("music:play")
                        ) { Text("Play") }
                        Button(onClick = {
                            start(true)
                        }, enabled = canPlay && !state.busy, modifier = Modifier.testTag("music:shuffle")) { Text("Shuffle") }
                        if (!state.isGenre) {
                            Button(onClick = { vm.favorite() }, modifier = Modifier.testTag("music:favorite")) {
                                Text(if (state.item.userData.isFavorite) "Remove from favorites" else "Add to favorites")
                            }
                        }
                        Button(onClick = { more = true }, modifier = Modifier.testTag("music:more")) { Text("More") }
                    }
                    if (state.isPlaylist && state.edit.phase == "unknown") Button(onClick = vm::reload) { Text("Check the playlist") }
                    if (state.loading) Text("Loading…")
                    when (musicListState(state.loading, state.tracks.size + state.albums.size, state.error)) {
                        MusicListState.INACCESSIBLE -> Text("This account can't open this music.")
                        MusicListState.EXPIRED -> Text("Your session has expired. Sign in again.")
                        MusicListState.FAILED -> TvRetry(state.error?.message ?: "Couldn't load this.", vm::reload)
                        MusicListState.EMPTY -> if (!state.isGenre) Text(musicEmptyDetail(state.isAlbum))
                        else -> TvRetry(state.error?.message, vm::reload)
                    }
                }
            }
        }
        if (state.albums.isNotEmpty()) {
            item(span = { GridItemSpan(maxLineSpan) }, key = "albums") { TvHeading("Albums") }
            itemsIndexed(state.albums, key = { _, it ->
                "album:${it.id}"
            }) { _, album -> TvMusicCard(album, account, modifier = Modifier.fillMaxWidth()) { onOpen(album, null) } }
        }
        val byId = state.tracks.associateBy(MediaItem::id)
        val discs = state.discs.takeIf { state.isAlbum && it.size > 1 }
        if (discs != null) {
            discs.forEach { disc ->
                item(span = { GridItemSpan(maxLineSpan) }, key = "disc:${disc.disc}") { TvHeading("Disc ${disc.disc}") }
                disc.tracks.forEach { id ->
                    val row = byId[id] ?: return@forEach
                    item(span = { GridItemSpan(maxLineSpan) }, key = "track:$id") {
                        TvMusicTrackRow(row, albumArtistLine(state.item), account, host, {
                            start(false, row)
                        }, onOpen, { vm.favorite(row.id) })
                    }
                }
            }
        } else {
            if (state.isArtist &&
                state.tracks.isNotEmpty()
            ) {
                item(span = { GridItemSpan(maxLineSpan) }, key = "songs") { TvHeading("Songs") }
            }
            state.tracks.forEachIndexed { index, row ->
                item(span = { GridItemSpan(maxLineSpan) }, key = "track:${row.playlistItemId ?: row.id}:$index") {
                    val entry = row.playlistItemId
                    val edits = if (editing && entry != null) {
                        buildList {
                            if (index > 0) add("Move up" to { vm.moveEntry(entry, index - 1) })
                            if (index < state.tracks.lastIndex) add("Move down" to { vm.moveEntry(entry, index + 1) })
                            add("Remove from playlist" to { vm.removeEntry(entry) })
                        }
                    } else {
                        emptyList()
                    }
                    Column {
                        TvMusicTrackRow(
                            row,
                            albumArtistLine(state.item).ifBlank {
                                null
                            },
                            account,
                            host,
                            { start(false, row) },
                            onOpen,
                            { vm.favorite(row.id) },
                            edits,
                            musicRowNumber(state.item, row, index)
                        )
                        // Edit shows the row's changes where they're used, as well as in its More list.
                        if (edits.isNotEmpty()) {
                            Row(Modifier.fillMaxWidth().padding(start = 56.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                edits.forEach { (name, run) ->
                                    Button(onClick = run, modifier = Modifier.testTag("music:edit:$name:$entry")) { Text(name) }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
    if (renaming) {
        var name by rememberSaveable { mutableStateOf(state.item.name) }
        TvDialog("Rename playlist", { renaming = false }) {
            TvTextEntry(name, "Name", { name = it }, "music:rename-field")
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Button(onClick = {
                    vm.rename(name)
                    renaming = false
                }, enabled = name.isNotBlank()) { Text("Save") }
                Button(onClick = { renaming = false }) { Text("Cancel") }
            }
        }
    }
    if (more) {
        val first = remember { FocusRequester() }
        val canPlay = state.isGenre || state.tracks.any(::trackIsAvailable)
        val actions = musicPageActions(
            state,
            canPlay,
            playNext = { vm.allTracks { host.playNext(account, playableMusic(account, it)) } },
            addToQueue = { vm.allTracks { host.append(account, playableMusic(account, it)) } },
            addToPlaylist = { picking = true },
            instantMix = {
                vm.instantMix(state.item.id) { mix ->
                    account.musicPlay(mix, null, "mix:${state.item.id}", "Instant mix of ${state.item.name}")?.let(host::request)
                }
            },
            rename = { renaming = true },
            download = download?.actions(state).orEmpty()
        )
        TvDialog(state.item.name, { more = false }) {
            LazyColumn(Modifier.heightIn(max = 360.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                itemsIndexed(actions) { index, action ->
                    Button(
                        onClick = {
                            more = false
                            action.run()
                        },
                        enabled = action.enabled,
                        modifier = (if (index == 0) Modifier.focusRequester(first) else Modifier).testTag(action.tag)
                    ) { Text(action.label) }
                }
            }
            LaunchedEffect(Unit) { runCatching { first.requestFocus() } }
        }
    }
    if (picking) TvPlaylistPicker(account, state.tracks.filter(::trackIsAvailable).map(MediaItem::id)) { picking = false }
    download?.controller?.let { TvMusicDownloadAsk(it) }
}

/** Download's questions on TV. Cancel is first and focused, so a stray OK never starts or removes anything. */
@Composable
private fun TvMusicDownloadAsk(controller: MusicDownloadController) {
    val ask = controller.ask ?: return
    val first = remember { FocusRequester() }
    when (ask) {
        MusicDownloadAsk.Checking -> TvDialog("Download", controller::dismiss) {
            Text("Checking the tracks…")
            Button(onClick = controller::dismiss, modifier = Modifier.focusRequester(first)) { Text("Cancel") }
        }
        is MusicDownloadAsk.Confirm -> TvDialog("Download", controller::dismiss) {
            Text(ask.text, Modifier.testTag("music:download-question"))
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Button(onClick = controller::dismiss, modifier = Modifier.focusRequester(first)) { Text("Cancel") }
                Button(onClick = {
                    controller.start(ask.items)
                }, modifier = Modifier.testTag("music:download-confirm")) { Text("Download") }
            }
        }
        is MusicDownloadAsk.Notice -> TvDialog("Download", controller::dismiss) {
            Text(ask.text, Modifier.testTag("music:download-notice"))
            Button(onClick = controller::dismiss, modifier = Modifier.focusRequester(first)) { Text("OK") }
        }
        is MusicDownloadAsk.Remove -> TvDialog(ask.confirm, controller::dismiss) {
            Text(ask.text)
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Button(onClick = controller::dismiss, modifier = Modifier.focusRequester(first)) { Text("Cancel") }
                Button(onClick = controller::remove, modifier = Modifier.testTag("music:download-remove-confirm")) { Text(ask.confirm) }
            }
        }
    }
    LaunchedEffect(ask) { runCatching { first.requestFocus() } }
}

/** One of a music page's secondary actions, behind its More button on TV and phone alike. */
internal class MusicPageAction(val label: String, val tag: String, val enabled: Boolean, val run: () -> Unit)

/** What a music page's More holds, in order: the same list on every platform, so TV and phone never drift. */
internal fun musicPageActions(
    state: MusicDetailState,
    canPlay: Boolean,
    playNext: () -> Unit,
    addToQueue: () -> Unit,
    addToPlaylist: () -> Unit,
    instantMix: () -> Unit,
    rename: () -> Unit,
    download: List<MusicPageAction> = emptyList()
): List<MusicPageAction> = buildList {
    add(MusicPageAction("Play next", "music:play-next", canPlay && !state.busy, playNext))
    add(MusicPageAction("Add to queue", "music:add-queue", canPlay && !state.busy, addToQueue))
    if (state.tracks.isNotEmpty() && state.tracksComplete) {
        add(MusicPageAction("Add to playlist", "music:add-playlist", true, addToPlaylist))
    }
    addAll(download)
    add(MusicPageAction("Instant mix", "music:mix", !state.busy, instantMix))
    if (state.isPlaylist && state.canEdit) add(MusicPageAction("Rename", "music:rename", true, rename))
}

/** An album page with nothing playable says so; other pages are simply empty. */
internal fun musicEmptyDetail(album: Boolean): String = if (album) "No playable tracks in this album." else "Nothing here yet."

@Composable
internal fun TvTransport(host: MusicHost, playing: Boolean, outputActive: Boolean, toggle: FocusRequester) {
    Button(onClick = host::previous, modifier = Modifier.testTag("music:previous")) { Text("Previous") }
    Button(onClick = host::toggle, modifier = Modifier.width(MusicToggleWidth).focusRequester(toggle).testTag("music:toggle")) {
        Text(if (playing) "Pause" else "Play")
    }
    Button(onClick = host::next, enabled = host.hasNext(), modifier = Modifier.testTag("music:next")) { Text("Next") }
    Button(onClick = host::stop, enabled = outputActive, modifier = Modifier.testTag("music:stop")) { Text("Stop") }
}

@Composable
private fun TvModes(host: MusicHost, repeat: String, shuffled: Boolean, onPlaylist: () -> Unit) {
    Button(onClick = host::cycleRepeat, modifier = Modifier.testTag("music:repeat")) { Text(musicRepeatLabel(repeat)) }
    Button(onClick = host::toggleShuffle, modifier = Modifier.testTag("music:shuffle-mode")) {
        Text(if (shuffled) "Shuffle: on" else "Shuffle: off")
    }
    Button(onClick = onPlaylist, modifier = Modifier.testTag("music:now:playlist")) { Text("Add to playlist") }
}

/** Art and controls on the left, the queue on the right. Left and Right on the seek button move in ten-second steps. */
@Composable
internal fun TvMusicNow(host: MusicHost, onBack: () -> Unit) {
    val ui by host.state.collectAsStateWithLifecycle()
    val preferences by koinInject<PlaybackPreferencesStore>().values.collectAsState(null)
    LaunchedEffect(ui.queue?.current, ui.queue == null) {
        if (ui.queue != null && ui.queue?.current == null) onBack()
    }
    val row = ui.current
    if (row == null) {
        Box(Modifier.fillMaxSize().background(MusicBackground), contentAlignment = Alignment.Center) { Text("Nothing is playing.") }
        return
    }
    val q = ui.queue
    var position by remember { mutableLongStateOf(host.positionMs()) }
    var duration by remember { mutableStateOf(host.durationMs()) }
    LaunchedEffect(row.entry, ui.isPlaying) {
        while (true) {
            position = host.positionMs()
            duration = host.durationMs()
            delay(500)
        }
    }
    val toggle = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { toggle.requestFocus() } }
    var picking by rememberSaveable { mutableStateOf(false) }
    Row(
        Modifier.fillMaxSize().background(MusicBackground).padding(horizontal = 48.dp, vertical = 27.dp).testTag("music:now"),
        horizontalArrangement = Arrangement.spacedBy(32.dp)
    ) {
        LazyColumn(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            item {
                MusicArtwork(
                    row.track.artUrl,
                    Modifier.size(220.dp).clip(MaterialTheme.shapes.medium).background(Color(0xFF262D3D))
                )
            }
            item {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    TvHeading(row.track.title, Modifier.testTag("music:now:title"))
                    listOfNotNull(
                        row.track.artist,
                        row.track.album
                    ).filter(String::isNotBlank).joinToString(" · ").takeIf(String::isNotBlank)?.let {
                        Text(it, color = MusicMuted, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
            item {
                val total = duration
                val line = if (total != null &&
                    total > 0
                ) {
                    "${formatMusicTime(position)} / ${formatMusicTime(total)}"
                } else {
                    formatMusicTime(position)
                }
                Surface(
                    scale = musicRowScale,
                    onClick = {},
                    modifier = Modifier.fillMaxWidth().testTag("music:seek").semantics {
                        contentDescription = "Seek. $line"
                    }.onPreviewKeyEvent { event ->
                        if (event.type != KeyEventType.KeyDown || total == null) return@onPreviewKeyEvent false
                        when (event.key) {
                            Key.DirectionLeft -> {
                                host.seekTo((position - 10_000).coerceAtLeast(0))
                                true
                            }
                            Key.DirectionRight -> {
                                host.seekTo((position + 10_000).coerceAtMost(total))
                                true
                            }
                            else -> false
                        }
                    }
                ) {
                    Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(line)
                        if (total != null && total > 0) {
                            Box(Modifier.fillMaxWidth().background(Color(0xFF3A4254))) {
                                Box(
                                    Modifier.fillMaxWidth(
                                        (position.toFloat() / total).coerceIn(0f, 1f)
                                    ).size(height = 4.dp, width = 0.dp).background(Color.White)
                                )
                            }
                        }
                    }
                }
            }
            item {
                // Two fixed rows: the transport, then the modes. Nothing reflows when a label changes.
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(Modifier.testTag("music:transport"), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        TvTransport(host, ui.isPlaying, ui.outputActive, toggle)
                    }
                    Row(Modifier.testTag("music:modes"), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        TvModes(host, q?.repeat ?: "off", q?.shuffled == true) { picking = true }
                    }
                }
            }
            ui.output?.let { output ->
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(output.label, Modifier.testTag("music:output"), color = MusicMuted, style = MaterialTheme.typography.bodySmall)
                        if (preferences?.conversionNotice != false) {
                            output.reason?.let {
                                Text(
                                    it,
                                    Modifier.testTag("music:conversion").semantics {
                                        liveRegion = LiveRegionMode.Polite
                                    },
                                    color = MusicMuted,
                                    style = MaterialTheme.typography.bodySmall
                                )
                            }
                        }
                    }
                }
            }
        }
        LazyColumn(
            Modifier.weight(1f).fillMaxHeight().testTag("music:queue"),
            state = rememberLazyListState(),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            item {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TvHeading("Up next", Modifier.weight(1f))
                    Button(
                        onClick = host::clearUpcoming,
                        enabled = ui.upNext.isNotEmpty(),
                        modifier = Modifier.testTag("music:clear-upcoming")
                    ) {
                        Text("Clear up next")
                    }
                    Button(onClick = host::clear, modifier = Modifier.testTag("music:clear")) { Text("Stop and clear") }
                }
            }
            if (ui.upNext.isEmpty()) item { Text("Nothing after this one.", color = MusicMuted) }
            itemsIndexed(ui.upNext, key = { _, it -> it.entry }) { index, upcoming ->
                val base = (q?.order?.indexOf(q.current) ?: 0) + 1
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Surface(onClick = {
                        host.jump(upcoming.entry)
                    }, scale = musicRowScale, modifier = Modifier.weight(1f).testTag("music:queue:${upcoming.entry}")) {
                        Column(Modifier.padding(horizontal = 10.dp, vertical = 6.dp)) {
                            Text(upcoming.track.title, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            upcoming.track.artist?.takeIf(String::isNotBlank)?.let {
                                Text(
                                    it,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    color = musicMutedOnRow,
                                    style = MaterialTheme.typography.bodySmall
                                )
                            }
                        }
                    }
                    Button(
                        onClick = {
                            host.move(upcoming.entry, base + index - 1)
                        },
                        enabled = index > 0,
                        modifier = Modifier.width(72.dp).testTag("music:queue:up:${upcoming.entry}").semantics {
                            contentDescription =
                                "Move ${upcoming.track.title} up"
                        }
                    ) { Text("Up") }
                    Button(
                        onClick = {
                            host.move(upcoming.entry, base + index + 1)
                        },
                        enabled = index < ui.upNext.lastIndex,
                        modifier = Modifier.width(88.dp).testTag("music:queue:down:${upcoming.entry}").semantics {
                            contentDescription =
                                "Move ${upcoming.track.title} down"
                        }
                    ) { Text("Down") }
                    Button(
                        onClick = {
                            host.remove(upcoming.entry)
                        },
                        modifier = Modifier.testTag("music:queue:remove:${upcoming.entry}").semantics {
                            contentDescription =
                                "Remove ${upcoming.track.title}"
                        }
                    ) { Text("Remove") }
                }
            }
        }
    }
    if (picking) TvPlaylistPicker(ui.account ?: return, listOf(row.track.id)) { picking = false }
}
