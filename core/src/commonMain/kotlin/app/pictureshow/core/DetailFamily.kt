/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.core

/**
 * CAT-06a: a series' run under its title. "2010 – 2018" once it has ended (Jellyfin's `Status` "Ended" with an `EndDate`),
 * "2010 – present" while it continues, the start year alone when the server doesn't say or it ended the year it began.
 * Anything that isn't a series keeps its production year. Executed by `detail-family.json` (`series-years`).
 */
fun seriesYears(item: MediaItem): String? {
    val start = item.productionYear ?: item.premiereDate?.let(::dateYear) ?: return null
    if (item.type != "Series") return start.toString()
    // A series' Status and EndDate arrive in the fields a recording also uses (same wire names).
    return when (item.recordingStatus) {
        "Ended" -> item.recordingEndDate?.let(::dateYear)?.takeIf { it > start }?.let { "$start – $it" } ?: start.toString()
        "Continuing" -> "$start – present"
        else -> start.toString()
    }
}

/** CAT-06a: the network a series airs on (or a film's first studio), as the server names it; null when it has none. */
fun seriesNetwork(item: MediaItem): String? = item.studios.firstOrNull { it.name.isNotBlank() }?.name

/**
 * CAT-17a: a person's facts line. "Born January 21, 1997 (age 29) · Boise, Idaho, USA" for the living;
 * "March 2, 1931 – June 10, 2004 (aged 73) · Chicago, Illinois" once they've died; the birthplace alone when no dates are
 * known; null when nothing is. Jellyfin keeps birth in `PremiereDate`, death in `EndDate` and the birthplace first in
 * `ProductionLocations`. [today] is an ISO date ("2026-12-05"). Executed by `detail-family.json` (`person-facts`).
 */
fun personFacts(person: MediaItem, today: String): String? {
    val born = person.premiereDate?.let(::isoDate)
    val died = person.recordingEndDate?.let(::isoDate)
    val place = person.productionLocations.firstOrNull { it.isNotBlank() }?.trim()
    val life = when {
        born != null && died != null -> "${longDate(born)} – ${longDate(died)} (aged ${age(born, died)})"
        born != null -> "Born ${longDate(born)}" + (isoDate(today)?.let { " (age ${age(born, it)})" } ?: "")
        died != null -> "Died ${longDate(died)}"
        else -> null
    }
    return listOfNotNull(life, place).joinToString(" · ").ifBlank { null }
}

/**
 * CAT-30a: the still for a trailer card. A YouTube trailer shows the video's own thumbnail (`hqdefault`, 480x360, whose
 * 16:9 middle fills a wide card); any other address has no picture of its own, so the card draws its placeholder rather
 * than borrowing the title's backdrop. Executed by `detail-family.json` (`trailer-thumbnail`).
 */
fun trailerThumbnailUrl(url: String): String? = youTubeVideoId(url)?.let { "https://i.ytimg.com/vi/$it/hqdefault.jpg" }

/** A chapter card's words (CAT-33): its name ("Chapter 3" when the file has none) and where it starts ("1:02:03"). */
data class ChapterCard(val index: Int, val name: String, val start: String, val startTicks: Long)

/** CAT-33: the Chapters row, in file order; empty when a title has fewer than two (one chapter is the whole title). */
fun chapterCards(chapters: List<Chapter>): List<ChapterCard> {
    if (chapters.size < 2) return emptyList()
    return chapters.mapIndexed { index, chapter ->
        val name = chapter.name.trim().ifBlank { "Chapter ${index + 1}" }
        ChapterCard(index, name, clockLabel(chapter.startTicks), chapter.startTicks.coerceAtLeast(0))
    }
}

/** "0:00", "2:58", "1:02:03" from ticks. */
fun clockLabel(ticks: Long): String {
    val seconds = ticks.coerceAtLeast(0) / 10_000_000
    val hours = seconds / 3600
    val minutes = seconds % 3600 / 60
    val rest = (seconds % 60).toString().padStart(2, '0')
    return if (hours > 0) "$hours:${minutes.toString().padStart(2, '0')}:$rest" else "$minutes:$rest"
}

/**
 * CAT-17a: a person's filmography as rows, by kind: Movies, then Shows, then Episodes (guest spots whose series isn't in
 * the library), then anything else as "More"; newest first within a row, undated last. Rows with nothing are left out.
 * Executed by `detail-family.json` (`filmography-rows`).
 */
fun filmographyRows(items: List<MediaItem>): List<Pair<String, List<MediaItem>>> {
    val kinds = listOf("Movies" to setOf("Movie"), "Shows" to setOf("Series"), "Episodes" to setOf("Episode"))
    val known = kinds.flatMap { it.second }.toSet()
    val newestFirst = compareByDescending<MediaItem> { it.productionYear ?: it.premiereDate?.let(::dateYear) ?: Int.MIN_VALUE }
        .thenBy { it.sortName ?: it.name }
    return (kinds.map { (title, types) -> title to items.filter { it.type in types } } + ("More" to items.filter { it.type !in known }))
        .map { (title, rows) -> title to rows.sortedWith(newestFirst) }
        .filter { it.second.isNotEmpty() }
}

private data class IsoDate(val year: Int, val month: Int, val day: Int)

private fun isoDate(value: String): IsoDate? {
    val match = Regex("""^(\d{4})-(\d{2})-(\d{2})""").find(value.trim()) ?: return null
    val (y, m, d) = match.destructured
    return IsoDate(y.toInt(), m.toInt(), d.toInt()).takeIf { it.year > 1 && it.month in 1..12 && it.day in 1..31 }
}

private fun dateYear(value: String): Int? = isoDate(value)?.year

private val LONG_MONTHS = listOf(
    "January", "February", "March", "April", "May", "June", "July", "August", "September", "October", "November", "December"
)

private fun longDate(date: IsoDate) = "${LONG_MONTHS[date.month - 1]} ${date.day}, ${date.year}"

private fun age(from: IsoDate, to: IsoDate): Int =
    to.year - from.year - if (to.month < from.month || (to.month == from.month && to.day < from.day)) 1 else 0

/** CAT-06b: when an episode first aired, "Apr 5, 2010", from its `PremiereDate`; null when the server doesn't know. */
fun airDateLabel(item: MediaItem): String? = item.premiereDate?.let(::isoDate)?.let {
    "${LONG_MONTHS[it.month - 1].take(3)} ${it.day}, ${it.year}"
}
