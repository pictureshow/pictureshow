/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.desktop

import app.pictureshow.ui.WideLook
import app.pictureshow.ui.look.OutlinedTextField
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.pictureshow.core.*
import app.pictureshow.core.playback.trackLanguage
import app.pictureshow.touchActionIcon
import kotlinx.coroutines.delay

private val WATCH_STATES = listOf(null to "Any", "unwatched" to "Unwatched", "in-progress" to "In progress", "watched" to "Watched")
private val DISC_TYPES = listOf(null to "Any", "Dvd" to "DVD", "BluRay" to "Blu-ray", "Iso" to "ISO", "VideoFile" to "Video file")
private fun LibraryFilters.watchState(): String? = when { unwatched -> "unwatched"; inProgress -> "in-progress"; watched -> "watched"; else -> null }

/** What the sheet's button will show, said before it is pressed. */
internal fun filterResultLabel(matching: Int?, collectionType: String?, filtered: Boolean): String {
    val many = when (collectionType) { "movies" -> "movies"; "tvshows" -> "shows"; else -> "titles" }
    return when (matching) {
        null -> "Show results"
        0 -> "No $many match"
        1 -> "Show 1 ${many.dropLast(1)}"
        else -> "Show ${if (filtered) "" else "all "}${"%,d".format(java.util.Locale.US, matching)} $many"
    }
}

/**
 * BROWSE-01/02/10: the Filter button and its sheet: one row for each thing to filter by, its value at the right, in the
 * order the other apps use. Nothing changes in the library until the button at the foot, which says how much it will show.
 */
@Composable
internal fun LibraryFilterButton(state: DesktopState, c: DesktopController) {
    val library = state.library ?: return
    val account = state.account ?: return
    val applied = state.catalog.filters
    var open by remember(library.id) { mutableStateOf(false) }
    var page by remember(library.id) { mutableStateOf<String?>(null) }
    var from by remember(library.id) { mutableStateOf<String?>(null) }
    val opener = remember { FocusRequester() }
    var draft by remember(library.id, applied, open) { mutableStateOf(applied) }
    val shows = library.collectionType == "tvshows"
    val facets = state.catalog.facets ?: LibraryFacets()
    var languages by remember(library.id) { mutableStateOf(LibraryLanguages()) }
    var matching by remember(library.id) { mutableStateOf<Int?>(null) }
    if (open) {
        LaunchedEffect(library.id) { c.loadFacets() }
        LaunchedEffect(state.catalog.facets) {
            if (state.catalog.facets != null) languages = c.client.languages(account, library).success() ?: LibraryLanguages()
        }
        LaunchedEffect(draft) {
            delay(200)
            matching = c.client.items(account, libraryQuery(library, "SortName", false, draft, limit = 1)).success()?.totalRecordCount
        }
    }
    fun go(key: String?) { if (key != null) from = key; page = key }
    fun close() { open = false; page = null; from = null }
    val count = applied.constraintKeys().size
    Box {
        ToolButton(if (count == 0) "Filter" else if (count == 1) "1 filter" else "$count filters", touchActionIcon("filter"), "filters", Modifier.focusRequester(opener), on = count > 0) { open = true }
        val titles = mapOf("watch" to "Watched or not", "status" to "Still being made", "genre" to "Genre", "studio" to "Studio", "tag" to "Tag", "year" to "Year", "rating" to "Age rating",
            "resolution" to "Picture quality", "disc" to "Disc type", "audio" to "Audio language", "subtitles" to "Subtitle language", "person" to "Person")
        DesktopSheet(open, page?.let { titles[it] } ?: "Filter", opener, ::close, width = WideLook.sheetWidth, side = true, tag = "filter-sheet", page = page ?: "all",
            onBack = if (page != null) ({ page = null }) else null,
            footer = if (page != null) null else ({
                Button({ close(); c.setLibraryFilters(draft) }, Modifier.weight(1f).controlFocus(allowInModal = true).probe("filter-apply")) {
                    Text(filterResultLabel(matching, library.collectionType, draft.active), Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                }
                TextButton({ draft = LibraryFilters() }, Modifier.controlFocus(allowInModal = true).probe("filter-clear"), enabled = draft.active) { Text("Clear all") }
            })) {
            fun back(change: LibraryFilters) { draft = change; page = null }
            when (page) {
                null -> {
                    state.catalog.facetsError?.let { SheetNote(it); SheetRow("Try again", tag = "filter-retry", opens = false) { c.loadFacets() } }
                    @Composable fun row(key: String, value: String?, enabled: Boolean = true) =
                        SheetRow(titles.getValue(key), value ?: "Any", "filter-$key", entry = (from ?: "watch") == key, enabled = enabled) { go(key) }
                    val ready = state.catalog.facets != null
                    row("watch", WATCH_STATES.first { it.first == draft.watchState() }.second)
                    SheetSwitch("Favorites", draft.favorite, "filter-favorite") { draft = draft.copy(favorite = it) }
                    if (shows) row("status", draft.status?.let { if (it == SeriesStatus.Ended) "Ended" else "Still running" })
                    row("genre", draft.genre, ready)
                    row("studio", draft.studio)
                    if (facets.tags.isNotEmpty() || draft.tag != null) row("tag", draft.tag)
                    row("year", draft.year?.toString(), ready)
                    row("rating", draft.officialRating, ready)
                    row("resolution", if (shows && draft.resolution == VideoResolution.HD) "HD or better" else draft.resolution.summary())
                    row("disc", DISC_TYPES.firstOrNull { it.first == draft.videoType }?.second)
                    if (languages.audio.isNotEmpty() || draft.audio != null) row("audio", draft.audio?.name)
                    if (languages.subtitles.isNotEmpty() || draft.subtitles != null) row("subtitles", draft.subtitles?.name)
                    SheetSwitch("Has subtitles", draft.hasSubtitles, "filter-has-subtitles") { draft = draft.copy(hasSubtitles = it) }
                    SheetSwitch("Has a trailer", draft.hasTrailer, "filter-has-trailer") { draft = draft.copy(hasTrailer = it) }
                    SheetSwitch("Has extras", draft.hasExtras, "filter-has-extras") { draft = draft.copy(hasExtras = it) }
                    row("person", draft.personName ?: draft.personId?.let { "Selected person" })
                }
                "watch" -> Choices("watch", WATCH_STATES, draft.watchState()) { back(draft.withWatchState(it.orEmpty(), it != null)) }
                "status" -> Choices("status", listOf(null to "Any", SeriesStatus.Continuing to "Still running", SeriesStatus.Ended to "Ended"), draft.status) { back(draft.copy(status = it)) }
                "genre" -> Choices("genre", any(facets.genres, draft.genre), draft.genre) { back(draft.copy(genre = it)) }
                "year" -> Choices("year", listOf(null to "Any") + (facets.years + listOfNotNull(draft.year)).distinct().sortedDescending().map { it to it.toString() }, draft.year) { back(draft.copy(year = it)) }
                "rating" -> Choices("rating", any(facets.ratings, draft.officialRating), draft.officialRating) { back(draft.copy(officialRating = it)) }
                "resolution" -> Choices("resolution", (if (shows) listOf(VideoResolution.ANY, VideoResolution.HD, VideoResolution.UHD) else VideoResolution.entries)
                    .map { it to if (shows && it == VideoResolution.HD) "HD or better" else it.summary() }, draft.resolution) { back(draft.copy(resolution = it)) }
                "disc" -> Choices("disc", DISC_TYPES, draft.videoType) { back(draft.copy(videoType = it)) }
                "audio" -> Choices("audio", spoken(languages.audio, draft.audio), draft.audio) { back(draft.copy(audio = it)) }
                "subtitles" -> Choices("subtitles", spoken(languages.subtitles, draft.subtitles), draft.subtitles) { back(draft.copy(subtitles = it)) }
                "studio" -> NamedChoices("Studio", draft.studio, account, library, c) { back(draft.copy(studio = it?.name)) }
                "tag" -> NamedChoices("Tag", draft.tag, account, library, c, facets.tags) { back(draft.copy(tag = it?.name)) }
                "person" -> NamedChoices("Person", draft.personName, account, library, c) { back(draft.copy(personName = it?.name, personId = it?.id)) }
            }
        }
    }
}

/** "Any", then the library's own list; what is chosen stays listed when that list lacks it. */
private fun any(list: List<String>, chosen: String?): List<Pair<String?, String>> = listOf(null to "Any") + (listOfNotNull(chosen) + list).distinct().sorted().map { it to it }
private fun spoken(list: List<LanguageFacet>, chosen: FilterLanguage?): List<Pair<FilterLanguage?, String>> =
    listOf(null to "Any") + (filterLanguages(list, ::trackLanguage) + listOfNotNull(chosen)).distinctBy { it.name }.map { it to it.name }

@Composable
private fun <T> Choices(key: String, choices: List<Pair<T, String>>, chosen: T, choose: (T) -> Unit) =
    choices.forEachIndexed { index, (value, label) -> SheetChoice(label, value == chosen, "filter-$key:$index", entry = value == chosen || index == 0 && choices.none { it.first == chosen }) { choose(value) } }

/** A list too long to read through: found by name. */
@Composable
private fun NamedChoices(label: String, chosen: String?, account: Account, library: MediaItem, c: DesktopController, tags: List<String>? = null, choose: (MediaItem?) -> Unit) {
    var term by remember { mutableStateOf("") }
    var results by remember { mutableStateOf<List<MediaItem>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    val field = remember { FocusRequester() }
    LaunchedEffect(Unit) { withFrameNanos { }; withFrameNanos { }; runCatching { field.requestFocus() } }
    LaunchedEffect(term) {
        if (tags != null) { results = tags.filter { it.contains(term.trim(), true) }.map { MediaItem(it, it, "Tag") }; return@LaunchedEffect }
        if (term.isNotBlank()) delay(250)
        val page = c.client.namedItems(account, "${label}s", library.id, term.trim())
        results = page.success()?.items.orEmpty()
        error = (page as? ClientResult.Failure)?.error?.message
    }
    OutlinedTextField(term, { term = it }, placeholder = { Text("Find a ${label.lowercase()}") }, singleLine = true, leadingIcon = { Icon(app.pictureshow.tvIcon("search"), null, Modifier.size(20.dp)) },
        shape = androidx.compose.foundation.shape.RoundedCornerShape(24.dp), modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp).fillMaxWidth().focusRequester(field).probe("filter-${label.lowercase()}-search"))
    SheetChoice("Any", chosen == null, "filter-${label.lowercase()}:any", entry = false) { choose(null) }
    val found = results
    when {
        error != null -> SheetNote(error.orEmpty())
        found == null -> SheetNote("Loading choices…")
        found.isEmpty() && term.isNotBlank() -> SheetNote("Nothing matches “${term.trim()}”.")
    }
    if (chosen != null && found?.none { it.name == chosen } == true) SheetChoice(chosen, true, entry = false) {}
    found?.take(60)?.forEach { SheetChoice(it.name, it.name == chosen, "filter-${label.lowercase()}:${it.id}", entry = false) { choose(it) } }
}
