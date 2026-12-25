/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import app.pictureshow.core.Account
import app.pictureshow.core.ClientResult
import app.pictureshow.core.MediaItem
import app.pictureshow.core.playback.FRESH_START_TIMEOUT_MS
import app.pictureshow.core.playback.PlayChoice
import app.pictureshow.core.playback.PlayChoices
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/** PLAY-65: the version, audio and subtitles picked before playing, for one title and one viewer, on this device. */
class PlayChoiceStore(private val preferences: DataStore<Preferences>) {
    fun choice(account: Account, itemId: String): Flow<PlayChoice?> =
        preferences.data.map { decode(it[CHOICES])[key(account, itemId)] }.distinctUntilChanged()

    suspend fun read(account: Account, itemId: String): PlayChoice? = choice(account, itemId).first()

    /** Null goes back to the usual rules. The newest [LIMIT] titles are kept. */
    suspend fun save(account: Account, itemId: String, choice: PlayChoice?) {
        preferences.edit { data ->
            val all = LinkedHashMap(decode(data[CHOICES]))
            all.remove(key(account, itemId))
            choice?.let { all[key(account, itemId)] = it }
            while (all.size > LIMIT) all.remove(all.keys.first())
            data[CHOICES] = Json.encodeToString(all.toMap())
        }
    }

    private fun key(account: Account, itemId: String) = "${account.key}|$itemId"

    private fun decode(raw: String?): Map<String, PlayChoice> =
        raw?.let { runCatching { json.decodeFromString<Map<String, PlayChoice>>(it) }.getOrNull() }.orEmpty()

    private companion object {
        const val LIMIT = 200
        val CHOICES = stringPreferencesKey("play_choices")
        val json = Json { ignoreUnknownKeys = true }
    }
}

/** What a viewing opens with when its file is settled before it starts. */
internal class ChosenOpening(
    /** Null leaves the file to the server. */
    val tracks: PlaybackStartTracks?,
    /** Where a resume starts; null is the title's own place, read at the press (PLAY-62). */
    val startMs: Long?,
    /** The viewer's own choice, null when only the version was worked out. */
    val saved: PlayChoice?
)

/**
 * What this title opens with, checked against the files it has now: the viewer's choice, or for a resume with several
 * versions the one the server will pick, because each may have a place of its own. Null plays as usual. When the check
 * itself can't be made a choice stands as it was saved, and a version the server no longer has then says so instead of
 * another file starting in its place.
 */
internal suspend fun chosenOpening(
    account: Account,
    catalog: CatalogSession,
    item: MediaItem,
    store: PlayChoiceStore,
    /** The place the page showed. It is that of the version it named, so it stands when that version's can't be read. */
    pageStartMs: Long,
    resumes: Boolean,
    timeoutMs: Long = FRESH_START_TIMEOUT_MS,
    /** The version the server picks for this device, by ID, as the page asked. */
    opens: suspend (MediaItem) -> String?
): ChosenOpening? {
    val saved = store.read(account, item.id)
    if (saved == null && (!resumes || item.mediaSources.size == 1)) return null
    suspend fun <T> soon(read: suspend () -> T?): T? = try {
        withTimeoutOrNull(timeoutMs) { read() }
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        null
    }
    suspend fun read(id: String): MediaItem? = soon { (catalog.call(account) { this.item(account, id) } as? ClientResult.Success)?.value }
    val now = read(item.id)
    suspend fun startMs(version: String): Long? {
        if (version == item.id) return null
        val own = if (now == null) null else read(version)
        return PlayChoices.start(pageStartMs * 10_000, now?.userData, own?.userData) / 10_000
    }
    val choice = saved?.let { if (now == null || now.mediaSources.isEmpty()) it else PlayChoices.resolve(it, now.mediaSources) }
    if (choice != null) {
        PlaybackDiagnostics.write("play-choice item=${item.id} audio=${choice.audioIndex} subtitle=${choice.subtitleIndex}")
        return ChosenOpening(
            PlaybackStartTracks(choice.sourceId, choice.audioIndex, choice.subtitleIndex, choice.audioPicked, choice.subtitlePicked),
            if (resumes) startMs(choice.sourceId) else null,
            choice
        )
    }
    if (saved != null) PlaybackDiagnostics.write("play-choice item=${item.id} version-gone")
    val versions = PlayChoices.choosable(now?.mediaSources.orEmpty())
    if (!resumes || now == null || versions.size < 2) return null
    val version = soon { opens(now.copy(mediaSources = versions)) } ?: return ChosenOpening(null, pageStartMs, null)
    PlaybackDiagnostics.write("play-choice item=${item.id} version=automatic")
    return ChosenOpening(PlaybackStartTracks(version, null, null), startMs(version), null)
}
