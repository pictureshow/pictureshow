/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.desktop

import app.pictureshow.core.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

internal val REMOVE_FROM_WATCHING get() = tr("Remove from Continue watching")
internal val PUT_BACK_IN_WATCHING get() = tr("Put back in Continue watching")

/** An episode takes its show with it, so the note says when the show is back. */
internal fun removedNote(item: MediaItem): String = item.seriesName?.takeIf { item.type == "Episode" && it.isNotBlank() }
    ?.let { tr("Removed from Continue watching. {show} comes back when you watch it again.", "show" to it) }
    ?: tr("Removed from Continue watching.")

/**
 * HOME-32: takes titles out of Continue watching and puts them back. [takenOut] holds each as it was, by viewer and title:
 * another profile on this computer is never offered, or given, someone else's place.
 */
internal class DesktopWatching(private val client: CatalogService, private val preferences: HomePreferencesStore) {
    private val mutableTakenOut = MutableStateFlow<Map<Pair<String, String>, MediaItem>>(emptyMap())
    val takenOut = mutableTakenOut.asStateFlow()

    /** Whoever has signed out leaves nothing to put back. */
    fun retain(accounts: Set<String>) = mutableTakenOut.update { kept -> kept.filterKeys { it.first in accounts } }

    /**
     * Forgets where the viewer stopped and nothing else: watched, the play count and the favorite stay. An episode's show stays
     * out with it, or its next episode would take the card's place at once.
     */
    suspend fun takeOut(account: Account, item: MediaItem): ClientResult<MediaItem> {
        // The card's copy can be old: what is put back must be the place the server had.
        val before = when (val read = client.item(account, item.id)) {
            is ClientResult.Failure -> return read
            is ClientResult.Success -> read.value
        }
        val newest = item.seriesId?.takeIf { item.type == "Episode" && it.isNotBlank() }?.let { series ->
            val query = BrowseQuery(series, "Episode", recursive = true, sortBy = "DatePlayed", descending = true, limit = 1, fields = "")
            when (val read = client.items(account, query)) {
                is ClientResult.Failure -> return read
                is ClientResult.Success -> read.value.items.firstOrNull()?.userData?.lastPlayedDate.orEmpty()
            }
        }
        val removal = watchingRemoval(before, newest)
        // The show first: with only the place forgotten, its next episode would stand where this one was.
        removal.seriesId?.let { series ->
            val kept = preferences.change(account) { it.copy(putAway = it.putAway + (series to removal.lastWatched.orEmpty())) }
            if (series !in kept.preferences.putAway) return ClientResult.Failure(ClientError(ErrorKind.SERVER, tr("Couldn’t remove it. Try again.")))
        }
        val after = removal.positionTicks?.let { place ->
            when (val answer = client.resumePoint(account, item.id, place)) {
                is ClientResult.Failure -> {
                    removal.seriesId?.let { series -> preferences.change(account) { it.copy(putAway = it.putAway - series) } }
                    return answer
                }
                is ClientResult.Success -> answer.value
            }
        } ?: before.userData
        mutableTakenOut.update { it + ((account.key to item.id) to before) }
        return ClientResult.Success(item.copy(userData = after))
    }

    /** Restores the place and the show. A title with a newer place, or finished since ([watchedSince]), stays as it is; one only started for a moment gets its old place back. */
    suspend fun putBack(account: Account, item: MediaItem): ClientResult<MediaItem> {
        val before = takenOut.value[account.key to item.id] ?: return ClientResult.Success(item)
        val now = when (val read = client.item(account, item.id)) {
            is ClientResult.Failure -> return read
            is ClientResult.Success -> read.value.userData
        }
        val untouched = now.playbackPositionTicks <= 0 && !watchedSince(before.userData, now)
        val after = before.userData.playbackPositionTicks.takeIf { it > 0 && untouched }?.let { place ->
            when (val answer = client.resumePoint(account, item.id, place)) {
                is ClientResult.Failure -> return answer
                is ClientResult.Success -> answer.value
            }
        } ?: now
        before.seriesId?.let { series -> preferences.change(account) { it.copy(putAway = it.putAway - series) } }
        mutableTakenOut.update { it - (account.key to item.id) }
        return ClientResult.Success(item.copy(userData = after))
    }
}

/** A card's menu changed [item]: every copy of it on screen follows, and Home reads itself again at once, not when the row scrolls away. */
internal fun DesktopController.cardChanged(item: MediaItem) {
    patchItemUserData(item.id) { item.userData }
    catalogSession.showDatesRevision.incrementAndGet()
    catalogSession.settleWatching = true
    if (mutable.value.route != DesktopRoute.Home) return
    refreshHome()
}

/** HOME-32: the card leaves at once, and Home then reads itself again. */
internal fun DesktopController.watchingChanged(item: MediaItem, out: Boolean) {
    fun without(s: DesktopState) = s.copy(homeRows = s.homeRows.mapNotNull { row ->
        if (row.key !in WATCHING_ROWS) row
        else row.copy(items = row.items.filterNot { it.id == item.id || item.seriesId != null && it.seriesId == item.seriesId }).takeIf { it.items.isNotEmpty() }
    }, catalog = s.catalog.copy(pendingWatching = null))
    if (out) {
        mutable.value.account?.let { forgetPlace(it, item.id) }
        updateState(::without)
        // Home as Back shows it, before it has read itself again.
        synchronized(history) { history.replaceAll { if (it.route == DesktopRoute.Home) without(it) else it } }
    }
    cardChanged(item)
}

internal val WATCHING_ROWS = setOf("watching", "resume", "nextup")
