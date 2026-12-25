/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import app.pictureshow.core.Account
import app.pictureshow.core.MediaItem
import app.pictureshow.core.offline.OfflinePhase
import app.pictureshow.core.offline.committedBytes
import app.pictureshow.core.tr
import app.pictureshow.core.trn
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException

/** What the Downloads card on Libraries says: how it's going while something downloads, else how much is here. */
internal data class DownloadsCard(val line: String, val progress: Float? = null)

internal fun downloadsCard(library: OfflineLibrary?): DownloadsCard {
    val entries = library?.manifest?.entries.orEmpty()
    val phases = entries.groupingBy { it.job.phase }.eachCount()
    fun count(vararg wanted: OfflinePhase) = wanted.sumOf { phases[it] ?: 0 }
    val moving = count(OfflinePhase.preparing, OfflinePhase.transferring, OfflinePhase.verifying)
    val waiting = count(OfflinePhase.queued, OfflinePhase.waitingNetwork, OfflinePhase.waitingStorage)
    val ready = count(OfflinePhase.ready)
    val stopped = count(OfflinePhase.failed, OfflinePhase.missing)
    return when {
        moving > 0 -> {
            // Only what the server gave a size for can be measured; a conversion has none until it ends.
            val sized = entries.filter { it.job.phase == OfflinePhase.transferring }.mapNotNull { library?.progress?.get(it.id) }
                .filter { (it.total ?: 0) > 0 }
            val fraction = if (sized.isEmpty()) {
                null
            } else {
                (sized.sumOf { it.received }.toFloat() / sized.sumOf { it.total ?: 0 }).coerceIn(0f, 1f)
            }
            val left = moving + waiting
            // For translators: {n} titles are downloading.
            val line = if (left > 1) trn(left, "Downloading {n}", "Downloading {n}") else tr("Downloading")
            DownloadsCard(line + fraction?.let { " · " + tr("{percent}%", "percent" to (it * 100).toInt()) }.orEmpty(), fraction)
        }
        // For translators: {n} downloads are waiting to start.
        waiting > 0 -> DownloadsCard(trn(waiting, "{n} waiting", "{n} waiting"))
        // For translators: {n} downloads stopped and the viewer has to look at them.
        stopped > 0 -> DownloadsCard(trn(stopped, "{n} needs attention", "{n} need attention"))
        // For translators: {n} downloads are paused.
        count(OfflinePhase.paused) > 0 -> DownloadsCard(trn(count(OfflinePhase.paused), "{n} paused", "{n} paused"))
        ready > 0 -> {
            val bytes = entries.filter { it.job.phase == OfflinePhase.ready }.sumOf { it.committedBytes() }
            // For translators: {n} titles are on this device.
            DownloadsCard(trn(ready, "{n} saved", "{n} saved") + " · " + offlineBytes(bytes))
        }
        else -> DownloadsCard(tr("Nothing saved yet"))
    }
}

private val allowedDownloads = ConcurrentHashMap<String, Boolean>()

/** Null where this viewer may not download and has nothing saved, or the device can't keep downloads. */
@Composable
internal fun rememberDownloadsCard(account: Account): DownloadsCard? {
    val engine = remember { org.koin.mp.KoinPlatform.getKoinOrNull()?.getOrNull<OfflineEngine>() } ?: return null
    val identity = remember { org.koin.mp.KoinPlatform.getKoinOrNull()?.getOrNull<DeviceIdentityStore>() } ?: return null
    val context = LocalContext.current
    LaunchedEffect(engine) { engine.start() }
    val libraries by engine.libraries.collectAsState()
    val allowed by produceState(allowedDownloads[account.key] ?: false, account.key) {
        try {
            value = offlineInteractiveApi(context, account, identity).policy(account).enableDownloads
            allowedDownloads[account.key] = value
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // The server didn't answer: what was known stands, and anything already saved keeps the card.
        }
    }
    val library = libraries[account.key]
    return if (allowed || library?.manifest?.entries?.isNotEmpty() == true || library?.recoverable == true) downloadsCard(library) else null
}

@Composable
internal fun TouchDownloadsCard(card: DownloadsCard, account: Account, onOpen: () -> Unit) {
    val item = MediaItem("destination:downloads", tr("Downloads"), type = "Folder")
    app.pictureshow.ui.CatalogCard(
        item,
        account,
        true,
        onOpen,
        Modifier.fillMaxWidth(),
        reserveLines = false,
        announcement = tr("Downloads") + ", " + card.line,
        artworkProgress = card.progress,
        subtitle = card.line,
        artwork = { modifier ->
            Box(modifier.background(MaterialTheme.colorScheme.surfaceContainerHigh), Alignment.Center) {
                Icon(tvIcon("downloads"), null, Modifier.size(40.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    )
}
