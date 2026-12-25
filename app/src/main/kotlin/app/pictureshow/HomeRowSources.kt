/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import app.pictureshow.core.Account
import app.pictureshow.core.ClientResult
import app.pictureshow.core.HomePin
import app.pictureshow.core.HomePinKind
import app.pictureshow.core.HomePreferences
import app.pictureshow.core.HomeRow
import app.pictureshow.core.MediaItem
import app.pictureshow.core.tr
import kotlinx.coroutines.Deferred

/**
 * HOME-14: one Home row read that runs on its own. Home starts every source at once, beside its own reads, and shows a
 * row as soon as it and every row placed above it have answered, so no source holds back the rows above it.
 * [key] places the row while its read is out (saved order, hidden rows), so the rows it returns should use it.
 * A source may return no rows (nothing to show) or a failure (counted like any Home read, HOME-09).
 */
internal class HomeRowSource(val key: String, val read: suspend HomeRowContext.() -> ClientResult<List<HomeRow>>)

/** What a [HomeRowSource] reads with: the viewer, their Home layout, and their libraries once Home has read them. */
internal class HomeRowContext(
    val account: Account,
    val session: CatalogSession,
    val preferences: HomePreferences,
    private val views: Deferred<List<MediaItem>>
) {
    /** The viewer's libraries (one read shared by every source; empty if it failed). */
    suspend fun libraries(): List<MediaItem> = views.await()
}

/**
 * Rows Home adds beside its built-in ones, each read on its own. A new row type adds its source here; its key also
 * goes through the Home editor (HOME-01) like any other row.
 */
internal fun homeRowSources(): List<HomeRowSource> = personalHomeRowSources()

/** HOME-02: a pinned collection, playlist, favorites, genre or studio is its own read, so a slow pin holds back no other row. */
internal fun pinRowSource(pin: HomePin) = HomeRowSource(pin.key) {
    val container = if (pin.kind in listOf(HomePinKind.COLLECTION, HomePinKind.PLAYLIST)) {
        when (val result = session.call(account) { item(account, pin.value) }) {
            is ClientResult.Success -> result.value
            is ClientResult.Failure -> return@HomeRowSource result
        }
    } else {
        null
    }
    when (val result = session.call(account) { items(account, pin.query()) }) {
        is ClientResult.Failure -> result
        is ClientResult.Success -> ClientResult.Success(
            listOf(
                HomeRow(
                    pin.key,
                    container?.name ?: if (pin.kind == HomePinKind.FAVORITES) tr("Favorites") else pin.value,
                    result.value.items
                )
            )
        )
    }
}
