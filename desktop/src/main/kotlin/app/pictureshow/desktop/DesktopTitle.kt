/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.desktop

import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.*
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.pictureshow.core.*
import app.pictureshow.core.playback.*
import app.pictureshow.touchActionIcon
import app.pictureshow.tvIcon
import app.pictureshow.ui.*
import java.text.DateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.delay

/** Track indices belong to one file. A version change clears both, including explicit Off. */
data class DesktopSelection(val source: String? = null, val audio: Int? = null, val subtitle: Int? = null, val startTicks: Long? = null)

/**
 * What a viewer changed in the player once it had played. The title's page keeps its own pick for the next Play, and that
 * older one must not come back over this (PLAY-65).
 */
data class DesktopLaterPick(val source: String?, val audio: Int, val subtitle: Int, val audioPicked: Boolean, val subtitlePicked: Boolean) {
    /** A page without a pick stays without one: the server remembers what was reported. */
    fun over(pick: DesktopSelection): DesktopSelection = if (pick == DesktopSelection()) pick else
        DesktopSelection(source ?: pick.source, audio.takeIf { audioPicked || pick.audio != null }, subtitle.takeIf { subtitlePicked || pick.subtitle != null })
}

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

/** A version without an ID can't be asked for, so it stands for the title only when there is no other. */
internal fun MediaItem.source(pick: DesktopSelection) = if (pick.source != null) mediaSources.firstOrNull { it.id == pick.source } else
    mediaSources.firstOrNull { !it.id.isNullOrBlank() } ?: mediaSources.firstOrNull()

/** The title with the place and length of the version that will play, where the server keeps one for it. */
internal fun MediaItem.at(source: MediaSourceInfo?, place: ItemUserData?): MediaItem = if (place == null) this else copy(
    runTimeTicks = source?.runTimeTicks ?: runTimeTicks,
    userData = userData.copy(playbackPositionTicks = PlayChoices.position(userData, place), playedPercentage = null))
private val OverArt = Shadow(Color.Black.copy(alpha = .6f), androidx.compose.ui.geometry.Offset(0f, 1f), 10f)

/**
 * A title's page: its picture across the top of the window, its name in its own letters, one line of facts, what to do,
 * then the story, and the shelves under it.
 */
@Composable
internal fun DetailPage(state: DesktopState, c: DesktopController) {
    val item = state.detail ?: return
    val account = state.account ?: return
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val page = maxWidth
        val inset = LocalPageInset.current
        val pictured = heroBackdrop(item) != null
        val tall = minOf(maxHeight * .82f, maxWidth * .6f)
        // The words stand on the picture's foot. A window too short for both starts them under the way back.
        val words = if (pictured) minOf(maxHeight * .68f, maxWidth * .5f) else 0.dp
        var picked by rememberSaveable(item.id, stateSaver = DesktopSelectionSaver) { mutableStateOf(DesktopSelection()) }
        val selection = state.laterPicks[desktopPickKey(account, item.id)]?.over(picked) ?: picked
        // Another version may have been left somewhere else; Resume says where that one starts.
        val place by produceState<ItemUserData?>(null, account.key, item.id, item.userData, selection.source) {
            value = null
            value = selection.source?.takeIf { it != item.id }?.let { c.versionPlace(account, it) }
        }
        val shown = item.at(item.source(selection), place)
        val list = rememberLazyListState()
        if (pictured) DetailPicture(account, item, list, Modifier.fillMaxWidth().height(tall))
        CatalogTabScope(Modifier.fillMaxSize()) {
            LazyColumn(Modifier.fillMaxSize().probe("detail"), state = list, contentPadding = PaddingValues(bottom = 40.dp), verticalArrangement = Arrangement.spacedBy(26.dp)) {
                item(key = "title") {
                    Box(Modifier.fillMaxWidth().heightIn(min = words).padding(start = inset, end = inset, top = HEADER_HEIGHT + 8.dp), contentAlignment = Alignment.BottomStart) {
                        TitleWords(state, c, shown, account, page, selection) { c.forgetLaterPick(account, item.id); picked = it }
                    }
                }
                if (state.seasons.isNotEmpty()) item(key = "seasons") {
                    CatalogLane("seasons", state.selectedSeason?.id ?: state.seasons.firstOrNull()?.id) {
                        DesktopLane(gap = 10.dp) { items(state.seasons, key = { it.id }) { s ->
                            SeasonChip(s.name, state.selectedSeason?.id == s.id, Modifier.catalogLaneItem(s.id), "season:${s.id}") { c.selectSeason(s) }
                        } }
                    }
                }
                if (state.episodes.isNotEmpty()) item(key = "episodes") {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        ShelfHeading(state.selectedSeason?.name?.let { "$it episodes" } ?: "Episodes")
                        val next = state.seriesNext?.id ?: item.id
                        val at = state.episodes.indexOfFirst { it.id == next }
                        val lane = rememberLazyListState((at - 1).coerceAtLeast(0))
                        CatalogLane("episodes", state.episodes.first().id) {
                            DesktopLane(state = lane) { items(state.episodes, key = { it.id }) { episode -> EpisodeCard(episode, account, stillWidth(page)) { c.detail(episode) } } }
                        }
                    }
                }
                item(key = "title-rows") { TitleRows(item, account, c, selection, page) }
                item(key = "discovery") { DetailDiscoveryRows(state, c, page) }
            }
        }
        VerticalScrollbar(rememberScrollbarAdapter(list), Modifier.align(Alignment.CenterEnd).fillMaxHeight().padding(top = HEADER_HEIGHT, bottom = 4.dp, end = 2.dp))
    }
}

/** Behind the page from the window's top edge; it leaves with the page as that scrolls. */
@Composable
private fun DetailPicture(account: Account, item: MediaItem, list: LazyListState, modifier: Modifier) {
    val ground = MaterialTheme.colorScheme.background
    val clear = ground.copy(alpha = 0f)
    Box(modifier.graphicsLayer {
        val gone = list.firstVisibleItemIndex > 0
        translationY = if (gone) 0f else -list.firstVisibleItemScrollOffset.toFloat()
        alpha = if (gone) 0f else 1f
    }) {
        key(item.id) { DesktopHomeBackdrop(account, item, Modifier.fillMaxSize(), BiasAlignment(0f, -.6f)) }
        Box(Modifier.fillMaxSize().background(remember(ground) { Brush.horizontalGradient(0f to ground.copy(alpha = .94f), .34f to ground.copy(alpha = .82f), .5f to ground.copy(alpha = .56f), .78f to clear) }))
        Box(Modifier.fillMaxSize().background(remember(ground) { Brush.verticalGradient(0f to Color(0x59090A0E), .14f to Color.Transparent, .38f to clear, .74f to ground.copy(alpha = .58f), 1f to ground) }))
    }
}

@Composable
private fun TitleWords(state: DesktopState, c: DesktopController, item: MediaItem, account: Account, page: Dp, selection: DesktopSelection, onSelection: (DesktopSelection) -> Unit) {
    val target = if (item.type == "Series") state.seriesNext else detailPlayItem(item, emptyList(), state.episodes)
    val container = item.type in setOf("Series", "Season")
    val body = MaterialTheme.typography.bodyLarge.copy(shadow = OverArt)
    // The words keep a line one can read; the row of actions may use the width there is.
    val words = Modifier.widthIn(max = 736.dp)
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Column(words, verticalArrangement = Arrangement.spacedBy(10.dp)) {
            DesktopTitle(item, account, selection, state, page)
            // PLAY-17: the return from a viewing that played to its end says so, above the actions.
            state.finished?.takeIf { it.itemId == item.id }?.let { Text(it.line, Modifier.semantics { liveRegion = LiveRegionMode.Polite }.probe("finished"), style = body) }
        }
        LaunchedEffect(state.returnFocus, state.busy, item.id) { if (state.returnFocus == "play" && !state.busy) { withFrameNanos { }; DesktopUiProbe.requestFocus["play"]?.requestFocus(); c.returnFocusDone() } }
        val (label, fromStart) = if (container) detailPrimaryLabel(item, target) to false else desktopDetailPlay(item, state.finished)
        val resume = target?.takeUnless { fromStart }?.let(::resumeProgress)
        FlowRow(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(12.dp), itemVerticalAlignment = Alignment.Top) {
            // Play and its other start stay together, and so do the marks: a narrow window puts one row under the other.
            FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(12.dp), itemVerticalAlignment = Alignment.CenterVertically) {
            // A season's and a show's words already hold the time left.
            PlayPill(label, resume?.takeIf { !container }?.remaining?.let { detailPillTimeLeft(target) }, resume?.fraction, !state.busy && !item.isMissing) { c.play(item, fromStart, selection = selection) }
            if (resume != null) QuietButton({ c.play(item, true, selection = selection) }, Modifier.controlFocus().heightIn(min = 52.dp).probe("play-start"), enabled = !state.busy, overArt = true) {
                Icon(tvIcon("restart"), null, Modifier.size(20.dp)); Text("Play from start", Modifier.padding(start = 8.dp), style = MaterialTheme.typography.titleSmall)
            }
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) { TitleActions(state, c, item, selection) }
        }
        Column(words, verticalArrangement = Arrangement.spacedBy(10.dp)) {
            TitleTracks(item, selection, onSelection)
            detailTagline(item)?.let { Text(it, style = body.copy(fontWeight = FontWeight.Medium)) }
            item.overview?.let { TitleStory(it, item.id) }
            val credits = listOfNotNull(item.genres.joinToString(" · ").takeIf(String::isNotBlank), detailCreditsLine(item.people))
            if (credits.isNotEmpty()) Column(verticalArrangement = Arrangement.spacedBy(4.dp)) { credits.forEach { Text(it, style = MaterialTheme.typography.bodyMedium.copy(shadow = OverArt), color = Color.White.copy(alpha = .78f)) } }
        }
    }
}

/** Play, or Resume with what is left of it and how far it is. */
@Composable
private fun PlayPill(label: String, left: String?, fraction: Float?, enabled: Boolean, onClick: () -> Unit) {
    Button(onClick, Modifier.widthIn(min = 176.dp).heightIn(min = 52.dp).controlFocus().probe("play").semantics { left?.let { stateDescription = it } }, enabled = enabled, contentPadding = PaddingValues(start = 20.dp, end = 26.dp)) {
        Box(contentAlignment = Alignment.Center) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(touchActionIcon("play"), null, Modifier.size(22.dp))
                Text(label, Modifier.padding(start = 8.dp).weight(1f, fill = false), style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                left?.let { Text(" · $it", Modifier.clearAndSetSemantics {}, style = MaterialTheme.typography.bodyMedium, color = LocalContentColor.current.copy(alpha = .78f), maxLines = 1) }
            }
            if (fraction != null) Box(Modifier.matchParentSize(), contentAlignment = Alignment.BottomStart) {
                Box(Modifier.offset(y = 9.dp).fillMaxWidth().height(3.dp).clip(CircleShape).background(LocalContentColor.current.copy(alpha = .22f))) {
                    Box(Modifier.fillMaxWidth(fraction.coerceIn(0f, 1f)).fillMaxHeight().clip(CircleShape).background(LocalContentColor.current))
                }
            }
        }
    }
}

/** A round mark with a word under it. */
@Composable
internal fun TitleAction(icon: ImageVector, caption: String, tag: String, modifier: Modifier = Modifier, on: Boolean = false, spoken: String = caption, state: String? = null, enabled: Boolean = true, onClick: () -> Unit) {
    val interaction = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val width = 76.dp * LocalDensity.current.fontScale.coerceIn(1f, 1.7f)
    Column(
        modifier.width(width).controlFocus(RoundedCornerShape(14.dp)).probe(tag).clip(RoundedCornerShape(14.dp)).clickable(interaction, LocalIndication.current, enabled, role = Role.Button, onClick = onClick)
            .semantics(mergeDescendants = true) { contentDescription = spoken; state?.let { stateDescription = it } }.padding(vertical = 2.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        val tint = if (on) MaterialTheme.colorScheme.primary else Color.White
        Box(Modifier.size(40.dp).background(if (hovered) Color(0xB3383641) else Color(0x8C1D1B22), CircleShape).border(1.dp, if (on) MaterialTheme.colorScheme.primary.copy(alpha = .6f) else Color.White.copy(alpha = .22f), CircleShape), contentAlignment = Alignment.Center) {
            Icon(icon, null, Modifier.size(20.dp), tint = if (enabled) tint else tint.copy(alpha = .4f))
        }
        Text(caption, Modifier.clearAndSetSemantics {}, style = MaterialTheme.typography.labelSmall.copy(shadow = OverArt), color = tint.copy(alpha = if (enabled) .92f else .4f), textAlign = TextAlign.Center, maxLines = 2)
    }
}

@Composable
private fun TitleActions(state: DesktopState, c: DesktopController, item: MediaItem, selection: DesktopSelection) {
    if (!item.isMissing) TitleAction(touchActionIcon(if (item.isWatched) "watched" else "watched-outline"), if (item.isWatched) "Watched" else "Mark watched", "watched", on = item.isWatched,
        spoken = if (item.isWatched) "Mark unwatched" else "Mark watched", state = if (item.isWatched) "Watched" else "Not watched") { c.toggleWatched() }
    val favorite = item.userData.isFavorite
    TitleAction(touchActionIcon(if (favorite) "heart" else "heart-outline"), "Favorite", "favorite", on = favorite,
        spoken = if (favorite) "Remove from favorites" else "Add to favorites", state = if (favorite) "Favorite" else "Not a favorite") { c.toggleFavorite() }
    // OFF-04a: this title's own download, and the way to start one (OFF-01).
    val offline by c.offline.state.collectAsState()
    if (!item.isMissing) DesktopDetailDownload(item, offline, c.offline)
    if (!item.isFolder && !item.isMissing && item.type in DESKTOP_REMOTE_VIDEO_TYPES + "Audio") DesktopPlayOnButton(c, item)
    DesktopTitleMenu(state, c, item, selection)
}

/** Its own lettering, the part of the show it is, and one line of facts. */
@Composable
internal fun DesktopTitle(item: MediaItem, account: Account, pick: DesktopSelection, state: DesktopState, page: Dp = 1200.dp) {
    val part = item.type == "Episode" || item.type == "Season"
    val name = if (part) item.seriesName ?: item.name else item.name
    DesktopTitleArt(account, item, name, (page * .085f).coerceIn(76.dp, 132.dp), (page * .34f).coerceIn(240.dp, 416.dp))
    if (part) Text(episodeTitle(item).ifBlank { item.name }, Modifier.semantics { heading() }, style = MaterialTheme.typography.headlineSmall.copy(shadow = OverArt, fontWeight = FontWeight.Medium), maxLines = 2, overflow = TextOverflow.Ellipsis)
    val source = item.source(pick)
    val runtime = source?.runTimeTicks ?: item.runTimeTicks
    val finish = if (!item.isFolder && runtime != null) endsAtText(
        if (state.finished?.itemId == item.id) 0L else item.userData.playbackPositionTicks / 10000, runtime / 10000) else null
    val line = listOfNotNull(episodeCode(item).takeIf { item.type == "Episode" }, seriesYears(item), item.officialRating, item.communityRating?.takeIf { it.isFinite() && it > 0 }?.let { "★ ${"%.1f".format(it)}" }, runtimeLabel(runtime), finish)
        .filter(String::isNotBlank).joinToString(" · ")
    if (line.isNotEmpty()) Text(line, style = MaterialTheme.typography.bodyLarge.copy(shadow = OverArt), color = Color.White.copy(alpha = .88f))
}

/** Four lines, then More: the shelves below stay within reach. A short one has nothing to open. */
@Composable
private fun TitleStory(story: String, id: String) {
    var open by rememberSaveable(id) { mutableStateOf(false) }
    var cut by remember(story) { mutableStateOf(false) }
    Column {
        Text(story, Modifier.widthIn(max = 640.dp), style = MaterialTheme.typography.bodyLarge.copy(shadow = OverArt), maxLines = if (open) Int.MAX_VALUE else 4, overflow = TextOverflow.Ellipsis, onTextLayout = { if (!open) cut = it.hasVisualOverflow })
        if (cut || open) Text(if (open) "Less" else "More", Modifier.offset(x = (-8).dp).controlFocus(RoundedCornerShape(8.dp)).probe("story-more").clip(RoundedCornerShape(8.dp)).clickable(role = Role.Button) { open = !open }.padding(horizontal = 8.dp, vertical = 4.dp),
            style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
    }
}

/**
 * What Play will open: the picture, the sound and the subtitles, in one line. Where a title has more than one of any, the
 * line is a button, and its sheet has a row for each with what is chosen at the right.
 */
@Composable
internal fun TitleTracks(item: MediaItem, pick: DesktopSelection, change: (DesktopSelection) -> Unit) {
    val source = item.source(pick)
    val quiet = MaterialTheme.typography.bodyMedium.copy(shadow = OverArt)
    if (source == null) {
        titleHdrTag(item)?.let { Text(it, style = quiet, color = Color.White.copy(alpha = .78f)) }
        return
    }
    val language = Locale.getDefault().language
    val audio = source.mediaStreams.filter { it.type == MediaStreamType.Audio }
    val subs = source.mediaStreams.filter { it.type == MediaStreamType.Subtitle }
    val versions = item.mediaSources.filter { !it.id.isNullOrBlank() }
    val ai = pick.audio ?: openingAudioIndex(source, language)
    val si = pick.subtitle ?: openingSubtitleIndex(source, language, null)
    fun version(i: Int) = versions[i].name?.takeIf(String::isNotBlank) ?: "Version ${i + 1}"
    val sound = audio.firstOrNull { it.index == ai }?.let(::shortTrackLabel)
    val facts = detailMediaFacts(source, language).badges
    // PLAY-65: the shared line where there is something to choose; without a choice, what the file is.
    if (!PlayChoices.offered(versions.ifEmpty { listOf(source) })) {
        (facts + listOfNotNull(sound)).takeIf { it.isNotEmpty() }?.let { Text(it.joinToString(" · "), style = quiet, color = Color.White.copy(alpha = .78f)) }
        return
    }
    val line = PlayChoices.line(PlayChoices.of(source, ai, si), versions.ifEmpty { listOf(source) }, ::trackLanguage)
    var open by remember(item.id) { mutableStateOf(false) }
    var list by remember(item.id) { mutableStateOf<String?>(null) }
    var from by remember(item.id) { mutableStateOf<String?>(null) }
    val opener = remember { FocusRequester() }
    Box {
        Row(Modifier.offset(x = (-10).dp).focusRequester(opener).controlFocus(RoundedCornerShape(10.dp)).probe("title-tracks").clip(RoundedCornerShape(10.dp))
            .clickable(role = Role.Button, onClickLabel = "Choose version, audio or subtitles") { open = true }.heightIn(min = 36.dp).padding(horizontal = 10.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(line, Modifier.weight(1f, fill = false), style = quiet, color = Color.White.copy(alpha = .86f), maxLines = 2, overflow = TextOverflow.Ellipsis)
            Icon(touchActionIcon("chevron-down"), null, Modifier.padding(start = 4.dp).size(18.dp), tint = Color.White.copy(alpha = .8f))
        }
        val name = if (versions.size > 1) "Version & tracks" else "Audio & subtitles"
        DesktopSheet(open, list ?: name, opener, { open = false; list = null; from = null }, width = 440.dp, tag = "title-tracks-sheet", page = list ?: name, onBack = if (list != null) ({ list = null }) else null) {
            fun go(to: String) { from = to; list = to }
            fun done(next: DesktopSelection) { change(next); list = null }
            when (list) {
                "Version" -> versions.forEachIndexed { i, v -> SheetChoice(version(i), v === source, "title-version:$i") { done(DesktopSelection(v.id)) } }
                "Audio" -> trackLabels(audio).forEachIndexed { i, label -> SheetChoice(label, audio[i].index == ai, "title-audio:$i") { done(pick.copy(source = source.id, audio = audio[i].index)) } }
                "Subtitles" -> (listOf("Off") + trackLabels(subs)).forEachIndexed { i, label ->
                    val index = subs.getOrNull(i - 1)?.index ?: -1
                    SheetChoice(label, index == si || i == 0 && subs.none { it.index == si }, "title-subtitles:$i") { done(pick.copy(source = source.id, subtitle = index)) }
                }
                else -> {
                    if (facts.isNotEmpty()) SheetNote(facts.joinToString(" · "))
                    if (versions.size > 1) SheetRow("Version", version(versions.indexOf(source).coerceAtLeast(0)), "title-row:version", entry = from == null || from == "Version") { go("Version") }
                    if (audio.isNotEmpty()) SheetRow("Audio", sound ?: "Automatic", "title-row:audio", entry = from == "Audio" || from == null && versions.size <= 1, opens = audio.size > 1, enabled = audio.size > 1) { go("Audio") }
                    if (subs.isNotEmpty()) SheetRow("Subtitles", subs.firstOrNull { it.index == si }?.let(::shortTrackLabel) ?: "Off", "title-row:subtitles", entry = from == "Subtitles" || from == null && versions.size <= 1 && audio.size <= 1) { go("Subtitles") }
                    SheetNote("For this title. Playback settings hold what every title starts with.")
                }
            }
        }
    }
}

@Composable
private fun SeasonChip(name: String, selected: Boolean, modifier: Modifier, tag: String, onClick: () -> Unit) {
    val shape = RoundedCornerShape(10.dp)
    Box(modifier.heightIn(min = 42.dp).controlFocus(shape).probe(tag).clip(shape).background(if (selected) MaterialTheme.colorScheme.primary.copy(alpha = .28f) else Color.White.copy(alpha = .08f))
        .selectableTab(selected, onClick).padding(horizontal = 18.dp, vertical = 9.dp), contentAlignment = Alignment.Center) {
        Text(name, style = MaterialTheme.typography.labelLarge, color = if (selected) Color.White else MaterialTheme.colorScheme.onSurface)
    }
}
private fun Modifier.selectableTab(selected: Boolean, onClick: () -> Unit) = then(Modifier.clickable(role = Role.Tab, onClick = onClick).semantics { this.selected = selected })

/** A still with its number and name, how long it is and what happens (CAT-02, D-10). */
@Composable
private fun EpisodeCard(episode: MediaItem, account: Account, width: Dp, onClick: () -> Unit) {
    DesktopTile(onClick, episodeRowAnnouncement(episode), "episode:${episode.id}", RoundedCornerShape(8.dp), 16f / 9f, Modifier.width(width).catalogLaneItem(episode.id).probe("episode:${episode.id}"), art = {
        CatalogArtwork(episode, account, true, Modifier.fillMaxSize())
        DesktopWatchedMark(episode, Modifier.align(Alignment.TopEnd).padding(6.dp))
        DesktopResumeBar(episode, Modifier.align(Alignment.BottomCenter).padding(6.dp))
    }) {
        Text(listOfNotNull(episode.indexNumber?.let { "$it." }, episodeTitle(episode)).joinToString(" "), style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
        val runtime = runtimeLabel(episode.runTimeTicks)
        if (episode.isMissing) Text("Not in your library", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        else if (runtime.isNotBlank()) Text(runtime, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        episode.overview?.takeIf(String::isNotBlank)?.let { Text(it, Modifier.padding(top = 2.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, minLines = 3, maxLines = 3, overflow = TextOverflow.Ellipsis) }
    }
}

@Composable
internal fun TitleRows(item: MediaItem, account: Account, c: DesktopController, pick: DesktopSelection, page: Dp) {
    val people = item.people.filter { it.id.isNotBlank() }.distinctBy { it.id }
    val chapters = chapterCards(item.chapters)
    val frames = remember(account) { c.homeFrames(account) }
    Column(verticalArrangement = Arrangement.spacedBy(26.dp)) {
        if (chapters.isNotEmpty()) Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            ShelfHeading("Chapters")
            val times = chapterRowTimesOnly(item)
            CatalogLane("chapters", "0") {
                DesktopLane(gap = 12.dp) {
                    items(chapters, key = { it.index }) { card ->
                        val start = { c.play(item, selection = pick.copy(startTicks = card.startTicks)) }
                        val tile = Modifier.catalogLaneItem(card.index.toString()).probe("chapter:${card.index}")
                        if (times) ChapterTime(card, tile, start)
                        else DesktopTile(start, "${card.name}, ${card.start}", "chapter:${card.index}", RoundedCornerShape(8.dp), 16f / 9f, tile.width(stillWidth(page) * .8f), art = { ChapterStill(item, account, card, frames) }) {
                            Text(card.name, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(card.start, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        }
        if (people.isNotEmpty()) Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            ShelfHeading("Cast and crew")
            CatalogLane("credits", people.first().id) {
                DesktopLane(gap = 18.dp) {
                    items(people, key = { it.id }) { person ->
                        val face = MediaItem(person.id, person.name, "Person", imageTags = person.primaryImageTag?.let { mapOf("Primary" to it) }.orEmpty())
                        val role = personCredit(person)
                        DesktopCard(face, account, false, { c.person(face) }, Modifier.width(116.dp).catalogLaneItem(face.id).probe("credit:${face.id}"), title = person.name,
                            announcement = listOfNotNull(face.name, role).joinToString(", "), subtitle = role.orEmpty())
                    }
                }
            }
        }
    }
}

/** A chapter without a picture of its own: its name and where it starts. */
@Composable
private fun ChapterTime(card: ChapterCard, modifier: Modifier, onClick: () -> Unit) {
    val shape = RoundedCornerShape(10.dp)
    Column(modifier.controlFocus(shape).clip(shape).background(Color.White.copy(alpha = .08f)).clickable(role = Role.Button, onClick = onClick).widthIn(min = 104.dp, max = 220.dp).padding(horizontal = 14.dp, vertical = 10.dp)) {
        Text(card.name, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(card.start, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun ChapterStill(item: MediaItem, account: Account, card: ChapterCard, frames: DesktopHomeFrames) {
    val art = Modifier.fillMaxSize()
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
