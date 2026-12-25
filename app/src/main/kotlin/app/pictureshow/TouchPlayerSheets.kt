/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package app.pictureshow

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.pictureshow.core.Account
import app.pictureshow.core.chapterImageUrl
import app.pictureshow.core.decimal
import app.pictureshow.core.playback.DialogueBoostMode
import app.pictureshow.core.playback.MediaStreamType
import app.pictureshow.core.playback.PlayMethod
import app.pictureshow.core.playback.PlaybackEngineChoice
import app.pictureshow.core.playback.PlaybackQualityPresentation
import app.pictureshow.core.playback.PlaybackSpeeds
import app.pictureshow.core.playback.SleepTimerChoice
import app.pictureshow.core.playback.SubtitleDeliveryMethod
import app.pictureshow.core.playback.sleepTimerLabel
import app.pictureshow.core.tr
import app.pictureshow.ui.look.OutlinedButton
import app.pictureshow.ui.look.SegmentedButton
import coil3.compose.AsyncImage
import kotlin.math.abs
import kotlinx.coroutines.flow.first

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TouchPlayerSheetContent(
    sheet: TouchPlayerSheet,
    host: PlaybackHostState,
    trackMenus: PlayerTrackMenuPreparation,
    account: Account? = null,
    options: TouchPlayerOptions,
    onOpen: (TouchPlayerSheet) -> Unit,
    onDismiss: () -> Unit,
    onSeek: (Long) -> Unit
) {
    LocalOfflinePlayback.current?.reconnect?.let { OfflineReconnectLifetime(it) }
    // In the sheet's place, over the video alone; Done goes back to the video, where the change shows.
    var styling by remember(sheet) { mutableStateOf(false) }
    if (styling) {
        PlayerSubtitleAppearance(host, touch = true, onClose = onDismiss)
        return
    }
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        SheetKeepsSystemBarsHidden()
        Column(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 12.dp).testTag("touch:sheet:$sheet")) {
            // A page opened from Options goes back to it, by its arrow or by Back, which would otherwise close everything.
            val parent = sheet.parent
            BackHandler(enabled = parent != null) { parent?.let(onOpen) }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                if (parent != null) {
                    IconButton({ onOpen(parent) }, Modifier.offset(x = (-12).dp).size(48.dp).testTag("touch:sheet:back")) {
                        Icon(touchActionIcon("back"), tr("Back to {page}", "page" to parent.title))
                    }
                }
                Text(
                    sheet.title,
                    style = MaterialTheme.typography.titleLarge,
                    modifier = Modifier.weight(1f).semantics { heading() }
                )
            }
            when (sheet) {
                TouchPlayerSheet.Chapters -> TouchChapterChoices(host, account, onDismiss, onSeek)
                TouchPlayerSheet.Tracks -> TouchTracks(host, trackMenus, account, onDismiss) { styling = true }
                TouchPlayerSheet.Options -> TouchOptions(host, options, onOpen, onDismiss)
                TouchPlayerSheet.Quality -> TouchQualityChoices(host, onDismiss)
                TouchPlayerSheet.Speed -> TouchSpeedChoices(host, onDismiss)
                TouchPlayerSheet.Info -> TouchPlaybackInformation(host, onDismiss)
                TouchPlayerSheet.Boost -> TouchBoostChoices(host, onDismiss)
                TouchPlayerSheet.Sleep -> TouchSleepChoices(host, onDismiss)
            }
        }
    }
}

@Composable
private fun TouchChoiceRow(
    label: String,
    selected: Boolean,
    tag: String,
    description: String? = null,
    enabled: Boolean = true,
    onClick: () -> Unit
) {
    TouchRadioRow(selected, Modifier.testTag(tag), enabled = enabled, description = description, onClick = onClick) {
        Text(label, Modifier.weight(1f))
    }
}

@Composable
private fun TouchChapterChoices(host: PlaybackHostState, account: Account?, onDismiss: () -> Unit, onSeek: (Long) -> Unit) {
    val chapters = host.metadata.chapters
    val current = chapters.indexOfLast { it.startMs <= host.position }
    // PLAY-13: the current chapter is on screen when the sheet opens, however long the list.
    LazyColumn(state = rememberLazyListState(initialFirstVisibleItemIndex = current.coerceAtLeast(0))) {
        itemsIndexed(chapters) { index, chapter ->
            // Places to jump to, not a setting: a plain row, and only the one playing says where the film is.
            Row(
                Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(role = Role.Button) {
                    onSeek(chapter.startMs)
                    onDismiss()
                }.semantics { selected = index == current }.padding(vertical = 4.dp).testTag("touch:chapter:$index"),
                horizontalArrangement = Arrangement.spacedBy(16.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                val tag = chapter.imageTag
                if (tag != null && account != null) {
                    AsyncImage(
                        chapterImageUrl(account.server, host.item.id, index, tag),
                        contentDescription = null,
                        modifier = Modifier.width(96.dp).height(54.dp)
                    )
                }
                val name = chapter.name.ifBlank { tr("Chapter {n}", "n" to index + 1) }
                Text("$name · ${playerTime(chapter.startMs)}", Modifier.weight(1f))
                // For translators: marks the chapter that is playing.
                if (index == current) Text(tr("Now"), Modifier.clearAndSetSemantics {}, style = MaterialTheme.typography.labelLarge)
            }
        }
    }
}

/** What Options shows that only the player itself knows or can do. Null where this viewing doesn't have it. */
internal class TouchPlayerOptions(
    val speed: String,
    val quality: String,
    /** Why quality can't be chosen, in place of a value. */
    val qualityFixed: String? = null,
    val qualityReady: Boolean = true,
    val sleep: String? = null,
    val boost: String? = null,
    val boostReady: Boolean = true,
    val zoomed: Boolean? = null,
    val onZoom: () -> Unit = {},
    val onPictureInPicture: (() -> Unit)? = null,
    /** Why the server is converting this, when it is; Playback info has the rest and how to fix it (PLAY-27). */
    val converting: String? = null,
    /** Why Watch together can't be used here. */
    val watchTogetherUnavailable: String? = null,
    val onWatchTogether: () -> Unit = {}
)

/** One thing to change and what it is now. A row that can't be used keeps its words readable: they are the reason. */
@Composable
private fun TouchOptionRow(
    label: String,
    tag: String,
    value: String? = null,
    reason: String? = null,
    enabled: Boolean = reason == null,
    onClick: () -> Unit
) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag(tag)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick).padding(vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                label,
                color = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodyLarge
            )
            reason?.let { Text(it, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium) }
        }
        value?.let {
            Text(
                it,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodyLarge,
                textAlign = TextAlign.End,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.widthIn(max = 200.dp)
            )
        }
    }
}

/** Everything that isn't a track or one of the picture's own buttons, in the TV's order and the TV's words. */
@Composable
private fun TouchOptions(host: PlaybackHostState, options: TouchPlayerOptions, onOpen: (TouchPlayerSheet) -> Unit, onDismiss: () -> Unit) {
    val rows = buildList<@Composable () -> Unit> {
        // For translators: how fast the video plays.
        add { TouchOptionRow(tr("Speed"), "touch:open:Speed", options.speed) { onOpen(TouchPlayerSheet.Speed) } }
        add {
            TouchOptionRow(
                TouchPlayerSheet.Quality.title,
                "touch:open:Quality",
                options.quality.takeIf { options.qualityFixed == null },
                options.qualityFixed,
                enabled = options.qualityFixed == null && options.qualityReady
            ) { onOpen(TouchPlayerSheet.Quality) }
        }
        options.sleep?.let { value ->
            add { TouchOptionRow(TouchPlayerSheet.Sleep.title, "touch:open:Sleep", value) { onOpen(TouchPlayerSheet.Sleep) } }
        }
        options.boost?.let { value ->
            add {
                TouchOptionRow(
                    TouchPlayerSheet.Boost.title,
                    "touch:open:Boost",
                    value.takeIf { options.boostReady },
                    value.takeUnless { options.boostReady }
                ) { onOpen(TouchPlayerSheet.Boost) }
            }
        }
        options.zoomed?.let { zoomed ->
            add {
                // For translators: enlarges the picture to cut off black bars that are part of the video.
                TouchOptionRow(tr("Zoom"), "touch:picture-zoom", if (zoomed) tr("Zoomed to picture") else tr("Whole frame")) {
                    options.onZoom()
                    onDismiss()
                }
            }
        }
        if (host.metadata.chapters.isNotEmpty()) {
            add {
                val now = seekChapterName(host.metadata.chapters, host.position)
                TouchOptionRow(TouchPlayerSheet.Chapters.title, "touch:open:Chapters", now) { onOpen(TouchPlayerSheet.Chapters) }
            }
        }
        options.onPictureInPicture?.let { enter ->
            add {
                TouchOptionRow(tr("Picture in picture"), "touch:pip") {
                    onDismiss()
                    enter()
                }
            }
        }
        add {
            TouchOptionRow(TouchPlayerSheet.Info.title, "touch:open:Info", reason = options.converting, enabled = true) {
                onOpen(TouchPlayerSheet.Info)
            }
        }
        add {
            TouchOptionRow(tr("Watch together"), "touch:syncplay", reason = options.watchTogetherUnavailable) {
                onDismiss()
                options.onWatchTogether()
            }
        }
    }
    BoxWithConstraints {
        // Held sideways there is width to spare and little height: two columns, read down, keep every row in view.
        val columns = if (maxWidth >= TOUCH_TRACKS_BESIDE) 2 else 1
        Row(
            Modifier.testTag("touch:options").verticalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(32.dp)
        ) {
            rows.chunked((rows.size + columns - 1) / columns).forEach { column ->
                Column(Modifier.weight(1f)) { column.forEach { it() } }
            }
        }
    }
}

/** Wide enough for two columns, as Audio and Subtitles stand on TV; upright they are one above the other. */
private val TOUCH_TRACKS_BESIDE = 520.dp

/** PLAY-32 on a touch screen: both tracks in one sheet, which stays open so both can be set. A pick applies at once. */
@Composable
private fun TouchTracks(
    host: PlaybackHostState,
    preparation: PlayerTrackMenuPreparation,
    account: Account?,
    onDismiss: () -> Unit,
    onAppearance: () -> Unit
) {
    val offlinePlayback = LocalOfflinePlayback.current
    val reconnect = offlinePlayback?.reconnect
    val sleep = LocalPlayerSleep.current
    if (reconnect != null && reconnect.state != OfflineReconnectState.Idle) {
        OfflineReconnectTouchContent(reconnect.state, onStream = {
            reconnect.accept(
                OutputReconnectPlayer(host.output, { host.state.audioIndex to host.state.subtitleIndex }) { stream ->
                    host.closeForStream {
                        sleep?.let { playerSleepCarry.leave(host.item.id, it.timer) }
                        stream()
                    }
                }
            )
        }, onClose = onDismiss)
        return
    }
    val decision = host.state.decision
    val menus = preparation.menus?.takeIf { decision != null }
    if (menus == null) {
        // Labels are prepared off the main thread and a title that's still loading has none yet (leg 79).
        Text(tr("Waiting for playback information…"), Modifier.heightIn(min = 48.dp))
        return
    }
    // SUB-DL: the sheet turns into the download flow in place, and Done still closes it.
    val offersDownload = account != null && offlinePlayback == null && !host.isLive
    var downloading by remember { mutableStateOf(false) }
    if (downloading && account != null && decision != null) {
        val search = rememberRemoteSubtitleSearch(account) ?: return
        val target = remember(decision.mediaSourceId) {
            app.pictureshow.core.subtitles.RemoteSubtitleTarget(
                host.item.id,
                host.item.type,
                playable = true,
                mediaSourceId = decision.mediaSourceId,
                streams = decision.mediaSource?.mediaStreams.orEmpty(),
                selectedAudio = host.state.audioIndex
            )
        }
        TouchSubtitleDownloadContent(
            search,
            target,
            onAdopted = { host.controller?.adoptDownloadedSubtitle(it.audioIndex, it.subtitleIndex) },
            onClose = onDismiss
        )
        return
    }

    fun LazyListScope.tracks(type: MediaStreamType) {
        val menu = menus[type]
        val selectedIndex = if (type == MediaStreamType.Audio) host.state.audioIndex else host.state.subtitleIndex
        val name = if (type == MediaStreamType.Audio) tr("Audio") else tr("Subtitles")
        // Not shown: the rows' keys and test tags.
        val list = if (type == MediaStreamType.Audio) "Audio" else "Subtitles"
        item(key = "$list:title") {
            Text(
                name,
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.tertiary,
                modifier = Modifier.padding(top = 8.dp, bottom = 4.dp).semantics { heading() }
            )
        }
        val notice = menu.emptyNotice
        if (notice != null) {
            // PLAY-08: nothing to pick.
            item(key = "$list:empty") { Text(notice, Modifier.heightIn(min = 48.dp).testTag("touch:track-empty:$list")) }
        } else {
            itemsIndexed(menu.choices, key = { _, choice -> "$list:${choice.first}" }) { _, choice ->
                val selected = choice.first == selectedIndex
                TouchChoiceRow(choice.second, selected, "touch:track:$list:${choice.first}", "$name, ${choice.second}") {
                    if (choice.first in menu.needsConnection && reconnect != null) {
                        reconnect.pick(type, choice.first)
                    } else {
                        // The selected row too: tapping it makes it the viewer's own choice (PLAY-23).
                        host.controller?.select(type, choice.first)
                    }
                }
            }
        }
        if (type == MediaStreamType.Audio && notice == null) {
            item(key = "$list:tools") {
                Column {
                    HorizontalDivider(Modifier.padding(vertical = 8.dp))
                    TouchDelayRow(true, "touch:audio-delay", host.audioDelayMs, true, { host.audioDelayMs }) { value, _ ->
                        host.adjustAudioDelay(value)
                    }
                }
            }
        }
        if (type == MediaStreamType.Subtitle) {
            item(key = "$list:tools") {
                val burnedIn = menu.streams.firstOrNull { it.index == selectedIndex }?.deliveryMethod == SubtitleDeliveryMethod.Encode
                Column {
                    // Set apart from the list, so it doesn't read as more rows. No delay for subtitles that don't exist.
                    if (notice == null) {
                        HorizontalDivider(Modifier.padding(vertical = 8.dp))
                        if (burnedIn) {
                            Text(tr("These subtitles are burned into the video. Timing and appearance cannot be changed during playback."))
                        }
                        TouchDelayRow(
                            false,
                            "touch:subtitle-delay",
                            host.subtitleDelayMs,
                            !burnedIn,
                            { host.subtitleDelayMs },
                            host::adjustSubtitleDelay
                        )
                        if (!burnedIn) TouchOptionRow(SettingsPage.SubtitleLook.title, "touch:subtitle-appearance", onClick = onAppearance)
                    }
                    if (offersDownload) {
                        TouchOptionRow(tr("Download subtitles"), "touch:subtitle-download") { downloading = true }
                    }
                }
            }
        }
    }
    BoxWithConstraints {
        if (maxWidth >= TOUCH_TRACKS_BESIDE) {
            Row(horizontalArrangement = Arrangement.spacedBy(32.dp)) {
                listOf(MediaStreamType.Audio, MediaStreamType.Subtitle).forEach { type ->
                    val selected = if (type == MediaStreamType.Audio) host.state.audioIndex else host.state.subtitleIndex
                    LazyColumn(Modifier.weight(1f).selectableGroup(), state = rememberShowsSelected(menus[type], selected)) { tracks(type) }
                }
            }
        } else {
            LazyColumn {
                tracks(MediaStreamType.Audio)
                tracks(MediaStreamType.Subtitle)
            }
        }
    }
}

/**
 * Opens at the top, Off first. Only a list too long for the sheet scrolls, just far enough to show the current track:
 * starting the list at it left a short list clamped half-way, Off cut under the title (rc53 phone, landscape).
 */
@Composable
private fun rememberShowsSelected(menu: PlayerTrackMenu, selectedIndex: Int): LazyListState {
    // The column's own heading is the first item.
    val first = menu.choices.indexOfFirst { it.first == selectedIndex }.coerceAtLeast(0) + 1
    val list = rememberLazyListState()
    LaunchedEffect(list) {
        val layout = snapshotFlow { list.layoutInfo }.first { it.visibleItemsInfo.isNotEmpty() }
        val shown = layout.visibleItemsInfo.firstOrNull { it.index == first }
        if (shown == null || shown.offset + shown.size > layout.viewportEndOffset) {
            list.scrollToItem(first, -(layout.viewportEndOffset - layout.viewportStartOffset) / 3)
        }
    }
    return list
}

/** A delay on one line: earlier, what it is now, later. Holding either keeps going; Reset shows only when there's one to undo. */
@Composable
private fun TouchDelayRow(audio: Boolean, tag: String, value: Int, enabled: Boolean, current: () -> Int, adjust: (Int, Boolean) -> Unit) =
    BoxWithConstraints {
        // In a narrow column, under its own list, "Delay" says enough and stays on one line once Reset is beside it.
        TouchDelayLine(audio, maxWidth >= TOUCH_DELAY_NAMED, tag, value, enabled, current, adjust)
    }

private val TOUCH_DELAY_NAMED = 326.dp

@Composable
private fun TouchDelayLine(
    audio: Boolean,
    named: Boolean,
    tag: String,
    value: Int,
    enabled: Boolean,
    current: () -> Int,
    adjust: (Int, Boolean) -> Unit
) = Column {
    val shown = when {
        !named -> tr("Delay")
        audio -> tr("Audio delay")
        else -> tr("Subtitle delay")
    }
    // Two lines at large type, where the name and the buttons can't share one.
    val stacked = LocalDensity.current.fontScale > 1.3f
    val label: @Composable (Modifier) -> Unit = { modifier -> Text(shown, modifier, style = MaterialTheme.typography.bodyLarge) }
    if (stacked) label(Modifier.padding(top = 8.dp))
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
        if (stacked) Spacer(Modifier.weight(1f)) else label(Modifier.weight(1f))
        if (value != 0) {
            IconButton({ adjust(0, false) }, Modifier.size(48.dp).testTag("$tag:reset"), enabled = enabled) {
                Icon(tvIcon("restart"), if (audio) tr("Reset audio delay") else tr("Reset subtitle delay"), Modifier.size(20.dp))
            }
        }
        val earlier = if (audio) tr("Audio delay, earlier") else tr("Subtitle delay, earlier")
        TouchDelayStep(-100, "\u2212", earlier, enabled, current, adjust)
        Text(
            touchDelayValue(value),
            Modifier.widthIn(min = 72.dp).testTag(tag).semantics {
                val delay = subtitleDelayValue(value)
                contentDescription = if (audio) {
                    tr("Audio delay: {value}", "value" to delay)
                } else {
                    tr("Subtitle delay: {value}", "value" to delay)
                }
                liveRegion = LiveRegionMode.Polite
            },
            textAlign = TextAlign.Center,
            style = MaterialTheme.typography.bodyLarge
        )
        val later = if (audio) tr("Audio delay, later") else tr("Subtitle delay, later")
        TouchDelayStep(100, "+", later, enabled, current, adjust)
    }
}

@Composable
private fun TouchDelayStep(delta: Int, sign: String, name: String, enabled: Boolean, current: () -> Int, adjust: (Int, Boolean) -> Unit) {
    val held = remember { MutableInteractionSource() }
    TextButton(
        enabled = enabled,
        modifier = Modifier.size(48.dp).semantics { contentDescription = name },
        contentPadding = PaddingValues(0.dp),
        interactionSource = held,
        onClick = rememberHeldDelayPress(held, delta, current, adjust)
    ) { Text(sign, Modifier.clearAndSetSemantics {}, style = MaterialTheme.typography.headlineSmall) }
}

/** Short enough to sit between the two buttons: "In sync", "+0.3 s". */
internal fun touchDelayValue(milliseconds: Int): String = when {
    milliseconds == 0 -> tr("In sync")
    else -> {
        val seconds = decimal(abs(milliseconds) / 1000.0, 1, fixed = true)
        // For translators: a delay in seconds, with its sign: "+0.5 s".
        tr("{n} s", "n" to (if (milliseconds > 0) "+" else "\u2212") + seconds)
    }
}

/** This title's quality, a page of Options. */
@Composable
private fun TouchQualityChoices(host: PlaybackHostState, onDismiss: () -> Unit) {
    val choices = PlaybackQualityPresentation.choices
    val current = choices.indexOf(host.qualityOverrideMbps).coerceAtLeast(0)
    LazyColumn(
        Modifier.selectableGroup().testTag("player:quality-menu"),
        state = rememberLazyListState(initialFirstVisibleItemIndex = (current - 1).coerceAtLeast(0))
    ) {
        items(choices) { mbps ->
            TouchRadioRow(mbps == host.qualityOverrideMbps, Modifier.testTag("touch:quality:${mbps ?: "auto"}"), onClick = {
                host.setQualityOverride(mbps)
                onDismiss()
            }) {
                Column(Modifier.weight(1f)) {
                    Text(PlaybackQualityPresentation.choiceLabel(mbps))
                    if (mbps == null) {
                        Text(
                            listOfNotNull(host.automaticQualityContext, host.adaptiveQualityNotice).joinToString("\n"),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TouchSpeedChoices(host: PlaybackHostState, onDismiss: () -> Unit) {
    val sync = host.sync
    val groupState = sync?.state?.collectAsState()?.value
    val selection = remember(sync, groupState) {
        app.pictureshow.core.sync.syncPlayerSpeedSelection(sync?.participating == true)
    }
    val fixedSpeedReason = tr("Speed is fixed at 1× while watching together.")
    val select: (Float) -> Unit = { value ->
        if (app.pictureshow.core.sync.syncPlayerSpeedSelection(host.sync?.participating == true).selectionAllowed) {
            host.output.setSpeed(value)
            onDismiss()
        }
    }
    val speed by host.output.speed.collectAsState()
    val speeds = availablePlaybackSpeeds(speed)
    val note: @Composable () -> Unit = {
        Column(Modifier.padding(vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(PLAYBACK_SPEED_NOTE)
            if (selection.explanationRequired) Text(fixedSpeedReason)
            speed.message?.let { Text(it) }
            if (host.state.decision?.method == PlayMethod.Transcode) Text(PlaybackSpeeds.TRANSCODE)
        }
    }
    // Seven 48 dp rows can't fit a short window. On one row every rate and the current one show with no scrolling (PLAY-25).
    if (isShortTouchWindow() && speeds.size > 1) {
        Column {
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().testTag("touch:speed:segments")) {
                speeds.forEachIndexed { index, value ->
                    SegmentedButton(
                        selected = value == speed.speed,
                        enabled = selection.selectionAllowed,
                        onClick = { select(value) },
                        shape = SegmentedButtonDefaults.itemShape(index, speeds.size),
                        modifier = Modifier.heightIn(min = 48.dp).testTag("touch:speed:${(value * 100).toInt()}"),
                        icon = {},
                        label = { Text(PlaybackSpeeds.label(value), maxLines = 1) }
                    )
                }
            }
            note()
        }
        return
    }
    val current = speeds.indexOf(speed.speed).coerceAtLeast(0)
    LazyColumn(Modifier.selectableGroup(), state = rememberLazyListState(initialFirstVisibleItemIndex = current)) {
        items(speeds) { value ->
            val label = PlaybackSpeeds.label(value)
            // With encoded audio 1× is the only row, so it carries the reason the others are gone (PLAY-25).
            val selected = value == speed.speed
            val reason = if (selection.explanationRequired) {
                "$label. $fixedSpeedReason"
            } else {
                speed.message?.takeIf { selected }?.let { "$label. $it" }
            }
            TouchChoiceRow(label, selected, "touch:speed:${(value * 100).toInt()}", reason, enabled = selection.selectionAllowed) {
                select(value)
            }
        }
        item { note() }
    }
}

/** PLAY-35, the TV's choices in the TV's words. */
@Composable
private fun TouchBoostChoices(host: PlaybackHostState, onDismiss: () -> Unit) {
    LazyColumn(Modifier.selectableGroup()) {
        items(DialogueBoostMode.entries) { mode ->
            TouchChoiceRow(dialogueBoostChoice(mode), mode == host.localPreferences.tuning.dialogueBoost, "touch:boost:$mode") {
                host.chooseDialogueBoost(mode)
                onDismiss()
            }
        }
    }
}

/** PLAY-34, the TV's choices in the TV's words. */
@Composable
private fun TouchSleepChoices(host: PlaybackHostState, onDismiss: () -> Unit) {
    val sleep = LocalPlayerSleep.current ?: return
    LazyColumn(Modifier.selectableGroup()) {
        items(SleepTimerChoice.entries) { choice ->
            val label = sleepTimerLabel(choice, movie = host.item.type != "Episode")
            TouchChoiceRow(label, choice == sleep.timer.choice, "touch:sleep:$choice") {
                sleep.timer = sleep.timer.choose(choice, PlayerSleepState.now())
                onDismiss()
            }
        }
    }
}

@Composable
private fun TouchPlaybackInformation(host: PlaybackHostState, onDismiss: () -> Unit) {
    val decision = host.state.decision
    if (decision == null) {
        Text(tr("Waiting for playback information…"), Modifier.heightIn(min = 48.dp))
        return
    }
    val tracks = rememberReceivedTracks(host.player)
    val speed by host.output.speed.collectAsState()
    Column(Modifier.verticalScroll(rememberScrollState()).testTag("touch:info"), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        val device = touchDeviceNoun(LocalConfiguration.current.smallestScreenWidthDp)
        val lead = playbackInformationLead(
            decision,
            host.state,
            device,
            host.localPreferences.tuning,
            host.effectiveSettings.maxStreamingBitrate
        )
        Text(lead.title, style = MaterialTheme.typography.titleMedium)
        lead.lines.forEach { Text(it) }
        playbackInformationSections(
            decision,
            host.state.audioIndex,
            host.state.subtitleIndex,
            host.effectiveSettings.maxStreamingBitrate / 1_000_000,
            tracks,
            host.localPreferences.tuning,
            host.effectiveSettings.maxStreamingBitrate,
            host.adaptiveQualityNotice,
            speed.encodedAudio,
            device
        ).forEach { section ->
            Text(
                section.title,
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 12.dp).semantics { heading() }
            )
            section.lines.forEach { Text(it) }
        }
        if (host.engineSwitchable) {
            val toMpv = host.shownEngineChoice != PlaybackEngineChoice.Mpv
            OutlinedButton(
                onClick = {
                    onDismiss()
                    host.chooseEngine(if (toMpv) PlaybackEngineChoice.Mpv else PlaybackEngineChoice.Automatic)
                },
                modifier = Modifier.padding(top = 12.dp).heightIn(min = 48.dp).testTag("touch:engine")
            ) { Text(engineSwitchLabel(toMpv)) }
        }
        Text(PLAYBACK_INFORMATION_NOTE, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 12.dp))
    }
}

/**
 * The sheet is its own window, and a new window shows the status and navigation bars the player hid: in landscape the
 * status bar came back over the video while Audio or Subtitles was open (rc66 play-through). Hide them there too.
 */
@Composable
internal fun SheetKeepsSystemBarsHidden() {
    val view = androidx.compose.ui.platform.LocalView.current
    DisposableEffect(view) {
        val window = generateSequence(view.parent) { it.parent }
            .filterIsInstance<androidx.compose.ui.window.DialogWindowProvider>()
            .firstOrNull()?.window
        if (window != null) {
            val controller = androidx.core.view.WindowCompat.getInsetsController(window, window.decorView)
            controller.systemBarsBehavior = androidx.core.view.WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            controller.hide(androidx.core.view.WindowInsetsCompat.Type.systemBars())
        }
        onDispose {}
    }
}
