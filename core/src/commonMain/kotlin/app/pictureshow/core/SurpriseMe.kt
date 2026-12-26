/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.core

/**
 * BROWSE-13: what "Surprise me" asks for, one after the other until one answers with a title. [shown] is the query of the
 * page the dice stand on, so its filters hold. Something not watched yet comes first, unless the viewer filtered by that.
 */
fun surpriseQueries(shown: BrowseQuery): List<BrowseQuery> {
    val any = shown.copy(sortBy = "Random", descending = false, startIndex = 0, limit = 1)
    val filters = shown.filters
    if (filters.unwatched || filters.watched || filters.inProgress) return listOf(any)
    return listOf(any.copy(filters = filters.withWatchState("unwatched", true)), any)
}
