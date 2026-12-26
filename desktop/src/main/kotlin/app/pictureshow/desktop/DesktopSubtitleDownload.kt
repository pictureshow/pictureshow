/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.desktop

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.*
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.pictureshow.core.counted
import app.pictureshow.core.subtitles.*
import app.pictureshow.core.tr
import app.pictureshow.core.trn
import androidx.compose.ui.graphics.Color

/** SUB-DL-03: the line under a result's name, in the viewer's words (Android's wording). */
internal fun desktopSubtitleDetails(result: RemoteSubtitle): String = RemoteSubtitlePolicy.details(result).map { token ->
    when {
        token == "hash-match" -> tr("Made for this video")
        token == "hearing-impaired" -> tr("Hearing impaired")
        // For translators: subtitles only for speech in a foreign language, shown even with subtitles off.
        token == "forced" -> tr("Forced")
        token == "machine-translated" -> tr("Machine translated")
        token.startsWith("downloads:") -> {
            val count = token.removePrefix("downloads:").toInt()
            trn(count, "{n} download", "{n} downloads", "n" to counted(count))
        }
        else -> token.substringAfter(':')
    }
}.joinToString(" · ")

/** The panel's status sentence, or null when the results speak for themselves (in the player). */
internal fun desktopSubtitleStatus(state: RemoteSubtitleState, inPlayer: Boolean = true): String? = when (state.phase) {
    RemoteSubtitlePhase.Checking -> tr("Checking what your server can do…")
    RemoteSubtitlePhase.Blocked -> when (state.access) {
        RemoteSubtitleAccess.NotAllowed -> NOT_ALLOWED
        RemoteSubtitleAccess.NoProvider -> NO_PROVIDER
        else -> tr("Subtitles can only be downloaded for titles played from your server.")
    }
    RemoteSubtitlePhase.Searching -> tr("Searching for {language} subtitles…", "language" to state.languageName)
    RemoteSubtitlePhase.Results -> when (state.empty) {
        RemoteSubtitleEmpty.None -> null
        RemoteSubtitleEmpty.NoMatches -> tr("No {language} subtitles were found for this title. Try another language.", "language" to state.languageName)
        RemoteSubtitleEmpty.NotAllowed -> NOT_ALLOWED
        RemoteSubtitleEmpty.NoProvider -> NO_PROVIDER
        RemoteSubtitleEmpty.Failed -> tr("The server couldn't finish that. Try again, or pick another result.")
        RemoteSubtitleEmpty.Unreachable -> tr("Couldn't reach your server. Check your connection and try again.")
    }
    RemoteSubtitlePhase.Downloading -> tr("Downloading {title}…", "title" to state.chosen?.let(RemoteSubtitlePolicy::title).orEmpty())
    RemoteSubtitlePhase.Added -> if (inPlayer) tr("Added. Subtitles switched to {language}.", "language" to state.languageName) else tr("Added. Choose it from Subtitles when you play this title.")
    RemoteSubtitlePhase.NotListed -> tr("The server downloaded the file but hasn't listed it yet. It will appear under Subtitles once the server finishes scanning the title.")
}

private val NOT_ALLOWED: String
    get() = tr("Your account isn't allowed to download subtitles. A server admin can turn on “Allow subtitle management” for you in Jellyfin's Dashboard, Users.")
private val NO_PROVIDER: String
    get() = tr("Your server has no subtitle provider, so it can't search for subtitles. A server admin can install one, such as the OpenSubtitles plugin, from Dashboard, Plugins, Catalog in Jellyfin.")

private fun RemoteSubtitleState.retryable() = phase == RemoteSubtitlePhase.Results && empty in setOf(RemoteSubtitleEmpty.Failed, RemoteSubtitleEmpty.Unreachable)

/**
 * SUB-DL in the desktop player: a language choice, then results. Choosing one downloads it; once the server lists it,
 * the viewing reopens at the same place with it selected. Escape or Close returns to the Subtitles button.
 */
@Composable
internal fun DesktopSubtitleDownloadDialog(c: DesktopController, close: () -> Unit) = SubtitleDownload(remember { c.subtitleSearch() }, close) { c.adoptDownloadedSubtitle(it.subtitleIndex, it.audioIndex) }

/** SUB-DL-04 from a title's page: nothing plays, so it says where the new subtitle is, and the page has it at once. */
@Composable
internal fun DesktopTitleSubtitleDialog(c: DesktopController, item: app.pictureshow.core.MediaItem, source: app.pictureshow.core.playback.MediaSourceInfo?, audioIndex: Int, close: () -> Unit) {
    val search = remember { c.subtitleSearch(item, source, audioIndex) }
    val phase = search?.state?.collectAsState()?.value?.phase
    val leave = { if (phase == RemoteSubtitlePhase.Added || phase == RemoteSubtitlePhase.NotListed) c.refreshTitle(item); close() }
    SubtitleDownload(search, leave, null)
}

@Composable
private fun SubtitleDownload(search: RemoteSubtitleSearch?, close: () -> Unit, onAdopted: ((AdoptedSubtitle) -> Unit)?) {
    DisposableEffect(search) { onDispose { search?.close() } }
    if (search == null) { LaunchedEffect(Unit) { close() }; return }
    val state by search.state.collectAsState()
    val closeFocus = remember { FocusRequester() }
    val firstResult = remember { FocusRequester() }
    LaunchedEffect(state.phase, state.results.size) {
        withFrameNanos { }
        runCatching { if (state.phase == RemoteSubtitlePhase.Results && state.results.isNotEmpty()) firstResult.requestFocus() else closeFocus.requestFocus() }
    }
    DesktopDialog(onDismissRequest = close, modifier = Modifier.widthIn(max = 640.dp).probe("subtitle-download-dialog").onPreviewKeyEvent {
        if (it.type == KeyEventType.KeyDown && it.key == Key.Escape) { close(); true } else false
    }, title = { Text(tr("Find subtitles")) }, text = {
        Column(Modifier.heightIn(max = 380.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (state.languages.isNotEmpty() && state.phase in setOf(RemoteSubtitlePhase.Searching, RemoteSubtitlePhase.Results)) {
                CompositionLocalProvider(LocalModalOpen provides false) {
                    Choice(tr("Language"), state.languages.mapNotNull { culture -> culture.threeLetter?.lowercase()?.let { it to culture.displayName } }.distinctBy { it.first },
                        state.language, "subtitle-download-language", buttonValue = tr("Language: {language}", "language" to state.languageName), buttonWidth = 320.dp, menuMinWidth = 280.dp) { search.language(it) }
                }
            }
            desktopSubtitleStatus(state, onAdopted != null)?.let { Text(it, Modifier.semantics { liveRegion = LiveRegionMode.Polite }.probe("subtitle-download-status")) }
            if (state.phase == RemoteSubtitlePhase.Results) state.results.forEachIndexed { i, result ->
                Card(colors = CardDefaults.cardColors(containerColor = veil(.06f)), onClick = {
                    search.download(result) { adopted -> onAdopted?.invoke(adopted) }
                }, modifier = Modifier.fillMaxWidth().then(if (i == 0) Modifier.focusRequester(firstResult) else Modifier).controlFocus(androidx.compose.foundation.shape.RoundedCornerShape(12.dp), allowInModal = true).probe("subtitle-result:$i")) {
                    Column(Modifier.padding(12.dp)) {
                        Text(RemoteSubtitlePolicy.title(result), style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        desktopSubtitleDetails(result).takeIf { it.isNotEmpty() }?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                    }
                }
            }
        }
    }, confirmButton = {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (state.retryable()) TextButton(onClick = search::retry, modifier = Modifier.controlFocus(allowInModal = true).probe("subtitle-download-retry")) { Text(tr("Try again")) }
            TextButton(onClick = close, modifier = Modifier.focusRequester(closeFocus).controlFocus(allowInModal = true).probe("subtitle-download-close")) { Text(tr("Close")) }
        }
    })
    // Once adopted, the viewing reopens with the new subtitle; the panel's job is done.
    LaunchedEffect(state.phase) { if (onAdopted != null && state.phase == RemoteSubtitlePhase.Added) { kotlinx.coroutines.delay(2000); close() } }
}
