/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.core

/**
 * CAT-06b: the episode a season page is about, which its header names, Play starts, and Favorite, Download and Mark watched
 * act on: the one the viewer last rested on ([shownId]), else the one a season plays ([detailPlayItem], which [nextUp], the
 * show's, leads). Null when nothing there can play.
 * Executed by `title-lists.json` (`season-page-episode`).
 */
fun seasonPageEpisode(season: MediaItem?, episodes: List<MediaItem>, shownId: String?, nextUp: List<MediaItem>): MediaItem? {
    if (season?.type != "Season") return null
    return episodes.firstOrNull { it.id == shownId && !it.isMissing } ?: detailPlayItem(season, nextUp, episodes)
}

/**
 * CAT-06b: the episode a show's page is about. A show opens on the season the viewer is in ([season]) and Play starts what the
 * show plays next; once the viewer opens another season, the page is about that one, as [seasonPageEpisode]. [title] is the
 * show or season the page was opened for. Executed by `title-lists.json` (`show-page-episode`).
 */
fun showPageEpisode(
    title: MediaItem?,
    season: MediaItem?,
    episodes: List<MediaItem>,
    shownId: String?,
    nextUp: List<MediaItem>
): MediaItem? {
    if (title?.type != "Series") return seasonPageEpisode(season ?: title, episodes, shownId, nextUp)
    episodes.firstOrNull { it.id == shownId && !it.isMissing }?.let { return it }
    val next = nextUp.firstOrNull()
    val elsewhere = season != null && next?.seasonId != null && next.seasonId != season.id
    return if (elsewhere && episodes.isNotEmpty()) detailPlayItem(season, nextUp, episodes) else detailPlayItem(title, nextUp, episodes)
}

/** CAT-06a: a series page's Next up without the episode its Play button already names ([playing]). */
fun seriesNextUp(nextUp: List<MediaItem>, playing: MediaItem?): List<MediaItem> = nextUp.filter { it.id != playing?.id }

/** One row of a collection's page: titles of one kind. [types] is what a page of the row alone asks the server for. */
data class TitleKindRow(val key: String, val title: String, val types: List<String>, val items: List<MediaItem>)

private val TITLE_KINDS get() = listOf(
    Triple("movies", tr("Movies"), listOf("Movie")),
    Triple("shows", tr("Shows"), listOf("Series")),
    Triple("seasons", tr("Seasons"), listOf("Season")),
    Triple("episodes", tr("Episodes"), listOf("Episode")),
    Triple("videos", tr("Videos"), listOf("Video", "MusicVideo", "Trailer")),
    Triple("collections", tr("Collections"), listOf("BoxSet")),
    Triple("playlists", tr("Playlists"), listOf("Playlist")),
    Triple("albums", tr("Albums"), listOf("MusicAlbum")),
    Triple("songs", tr("Songs"), listOf("Audio"))
)

/**
 * BROWSE-12: a collection's titles as rows by kind, films first, each row in the order the server gave. What fits no kind
 * comes last under "More". Executed by `title-lists.json` (`collection-rows`).
 */
fun collectionRows(items: List<MediaItem>): List<TitleKindRow> {
    val kinds = TITLE_KINDS
    val known = kinds.map { (key, title, types) -> TitleKindRow(key, title, types, items.filter { it.type in types }) }
    val rest = items.filter { item -> kinds.none { item.type in it.third } }
    val more = TitleKindRow("more", trIn("other titles", "More"), rest.map(MediaItem::type).distinct(), rest)
    return (known + more).filter { it.items.isNotEmpty() }
}

/** The row a page of one kind shows, by its key; null for a key this build doesn't know. */
fun titleKindTypes(key: String): Pair<String, List<String>>? = TITLE_KINDS.firstOrNull { it.first == key }?.let { it.second to it.third }

/** Whether a list can start this title in the video player. */
val MediaItem.playsInList: Boolean get() = !isFolder && !isMissing && type in setOf("Movie", "Episode", "Video", "MusicVideo")

/**
 * BROWSE-06: what plays when a playlist or collection starts at [from] (a place in [titles]): that title and everything
 * after it, in order, at most [limit]; a player that can read on while it plays takes the rest after the first [QUEUE_LIMIT]. Missing episodes and what isn't video are passed over, and a title listed
 * twice in a row plays once. Executed by `title-lists.json` (`list-queue`).
 */
fun listQueue(titles: List<MediaItem>, from: Int = 0, limit: Int = QUEUE_LIMIT): List<MediaItem> = titles.drop(from.coerceAtLeast(0))
    .filter { it.playsInList }
    .fold(emptyList<MediaItem>()) { queue, title -> if (queue.lastOrNull()?.id == title.id) queue else queue + title }
    .take(limit)

/**
 * BROWSE-06: reads a list as it plays, a part at a time. A show, season or collection inside it plays as its episodes and titles,
 * in its place, all of them; [page] gives those from an offset, or null when the server couldn't. Then the reading has [stalled]
 * there, for nothing is jumped over: another [read] asks again from the same place, and with nothing to play before it the start
 * has [failed]. Executed by `title-lists.json` (`list-read`).
 */
class ListReader(private val titles: List<MediaItem>, private val page: suspend (MediaItem, Int) -> ItemPage?) {
    private val out = mutableListOf<MediaItem>()
    private var next = 0
    private var offset = 0
    private var specials = emptyList<MediaItem>()
    private var begun = false
    val finished: Boolean get() = next >= titles.size
    var stalled = false
        private set
    val failed: Boolean get() = stalled && out.none { it.playsInList }

    /** Everything read so far, once [count] titles that can play are in it or the list has ended. */
    suspend fun read(count: Int): List<MediaItem> {
        stalled = false
        while (!finished && !stalled && out.count { it.playsInList } < count) {
            val title = titles[next]
            if (title.isFolder) {
                part(title)
            } else {
                out += title
                next++
            }
        }
        return out.toList()
    }

    private suspend fun part(title: MediaItem) {
        val found = page(title, offset)
        if (found == null) {
            stalled = true
            return
        }
        offset += found.items.size
        // Specials would come first, before a show has begun; a show of nothing else still plays them.
        val (early, own) = found.items.filterNot { it.isMissing }.partition { title.type == "Series" && it.parentIndexNumber == 0 }
        specials = specials + early
        begun = begun || own.isNotEmpty()
        out += own
        if (found.items.isEmpty() || offset >= found.totalRecordCount) {
            if (!begun) out += specials
            next++
            offset = 0
            specials = emptyList()
            begun = false
        }
    }
}

/**
 * BROWSE-06: where a list being played stands once [playing] is on screen, looking on from [at]. A title from somewhere else
 * (sent from a phone in between) leaves the place where it was, so the list goes on after it. Executed by
 * `title-lists.json` (`list-place`).
 */
fun listPlace(queue: List<String>, at: Int, playing: String): Int =
    (at.coerceAtLeast(0)..queue.lastIndex).firstOrNull { queue[it] == playing } ?: at

/** "21 movies", "209 episodes", or "133 titles" where kinds mix or [total] counts more than is loaded here. */
fun listCountLabel(items: List<MediaItem>, total: Int): String {
    val one = items.map(MediaItem::type).distinct().singleOrNull()?.takeIf { items.size >= total }
    return when (one) {
        "Movie" -> trn(total, "{n} movie", "{n} movies")
        "Episode" -> trn(total, "{n} episode", "{n} episodes")
        "Series" -> trn(total, "{n} show", "{n} shows")
        "Video", "MusicVideo" -> trn(total, "{n} video", "{n} videos")
        else -> trn(total, "{n} title", "{n} titles")
    }
}

/** How long a list runs, "33h 44m"; blank when unknown. Unlike [runtimeLabel] it has no one-day ceiling. */
fun listLengthLabel(ticks: Long): String {
    val minutes = (ticks + 300_000_000L) / 600_000_000L
    return when {
        minutes <= 0 -> ""
        minutes < 60 -> hoursMinutes(0, minutes)
        minutes % 60 == 0L || minutes >= 6_000 -> hoursMinutes((minutes + 30) / 60, 0)
        else -> hoursMinutes(minutes / 60, minutes % 60)
    }
}
