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

private val WATCH_STATES get() = listOf(null to tr("Any"), "unwatched" to tr("Unwatched"), "in-progress" to tr("In progress"), "watched" to tr("Watched"))
private val DISC_TYPES get() = listOf(null to tr("Any"), "Dvd" to "DVD", "BluRay" to "Blu-ray", "Iso" to "ISO", "VideoFile" to tr("Video file"))
private fun LibraryFilters.watchState(): String? = when { unwatched -> "unwatched"; inProgress -> "in-progress"; watched -> "watched"; else -> null }

/** What the sheet's button will show, said before it is pressed. */
internal fun filterResultLabel(matching: Int?, collectionType: String?, filtered: Boolean): String {
    if (matching == null) return tr("Show results")
    val count = "count" to counted(matching)
    val some = filtered || matching == 1
    return when (collectionType) {
        "movies" -> if (matching == 0) tr("No movies match") else if (some) trn(matching, "Show {count} movie", "Show {count} movies", count)
            else trn(matching, "Show all {count} movie", "Show all {count} movies", count)
        "tvshows" -> if (matching == 0) tr("No shows match") else if (some) trn(matching, "Show {count} show", "Show {count} shows", count)
            else trn(matching, "Show all {count} show", "Show all {count} shows", count)
        else -> if (matching == 0) tr("No titles match") else if (some) trn(matching, "Show {count} title", "Show {count} titles", count)
            else trn(matching, "Show all {count} title", "Show all {count} titles", count)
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
        ToolButton(if (count == 0) tr("Filter") else trn(count, "{n} filter", "{n} filters"), touchActionIcon("filter"), "filters", Modifier.focusRequester(opener), on = count > 0) { open = true }
        val titles = mapOf("watch" to tr("Watched or not"), "status" to tr("Still being made"), "genre" to tr("Genre"), "studio" to tr("Studio"), "tag" to tr("Tag"), "year" to tr("Year"), "rating" to tr("Age rating"),
            "resolution" to tr("Picture quality"), "disc" to tr("Disc type"), "audio" to tr("Audio language"), "subtitles" to tr("Subtitle language"), "person" to tr("Person"))
        DesktopSheet(open, page?.let { titles[it] } ?: tr("Filter"), opener, ::close, width = WideLook.sheetWidth, side = true, tag = "filter-sheet", page = page ?: "all",
            onBack = if (page != null) ({ page = null }) else null,
            footer = if (page != null) null else ({
                Button({ close(); c.setLibraryFilters(draft) }, Modifier.weight(1f).controlFocus(allowInModal = true).probe("filter-apply")) {
                    Text(filterResultLabel(matching, library.collectionType, draft.active), Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                }
                TextButton({ draft = LibraryFilters() }, Modifier.controlFocus(allowInModal = true).probe("filter-clear"), enabled = draft.active) { Text(tr("Clear all")) }
            })) {
            fun back(change: LibraryFilters) { draft = change; page = null }
            when (page) {
                null -> {
                    state.catalog.facetsError?.let { SheetNote(it); SheetRow(tr("Try again"), tag = "filter-retry", opens = false) { c.loadFacets() } }
                    @Composable fun row(key: String, value: String?, enabled: Boolean = true) =
                        SheetRow(titles.getValue(key), value ?: tr("Any"), "filter-$key", entry = (from ?: "watch") == key, enabled = enabled) { go(key) }
                    val ready = state.catalog.facets != null
                    row("watch", WATCH_STATES.first { it.first == draft.watchState() }.second)
                    SheetSwitch(tr("Favorites"), draft.favorite, "filter-favorite") { draft = draft.copy(favorite = it) }
                    if (shows) row("status", draft.status?.let { if (it == SeriesStatus.Ended) tr("Ended") else tr("Still running") })
                    row("genre", draft.genre, ready)
                    row("studio", draft.studio)
                    if (facets.tags.isNotEmpty() || draft.tag != null) row("tag", draft.tag)
                    row("year", draft.year?.toString(), ready)
                    row("rating", draft.officialRating, ready)
                    row("resolution", if (shows && draft.resolution == VideoResolution.HD) tr("HD or better") else draft.resolution.summary())
                    row("disc", DISC_TYPES.firstOrNull { it.first == draft.videoType }?.second)
                    if (languages.audio.isNotEmpty() || draft.audio != null) row("audio", draft.audio?.name)
                    if (languages.subtitles.isNotEmpty() || draft.subtitles != null) row("subtitles", draft.subtitles?.name)
                    SheetSwitch(tr("Has subtitles"), draft.hasSubtitles, "filter-has-subtitles") { draft = draft.copy(hasSubtitles = it) }
                    SheetSwitch(tr("Has a trailer"), draft.hasTrailer, "filter-has-trailer") { draft = draft.copy(hasTrailer = it) }
                    SheetSwitch(tr("Has extras"), draft.hasExtras, "filter-has-extras") { draft = draft.copy(hasExtras = it) }
                    row("person", draft.personName ?: draft.personId?.let { tr("Selected person") })
                }
                "watch" -> Choices("watch", WATCH_STATES, draft.watchState()) { back(draft.withWatchState(it.orEmpty(), it != null)) }
                "status" -> Choices("status", listOf(null to tr("Any"), SeriesStatus.Continuing to tr("Still running"), SeriesStatus.Ended to tr("Ended")), draft.status) { back(draft.copy(status = it)) }
                "genre" -> Choices("genre", any(facets.genres, draft.genre), draft.genre) { back(draft.copy(genre = it)) }
                "year" -> Choices("year", listOf(null to tr("Any")) + (facets.years + listOfNotNull(draft.year)).distinct().sortedDescending().map { it to it.toString() }, draft.year) { back(draft.copy(year = it)) }
                "rating" -> Choices("rating", any(facets.ratings, draft.officialRating), draft.officialRating) { back(draft.copy(officialRating = it)) }
                "resolution" -> Choices("resolution", (if (shows) listOf(VideoResolution.ANY, VideoResolution.HD, VideoResolution.UHD) else VideoResolution.entries)
                    .map { it to if (shows && it == VideoResolution.HD) tr("HD or better") else it.summary() }, draft.resolution) { back(draft.copy(resolution = it)) }
                "disc" -> Choices("disc", DISC_TYPES, draft.videoType) { back(draft.copy(videoType = it)) }
                "audio" -> Choices("audio", spoken(languages.audio, draft.audio), draft.audio) { back(draft.copy(audio = it)) }
                "subtitles" -> Choices("subtitles", spoken(languages.subtitles, draft.subtitles), draft.subtitles) { back(draft.copy(subtitles = it)) }
                "studio" -> NamedChoices("Studio", tr("Find a studio"), draft.studio, account, library, c) { back(draft.copy(studio = it?.name)) }
                "tag" -> NamedChoices("Tag", tr("Find a tag"), draft.tag, account, library, c, facets.tags) { back(draft.copy(tag = it?.name)) }
                "person" -> NamedChoices("Person", tr("Find a person"), draft.personName, account, library, c) { back(draft.copy(personName = it?.name, personId = it?.id)) }
            }
        }
    }
}

/** tr("Any"), then the library's own list; what is chosen stays listed when that list lacks it. */
private fun any(list: List<String>, chosen: String?): List<Pair<String?, String>> = listOf(null to tr("Any")) + (listOfNotNull(chosen) + list).distinct().sorted().map { it to it }
private fun spoken(list: List<LanguageFacet>, chosen: FilterLanguage?): List<Pair<FilterLanguage?, String>> =
    listOf(null to tr("Any")) + (filterLanguages(list, ::trackLanguage) + listOfNotNull(chosen)).distinctBy { it.name }.map { it to it.name }

@Composable
private fun <T> Choices(key: String, choices: List<Pair<T, String>>, chosen: T, choose: (T) -> Unit) =
    choices.forEachIndexed { index, (value, label) -> SheetChoice(label, value == chosen, "filter-$key:$index", entry = value == chosen || index == 0 && choices.none { it.first == chosen }) { choose(value) } }

/** A list too long to read through: found by name. */
@Composable
private fun NamedChoices(kind: String, find: String, chosen: String?, account: Account, library: MediaItem, c: DesktopController, tags: List<String>? = null, choose: (MediaItem?) -> Unit) {
    var term by remember { mutableStateOf("") }
    var results by remember { mutableStateOf<List<MediaItem>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    val field = remember { FocusRequester() }
    LaunchedEffect(Unit) { withFrameNanos { }; withFrameNanos { }; runCatching { field.requestFocus() } }
    LaunchedEffect(term) {
        if (tags != null) { results = tags.filter { it.contains(term.trim(), true) }.map { MediaItem(it, it, "Tag") }; return@LaunchedEffect }
        if (term.isNotBlank()) delay(250)
        val page = c.client.namedItems(account, "${kind}s", library.id, term.trim())
        results = page.success()?.items.orEmpty()
        error = (page as? ClientResult.Failure)?.error?.message
    }
    OutlinedTextField(term, { term = it }, placeholder = { Text(find) }, singleLine = true, leadingIcon = { Icon(app.pictureshow.tvIcon("search"), null, Modifier.size(20.dp)) },
        shape = androidx.compose.foundation.shape.RoundedCornerShape(24.dp), modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp).fillMaxWidth().focusRequester(field).probe("filter-${kind.lowercase()}-search"))
    SheetChoice(tr("Any"), chosen == null, "filter-${kind.lowercase()}:any", entry = false) { choose(null) }
    val found = results
    when {
        error != null -> SheetNote(error.orEmpty())
        found == null -> SheetNote(tr("Loading choices…"))
        found.isEmpty() && term.isNotBlank() -> SheetNote(tr("No results for “{term}”", "term" to term.trim()))
    }
    if (chosen != null && found?.none { it.name == chosen } == true) SheetChoice(chosen, true, entry = false) {}
    found?.take(60)?.forEach { SheetChoice(it.name, it.name == chosen, "filter-${kind.lowercase()}:${it.id}", entry = false) { choose(it) } }
}
