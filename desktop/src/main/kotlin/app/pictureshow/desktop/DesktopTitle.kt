/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.desktop

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.HorizontalScrollbar
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.lazy.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.*
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import app.pictureshow.core.*
import app.pictureshow.core.playback.*
import app.pictureshow.ui.*
import coil3.compose.AsyncImage
import java.text.DateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.delay

/** Track indices belong to one file. A version change clears both, including explicit Off. */
data class DesktopSelection(val source: String? = null, val audio: Int? = null, val subtitle: Int? = null, val startTicks: Long? = null)

internal val DesktopSelectionSaver = listSaver<DesktopSelection, Any>(
    save = { listOf(it.source.orEmpty(), it.audio ?: -2, it.subtitle ?: -2) },
    restore = { DesktopSelection((it[0] as String).ifEmpty { null }, (it[1] as Int).takeUnless { n -> n == -2 },
        (it[2] as Int).takeUnless { n -> n == -2 }) }
)

internal fun desktopSeriesQueue(episodes: List<MediaItem>) = episodes
    .filter { !it.isMissing && !it.isFolder && it.type == "Episode" && it.parentIndexNumber != 0 }
    .distinctBy { it.id }.sortedWith(compareBy({ it.parentIndexNumber }, { it.indexNumber }))

@Composable
internal fun endsAtText(positionMs: Long, durationMs: Long, speed: Double = 1.0): String? {
    var now by remember { mutableStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) { while (true) { delay(10000); now = System.currentTimeMillis() } }
    return SeekSteps.endsAtEpochMs(now, positionMs, durationMs, speed)?.let {
        "Ends at " + DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(it))
    }
}

private fun MediaItem.source(pick: DesktopSelection) = mediaSources.firstOrNull { pick.source == null || it.id == pick.source }

@Composable
internal fun DesktopTitle(item: MediaItem, account: Account, pick: DesktopSelection, state: DesktopState) {
    val logo = heroLogo(item)?.let { imageRefUrl(account.server, it, 520) }
    var ready by remember(logo) { mutableStateOf(false) }
    Box(Modifier.semantics { heading(); contentDescription = item.name }) {
        if (!ready) Text(item.name, Modifier.clearAndSetSemantics {}, style = MaterialTheme.typography.headlineMedium)
        if (logo != null) AsyncImage(logo, null, Modifier.size(240.dp, 84.dp), contentScale = ContentScale.Fit,
            alignment = androidx.compose.ui.Alignment.CenterStart, onSuccess = { ready = true }, onError = { ready = false })
    }
    if (item.type == "Episode") Text(listOfNotNull(episodeCode(item), if (ready) item.name else item.seriesName).joinToString(" · "))
    val source = item.source(pick)
    val runtime = source?.runTimeTicks ?: item.runTimeTicks
    val finish = if (!item.isFolder && runtime != null) endsAtText(
        if (state.finished?.itemId == item.id) 0L else item.userData.playbackPositionTicks / 10000, runtime / 10000) else null
    val facts = detailMediaFacts(source, Locale.getDefault().language)
    val line = (listOfNotNull(state.detailLibrary, titleHdrTag(item).takeIf { source == null }, seriesYears(item), item.officialRating, runtimeLabel(runtime), finish) +
        facts.badges).filter(String::isNotBlank).joinToString(" · ")
    if (line.isNotEmpty()) Text(line, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
internal fun ChoiceButton(title: String, labels: List<String>, selected: Int, choose: (Int) -> Unit) {
    if (labels.isEmpty()) return
    var open by remember { mutableStateOf(false) }
    val opener = remember { FocusRequester() }
    val initial = remember { FocusRequester() }
    Box {
        OutlinedButton({ open = true }, Modifier.focusRequester(opener).controlFocus()) {
            Text("$title  ·  ${labels.getOrNull(selected) ?: "Automatic"}  ▾")
        }
        DesktopDropdownMenu(open, { open = false }, opener, initial) {
            labels.forEachIndexed { index, label ->
                DropdownMenuItem(text = { Text(if (index == selected) "✓  $label" else label) },
                    modifier = if (index == selected.coerceIn(labels.indices)) Modifier.focusRequester(initial) else Modifier,
                    onClick = { open = false; choose(index) })
            }
        }
    }
}

@Composable
internal fun TitleTracks(item: MediaItem, pick: DesktopSelection, change: (DesktopSelection) -> Unit) {
    val source = item.source(pick) ?: return
    val language = Locale.getDefault().language
    val audio = source.mediaStreams.filter { it.type == MediaStreamType.Audio }
    val subs = source.mediaStreams.filter { it.type == MediaStreamType.Subtitle }
    val versions = item.mediaSources.filter { !it.id.isNullOrBlank() }
    if (versions.size <= 1 && audio.size <= 1 && subs.isEmpty()) return
    var open by remember(item.id) { mutableStateOf(false) }
    val opener = remember { FocusRequester() }
    val keys = DesktopMenuRegistration(open, opener) { open = false }
    val ai = pick.audio ?: openingAudioIndex(source, language)
    val si = pick.subtitle ?: openingSubtitleIndex(source, language, null)
    val summary = listOfNotNull(
        source.name?.takeIf { versions.size > 1 },
        audio.firstOrNull { it.index == ai }?.let(::shortTrackLabel),
        if (subs.isEmpty()) null else subs.firstOrNull { it.index == si }?.let { "Subtitles · ${shortTrackLabel(it)}" } ?: "Subtitles off"
    ).joinToString("  ·  ")
    TextButton({ open = true }, Modifier.focusRequester(opener).controlFocus().probe("title-tracks")) {
        Text("${summary.ifBlank { "Version & tracks" }}  ▾")
    }
    if (open) AlertDialog(onDismissRequest = { open = false }, modifier = Modifier.onPreviewKeyEvent(keys),
        title = { Text(if (versions.size > 1) "Version & tracks" else "Audio & subtitles") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (versions.size > 1) ChoiceButton("Version", versions.mapIndexed { i, v -> v.name?.takeIf(String::isNotBlank) ?: "Version ${i+1}" },
                    versions.indexOf(source)) { change(DesktopSelection(versions[it].id)) }
                if (audio.isNotEmpty()) ChoiceButton("Audio", trackLabels(audio), audio.indexOfFirst { it.index == ai }) {
                    change(pick.copy(source = source.id, audio = audio[it].index))
                }
                if (subs.isNotEmpty()) ChoiceButton("Subtitles", listOf("Off") + trackLabels(subs), 1 + subs.indexOfFirst { it.index == si }) {
                    change(pick.copy(source = source.id, subtitle = subs.getOrNull(it - 1)?.index ?: -1))
                }
            }
        }, confirmButton = { Button({ open = false }) { Text("Done") } })
}

@Composable
internal fun TitleRows(item: MediaItem, account: Account, c: DesktopController, pick: DesktopSelection) {
    val people = item.people.filter { it.id.isNotBlank() }.distinctBy { it.id }
    val chapters = chapterCards(item.chapters)
    val frames = remember(account) { c.homeFrames(account) }
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (people.isNotEmpty()) {
            CatalogHeading("Cast & crew", section = true)
            CatalogLane("credits", people.first().id) {
                DesktopShelf(14) {
                    items(people, key = { it.id }) { person ->
                        val face = MediaItem(person.id, person.name, "Person", imageTags =
                            person.primaryImageTag?.let { mapOf("Primary" to it) }.orEmpty())
                        val role = personCredit(person)
                        CatalogCard(face, account, false, { c.person(face) }, Modifier.width(144.dp).catalogLaneItem(face.id).focusOutline().probe("credit:${face.id}"),
                            announcement = listOfNotNull(face.name, role).joinToString(", "), subtitle = role.orEmpty())
                    }
                }
            }
        }
        if (chapters.isNotEmpty()) {
            CatalogHeading("Chapters", section = true)
            val times = chapterRowTimesOnly(item)
            CatalogLane("chapters", "0") {
                DesktopShelf(12) {
                    items(chapters, key = { it.index }) { card ->
                        val start = { c.play(item, selection = pick.copy(startTicks = card.startTicks)) }
                        val tile = Modifier.catalogLaneItem(card.index.toString()).focusOutline().probe("chapter:${card.index}")
                        if (times) OutlinedButton(onClick = start, modifier = tile) {
                            Text(if (card.name == "Chapter ${card.index + 1}") card.start else "${card.start} · ${card.name}")
                        } else OutlinedCard(onClick = start,
                            modifier = tile.width(216.dp)) {
                            ChapterStill(item, account, card, frames)
                            Column(Modifier.padding(12.dp)) {
                                Text(card.name, style = MaterialTheme.typography.titleSmall)
                                Text(card.start, color = MaterialTheme.colorScheme.primary)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ChapterStill(item: MediaItem, account: Account, card: ChapterCard, frames: DesktopHomeFrames) {
    val art = Modifier.fillMaxWidth().aspectRatio(16f / 9)
    val chapter = item.chapters[card.index]
    val source = item.trickplay.keys.firstOrNull { it == item.id } ?: item.trickplay.keys.singleOrNull()
    val tile = source?.let { chooseTrickplay(item, it, 320) }?.let { trickplayTile(it, chapter.startMs) }
    val tag = chapter.imageTag
    when {
        !tag.isNullOrBlank() -> CatalogArtwork(item, account, true, art, artworkUrl = chapterImageUrl(account.server, item.id, card.index, tag))
        tile != null -> DesktopResumeArt(frames, account, item, ResumeTrickplayTarget(source, tile, chapter.startMs), true, art)
        else -> CatalogArtwork(item, account, true, art)
    }
}

/** Give long shelves a handle for mice without horizontal scrolling. */
@Composable
internal fun DesktopShelf(gap: Int = 16, content: LazyListScope.() -> Unit) {
    val list = rememberLazyListState()
    Column {
        LazyRow(state = list, horizontalArrangement = Arrangement.spacedBy(gap.dp), content = content)
        if (list.canScrollForward || list.canScrollBackward) {
            HorizontalScrollbar(rememberScrollbarAdapter(list), Modifier.fillMaxWidth().padding(top = 6.dp))
        }
    }
}
