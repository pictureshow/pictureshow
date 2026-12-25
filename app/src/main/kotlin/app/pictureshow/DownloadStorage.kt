/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import app.pictureshow.core.Account
import app.pictureshow.core.commas
import app.pictureshow.core.offline.OfflineEntry
import app.pictureshow.core.offline.watchedPreview
import app.pictureshow.core.tr
import app.pictureshow.core.trIn
import app.pictureshow.core.trn
import app.pictureshow.ui.DarkLook
import app.pictureshow.ui.TvLook
import app.pictureshow.ui.TvType
import java.io.File
import kotlinx.coroutines.launch

/** What downloads may use and how to get room back: Settings, Downloads, and the page the Downloads list opens. */
@Composable
internal fun DownloadStorageRows(account: Account, touch: Boolean, onBack: (() -> Unit)? = null) {
    val thisDevice = onThisDevice(touch, tr("This TV"), tr("This phone"), tr("This tablet"))
    val engine = remember { org.koin.mp.KoinPlatform.getKoinOrNull()?.getOrNull<OfflineEngine>() } ?: return
    val view = rememberOfflineDownloads(account, tv = !touch) { _, _ -> }
    val manifest = view.library.manifest
    if (view.library.recoverable) {
        SettingsNote(offlineRecoverableText, touch)
        // Else the page has nothing for the remote to stand on.
        onBack?.let { SettingsNav(tr("Back"), touch, "settings:downloads-back", leaves = false, onClick = it) }
        return
    }
    val storage by engine.storage.collectAsState()
    val scope = rememberCoroutineScope()
    var placeFailed by remember { mutableStateOf(false) }
    val limit = remember { FocusRequester() }
    SettingsChoice(
        tr("Most space downloads may use"),
        manifest.budget.capBytes,
        offlineCapChoices(offlineCapSteps(storage.totalBytes), manifest.budget.capBytes),
        touch,
        { if (it == null) tr("Not set") else offlineBytes(it) },
        "settings:downloads-limit",
        modifier = Modifier.focusRequester(limit),
        supporting = if (manifest.budget.usedBytes == 0L) {
            tr("Nothing saved yet.")
        } else {
            tr("{size} used now.", "size" to offlineBytes(manifest.budget.usedBytes))
        }
    ) { if (it != null) view.controller.setCap(it) }
    SettingsToggle(
        if (touch) tr("Download over Wi-Fi only") else tr("Download over Wi-Fi or Ethernet only"),
        manifest.wifiOnly,
        touch,
        "settings:downloads-wifi"
    ) { view.controller.setWifiOnly(it) }
    if (storage.cards.isNotEmpty()) {
        SettingsChoice(
            tr("Save new downloads on"),
            storage.place,
            listOf<File?>(null) + storage.cards,
            touch,
            {
                when {
                    it == null -> thisDevice
                    touch -> tr("SD card")
                    else -> tr("Other storage")
                }
            },
            "settings:downloads-place"
        ) { chosen -> scope.launch { placeFailed = !engine.savePlace(chosen) } }
        if (placeFailed) SettingsNote(tr("That couldn't be saved. Free up some space and try again."), touch)
    }
    if (manifest.entries.isEmpty()) return
    SettingsHeading(tr("Make room"), touch)
    val watched = manifest.watchedPreview(rememberOfflineWatched(account, manifest.entries))
    var asking by rememberSaveable { mutableStateOf("") }
    if (watched.entryIds.isNotEmpty()) {
        SettingsNav(
            tr("Remove what you've watched"),
            touch,
            "settings:downloads-watched",
            value = titlesAndSize(watched.entryIds.size, watched.bytes),
            leaves = false
        ) { asking = WATCHED }
    }
    SettingsNav(
        tr("Remove all downloads"),
        touch,
        "settings:downloads-all",
        value = titlesAndSize(manifest.entries.size, manifest.budget.usedBytes),
        leaves = false
    ) { asking = ALL }

    // Both rows can go with what they removed, and the remote then has nothing to stand on.
    fun remove(ids: List<String>) {
        asking = ""
        if (!touch) limit.requestFocus()
        view.controller.deleteEntries(ids)
    }
    when {
        asking == WATCHED && watched.entryIds.isNotEmpty() -> AskToRemove(
            tr("Remove what you've watched?"),
            titlesAndSize(watched.entryIds.size, watched.bytes) + "\n" + commas(watched.titles),
            touch,
            { asking = "" }
        ) { remove(watched.entryIds) }

        asking == ALL -> AskToRemove(
            tr("Remove all downloads?"),
            tr("You can still stream them from your server."),
            touch,
            { asking = "" }
        ) { remove(manifest.entries.map(OfflineEntry::id)) }
    }
}

private const val WATCHED = "watched"
private const val ALL = "all"

private fun titlesAndSize(count: Int, bytes: Long) = trn(count, "{n} title", "{n} titles") + " · " + offlineBytes(bytes)

/** Starts on Cancel; Back is Cancel. */
@Composable
private fun AskToRemove(question: String, detail: String, touch: Boolean, onCancel: () -> Unit, onConfirm: () -> Unit) {
    if (touch) {
        AlertDialog(
            onDismissRequest = onCancel,
            title = { androidx.compose.material3.Text(question) },
            text = { androidx.compose.material3.Text(detail, maxLines = DETAIL_LINES, overflow = Ellipsis) },
            confirmButton = {
                TextButton(onClick = onConfirm, modifier = Modifier.heightIn(min = 48.dp).testTag("downloads:remove")) {
                    androidx.compose.material3.Text(
                        trIn("downloads", "Remove"),
                        color = androidx.compose.material3.MaterialTheme.colorScheme.error
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = onCancel, modifier = Modifier.heightIn(min = 48.dp)) { androidx.compose.material3.Text(tr("Cancel")) }
            }
        )
        return
    }
    val cancel = remember { FocusRequester() }
    Dialog(onDismissRequest = onCancel) {
        Column(
            Modifier.widthIn(max = 480.dp).background(DarkLook.panel, RoundedCornerShape(TvLook.panelRadius)).padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            androidx.tv.material3.Text(question, Modifier.semantics { heading() }, style = TvType.rowHeading)
            androidx.tv.material3.Text(detail, color = DarkLook.second, maxLines = DETAIL_LINES, overflow = Ellipsis)
            Row(Modifier.padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Action(tr("Cancel"), Modifier.focusRequester(cancel), onClick = onCancel)
                Action(trIn("downloads", "Remove"), Modifier.testTag("downloads:remove"), onClick = onConfirm)
            }
        }
        LaunchedEffect(Unit) {
            withFrameNanos { }
            cancel.requestFocus()
        }
    }
}

private const val DETAIL_LINES = 5
private val Ellipsis = androidx.compose.ui.text.style.TextOverflow.Ellipsis

@Composable
internal fun OfflineStorageTvScreen(account: Account, onBack: () -> Unit) {
    val focus = LocalFocusManager.current
    BackHandler(onBack = onBack)
    Column(Modifier.fillMaxSize().background(AppBackground).semantics { testTagsAsResourceId = true }) {
        androidx.tv.material3.Text(
            tr("Storage"),
            Modifier.padding(start = TvLook.marginBesideMenu, top = TvLook.marginTop).semantics { heading() },
            style = TvPageName
        )
        Box(Modifier.padding(start = TvLook.marginBesideMenu - 12.dp).widthIn(max = 640.dp)) {
            // The first row has the remote at once, so an arrow may not change it.
            CompositionLocalProvider(LocalTvChoiceStepping provides false) {
                TvSettingsList(minimalFocusScroll = true, fill = AppBackground) { DownloadStorageRows(account, touch = false, onBack) }
            }
        }
    }
    LaunchedEffect(Unit) {
        // The rows attach during layout, so a request before the first frame finds nothing.
        withFrameNanos { }
        focus.moveFocus(FocusDirection.Down)
    }
}

@Composable
internal fun OfflineStorageTouchScreen(account: Account, onBack: () -> Unit) =
    OfflineTouchPage(tr("Storage"), onBack) { DownloadStorageRows(account, touch = true) }
