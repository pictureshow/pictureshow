/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package app.pictureshow

import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SegmentedButton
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.pictureshow.core.Account
import app.pictureshow.core.chapterImageUrl
import app.pictureshow.core.playback.DialogueBoostMode
import app.pictureshow.core.playback.MediaStreamType
import app.pictureshow.core.playback.PlayMethod
import app.pictureshow.core.playback.PlaybackInformation
import app.pictureshow.core.playback.PlaybackSpeeds
import app.pictureshow.core.playback.SleepTimerChoice
import app.pictureshow.core.playback.SubtitleDeliveryMethod
import app.pictureshow.core.playback.sleepTimerLabel
import coil3.compose.AsyncImage
import kotlinx.coroutines.flow.first

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TouchPlayerSheetContent(
    sheet: TouchPlayerSheet,
    host: PlaybackHostState,
    trackMenus: PlayerTrackMenuPreparation,
    account: Account? = null,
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
            // Done's own padding would leave its word short of the margin the title starts on.
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text(sheet.title, style = MaterialTheme.typography.titleLarge, modifier = Modifier.semantics { heading() })
                TextButton(
                    onClick = onDismiss,
                    Modifier.heightIn(min = 48.dp).offset(x = 12.dp).testTag("touch:sheet:done")
                ) { Text("Done") }
            }
            when (sheet) {
                TouchPlayerSheet.Chapters -> TouchChapterChoices(host, account, onDismiss, onSeek)
                TouchPlayerSheet.Audio -> TouchTrackChoices(MediaStreamType.Audio, host, trackMenus, onDismiss, account)
                TouchPlayerSheet.Subtitles -> TouchTrackChoices(MediaStreamType.Subtitle, host, trackMenus, onDismiss, account) {
                    styling =
                        true
                }
                TouchPlayerSheet.Speed -> TouchSpeedChoices(host, onDismiss)
                TouchPlayerSheet.Info -> TouchPlaybackInformation(host)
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
    LazyColumn(Modifier.selectableGroup(), state = rememberLazyListState(initialFirstVisibleItemIndex = current.coerceAtLeast(0))) {
        itemsIndexed(chapters) { index, chapter ->
            TouchRadioRow(index == current, Modifier.testTag("touch:chapter:$index"), onClick = {
                onSeek(chapter.startMs)
                onDismiss()
            }) {
                val tag = chapter.imageTag
                if (tag != null && account != null) {
                    AsyncImage(
                        chapterImageUrl(account.server, host.item.id, index, tag),
                        contentDescription = null,
                        modifier = Modifier.width(96.dp).height(54.dp)
                    )
                }
                Text("${chapter.name.ifBlank { "Chapter ${index + 1}" }} · ${playerTime(chapter.startMs)}", Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun TouchTrackChoices(
    type: MediaStreamType,
    host: PlaybackHostState,
    preparation: PlayerTrackMenuPreparation,
    onDismiss: () -> Unit,
    account: Account? = null,
    onAppearance: () -> Unit = {}
) {
    val offlinePlayback = LocalOfflinePlayback.current
    val reconnect = offlinePlayback?.reconnect
    val sleep = LocalPlayerSleep.current
    if (reconnect != null && reconnect.state != OfflineReconnectState.Idle) {
        OfflineReconnectTouchContent(reconnect.state, onStream = {
            reconnect.accept(
                OutputReconnectPlayer(host.output, { host.state.audioIndex to host.state.subtitleIndex }) { stream ->
                    host.closeForStream {
                        sleep?.let { touchSleepCarry.leave(host.item.id, it.timer) }
                        stream()
                    }
                }
            )
        }, onClose = onDismiss)
        return
    }
    val decision = host.state.decision
    val menu = preparation.menus?.takeIf { decision != null }?.get(type)
    if (menu == null) {
        // Labels are prepared off the main thread and a title that's still loading has none yet (leg 79).
        Text("Waiting for playback information…", Modifier.heightIn(min = 48.dp))
        return
    }
    // SUB-DL: the sheet turns into the download flow in place, and Done still closes it.
    val offersDownload = type == MediaStreamType.Subtitle && account != null && offlinePlayback == null && !host.isLive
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
    val downloadButton: @Composable () -> Unit = {
        if (offersDownload) {
            TextButton(
                onClick = { downloading = true },
                modifier = Modifier.heightIn(min = 48.dp).offset(x = (-12).dp).testTag("touch:subtitle-download")
            ) { Text(stringResource(R.string.subtitle_download_open)) }
        }
    }
    menu.emptyNotice?.let {
        // PLAY-08: nothing to pick, and no delay controls for subtitles that don't exist.
        Text(it, Modifier.heightIn(min = 48.dp).testTag("touch:track-empty"))
        downloadButton()
        return
    }
    val selectedIndex = if (type == MediaStreamType.Audio) host.state.audioIndex else host.state.subtitleIndex
    val first = menu.choices.indexOfFirst { it.first == selectedIndex }.coerceAtLeast(0)
    // Opens at the top, Off first. Only a list too long for the sheet scrolls, just far enough to show the current track:
    // starting the list at it left a short list clamped half-way, Off cut under the title (rc53 phone, landscape).
    val list = rememberLazyListState()
    LaunchedEffect(list) {
        val layout = snapshotFlow { list.layoutInfo }.first { it.visibleItemsInfo.isNotEmpty() }
        val shown = layout.visibleItemsInfo.firstOrNull { it.index == first }
        if (shown == null || shown.offset + shown.size > layout.viewportEndOffset) {
            list.scrollToItem(first, -(layout.viewportEndOffset - layout.viewportStartOffset) / 3)
        }
    }
    LazyColumn(Modifier.selectableGroup(), state = list) {
        itemsIndexed(menu.choices, key = { _, choice -> choice.first }) { _, choice ->
            TouchChoiceRow(choice.second, choice.first == selectedIndex, "touch:track:${choice.first}") {
                if (choice.first in menu.needsConnection && reconnect != null) {
                    reconnect.pick(type, choice.first)
                } else {
                    host.controller?.select(type, choice.first)
                    onDismiss()
                }
            }
        }
        if (type == MediaStreamType.Subtitle) {
            item {
                val burnedIn = menu.streams.firstOrNull { it.index == selectedIndex }?.deliveryMethod == SubtitleDeliveryMethod.Encode
                // Set apart from the list, so it doesn't read as more rows; the buttons' words start on the margin.
                HorizontalDivider(Modifier.padding(vertical = 16.dp))
                if (burnedIn) Text("These subtitles are burned into the video. Timing and appearance cannot be changed during playback.")
                Text("Subtitle delay: ${subtitleDelayValue(host.subtitleDelayMs)}", Modifier.testTag("touch:subtitle-delay"))
                Row(Modifier.offset(x = (-12).dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(-100 to "Earlier", 0 to "Reset", 100 to "Later").forEach { (delta, label) ->
                        val held = remember { MutableInteractionSource() }
                        val press = rememberHeldDelayPress(
                            held,
                            delta,
                            { host.subtitleDelayMs },
                            host::adjustSubtitleDelay
                        )
                        TextButton(
                            enabled = !burnedIn,
                            modifier = Modifier.heightIn(min = 48.dp),
                            interactionSource = held,
                            onClick = press
                        ) { Text(label) }
                    }
                }
                if (!burnedIn) {
                    TextButton(
                        onClick = onAppearance,
                        modifier = Modifier.heightIn(min = 48.dp).offset(x = (-12).dp).testTag("touch:subtitle-appearance")
                    ) { Text(SUBTITLE_APPEARANCE) }
                }
                downloadButton()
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
    val fixedSpeedReason = stringResource(R.string.sync_speed)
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
private fun TouchPlaybackInformation(host: PlaybackHostState) {
    val decision = host.state.decision
    if (decision == null) {
        Text("Waiting for playback information…", Modifier.heightIn(min = 48.dp))
        return
    }
    val tracks = rememberReceivedTracks(host.player)
    val speed by host.output.speed.collectAsState()
    Column(Modifier.verticalScroll(rememberScrollState()).testTag("touch:info"), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(PlaybackInformation.method(decision), style = MaterialTheme.typography.titleMedium)
        playbackInformationSections(
            decision,
            host.state.audioIndex,
            host.state.subtitleIndex,
            host.effectiveSettings.maxStreamingBitrate / 1_000_000,
            tracks,
            host.localPreferences.tuning,
            host.effectiveSettings.maxStreamingBitrate,
            host.adaptiveQualityNotice,
            speed.encodedAudio
        ).forEach { section ->
            Text(
                section.title,
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 12.dp).semantics { heading() }
            )
            section.lines.forEach { Text(it) }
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
