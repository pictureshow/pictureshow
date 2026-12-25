/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Card
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import app.pictureshow.core.Account
import app.pictureshow.core.offline.OfflineEntry
import app.pictureshow.core.offline.OfflinePhase
import app.pictureshow.core.offline.OfflinePreset
import app.pictureshow.core.remark
import app.pictureshow.core.tr
import app.pictureshow.core.trIn
import app.pictureshow.ui.look.Checkbox
import app.pictureshow.ui.look.LinearProgressIndicator
import app.pictureshow.ui.look.OutlinedButton
import app.pictureshow.ui.look.OutlinedTextField
import app.pictureshow.ui.look.RadioButton
import app.pictureshow.ui.look.quietButtonColors
import coil3.compose.AsyncImage

@Composable
private fun TouchSection(title: String) {
    Text(title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
}

@Composable
internal fun OfflineDownloadsTouchScreen(
    account: Account,
    offline: Boolean,
    onPlay: (OfflineEntry, String?) -> Unit,
    onStorage: () -> Unit,
    onOnline: () -> Unit,
    onBack: (() -> Unit)?
) {
    val view = rememberOfflineDownloads(account, onPlay = onPlay)
    val controller = view.controller
    val sections = view.sections
    OfflineTouchPage(tr("Downloads"), onBack) {
        if (!view.library.recoverable) {
            Text(
                offlineUsedText(sections),
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        if (view.network == OfflineNetwork.none) Text(tr("No connection. Everything saved below still plays."))
        // Reachable but quiet: the page is about the downloads, not its settings.
        TextButton(onClick = onStorage, modifier = Modifier.heightIn(min = 48.dp).testTag("downloads:storage")) {
            Text(tr("Storage"))
        }
        if (offline) {
            OutlinedButton(
                onClick = onOnline,
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("downloads:online")
            ) {
                Text(tr("Open the library"))
            }
        }
        if (view.library.recoverable) {
            Text(offlineRecoverableText)
        }
        if (view.library.passwordNeeded()) OfflinePasswordTouch(controller)
        view.conflicts.keys.forEach { itemId ->
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(offlineConflictText(view.conflictTitle(itemId)))
                    TextButton(onClick = { controller.dismissConflict(itemId) }) { Text(tr("OK")) }
                }
            }
        }
        if (sections.isEmpty && !view.library.recoverable) {
            EmptyPage(tvIcon("downloads"), OFFLINE_EMPTY, tv = false, more = OFFLINE_EMPTY_MORE)
        }
        sections.ordered.forEach { (section, rows) ->
            TouchSection(section.title)
            rows.forEach { OfflineRowTouch(account, it, controller, onStorage) }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun OfflineRowTouch(account: Account, row: OfflineRow, controller: OfflineDownloadsController, onStorage: () -> Unit = {}) {
    val confirming = (controller.confirm as? OfflineConfirm.One)?.row?.key == row.key
    Row(
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier.fillMaxWidth().padding(start = if (row.parent != null) 32.dp else 0.dp).testTag("downloads:row:${row.key}")
    ) {
        val art = offlineArtwork(account.key, row.entry)
        // Music art is square; a track under its album needs only a small one.
        val artSize = when {
            row.parent != null -> Modifier.size(40.dp)
            row.collection != null -> Modifier.size(96.dp)
            else -> Modifier.size(width = 64.dp, height = 96.dp)
        }
        Box(artSize.background(MaterialTheme.colorScheme.surfaceContainerHigh)) {
            if (art != null) AsyncImage(art, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            // As on the phone's own cards (`CatalogResumeBar`).
            row.watched?.let {
                LinearProgressIndicator(
                    progress = { it },
                    modifier = Modifier.align(Alignment.BottomStart).fillMaxWidth().testTag("downloads:watched:${row.key}")
                        .clearAndSetSemantics {}
                )
            }
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(row.title, style = MaterialTheme.typography.titleSmall)
            row.subtitle?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            Text(
                row.status,
                style = MaterialTheme.typography.bodyMedium,
                color = if (row.statusIsError) MaterialTheme.colorScheme.error else Color.Unspecified,
                modifier = Modifier.testTag("downloads:status:${row.key}")
            )
            row.fraction?.let { fraction -> LinearProgressIndicator(progress = { fraction }, modifier = Modifier.fillMaxWidth()) }
            if (row.indeterminate) LinearProgressIndicator(Modifier.fillMaxWidth().testTag("downloads:working:${row.key}"))
            offlineWarningText(row.entry.warning)?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
            row.notDownloadedSummary?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (confirming) {
                val bringIn = remember { BringIntoViewRequester() }
                // Reveal the question with its answers. Revealing only the buttons can scroll the title and question
                // off the top after rotation, leaving a viewer unable to tell what Delete will remove.
                Column(Modifier.bringIntoViewRequester(bringIn), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        if (row.collection != null) {
                            offlineCollectionDeleteQuestion(row)
                        } else if (row.entry.job.phase == OfflinePhase.ready) {
                            tr("Delete {title} from this device?", "title" to row.title)
                        } else {
                            tr("Stop and delete {title}?", "title" to row.title)
                        },
                        modifier = Modifier.testTag("downloads:question")
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = {
                            controller.confirm = null
                        }, modifier = Modifier.heightIn(min = 48.dp).testTag("downloads:cancel")) { Text(tr("Cancel")) }
                        OutlinedButton(
                            onClick = { controller.confirmed(emptyList()) },
                            colors = quietButtonColors(MaterialTheme.colorScheme.error),
                            modifier = Modifier.heightIn(min = 48.dp).testTag("downloads:confirm")
                        ) { Text(tr("Delete")) }
                    }
                }
                // Opening below the fold, or a rotation that puts it there, must not leave the answer clipped.
                val orientation = LocalConfiguration.current.orientation
                LaunchedEffect(orientation) { bringIn.bringIntoView() }
            } else {
                // Wi-Fi-only is the default, so anyone starting on cellular sees this: the override alone, the rest together below it.
                if (OfflineAction.AllowCellular in row.actions) {
                    FilledTonalButton(
                        onClick = { controller.act(row, OfflineAction.AllowCellular) },
                        modifier = Modifier.heightIn(min = 48.dp).testTag("downloads:allowcellular:${row.key}")
                    ) { Text(offlineActionLabel(OfflineAction.AllowCellular)) }
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    row.actions.filter { it != OfflineAction.AllowCellular }.forEach { action ->
                        val modifier = Modifier.heightIn(min = 48.dp).testTag("downloads:${action.name.lowercase()}:${row.key}")
                        if (action == OfflineAction.Play) {
                            FilledTonalButton(onClick = { controller.act(row, action) }, modifier = modifier) {
                                Text(offlineActionLabel(action))
                            }
                        } else {
                            TextButton(onClick = { controller.act(row, action) }, modifier = modifier) {
                                Text(offlineRowActionLabel(row, action))
                            }
                        }
                    }
                    if (offlineOffersStorage(row.entry.job)) {
                        TextButton(
                            onClick = onStorage,
                            modifier = Modifier.heightIn(min = 48.dp).testTag("downloads:open-storage:${row.key}")
                        ) { Text(tr("Storage")) }
                    }
                }
            }
        }
    }
}

@Composable
private fun OfflinePasswordTouch(controller: OfflineDownloadsController) {
    var password by remember { mutableStateOf("") }
    Text(OFFLINE_PASSWORD_REASON)
    OutlinedTextField(
        password,
        { password = it },
        label = { Text(tr("Password")) },
        singleLine = true,
        visualTransformation = PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
        modifier = Modifier.fillMaxWidth()
    )
    TouchAction(tr("Continue"), enabled = password.isNotEmpty()) { controller.providePassword(password) }
    if (controller.passwordFailed) Text(OFFLINE_PASSWORD_FAILED, color = MaterialTheme.colorScheme.error)
}

@Composable
internal fun OfflineDownloadTouchScreen(
    account: Account,
    itemId: String,
    seriesId: String?,
    seasonId: String?,
    title: String,
    onDone: () -> Unit,
    onBack: () -> Unit
) {
    val controller = rememberOfflinePreview(account, itemId, seriesId, seasonId, title)
    val askForNotifications = rememberOfflineNotificationAsk()
    val willAskForNotifications = rememberOfflineNotificationWillAsk()
    OfflineTouchPage(tr("Download {title}", "title" to title), onBack) {
        when (val state = controller.state) {
            OfflinePreviewState.Loading -> Text(tr("Checking what can be downloaded…"))
            is OfflinePreviewState.Unavailable -> TouchMessage(state.message)
            is OfflinePreviewState.Ready -> {
                TouchSection(trIn("video or sound", "Quality"))
                state.preview.choices.forEach { choice ->
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                        RadioButton(
                            selected = controller.preset == choice.preset && choice.available,
                            onClick = { controller.preset = choice.preset },
                            enabled = choice.available,
                            modifier = Modifier.testTag("download:preset:${choice.preset}")
                        )
                        Column {
                            Text(offlinePresetLabel(choice.preset))
                            if (!choice.available) {
                                Text(offlinePresetUnavailable(choice.reason), style = MaterialTheme.typography.bodySmall)
                            } else {
                                // P-17: each quality shows its size, so the choice isn't blind.
                                offlineChoiceSize(choice)?.let {
                                    Text(
                                        it,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.testTag("download:size:${choice.preset}")
                                    )
                                }
                            }
                        }
                    }
                }
                if (state.preview.items.size > 1) {
                    TouchSection(tr("Episodes"))
                    state.preview.items.forEach { episode ->
                        TouchCheck(
                            (
                                episode.episodeNumber?.let {
                                    "$it. "
                                } ?: ""
                                ) + episode.name,
                            episode.id in controller.episodes,
                            "download:episode:${episode.id}"
                        ) {
                            controller.toggleEpisode(episode.id)
                        }
                    }
                }
                if (controller.preset == OfflinePreset.original) {
                    Text(tr("All audio and subtitles in the file stay with it."), color = MaterialTheme.colorScheme.onSurfaceVariant)
                    offlineWarningText(controller.warning)?.let { Text(it) }
                } else {
                    TouchSection(offlineAudioHeading())
                    controller.sourceTracks("Audio").forEach { track ->
                        TouchCheck(
                            track.displayTitle ?: track.language ?: tr("Track {number}", "number" to track.index),
                            track.index in controller.audio,
                            "download:audio:${track.index}"
                        ) {
                            controller.toggleAudio(track.index)
                        }
                    }
                    TouchSection(offlineSubtitlesHeading())
                    controller.sourceTracks("Subtitle").forEach { track ->
                        TouchCheck(
                            (track.displayTitle ?: track.language ?: tr("Track {number}", "number" to track.index)).let {
                                if (track.isText) it else remark(it, tr("Picture subtitles can't be converted."))
                            },
                            track.index in controller.subtitles,
                            "download:subtitle:${track.index}",
                            track.isText
                        ) { controller.toggleSubtitle(track.index) }
                    }
                }
                val estimate = state.preview.choices.firstOrNull { it.preset == controller.preset }?.estimateBytes
                val count = controller.selectedItems().size.coerceAtLeast(1)
                Text(
                    offlineSizeText(controller.selectedItems(), controller.preset) {
                        estimate?.let { total ->
                            total /
                                state.preview.items.size.coerceAtLeast(count)
                        }
                    }
                )
                TouchCheck(tr("Can use mobile data for this"), controller.cellular, "download:cellular") {
                    controller.cellular =
                        !controller.cellular
                }
                controller.notStarted?.let { why ->
                    Text(
                        why,
                        Modifier.semantics { liveRegion = LiveRegionMode.Polite }.testTag("download:not-started"),
                        color = MaterialTheme.colorScheme.error
                    )
                }
                if (willAskForNotifications) {
                    Text(
                        tr("Pictureshow will ask to show download progress in notifications."),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.testTag("download:notification-note")
                    )
                }
                TouchAction(
                    tr("Download"),
                    enabled = !controller.started &&
                        controller.selectedItems().isNotEmpty() &&
                        state.preview.choices.any { it.preset == controller.preset && it.available }
                ) {
                    askForNotifications()
                    controller.start(onDone)
                }
            }
        }
    }
}

@Composable
private fun TouchCheck(label: String, checked: Boolean, tag: String, enabled: Boolean = true, onClick: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
        Checkbox(checked = checked, onCheckedChange = { onClick() }, enabled = enabled, modifier = Modifier.testTag(tag))
        Text(label)
    }
}

/** The normal page, with this screen's test tags readable from outside the process. */
@Composable
internal fun OfflineTouchPage(title: String, onBack: (() -> Unit)?, content: @Composable ColumnScope.() -> Unit) {
    Box(Modifier.semantics { testTagsAsResourceId = true }) { TouchPage(title, onBack, content) }
}
