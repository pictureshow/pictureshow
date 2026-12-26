/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import app.pictureshow.core.Account
import app.pictureshow.core.offline.OfflineCollection
import app.pictureshow.core.offline.OfflineCollectionKind
import app.pictureshow.core.offline.OfflineEntry
import app.pictureshow.core.offline.OfflineJob
import app.pictureshow.core.offline.OfflineManifest
import app.pictureshow.core.offline.OfflineMediaKind
import app.pictureshow.core.offline.OfflinePhase
import app.pictureshow.core.offline.OfflinePolicy
import app.pictureshow.core.offline.OfflinePreset
import app.pictureshow.core.offline.OfflinePresetChoice
import app.pictureshow.core.offline.OfflineTrack
import app.pictureshow.core.offline.collectionProgress
import app.pictureshow.core.offline.committedBytes
import app.pictureshow.core.offline.offlinePresets
import app.pictureshow.core.offline.offlineSelect
import app.pictureshow.core.tr
import kotlin.math.roundToInt

/**
 * Compatible video is offered only where the contract proved it. Kept here, in one place, so a failed line can disable a
 * preset honestly (OFF-02); audio presets arrive with music.
 */
internal val OFFLINE_QUALIFIED_PRESETS = setOf(OfflinePreset.video720, OfflinePreset.video1080)

internal enum class OfflineAction { Play, Pause, Resume, Retry, Redownload, AllowCellular, Delete, Tracks }

internal data class OfflineRow(
    val entry: OfflineEntry,
    val title: String,
    val subtitle: String?,
    val status: String,
    val fraction: Float?,
    val actions: List<OfflineAction>,
    val notDownloaded: List<String>,
    /** The same tracks in plain words, for the row. Null when every track came along. */
    val notDownloadedSummary: String? = null,
    /** Working with no total to measure against: motion, not a number (OFF-03b). */
    val indeterminate: Boolean = false,
    val statusIsError: Boolean = false,
    /** The row's identity on the page: the entry's id, or "collection:{id}" for an album or playlist row. */
    val key: String = entry.id,
    /** Set on an album or playlist row, which stands for all its tracks; [entry] is its first track (its art, its Play). */
    val collection: OfflineCollection? = null,
    /** On an album or playlist row: its tracks are showing below it. */
    val open: Boolean = false,
    /** On an album or playlist row: every track it still holds is downloaded. */
    val collectionReady: Boolean = false,
    /** On a track row shown under its album or playlist: that collection's id. */
    val parent: String? = null,
    /** How far into it the viewer is, for the line every card wears. Null when not started or finished. */
    val watched: Float? = null
)

internal data class OfflineSections(
    val ready: List<OfflineRow>,
    val active: List<OfflineRow>,
    val failed: List<OfflineRow>,
    val usedBytes: Long,
    val capBytes: Long?
) {
    val isEmpty: Boolean get() = ready.isEmpty() && active.isEmpty() && failed.isEmpty()

    /** Top to bottom on both form factors: what needs the viewer comes first. */
    val ordered: List<Pair<String, List<OfflineRow>>>
        get() = listOf("Needs attention" to failed, "In progress" to active, "Ready to play" to ready).filter { it.second.isNotEmpty() }
}

internal const val OFFLINE_NEEDS_PASSWORD = "needs-password"
internal const val OFFLINE_PASSWORD_STATUS = "Waiting for your password"
internal const val OFFLINE_PASSWORD_REASON =
    "This server has Quick Connect off. Downloads need your password once, to get their own sign-in. It isn't saved."
internal const val OFFLINE_PASSWORD_FAILED = "Could not confirm your password. Check it and your connection, then try again."
internal const val OFFLINE_CARD_OUT = "On the SD card. Put it back to play this."

private fun offlineCardOut(job: OfflineJob) =
    if (job.phase == OfflinePhase.ready) OFFLINE_CARD_OUT else "Going to the SD card. Put it back to finish this."

internal val offlineRecoverableText
    get() = tr(
        "Your downloads couldn't be read, so they can't be changed. Nothing was deleted. Restarting Pictureshow may bring them back. " +
            "If a newer version saved them, update the app."
    )

/** Why a download that was asked for isn't there: its list can't be read, or its place couldn't be written. */
internal fun offlineNotStartedText(library: OfflineLibrary?): String = if (library?.recoverable == true) {
    offlineRecoverableText
} else {
    "The download didn't start, because this device couldn't save where to keep it. Free up some space and try again."
}

internal const val OFFLINE_UNREACHABLE_TEXT = app.pictureshow.core.HOME_UNREACHABLE_DOWNLOADS_TEXT

private fun OfflineJob.waitingForPassword() = phase == OfflinePhase.failed && failure == OFFLINE_NEEDS_PASSWORD

/** The engine's flag and a job's failure can disagree (a failed password attempt clears one, a restart the other); either one asks. */
internal fun OfflineLibrary.passwordNeeded(): Boolean = needsPassword || manifest.entries.any { it.job.waitingForPassword() }

/** Ready downloads this viewer can watch right now; an unreadable list promises nothing. */
internal fun OfflineLibrary?.hasReadyDownloads(): Boolean =
    this != null && !recoverable && manifest.entries.any { it.job.phase == OfflinePhase.ready }

/** Without what's on a memory card that is out, for whatever wants to play. */
internal fun OfflineLibrary.within(away: Set<String>?): OfflineLibrary = if (away.isNullOrEmpty()) {
    this
} else {
    copy(manifest = manifest.copy(entries = manifest.entries.filterNot { it.id in away }))
}

/** Home offers saved films whenever the server is out of reach, beside what the page still shows (HOME-09) or first without it. */
internal fun offlineHomeOffersDownloads(state: CatalogHomeState, library: OfflineLibrary?): Boolean =
    state.unreachable && library.hasReadyDownloads()

internal sealed interface OfflineFirstFocus {
    data object Password : OfflineFirstFocus

    data class Conflict(val itemId: String) : OfflineFirstFocus

    data class Row(val entryId: String, val action: OfflineAction) : OfflineFirstFocus

    data object Storage : OfflineFirstFocus
}

/** What OK does on arrival. Never a step that spends metered data, and never Delete while something else is on offer. */
private fun OfflineRow.primaryAction(): OfflineAction? =
    actions.firstOrNull { it != OfflineAction.AllowCellular && it != OfflineAction.Delete } ?: actions.firstOrNull()

/** A notice about the viewer's place comes before the list: it's the first thing on the page, and its OK is the answer. */
internal fun offlineFirstFocus(
    passwordNeeded: Boolean,
    sections: OfflineSections,
    conflicts: Collection<String> = emptyList()
): OfflineFirstFocus {
    if (passwordNeeded) return OfflineFirstFocus.Password
    conflicts.firstOrNull()?.let { return OfflineFirstFocus.Conflict(it) }
    val row = sections.ordered.flatMap { it.second }.firstOrNull { it.primaryAction() != null } ?: return OfflineFirstFocus.Storage
    return OfflineFirstFocus.Row(row.key, requireNotNull(row.primaryAction()))
}

/** The row that takes a deleted row's place, else the one above it, else the top of the page. Rows with nothing to press don't count. */
internal fun offlineFocusAfterDelete(sections: OfflineSections, deleted: String): OfflineFirstFocus {
    val rows = sections.ordered.flatMap { it.second }
    val at = rows.indexOfFirst { it.key == deleted }
    val row = rows.drop(at + 1).firstOrNull { it.primaryAction() != null }
        ?: rows.take(at.coerceAtLeast(0)).lastOrNull { it.primaryAction() != null }
        ?: return OfflineFirstFocus.Storage
    return OfflineFirstFocus.Row(row.key, requireNotNull(row.primaryAction()))
}

/** Where a row sits among the list's section headings and rows, which is how the list finds one that isn't on screen yet. */
internal fun offlineRowPosition(sections: OfflineSections, entryId: String): Int? {
    var position = 0
    sections.ordered.forEach { (_, rows) ->
        position++
        val at = rows.indexOfFirst { it.key == entryId }
        if (at >= 0) return position + at
        position += rows.size
    }
    return null
}

/** Waiting for storage has its answer one screen away. */
internal fun offlineOffersStorage(job: OfflineJob): Boolean = job.phase == OfflinePhase.waitingStorage

/** The current limit is always a choice, even one no step offers, so what's set is visible and there's a way back to it. */
internal fun offlineCapChoices(steps: List<Long>, current: Long?): List<Long> = (steps + listOfNotNull(current)).distinct().sorted()

private fun joinLanguages(names: List<String>): String = when (names.size) {
    0 -> ""
    1 -> names.first()
    else -> names.dropLast(1).joinToString(", ") + " and " + names.last()
}

private fun OfflineTrack.languageName(): String? = language?.let(::trackLanguage)?.takeIf { !it.equals(language, ignoreCase = true) }

private fun trackGroup(tracks: List<OfflineTrack>, words: String, oneTrack: String): String? {
    if (tracks.isEmpty()) return null
    val names = tracks.mapNotNull { it.languageName() }.distinct()
    val unnamed = tracks.count { it.languageName() == null }
    return when {
        names.isEmpty() -> "$unnamed $oneTrack track" + if (unnamed == 1) "" else "s"
        unnamed > 0 -> joinLanguages(names + "other") + " $words"
        else -> joinLanguages(names) + " $words"
    }
}

/** "Not downloaded: Spanish audio; English, Spanish and French subtitles". Each language once, in words a viewer knows. */
internal fun offlineNotDownloadedSummary(tracks: List<OfflineTrack>): String? {
    val missing = tracks.filter { !it.available }
    val groups = listOfNotNull(
        trackGroup(missing.filter { it.type == "audio" }, "audio", "audio"),
        trackGroup(missing.filter { it.type != "audio" }, "subtitles", "subtitle")
    )
    return groups.takeIf { it.isNotEmpty() }?.joinToString("; ", prefix = "Not downloaded: ")
}

internal fun offlineBytes(bytes: Long): String {
    val kib = 1024.0
    return when {
        bytes >= kib * kib * kib -> tr("{size} GB", "size" to java.text.DecimalFormat("0.#").format(bytes / (kib * kib * kib)))
        bytes >= kib * kib -> tr("{size} MB", "size" to (bytes / (kib * kib)).roundToInt())
        bytes >= kib -> tr("{size} KB", "size" to (bytes / kib).roundToInt())
        else -> tr("{size} bytes", "size" to bytes)
    }
}

internal fun offlinePresetLabel(preset: OfflinePreset): String = when (preset) {
    OfflinePreset.original -> "Original"
    OfflinePreset.video720 -> "Compatible, up to 720p"
    OfflinePreset.video1080 -> "Compatible, up to 1080p"
    OfflinePreset.audio128 -> "Compatible audio, 128 kbps"
    OfflinePreset.audio256 -> "Compatible audio, 256 kbps"
}

internal fun offlinePresetUnavailable(reason: String?): String = when (reason) {
    "denied" -> "Your account can't download this."
    "no-conversion-right" -> "Your account isn't allowed to use conversion."
    "not-qualified" -> "Conversion hasn't passed its checks on this server version."
    "live" -> "Live streams have no end to download."
    "recording-incomplete" -> "Only finished recordings can be downloaded."
    "wrong-media" -> "Not available for this kind of media."
    else -> "Not available."
}

private fun failureText(reason: String?): String = when (reason) {
    OFFLINE_NEEDS_PASSWORD -> OFFLINE_PASSWORD_STATUS
    "denied", "unauthorized" -> "The server no longer lets this account download it."
    "not-indexable", "no-body" -> "The server's copy couldn't be saved in a playable form."
    "length", "hash", "truncated", "overrun" -> "The file arrived damaged and couldn't be verified."
    "source-changed" -> "The file changed on the server during the download."
    "wrong-viewer" -> "The server answered for a different account."
    "revocation-pending" -> "Still cleaning up an old sign-in. Try again when the server is reachable."
    "network" -> "The connection kept dropping."
    "internal" -> "Something went wrong with this download. Try again."
    "gone" -> "The server no longer has this file."
    "recording-incomplete" -> "This recording is not finished. Download it after recording completes."
    "short" -> "The server's conversion ended early. Try again, or choose another quality."
    else -> "The download stopped."
}

internal fun offlineStatus(
    job: OfflineJob,
    progress: OfflineLiveProgress?,
    wifiOnly: Boolean,
    network: OfflineNetwork,
    committed: Long,
    tv: Boolean = false
): String = when (job.phase) {
    OfflinePhase.queued -> "Queued"
    OfflinePhase.waitingNetwork -> when {
        network == OfflineNetwork.metered && wifiOnly && !job.cellularAllowed ->
            if (tv) "Waiting for Wi-Fi or Ethernet" else "Waiting for Wi-Fi"
        // Only what's true: a booked restart is best effort, so this promises nothing about a closed app.
        else -> "Waiting for a connection. It resumes once you're connected and Pictureshow is open."
    }
    OfflinePhase.waitingStorage -> "Waiting for storage. Free up space or raise your limit."
    OfflinePhase.preparing -> "Preparing"
    OfflinePhase.transferring -> when {
        progress == null -> "Starting"
        progress.total != null && progress.total > 0 ->
            "${(progress.received * 100 / progress.total).coerceIn(0, 100)}% of ${offlineBytes(progress.total)}"
        // No total: only what's true (OFF-03b).
        else -> "${offlineBytes(progress.received)} received. The server is converting; final size isn't known."
    }
    OfflinePhase.verifying -> "Checking the download"
    OfflinePhase.ready -> offlineBytes(committed)
    OfflinePhase.paused -> if (job.pausedByCap) "Paused: over your storage limit" else "Paused"
    OfflinePhase.failed -> failureText(job.failure)
    OfflinePhase.missing -> "The file is gone from this device."
    OfflinePhase.deleting -> "Removing"
}

internal fun offlineActions(job: OfflineJob, wifiOnly: Boolean, network: OfflineNetwork): List<OfflineAction> = when (job.phase) {
    OfflinePhase.ready -> listOf(OfflineAction.Play, OfflineAction.Delete)
    OfflinePhase.paused -> listOf(OfflineAction.Resume, OfflineAction.Delete)
    // Retry can't work without the password; the form above the list retries these itself.
    OfflinePhase.failed ->
        if (job.waitingForPassword()) listOf(OfflineAction.Delete) else listOf(OfflineAction.Retry, OfflineAction.Delete)
    OfflinePhase.missing -> listOf(OfflineAction.Redownload, OfflineAction.Delete)
    OfflinePhase.waitingNetwork -> listOfNotNull(
        // The override only helps on the connection it overrides for.
        OfflineAction.AllowCellular.takeIf { wifiOnly && !job.cellularAllowed && network == OfflineNetwork.metered },
        OfflineAction.Pause,
        OfflineAction.Delete
    )
    OfflinePhase.deleting -> emptyList()
    else -> listOf(OfflineAction.Pause, OfflineAction.Delete)
}

internal fun offlineIndeterminate(job: OfflineJob, progress: OfflineLiveProgress?): Boolean = when (job.phase) {
    OfflinePhase.preparing, OfflinePhase.verifying -> true
    OfflinePhase.transferring -> progress?.total?.takeIf { it > 0 } == null
    else -> false
}

/** Waiting for a password is a question, not a failure; the form asks it. */
internal fun offlineStatusIsError(job: OfflineJob): Boolean =
    (job.phase == OfflinePhase.failed && !job.waitingForPassword()) || job.phase == OfflinePhase.missing

internal fun offlineSubtitle(entry: OfflineEntry): String? {
    val labels = entry.labels
    if (entry.kind == OfflineMediaKind.audio) {
        return listOfNotNull(labels.artist, labels.album, offlinePresetLabel(entry.preset)).joinToString(" · ").ifEmpty { null }
    }
    // CAT-02b: the one episode code (a special, a season or episode alone, nothing for a dated episode).
    val place = app.pictureshow.core.episodeCode(labels.seasonNumber, labels.episodeNumber) ?: labels.year?.toString()
    return listOfNotNull(labels.seriesName, place, offlinePresetLabel(entry.preset)).joinToString(" · ").ifEmpty { null }
}

/** A video that's ready and part-watched, as a fraction. A song has no such line anywhere else either. */
internal fun offlineWatchedFraction(entry: OfflineEntry, placeTicks: Long?): Float? {
    val runtime = entry.runtimeTicks ?: return null
    if (entry.kind == OfflineMediaKind.audio || entry.job.phase != OfflinePhase.ready || runtime <= 0) return null
    return placeTicks?.takeIf { it > 0 }?.let { (it.toFloat() / runtime).coerceAtMost(1f) }
}

internal fun offlineSections(
    library: OfflineLibrary,
    network: OfflineNetwork,
    tv: Boolean = false,
    /** Albums and playlists whose tracks show below their row. */
    open: Set<String> = emptySet(),
    /** Where the next local viewing of each item starts, in ticks. */
    places: Map<String, Long> = emptyMap(),
    /** Downloads on a memory card that isn't in the device. */
    away: Set<String> = emptySet()
): OfflineSections {
    val manifest: OfflineManifest = library.manifest
    fun row(entry: OfflineEntry, parent: String? = null): OfflineRow {
        val live = library.progress[entry.id]
        val out = entry.id in away
        return OfflineRow(
            entry,
            entry.labels.title,
            offlineSubtitle(entry),
            if (out) offlineCardOut(entry.job) else offlineStatus(entry.job, live, manifest.wifiOnly, network, entry.committedBytes(), tv),
            live?.total?.takeIf {
                it > 0 && entry.job.phase == OfflinePhase.transferring
            }?.let { (live.received.toFloat() / it).coerceIn(0f, 1f) },
            if (out) listOf(OfflineAction.Delete) else offlineActions(entry.job, manifest.wifiOnly, network),
            entry.tracks.filter { !it.available }.map { "${it.label} (${it.type})" },
            offlineNotDownloadedSummary(entry.tracks),
            offlineIndeterminate(entry.job, live),
            offlineStatusIsError(entry.job),
            key = if (parent == null) entry.id else "$parent:${entry.id}",
            parent = parent,
            watched = offlineWatchedFraction(entry, places[entry.itemId])
        )
    }
    val sorted = manifest.entries.sortedBy { it.createdSequence }
    // MUS-10: one row per album or playlist; it lists every track it holds, so a track two of them share shows under both.
    val tracksByItem = sorted.filter { it.kind == OfflineMediaKind.audio }.associateBy { it.itemId }
    val grouped = manifest.collections.associate { collection ->
        collection.id to collection.itemIds.distinct().mapNotNull { tracksByItem[it] }
    }.filterValues { it.isNotEmpty() }
    val collections = manifest.collections.associateBy { it.id }
    val inGroup = grouped.values.flatten().map { it.id }.toSet()
    val needsAttention = setOf(OfflinePhase.failed, OfflinePhase.missing)
    val units = mutableListOf<Triple<Long, String, List<OfflineRow>>>()
    sorted.filter { it.id !in inGroup }.forEach { entry ->
        val phase = entry.job.phase
        val section = when {
            phase == OfflinePhase.ready -> "ready"
            phase in needsAttention -> "failed"
            else -> "active"
        }
        units += Triple(entry.createdSequence, section, listOf(row(entry)))
    }
    grouped.forEach { (collectionId, entries) ->
        val collection = collections.getValue(collectionId)
        val progress = manifest.collectionProgress(collectionId) ?: return@forEach
        val ordered = entries
        val saved = ordered.filter { it.job.phase == OfflinePhase.ready }
        val here = saved.filterNot { it.id in away }
        val out = saved.size - here.size
        val first = here.firstOrNull() ?: saved.firstOrNull() ?: ordered.first()
        val status = musicDownloadStatus(library, collectionId, network, tv)
        val ready = progress.phase == "ready"
        val isOpen = collectionId in open
        val kind = if (collection.kind == OfflineCollectionKind.album) "Album" else "Playlist"
        val head = OfflineRow(
            first,
            collection.title,
            listOfNotNull(collection.artist, kind).joinToString(" · "),
            if (out > 0) {
                // As its songs say: what's on a card that is out can't play from here.
                if (here.isEmpty()) OFFLINE_CARD_OUT else "$out of ${progress.tracks} tracks are on the SD card. Put it back to play them."
            } else if (ready) {
                val count = if (progress.absent > 0) "${progress.ready} of ${progress.tracks}" else "${progress.ready}"
                "$count track${if (progress.tracks == 1) "" else "s"} · ${offlineBytes(progress.readyBytes)}"
            } else {
                status?.text ?: "${progress.ready} of ${progress.tracks} tracks"
            },
            status?.fraction,
            listOfNotNull(OfflineAction.Play.takeIf { here.isNotEmpty() }, OfflineAction.Tracks, OfflineAction.Delete),
            emptyList(),
            statusIsError = progress.phase == "failed",
            key = "collection:$collectionId",
            collection = collection,
            open = isOpen,
            collectionReady = ready
        )
        val section = when (progress.phase) {
            "ready" -> "ready"
            "failed" -> "failed"
            else -> "active"
        }
        val tracks = if (isOpen) ordered.map { row(it, collectionId) } else emptyList()
        // In the list where the viewer downloaded it, as a film sits where it was downloaded.
        units += Triple(collection.createdSequence, section, listOf(head) + tracks)
    }
    units.sortBy { it.first }
    fun section(name: String) = units.filter { it.second == name }.flatMap { it.third }
    return OfflineSections(
        ready = section("ready"),
        active = section("active"),
        failed = section("failed"),
        usedBytes = manifest.budget.usedBytes,
        capBytes = manifest.budget.capBytes
    )
}

/** Cap steps, offered up to what the device can actually hold. */
internal fun offlineCapSteps(totalBytes: Long?): List<Long> {
    val steps = app.pictureshow.core.offline.OFFLINE_CAP_STEPS
    return if (totalBytes == null) steps else steps.filter { it <= totalBytes }.ifEmpty { listOf(totalBytes / 2) }
}

/** The whole preview for one download request: scope, quality, tracks and size. */
internal data class OfflinePreview(
    val title: String,
    val items: List<OfflineApiItem>,
    val choices: List<OfflinePresetChoice>,
    val policy: OfflinePolicy
)

internal sealed interface OfflinePreviewState {
    data object Loading : OfflinePreviewState

    data class Unavailable(val message: String) : OfflinePreviewState

    data class Ready(val preview: OfflinePreview) : OfflinePreviewState
}

/** One quality's size for its row: exact when the server knows every file's size, an estimate otherwise. */
internal fun offlineChoiceSize(choice: OfflinePresetChoice): String? = choice.estimateBytes?.takeIf { it > 0 }?.let {
    if (choice.exactSize) offlineBytes(it) else "About ${offlineBytes(it)}"
}

/** Size text: exact only when every item's size is exact. */
internal fun offlineSizeText(items: List<OfflineApiItem>, preset: OfflinePreset, estimate: (OfflineApiItem) -> Long?): String {
    val selection = offlineSelect(items.map(OfflineApiItem::candidate), preset)
    val count = selection.itemIds.size
    val countText = if (count == 1) "1 item" else "$count items"
    if (preset == OfflinePreset.original) {
        return when {
            selection.unknownCount == count -> "$countText. Size not known."
            selection.unknownCount > 0 -> "$countText. At least ${offlineBytes(
                selection.knownBytes
            )}, ${selection.unknownCount} of unknown size."
            else -> "$countText, ${offlineBytes(selection.knownBytes)}"
        }
    }
    val known = items.mapNotNull(estimate)
    return if (known.isEmpty()) "$countText. Size not known." else "$countText, about ${offlineBytes(known.sum())} (estimate)"
}

internal fun offlinePreviewChoices(policy: OfflinePolicy, items: List<OfflineApiItem>): List<OfflinePresetChoice> {
    val first = items.firstOrNull() ?: return emptyList()
    // A season is as downloadable as each of its items; a mixed season still lists what it can.
    val all = items.map { offlinePresets(policy, it.candidate(), OFFLINE_QUALIFIED_PRESETS) }
    return offlinePresets(policy, first.candidate(), OFFLINE_QUALIFIED_PRESETS).map { choice ->
        val each = all.mapNotNull { list -> list.firstOrNull { it.preset == choice.preset } }
        val available = each.any { it.available }
        choice.copy(
            available = available,
            reason = if (available) null else each.firstOrNull()?.reason,
            estimateBytes = each.mapNotNull { it.estimateBytes }.takeIf { it.isNotEmpty() }?.sum(),
            exactSize = each.all { it.exactSize }
        )
    }.filter { it.preset != OfflinePreset.audio128 && it.preset != OfflinePreset.audio256 }
}

/** Loads what a preview needs; the failure text is what the viewer sees. */
internal suspend fun offlineLoadPreview(
    api: OfflineApi,
    account: Account,
    itemId: String,
    seriesId: String?,
    seasonId: String?,
    title: String
): OfflinePreviewState = try {
    val policy = api.policy(account)
    val items = if (seriesId != null &&
        seasonId != null
    ) {
        api.seasonEpisodes(account, seriesId, seasonId)
    } else {
        listOf(api.item(account, itemId))
    }
    if (items.isEmpty()) {
        OfflinePreviewState.Unavailable("Nothing here to download.")
    } else {
        OfflinePreviewState.Ready(OfflinePreview(title, items, offlinePreviewChoices(policy, items), policy))
    }
} catch (e: java.io.IOException) {
    OfflinePreviewState.Unavailable("Can't reach the server. Downloads need it to start; you can still watch what's already saved.")
}
