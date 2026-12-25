/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.core

/** How a TV detail action appears in the action bar (CAT-05/06). */
enum class DetailActionPresentation(val wireName: String) {
    /** The white pill (Play / Resume · 1h 53m left / Play again / Play S1 E1). */
    PRIMARY("primary"),

    /** Round button with its name underneath. */
    ICON("icon")
}

/** One slot in a TV detail page's action row, in focus traversal order. */
data class DetailActionSlot(val target: String, val presentation: DetailActionPresentation)

/**
 * CAT-05/06: which actions a TV detail, series or season page shows, in traversal order, and how each renders.
 *
 * One Play/Resume pill leads. Round buttons follow in a fixed order: From start, only when the resolved playable title has
 * saved progress (or during a playback-return handoff whose stop the page can't know yet, so pending->fresh never shifts
 * nodes), never for missing episodes (CAT-21) or after a natural-end finish (PLAY-17); Mark watched; Favorite; and Shuffle
 * for a series. A return that knows the stop the server will keep passes it as [hasProgress] and [playbackReturn] false.
 * Download, Find subtitles and Trailer stand in the page's More; a page without one keeps them here, after Favorite.
 */
fun detailActionSlots(
    itemType: String,
    isMissing: Boolean = false,
    hasProgress: Boolean = false,
    playsAgain: Boolean = false,
    playbackReturn: Boolean = false,
    canDownload: Boolean = false,
    canFindSubtitles: Boolean = false,
    hasTrailer: Boolean = false,
    pending: Boolean = false,
    canShuffle: Boolean = false
): List<DetailActionSlot> {
    if (itemType !in setOf("Movie", "Episode", "Video", "Series", "Season")) return emptyList()
    return buildList {
        add(DetailActionSlot("primary", DetailActionPresentation.PRIMARY))
        if (!isMissing && !playsAgain && (hasProgress || playbackReturn)) {
            add(DetailActionSlot("from-start", DetailActionPresentation.ICON))
        }
        add(DetailActionSlot("played", DetailActionPresentation.ICON))
        add(DetailActionSlot("favorite", DetailActionPresentation.ICON))
        if (canDownload && !isMissing && !pending) {
            add(DetailActionSlot("download", DetailActionPresentation.ICON))
        }
        if (canFindSubtitles && !isMissing && !pending && itemType in setOf("Movie", "Episode", "Video")) {
            add(DetailActionSlot("subtitles", DetailActionPresentation.ICON))
        }
        if (hasTrailer && !isMissing && !pending && itemType in setOf("Movie", "Series")) {
            add(DetailActionSlot("trailer", DetailActionPresentation.ICON))
        }
        if (canShuffle && !isMissing && !pending && itemType == "Series") {
            add(DetailActionSlot("shuffle", DetailActionPresentation.ICON))
        }
    }
}
