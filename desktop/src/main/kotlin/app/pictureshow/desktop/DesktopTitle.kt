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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.*
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.drawscope.scale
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

internal fun desktopSeriesQueue(episodes: List<MediaItem>) = episodes
    .filter { !it.isMissing && !it.isFolder && it.type == "Episode" && it.parentIndexNumber != 0 }
    .distinctBy { it.id }.sortedWith(compareBy({ it.parentIndexNumber }, { it.indexNumber }))

@Composable
internal fun endsAtText(positionMs: Long, durationMs: Long, speed: Double = 1.0): String? {
    var now by remember { mutableStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) { while (true) { delay(10000); now = System.currentTimeMillis() } }
    return SeekSteps.endsAtEpochMs(now, positionMs, durationMs, speed)?.let {
        tr("Ends at {time}", "time" to Words.given(DateFormat.getTimeInstance(DateFormat.SHORT, Words.locale).format(Date(it))))
    }
}

/** The file Play will open. A version without an ID can't be asked for, so it stands for the title only when there is no other. */
internal fun MediaItem.source(opens: PlayChoice?) = opens?.let { pick -> mediaSources.firstOrNull { it.id == pick.sourceId } } ?:
    PlayChoices.choosable(mediaSources).firstOrNull() ?: mediaSources.firstOrNull()

/** The title with the place and length of the version that will play, where the server keeps one for it. */
internal fun MediaItem.at(source: MediaSourceInfo?, place: ItemUserData?): MediaItem = if (place == null) this else copy(
    runTimeTicks = source?.runTimeTicks ?: runTimeTicks,
    userData = userData.copy(playbackPositionTicks = PlayChoices.position(userData, place), playedPercentage = null))

/**
 * A title's page: its picture across the top of the window, its name in its own letters, one line of facts, what to do,
 * then the story, and the shelves under it.
 */
@Composable
internal fun DetailPage(state: DesktopState, c: DesktopController) {
    val opened = state.detail ?: return
    val item = state.shownTitle ?: return
    val account = state.account ?: return
    DesktopThemeMusic(account, opened, c)
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val page = maxWidth
        val inset = LocalPageInset.current
        val pictured = shownBackdrop(opened) != null
        // The lettering stands where a laptop's window has it, and as far down on any other; without a picture nothing waits above it.
        val foot = if (state.isShowPage) (maxHeight * .27f).coerceIn(176.dp, 420.dp) else if (pictured) (maxHeight * .444f).coerceIn(200.dp, 640.dp) else 196.dp
        val words = with(LocalDensity.current) { val start = LocalMenuWidth.current + inset; androidx.compose.ui.geometry.Rect(start.toPx(), foot.toPx(), (start + minOf(WideLook.textWidth, page - inset * 2)).toPx(), (foot + if (state.isShowPage) 340.dp else 230.dp).toPx()) }
        val saved by c.choices.all.collectAsState()
        val versions = remember(item.mediaSources) { PlayChoices.choosable(item.mediaSources) }
        // The file's own tracks at once; the series' last ones and the server's own version as soon as they are known.
        val plain = remember(versions) { versions.firstOrNull()?.let(::desktopUsual) }
        val asked by produceState<PlayChoice?>(null, account.key, item.id, versions, state.settings) { value = null; value = c.usualChoice(account, item) }
        val opens = desktopOpens(saved[DesktopPlayChoices.key(account, item.id)], versions, asked ?: plain)
        // Another version may have been left somewhere else; Resume says where that one starts.
        val place by produceState<ItemUserData?>(null, account.key, item.id, item.userData, opens?.sourceId) {
            value = null
            value = opens?.sourceId?.takeIf { it != item.id }?.let { c.versionPlace(account, it) }
        }
        val shown = item.at(item.source(opens), place)
        val list = rememberLazyListState()
        if (pictured) DesktopPagePicture(account, opened, if (state.isShowPage) Shade.bottomShow else Shade.bottomTitle, words) { titleCovered(list) }
        CatalogTabScope(Modifier.fillMaxSize()) {
            LazyColumn(Modifier.fillMaxSize().fadeUnderHeader(list).probe("detail"), state = list, contentPadding = PaddingValues(bottom = 40.dp), verticalArrangement = Arrangement.spacedBy(ROW_GAP)) {
                item(key = "title") {
                    Box(Modifier.fillMaxWidth().padding(horizontal = inset)) {
                        TitleWords(state, c, shown, account, foot, opens) { next -> c.choose(account, item, next.takeUnless { it.plays(asked) }) }
                    }
                }
                // One season alone is named by the shelf under it.
                if (state.seasons.size > 1) item(key = "seasons") {
                    CatalogLane("seasons", state.selectedSeason?.id ?: state.seasons.firstOrNull()?.id) {
                        DesktopLane(gap = 8.dp, inset = inset - 12.dp) { items(state.seasons, key = { it.id }) { s ->
                            PageTab(seasonTitle(s), state.selectedSeason?.id == s.id, "season:${s.id}", Modifier.catalogLaneItem(s.id), overPicture = true) { c.selectSeason(s) }
                        } }
                    }
                }
                if (state.episodes.isNotEmpty()) item(key = "episodes") {
                    Column(verticalArrangement = Arrangement.spacedBy(HEADING_GAP)) {
                        // The tab above names the season already.
                        if (state.seasons.size <= 1) ShelfHeading(tr("Episodes"))
                        val next = state.seriesNext?.id ?: item.id
                        val at = state.episodes.indexOfFirst { it.id == next }
                        val lane = rememberLazyListState((at - 1).coerceAtLeast(0))
                        CatalogLane("episodes", state.episodes.first().id) {
                            DesktopLane(state = lane) { items(state.episodes, key = { it.id }) { episode -> EpisodeCard(episode, account, WideLook.wideCardWidth, episode.id == item.id, { c.showEpisode(episode) }) { c.detail(episode) } } }
                        }
                    }
                }
                val upcoming = if (opened.type == "Series") seriesNextUp(state.seriesUpcoming, state.seriesNext) else emptyList()
                if (upcoming.isNotEmpty()) item(key = "upcoming") {
                    Column(verticalArrangement = Arrangement.spacedBy(HEADING_GAP)) {
                        ShelfHeading(tr("Next up"))
                        CatalogLane("upcoming", upcoming.first().id) {
                            DesktopLane { items(upcoming, key = { it.id }) { episode ->
                                DesktopCard(episode, account, true, { c.detail(episode) }, Modifier.width(WideLook.wideCardWidth).catalogLaneItem(episode.id).probe("upcoming:${episode.id}"), announcement = catalogAnnouncement(episode), tag = "upcoming:${episode.id}")
                            } }
                        }
                    }
                }
                item(key = "title-rows") { TitleRows(opened, account, c, page) }
                item(key = "discovery") { DetailDiscoveryRows(state, c, page) }
                item(key = "about") { TitleAbout(if (state.isShowPage) opened else shown, shown.source(opens).takeIf { !shown.isFolder }, state) }
            }
        }
        VerticalScrollbar(rememberScrollbarAdapter(list), Modifier.align(Alignment.CenterEnd).fillMaxHeight().padding(top = HEADER_HEIGHT, bottom = 4.dp, end = 2.dp))
    }
}

/** How far the rows have come over the picture: wholly once the title has left. */
internal fun titleCovered(list: LazyListState): Float = if (list.firstVisibleItemIndex > 0) 1f
    else list.firstVisibleItemScrollOffset / ((list.layoutInfo.visibleItemsInfo.firstOrNull()?.size ?: 1) * .6f).coerceAtLeast(1f)

/** The same for the pages of a list, a collection and a person, whose words start at the top. */
@Composable
internal fun DetailPicture(account: Account, item: MediaItem, list: LazyListState, modifier: Modifier = Modifier) = BoxWithConstraints(modifier.fillMaxSize()) {
    val words = with(LocalDensity.current) { val start = LocalMenuWidth.current + LocalPageInset.current; androidx.compose.ui.geometry.Rect(start.toPx(), 60.dp.toPx(), (start + WideLook.textWidth).toPx(), 340.dp.toPx()) }
    DesktopPagePicture(account, item, Shade.bottomHome, words) { titleCovered(list) }
}

@Composable
private fun TitleWords(state: DesktopState, c: DesktopController, item: MediaItem, account: Account, foot: Dp, opens: PlayChoice?, onChoose: (PlayChoice) -> Unit) {
    val target = if (item.type == "Series") state.seriesNext else detailPlayItem(item, emptyList(), state.episodes)
    // Not shown: server item types.
    val container = item.type in setOf("Series", "Season")
    val body = MaterialTheme.typography.bodyLarge
    val words = Modifier.widthIn(max = WideLook.textWidth)
    Column {
        // The words of a show's page change while the mouse is on the episodes, so they always take the same height.
        Column(if (state.isShowPage) Modifier.heightIn(min = foot + 128.dp * LocalDensity.current.fontScale) else Modifier) {
            DesktopTitle(item, account, opens, state, foot, words)
            item.overview?.let { TitleStory(it, item.id, Modifier.padding(top = if (state.isShowPage) 10.dp else 16.dp), if (state.isShowPage && item.type != "Series") 2 else 3) }
        }
        // PLAY-17: the return from a viewing that played to its end says so, above the actions.
        state.finished?.takeIf { it.itemId == item.id }?.let { Text(it.line, words.padding(top = 8.dp).semantics { liveRegion = LiveRegionMode.Polite }.probe("finished"), style = body) }
        LaunchedEffect(state.returnFocus, state.busy, item.id) { if (state.returnFocus == "play" && !state.busy) { withFrameNanos { }; DesktopUiProbe.requestFocus["play"]?.requestFocus(); c.returnFocusDone() } }
        val (label, fromStart) = if (container) detailPrimaryLabel(item, target).let { if (target?.isResumable == true) it else it.substringBefore(" · ") } to false else desktopDetailPlay(item, state.finished)
        val resume = target?.takeUnless { fromStart }?.let(::resumeProgress)
        FlowRow(Modifier.padding(top = 26.dp), horizontalArrangement = Arrangement.spacedBy(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (item.isEmptyContainer) Text(if (item.type == "Series") tr("None of its episodes are in your library yet.") else tr("Nothing to play here yet."), Modifier.padding(vertical = 12.dp).probe("nothing-here"), style = body)
            else if (item.isMissing) Text(missingItemLabel(item, java.time.LocalDate.now().toString()).orEmpty(), Modifier.padding(vertical = 12.dp).probe("not-in-library"), style = body)
            // The label says what is left, so nothing is drawn inside the button.
            else {
                RecordingStart(item, c::recordingChannel, { c.play(item, fromStart, returnToOpener = state.isShowPage) }, c::watchLive) { at, start ->
                    MainButton(label, touchActionIcon("play"), at.widthIn(min = WideLook.mainButtonMinimumWidth).probe("play")) { start() }
                }
            }
            FlowRow {
                // For translators: under a round button beside Resume: play this from its beginning.
                if (resume != null) TitleAction(tvIcon("restart"), tr("From start"), "play-start", spoken = tr("Play from start")) { c.play(item, true, returnToOpener = state.isShowPage) }
                TitleActions(state, c, item, opens)
            }
        }
        if (!state.isShowPage) TitleTracks(item, opens, rememberTrackOrder(c), Modifier.padding(top = 16.dp), onChoose)
    }
}

/** A round button with its name under it. */
@Composable
internal fun TitleAction(icon: ImageVector, caption: String, tag: String, modifier: Modifier = Modifier, on: Boolean = false, spoken: String = caption, state: String? = null, enabled: Boolean = true, onClick: () -> Unit) {
    val interaction = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val look = LocalLook.current
    Column(
        modifier.width(WideLook.roundButtonCell * LocalDensity.current.fontScale.coerceIn(1f, 1.7f)).controlFocus(ArtShape).probe(tag).clickable(interaction, null, enabled, role = Role.Button, onClick = onClick)
            .semantics(mergeDescendants = true) { contentDescription = spoken; state?.let { stateDescription = it } },
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(WideLook.roundButtonLabelGap)
    ) {
        Box(Modifier.size(WideLook.roundButton).background(look.quietButton, CircleShape).background(if (hovered) look.text.copy(alpha = Motion.hoverFill) else Color.Transparent, CircleShape), contentAlignment = Alignment.Center) {
            Icon(icon, null, Modifier.size(WideLook.buttonIcon), tint = (if (on) look.amber else look.text).copy(alpha = if (enabled) 1f else .4f))
        }
        Text(caption, Modifier.clearAndSetSemantics {}, style = MaterialTheme.typography.labelSmall, color = look.text.copy(alpha = if (enabled) 1f else .4f), textAlign = TextAlign.Center, maxLines = 2)
    }
}

@Composable
private fun TitleActions(state: DesktopState, c: DesktopController, item: MediaItem, opens: PlayChoice?) {
    if (!item.isMissing && !item.isEmptyContainer) TitleAction(touchActionIcon(if (item.isWatched) "watched" else "watched-outline"), if (item.isWatched) tr("Watched") else tr("Mark watched"), "watched", on = item.isWatched,
        spoken = if (item.isWatched) tr("Mark unwatched") else tr("Mark watched"), state = if (item.isWatched) tr("Watched") else tr("Unwatched")) { c.toggleWatched() }
    val favorite = item.userData.isFavorite
    TitleAction(touchActionIcon(if (favorite) "heart" else "heart-outline"), tr("Favorite"), "favorite", on = favorite,
        spoken = if (favorite) tr("Remove from favorites") else tr("Add to favorites"), state = if (favorite) trIn("title", "Favorite") else tr("Not favorite")) { c.toggleFavorite() }
    // Four at most: Download and Play on another device stand in More.
    DesktopTitleMenu(state, c, item, opens)
}

/** Its own lettering down to [foot], the part of the show it is, and one line of facts. */
@Composable
internal fun DesktopTitle(item: MediaItem, account: Account, opens: PlayChoice?, state: DesktopState, foot: Dp, words: Modifier = Modifier) {
    val part = item.type == "Episode" || item.type == "Season"
    val name = if (part) item.seriesName ?: item.name else item.name
    DesktopTitleArt(account, item, name, words.heightIn(min = foot).padding(top = HEADER_HEIGHT + 8.dp))
    if (part) Text(episodeTitle(item).ifBlank { item.name }, words.padding(top = 12.dp).semantics { heading() }, style = MaterialTheme.typography.titleLarge, maxLines = if (state.isShowPage) 1 else 2, overflow = TextOverflow.Ellipsis)
    val source = item.source(opens)
    val runtime = source?.runTimeTicks ?: item.runTimeTicks
    // Not shown: server item types.
    val line = (listOfNotNull(episodeCode(item).takeIf { item.type == "Episode" }, seriesYears(item), runtimeLabel(runtime).takeUnless { item.type in setOf("Series", "Season") }, item.officialRating,
        item.communityRating?.takeIf { it.isFinite() && it > 0 }?.let { "★ ${decimal(it.toDouble(), 1, fixed = true)}" }) + source?.let { detailMediaFacts(it, Locale.getDefault().language).picture }.orEmpty())
        .filter(String::isNotBlank).joinToString(" · ")
    if (line.isNotEmpty()) Text(line, words.padding(top = if (part) 4.dp else 16.dp), style = MaterialTheme.typography.bodyMedium)
}

/** CAT-41: three lines, so the shelves below stay within reach. A text that is cut opens whole where it stands, by a click or Enter, and closes the same way. */
@Composable
internal fun TitleStory(story: String, id: String, modifier: Modifier = Modifier, lines: Int = 3) {
    var open by rememberSaveable(id) { mutableStateOf(false) }
    var cut by remember(story) { mutableStateOf(false) }
    val opens = cut || open
    val interaction = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val press = if (!opens) Modifier else Modifier.controlFocus(ArtShape).probe("story").clip(ArtShape).background(if (hovered) veil(Motion.hoverFill) else Color.Transparent)
        .clickable(interaction, null, role = Role.Button, onClickLabel = if (open) tr("Show less") else tr("Show the whole text")) { open = !open }
    Text(story, modifier.widthIn(max = WideLook.textWidth).then(press), style = MaterialTheme.typography.bodyLarge, maxLines = if (open) Int.MAX_VALUE else lines, overflow = TextOverflow.Ellipsis, onTextLayout = { if (!open) cut = it.hasVisualOverflow })
}

/** What only some people look for, at the foot of the page: its line, its kind, who made it, when it would end and what the file is. */
@Composable
private fun TitleAbout(item: MediaItem, source: MediaSourceInfo?, state: DesktopState) {
    val runtime = source?.runTimeTicks ?: item.runTimeTicks
    val finish = if (!item.isFolder && runtime != null) endsAtText(if (state.finished?.let { it.playedOut && it.itemId == item.id } == true) 0L else item.userData.playbackPositionTicks / 10000, runtime / 10000) else null
    val facts = listOfNotNull(
        item.genres.joinToString(" · ").takeIf(String::isNotBlank)?.let { tr("Genres") to it },
        detailCreditsLine(item.people)?.let { tr("Made by") to it },
        finish?.let { tr("If you start now") to it },
        source?.let { detailMediaFacts(it, Locale.getDefault().language).badges.joinToString(" · ") }?.takeIf(String::isNotBlank)?.let { tr("File") to it }
    )
    val line = detailTagline(item)
    // The words at the top may be an episode's; what the show is about stands here.
    val story = item.overview?.takeIf { item.isFolder && state.seasonEpisode != null && it.isNotBlank() }
    if (facts.isEmpty() && line == null && story == null) return
    Column(verticalArrangement = Arrangement.spacedBy(WideLook.headingToCards)) {
        // For translators: heading over a film's or show's tagline, makers and genres.
        ShelfHeading(tr("About"))
        story?.let { TitleStory(it, item.id, Modifier.padding(horizontal = LocalPageInset.current)) }
        line?.let { Text(it, Modifier.padding(horizontal = LocalPageInset.current).widthIn(max = WideLook.textWidth)) }
        FlowRow(Modifier.padding(horizontal = LocalPageInset.current), horizontalArrangement = Arrangement.spacedBy(32.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            facts.forEach { (name, value) ->
                Column(Modifier.widthIn(max = 320.dp).semantics(mergeDescendants = true) {}) {
                    Text(name, style = MaterialTheme.typography.bodySmall, color = LocalLook.current.quiet)
                    Text(value, style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
    }
}

/** What tells one version from another besides its name: how it is made, and how large it is. */
private fun versionFacts(version: MediaSourceInfo, name: String, language: String): String? =
    ((detailMediaFacts(version, language).badges - name) + listOfNotNull(version.size?.takeIf { it > 0 }?.let { tr("{size} GB", "size" to decimal(it / 1_000_000_000.0, 1, fixed = true)) }))
        .joinToString(" · ").ifEmpty { null }

/**
 * What Play will open: the picture, the sound and the subtitles, in one line. Where a title has more than one of any, the
 * line is a button, and its sheet has a row for each with what is chosen at the right.
 */
@Composable
internal fun TitleTracks(item: MediaItem, opens: PlayChoice?, order: DesktopTrackOrder = DesktopTrackOrder(), modifier: Modifier = Modifier, choose: (PlayChoice) -> Unit) {
    val source = item.source(opens)
    val quiet = MaterialTheme.typography.bodyMedium
    if (source == null) {
        return
    }
    val language = Locale.getDefault().language
    val audio = order.audio(source.mediaStreams.filter { it.type == MediaStreamType.Audio })
    val subs = order.subtitles(source.mediaStreams.filter { it.type == MediaStreamType.Subtitle })
    val versions = PlayChoices.choosable(item.mediaSources)
    val current = opens ?: desktopUsual(source)
    val ai = current.audioIndex
    val si = current.subtitleIndex ?: -1
    fun version(v: MediaSourceInfo) = PlayChoices.versionName(v, versions) ?: tr("Version {n}", "n" to versions.indexOf(v) + 1)
    // Not shown: matching a server track title.
    val sound = audio.firstOrNull { it.index == ai }?.let { trackLanguage(it.language) ?: detailMediaFacts(source, current).audio?.label?.takeUnless { name -> "produced by" in name } ?: it.codec?.uppercase() }
    val facts = detailMediaFacts(source, language).badges
    // PLAY-65: the shared line where there is something to choose; without a choice, what the file is.
    if (!PlayChoices.offered(versions)) {
        sound?.let { Text(it, modifier.padding(vertical = 6.dp), style = quiet, color = LocalLook.current.second) }
        return
    }
    val chosen = detailMediaFacts(source, current)
    // What will be heard and read, each with its codec; the version first where there are several.
    val parts = listOfNotNull(version(source).takeIf { versions.size > 1 }, chosen.audio?.label, if (subs.none { it.index == si }) tr("Subtitles off").takeIf { subs.isNotEmpty() } else chosen.subtitle?.label).ifEmpty { listOf(PlayChoices.line(current, versions, ::trackLanguage)) }
    var open by remember(item.id) { mutableStateOf(false) }
    val opener = remember { FocusRequester() }
    Box(modifier) {
        Row(Modifier.offset(x = (-10).dp).focusRequester(opener).controlFocus(RoundedCornerShape(10.dp)).probe("title-tracks").clip(RoundedCornerShape(10.dp))
            .clickable(role = Role.Button, onClickLabel = tr("Choose version, audio or subtitles")) { open = true }.heightIn(min = 32.dp).padding(horizontal = 10.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            FlowRow(Modifier.weight(1f, fill = false), horizontalArrangement = Arrangement.spacedBy(24.dp)) { parts.forEach { Text(it, style = quiet, color = LocalLook.current.second, maxLines = 1, overflow = TextOverflow.Ellipsis) } }
            Icon(touchActionIcon("chevron-down"), null, Modifier.padding(start = 4.dp).size(18.dp), tint = LocalLook.current.second)
        }
        // Everything to choose stands in one list and stays open, so a version, a sound and its subtitles take one visit.
        DesktopSheet(open, if (versions.size > 1) tr("Version & tracks") else tr("Audio & subtitles"), opener, { open = false }, width = WideLook.sheetWidth, side = true, tag = "title-tracks-sheet") {
            fun pick(next: PlayChoice) { if (!next.plays(current)) choose(next) }
            if (facts.isNotEmpty()) SheetNote(facts.joinToString(" · "))
            if (versions.size > 1) {
                SheetHeading(tr("Version"))
                versions.forEachIndexed { i, v -> SheetChoice(version(v), v.id == source.id, "title-version:$i", note = versionFacts(v, version(v), language)) { pick(PlayChoices.onVersion(current, source, v, language)) } }
            }
            if (audio.isNotEmpty()) {
                SheetHeading(tr("Audio"))
                trackLabels(audio).forEachIndexed { i, label -> SheetChoice(label, audio[i].index == ai, "title-audio:$i", entry = versions.size <= 1 && audio[i].index == ai) { pick(PlayChoices.onAudio(current, source, audio[i].index)) } }
            }
            if (subs.isNotEmpty()) {
                SheetHeading(tr("Subtitles"))
                (listOf(trIn("subtitles", "Off")) + trackLabels(subs)).forEachIndexed { i, label ->
                    val index = subs.getOrNull(i - 1)?.index ?: -1
                    val on = index == si || i == 0 && subs.none { it.index == si }
                    SheetChoice(label, on, "title-subtitles:$i", entry = on && versions.size <= 1 && audio.none { it.index == ai }) { pick(PlayChoices.onSubtitle(current, source, index)) }
                }
            }
            SheetNote(tr("Kept for this title on this computer."), Modifier.padding(top = 8.dp))
        }
    }
}

/** A still with its number and name, how long it is and what happens (CAT-02, D-10). */
@Composable
private fun EpisodeCard(episode: MediaItem, account: Account, width: Dp, shown: Boolean, onRest: () -> Unit, onClick: () -> Unit) {
    val opener = remember { FocusRequester() }
    DesktopTile(onClick, episodeRowAnnouncement(episode), "episode:${episode.id}", ArtShape, 16f / 9f, Modifier.width(width).catalogLaneItem(episode.id).probe("episode:${episode.id}").restingMouse(onRest).onFocusChanged { if (it.isFocused && DesktopInputMode.keyboard) onRest() }.cardMenu(episode, false, opener),
        over = { CardHoverActions(episode, false, opener) }, art = {
        CatalogArtwork(episode, account, true, Modifier.fillMaxSize())
        DesktopResumeBar(episode, Modifier.align(Alignment.BottomCenter))
        DesktopWatchedMark(episode, Modifier.align(Alignment.TopEnd).padding(WideLook.badgeInset))
    }) {
        Text(listOfNotNull(episode.indexNumber?.let { "$it." }, episodeTitle(episode)).joinToString(" "), style = MaterialTheme.typography.titleSmall, color = if (shown) LocalLook.current.text else LocalLook.current.second, maxLines = 1, overflow = TextOverflow.Ellipsis)
        val runtime = runtimeLabel(episode.runTimeTicks)
        if (episode.isMissing) Text(tr("Not in your library"), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        else if (runtime.isNotBlank()) Text(runtime, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
internal fun TitleRows(item: MediaItem, account: Account, c: DesktopController, page: Dp) {
    val people = item.people.filter { it.id.isNotBlank() }.distinctBy { it.id }
    val chapters = chapterCards(item.chapters)
    val frames = remember(account) { c.homeFrames(account) }
    Column(verticalArrangement = Arrangement.spacedBy(ROW_GAP)) {
        if (people.isNotEmpty()) Column(verticalArrangement = Arrangement.spacedBy(HEADING_GAP)) {
            ShelfHeading(tr("Cast & crew"))
            CatalogLane("credits", people.first().id) {
                DesktopLane {
                    items(people, key = { it.id }) { person ->
                        // Not shown: server item type and image tag.
                        val face = MediaItem(person.id, person.name, "Person", imageTags = person.primaryImageTag?.let { mapOf("Primary" to it) }.orEmpty())
                        val role = personCredit(person)
                        DesktopCard(face, account, false, { c.person(face) }, Modifier.width(WideLook.personWidth).catalogLaneItem(face.id).probe("credit:${face.id}"), title = person.name,
                            announcement = commas(listOfNotNull(face.name, role)), subtitle = role.orEmpty())
                    }
                }
            }
        }
        if (chapters.isNotEmpty()) Column(verticalArrangement = Arrangement.spacedBy(HEADING_GAP)) {
            // For translators: the parts a film is divided into.
            ShelfHeading(tr("Chapters"))
            val times = chapterRowTimesOnly(item)
            CatalogLane("chapters", "0") {
                DesktopLane {
                    items(chapters, key = { it.index }) { card ->
                        val start = { c.play(item, startTicks = card.startTicks) }
                        val tile = Modifier.catalogLaneItem(card.index.toString()).probe("chapter:${card.index}")
                        if (times) ChapterTime(card, tile, start)
                        else DesktopTile(start, commas(listOf(card.name, card.start)), "chapter:${card.index}", ArtShape, 16f / 9f, tile.width(WideLook.wideCardWidth), art = { ChapterStill(item, account, card, frames) }) {
                            Text(card.name, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(card.start, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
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
    Column(modifier.controlFocus(shape).clip(shape).background(veil(.08f)).clickable(role = Role.Button, onClick = onClick).widthIn(min = 104.dp, max = 220.dp).padding(horizontal = 14.dp, vertical = 10.dp)) {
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
