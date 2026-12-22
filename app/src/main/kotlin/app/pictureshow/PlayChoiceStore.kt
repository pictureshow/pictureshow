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

/** What a saved choice opens: the file and tracks, and that version's own place where the server keeps one. */
internal class ChosenOpening(val tracks: PlaybackStartTracks, val positionTicks: Long?)

/**
 * The viewer's choice for this title, checked against the files it has now. Null plays as usual: nothing was picked, or the
 * picked version is gone from the server. When the check itself can't be made the choice stands as it was saved, and a
 * version the server no longer has then says so instead of another file starting in its place.
 */
internal suspend fun chosenOpening(
    account: Account,
    catalog: CatalogSession,
    item: MediaItem,
    store: PlayChoiceStore,
    timeoutMs: Long = FRESH_START_TIMEOUT_MS
): ChosenOpening? {
    val saved = store.read(account, item.id) ?: return null
    suspend fun read(id: String): MediaItem? = try {
        val answer = withTimeoutOrNull(timeoutMs) { catalog.call(account) { this.item(account, id) } }
        (answer as? ClientResult.Success)?.value
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        null
    }
    val now = read(item.id)
    val choice = if (now == null || now.mediaSources.isEmpty()) saved else PlayChoices.resolve(saved, now.mediaSources)
    if (choice == null) {
        PlaybackDiagnostics.write("play-choice item=${item.id} version-gone")
        return null
    }
    val version = if (now != null && choice.sourceId != item.id) read(choice.sourceId) else null
    PlaybackDiagnostics.write("play-choice item=${item.id} audio=${choice.audioIndex} subtitle=${choice.subtitleIndex}")
    return ChosenOpening(
        PlaybackStartTracks(choice.sourceId, choice.audioIndex, choice.subtitleIndex),
        if (now != null && version != null) PlayChoices.position(now.userData, version.userData) else null
    )
}
