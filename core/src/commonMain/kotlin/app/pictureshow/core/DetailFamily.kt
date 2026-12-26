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
        // For translators: a show that has run since {year} and isn't over.
        "Continuing" -> tr("{year} – present", "year" to start)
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
        born != null && died != null -> trn(
            age(born, died),
            "{born} – {died} (aged {n})",
            "{born} – {died} (aged {n})",
            "born" to longDate(born),
            "died" to longDate(died)
        )
        born != null -> isoDate(today)?.let {
            trn(age(born, it), "Born {date} (age {n})", "Born {date} (age {n})", "date" to longDate(born))
        } ?: tr("Born {date}", "date" to longDate(born))
        died != null -> tr("Died {date}", "date" to longDate(died))
        else -> null
    }
    return listOfNotNull(life, place).joinToString(" · ").ifBlank { null }
}

/**
 * CAT-30a: the picture an online trailer's own address gives its card: none, whatever the address. Asking YouTube for a
 * video's still would tell it which titles somebody looks at; the app contacts it only when a trailer is opened. The card
 * shows [secondBackdropUrl] or its named tint. Executed by `detail-family.json` (`trailer-thumbnail`).
 */
@Suppress("UNUSED_PARAMETER", "FunctionOnlyReturningConstant")
fun trailerThumbnailUrl(url: String): String? = null

/** A chapter card's words (CAT-33): its name ("Chapter 3" when the file has none) and where it starts ("1:02:03"). */
data class ChapterCard(val index: Int, val name: String, val start: String, val startTicks: Long)

/**
 * CAT-33: how a chapter card gets its picture.
 * 1. [ChapterImage] — the server's chapter still (`Chapter.imageTag`).
 * 2. [Trickplay] — the title's trickplay frame at the chapter's start, fading in over the quiet tile.
 * 3. [QuietTile] — a quiet tile made from the title's own backdrop with the chapter's start time; never a folder or file glyph.
 * Executed by `detail-family.json` (`chapter-art-source`).
 */
enum class ChapterArtSource { ChapterImage, Trickplay, QuietTile }

fun chapterArtSource(title: MediaItem, chapterIndex: Int): ChapterArtSource {
    val chapter = title.chapters.getOrNull(chapterIndex) ?: return ChapterArtSource.QuietTile
    if (!chapter.imageTag.isNullOrBlank()) return ChapterArtSource.ChapterImage
    val sourceId = title.trickplay.keys.firstOrNull { it == title.id } ?: title.trickplay.keys.singleOrNull()
    val info = sourceId?.let { chooseTrickplay(title, it, 320) }
    if (info != null && trickplayTile(info, chapter.startMs) != null) return ChapterArtSource.Trickplay
    return ChapterArtSource.QuietTile
}

/**
 * The line under a person's name in Cast & crew: their role (character or job), else their kind of credit in words
 * ("Guest star", "Director"), else nothing. A blank value or the server's placeholder "Unknown" counts as no value, so
 * a credit with nothing known shows the name alone. Executed by `detail-family.json` (`person-credit`).
 */
fun personCredit(person: MediaPerson): String? {
    fun known(value: String?) = value?.trim()?.takeIf { it.isNotEmpty() && !it.equals("Unknown", ignoreCase = true) }
    return known(person.role) ?: known(person.type)?.let(::personKindWords)
}

/** A Jellyfin person type in words: "GuestStar" -> "Guest star". */
fun personKindWords(type: String): String = when (type) {
    "Actor" -> tr("Actor")
    "GuestStar" -> tr("Guest star")
    // For translators: a film's director, under their name.
    "Director" -> tr("Director")
    "Writer" -> tr("Writer")
    // For translators: a film's or record's producer, under their name.
    "Producer" -> tr("Producer")
    // For translators: who thought up a show, under their name.
    "Creator" -> tr("Creator")
    "Composer" -> tr("Composer")
    // For translators: who leads an orchestra, under their name.
    "Conductor" -> tr("Conductor")
    "Lyricist" -> tr("Lyricist")
    "Arranger" -> tr("Arranger")
    // For translators: a sound engineer, under their name.
    "Engineer" -> tr("Engineer")
    // For translators: who mixes a record's sound, under their name.
    "Mixer" -> tr("Mixer")
    // For translators: who made a remix, under their name.
    "Remixer" -> tr("Remixer")
    "Artist" -> tr("Artist")
    "AlbumArtist" -> tr("Album artist")
    "Author" -> tr("Author")
    "Illustrator" -> tr("Illustrator")
    // For translators: who draws a comic in pencil, under their name.
    "Penciller" -> tr("Penciller")
    // For translators: who inks a comic's drawings, under their name.
    "Inker" -> tr("Inker")
    // For translators: who colors a comic, under their name.
    "Colorist" -> tr("Colorist")
    // For translators: who letters a comic, under their name.
    "Letterer" -> tr("Letterer")
    // For translators: who drew a book's or comic's cover, under their name.
    "CoverArtist" -> tr("Cover artist")
    // For translators: who edited a film, under their name.
    "Editor" -> tr("Editor")
    "Translator" -> tr("Translator")
    // A kind newer than this app, in the server's own word.
    else -> type.replace(Regex("(?<=[a-z])(?=[A-Z])"), " ").lowercase().replaceFirstChar(Char::uppercaseChar)
}

/**
 * CAT-33: true when no chapter of [title] has a picture of its own or a trickplay frame, so the Chapters row shows
 * compact time pills instead of identical fallback tiles. Executed by `detail-family.json` (`chapter-row-times-only`).
 */
fun chapterRowTimesOnly(title: MediaItem): Boolean =
    title.chapters.isNotEmpty() && title.chapters.indices.all { chapterArtSource(title, it) == ChapterArtSource.QuietTile }

/**
 * CAT-33: the title's own backdrop (or parent backdrop) behind a quiet chapter fallback tile, or null when none exists.
 * Executed by `detail-family.json` (`chapter-fallback-backdrop`).
 */
fun chapterFallbackBackdrop(title: MediaItem): ImageRef? {
    title.backdropImageTags.firstOrNull()?.takeIf(String::isNotBlank)?.let {
        return ImageRef(title.id, "Backdrop", it)
    }
    val parentId = title.parentBackdropItemId?.takeIf(String::isNotBlank)
    val parentTag = title.parentBackdropImageTags.firstOrNull()?.takeIf(String::isNotBlank)
    if (parentId != null && parentTag != null) return ImageRef(parentId, "Backdrop", parentTag)
    return null
}

/** CAT-33: the Chapters row, in file order; empty when a title has fewer than two (one chapter is the whole title). */
fun chapterCards(chapters: List<Chapter>): List<ChapterCard> {
    if (chapters.size < 2) return emptyList()
    return chapters.mapIndexed { index, chapter ->
        val name = chapter.name.trim().ifBlank { tr("Chapter {n}", "n" to index + 1) }
        ChapterCard(index, name, clockLabel(chapter.startTicks), chapter.startTicks.coerceAtLeast(0))
    }
}

/** PLAY-67: what Down from the player's buttons opens. */
enum class PlayerStrip { Episodes, Chapters, Titles }

/**
 * A title playing in a playlist or collection ([inList]) offers the titles of that list, which is where Next goes. By itself, an
 * episode offers its season; anything else its chapters, from two up. A group or a player away from the server ([alone]
 * false) can't change episodes, so an episode there offers its own chapters. Null: Down has nothing to open.
 */
fun playerStrip(item: MediaItem, chapters: List<Chapter>, alone: Boolean = true, inList: Boolean = false): PlayerStrip? = when {
    alone && inList -> PlayerStrip.Titles
    alone && item.type == "Episode" && !item.seriesId.isNullOrBlank() && !item.seasonId.isNullOrBlank() -> PlayerStrip.Episodes
    chapters.size >= 2 -> PlayerStrip.Chapters
    else -> null
}

/** "0:00", "2:58", "1:02:03" from ticks. */
fun clockLabel(ticks: Long): String {
    val seconds = ticks.coerceAtLeast(0) / 10_000_000
    val hours = seconds / 3600
    val minutes = seconds % 3600 / 60
    val rest = (seconds % 60).toString().padStart(2, '0')
    return if (hours > 0) "$hours:${minutes.toString().padStart(2, '0')}:$rest" else "$minutes:$rest"
}

/** One row of a person's filmography: its heading, its cards and, by card id, a line under a card ("3 episodes"). */
data class FilmographyRow(val title: String, val items: List<MediaItem>, val captions: Map<String, String> = emptyMap())

/**
 * CAT-17a: a person's filmography as rows, by kind: Movies, then Shows, then Episodes, then anything else as "More"; newest
 * first within a row, undated last. Rows with nothing are left out. A guest star is credited on episodes, not the series,
 * so episodes fold into their series: one Shows card per series, captioned "3 episodes" (the series' own card when the
 * person is credited on it too). Only an episode with no series stays in Episodes. Executed by `detail-family.json`
 * (`filmography-rows`).
 */
fun filmographyRows(items: List<MediaItem>): List<FilmographyRow> {
    val year = { item: MediaItem -> item.productionYear ?: item.premiereDate?.let(::dateYear) }
    val newestFirst = compareByDescending<MediaItem> { year(it) ?: Int.MIN_VALUE }.thenBy { it.sortName ?: it.name }
    val episodes = items.filter { it.type == "Episode" }
    val bySeries = episodes.filter { !it.seriesId.isNullOrBlank() }.groupBy { it.seriesId!! }
    val series = items.filter { it.type == "Series" }.distinctBy { it.id }
    val seriesIds = series.map { it.id }.toSet()
    val folded = bySeries.filterKeys { it !in seriesIds }.map { (id, credits) ->
        val first = credits.first()
        MediaItem(
            id = id,
            name = credits.firstNotNullOfOrNull { it.seriesName?.takeIf(String::isNotBlank) } ?: first.name,
            type = "Series",
            productionYear = credits.mapNotNull(year).maxOrNull(),
            imageTags = credits.firstNotNullOfOrNull { it.seriesPrimaryImageTag }?.let { mapOf("Primary" to it) }.orEmpty()
        )
    }
    val captions = bySeries.mapValues { (_, credits) -> trn(credits.size, "{n} episode", "{n} episodes") }
    val known = setOf("Movie", "Series", "Episode")
    return listOf(
        FilmographyRow(tr("Movies"), items.filter { it.type == "Movie" }),
        FilmographyRow(tr("Shows"), series + folded, captions),
        FilmographyRow(tr("Episodes"), episodes.filter { it.seriesId.isNullOrBlank() }),
        FilmographyRow(trIn("other titles", "More"), items.filter { it.type !in known })
    ).map { row ->
        row.copy(
            items = row.items.sortedWith(newestFirst),
            captions = row.captions.filterKeys { id -> row.items.any { it.id == id } }
        )
    }.filter { it.items.isNotEmpty() }
}

private data class IsoDate(val year: Int, val month: Int, val day: Int)

private fun isoDate(value: String): IsoDate? {
    val match = Regex("""^(\d{4})-(\d{2})-(\d{2})""").find(value.trim()) ?: return null
    val (y, m, d) = match.destructured
    return IsoDate(y.toInt(), m.toInt(), d.toInt()).takeIf { it.year > 1 && it.month in 1..12 && it.day in 1..31 }
}

private fun dateYear(value: String): Int? = isoDate(value)?.year

private fun longDate(date: IsoDate) = longDate(date.year, date.month, date.day)

private val MONTHS = listOf(
    "January", "February", "March", "April", "May", "June", "July", "August", "September", "October", "November", "December"
)

/** A day the way the app's language writes it, "January 21, 1997" or, when [short], "Jan 21, 1997". */
internal expect fun dateInWords(year: Int, month: Int, day: Int, short: Boolean): String

internal fun longDate(year: Int, month: Int, day: Int): String = if (Words.language == Words.ENGLISH || Words.isTest) {
    Words.given("${MONTHS[month - 1]} $day, $year")
} else {
    dateInWords(year, month, day, short = false)
}

internal fun shortDate(year: Int, month: Int, day: Int): String = if (Words.language == Words.ENGLISH || Words.isTest) {
    Words.given("${MONTHS[month - 1].take(3)} $day, $year")
} else {
    dateInWords(year, month, day, short = true)
}

private fun age(from: IsoDate, to: IsoDate): Int =
    to.year - from.year - if (to.month < from.month || (to.month == from.month && to.day < from.day)) 1 else 0

/** CAT-06b: when an episode first aired, "Apr 5, 2010", from its `PremiereDate`; null when the server doesn't know. */
fun airDateLabel(item: MediaItem): String? = item.premiereDate?.let(::isoDate)?.let { shortDate(it.year, it.month, it.day) }

/**
 * CAT-02b: what tells an episode apart on a one-line caption. Its code ("S1 E2") when it has a meaningful one; a dated
 * episode (a daily show or a channel's videos, numbered by date) its air date, "Dec 22, 2010"; null when it has neither,
 * never a stand-in word. Executed by `detail-family.json` (`episode-marker`).
 */
fun episodeMarker(item: MediaItem): String? = episodeCode(item) ?: airDateLabel(item)

/**
 * CAT-02b: an episode's title as a viewer reads it. Date-numbered libraries often name a file "2010-12-22 - Mario's
 * Paradox", repeating the air date the facts line already shows; the leading date (with its dash, colon or underscore)
 * goes when it is the episode's own premiere date. Every other title, and anything that isn't an episode, comes back as
 * the server named it. A leading file-name code ("s2025.e013075 - ") goes by the same reasoning ([codedTitle]).
 * Executed by `detail-family.json` (`episode-title`).
 */
fun episodeTitle(item: MediaItem): String {
    if (item.type == "Season") return seasonTitle(item)
    if (item.type != "Episode") return item.name
    codedTitle(item)?.let { return it }
    val premiere = item.premiereDate?.let(::isoDate) ?: return item.name
    val match = DATED_TITLE.find(item.name) ?: return item.name
    val (y, m, d) = match.destructured
    if (y.toInt() != premiere.year || m.toInt() != premiere.month || d.toInt() != premiere.day) return item.name
    return item.name.substring(match.range.last + 1).trim().ifBlank { item.name }
}

/**
 * CAT-06: a season's name in the viewer's language. The server calls a season nobody named "Season 3" and season 0
 * "Specials", whatever the viewer reads: exactly those become our words. Any other name is somebody's choice and stays.
 * Executed by `detail-family.json` (`season-title`).
 */
fun seasonTitle(item: MediaItem): String {
    val number = PLAIN_SEASON.matchEntire(item.name)?.groupValues?.get(1)?.toIntOrNull()
    return when {
        number != null -> tr("Season {n}", "n" to number)
        item.name == "Specials" && item.indexNumber == 0 -> tr("Specials")
        else -> item.name
    }
}

private val PLAIN_SEASON = Regex("""Season (\d{1,4})""")

/** An episode's number where it means something to a viewer: not a date in disguise (`episodeCode`). */
fun episodeNumber(item: MediaItem): Int? = item.indexNumber?.takeIf { it in 1 until 1000 && episodeCode(item) != null }

/**
 * CAT-06b: an episode where its season is named already: "4. Code of Honor"; one numbered by date is its title alone.
 * Executed by `detail-family.json` (`numbered-episode-title`).
 */
fun numberedEpisodeTitle(item: MediaItem): String = listOfNotNull(episodeNumber(item)?.toString(), episodeTitle(item)).joinToString(". ")

/**
 * The same rule for a file-name episode code: clip importers name a saved video "s2025.e013075 - This is FUN", and
 * "S01E02 - Pilot" is common where a file has no metadata. The code goes when it is the episode's own season and episode
 * number, which the server read from it; any other code, or an episode without both numbers, keeps its name.
 */
private fun codedTitle(item: MediaItem): String? {
    val match = CODED_TITLE.find(item.name) ?: return null
    val (season, episode) = match.destructured
    if (season.toLongOrNull() != item.parentIndexNumber?.toLong() || episode.toLongOrNull() != item.indexNumber?.toLong()) {
        return null
    }
    return item.name.substring(match.range.last + 1).trim().takeIf(String::isNotEmpty)
}

private val DATED_TITLE = Regex("""^\s*(\d{4})[-.](\d{2})[-.](\d{2})\s*(?:[-–—:_|]\s*)?(?=\S)""")
private val CODED_TITLE = Regex("""^\s*[sS](\d{1,4})[ ._-]?[eE](\d{1,7})(?!\d)\s*(?:[-–—:_|]\s*)?(?=\S)""")
