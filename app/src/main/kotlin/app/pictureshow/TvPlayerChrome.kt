/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.tv.material3.ButtonDefaults
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Icon
import androidx.tv.material3.LocalContentColor
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import kotlinx.coroutines.delay

/** Every TV player list (audio, subtitles, speed, settings, subtitle delay) is one right-hand sheet of this width. */
internal val TV_SHEET_WIDTH = 420.dp

/** Chapters carry a thumbnail, so their sheet is wider; the rows look the same. */
internal val TV_CHAPTER_SHEET_WIDTH = 560.dp

/** Playback info carries two-column technical facts on the same side-sheet surface. */
internal val TV_INFO_SHEET_WIDTH = 480.dp

/** One height for every sheet row, with or without a second line, so a list never looks ragged. */
internal val TV_SHEET_ROW_HEIGHT = 56.dp
internal val TV_CHAPTER_ROW_HEIGHT = 72.dp

/** The app's one side-sheet look (TvSettingsPanel: Sort, Speed, genres, Quality), so the player's sheets match it. */
@Composable
internal fun tvSheetColor() = MaterialTheme.colorScheme.surface

@Composable
internal fun Modifier.tvSheetSurface(width: androidx.compose.ui.unit.Dp): Modifier =
    fillMaxHeight().width(width).background(tvSheetColor(), RoundedCornerShape(topStart = 16.dp, bottomStart = 16.dp))

/** Small round chrome buttons; Play/Pause is larger and anchors the transport. */
internal val TV_CHROME_BUTTON = 44.dp
internal val TV_CHROME_PRIMARY = 56.dp

/** Space under the row for the focused button's name, reserved so the row never moves when focus does. */
internal val TV_CHROME_CAPTION = 22.dp

@Composable
internal fun tvSheetRowColors() = ButtonDefaults.colors(
    containerColor = Color.Transparent,
    contentColor = MaterialTheme.colorScheme.onSurface,
    focusedContainerColor = MaterialTheme.colorScheme.inverseSurface,
    focusedContentColor = MaterialTheme.colorScheme.inverseOnSurface,
    pressedContainerColor = MaterialTheme.colorScheme.inverseSurface,
    pressedContentColor = MaterialTheme.colorScheme.inverseOnSurface,
    disabledContainerColor = Color.Transparent,
    disabledContentColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f)
)

/** The selected-choice marker: the settings pickers' own radio, at the row's end. */
@Composable
internal fun TvSheetRadioDot(selected: Boolean) = TvSettingsRadioIndicator(selected)

/**
 * A choice label's first part is its name and the rest its details ("English · AC-3 5.1 · Default" reads as "English"
 * over "AC-3 5.1 · Default"), so every row is one name line plus one quieter detail line.
 */
internal fun sheetRowLines(label: String): Pair<String, String?> {
    val cut = label.indexOf(" · ")
    return if (cut <= 0) label to null else label.substring(0, cut) to label.substring(cut + 3).takeIf(String::isNotBlank)
}

/**
 * A track's row. Its label runs language, format, then a descriptive title the server gave it, then badges (core
 * trackLabelPolicy), so two English tracks both read "English" over small details; a descriptive title ("Commentary with
 * filmmakers…") takes the name line, where it tells the tracks apart, over the language and format.
 */
internal fun trackRowLines(label: String): Pair<String, String?> {
    val parts = label.split(" · ")
    val title = parts.getOrNull(2)?.takeUnless {
        it in TRACK_BADGES || it.startsWith("Track ") || it.startsWith("Unknown format")
    } ?: return sheetRowLines(label)
    // The language moves under it: in a narrow sheet "English · Commentary wi…" left the title cut to a word.
    return title to parts.filterIndexed { index, _ -> index != 2 }.joinToString(" · ")
}

private val TRACK_BADGES = setOf("Default", "Forced", "SDH", "External")

@Composable
internal fun TvSheetRowContent(
    label: String,
    selected: Boolean?,
    textSemantics: Boolean = false,
    trailing: String? = null,
    track: Boolean = false
) {
    val (name, detail) = if (track) trackRowLines(label) else sheetRowLines(label)
    Row(
        // The button lays its content out from the top; filling the row's height centres the text on the radio and the row.
        Modifier.fillMaxWidth().fillMaxHeight()
            .then(if (textSemantics) Modifier else Modifier.clearAndSetSemantics { contentDescription = label }),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                name,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = if (selected == true) FontWeight.SemiBold else FontWeight.Normal,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            detail?.let {
                Text(
                    it,
                    style = MaterialTheme.typography.bodySmall,
                    color = LocalContentColor.current.copy(alpha = 0.7f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        trailing?.let {
            Text(it, style = MaterialTheme.typography.bodyMedium, color = LocalContentColor.current.copy(alpha = 0.8f), maxLines = 1)
        }
        if (selected != null) TvSheetRadioDot(selected)
    }
}

/** A sheet row that opens something else (Subtitle delay, Download subtitles, a settings entry): no radio, a value at the end. */
@Composable
internal fun TvSheetLinkRow(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    value: String? = null,
    detail: String? = null,
    enabled: Boolean = true,
    indent: Boolean = false,
    chevron: Boolean = true
) {
    androidx.tv.material3.Button(
        onClick = onClick,
        enabled = enabled,
        scale = ButtonDefaults.scale(focusedScale = 1f),
        shape = ButtonDefaults.shape(RoundedCornerShape(10.dp)),
        colors = tvSheetRowColors(),
        contentPadding = PaddingValues(horizontal = 12.dp),
        modifier = modifier.fillMaxWidth().height(TV_SHEET_ROW_HEIGHT)
    ) {
        Row(
            Modifier.fillMaxWidth().fillMaxHeight().padding(start = if (indent) 34.dp else 0.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f)) {
                Text(label, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                detail?.let {
                    Text(
                        it,
                        style = MaterialTheme.typography.bodySmall,
                        color = LocalContentColor.current.copy(alpha = 0.7f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            value?.let {
                Text(it, style = MaterialTheme.typography.bodyMedium, color = LocalContentColor.current.copy(alpha = 0.8f), maxLines = 1)
            }
            if (chevron) Text("  ›", style = MaterialTheme.typography.bodyLarge, modifier = Modifier.clearAndSetSemantics { })
        }
    }
}

/**
 * A TV player control: a round icon that fills white on focus. Universal transport icons (play/pause, back/forward,
 * next) never show a caption; other actions show their name under the icon only while focused. The name is always
 * in semantics, so a screen reader and tests find it whether or not it is drawn.
 */
@Composable
internal fun TvChromeButton(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    primary: Boolean = false,
    caption: Boolean = true
) {
    var focused by remember { mutableStateOf(false) }
    val size = if (primary) TV_CHROME_PRIMARY else TV_CHROME_BUTTON
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Surface(
            onClick = onClick,
            enabled = enabled,
            modifier = modifier.size(size).onFocusChanged { focused = it.isFocused }
                .semantics { text = AnnotatedString(label) },
            shape = ClickableSurfaceDefaults.shape(shape = CircleShape),
            colors = ClickableSurfaceDefaults.colors(
                containerColor = if (primary) Color.White.copy(alpha = 0.22f) else Color.Transparent,
                contentColor = Color(0xFFE6E9F0),
                focusedContainerColor = Color.White,
                focusedContentColor = Color(0xFF10131C),
                pressedContainerColor = Color.White,
                pressedContentColor = Color(0xFF10131C),
                disabledContainerColor = Color.Transparent,
                disabledContentColor = Color.White.copy(alpha = 0.3f)
            ),
            border = ClickableSurfaceDefaults.border(
                border = if (primary) {
                    androidx.tv.material3.Border(
                        androidx.compose.foundation.BorderStroke(1.dp, Color.White.copy(alpha = 0.3f)),
                        shape = CircleShape
                    )
                } else {
                    androidx.tv.material3.Border.None
                },
                focusedBorder = androidx.tv.material3.Border.None
            ),
            scale = ClickableSurfaceDefaults.scale(focusedScale = if (rememberAssistiveServiceInUse()) 1f else 1.1f)
        ) {
            Box(Modifier.size(size), contentAlignment = Alignment.Center) {
                Icon(icon, contentDescription = null, modifier = Modifier.size(if (primary) 30.dp else 24.dp))
            }
        }
        Box(Modifier.height(TV_CHROME_CAPTION), contentAlignment = Alignment.BottomCenter) {
            if (caption && focused) {
                Text(
                    label,
                    style = MaterialTheme.typography.labelMedium,
                    color = Color.White,
                    maxLines = 1,
                    // Laid out at zero width and centred under the icon, so a long name never widens the row.
                    modifier = Modifier.testTag("player:caption").clearAndSetSemantics { }.layout { measurable, constraints ->
                        val placeable = measurable.measure(constraints.copy(minWidth = 0, maxWidth = Constraints.Infinity))
                        layout(0, placeable.height) { placeable.place(-placeable.width / 2, 0) }
                    }
                )
            }
        }
    }
}

/**
 * Brief status notices (quality lowered, progress not saved, fixed download quality): a small toast at the top end
 * that shows for [durationMs] and goes, instead of a sentence under the controls. A new [message] shows again.
 */
@Composable
internal fun TvPlayerToast(message: String?, modifier: Modifier = Modifier, tag: String = "player:toast", durationMs: Long = 6_000) {
    var shown by remember(message) { mutableStateOf(message != null) }
    LaunchedEffect(message) {
        if (message != null) {
            delay(durationMs)
            shown = false
        }
    }
    AnimatedVisibility(shown && message != null, modifier, enter = fadeIn(), exit = fadeOut()) {
        Text(
            message.orEmpty(),
            style = MaterialTheme.typography.bodyMedium,
            color = Color.White,
            modifier = Modifier.widthIn(max = 520.dp)
                .background(Color(0xF0161B27), RoundedCornerShape(12.dp))
                .border(1.dp, Color.White.copy(alpha = 0.14f), RoundedCornerShape(12.dp))
                .padding(horizontal = 18.dp, vertical = 12.dp)
                .testTag(tag)
                .semantics { liveRegion = LiveRegionMode.Polite }
        )
    }
}

/**
 * The VOD control row: settings at the start, the transport centred (Play/Pause anchored in the middle of the
 * screen), tracks and chapters at the end. Every button's icon centre sits on one line whatever its size.
 */
@Composable
internal fun TvVodControlRow(
    modifier: Modifier = Modifier,
    start: @Composable RowScope.() -> Unit,
    center: @Composable RowScope.() -> Unit,
    end: @Composable RowScope.() -> Unit
) {
    Box(
        modifier.fillMaxWidth().height(TV_CHROME_PRIMARY + TV_CHROME_CAPTION).focusGroup().testTag("player:transport")
    ) {
        Row(Modifier.align(Alignment.CenterStart), horizontalArrangement = Arrangement.spacedBy(16.dp), content = start)
        Row(
            Modifier.align(Alignment.Center),
            horizontalArrangement = Arrangement.spacedBy(20.dp),
            verticalAlignment = Alignment.CenterVertically,
            content = center
        )
        Row(Modifier.align(Alignment.CenterEnd), horizontalArrangement = Arrangement.spacedBy(16.dp), content = end)
    }
}

/**
 * The settings sheet behind the gear: the actions whose icon alone wouldn't say what they do, as worded rows with
 * their current value. Each opens its own sheet or acts at once (Stop).
 */
@Composable
internal fun PlayerPanelScope.TvPlaybackSettingsSheet(
    speed: String,
    quality: String,
    qualityDetail: String?,
    qualityEnabled: Boolean,
    watchTogether: String,
    onSpeed: () -> Unit,
    onQuality: () -> Unit,
    onInfo: () -> Unit,
    onWatchTogether: () -> Unit,
    onStop: () -> Unit,
    /** Sub-sheet title being returned from so focus lands on the row that opened it. */
    returnFrom: String? = null,
    /** PLAY-35: current mode, or "Unavailable with passthrough" when disabled on encoded audio. */
    dialogueBoost: String? = null,
    dialogueBoostEnabled: Boolean = true,
    onDialogueBoost: () -> Unit = {},
    /** PLAY-34: current choice and time left; null hides the row (a SyncPlay group shares one timeline). */
    sleepTimer: String? = null,
    sleepTimerDetail: String? = null,
    onSleepTimer: () -> Unit = {}
) {
    val speedFocus = remember { FocusRequester() }
    val qualityFocus = remember { FocusRequester() }
    val dialogueBoostFocus = remember { FocusRequester() }
    val sleepTimerFocus = remember { FocusRequester() }
    val infoFocus = remember { FocusRequester() }
    val watchTogetherFocus = remember { FocusRequester() }
    val stopFocus = remember { FocusRequester() }
    val window = LocalWindowInfo.current
    val windowFocused = window.isWindowFocused
    var placed by remember { mutableStateOf(false) }
    var drawerFocused by remember { mutableStateOf(false) }
    var returnPending by remember(returnFrom) { mutableStateOf(true) }
    Column(
        Modifier.tvSheetSurface(TV_SHEET_WIDTH)
            .padding(horizontal = 20.dp, vertical = 28.dp)
            .onPreviewKeyEvent {
                returnPending = false
                false
            }.pointerInput(returnFrom) {
                awaitPointerEventScope {
                    while (true) {
                        if (awaitPointerEvent(PointerEventPass.Initial).type == PointerEventType.Press) returnPending = false
                    }
                }
            }.onFocusChanged {
                if (drawerFocused && !it.hasFocus) returnPending = false
                drawerFocused = it.hasFocus
            }.focusGroup().onGloballyPositioned { placed = true },
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Text(
            "Playback settings",
            style = MaterialTheme.typography.titleLarge,
            modifier = Modifier.padding(start = 12.dp, bottom = 12.dp).clearAndSetSemantics { }
        )
        TvSheetLinkRow("Speed", onSpeed, Modifier.focusRequester(speedFocus).testTag("player:speed"), value = speed, indent = false)
        TvSheetLinkRow(
            "Quality",
            onQuality,
            Modifier.focusRequester(qualityFocus).testTag("player:quality"),
            value = quality,
            detail = qualityDetail,
            enabled = qualityEnabled,
            indent = false
        )
        dialogueBoost?.let {
            TvSheetLinkRow(
                "Dialogue boost",
                onDialogueBoost,
                Modifier.focusRequester(dialogueBoostFocus).testTag("player:dialogue-boost"),
                value = it,
                enabled = dialogueBoostEnabled,
                indent = false,
                chevron = dialogueBoostEnabled
            )
        }
        sleepTimer?.let {
            TvSheetLinkRow(
                "Sleep timer",
                onSleepTimer,
                Modifier.focusRequester(sleepTimerFocus).testTag("player:sleep-timer"),
                value = it,
                detail = sleepTimerDetail,
                indent = false
            )
        }
        TvSheetLinkRow("Playback info", onInfo, Modifier.focusRequester(infoFocus).testTag("player:info"), indent = false)
        TvSheetLinkRow(
            watchTogether,
            onWatchTogether,
            Modifier.focusRequester(watchTogetherFocus).testTag("player:syncplay"),
            indent = false
        )
        TvSheetLinkRow("Stop playback", onStop, Modifier.focusRequester(stopFocus).testTag("player:stop"), indent = false, chevron = false)
    }
    LaunchedEffect(returnFrom, windowFocused, placed, returnPending, qualityEnabled, dialogueBoostEnabled, sleepTimer != null) {
        if (!placed || !windowFocused || !returnPending) return@LaunchedEffect
        val target = when (returnFrom) {
            "Playback speed" -> speedFocus
            "Quality" -> if (qualityEnabled) qualityFocus else speedFocus
            "Dialogue boost" -> if (dialogueBoost != null && dialogueBoostEnabled) dialogueBoostFocus else speedFocus
            "Sleep timer" -> if (sleepTimer != null) sleepTimerFocus else speedFocus
            "Playback info" -> infoFocus
            else -> speedFocus
        }
        // A dialog can release native focus a layout before Compose will accept the request.
        repeat(2) {
            withFrameNanos { }
            if (!returnPending || !window.isWindowFocused) return@LaunchedEffect
            if (target.requestIfAttached()) {
                returnPending = false
                return@LaunchedEffect
            }
        }
        if (returnPending && window.isWindowFocused && target != speedFocus) speedFocus.requestIfAttached()
        returnPending = false
    }
}

@Composable
internal fun TvSubtitleDelayRow(
    subtitle: Int?,
    delivery: app.pictureshow.core.playback.SubtitleDeliveryMethod?,
    value: String,
    onClick: () -> Unit
) {
    if (subtitle != null && subtitle >= 0 && delivery != app.pictureshow.core.playback.SubtitleDeliveryMethod.Encode) {
        TvSheetLinkRow("Subtitle delay", onClick, Modifier.testTag("player:subtitle-delay"), value = value)
    }
}

/** SET-15 from the player: the same choices as Settings, over the video they change. */
@Composable
internal fun TvSubtitleAppearanceRow(subtitle: Int?, delivery: app.pictureshow.core.playback.SubtitleDeliveryMethod?, onClick: () -> Unit) {
    if (subtitle != null && subtitle >= 0 && delivery != app.pictureshow.core.playback.SubtitleDeliveryMethod.Encode) {
        TvSheetLinkRow(SUBTITLE_APPEARANCE, onClick, Modifier.testTag("player:subtitle-appearance"))
    }
}

/** PLAY-32: the Audio & subtitles sheet holds two side-sheet lists side by side. */
internal val TV_TRACKS_SHEET_WIDTH = 700.dp

/**
 * PLAY-32: one sheet, Audio on the left (focused first) and Subtitles on the right, each a list of the side-sheet
 * family. Left and Right move between them; Back closes the sheet.
 */
@Composable
internal fun TvTracksSheet(audio: @Composable () -> Unit, subtitles: @Composable () -> Unit) {
    Row(
        Modifier.tvSheetSurface(TV_TRACKS_SHEET_WIDTH).padding(horizontal = 20.dp, vertical = 28.dp).testTag("player:tracks-sheet"),
        horizontalArrangement = Arrangement.spacedBy(20.dp)
    ) {
        Box(Modifier.weight(1f).fillMaxHeight()) { audio() }
        Box(Modifier.weight(1f).fillMaxHeight()) { subtitles() }
    }
}

/** A column of the tracks sheet with nothing to pick: its title, why, and any action under it (find subtitles). */
@Composable
internal fun TvTracksEmptyColumn(title: String, notice: String?, actions: @Composable () -> Unit = {}) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            title,
            style = MaterialTheme.typography.titleLarge,
            modifier = Modifier.padding(start = 12.dp, bottom = 8.dp).clearAndSetSemantics { }
        )
        notice?.let {
            Text(it, style = MaterialTheme.typography.bodyMedium, color = Color(0xFFB8BFCE), modifier = Modifier.padding(start = 12.dp))
        }
        Column(Modifier.focusGroup(), verticalArrangement = Arrangement.spacedBy(4.dp)) { actions() }
    }
}
