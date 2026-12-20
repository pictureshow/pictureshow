/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.core

/** Re-entered catalog pages must reconcile server-owned user data, even when their layout is cached. */
enum class CatalogReturnRefresh { None, HomeRows, TitleAndChildren, LoadedCards, SearchResults }

fun catalogReturnRefresh(page: String): CatalogReturnRefresh = when (page) {
    "Home" -> CatalogReturnRefresh.HomeRows
    "Detail" -> CatalogReturnRefresh.TitleAndChildren
    "Library", "Person" -> CatalogReturnRefresh.LoadedCards
    "Search" -> CatalogReturnRefresh.SearchResults
    else -> CatalogReturnRefresh.None
}

/** Local continuity until the server responds. Only physical EOF establishes played locally; the server may
 * apply its own short-video thresholds on Stop. Preserve favorites and other server fields. */
fun playbackReturnData(previous: ItemUserData, positionTicks: Long, ended: Boolean): ItemUserData = previous.copy(
    playbackPositionTicks = if (ended) 0 else positionTicks.coerceAtLeast(0),
    played = previous.played || ended
)

/** Where the viewer's place in Continue watching is: the card [index], and whether the row shows from its start. */
data class WatchingPlace(val index: Int, val fromStart: Boolean)

/**
 * HOME-30 (operator 2026-12-17, "Last watched first"): what was just watched moves to the front of Continue watching,
 * and Home shows it there. When the row's first title is no longer the one Home last showed first ([seenFirst]), the row
 * starts from the beginning and the viewer's place in it is that first title, unless they are along the row with Home
 * in front ([along]): then nothing moves under them. Otherwise the place is the card they left ([savedId]), or the
 * same position when that card has gone. [ids] is the row as it is now; -1 when it is empty.
 */
fun watchingPlace(seenFirst: String?, ids: List<String>, savedId: String?, savedIndex: Int, along: Boolean): WatchingPlace {
    if (ids.isEmpty()) return WatchingPlace(-1, false)
    if (seenFirst != null && ids.first() != seenFirst && !along) return WatchingPlace(0, true)
    val kept = ids.indexOf(savedId)
    return WatchingPlace(if (kept >= 0) kept else savedIndex.coerceIn(0, ids.lastIndex), false)
}
