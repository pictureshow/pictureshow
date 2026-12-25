/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.core

/** What a vertical D-pad press does in a grid laid out row by row. See CAT-19. */
sealed interface GridVerticalMove {
    /** Focus goes to the card at [index]. */
    data class Card(val index: Int) : GridVerticalMove

    /** The press waits for the page on its way, until [gridHoldRelease] says where it ends. */
    data object Hold : GridVerticalMove

    /** The press is spent and focus doesn't move. */
    data object Stay : GridVerticalMove

    /** Up from the first row: the caller decides what is above the grid. */
    data object Above : GridVerticalMove

    /** Down from the last row when the next page failed: focus goes to the Retry after the last card. */
    data object PageRetry : GridVerticalMove
}

/**
 * Up keeps the column, and leaves the grid from the first row. Down keeps the column. When nothing is loaded below in this
 * column it holds while [loadingMore]; otherwise a row below that doesn't reach this column lands on its last item, and
 * the last row stays, or goes on to the Retry when [pageFailed].
 */
fun gridVerticalMove(
    index: Int,
    columns: Int,
    count: Int,
    down: Boolean,
    loadingMore: Boolean,
    pageFailed: Boolean = false
): GridVerticalMove {
    if (columns <= 0 || index !in 0 until count) return GridVerticalMove.Stay
    if (!down) return if (index >= columns) GridVerticalMove.Card(index - columns) else GridVerticalMove.Above
    val last = count - 1
    return when {
        index + columns <= last -> GridVerticalMove.Card(index + columns)
        loadingMore -> GridVerticalMove.Hold
        last / columns > index / columns -> GridVerticalMove.Card(last)
        pageFailed -> GridVerticalMove.PageRetry
        else -> GridVerticalMove.Stay
    }
}

/** The card [gridVerticalMove] lands on, or null when it lands on none. */
fun gridVerticalTarget(index: Int, columns: Int, count: Int, down: Boolean, loadingMore: Boolean): Int? =
    (gridVerticalMove(index, columns, count, down, loadingMore) as? GridVerticalMove.Card)?.index

/**
 * Where a held Down from [index] ends, with [count] items loaded by then. The same for a page, an empty page, a failure and
 * the cap: the page is no longer awaited, so the press is a plain Down. Never holds again, so Down can't stay dead.
 */
fun gridHoldRelease(index: Int, columns: Int, count: Int, pageFailed: Boolean = false): GridVerticalMove =
    gridVerticalMove(index, columns, count, down = true, loadingMore = false, pageFailed = pageFailed)

/** How long a held Down waits for its page before it lands on what's loaded. */
const val GRID_HOLD_CAP_MILLIS = 1_500L

/** The sorts a library grid offers, by Jellyfin's `SortBy` name, in viewer order (View 05 / CAT-04). */
val GridSorts: List<Pair<String, String>>
    get() = listOf(
        // For translators: a way to sort a library: by name.
        "SortName" to tr("Name"),
        "DateCreated" to tr("Date added"),
        "PremiereDate" to tr("Release date"),
        "DatePlayed" to tr("Date played"),
        "CommunityRating" to tr("Community rating"),
        "CriticRating" to tr("Critic rating"),
        "OfficialRating" to tr("Parental rating"),
        // For translators: a way to sort a library: by length.
        "Runtime" to tr("Runtime"),
        "PlayCount" to tr("Play count"),
        // For translators: a way to sort a library: in no order.
        "Random" to tr("Random")
    )

/** Whether a sort field has a meaningful ascending/descending direction (`Random` does not). */
fun sortHasDirection(sortBy: String): Boolean = sortBy.isNotBlank() && sortBy != "Random"

/** Default direction when switching to [sortBy]: newest / highest first for dates, ratings, runtime and play count. */
fun defaultSortDescending(sortBy: String): Boolean = when (sortBy) {
    "DateCreated", "PremiereDate", "DatePlayed", "CommunityRating", "CriticRating", "Runtime", "PlayCount" -> true
    else -> false
}

/** BROWSE-07: where the focused card sits in the whole library, "12 / 330"; nothing before a card has had focus. */
fun gridPositionLabel(focusedIndex: Int, total: Int): String? =
    if (focusedIndex < 0 || total <= 0) null else "${(focusedIndex + 1).coerceAtMost(total)} / $total"

/** The chips' own words for the sort in force. An unknown sort reads as the first; Random has no direction. */
fun gridStripDetail(sortBy: String, descending: Boolean): String {
    val sorts = GridSorts
    val (key, title) = sorts.firstOrNull { it.first == sortBy } ?: sorts.first()
    return when {
        !sortHasDirection(key) -> title
        descending -> tr("{sort}, descending", "sort" to title)
        else -> tr("{sort}, ascending", "sort" to title)
    }
}

/** Above this system font size a card's title has no line limit, so a card can be taller than the room under a fixed head. */
const val UNBOUNDED_TITLE_FONT_SCALE = 1.15f

/**
 * Whether a fixed head (Search, Person) goes off screen so the card under it fits. Not with an assistive service in use: a
 * TV reader moves by what's on screen, and Switch Access and Voice Access act on it, so none could get back up to the field
 * or the Back button.
 */
fun fixedHeadCollapses(fontScale: Float, contentFocused: Boolean, assistiveServiceInUse: Boolean): Boolean =
    contentFocused && !assistiveServiceInUse && fontScale > UNBOUNDED_TITLE_FONT_SCALE

/**
 * Whether that head becomes the first item of the list below it, in place of collapsing: it scrolls away for a tall card
 * and scrolls back for Up, so nothing is cut and an assistive service can reach it.
 */
fun fixedHeadInList(fontScale: Float, assistiveServiceInUse: Boolean): Boolean =
    assistiveServiceInUse && fontScale > UNBOUNDED_TITLE_FONT_SCALE
