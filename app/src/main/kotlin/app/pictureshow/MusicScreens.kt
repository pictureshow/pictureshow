/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.key
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import app.pictureshow.core.Account
import app.pictureshow.core.MediaItem
import app.pictureshow.core.imageUrl
import app.pictureshow.core.tr
import app.pictureshow.tv.Button
import app.pictureshow.ui.DarkLook
import app.pictureshow.ui.TvLook
import coil3.compose.AsyncImage
import kotlinx.coroutines.delay
import org.koin.androidx.compose.koinViewModel
import org.koin.core.parameter.parametersOf

private val MusicBackground = DarkLook.page
private val MusicMuted = DarkLook.second

private val MusicError = DarkLook.error

@Composable
private fun TvHeading(title: String, modifier: Modifier = Modifier, large: Boolean = false) {
    Text(
        title,
        style = if (large) MaterialTheme.typography.headlineLarge else MaterialTheme.typography.headlineSmall,
        modifier = modifier.semantics { heading() }
    )
}

/**
 * The strip under TV's other screens while music sounds, or wherever there are downloads to play with no server. Home has
 * its card and the music pages their own button, so it isn't there. Down from a screen's last row reaches it.
 */
@Composable
internal fun TvMusicBar(host: MusicHost, onOpen: () -> Unit) {
    val ui by host.state.collectAsStateWithLifecycle()
    val track = ui.current?.track ?: return
    val sounding = ui.sounding
    Row(
        Modifier.fillMaxWidth().background(MusicPanel).padding(start = 40.dp, end = 48.dp, top = 6.dp, bottom = 8.dp).testTag("music:bar"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Box(Modifier.weight(1f)) {
            MusicSongRow(
                title = track.title,
                tag = "music:bar:open",
                beside = track.artist?.takeIf(String::isNotBlank),
                onClick = onOpen,
                label = tr("Now playing: {title}", "title" to track.title),
                lead = { color ->
                    MusicCover(track.artUrl, track.album ?: track.title, 36.dp, Modifier.padding(end = 0.dp))
                    MusicBars(sounding, color, Modifier.padding(horizontal = 12.dp))
                }
            )
        }
        MusicIconButton(
            syncIcon(if (sounding) "pause" else "play"),
            if (sounding) tr("Pause") else tr("Play"),
            "music:bar:toggle",
            host::toggle,
            size = 42.dp,
            caption = false
        )
        MusicIconButton(syncIcon("next"), tr("Next"), "music:bar:next", host::next, size = 42.dp, caption = false)
    }
}

@Composable
internal fun TvDialog(title: String, onDismiss: () -> Unit, content: @Composable () -> Unit) {
    Dialog(onDismissRequest = onDismiss) {
        Column(
            Modifier.background(DarkLook.panel, MaterialTheme.shapes.medium).padding(24.dp).widthIn(max = 560.dp),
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
            .background(DarkLook.raised, MaterialTheme.shapes.medium)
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

/** The questions before a play replaces something, worded once for the TV and the phone. */
internal fun replaceQueueText(name: String?): String = name?.let {
    // For translators: {name} is what is about to play: an album, a playlist, "Shuffle all".
    tr("Playing {name} clears your current queue.", "name" to it)
} ?: tr("Playing this clears your current queue.")

internal fun connectedText(device: String?): String = device?.let {
    tr("You're connected to {device}.", "device" to it)
} ?: tr("You're connected to another device.")

internal fun playThereText(device: String?): String = device?.let { tr("Play on {device}", "device" to it) } ?: tr("Play on that device")

@Composable
internal fun TvMusicPrompts(host: MusicHost, onDestination: (MusicPlay) -> Unit) {
    val ui by host.state.collectAsStateWithLifecycle()
    val first = remember { FocusRequester() }
    if (ui.canRetrySave) {
        TvDialog(tr("Queue not saved"), host::dismissMessage) {
            Text(ui.message ?: tr("Couldn't save the queue on this device."))
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Button(onClick = host::retrySave, modifier = Modifier.focusRequester(first)) { Text(tr("Try again")) }
                Button(onClick = host::dismissMessage) { Text(tr("Not now")) }
            }
            LaunchedEffect(Unit) { first.requestFocus() }
        }
    }
    val prompt = ui.prompt ?: return
    if (prompt.kind == "replace") {
        TvDialog(tr("Replace the queue?"), host::dismissPrompt) {
            Text(replaceQueueText(prompt.play.contextName))
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Button(onClick = host::dismissPrompt, modifier = Modifier.focusRequester(first)) { Text(tr("Keep queue")) }
                Button(onClick = host::confirm, modifier = Modifier.testTag("music:replace")) { Text(tr("Replace queue")) }
            }
            LaunchedEffect(Unit) { first.requestFocus() }
        }
    } else {
        TvDialog(tr("Play where?"), host::dismissPrompt) {
            Text(connectedText(prompt.destination))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = host::confirm, modifier = Modifier.focusRequester(first).testTag("music:here")) { Text(tr("Play here")) }
                Button(onClick = {
                    host.dismissPrompt()
                    onDestination(prompt.play)
                }) { Text(playThereText(prompt.destination)) }
                Button(onClick = host::dismissPrompt) { Text(tr("Cancel")) }
            }
            LaunchedEffect(Unit) { first.requestFocus() }
        }
    }
}

@Composable
private fun TvRetry(message: String?, onRetry: () -> Unit) {
    if (message == null) return
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(message, color = MusicError)
        Button(onClick = onRetry) { Text(tr("Retry")) }
    }
}

/** A track's album art at row size, on the app's artwork placeholder while it loads or when there is none. */
@Composable
internal fun MusicTrackArt(item: MediaItem, account: Account, size: Dp) {
    val pixels = with(LocalDensity.current) { size.roundToPx() }
    MusicArtwork(
        imageUrl(account.server, item, pixels),
        Modifier.size(size).clip(RoundedCornerShape(TvLook.pictureRadius)).background(DarkLook.raised).testTag("music:art:${item.id}")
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
                tint = DarkLook.quiet,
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
internal fun TvTextEntry(value: String, label: String, onValue: (String) -> Unit, tag: String) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(label, color = MusicMuted)
        BasicTextField(
            value,
            onValue,
            singleLine = true,
            textStyle = TextStyle(color = DarkLook.text, fontSize = MaterialTheme.typography.bodyLarge.fontSize),
            cursorBrush = SolidColor(DarkLook.amber),
            modifier = Modifier.fillMaxWidth().background(DarkLook.raised, MaterialTheme.shapes.small).padding(12.dp).testTag(tag)
        )
    }
}

@Composable
internal fun TvPlaylistPicker(account: Account, items: List<String>, onClose: () -> Unit) {
    val vm: MusicPlaylistPickerViewModel =
        koinViewModel(key = "picker:${items.joinToString()}", parameters = { parametersOf(account, items) })
    val state by vm.state.collectAsStateWithLifecycle()
    var creating by rememberSaveable { mutableStateOf(false) }
    var name by rememberSaveable { mutableStateOf("") }
    val first = remember { FocusRequester() }
    TvDialog(tr("Add to playlist"), onClose) {
        state.message?.let {
            Text(it, Modifier.semantics { liveRegion = LiveRegionMode.Polite }, color = if (state.done) MusicMuted else MusicError)
        }
        if (state.done) {
            Button(onClick = onClose, modifier = Modifier.focusRequester(first)) { Text(tr("OK")) }
        } else if (creating) {
            TvTextEntry(name, tr("New playlist name"), { name = it }, "music:playlist-name")
            Text(tr("Only you can see a new playlist."), color = MusicMuted, style = MaterialTheme.typography.bodySmall)
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Button(onClick = {
                    vm.create(name)
                }, enabled = !state.busy && name.isNotBlank(), modifier = Modifier.testTag("music:playlist-create")) { Text(tr("Create")) }
                Button(onClick = onClose, modifier = Modifier.focusRequester(first)) { Text(tr("Cancel")) }
            }
        } else {
            if (state.loading) Text(tr("Loading playlists…"))
            TvRetry(state.error, vm::load)
            LazyColumn(Modifier.heightIn(max = 320.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                item {
                    Button(onClick = {
                        creating = true
                    }, modifier = Modifier.focusRequester(first).testTag("music:playlist-new")) { Text(tr("New playlist")) }
                }
                items(state.playlists, key = MediaItem::id) { playlist ->
                    Button(onClick = {
                        vm.add(playlist)
                    }, enabled = !state.busy) { Text(playlist.name, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                }
            }
            Button(onClick = onClose) { Text(tr("Cancel")) }
        }
        LaunchedEffect(state.done, creating) { runCatching { first.requestFocus() } }
    }
}

/** Download's questions on TV. Cancel is first and focused, so a stray OK never starts or removes anything. */
@Composable
internal fun TvMusicDownloadAsk(controller: MusicDownloadController) {
    val ask = controller.ask ?: return
    val first = remember { FocusRequester() }
    when (ask) {
        MusicDownloadAsk.Checking -> TvDialog(tr("Download"), controller::dismiss) {
            Text(tr("Checking the tracks…"))
            Button(onClick = controller::dismiss, modifier = Modifier.focusRequester(first)) { Text(tr("Cancel")) }
        }
        is MusicDownloadAsk.Confirm -> TvDialog(tr("Download"), controller::dismiss) {
            Text(ask.text, Modifier.testTag("music:download-question"))
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Button(onClick = controller::dismiss, modifier = Modifier.focusRequester(first)) { Text(tr("Cancel")) }
                Button(onClick = {
                    controller.start(ask.items)
                }, modifier = Modifier.testTag("music:download-confirm")) { Text(tr("Download")) }
            }
        }
        is MusicDownloadAsk.Notice -> TvDialog(tr("Download"), controller::dismiss) {
            Text(ask.text, Modifier.testTag("music:download-notice"))
            Button(onClick = controller::dismiss, modifier = Modifier.focusRequester(first)) { Text(tr("OK")) }
        }
        is MusicDownloadAsk.Remove -> TvDialog(ask.confirm, controller::dismiss) {
            Text(ask.text)
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Button(onClick = controller::dismiss, modifier = Modifier.focusRequester(first)) { Text(tr("Cancel")) }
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
    add(MusicPageAction(tr("Play next"), "music:play-next", canPlay && !state.busy, playNext))
    add(MusicPageAction(tr("Add to queue"), "music:add-queue", canPlay && !state.busy, addToQueue))
    if (state.tracks.isNotEmpty() && state.tracksComplete) {
        add(MusicPageAction(tr("Add to playlist"), "music:add-playlist", true, addToPlaylist))
    }
    addAll(download)
    add(MusicPageAction(tr("Instant mix"), "music:mix", !state.busy, instantMix))
    if (state.isPlaylist && state.canEdit) add(MusicPageAction(tr("Rename"), "music:rename", true, rename))
}

/** An album page with nothing playable says so; other pages are simply empty. */
internal fun musicEmptyDetail(album: Boolean): String = if (album) tr("No playable tracks in this album.") else tr("Nothing here yet.")
