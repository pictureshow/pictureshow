/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import app.pictureshow.core.Account
import app.pictureshow.core.commas
import app.pictureshow.core.decimal
import app.pictureshow.core.listed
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
import app.pictureshow.core.remark
import app.pictureshow.core.tr
import app.pictureshow.core.trIn
import app.pictureshow.core.trn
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
    val ordered: List<Pair<OfflineSection, List<OfflineRow>>>
        get() = listOf(OfflineSection.Failed to failed, OfflineSection.Active to active, OfflineSection.Ready to ready)
            .filter { it.second.isNotEmpty() }
}

internal enum class OfflineSection {
    Failed,
    Active,
    Ready;

    val title: String
        get() = when (this) {
            Failed -> tr("Needs attention")
            // For translators: the heading over the downloads that are running or waiting.
            Active -> trIn("downloads", "In progress")
            Ready -> tr("Ready to play")
        }
}

internal const val OFFLINE_NEEDS_PASSWORD = "needs-password"
internal val OFFLINE_PASSWORD_STATUS get() = tr("Waiting for your password")
internal val OFFLINE_PASSWORD_REASON
    get() = tr("This server has Quick Connect off. Downloads need your password once, to get their own sign-in. It isn't saved.")
internal val OFFLINE_PASSWORD_FAILED get() = tr("Could not confirm your password. Check it and your connection, then try again.")
internal val OFFLINE_CARD_OUT get() = tr("On the SD card. Put it back to play this.")

/** What a download is saved with when this device may not play its original. */
internal const val OFFLINE_MAY_NOT_PLAY = "may-not-play"

/** A download's saved warning, in words. It has only ever had this one, which older versions saved as an English sentence. */
internal fun offlineWarningText(saved: String?): String? = saved?.let {
    tr("This device may not play the original without the server converting it. It might not play once you're offline.")
}

/** A track the server doesn't describe is saved under a numbered English name; it is said here. */
internal fun OfflineTrack.shownLabel(): String =
    if (label == offlineUnnamedTrack(serverIndex)) tr("Track {number}", "number" to serverIndex) else label

// Not shown: what is saved; shownLabel says it.
internal fun offlineUnnamedTrack(index: Int): String = "Track $index"

private fun offlineCardOut(job: OfflineJob) =
    if (job.phase == OfflinePhase.ready) OFFLINE_CARD_OUT else tr("Going to the SD card. Put it back to finish this.")

internal val offlineRecoverableText
    get() = tr(
        "Your downloads couldn't be read, so they can't be changed. Nothing was deleted. Restarting Pictureshow may bring them back. " +
            "If a newer version saved them, update the app."
    )

/** Why a download that was asked for isn't there: its list can't be read, or its place couldn't be written. */
internal fun offlineNotStartedText(library: OfflineLibrary?): String = if (library?.recoverable == true) {
    offlineRecoverableText
} else {
    tr("The download didn't start, because this device couldn't save where to keep it. Free up some space and try again.")
}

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

private fun OfflineTrack.languageName(): String? = language?.let(::trackLanguage)?.takeIf { !it.equals(language, ignoreCase = true) }

/** The languages of [tracks], each once, and how many tracks have none that is known. */
private fun languagesOf(tracks: List<OfflineTrack>): Pair<List<String>, Int> =
    tracks.mapNotNull { it.languageName() }.distinct() to tracks.count { it.languageName() == null }

private fun audioNotDownloaded(tracks: List<OfflineTrack>): String? {
    val (languages, unnamed) = languagesOf(tracks)
    return when {
        tracks.isEmpty() -> null
        languages.isEmpty() -> trn(unnamed, "{n} audio track", "{n} audio tracks")
        // For translators: "Spanish, French and other audio". {languages} may hold several.
        unnamed > 0 -> tr("{languages} and other audio", "languages" to commas(languages))
        // For translators: "Spanish and French audio". {languages} may hold several.
        else -> tr("{languages} audio", "languages" to listed(languages))
    }
}

private fun subtitlesNotDownloaded(tracks: List<OfflineTrack>): String? {
    val (languages, unnamed) = languagesOf(tracks)
    return when {
        tracks.isEmpty() -> null
        languages.isEmpty() -> trn(unnamed, "{n} subtitle track", "{n} subtitle tracks")
        // For translators: "Spanish, French and other subtitles". {languages} may hold several.
        unnamed > 0 -> tr("{languages} and other subtitles", "languages" to commas(languages))
        // For translators: "Spanish and French subtitles". {languages} may hold several.
        else -> tr("{languages} subtitles", "languages" to listed(languages))
    }
}

private fun semicolons(some: String, next: String): String =
    // For translators: two groups after each other: "Spanish audio; French subtitles".
    tr("{some}; {next}", "some" to some, "next" to next)

/** "Not downloaded: Spanish audio; English, Spanish and French subtitles". Each language once, in words a viewer knows. */
internal fun offlineNotDownloadedSummary(tracks: List<OfflineTrack>): String? {
    val (audio, subtitles) = tracks.filter { !it.available }.partition { it.type == "audio" }
    val groups = listOfNotNull(audioNotDownloaded(audio), subtitlesNotDownloaded(subtitles))
    // For translators: {tracks} is "Spanish audio; French subtitles", or one of the two.
    return groups.takeIf { it.isNotEmpty() }?.let { tr("Not downloaded: {tracks}", "tracks" to it.reduce(::semicolons)) }
}

internal fun offlineBytes(bytes: Long): String {
    val kib = 1024.0
    return when {
        bytes >= kib * kib * kib -> tr("{size} GB", "size" to decimal(bytes / (kib * kib * kib), 1))
        bytes >= kib * kib -> tr("{size} MB", "size" to (bytes / (kib * kib)).roundToInt())
        bytes >= kib -> tr("{size} KB", "size" to (bytes / kib).roundToInt())
        else -> tr("{size} bytes", "size" to bytes)
    }
}

internal fun offlinePresetLabel(preset: OfflinePreset): String = when (preset) {
    // For translators: a download's quality: the file as it is on the server.
    OfflinePreset.original -> tr("Original")
    OfflinePreset.video720 -> tr("Compatible, up to 720p")
    OfflinePreset.video1080 -> tr("Compatible, up to 1080p")
    OfflinePreset.audio128 -> tr("Compatible audio, 128 kbps")
    OfflinePreset.audio256 -> tr("Compatible audio, 256 kbps")
}

internal fun offlinePresetUnavailable(reason: String?): String = when (reason) {
    "denied" -> tr("Your account can't download this.")
    "no-conversion-right" -> tr("Your account isn't allowed to use conversion.")
    "not-qualified" -> tr("Conversion hasn't passed its checks on this server version.")
    "live" -> tr("Live streams have no end to download.")
    "recording-incomplete" -> tr("Only finished recordings can be downloaded.")
    "wrong-media" -> tr("Not available for this kind of media.")
    else -> tr("Not available.")
}

private fun failureText(reason: String?): String = when (reason) {
    OFFLINE_NEEDS_PASSWORD -> OFFLINE_PASSWORD_STATUS
    "denied", "unauthorized" -> tr("The server no longer lets this account download it.")
    "not-indexable", "no-body" -> tr("The server's copy couldn't be saved in a playable form.")
    "length", "hash", "truncated", "overrun" -> tr("The file arrived damaged and couldn't be verified.")
    "source-changed" -> tr("The file changed on the server during the download.")
    "wrong-viewer" -> tr("The server answered for a different account.")
    "revocation-pending" -> tr("Still cleaning up an old sign-in. Try again when the server is reachable.")
    "network" -> tr("The connection kept dropping.")
    "internal" -> tr("Something went wrong with this download. Try again.")
    "gone" -> tr("The server no longer has this file.")
    "recording-incomplete" -> tr("This recording is not finished. Download it after recording completes.")
    "short" -> tr("The server's conversion ended early. Try again, or choose another quality.")
    else -> tr("The download stopped.")
}

internal fun offlineStatus(
    job: OfflineJob,
    progress: OfflineLiveProgress?,
    wifiOnly: Boolean,
    network: OfflineNetwork,
    committed: Long,
    tv: Boolean = false
): String = when (job.phase) {
    OfflinePhase.queued -> tr("Queued")
    OfflinePhase.waitingNetwork -> when {
        network == OfflineNetwork.metered && wifiOnly && !job.cellularAllowed ->
            if (tv) tr("Waiting for Wi-Fi or Ethernet") else tr("Waiting for Wi-Fi")
        // Only what's true: a booked restart is best effort, so this promises nothing about a closed app.
        else -> tr("Waiting for a connection. It resumes once you're connected and Pictureshow is open.")
    }
    OfflinePhase.waitingStorage -> tr("Waiting for storage. Free up space or raise your limit.")
    OfflinePhase.preparing -> tr("Preparing")
    OfflinePhase.transferring -> when {
        progress == null -> tr("Starting")
        progress.total != null && progress.total > 0 ->
            tr(
                "{percent}% of {size}",
                "percent" to (progress.received * 100 / progress.total).coerceIn(0, 100),
                "size" to offlineBytes(progress.total)
            )
        // No total: only what's true (OFF-03b).
        else -> tr("{size} received. The server is converting; final size isn't known.", "size" to offlineBytes(progress.received))
    }
    OfflinePhase.verifying -> tr("Checking the download")
    OfflinePhase.ready -> offlineBytes(committed)
    OfflinePhase.paused -> if (job.pausedByCap) tr("Paused: over your storage limit") else tr("Paused")
    OfflinePhase.failed -> failureText(job.failure)
    OfflinePhase.missing -> tr("The file is gone from this device.")
    OfflinePhase.deleting -> tr("Removing")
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

private fun savedTracks(ready: Int, all: Int): String {
    // For translators: {n} is all the tracks, {ready} those that are downloaded.
    return trn(all, "{ready} of {n} track", "{ready} of {n} tracks", "ready" to ready)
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
        val kind = if (collection.kind == OfflineCollectionKind.album) tr("Album") else tr("Playlist")
        val head = OfflineRow(
            first,
            collection.title,
            listOfNotNull(collection.artist, kind).joinToString(" · "),
            if (out > 0) {
                // As its songs say: what's on a card that is out can't play from here.
                if (here.isEmpty()) {
                    OFFLINE_CARD_OUT
                } else {
                    trn(
                        progress.tracks,
                        "{out} of {n} track is on the SD card. Put it back to play them.",
                        "{out} of {n} tracks are on the SD card. Put it back to play them.",
                        "out" to out
                    )
                }
            } else if (ready) {
                val count = if (progress.absent > 0) {
                    savedTracks(progress.ready, progress.tracks)
                } else {
                    trn(progress.ready, "{n} track", "{n} tracks")
                }
                count + " · " + offlineBytes(progress.readyBytes)
            } else {
                status?.text ?: savedTracks(progress.ready, progress.tracks)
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
    if (choice.exactSize) offlineBytes(it) else tr("About {size}", "size" to offlineBytes(it))
}

/** Size text: exact only when every item's size is exact. */
internal fun offlineSizeText(items: List<OfflineApiItem>, preset: OfflinePreset, estimate: (OfflineApiItem) -> Long?): String {
    val selection = offlineSelect(items.map(OfflineApiItem::candidate), preset)
    val count = selection.itemIds.size
    val countText = trn(count, "{n} item", "{n} items")
    if (preset == OfflinePreset.original) {
        return when {
            selection.unknownCount == count -> remark(countText, tr("Size not known."))
            selection.unknownCount > 0 -> remark(
                countText,
                trn(
                    selection.unknownCount,
                    "At least {size}, {n} of unknown size.",
                    "At least {size}, {n} of unknown size.",
                    "size" to offlineBytes(selection.knownBytes)
                )
            )
            else -> commas(listOf(countText, offlineBytes(selection.knownBytes)))
        }
    }
    val known = items.mapNotNull(estimate)
    if (known.isEmpty()) return remark(countText, tr("Size not known."))
    // For translators: follows "3 items, ".
    return commas(listOf(countText, tr("about {size} (estimate)", "size" to offlineBytes(known.sum()))))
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
        OfflinePreviewState.Unavailable(tr("Nothing here to download."))
    } else {
        OfflinePreviewState.Ready(OfflinePreview(title, items, offlinePreviewChoices(policy, items), policy))
    }
} catch (e: java.io.IOException) {
    OfflinePreviewState.Unavailable(tr("Can't reach the server. Downloads need it to start; you can still watch what's already saved."))
}
