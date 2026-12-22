/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.desktop

import app.pictureshow.core.*
import app.pictureshow.core.playback.*
import java.io.File
import java.util.Locale
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/** PLAY-65: the version, audio and subtitles picked before playing, for one title and one viewer, on this computer. */
class DesktopPlayChoices(private val file: File) {
    private val json = Json { ignoreUnknownKeys = true }
    private val mutable = MutableStateFlow(
        runCatching { json.decodeFromString<Map<String, PlayChoice>>(file.readText()) }.getOrDefault(emptyMap()))
    val all: StateFlow<Map<String, PlayChoice>> = mutable.asStateFlow()

    fun of(account: Account, itemId: String): PlayChoice? = mutable.value[key(account, itemId)]

    /** Shown at once, and on disk when this returns. Null goes back to the usual rules. The newest [LIMIT] titles are kept. */
    @Synchronized fun save(account: Account, itemId: String, choice: PlayChoice?) {
        val next = LinkedHashMap(mutable.value)
        next.remove(key(account, itemId))
        choice?.let { next[key(account, itemId)] = it }
        while (next.size > LIMIT) next.remove(next.keys.first())
        mutable.value = next
        atomicPrivateWrite(file, json.encodeToString(next.toMap()).toByteArray())
    }

    companion object {
        const val LIMIT = 200
        fun key(account: Account, itemId: String) = "${account.key}|$itemId"
    }
}

/** What a viewing opens with. */
internal class DesktopOpening(
    /** The viewer's own choice, checked against the files the title has now. */
    val choice: PlayChoice?,
    /** The file to ask for; null leaves it to the server. */
    val sourceId: String?,
    /** Where a resume starts, in ticks. */
    val ticks: Long
)

/** What this file plays by itself: the player's own rule for a freshly opened source. */
internal fun desktopUsual(source: MediaSourceInfo): PlayChoice = Locale.getDefault().language.let { language ->
    PlayChoices.of(source, openingAudioIndex(source, language), openingSubtitleIndex(source, language, null))
}

/** What the page shows Play will open. A kind of track the chosen file no longer has goes back to that file's own. */
internal fun desktopOpens(saved: PlayChoice?, sources: List<MediaSourceInfo>, usual: PlayChoice?): PlayChoice? {
    val chosen = saved?.let { PlayChoices.resolve(it, sources) } ?: return usual
    val file = sources.first { it.id == chosen.sourceId }
    val own = desktopUsual(file)
    return PlayChoices.of(file, chosen.audioIndex ?: own.audioIndex, chosen.subtitleIndex ?: own.subtitleIndex,
        chosen.versionPicked, chosen.audioPicked, chosen.subtitlePicked)
}
