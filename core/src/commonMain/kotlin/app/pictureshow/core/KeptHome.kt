/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.core

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** The first line of a kept Home. Raised whenever [KeptHome] or what it holds changes shape: a Home kept by another format is ignored once. */
const val KEPT_HOME_FORMAT = 1

private const val KEPT_ROWS = 6
private const val KEPT_CARDS = 12

/** Continue watching is the row a viewer walks along first, so more of it is there from the start. */
private const val KEPT_WATCHING_CARDS = 24

/**
 * HOME-31: what Home showed last, kept on this device for one viewer so the next launch opens on it while the normal
 * reads run. A screenful or two, never the whole page, and nothing that could hold an address or a credential.
 */
@Serializable
data class KeptHome(
    /** [Account.key]: a file that turns up under another viewer's name is still not theirs. */
    val viewer: String,
    val rows: List<HomeRow>,
    val libraries: List<MediaItem> = emptyList(),
    val railLibraries: List<MediaItem> = emptyList(),
    /** HOME-05: a launch that opens on Libraries or a library goes there from here, not when the fresh Home lands. */
    val landing: String = "home",
    /** What Continue watching was ordered by, so the fresh read starts from the same order. */
    val evidence: HomeWatchingEvidence = HomeWatchingEvidence(),
    val liveTv: Boolean? = null,
    /** The language our own row titles and card lines are in. Kept before there was a choice, they are English. */
    val language: String = Words.ENGLISH
)

private val keptJson = Json {
    ignoreUnknownKeys = true
    encodeDefaults = false
}

/** Null when [rows] has nothing to open on. */
fun keptHome(
    account: Account,
    rows: List<HomeRow>,
    libraries: List<MediaItem>,
    railLibraries: List<MediaItem>,
    landing: String,
    evidence: HomeWatchingEvidence,
    liveTv: Boolean?
): KeptHome? {
    val shown = rows.filter { it.items.isNotEmpty() }.take(KEPT_ROWS).map { row ->
        val items = row.items.take(if (row.key in listOf("watching", "resume", "nextup")) KEPT_WATCHING_CARDS else KEPT_CARDS)
        val ids = items.map { it.id }.toSet()
        row.copy(
            items = items.map(MediaItem::asKept),
            captions = row.captions.filterKeys { it in ids },
            libraryNames = row.libraryNames.filterKeys { it in ids },
            heroItems = row.heroItems.filterKeys { it in ids }.mapValues { it.value.asKept() }
        )
    }
    if (shown.isEmpty()) return null
    return KeptHome(
        viewer = account.key,
        rows = shown,
        libraries = libraries.map(MediaItem::asKept),
        railLibraries = railLibraries.map(MediaItem::asKept),
        landing = landing,
        evidence = HomeWatchingEvidence(evidence.series.map(MediaItem::asEvidence), evidence.history.map(MediaItem::asEvidence)),
        liveTv = liveTv,
        language = Words.language
    )
}

/** Everything a card and the hero draw. File and stream details can carry addresses with a credential in them. */
private fun MediaItem.asKept() = copy(
    chapters = emptyList(),
    trickplay = emptyMap(),
    people = emptyList(),
    mediaStreams = emptyList(),
    mediaSources = emptyList(),
    remoteTrailers = emptyList()
)

/** Only what [customizedHome] compares. */
private fun MediaItem.asEvidence() = MediaItem(
    id = id,
    type = type,
    seriesId = seriesId,
    indexNumber = indexNumber,
    indexNumberEnd = indexNumberEnd,
    parentIndexNumber = parentIndexNumber,
    providerIds = providerIds,
    userData = userData
)

/** Null rather than a text that would put this viewer's token on disk, whatever field a server hid it in. */
fun encodeKeptHome(home: KeptHome, account: Account): String? {
    val body = keptJson.encodeToString(home)
    if (account.accessToken.isNotBlank() && account.accessToken in body) return null
    return "$KEPT_HOME_FORMAT\n$body"
}

/** Another format, another viewer, another language or a damaged file is no kept Home. */
fun decodeKeptHome(text: String, account: Account): KeptHome? {
    val format = text.substringBefore('\n', "").toIntOrNull()
    if (format != KEPT_HOME_FORMAT) return null
    return try {
        keptJson.decodeFromString<KeptHome>(text.substringAfter('\n'))
            .takeIf { it.viewer == account.key && it.rows.isNotEmpty() && it.language == Words.language }
    } catch (_: IllegalArgumentException) {
        null
    }
}
