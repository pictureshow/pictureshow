/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.desktop

import app.pictureshow.ui.WideLook
import app.pictureshow.ui.look.OutlinedTextField
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.pictureshow.core.*
import app.pictureshow.core.playback.*
import app.pictureshow.playerActionIcon
import app.pictureshow.touchActionIcon
import app.pictureshow.tvIcon
import kotlinx.coroutines.launch

private val PLAYABLE = setOf("Movie", "Episode", "Video")

/** Everything a title offers beyond its buttons, in Android's order, and only what applies to it. */
@Composable
internal fun DesktopTitleMenu(state: DesktopState, c: DesktopController, now: MediaItem, chosen: PlayChoice?) {
    // A show's page may turn to another episode while the menu is open; the menu stays with the one it was opened on.
    var held by remember(state.detail?.id) { mutableStateOf<MediaItem?>(null) }
    val item = held?.takeIf { it.id != now.id } ?: now
    val opens = chosen.takeIf { item.id == now.id }
    val account = state.account ?: return
    val season = state.selectedSeason?.takeIf { state.isShowPage && item.type == "Episode" }
    val whole = state.detail?.takeIf { it.type == "Series" && item.type == "Episode" }
    if (item.isMissing || item.type !in PLAYABLE + setOf("Series", "Season")) return
    val scope = rememberCoroutineScope()
    val opener = remember { FocusRequester() }
    var open by remember(item.id) { mutableStateOf(false) }
    var page by remember(item.id) { mutableStateOf<String?>(null) }
    var from by remember(item.id) { mutableStateOf<String?>(null) }
    var note by remember(item.id) { mutableStateOf<String?>(null) }
    var subtitles by remember(item.id) { mutableStateOf(false) }
    var busy by remember(item.id) { mutableStateOf(false) }
    var download by remember(item.id) { mutableStateOf(false) }
    var playOn by remember(item.id) { mutableStateOf(false) }
    val offline by c.offline.state.collectAsState()
    var collections by remember(account.key) { mutableStateOf(false) }
    var lists by remember(item.id, page) { mutableStateOf<List<MediaItem>?>(null) }
    var likes by remember(item.id, item.userData.likes) { mutableStateOf(item.userData.likes) }
    val source = item.source(opens)
    val takenOut by c.watching.takenOut.collectAsState()
    val players by produceState(emptyList<OtherPlayer>()) { value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { OtherPlayer.here } }
    val out = (account.key to item.id) in takenOut && !item.isResumable
    if (open) LaunchedEffect(account.key) { collections = c.titles.managesCollections(account) }
    fun go(to: String?) { if (to != null) from = to; page = to; note = null }
    fun close() { open = false; held = null; page = null; from = null; note = null }
    /** One change at a time: a second click while the server answers would send it twice. */
    fun <T> ask(send: suspend () -> ClientResult<T>, done: (T) -> Unit) {
        if (busy) return
        busy = true
        scope.launch {
            try {
                when (val answer = send()) {
                    is ClientResult.Failure -> note = if (answer.error.status == 403) tr("Your account can't change this on the server.") else answer.error.message
                    is ClientResult.Success -> done(answer.value)
                }
            } finally { busy = false }
        }
    }
    Box {
        TitleAction(DesktopGlyph.More, tr("More"), "title-more", Modifier.focusRequester(opener)) { held = item; open = true }
        val name = when (page) { "playlist" -> tr("Add to playlist"); "collection" -> tr("Add to collection"); "new-playlist" -> tr("New playlist"); "new-collection" -> tr("New collection"); "rate" -> tr("Rate"); "file" -> tr("File details"); else -> item.name }
        DesktopSheet(open, name, opener, { close() }, width = WideLook.sheetWidth, side = true, tag = "title-menu", page = page ?: "menu",
            onBack = if (page != null) ({ go(when (page) { "new-playlist" -> "playlist"; "new-collection" -> "collection"; else -> null }) }) else null) {
            when (val at = page) {
                "playlist", "collection" -> {
                    val shared = at == "collection"
                    LaunchedEffect(at) { when (val answer = c.titles.lists(account, shared)) { is ClientResult.Failure -> { lists = emptyList(); note = answer.error.message }; is ClientResult.Success -> lists = answer.value } }
                    SheetRow(if (shared) tr("New collection") else tr("New playlist"), tag = "title-menu:new", icon = DesktopGlyph.Plus, entry = true) { go("new-$at") }
                    if (lists == null) SheetNote(tr("Loading…"))
                    lists?.forEach { list -> SheetRow(list.name, tag = "title-menu:list:${list.id}", opens = false, enabled = !busy) { ask({ c.titles.add(account, shared, list.id, item.id) }) { go(null); note = tr("Added to {list}.", "list" to list.name) } } }
                }
                "new-playlist", "new-collection" -> {
                    val shared = at == "new-collection"
                    var typed by remember { mutableStateOf("") }
                    val field = remember { FocusRequester() }
                    LaunchedEffect(Unit) { withFrameNanos { }; withFrameNanos { }; runCatching { field.requestFocus() } }
                    fun create() { val title = typed.trim(); if (title.isNotEmpty()) ask({ c.titles.create(account, shared, title, item.id) }) { go(null); note = tr("Added to {list}.", "list" to title) } }
                    OutlinedTextField(typed, { typed = it }, label = { Text(tr("Name")) }, singleLine = true, modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp).fillMaxWidth().focusRequester(field).probe("title-menu:name"),
                        keyboardActions = androidx.compose.foundation.text.KeyboardActions(onDone = { create() }), keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(imeAction = androidx.compose.ui.text.input.ImeAction.Done))
                    SheetNote(if (shared) tr("Everyone who can see this title sees the collection.") else tr("Only you can see a new playlist."))
                    Row(Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) { Button(::create, Modifier.controlFocus(allowInModal = true).probe("title-menu:create"), enabled = typed.isNotBlank() && !busy) { Text(tr("Create")) } }
                }
                "rate" -> listOf(true to tr("I like it"), false to tr("Not for me"), null to tr("No rating")).forEach { (value, label) ->
                    SheetChoice(label, likes == value, "title-menu:rate:$value", enabled = !busy) { ask({ c.titles.rate(account, item.id, value) }) { likes = value; go(null) } }
                }
                "file" -> source?.let { desktopFileFacts(it).forEach { (fact, value) -> SheetHeading(fact); Text(value, Modifier.padding(horizontal = 12.dp).padding(bottom = 4.dp), style = MaterialTheme.typography.bodyMedium) } }
                else -> {
                    if (item.type in setOf("Series", "Season") && !item.isEmptyContainer && (item.type == "Season" || state.seriesNext?.let { it.parentIndexNumber != 1 || it.indexNumber != 1 || it.isResumable } == true)) SheetRow(tr("Play all from episode 1"), tag = "title-menu:play-all", icon = touchActionIcon("play"), opens = false, entry = from == null) { close(); c.play(item, true, returnToOpener = true, allEpisodes = true) }
                    val show = item.seriesId?.takeIf(String::isNotBlank)
                    if (item.type in setOf("Episode", "Season") && show != null && whole == null) SheetRow(tr("Go to show"), tag = "title-menu:show", icon = tvIcon("shows"), opens = false, entry = from == null && item.type == "Episode") { close(); c.open(MediaItem(show, item.seriesName.orEmpty(), "Series")) }
                    if (item.type != "Season") {
                        SheetRow(tr("Add to playlist"), tag = "title-menu:playlist", icon = tvIcon("playlist"), entry = from == "playlist" || from == null && (item.type in setOf("Movie", "Video") || whole != null)) { go("playlist") }
                        if (collections && item.type in setOf("Movie", "Series", "Video")) SheetRow(tr("Add to collection"), tag = "title-menu:collection", icon = tvIcon("collection"), entry = from == "collection") { go("collection") }
                        SheetRow(tr("Rate"), when (likes) { true -> tr("Liked"); false -> tr("Not for me"); null -> null }, "title-menu:rate", icon = DesktopGlyph.StarOutline, entry = from == "rate") { go("rate") }
                    }
                    if (!item.isEmptyContainer) {
                        val copy = downloadStatus(item, offline)
                        SheetRow(tr("Download"), copy, "title-menu:download", icon = touchActionIcon("download"), opens = copy != null, enabled = copy != null || !offline.serverUnreachable) { close(); if (copy == null) c.offline.openPreview(item) else download = true }
                    }
                    if (!item.isFolder && item.type in DESKTOP_REMOTE_VIDEO_TYPES && c.together != null) SheetRow(tr("Play on another device"), tag = "title-menu:play-on", icon = touchActionIcon("cast")) { close(); playOn = true }
                    if (item.type in PLAYABLE && (out || item.isResumable)) SheetRow(if (out) PUT_BACK_IN_WATCHING else REMOVE_FROM_WATCHING, tag = "title-menu:watching", icon = if (out) DesktopGlyph.Plus else touchActionIcon("close"), opens = false, enabled = !busy) {
                        ask({ if (out) c.watching.putBack(account, item) else c.watching.takeOut(account, item) }) { note = if (out) null else removedNote(item); c.watchingChanged(it, out = !out) }
                    }
                    if (item.type in PLAYABLE) SheetRow(tr("Find subtitles"), tag = "title-menu:subtitles", icon = AudioSubtitlesIcon) { close(); subtitles = true }
                    state.catalog.trailers.firstOrNull()?.takeIf { state.catalog.discoveryFor == item.id }?.let { SheetRow(tr("Watch the trailer"), tag = "title-menu:trailer", icon = tvIcon("videos"), opens = false) { close(); c.openTrailer(it) } }
                    if (item.type in PLAYABLE && c.together != null) SheetRow(tr("Watch together"), tag = "title-menu:together", icon = playerActionIcon("syncplay"), opens = false) { close(); c.watchTogether() }
                    // The other player asks the server by itself, so not for one that wants headers of ours.
                    if (item.type in PLAYABLE && source != null && runCatching { ServerHeaders.lookup(account.server.url).isEmpty() }.getOrDefault(false)) players.forEach { player ->
                        SheetRow(tr("Open in {player}", "player" to player.name), tag = "title-menu:open:${player.name}", icon = touchActionIcon("play"), opens = false) {
                            val subtitle = source.mediaStreams.firstOrNull { it.index == opens?.subtitleIndex }
                            scope.launch(kotlinx.coroutines.Dispatchers.IO) {
                                val started = runCatching { DesktopWhoAnswers.pass(account.server.url); player.open(otherPlayerAddress(account, item, source), item.name, item.userData.playbackPositionTicks / 10_000_000.0, otherPlayerSubtitle(account, item, source, subtitle)) }
                                if (started.isSuccess) close() else note = if (started.exceptionOrNull() is NotThatServer) (started.exceptionOrNull() as NotThatServer).say else tr("{player} didn't start.", "player" to player.name)
                            }
                        }
                    }
                    SheetRow(tr("Copy link"), tag = "title-menu:link", icon = touchActionIcon("send"), opens = false) { note = if (copyTitleLink(account, item)) tr("Link copied. It opens on your server.") else tr("Couldn't copy the link.") }
                    if (item.type in PLAYABLE && source != null) SheetRow(tr("File details"), tag = "title-menu:file", icon = playerActionIcon("info"), entry = from == "file") { go("file") }
                    if (season != null && !season.isMissing) {
                        SheetHeading(season.name)
                        if (!season.isEmptyContainer) {
                            SheetRow(tr("Play all from episode 1"), tag = "title-menu:season-play", icon = touchActionIcon("play"), opens = false) { close(); c.play(season, true, returnToOpener = true, allEpisodes = true) }
                            SheetRow(if (season.isWatched) tr("Mark season unwatched") else tr("Mark season watched"), tag = "title-menu:season-watched", icon = touchActionIcon("check"), opens = false) { close(); c.toggleSeason(true) }
                        }
                        SheetRow(if (season.userData.isFavorite) tr("Remove season from favorites") else tr("Add season to favorites"), tag = "title-menu:season-favorite", icon = touchActionIcon(if (season.userData.isFavorite) "heart" else "heart-outline"), opens = false) { close(); c.toggleSeason(false) }
                        if (!season.isEmptyContainer) SheetRow(tr("Download season"), tag = "title-menu:season-download", icon = touchActionIcon("download")) { close(); c.offline.openPreview(season) }
                    }
                    if (whole != null) {
                        SheetHeading(whole.name)
                        SheetRow(if (whole.isWatched) tr("Mark show unwatched") else tr("Mark show watched"), tag = "title-menu:show-watched", icon = touchActionIcon("check"), opens = false) { close(); c.toggleShow(true) }
                        SheetRow(if (whole.userData.isFavorite) tr("Remove show from favorites") else tr("Add show to favorites"), tag = "title-menu:show-favorite", icon = touchActionIcon(if (whole.userData.isFavorite) "heart" else "heart-outline"), opens = false) { close(); c.toggleShow(false) }
                        SheetRow(tr("Download show"), tag = "title-menu:show-download", icon = touchActionIcon("download")) { close(); c.offline.openPreview(whole) }
                    }
                }
            }
            note?.let { SheetNote(it, Modifier.semantics { liveRegion = LiveRegionMode.Polite }) }
        }
        DesktopDownloadSheet(item, offline, c.offline, download, opener) { download = false }
        DesktopPlayOnSheet(c, item, playOn, opener) { playOn = false }
        if (subtitles) DesktopTitleSubtitleDialog(c, item, source, opens?.audioIndex ?: source?.defaultAudioStreamIndex ?: -1) { subtitles = false; runCatching { opener.requestFocus() } }
    }
}

/** What a person might want to know about the file, in the order they would ask. */
internal fun desktopFileFacts(source: MediaSourceInfo): List<Pair<String, String>> = buildList {
    source.path?.substringAfterLast('/')?.substringAfterLast('\\')?.takeIf(String::isNotBlank)?.let { add(tr("Name") to it) }
    source.size?.takeIf { it > 0 }?.let { add(tr("Size") to offlineBytes(it)) }
    source.mediaStreams.firstOrNull { it.type == MediaStreamType.Video }?.let { video ->
        val size = if (video.width != null && video.height != null) "${video.width} × ${video.height}" else null
        val rate = (video.realFrameRate ?: video.averageFrameRate)?.let { tr("{n} fps", "n" to String.format(Words.locale, "%.3g", it)) }
        add(tr("Video") to listOfNotNull(videoCodecName(video.codec), size, rate, dynamicRangeName(video.videoRangeType, video.colorTransfer)).joinToString(" · "))
    }
    source.bitrate?.takeIf { it > 0 }?.let { add(tr("Bitrate") to tr("{n} Mbps", "n" to decimal(it / 1_000_000.0, 1, fixed = true))) }
    fun tracks(type: MediaStreamType) = trackLabels(source.mediaStreams.filter { it.type == type }).takeIf { it.isNotEmpty() }?.joinToString("\n")
    tracks(MediaStreamType.Audio)?.let { add(tr("Audio") to it) }
    tracks(MediaStreamType.Subtitle)?.let { add(tr("Subtitles") to it) }
    source.container?.takeIf(String::isNotBlank)?.let { add(tr("Container") to it.uppercase()) }
}
