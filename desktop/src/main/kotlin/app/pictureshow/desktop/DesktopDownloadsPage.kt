/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.desktop

import app.pictureshow.ui.look.RadioButton
import app.pictureshow.ui.look.Checkbox
import app.pictureshow.ui.look.LinearProgressIndicator
import app.pictureshow.ui.look.OutlinedTextField
import app.pictureshow.ui.WideLook
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import app.pictureshow.core.Account
import app.pictureshow.core.MediaItem
import app.pictureshow.core.counted
import app.pictureshow.core.tr
import app.pictureshow.core.trIn
import app.pictureshow.core.trn
import app.pictureshow.core.music.trackIsAvailable
import app.pictureshow.core.offline.OfflineEntry
import app.pictureshow.core.offline.OfflinePhase
import app.pictureshow.core.offline.OfflinePreset
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal fun desktopOfflineActionLabel(action: OfflineAction): String = when (action) {
    OfflineAction.Play -> tr("Play")
    OfflineAction.Pause -> tr("Pause")
    OfflineAction.Resume -> tr("Resume")
    OfflineAction.Retry -> tr("Retry")
    OfflineAction.Redownload -> tr("Download again")
    // A computer's metered link is a hotspot or a tethered phone, not "mobile data".
    OfflineAction.AllowCellular -> tr("Use this connection")
    OfflineAction.Delete -> tr("Delete")
    OfflineAction.Tracks -> tr("Show tracks")
}

private fun desktopOfflineActionDescription(action: OfflineAction, open: Boolean, title: String): String = when (action) {
    OfflineAction.Play -> tr("Play {title}", "title" to title)
    OfflineAction.Pause -> tr("Pause {title}", "title" to title)
    OfflineAction.Resume -> tr("Resume {title}", "title" to title)
    OfflineAction.Retry -> tr("Retry {title}", "title" to title)
    OfflineAction.Redownload -> tr("Download again {title}", "title" to title)
    OfflineAction.AllowCellular -> tr("Use this connection {title}", "title" to title)
    OfflineAction.Delete -> tr("Delete {title}", "title" to title)
    OfflineAction.Tracks -> if (open) tr("Hide tracks {title}", "title" to title) else tr("Show tracks {title}", "title" to title)
}

internal fun desktopOfflineConflictText(title: String?): String = if (title == null) {
    tr("A download: your place changed on the server while you were offline, so the server's place was kept.")
} else {
    tr("{title}: your place changed on the server while you were offline, so the server's place was kept.", "title" to title)
}

/** The page's first focus target, as a probe tag: what needs the viewer first, then the first row's main action. */
internal fun desktopDownloadsFirstFocus(s: DesktopOfflineState): String = when (val first = offlineFirstFocus(s.passwordNeeded, s.sections, s.conflicts.keys)) {
    OfflineFirstFocus.Password -> "downloads:password"
    is OfflineFirstFocus.Conflict -> "downloads:conflict:${first.itemId}"
    is OfflineFirstFocus.Row -> "downloads:${first.action.name.lowercase()}:${first.entryId}"
    OfflineFirstFocus.Storage -> "downloads:cap"
}

/** OFF-04: every download this viewer has, grouped by what needs them; it opens and plays with no server at all. */
@Composable
internal fun DesktopDownloadsPage(c: DesktopController) {
    val s by c.offline.state.collectAsState()
    LaunchedEffect(Unit) { c.offline.refresh() }
    // Not shown: server item types.
    DownloadsPage(s, c.offline, play = c::playDownload, retryServer = c::retryServer, details = { e -> c.detail(MediaItem(e.itemId, e.labels.title, if (e.labels.seriesId != null) "Episode" else "Movie")) })
}

@Composable
internal fun DownloadsPage(s: DesktopOfflineState, owner: DesktopOffline, play: (OfflineEntry) -> Unit, retryServer: () -> Unit, details: (OfflineEntry) -> Unit = {}) {
    val sections = s.sections
    val first = desktopDownloadsFirstFocus(s)
    LaunchedEffect(first) {
        withFrameNanos { }
        DesktopUiProbe.requestFocus[first]?.let { runCatching { it.requestFocus() } }
    }
    CompositionLocalProvider(LocalModalOpen provides (LocalModalOpen.current || s.confirm != null)) {
        val inset = LocalPageInset.current
        Column(Modifier.fillMaxSize()) {
        PageHeader(tr("Downloads")) { Storage(s, owner) }
        LazyColumn(Modifier.weight(1f).fillMaxWidth().focusProperties {
            onExit = {
                if (requestedFocusDirection == FocusDirection.Up || requestedFocusDirection == FocusDirection.Down) cancelFocusChange()
            }
        }.focusGroup().padding(horizontal = inset), state = rememberLazyListState(), verticalArrangement = Arrangement.spacedBy(10.dp),
            contentPadding = PaddingValues(top = 4.dp, bottom = 32.dp)) {
            if (s.serverUnreachable) item(key = "unreachable") {
                Notice(OFFLINE_UNREACHABLE_TEXT, tr("Try the server again"), "downloads:retry-server", retryServer)
            } else if (s.network == OfflineNetwork.none) item(key = "no-network") {
                Text(tr("No connection. Everything saved below still plays."), color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            s.notice?.let { notice -> item(key = "notice") { Notice(notice, tr("OK"), "downloads:notice-ok", owner::clearNotice) } }
            if (s.library.recoverable) item(key = "recoverable") { Text(OFFLINE_RECOVERABLE_TEXT, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            if (s.passwordNeeded) item(key = "password") { PasswordForm(s.passwordFailed, owner::providePassword) }
            s.conflicts.keys.forEach { itemId ->
                item(key = "conflict:$itemId") {
                    val title = s.library.manifest.entries.firstOrNull { it.itemId == itemId }?.labels?.title
                    Notice(desktopOfflineConflictText(title), tr("OK"), "downloads:conflict:$itemId") { owner.dismissConflict(itemId) }
                }
            }
            MacStoreStorage.packaged?.let { storage ->
                item(key = "storage-folder") { StoreDownloadFolderRow(storage) }
            }
            if (sections.isEmpty && !s.library.recoverable) item(key = "empty") {
                EmptyPage(
                    app.pictureshow.tvIcon("downloads"),
                    tr("Nothing downloaded yet"),
                    // For translators: Download is the button of that name.
                    tr("Open a movie, an episode or an album and choose Download."),
                    Modifier.fillParentMaxWidth().fillParentMaxHeight(.72f).probe("downloads:empty")
                )
            }
            sections.ordered.forEach { (name, rows) ->
                item(key = "section:$name") {
                    Text(name, Modifier.padding(top = 8.dp).semantics { heading() }.probe("downloads:section:$name"), style = MaterialTheme.typography.titleMedium)
                }
                // What is ready stands there like in any library; music opens to its tracks, and what still needs something says so in words.
                val (cards, lines) = rows.partition { it.entry.job.phase == OfflinePhase.ready && it.collection == null && it.parent == null && it.entry.kind != app.pictureshow.core.offline.OfflineMediaKind.audio }
                if (cards.isNotEmpty()) item(key = "cards:$name") {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(WideLook.cardGap), verticalArrangement = Arrangement.spacedBy(20.dp)) {
                        cards.forEach { row -> key(row.key) { DownloadCard(row, s, owner, details.takeIf { !s.serverUnreachable && s.network != OfflineNetwork.none }) { action -> owner.act(row, action, play) } } }
                    }
                }
                items(lines, key = { "row:${it.key}" }) { row -> DownloadRow(row, s, owner) { action -> owner.act(row, action, play) } }
            }
        }
        }
    }
    when (val confirm = s.confirm) {
        null -> Unit
        else -> {
            val cancel = remember { FocusRequester() }
            LaunchedEffect(Unit) { withFrameNanos { }; runCatching { cancel.requestFocus() } }
            val (title, text, button) = when (confirm) {
                OfflineConfirm.All -> {
                    val count = s.library.manifest.entries.size
                    Triple(
                        tr("Delete all downloads?"),
                        trn(
                            count,
                            "Delete {n} download for this viewer from this computer? You can still stream it from your server.",
                            "Delete all {n} downloads for this viewer from this computer? You can still stream them from your server.",
                            "n" to counted(count)
                        ),
                        tr("Delete all")
                    )
                }
                is OfflineConfirm.One -> Triple(tr("Delete download?"), if (confirm.row.entry.job.phase == OfflinePhase.ready) {
                    tr("Delete {title} from this computer? You can still stream it from your server.", "title" to confirm.row.title)
                } else tr("Stop downloading {title} and delete what's saved so far?", "title" to confirm.row.title), tr("Delete"))
            }
            DesktopDialog(onDismissRequest = owner::cancelConfirm, title = { Text(title) }, text = { Text(text) },
                dismissButton = { TextButton(owner::cancelConfirm, Modifier.focusRequester(cancel).controlFocus(allowInModal = true).probe("downloads:cancel")) { Text(tr("Cancel")) } },
                confirmButton = { TextButton(owner::confirmed, Modifier.controlFocus(allowInModal = true).probe("downloads:confirm")) { Text(button) } })
        }
    }
}

@Composable
internal fun StoreDownloadFolderRow(storage: MacStoreStorage) {
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var hasBookmark by remember { mutableStateOf(storage.hasBookmark()) }
    var notice by remember { mutableStateOf<String?>(null) }
    val folder = storage.downloadFolder?.parentFile
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(tr("Download folder"), style = MaterialTheme.typography.titleMedium)
        Text(folder?.path ?: tr("Pictureshow’s app storage"), color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (hasBookmark && folder == null && notice == null) {
            Text(tr("The chosen folder is unavailable. Choose it again to use it after you restart Pictureshow."))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            QuietButton(enabled = !busy, modifier = Modifier.controlFocus(), onClick = {
                busy = true
                scope.launch {
                    try {
                        when (withContext(Dispatchers.IO) { storage.chooseFolder() }) {
                            1 -> {
                                hasBookmark = true
                                notice = tr("Restart Pictureshow to use the chosen folder. Existing downloads stay where they are.")
                            }
                            -1 -> notice = tr("Pictureshow couldn’t save access to that folder. Choose another folder and try again.")
                        }
                    } finally {
                        busy = false
                    }
                }
            }) { Text(tr("Choose folder…")) }
            if (hasBookmark || folder != null) {
                TextButton(enabled = !busy, modifier = Modifier.controlFocus(), onClick = {
                    storage.useContainer()
                    hasBookmark = false
                    notice = tr("Restart Pictureshow to use app storage. Existing downloads stay where they are.")
                }) { Text(tr("Use app storage")) }
            }
        }
        notice?.let { Text(it, color = MaterialTheme.colorScheme.onSurfaceVariant) }
    }
}

@Composable
private fun Notice(text: String, action: String, tag: String, onClick: () -> Unit) {
    Surface(color = veil(.08f), shape = RoundedCornerShape(12.dp)) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Text(text, Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite }, style = MaterialTheme.typography.bodyMedium)
            QuietButton(onClick, Modifier.controlFocus().probe(tag)) { Text(action) }
        }
    }
}

@Composable
private fun PasswordForm(failed: Boolean, submit: (String) -> Unit) {
    var password by remember { mutableStateOf("") }
    Surface(color = veil(.08f), shape = RoundedCornerShape(12.dp)) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(OFFLINE_PASSWORD_STATUS, style = MaterialTheme.typography.titleMedium)
            Text(OFFLINE_PASSWORD_REASON, style = MaterialTheme.typography.bodyMedium)
            if (failed) Text(OFFLINE_PASSWORD_FAILED, color = MaterialTheme.colorScheme.error, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(password, { password = it }, label = { Text(tr("Password")) }, singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { if (password.isNotEmpty()) { submit(password); password = "" } }),
                    modifier = Modifier.widthIn(max = 360.dp).weight(1f, fill = false).controlFocus(RoundedCornerShape(4.dp)).probe("downloads:password"))
                Button({ submit(password); password = "" }, enabled = password.isNotEmpty(), modifier = Modifier.controlFocus().probe("downloads:password-submit")) { Text(tr("Continue")) }
            }
        }
    }
}

/** What the downloads take, how much they may, and the way to be rid of all of them. */
@Composable
private fun Storage(s: DesktopOfflineState, owner: DesktopOffline) {
    val sections = s.sections
    Text(tr("{size} used", "size" to offlineBytes(sections.usedBytes)),
        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(end = 6.dp).probe("downloads:used"))
    val choices = remember(sections.capBytes) { owner.capChoices() }
    Choice(tr("Storage limit"), choices.map { it to offlineBytes(it) }, sections.capBytes ?: choices.lastOrNull() ?: 0L, "downloads:cap",
        buttonWidth = 260.dp) { owner.setCap(it) }
    if (s.library.manifest.entries.isNotEmpty()) {
        TextButton(owner::confirmDeleteAll, Modifier.controlFocus().probe("downloads:delete-all")) { Text(tr("Delete all")) }
    }
}

@Composable
private fun rememberCover(row: OfflineRow, s: DesktopOfflineState, owner: DesktopOffline) = remember(row.entry, s.accountKey) { s.accountKey?.let { owner.engine.artFile(it, row.entry) } }

/** A film or an episode that is here: a click plays it, the corner and the right button hold the rest. */
@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
private fun DownloadCard(row: OfflineRow, s: DesktopOfflineState, owner: DesktopOffline, details: ((OfflineEntry) -> Unit)?, onAct: (OfflineAction) -> Unit) {
    val wide = row.entry.labels.seriesId != null
    val cover = rememberCover(row, s, owner)
    val watched = row.entry.itemId in s.watched
    val tag = "downloads:play:${row.key}"
    val opener = remember { FocusRequester() }
    val first = remember { FocusRequester() }
    var at by remember { mutableStateOf<androidx.compose.ui.unit.IntOffset?>(null) }
    val width = if (wide) WideLook.wideCardWidth else WideLook.posterWidth
    val corner = with(androidx.compose.ui.platform.LocalDensity.current) { androidx.compose.ui.unit.IntOffset((width - 48.dp).roundToPx(), (if (wide) width * 9 / 16 else width * 3 / 2).roundToPx()) }
    Box(Modifier.width(width).onPointerEvent(PointerEventType.Press) { e ->
        if (e.button == PointerButton.Secondary) { e.changes.forEach { it.consume() }; e.changes.first().position.let { at = androidx.compose.ui.unit.IntOffset(it.x.toInt(), it.y.toInt()) } }
    }.onKeyEvent { e ->
        val code = (e.nativeKeyEvent as? java.awt.event.KeyEvent)?.keyCode
        val asked = code == java.awt.event.KeyEvent.VK_CONTEXT_MENU || code == java.awt.event.KeyEvent.VK_F10 && e.isShiftPressed
        if (asked && e.type == KeyEventType.KeyDown) at = corner
        asked
    }) {
        val spoken = listOfNotNull(
            tr("Play {title}", "title" to row.title),
            row.subtitle,
            // For translators: read out on a downloaded card after the title when the viewer has already watched it.
            if (watched) tr("watched") else null
        ).joinToString(", ")
        DesktopTile({ onAct(OfflineAction.Play) }, spoken, tag, ArtShape, if (wide) 16f / 9f else 2f / 3f, Modifier.focusRequester(opener).probe(tag),
            over = {
                HoverButton(tr("Play"), app.pictureshow.touchActionIcon("play"), WideLook.mousePlay, WideLook.mousePlayIcon, app.pictureshow.ui.DarkLook.main, app.pictureshow.ui.DarkLook.onMain, Modifier.align(Alignment.Center)) { onAct(OfflineAction.Play) }
                HoverButton(tr("More for {title}", "title" to row.title), DesktopGlyph.More, WideLook.mouseMore, WideLook.mouseMoreIcon, app.pictureshow.ui.DarkLook.mouseMore, app.pictureshow.ui.DarkLook.text,
                    Modifier.align(Alignment.BottomEnd).padding(WideLook.mouseMoreInset)) { at = corner }
            },
            art = {
                Text(row.title.take(1).uppercase(), Modifier.align(Alignment.Center), style = MaterialTheme.typography.displaySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (cover != null) coil3.compose.AsyncImage(cover, null, Modifier.fillMaxSize(), contentScale = androidx.compose.ui.layout.ContentScale.Crop)
                // Not shown: server item types.
                if (watched) app.pictureshow.ui.CatalogWatchedBadge(MediaItem(row.entry.itemId, row.title, if (wide) "Episode" else "Movie", userData = app.pictureshow.core.ItemUserData(played = true)), Modifier.align(Alignment.TopEnd))
            }) {
            Text(row.title, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleSmall)
            Text(row.subtitle ?: row.status, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            row.subtitle?.let { Text(row.status, Modifier.probe("downloads:status:${row.key}"), maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
        at?.let { place ->
            Box(Modifier.offset { place }) {
                DesktopDropdownMenu(true, { at = null }, opener, first) {
                    DropdownMenuItem({ Text(tr("Play")) }, { at = null; onAct(OfflineAction.Play) }, modifier = Modifier.focusRequester(first).menuItemFocus().probe("downloads:menu-play:${row.key}"))
                    if (details != null) DropdownMenuItem({ Text(tr("Details")) }, { at = null; details(row.entry) }, modifier = Modifier.menuItemFocus().probe("downloads:details:${row.key}"))
                    row.actions.filter { it != OfflineAction.Play && it != OfflineAction.Tracks }.forEach { action ->
                        DropdownMenuItem({ Text(desktopOfflineActionLabel(action)) }, { at = null; onAct(action) }, modifier = Modifier.menuItemFocus().probe("downloads:${action.name.lowercase()}:${row.key}"))
                    }
                }
            }
        }
    }
}

@Composable
private fun DownloadRow(row: OfflineRow, s: DesktopOfflineState, owner: DesktopOffline, onAct: (OfflineAction) -> Unit) {
    val cover = rememberCover(row, s, owner)
    // A track under its open album or playlist sits indented beneath it.
    Surface(Modifier.widthIn(max = 1040.dp).padding(start = if (row.parent != null) 32.dp else 0.dp), color = veil(.05f), shape = RoundedCornerShape(12.dp)) {
        Row(Modifier.fillMaxWidth().padding(12.dp), horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
            val music = row.entry.kind == app.pictureshow.core.offline.OfflineMediaKind.audio
            val size = when { row.parent != null -> Modifier.size(40.dp); music -> Modifier.size(72.dp); row.entry.labels.seriesId != null -> Modifier.size(128.dp, 72.dp); else -> Modifier.size(56.dp, 84.dp) }
            Box(size.clip(RoundedCornerShape(8.dp)).background(MaterialTheme.colorScheme.surfaceContainerHigh)) {
                if (cover != null) coil3.compose.AsyncImage(cover, null, Modifier.fillMaxSize(), contentScale = androidx.compose.ui.layout.ContentScale.Crop)
            }
            FlowRow(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp),
                itemVerticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.widthIn(min = 240.dp).weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(row.title, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    row.subtitle?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                    Text(row.status, style = MaterialTheme.typography.bodyMedium, color = if (row.statusIsError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.probe("downloads:status:${row.key}").semantics { liveRegion = LiveRegionMode.Polite })
                    row.notDownloadedSummary?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                    when {
                        row.indeterminate -> LinearProgressIndicator(Modifier.widthIn(max = 420.dp).fillMaxWidth().height(3.dp))
                        row.fraction != null && row.entry.job.phase != OfflinePhase.ready ->
                            LinearProgressIndicator(progress = { row.fraction }, modifier = Modifier.widthIn(max = 420.dp).fillMaxWidth().height(3.dp))
                    }
                }
                row.actions.filter { it != OfflineAction.Tracks || row.collection != null }.forEachIndexed { index, action ->
                    val tag = "downloads:${action.name.lowercase()}:${row.key}"
                    // An album or playlist row opens to its tracks in their saved order (MUS-10).
                    val label = if (action == OfflineAction.Tracks && row.open) tr("Hide tracks") else desktopOfflineActionLabel(action)
                    val description = desktopOfflineActionDescription(action, row.open, row.title)
                    if (index == 0 && action != OfflineAction.Delete) {
                        QuietButton({ onAct(action) }, Modifier.controlFocus().probe(tag).semantics { contentDescription = description }) { Text(label) }
                    } else {
                        TextButton({ onAct(action) }, Modifier.controlFocus().probe(tag).semantics { contentDescription = description }) { Text(label) }
                    }
                }
            }
        }
    }
}

/** OFF-04a: the title page's own download, its state and its actions; Play itself goes through the page's main button. */
@Composable
internal fun DesktopDownloadSheet(item: MediaItem, s: DesktopOfflineState, owner: DesktopOffline, open: Boolean, opener: FocusRequester, close: () -> Unit) {
    // Not shown: server item types.
    if (item.type !in setOf("Movie", "Episode", "Video", "Series", "Season")) return
    val entries = s.entriesFor(item.id).filter { it.detailVisible() }
    val rows = (s.sections.ordered.flatMap { it.second }).filter { r -> entries.any { it.id == r.entry.id } }
    val more = item.type == "Series" || item.type == "Season"
    Box {
        DesktopSheet(open && rows.isNotEmpty(), tr("Downloaded copy"), opener, close, width = WideLook.sheetWidth, side = true, tag = "detail:download-sheet") {
            rows.forEachIndexed { index, row ->
                SheetHeading(offlinePresetLabel(row.entry.preset))
                Text(row.status, Modifier.padding(horizontal = 12.dp, vertical = 2.dp).probe("detail:download-status:${row.entry.preset.name}"), style = MaterialTheme.typography.bodyMedium,
                    color = if (row.statusIsError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
                row.actions.filter { it != OfflineAction.Play && it != OfflineAction.Tracks }.forEachIndexed { i, action ->
                    SheetRow(if (action == OfflineAction.Delete) tr("Remove download") else desktopOfflineActionLabel(action), opens = false, entry = index == 0 && i == 0,
                        tag = "detail:download-${action.name.lowercase()}:${row.entry.preset.name}") { close(); owner.act(row, action) {} }
                }
            }
            if (more) { SheetDivider(); SheetRow(tr("Download more episodes"), opens = true, enabled = !s.serverUnreachable, tag = "detail:download-more") { close(); owner.openPreview(item) } }
        }
    }
    s.preview?.let { DownloadDialog(it, owner) }
}

/** OFF-01/02: what to download, in which quality, with which tracks; sizes are the server's own when it gives them. */
@Composable
private fun DownloadDialog(p: DesktopOfflinePreview, owner: DesktopOffline) {
    val first = remember { FocusRequester() }
    LaunchedEffect(p.state is OfflinePreviewState.Ready) { withFrameNanos { }; runCatching { first.requestFocus() } }
    DesktopDialog(onDismissRequest = owner::closePreview, modifier = Modifier.widthIn(max = 640.dp).probe("download-dialog"),
        title = { Text(tr("Download {title}", "title" to p.title), maxLines = 2, overflow = TextOverflow.Ellipsis) },
        text = {
            Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                when (val state = p.state) {
                    OfflinePreviewState.Loading -> Text(tr("Checking what can be downloaded…"), Modifier.probe("download:loading"))
                    is OfflinePreviewState.Unavailable -> Text(state.message, Modifier.probe("download:unavailable"))
                    is OfflinePreviewState.Ready -> {
                        val preview = state.preview
                        Text(trIn("video or sound", "Quality"), style = MaterialTheme.typography.titleSmall)
                        preview.choices.forEachIndexed { index, choice ->
                            val size = offlineChoiceSize(choice)
                            Row(Modifier.fillMaxWidth().then(if (index == 0) Modifier.focusRequester(first) else Modifier)
                                .controlFocus(RoundedCornerShape(6.dp), allowInModal = true, enabled = choice.available)
                                .selectableRow(p.preset == choice.preset, choice.available) { owner.choosePreset(choice.preset) }
                                .probe("download:preset:${choice.preset.name}"), verticalAlignment = Alignment.CenterVertically) {
                                RadioButton(p.preset == choice.preset, null, enabled = choice.available)
                                Column(Modifier.padding(start = 10.dp, top = 8.dp, bottom = 8.dp)) {
                                    Text(listOfNotNull(offlinePresetLabel(choice.preset), size).joinToString(" · "))
                                    if (!choice.available) Text(offlinePresetUnavailable(choice.reason), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                        }
                        if (preview.items.size > 1) {
                            Text(tr("Episodes"), style = MaterialTheme.typography.titleSmall)
                            preview.items.forEach { episode ->
                                CheckRow(listOfNotNull(episode.seasonEpisodeLabel(), episode.name).joinToString(" · "), episode.id in p.episodes,
                                    "download:episode:${episode.id}") { owner.toggleEpisode(episode.id) }
                            }
                        }
                        if (p.preset == OfflinePreset.original) {
                            Text(tr("All audio and subtitles in the file stay with it."), color = MaterialTheme.colorScheme.onSurfaceVariant)
                        } else if (p.preset.isConvertedVideo) {
                            Text(tr("Audio, up to {count}", "count" to OFFLINE_MAX_CONVERTED_AUDIO), style = MaterialTheme.typography.titleSmall)
                            // Not shown: server stream type.
                            p.sourceTracks("Audio").forEach { t -> CheckRow(t.label(), t.index in p.audio, "download:audio:${t.index}") { owner.toggleAudio(t.index) } }
                            // Not shown: server stream type.
                            val subs = p.sourceTracks("Subtitle").filter { it.isText }
                            if (subs.isNotEmpty()) {
                                Text(tr("Subtitles, up to {count}", "count" to OFFLINE_MAX_CONVERTED_SUBTITLES), style = MaterialTheme.typography.titleSmall)
                                subs.forEach { t -> CheckRow(t.label(), t.index in p.subtitles, "download:subtitle:${t.index}") { owner.toggleSubtitle(t.index) } }
                            }
                        }
                        // One title's size stands beside its quality already.
                        if (preview.items.size > 1) Text(offlineSizeText(p.selectedItems(), p.preset) { item ->
                            offlinePreviewChoices(preview.policy, listOf(item)).firstOrNull { it.preset == p.preset }?.estimateBytes
                        }, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.probe("download:size"))
                    }
                }
            }
        },
        dismissButton = { TextButton(owner::closePreview, Modifier.then(if (p.state !is OfflinePreviewState.Ready) Modifier.focusRequester(first) else Modifier)
            .controlFocus(allowInModal = true).probe("download:cancel")) { Text(tr("Cancel")) } },
        confirmButton = { Button(owner::startPreview, enabled = p.canStart, modifier = Modifier.controlFocus(allowInModal = true).probe("download:start")) { Text(tr("Download")) } })
}

@Composable
private fun CheckRow(text: String, checked: Boolean, tag: String, toggle: () -> Unit) {
    Row(Modifier.fillMaxWidth().controlFocus(RoundedCornerShape(6.dp), allowInModal = true).selectableRow(checked, true, toggle).probe(tag),
        verticalAlignment = Alignment.CenterVertically) {
        Checkbox(checked, null)
        Spacer(Modifier.width(10.dp))
        Text(text, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

private fun Modifier.selectableRow(selected: Boolean, enabled: Boolean, onClick: () -> Unit): Modifier =
    selectable(selected = selected, enabled = enabled, onClick = onClick)

private fun DesktopOfflineStream.label(): String = displayTitle ?: title ?: language ?: tr("Track {number}", "number" to index)

private fun DesktopOfflineItem.seasonEpisodeLabel(): String? =
    if (seasonNumber != null && episodeNumber != null) {
        // For translators: season and episode on a card, as short as it can be.
        tr("S{season} E{episode}", "season" to seasonNumber, "episode" to episodeNumber)
    } else null

/**
 * MUS-02/MUS-10: an album or playlist page's download, its state and its actions. Albums and playlists download whole in their
 * original quality; an artist, genre or single song has no Download here (a track downloads with its album or playlist).
 */
@Composable
internal fun DesktopMusicDownload(c: DesktopController, account: Account, s: DesktopMusicDetailState) {
    if (desktopMusicDownloadKind(s) == null) return
    val offline by c.offline.state.collectAsState()
    val downloader = remember(account.key, s.item.id) { c.offline.musicDownloader(account) }
    val ask by downloader.ask.collectAsState()
    val library = if (offline.accountKey == account.key) offline.library else c.offline.engine.libraries.collectAsState().value[account.key]
    val status = desktopMusicDownloadStatus(library, s.item.id, offline.network)
    var open by remember(s.item.id) { mutableStateOf(false) }
    val opener = remember { FocusRequester() }
    val checking = ask == DesktopMusicDownloadAsk.Checking
    Box {
        TitleAction(app.pictureshow.touchActionIcon("download"), when { status?.ready == true -> tr("Downloaded"); status != null -> tr("Downloading"); checking -> tr("Checking…"); else -> tr("Download") },
            if (status == null) "music:download" else "music:download-state", Modifier.focusRequester(opener), on = status != null, spoken = listOfNotNull(tr("Download"), status?.text).joinToString(", "),
            enabled = status != null || s.tracks.any(::trackIsAvailable) && s.tracksComplete && !s.busy && !checking) { if (status == null) downloader.request(s) else open = true }
        DesktopSheet(open && status != null, tr("Downloaded copy"), opener, { open = false }, width = 360.dp, tag = "music:download-sheet") {
            status?.let {
                Text(it.text, Modifier.padding(horizontal = 12.dp, vertical = 4.dp).probe("music:download-status").semantics { liveRegion = LiveRegionMode.Polite }, style = MaterialTheme.typography.bodyMedium,
                    color = if (it.error) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
                it.fraction?.let { f -> LinearProgressIndicator(progress = { f }, modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp).fillMaxWidth().height(3.dp)) }
                SheetRow(if (it.ready) tr("Remove download") else tr("Stop download"), tag = "music:download-remove", opens = false, entry = true) { open = false; downloader.askRemove(s, it.ready) }
            }
            SheetRow(tr("Open Downloads"), tag = "music:downloads", opens = true) { open = false; c.downloads() }
        }
    }
    val question = ask
    if (question != null && question != DesktopMusicDownloadAsk.Checking) {
        val cancel = remember { FocusRequester() }
        LaunchedEffect(question) { withFrameNanos { }; runCatching { cancel.requestFocus() } }
        CompositionLocalProvider(LocalModalOpen provides true) {
            when (question) {
                is DesktopMusicDownloadAsk.Confirm -> DesktopDialog(onDismissRequest = downloader::dismiss, title = { Text(tr("Download {title}?", "title" to s.item.name)) }, text = { Text(question.text) },
                    dismissButton = { TextButton(downloader::dismiss, Modifier.focusRequester(cancel).controlFocus(allowInModal = true).probe("music:download:cancel")) { Text(tr("Cancel")) } },
                    confirmButton = { TextButton({ downloader.start(question.items) }, Modifier.controlFocus(allowInModal = true).probe("music:download:start")) { Text(tr("Download")) } })
                is DesktopMusicDownloadAsk.Remove -> DesktopDialog(onDismissRequest = downloader::dismiss,
                    // For translators: a short confirmation heading built from an action such as "Remove" or "Stop download".
                    title = { Text(tr("{action}?", "action" to question.confirm)) },
                    text = { Text(question.text) },
                    dismissButton = { TextButton(downloader::dismiss, Modifier.focusRequester(cancel).controlFocus(allowInModal = true).probe("music:download:cancel")) { Text(tr("Cancel")) } },
                    confirmButton = { TextButton(downloader::remove, Modifier.controlFocus(allowInModal = true).probe("music:download:remove")) { Text(question.confirm) } })
                is DesktopMusicDownloadAsk.Notice -> DesktopDialog(onDismissRequest = downloader::dismiss, title = { Text(tr("Download")) }, text = { Text(question.text) },
                    confirmButton = { TextButton(downloader::dismiss, Modifier.focusRequester(cancel).controlFocus(allowInModal = true).probe("music:download:ok")) { Text(tr("OK")) } })
                DesktopMusicDownloadAsk.Checking -> Unit
            }
        }
    }
}

/** What More says beside Download: how this title's own copy stands (OFF-04a). Null when there is none. */
internal fun downloadStatus(item: MediaItem, s: DesktopOfflineState): String? {
    val ids = s.entriesFor(item.id).filter { it.detailVisible() }.map { it.id }.toSet()
    val rows = s.sections.ordered.flatMap { it.second }.filter { it.entry.id in ids }
    return if (rows.isEmpty()) null else if (rows.all { it.fraction == null && !it.statusIsError }) tr("Downloaded") else rows.first().status
}
