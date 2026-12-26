/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
package app.pictureshow.desktop

import app.pictureshow.ui.look.RadioButton
import app.pictureshow.ui.look.LinearProgressIndicator
import app.pictureshow.ui.look.OutlinedTextField
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import app.pictureshow.core.*
import app.pictureshow.ui.WideLook
import app.pictureshow.ui.LocalLook
import app.pictureshow.core.livetv.*
import coil3.compose.AsyncImage
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Date

/** Native desktop tabs, list rows and time cells; the API owner never tunes on focus or selection. */
@Composable
fun DesktopLiveTvPage(c: DesktopController) {
    val state by c.liveTv.state.collectAsState()
    val account = c.state.value.account
    LiveTvPage(state, account, c.liveTv, c::tuneChannel, c::play, c::back, c::detail, c::recordingChannel, c::watchLive)
}

@Composable
internal fun LiveTvPage(s: DesktopLiveState, account: Account?, owner: DesktopLiveTv,
                        tune: (LiveChannel) -> Unit, play: (MediaItem) -> Unit, back: () -> Unit, detail: (MediaItem) -> Unit = {},
                        channelOf: suspend (MediaItem) -> LiveChannel? = { null }, watch: (LiveChannel) -> Unit = tune) {
    var now by remember { mutableStateOf(System.currentTimeMillis()) }
    LaunchedEffect(s.fetchedAt) {
        now = System.currentTimeMillis()
        while (true) { delay(15_000); now = System.currentTimeMillis() }
    }
    val fresh = s.actionsAvailable(now) && !s.writing
    val channels = s.channels.filter { (!s.favorites || it.userData.isFavorite) &&
        (s.search.isBlank() || it.name.contains(s.search, true) || it.number?.contains(s.search, true) == true) }
    var confirmation by remember { mutableStateOf<LiveConfirmation?>(null) }
    val scroll = rememberLazyListState()
    LaunchedEffect(s.loading, s.tab, s.selected == null, s.draft == null) {
        if (!s.loading && s.selected == null && s.draft == null) {
            withFrameNanos { }
            val key = s.focusKey?.takeIf { DesktopUiProbe.requestFocus.containsKey(it) } ?: when (s.tab) {
                DesktopLiveTab.Channels -> channels.firstOrNull()?.let { "live:channel:${it.id}" }
                DesktopLiveTab.Guide -> liveGuideInitialFocus(liveGuideCells(s.programs.filter { it.channelId in channels.map { c -> c.id } }, s.start, s.start + DesktopLiveTv.WINDOW), now)?.let { "live:program:$it" }
                else -> null
            }
            key?.let { DesktopUiProbe.requestFocus[it]?.let { target -> runCatching { target.requestFocus() } } }
        }
    }
    CompositionLocalProvider(LocalModalOpen provides (LocalModalOpen.current || confirmation != null || s.selected != null || s.draft != null)) {
    Column(Modifier.fillMaxSize()) {
    PageHeader(tr("Live TV")) {
        // Schedules are for those who may record.
        DesktopLiveTab.entries.filter { it != DesktopLiveTab.Schedules || s.policy == null || s.policy.manage || s.tab == it }.forEach { tab -> PageTab(desktopLiveTabLabel(tab), s.tab == tab, "live:tab:${tab.name}") { owner.tab(tab) } }
    }
    Column(Modifier.weight(1f).padding(horizontal = LocalPageInset.current), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (s.policy?.access == false) {
            LiveEmpty(tr("Live TV access is disabled"), tr("Ask your server administrator to allow Live TV access."), tr("Back"), back)
        } else {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                val searchLabel = when (s.tab) {
                    DesktopLiveTab.Channels, DesktopLiveTab.Guide -> tr("Search channels")
                    DesktopLiveTab.Recordings -> tr("Search recordings")
                    DesktopLiveTab.Schedules -> tr("Search schedules")
                }
                OutlinedTextField(s.search, owner::search, placeholder = { Text(searchLabel) }, shape = RoundedCornerShape(28.dp), leadingIcon = { Icon(app.pictureshow.tvIcon("search"), null, Modifier.padding(start = 6.dp).size(20.dp)) },
                    singleLine = true, modifier = Modifier.weight(1f, fill = false).widthIn(max = 400.dp).fillMaxWidth().probe("live:search").semantics { contentDescription = searchLabel })
                if (s.tab in listOf(DesktopLiveTab.Channels, DesktopLiveTab.Guide)) LiveToggle(s.favorites, owner::favorites, tr("Favorites"), Modifier.probe("live:favorites"))
                ToolIcon(tr("Refresh"), app.pictureshow.tvIcon("restart"), "live:refresh", enabled = !s.loading && !s.writing) { owner.refresh() }
            }
            val first = s.loading && s.fetchedAt == null
            if (s.loading && !first) LinearProgressIndicator(Modifier.fillMaxWidth().height(3.dp).semantics { contentDescription = tr("Loading Live TV") })
            val stale = s.fetchedAt != null && !s.actionsAvailable(now)
            if (s.error != null || stale) Surface(color = MaterialTheme.colorScheme.errorContainer, shape = RoundedCornerShape(8.dp)) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(s.error ?: tr("Guide is out of date. Refresh before scheduling or tuning."), Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite }, style = MaterialTheme.typography.bodyMedium)
                    TextButton({ owner.refresh() }, enabled = !s.loading && !s.writing) { Text(tr("Retry")) }
                }
            }
            s.notice?.let { Text(it, Modifier.semantics { liveRegion = LiveRegionMode.Polite }, style = MaterialTheme.typography.bodyMedium) }
            if (s.offline) s.fetchedAt?.let { Text(tr("Saved guide from {time}", "time" to liveClock(it)), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            val none = when {
                s.offline && s.fetchedAt == null -> tr("Live TV couldn’t load")
                s.channels.isEmpty() && s.tab in listOf(DesktopLiveTab.Channels, DesktopLiveTab.Guide) -> if (s.tunerEnabled == false) tr("Live TV is not set up") else tr("No channels available")
                channels.isEmpty() && s.tab in listOf(DesktopLiveTab.Channels, DesktopLiveTab.Guide) -> if (s.favorites && s.search.isBlank()) tr("No favorite channels yet") else tr("No matching channels")
                else -> null
            }
            // The page around it is already inset.
            if (first) CompositionLocalProvider(LocalPageInset provides 0.dp) { LoadingShapes(LoadingPage.List, Modifier.fillMaxSize(), words = tr("Loading Live TV")) }
            else if (none != null) {
                val filtered = s.channels.isNotEmpty()
                LiveEmpty(none, when {
                    s.offline -> tr("Check the connection to your server, then retry.")
                    filtered -> if (s.favorites) tr("Star channels to find them here.") else tr("Try another channel name or number.")
                    else -> tr("Ask your server administrator to add a tuner in Jellyfin's Live TV settings.")
                }, if (filtered) tr("Show all channels") else tr("Retry"), { if (filtered) owner.clearFilters() else owner.refresh() })
            } else when (s.tab) {
                DesktopLiveTab.Channels -> LiveNow(s, channels, account, now, fresh, owner, tune)
                DesktopLiveTab.Guide -> DesktopGuide(s, channels, account, now, owner)
                DesktopLiveTab.Recordings -> {
                    val recordings = s.recordings.filter { it.name.contains(s.search, true) }
                    if (recordings.isEmpty()) LiveEmpty(tr("No recordings yet"), tr("Finished recordings appear here when your server makes them available."), tr("Browse guide"), { owner.tab(DesktopLiveTab.Guide) })
                    else LiveScroll(scroll) {
                        items(recordings, key = { "recording:${it.id}" }) { item ->
                            LiveCard { lit ->
                                LiveRecordingPicture(item, account)
                                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Text(liveRecordingTitle(item), style = MaterialTheme.typography.titleMedium)
                                    listOfNotNull(item.seriesName?.takeIf { it != liveRecordingTitle(item) }, liveRecordingMetadata(item, ::liveDay) { liveClock(it) }.takeIf(String::isNotBlank)).takeIf { it.isNotEmpty() }
                                        ?.let { Text(it.joinToString(" · "), color = MaterialTheme.colorScheme.onSurfaceVariant) }
                                    listOfNotNull(if (item.isInProgress || item.recordingStatus == "InProgress") tr("Recording now") else item.recordingStatus?.takeIf { it != "Completed" }?.let(::recordingStatus),
                                        if (item.userData.playbackPositionTicks > 0) tr("Resume from {time}", "time" to clock(item.userData.playbackPositionTicks / 10_000_000.0)) else null).takeIf { it.isNotEmpty() }
                                        ?.let { Text(it.joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                                    liveRecordingProgress(item)?.let { LinearProgressIndicator(progress = { it }, modifier = Modifier.widthIn(max = 300.dp).fillMaxWidth().height(3.dp)) }
                                }
                                RecordingStart(item, channelOf, { play(item) }, watch) { at, start ->
                                    LivePlayButton(if (item.userData.playbackPositionTicks > 0) tr("Resume") else tr("Play"), "live:recording:${item.id}", lit, fresh, at, start)
                                }
                                IconButton({ detail(item) }, modifier = Modifier.controlFocus().probe("live:recording-details:${item.id}")) { Icon(DesktopGlyph.Info, tr("Details of {title}", "title" to liveRecordingTitle(item))) }
                                if (item.canDelete == true || s.policy?.deleteContent == true && item.canDelete != false) IconButton({ confirmation = LiveConfirmation(item = item) }, enabled = fresh, modifier = Modifier.controlFocus()) {
                                    Icon(DesktopGlyph.Remove, tr("Delete {title}", "title" to liveRecordingTitle(item)), Modifier.size(20.dp))
                                }
                            }
                        }
                    }
                }
                DesktopLiveTab.Schedules -> {
                    if (s.policy?.manage != true) LiveEmpty(tr("Recording management is disabled"), tr("You can watch channels. Ask your server administrator for permission to manage recordings."), tr("Go to channels"), { owner.tab(DesktopLiveTab.Channels) })
                    else if (s.timers.isEmpty() && s.series.isEmpty()) LiveEmpty(tr("No schedules"), tr("Choose a program in the guide to record once or as a series."), tr("Browse guide"), { owner.tab(DesktopLiveTab.Guide) })
                    else LiveScroll(scroll) {
                        val groups = listOf(
                            LiveScheduleGroups.NOW,
                            LiveScheduleGroups.UPCOMING,
                            LiveScheduleGroups.SERIES,
                            LiveScheduleGroups.OTHER,
                            LiveScheduleGroups.PAST
                        )
                        groups.forEach { group ->
                            val series = group == LiveScheduleGroups.SERIES
                            val rows = (if (series) s.series else s.timers.filter { desktopScheduleGroup(it, now) == group }).filter { it.name.contains(s.search, true) }
                            if (rows.isNotEmpty()) {
                                item(key = "group:$group") { Text(liveScheduleGroupLabel(group), Modifier.padding(top = 12.dp).semantics { heading() }, style = MaterialTheme.typography.titleLarge) }
                                items(rows, key = { "schedule:$series:${it.id}" }) { schedule ->
                                    LiveCard {
                                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                            Text(schedule.name, style = MaterialTheme.typography.titleMedium)
                                            Text(listOfNotNull(schedule.channelName, liveRangeOrNull(schedule.startDate, schedule.endDate), if (series) null else recordingStatus(schedule.status)).joinToString(" · "), color = MaterialTheme.colorScheme.onSurfaceVariant)
                                            schedule.errorMessage?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                                        }
                                        QuietButton({ owner.edit(schedule, series) }, enabled = fresh, modifier = Modifier.controlFocus().probe("live:schedule:$series:${schedule.id}")) { Text(tr("Edit")) }
                                        TextButton({ confirmation = LiveConfirmation(schedule = schedule, series = series) }, enabled = fresh, colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error), modifier = Modifier.controlFocus()) { Text(if (series) tr("Cancel series…") else tr("Cancel airing…")) }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
    }
    } // Background controls share the shell’s modal focus-ring suppression.
    s.selected?.takeIf { s.draft == null }?.let { program ->
        val channel = s.channels.firstOrNull { it.id == program.channelId }
        DesktopDialog(onDismissRequest = owner::dismissProgram,
            title = { Text(program.name) },
            text = { Column(Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("${channel?.name ?: program.channelName.orEmpty()} · ${liveRange(program.startDate, program.endDate)}")
                val ended = liveInstant(program.endDate)?.let { it <= now } == true
                if (ended) Text(tr("Ended at {time}", "time" to liveClock(liveInstant(program.endDate))))
                else if (!canTune(program, now)) Text(tr("Upcoming"))
                program.episodeTitle?.let { Text(it, style = MaterialTheme.typography.titleSmall) }
                program.overview?.let { Text(it) }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (channel != null && canTune(program, now)) Button({ owner.dismissProgram(); tune(channel) }, enabled = fresh, modifier = Modifier.controlFocus().probe("live:program:watch")) { Text(tr("Watch now")) }
                    if (s.policy?.manage == true) {
                        if (!program.timerId.isNullOrBlank() || liveInstant(program.endDate)?.let { it > now } == true) QuietButton({ owner.defaults(program, false) }, enabled = fresh, modifier = Modifier.controlFocus().probe("live:program:record")) { Text(if (program.timerId.isNullOrBlank()) tr("Record once") else tr("Manage recording")) }
                        if (!program.seriesTimerId.isNullOrBlank() || program.isSeries && liveInstant(program.endDate)?.let { it > now } == true) QuietButton({ owner.defaults(program, true) }, enabled = fresh, modifier = Modifier.controlFocus().probe("live:program:series")) { Text(if (program.seriesTimerId.isNullOrBlank()) tr("Record series") else tr("Manage series")) }
                    }
                }
                if (!fresh) Text(tr("Refresh Live TV before tuning or scheduling."))
            } }, confirmButton = { TextButton(owner::dismissProgram, modifier = Modifier.controlFocus()) { Text(tr("Close")) } })
    }
    s.draft?.let { draft -> DesktopLiveScheduleEditor(draft, s.draftSeries, s.draftExisting, s.writing, fresh,
        onDismiss = owner::dismissDraft, onSave = { owner.save(it, s.draftSeries, s.draftExisting) }, onRefresh = { owner.refresh() }, refreshing = s.loading) }
    confirmation?.let { confirm ->
        val title = if (confirm.item != null) tr("Delete recorded file?") else if (confirm.series) tr("Cancel series rule?") else tr("Cancel this airing?")
        val cancelFocus = remember { FocusRequester() }
        LaunchedEffect(Unit) { withFrameNanos { }; runCatching { cancelFocus.requestFocus() } }
        val body = when {
            confirm.item != null -> tr("Deletes this recorded file from the server for every viewer. This does not cancel its recording schedule.")
            confirm.series -> tr("Stops future recordings for this series rule. Completed recordings are kept.")
            else -> tr("Cancels only this scheduled airing. The series rule and completed recordings are kept.")
        }
        DesktopDialog(onDismissRequest = { confirmation = null }, title = { Text(title) }, text = { Text("${confirm.item?.name ?: confirm.schedule?.name}\n\n$body") }, dismissButton = { TextButton({ confirmation = null }, modifier = Modifier.focusRequester(cancelFocus).controlFocus()) { Text(tr("Keep it")) } },
            confirmButton = { TextButton({ confirmation = null; if (confirm.item != null) owner.delete(confirm.item) else owner.cancel(confirm.schedule!!, confirm.series) }, enabled = fresh, modifier = Modifier.controlFocus()) { Text(if (confirm.item != null) tr("Delete file") else tr("Confirm cancellation")) } })
    }
}

private fun desktopLiveTabLabel(tab: DesktopLiveTab): String = when (tab) {
    // For translators: a Live TV tab showing what is on each channel right now.
    DesktopLiveTab.Channels -> tr("On now")
    // For translators: the TV guide, what is on and when.
    DesktopLiveTab.Guide -> tr("Guide")
    DesktopLiveTab.Recordings -> tr("Recordings")
    DesktopLiveTab.Schedules -> tr("Schedules")
}

private data class LiveConfirmation(val item: MediaItem? = null, val schedule: LiveSchedule? = null, val series: Boolean = false)

/** What every channel shows at this moment, as pictures to click. A channel without a guide or a picture shows its own mark. */
@Composable private fun ColumnScope.LiveNow(s: DesktopLiveState, channels: List<LiveChannel>, account: Account?, now: Long, fresh: Boolean, owner: DesktopLiveTv, tune: (LiveChannel) -> Unit) {
    val grid = androidx.compose.foundation.lazy.grid.rememberLazyGridState()
    Box(Modifier.weight(1f).fillMaxWidth()) {
        androidx.compose.foundation.lazy.grid.LazyVerticalGrid(androidx.compose.foundation.lazy.grid.GridCells.Adaptive(WideLook.wideCardWidth), Modifier.fillMaxSize().padding(end = 12.dp), grid,
            contentPadding = PaddingValues(top = 8.dp, bottom = 24.dp), horizontalArrangement = Arrangement.spacedBy(WideLook.cardGap), verticalArrangement = Arrangement.spacedBy(20.dp)) {
            items(channels.size, key = { "channel:${channels[it].id}" }) { at ->
                val channel = channels[at]
                val program = s.programs.firstOrNull { it.channelId == channel.id && canTune(it, now) }
                val tag = "live:channel:${channel.id}"
                val name = listOfNotNull(channel.number, channel.name).joinToString(" ")
                Column {
                    val spoken = listOfNotNull(
                        name,
                        program?.name,
                        // For translators: read out after a TV channel and show name when that show is on right now.
                        program?.let { tr("on now") }
                    ).joinToString(", ")
                    DesktopTile({ tune(channel) }, spoken, tag, ArtShape, 16f / 9f, Modifier.probe(tag), enabled = fresh,
                        over = { HoverButton(tr("Watch"), app.pictureshow.touchActionIcon("play"), WideLook.mousePlay, WideLook.mousePlayIcon, app.pictureshow.ui.DarkLook.main, app.pictureshow.ui.DarkLook.onMain, Modifier.align(Alignment.Center)) { tune(channel) } },
                        art = {
                            Box(Modifier.align(Alignment.Center)) { LiveChannelMark(channel, account, 72.dp) }
                            if (account != null && program != null) livePicture(account, program)?.let { AsyncImage(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
                            program?.let { p ->
                                val start = liveInstant(p.startDate); val end = liveInstant(p.endDate)
                                if (start != null && end != null && end > start) DesktopProgressLine(((now - start).toFloat() / (end - start)).coerceIn(0f, 1f), Modifier.align(Alignment.BottomCenter))
                            }
                        }) {
                        Text(program?.name ?: name, Modifier.fillMaxWidth(), style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        val line = if (program != null) {
                            "$name · " + tr("until {time}", "time" to liveClock(liveInstant(program.endDate)))
                        } else if (s.offline) {
                            tr("Guide unavailable")
                        } else {
                            tr("No guide data")
                        }
                        Text(line, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        if (program != null) IconButton({ owner.select(program, tag) }, modifier = Modifier.size(32.dp).controlFocus().probe("live:details:${program.id}")) {
                            Icon(DesktopGlyph.Info, tr("Program details"), Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        if (s.policy?.userData == true) IconToggleButton(channel.userData.isFavorite, { owner.favorite(channel) }, enabled = fresh, modifier = Modifier.size(32.dp).controlFocus().probe("live:favorite:${channel.id}")) {
                            val favoriteDescription = if (channel.userData.isFavorite) {
                                tr("Remove {channel} from favorites", "channel" to channel.name)
                            } else {
                                tr("Add {channel} to favorites", "channel" to channel.name)
                            }
                            Icon(if (channel.userData.isFavorite) DesktopGlyph.Star else DesktopGlyph.StarOutline, favoriteDescription,
                                Modifier.size(18.dp), tint = if (channel.userData.isFavorite) LocalLook.current.amber else MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        }
        VerticalScrollbar(rememberScrollbarAdapter(grid), Modifier.align(Alignment.CenterEnd).fillMaxHeight())
    }
}

private fun livePicture(account: Account, program: LiveProgram): String? {
    // Not shown: server image kinds.
    val (kind, tag) = program.imageTags["Thumb"]?.let { "Thumb" to it } ?: program.backdropImageTags.firstOrNull()?.let { "Backdrop" to it } ?: program.imageTags["Primary"]?.let { "Primary" to it } ?: return null
    return imageRefUrl(account.server, ImageRef(program.id, kind, tag), 640)
}

@Composable private fun ColumnScope.LiveEmpty(title: String, message: String, action: String, click: () -> Unit) =
    EmptyPage(app.pictureshow.tvIcon("live-tv"), title, message, Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState())) {
        QuietButton(click, modifier = Modifier.controlFocus().probe("live:empty-action")) { Text(action) }
    }
/** One channel, recording or schedule. Its main button lights up while the pointer or the keyboard is on the row. */
@Composable private fun LiveCard(content: @Composable RowScope.(lit: Boolean) -> Unit) {
    val interaction = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    var focused by remember { mutableStateOf(false) }
    Surface(modifier = Modifier.hoverable(interaction).onFocusChanged { focused = it.hasFocus }.focusGroup(), shape = RoundedCornerShape(12.dp), color = veil(.05f)) {
        Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) { content(hovered || focused) }
    }
}
/** Play for a recording. While it still runs and nobody has begun it, [button] asks where to, if its channel can be watched. */
@Composable internal fun RecordingStart(item: MediaItem, channelOf: suspend (MediaItem) -> LiveChannel?, start: () -> Unit, watch: (LiveChannel) -> Unit, button: @Composable (Modifier, () -> Unit) -> Unit) {
    var channel by remember(item.id) { mutableStateOf<LiveChannel?>(null) }
    var asking by remember(item.id) { mutableStateOf(false) }
    val opener = remember { FocusRequester() }
    val first = remember { FocusRequester() }
    val scope = rememberCoroutineScope()
    Box {
        button(Modifier.focusRequester(opener)) {
            if (!recordingAsksWhere(item)) start()
            else if (!asking) {
                asking = true
                scope.launch { try { channelOf(item).let { if (it == null) start() else channel = it } } finally { asking = false } }
            }
        }
        DesktopDropdownMenu(channel != null, { channel = null }, opener, first) {
            Text(tr("This is still being recorded."), Modifier.padding(horizontal = 12.dp, vertical = 8.dp), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
            // For translators: where to start a TV recording that is still being made; the other choice is "Watch live".
            DropdownMenuItem({ Text(tr("From the start")) }, { channel = null; start() }, Modifier.focusRequester(first).menuItemFocus().probe("recording-start"))
            // For translators: joins the channel that is being recorded, as it is on the air now.
            DropdownMenuItem({ Text(tr("Watch live")) }, { channel?.let(watch); channel = null }, Modifier.menuItemFocus().probe("recording-live"))
        }
    }
}
@Composable private fun LivePlayButton(label: String, tag: String, lit: Boolean, enabled: Boolean, at: Modifier = Modifier, click: () -> Unit) = Button(click, enabled = enabled, colors = ButtonDefaults.buttonColors(
    containerColor = if (lit) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceContainerHigh,
    contentColor = if (lit) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface),
    modifier = at.controlFocus().probe(tag)) { Icon(DesktopGlyph.Play, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text(label) }
@Composable private fun LiveRecordingPicture(item: MediaItem, account: Account?) {
    Box(Modifier.width(128.dp).aspectRatio(16f / 9f).clip(RoundedCornerShape(8.dp)).background(MaterialTheme.colorScheme.surfaceContainerHigh), contentAlignment = Alignment.Center) {
        Icon(app.pictureshow.tvIcon("live-tv"), null, Modifier.size(24.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        if (account != null) imageUrl(account.server, item, 320, wide = true)?.let { AsyncImage(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
    }
}
@Composable private fun ColumnScope.LiveScroll(state: LazyListState, content: LazyListScope.() -> Unit) {
    Box(Modifier.weight(1f).fillMaxWidth()) {
        LazyColumn(Modifier.fillMaxSize().padding(end = 12.dp), state = state, verticalArrangement = Arrangement.spacedBy(8.dp), contentPadding = PaddingValues(bottom = 24.dp), content = content)
        VerticalScrollbar(rememberScrollbarAdapter(state), Modifier.align(Alignment.CenterEnd).fillMaxHeight())
    }
}
@Composable private fun LiveChannelMark(channel: LiveChannel, account: Account?, size: Dp = 48.dp) {
    var loaded by remember(channel.id, channel.imageTags) { mutableStateOf(false) }
    Box(Modifier.size(size).clip(RoundedCornerShape(8.dp)).background(MaterialTheme.colorScheme.surfaceContainerHigh), contentAlignment = Alignment.Center) {
        if (!loaded) Text(channel.name.take(1), style = MaterialTheme.typography.titleLarge)
        // Not shown: server image kind.
        if (account != null && channel.imageTags["Primary"] != null) AsyncImage(
            // Not shown: server image kind.
            model = "${account.server.url.trimEnd('/')}/Items/${channel.id}/Images/Primary?tag=${channel.imageTags["Primary"]}&maxWidth=192",
            contentDescription = null, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize(), onSuccess = { loaded = true }, onError = { loaded = false })
    }
}

@Composable internal fun ColumnScope.DesktopGuide(s: DesktopLiveState, channels: List<LiveChannel>, account: Account?, now: Long, owner: DesktopLiveTv) {
    val horizontal = rememberScrollState()
    val vertical = rememberLazyListState()
    var linear by remember { mutableStateOf(false) }
    var datePicker by remember { mutableStateOf(false) }
    var lastStart by rememberSaveable { mutableStateOf(s.start) }
    LaunchedEffect(s.start) { if (lastStart != s.start) { horizontal.scrollTo(0); lastStart = s.start } }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        QuietButton({ owner.moveWindow(s.start - DesktopLiveTv.WINDOW) }, enabled = !s.loading, modifier = Modifier.controlFocus()) { Text(tr("Earlier")) }
        TextButton({ datePicker = true }, modifier = Modifier.controlFocus().probe("live:guide-date")) { Text(liveNear(s.start) + " · " + liveClock(s.start)) }
        QuietButton({ owner.moveWindow(s.start + DesktopLiveTv.WINDOW) }, enabled = !s.loading, modifier = Modifier.controlFocus()) { Text(tr("Later")) }
        Button(owner::jumpNow, enabled = !s.loading, modifier = Modifier.controlFocus().probe("live:now")) { Text(trIn("the TV guide", "Now")) }
        LiveToggle(linear, { linear = !linear }, tr("List view"), Modifier.probe("live:guide:list"))
    }
    val programs = guidePrograms(s.programs, channels.map { it.id }.toSet(), iso(s.start), iso(s.start + DesktopLiveTv.WINDOW))
    if (programs.isEmpty() && s.offline) LiveEmpty(tr("Guide unavailable"), tr("The guide couldn’t be loaded. Retry before tuning or scheduling."), tr("Retry"), { owner.refresh() })
    else if (programs.isEmpty()) LiveEmpty(tr("No guide data"), tr("You can still watch channels. Your server administrator can add a guide source in Jellyfin’s Live TV settings."), tr("Go to channels"), { owner.tab(DesktopLiveTab.Channels) })
    else if (linear) LiveScroll(vertical) {
        channels.forEach { channel ->
            item(key = "heading:${channel.id}") { Text(listOfNotNull(channel.number, channel.name).joinToString(" · "), Modifier.padding(top = 8.dp).semantics { heading() }, style = MaterialTheme.typography.titleMedium) }
            items(programs.filter { it.channelId == channel.id }, key = { "linear:${it.id}" }) { program ->
                Surface(onClick = { owner.select(program, "live:program:${program.id}") }, modifier = Modifier.fillMaxWidth().pressed().controlFocus().probe("live:program:${program.id}"), shape = RoundedCornerShape(8.dp)) {
                    Column(Modifier.padding(12.dp)) { Text(program.name); Text(liveRange(program.startDate, program.endDate), style = MaterialTheme.typography.bodySmall) }
                }
            }
        }
    } else {
        val channelWidth = 168.dp
        val timelineWidth = 1080.dp
        Row(Modifier.fillMaxWidth()) {
            Text(tr("Channel"), Modifier.width(channelWidth).padding(vertical = 6.dp), style = MaterialTheme.typography.labelLarge)
            Row(Modifier.weight(1f).horizontalScroll(horizontal).width(timelineWidth)) {
                repeat(6) { i -> Text(liveClock(s.start + i * 1_800_000L), Modifier.width(180.dp).padding(6.dp), style = MaterialTheme.typography.labelMedium) }
            }
        }
        LiveScroll(vertical) {
            items(channels, key = { "guide:${it.id}" }) { channel ->
                val cells = desktopGuideCells(programs.filter { it.channelId == channel.id }, s.start, s.start + DesktopLiveTv.WINDOW)
                val lanes = (cells.maxOfOrNull { it.lane } ?: 0) + 1
                Row(Modifier.fillMaxWidth().height((lanes * 72).dp)) {
                    Row(Modifier.width(channelWidth).fillMaxHeight().padding(end = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        LiveChannelMark(channel, account)
                        Column { channel.number?.let { Text(it, style = MaterialTheme.typography.labelSmall) }; Text(channel.name, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium) }
                    }
                    BoxWithConstraints(Modifier.weight(1f)) {
                    val viewportWidth = maxWidth
                    val viewportStart = with(LocalDensity.current) { horizontal.value.toDp() }
                    Box(Modifier.horizontalScroll(horizontal).requiredWidth(timelineWidth).fillMaxHeight()) {
                        cells.forEach { cell ->
                            val program = cell.program
                            val current = canTune(program, now)
                            val text = liveGuideTextWindow((timelineWidth * cell.startFraction).value, (timelineWidth * cell.widthFraction - 4.dp).value, viewportStart.value, viewportWidth.value)
                            val description = listOfNotNull(
                                channel.name,
                                program.name,
                                liveRange(program.startDate, program.endDate),
                                // For translators: read out after a TV channel and show name when that show is on right now.
                                if (current) tr("on now") else null
                            ).joinToString(", ")
                            Surface(onClick = { owner.select(program, "live:program:${program.id}") },
                                modifier = Modifier.pressed().offset(x = timelineWidth * cell.startFraction, y = (cell.lane * 72).dp).width((timelineWidth * cell.widthFraction - 4.dp).coerceAtLeast(1.dp)).height(68.dp).controlFocus(RoundedCornerShape(6.dp)).probe("live:program:${program.id}")
                                    .semantics { contentDescription = description },
                                shape = RoundedCornerShape(6.dp), color = if (current) LocalLook.current.raised else LocalLook.current.panel, contentColor = if (current) LocalLook.current.text else LocalLook.current.second) {
                                Column(Modifier.offset(x = text.inset.dp).width(text.width.dp).padding(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Text(program.name, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
                                    Text(liveTimes(program), maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelSmall)
                                }
                            }
                        }
                        if (now >= s.start && now < s.start + DesktopLiveTv.WINDOW) Box(Modifier.offset(x = timelineWidth * ((now - s.start).toFloat() / DesktopLiveTv.WINDOW)).width(2.dp).fillMaxHeight().background(LocalLook.current.amber))
                    }
                    }
                }
            }
        }
        Row(Modifier.fillMaxWidth().padding(bottom = 8.dp)) { Spacer(Modifier.width(channelWidth)); HorizontalScrollbar(rememberScrollbarAdapter(horizontal), Modifier.weight(1f)) }
    }
    if (datePicker) {
        val zone = ZoneId.systemDefault()
        val initial = Instant.ofEpochMilli(s.start).atZone(zone).toLocalDate()
        var day by remember { mutableStateOf(initial) }
        var selected by remember { mutableStateOf(s.start) }
        var daysOpen by remember { mutableStateOf(false) }
        var timesOpen by remember { mutableStateOf(false) }
        val dayOpener = remember { FocusRequester() }
        val timeOpener = remember { FocusRequester() }
        val dayFocus = remember { FocusRequester() }
        val timeFocus = remember { FocusRequester() }
        val first = day.atStartOfDay(zone).toInstant().toEpochMilli()
        val end = day.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
        // Enumerating instants offers both fall-back offsets and never offers a nonexistent spring hour.
        val times = remember(day) { generateSequence(first) { it + 1_800_000 }.takeWhile { it < end }.toList() }
        val fullDate = DateTimeFormatter.ofLocalizedDate(FormatStyle.FULL).withLocale(Words.locale)
        DesktopDialog(onDismissRequest = { datePicker = false }, title = { Text(tr("Guide date and time")) }, text = { Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Box {
                QuietButton({ daysOpen = true }, modifier = Modifier.focusRequester(dayOpener).controlFocus(allowInModal = true, enabled = !daysOpen).probe("live:guide-day")) { Text(Words.given(fullDate.format(day))) }
                DesktopDropdownMenu(daysOpen, { daysOpen = false }, dayOpener, dayFocus) {
                    val today = Instant.now().atZone(zone).toLocalDate()
                    (listOf(day, initial) + (0L..6L).map { today.plusDays(it) }).distinct().forEach { date ->
                        DropdownMenuItem(text = { Text(Words.given(fullDate.format(date))) }, modifier = Modifier.then(if (date == day) Modifier.focusRequester(dayFocus) else Modifier).menuItemFocus().probe("live:guide-day:$date"), onClick = { day = date; selected = date.atStartOfDay(zone).toInstant().toEpochMilli(); daysOpen = false })
                    }
                }
            }
            Box {
                QuietButton({ timesOpen = true }, modifier = Modifier.focusRequester(timeOpener).controlFocus(allowInModal = true, enabled = !timesOpen).probe("live:guide-time")) { Text(liveClock(selected)) }
                DesktopDropdownMenu(timesOpen, { timesOpen = false }, timeOpener, timeFocus, modifier = Modifier.heightIn(max = 280.dp)) {
                    (listOf(selected) + times).distinct().sorted().forEach { instant -> DropdownMenuItem(text = { Text(liveClock(instant)) }, leadingIcon = { RadioButton(selected == instant, null) }, modifier = Modifier.then(if (selected == instant) Modifier.focusRequester(timeFocus) else Modifier).menuItemFocus().probe("live:guide-time:$instant"), onClick = { selected = instant; timesOpen = false }) }
                }
            }
            Text(tr("Local time") + " · ${zone.id}", style = MaterialTheme.typography.bodySmall)
        } }, dismissButton = { TextButton({ datePicker = false }) { Text(tr("Cancel")) } }, confirmButton = { Button({ owner.moveWindow(selected); datePicker = false }) { Text(tr("Show guide")) } })
    }
}

// Native layout and schedules use the same core presentation rules as Android.
internal fun desktopGuideCells(programs: List<LiveProgram>, start: Long, end: Long) = liveGuideCells(programs, start, end)
internal fun desktopScheduleGroup(schedule: LiveSchedule, now: Long) = liveScheduleGroup(schedule, now)
internal fun liveClock(value: Long?): String {
    if (value == null) return tr("Time unavailable")
    val local = Instant.ofEpochMilli(value).atZone(ZoneId.systemDefault())
    return DateFormat.getTimeInstance(DateFormat.SHORT, Words.locale).format(Date(value)) +
        if (local.zone.rules.getValidOffsets(local.toLocalDateTime()).size > 1) " ${local.offset}" else ""
}
internal fun liveDay(value: Long): String = Words.given(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(Words.locale).format(Instant.ofEpochMilli(value).atZone(ZoneId.systemDefault())))
/** "Today", "Tomorrow", else the date. */
private fun liveNear(value: Long): String {
    val day = Instant.ofEpochMilli(value).atZone(ZoneId.systemDefault()).toLocalDate(); val today = Instant.now().atZone(ZoneId.systemDefault()).toLocalDate()
    return when (day) { today -> tr("Today"); today.plusDays(1) -> tr("Tomorrow"); else -> liveDay(value) }
}
private fun liveTimes(program: LiveProgram): String {
    val from = liveInstant(program.startDate); val to = liveInstant(program.endDate)
    return if (from == null || to == null || to <= from) tr("Time unavailable") else "${liveClock(from)} – ${liveClock(to)}"
}
private fun liveRangeOrNull(start: String?, end: String?): String? {
    val from = liveInstant(start); val to = liveInstant(end)
    if (from == null || to == null || to <= from) return null
    val today = Instant.now().atZone(ZoneId.systemDefault()).toLocalDate()
    val day = Instant.ofEpochMilli(from).atZone(ZoneId.systemDefault()).toLocalDate()
    val endDay = Instant.ofEpochMilli(to).atZone(ZoneId.systemDefault()).toLocalDate()
    return (if (day != today) "${liveDay(from)} · " else "") + liveClock(from) + " – " + (if (endDay != day && to - from >= 86_400_000) "${liveDay(to)} · " else "") + liveClock(to)
}
internal fun liveRange(start: String?, end: String?): String = liveRangeOrNull(start, end) ?: tr("Time unavailable")

@Composable private fun LiveToggle(selected: Boolean, action: () -> Unit, label: String, modifier: Modifier = Modifier) {
    val m = modifier.controlFocus().semantics { this.selected = selected; stateDescription = if (selected) tr("On") else tr("Off") }
    if (selected) FilledTonalButton(action, modifier = m) { Text(label) }
    else QuietButton(action, modifier = m) { Text(label) }
}
