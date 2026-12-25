/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.pictureshow.core.Account
import app.pictureshow.core.MediaItem
import app.pictureshow.core.music.trackIsAvailable
import app.pictureshow.core.tr
import app.pictureshow.ui.look.OutlinedTextField
import org.koin.androidx.compose.koinViewModel
import org.koin.core.parameter.parametersOf

/** The host's questions and short notes, wherever the viewer happens to be. */
@Composable
internal fun TouchMusicPrompts(host: MusicHost, onDestination: (MusicPlay) -> Unit) {
    val ui by host.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    LaunchedEffect(ui.message, ui.canRetrySave) {
        val message = ui.message ?: return@LaunchedEffect
        if (ui.canRetrySave) return@LaunchedEffect
        Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
        host.dismissMessage()
    }
    if (ui.canRetrySave) {
        AlertDialog(
            onDismissRequest = host::dismissMessage,
            title = { Text(tr("Queue not saved")) },
            text = { Text(ui.message ?: tr("Couldn't save the queue on this device.")) },
            confirmButton = { TextButton(onClick = host::retrySave) { Text(tr("Try again")) } },
            dismissButton = { TextButton(onClick = host::dismissMessage) { Text(tr("Not now")) } }
        )
    }
    val prompt = ui.prompt ?: return
    when (prompt.kind) {
        "replace" -> AlertDialog(
            onDismissRequest = host::dismissPrompt,
            title = { Text(tr("Replace the queue?")) },
            text = { Text(replaceQueueText(prompt.play.contextName)) },
            confirmButton = {
                TextButton(onClick = host::confirm, modifier = Modifier.testTag("music:replace")) { Text(tr("Replace queue")) }
            },
            dismissButton = { TextButton(onClick = host::dismissPrompt) { Text(tr("Keep queue")) } }
        )
        else -> AlertDialog(
            onDismissRequest = host::dismissPrompt,
            title = { Text(tr("Play where?")) },
            text = { Text(connectedText(prompt.destination)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        host.dismissPrompt()
                        onDestination(prompt.play)
                    },
                    modifier = Modifier.testTag("music:destination")
                ) { Text(playThereText(prompt.destination)) }
            },
            dismissButton = {
                Row {
                    TextButton(onClick = host::dismissPrompt) { Text(tr("Cancel")) }
                    TextButton(onClick = host::confirm, modifier = Modifier.testTag("music:here")) { Text(tr("Play here")) }
                }
            }
        )
    }
}

@Composable
internal fun TouchPlaylistPicker(account: Account, items: List<String>, onClose: () -> Unit) {
    val vm: MusicPlaylistPickerViewModel =
        koinViewModel(key = "picker:${items.joinToString()}", parameters = { parametersOf(account, items) })
    val state by vm.state.collectAsStateWithLifecycle()
    var creating by rememberSaveable { mutableStateOf(false) }
    var name by rememberSaveable { mutableStateOf("") }
    val context = LocalContext.current
    LaunchedEffect(state.done) {
        if (state.done) {
            state.message?.let { Toast.makeText(context, it, Toast.LENGTH_LONG).show() }
            onClose()
        }
    }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(tr("Add to playlist")) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                state.message?.let {
                    Text(it, Modifier.semantics { liveRegion = LiveRegionMode.Polite }, color = MaterialTheme.colorScheme.error)
                }
                if (state.loading) TouchCatalogLoading(tr("Loading playlists…"))
                TouchCatalogError(state.error, vm::load)
                if (creating) {
                    OutlinedTextField(name, {
                        name = it
                    }, label = {
                        Text(tr("New playlist name"))
                    }, singleLine = true, modifier = Modifier.fillMaxWidth().testTag("music:playlist-name"))
                    Text(tr("Only you can see a new playlist."), style = MaterialTheme.typography.bodySmall)
                } else {
                    LazyColumn(Modifier.heightIn(max = 320.dp)) {
                        itemsIndexed(state.playlists, key = { _, it -> it.id }) { _, playlist ->
                            TextButton(onClick = {
                                vm.add(playlist)
                            }, enabled = !state.busy, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                                Text(playlist.name, Modifier.fillMaxWidth(), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            if (creating) {
                TextButton(onClick = {
                    vm.create(name)
                }, enabled = !state.busy && name.isNotBlank(), modifier = Modifier.testTag("music:playlist-create")) { Text(tr("Create")) }
            } else {
                TextButton(onClick = { creating = true }, modifier = Modifier.testTag("music:playlist-new")) { Text(tr("New playlist")) }
            }
        },
        dismissButton = { TextButton(onClick = onClose) { Text(tr("Cancel")) } }
    )
}

internal fun playableMusic(account: Account, tracks: List<MediaItem>): List<MusicTrack> =
    tracks.filter(::trackIsAvailable).map(account::musicTrack)

/** Download's questions on a phone: the destructive or costly choice is never the one a stray tap lands on first. */
@Composable
internal fun TouchMusicDownloadAsk(controller: MusicDownloadController) {
    when (val ask = controller.ask ?: return) {
        MusicDownloadAsk.Checking -> AlertDialog(
            onDismissRequest = controller::dismiss,
            title = { Text(tr("Download")) },
            text = { Text(tr("Checking the tracks…")) },
            confirmButton = {},
            dismissButton = { TextButton(onClick = controller::dismiss) { Text(tr("Cancel")) } }
        )
        is MusicDownloadAsk.Confirm -> AlertDialog(
            onDismissRequest = controller::dismiss,
            title = { Text(tr("Download")) },
            text = { Text(ask.text, Modifier.testTag("music:download-question")) },
            confirmButton = {
                TextButton(onClick = {
                    controller.start(ask.items)
                }, modifier = Modifier.testTag("music:download-confirm")) { Text(tr("Download")) }
            },
            dismissButton = { TextButton(onClick = controller::dismiss) { Text(tr("Cancel")) } }
        )
        is MusicDownloadAsk.Notice -> AlertDialog(
            onDismissRequest = controller::dismiss,
            title = { Text(tr("Download")) },
            text = { Text(ask.text, Modifier.testTag("music:download-notice")) },
            confirmButton = { TextButton(onClick = controller::dismiss) { Text(tr("OK")) } }
        )
        is MusicDownloadAsk.Remove -> AlertDialog(
            onDismissRequest = controller::dismiss,
            title = { Text(ask.confirm) },
            text = { Text(ask.text) },
            confirmButton = {
                TextButton(onClick = controller::remove, modifier = Modifier.testTag("music:download-remove-confirm")) { Text(ask.confirm) }
            },
            dismissButton = { TextButton(onClick = controller::dismiss) { Text(tr("Cancel")) } }
        )
    }
}
