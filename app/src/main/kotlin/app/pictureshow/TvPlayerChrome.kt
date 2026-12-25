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
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Icon
import androidx.tv.material3.LocalContentColor
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import app.pictureshow.core.tr
import app.pictureshow.tv.Rest
import app.pictureshow.tv.RowShape
import app.pictureshow.tv.Surface
import app.pictureshow.ui.DarkLook
import app.pictureshow.ui.Motion
import app.pictureshow.ui.TvLook
import kotlin.math.abs
import kotlinx.coroutines.delay

/** Every TV player list (audio, subtitles, speed, settings, subtitle delay) is one right-hand sheet of this width. */
internal val TV_SHEET_WIDTH = TvLook.sheetWidth

/** Chapters carry a thumbnail, so their sheet is wider; the rows look the same. */
internal val TV_CHAPTER_SHEET_WIDTH = 560.dp

/** Playback info carries two-column technical facts on the same side-sheet surface. */
internal val TV_INFO_SHEET_WIDTH = 480.dp

/** The least height of every sheet row; larger type makes them taller. */
internal val TV_SHEET_ROW_HEIGHT = TvLook.sheetRow

/** A sheet's text stands this far in; a row's own white fill reaches [TV_SHEET_ROW_INSET] past it. */
internal val TV_SHEET_ROW_INSET = 12.dp
internal val TV_SHEET_EDGE = TvLook.sheetPadding - TV_SHEET_ROW_INSET
internal val TV_CHAPTER_ROW_HEIGHT = 72.dp

/** The app's one side-sheet look (TvSettingsPanel: Sort, Speed, genres, Quality), so the player's sheets match it. */
@Composable
internal fun tvSheetColor() = MaterialTheme.colorScheme.surface

/** True once the open sheet is on its way out ([PlayerPanel]). */
internal val LocalSheetLeaving = androidx.compose.runtime.compositionLocalOf { false }

/** The sheet's surface; it slides in from the right as it opens and back as it closes. */
@Composable
internal fun Modifier.tvSheetSurface(width: androidx.compose.ui.unit.Dp): Modifier {
    val shape = RoundedCornerShape(topStart = TvLook.panelRadius, bottomStart = TvLook.panelRadius)
    return sheetSlide(LocalSheetLeaving.current).fillMaxHeight().width(width).background(tvSheetColor(), shape)
}

@Composable
private fun Modifier.sheetSlide(leaving: Boolean): Modifier {
    val away = remember { androidx.compose.animation.core.Animatable(1f) }
    LaunchedEffect(leaving) {
        if (leaving) {
            away.animateTo(1f, androidx.compose.animation.core.tween(Motion.sheetOut, easing = Motion.curve))
        } else {
            away.animateTo(0f, androidx.compose.animation.core.tween(Motion.sheetIn, easing = Motion.curve))
        }
    }
    return graphicsLayer { translationX = away.value * size.width }
}

/** Small round chrome buttons; Play/Pause is larger and anchors the transport. */
internal val TV_CHROME_BUTTON = 44.dp
internal val TV_CHROME_PRIMARY = 56.dp

/** Space under the row for the focused button's name, reserved so the row never moves when focus does. */
internal val TV_CHROME_CAPTION = 22.dp
private val TV_CHROME_WORD_GAP = 8.dp
private val TV_CHROME_WORD_ICON = 20.dp

/** Whether [labels] fit as words beside their icons in one end of the control row, with the transport whole in the middle. */
@Composable
internal fun tvChromeWorded(labels: List<String>, icons: Int = 0): Boolean {
    val measurer = rememberTextMeasurer()
    val style = MaterialTheme.typography.labelLarge
    val density = LocalDensity.current
    val width = LocalWindowInfo.current.containerSize.width
    return remember(labels, icons, style, density, width) {
        with(density) {
            val words = labels.sumOf { measurer.measure(it, style, maxLines = 1, softWrap = false).size.width } +
                labels.size * (30.dp + TV_CHROME_WORD_GAP + TV_CHROME_WORD_ICON).roundToPx() +
                icons * TV_CHROME_BUTTON.roundToPx() + (labels.size + icons - 1) * 12.dp.roundToPx()
            val transport = (TV_CHROME_BUTTON * 3 + TV_CHROME_PRIMARY + 20.dp * 3).roundToPx()
            words <= width / 2 - TvLook.margin.roundToPx() - transport / 2 - 16.dp.roundToPx()
        }
    }
}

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
 * trackLabelPolicy, the order the phone shows on one line). The name line is the language and format, which is what a
 * viewer looks for and always fits ("English · E-AC-3 stereo"); the title and badges go on the quieter line under it,
 * where only the title gives way (rc66 play-through: "English / Dolby Digital Pl…" and "parakeet-ultra" led the rows).
 */
internal fun trackRowLines(label: String, formatOnNameLine: Boolean = true): Pair<String, String?> {
    val parts = label.split(" · ")
    // Where "Portuguese · E-AC-3 stereo" is wider than the column, the format starts the line under the language instead.
    val named = if (formatOnNameLine && parts.size > 1 && parts[1] !in TRACK_BADGES) 2 else 1
    return parts.take(named).joinToString(" · ") to parts.drop(named).joinToString(" · ").takeIf(String::isNotBlank)
}

/** Whether every track row of one list keeps its format on the name line (see [trackRowLines]). */
internal class TrackNameFit {
    var wide by mutableStateOf(true)
}

internal val LocalTrackNameFit = compositionLocalOf<TrackNameFit?> { null }

/** A detail line split into the part that may shorten (a title) and the badges after it, which stay whole. */
internal fun trackDetailParts(detail: String): Pair<String?, String?> {
    val parts = detail.split(" · ")
    val known = TRACK_BADGES
    val badges = parts.takeLastWhile { it in known }
    val title = parts.dropLast(badges.size).joinToString(" · ").takeIf(String::isNotBlank)
    return title to badges.joinToString(" · ").takeIf(String::isNotBlank)
}

/** As core's track labels write them, in the app's language. */
private val TRACK_BADGES get() = setOf(tr("Default"), tr("Forced"), tr("SDH"), tr("External"))

@Composable
internal fun TvSheetRowContent(
    label: String,
    selected: Boolean?,
    textSemantics: Boolean = false,
    trailing: String? = null,
    track: Boolean = false
) {
    val nameStyle = MaterialTheme.typography.bodyLarge
    val measurer = androidx.compose.ui.text.rememberTextMeasurer()
    var nameWidth by remember { mutableIntStateOf(0) }
    val column = LocalTrackNameFit.current
    val (name, detail) = if (track) {
        val wide = trackRowLines(label)
        val fits = nameWidth == 0 ||
            remember(wide.first, nameStyle, nameWidth) {
                !measurer.measure(wide.first, nameStyle, maxLines = 1, constraints = Constraints(maxWidth = nameWidth)).hasVisualOverflow
            }
        // One row that doesn't fit moves the format down in every row of its list, so the rows read alike.
        if (!fits) SideEffect { column?.wide = false }
        if (fits && column?.wide != false) wide else trackRowLines(label, formatOnNameLine = false)
    } else {
        sheetRowLines(label)
    }
    Row(
        // The button lays its content out from the top; filling the row's height centres the text on the radio and the row.
        Modifier.fillMaxWidth().fillMaxHeight()
            .then(if (textSemantics) Modifier else Modifier.clearAndSetSemantics { contentDescription = label }),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f).onSizeChanged { nameWidth = it.width }) {
            Text(
                name,
                style = nameStyle,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            detail?.let {
                val quiet = LocalContentColor.current.copy(alpha = 0.7f)
                if (track) {
                    // The title gives way; a badge after it (Default, Forced, SDH, External) stays whole.
                    val (title, badges) = trackDetailParts(it)
                    Row {
                        title?.let { text ->
                            Text(
                                text,
                                style = MaterialTheme.typography.bodySmall,
                                color = quiet,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false)
                            )
                        }
                        badges?.let { text ->
                            Text(
                                if (title == null) text else " · $text",
                                style = MaterialTheme.typography.bodySmall,
                                color = quiet,
                                maxLines = 1
                            )
                        }
                    }
                } else {
                    Text(it, style = MaterialTheme.typography.bodySmall, color = quiet, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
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
    app.pictureshow.tv.Button(
        onClick = onClick,
        enabled = enabled,
        contentPadding = PaddingValues(horizontal = 12.dp),
        modifier = modifier.fillMaxWidth().heightIn(min = TV_SHEET_ROW_HEIGHT),
        rest = Rest.Clear,
        shape = RowShape
    ) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = TV_SHEET_ROW_HEIGHT).padding(start = if (indent) 34.dp else 0.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f).padding(vertical = if (detail != null) 6.dp else 0.dp)) {
                Text(label, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                detail?.let {
                    Text(
                        it,
                        style = MaterialTheme.typography.bodySmall,
                        color = LocalContentColor.current.copy(alpha = 0.7f),
                        maxLines = 2,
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
    caption: Boolean = true,
    /** Its name stands beside the icon, always, instead of under it on focus. */
    worded: Boolean = false,
    /** The seconds a skip button moves by, said inside its arrow; back is negative. */
    skipSeconds: Int? = null
) {
    if (worded) {
        // The caption's own room stays under it, so the row is as tall as its round neighbours and their middles line up.
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Surface(
                onClick = onClick,
                enabled = enabled,
                modifier = modifier.height(TvLook.buttonHeight).semantics { text = AnnotatedString(label) },
                shape = CircleShape
            ) {
                Row(
                    Modifier.height(TvLook.buttonHeight).padding(start = 14.dp, end = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(TV_CHROME_WORD_GAP)
                ) {
                    Icon(icon, contentDescription = null, modifier = Modifier.size(TV_CHROME_WORD_ICON))
                    Text(
                        label,
                        style = MaterialTheme.typography.labelLarge,
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier.clearAndSetSemantics {}
                    )
                }
            }
            Spacer(Modifier.height(TV_CHROME_CAPTION))
        }
        return
    }
    var focused by remember { mutableStateOf(false) }
    val size = if (primary) TV_CHROME_PRIMARY else TV_CHROME_BUTTON
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Surface(
            onClick = onClick,
            enabled = enabled,
            modifier = modifier.size(size).onFocusChanged { focused = it.isFocused }
                .semantics { text = AnnotatedString(label) },
            shape = CircleShape
        ) {
            Box(Modifier.size(size), contentAlignment = Alignment.Center) {
                if (skipSeconds != null) {
                    CompositionLocalProvider(androidx.compose.material3.LocalContentColor provides LocalContentColor.current) {
                        LiveSeekMark(skipSeconds > 0, abs(skipSeconds), live = false, scale = .9f)
                    }
                } else {
                    Icon(icon, contentDescription = null, modifier = Modifier.size(if (primary) 30.dp else 24.dp))
                }
            }
        }
        Box(Modifier.height(TV_CHROME_CAPTION), contentAlignment = Alignment.BottomCenter) {
            if (caption && focused) {
                Text(
                    label,
                    style = MaterialTheme.typography.labelMedium,
                    color = DarkLook.text,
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
            color = DarkLook.text,
            modifier = Modifier.widthIn(max = 520.dp)
                .background(DarkLook.panel, RoundedCornerShape(TvLook.panelRadius))
                .border(1.dp, DarkLook.quietButton, RoundedCornerShape(TvLook.panelRadius))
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
        Row(
            Modifier.align(Alignment.CenterStart),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            content = start
        )
        Row(
            Modifier.align(Alignment.Center),
            horizontalArrangement = Arrangement.spacedBy(20.dp),
            verticalAlignment = Alignment.CenterVertically,
            content = center
        )
        Row(
            Modifier.align(Alignment.CenterEnd),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            content = end
        )
    }
}

/** The sheet of everything that isn't a track, by the same name on every screen, and the sheets it opens. */
internal enum class TvPlayerSheet {
    Options,
    Speed,
    Quality,
    Info,
    Boost,
    Sleep;

    val title: String
        get() = when (this) {
            Options -> tr("Options")
            Speed -> tr("Playback speed")
            Quality -> tr("Quality")
            Info -> tr("Playback info")
            Boost -> tr("Dialogue boost")
            Sleep -> tr("Sleep timer")
        }
}

/**
 * The sheet behind the gear: the actions whose icon alone wouldn't say what they do, as worded rows with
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
    /** The sheet being returned from, so focus lands on the row that opened it. */
    returnFrom: TvPlayerSheet? = null,
    /** PLAY-35: current mode, or "Unavailable with passthrough" when disabled on encoded audio. */
    dialogueBoost: String? = null,
    dialogueBoostEnabled: Boolean = true,
    onDialogueBoost: () -> Unit = {},
    /** PLAY-34: current choice and time left; null hides the row (a SyncPlay group shares one timeline). */
    sleepTimer: String? = null,
    sleepTimerDetail: String? = null,
    onSleepTimer: () -> Unit = {},
    /** Why the server is converting this, when it is (PLAY-27); Playback info has the rest. */
    converting: String? = null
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
            .padding(horizontal = TV_SHEET_EDGE, vertical = TvLook.marginTop)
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
            TvPlayerSheet.Options.title,
            style = MaterialTheme.typography.titleLarge,
            modifier = Modifier.padding(start = 12.dp, bottom = 12.dp).clearAndSetSemantics { }
        )
        // For translators: how fast the video plays.
        TvSheetLinkRow(tr("Speed"), onSpeed, Modifier.focusRequester(speedFocus).testTag("player:speed"), value = speed, indent = false)
        TvSheetLinkRow(
            TvPlayerSheet.Quality.title,
            onQuality,
            Modifier.focusRequester(qualityFocus).testTag("player:quality"),
            value = quality,
            detail = qualityDetail,
            enabled = qualityEnabled,
            indent = false
        )
        sleepTimer?.let {
            TvSheetLinkRow(
                TvPlayerSheet.Sleep.title,
                onSleepTimer,
                Modifier.focusRequester(sleepTimerFocus).testTag("player:sleep-timer"),
                value = it,
                detail = sleepTimerDetail,
                indent = false
            )
        }
        dialogueBoost?.let {
            TvSheetLinkRow(
                TvPlayerSheet.Boost.title,
                onDialogueBoost,
                Modifier.focusRequester(dialogueBoostFocus).testTag("player:dialogue-boost"),
                value = it,
                enabled = dialogueBoostEnabled,
                indent = false,
                chevron = dialogueBoostEnabled
            )
        }
        TvSheetLinkRow(
            TvPlayerSheet.Info.title,
            onInfo,
            Modifier.focusRequester(infoFocus).testTag("player:info"),
            detail = converting,
            indent = false
        )
        TvSheetLinkRow(
            watchTogether,
            onWatchTogether,
            Modifier.focusRequester(watchTogetherFocus).testTag("player:syncplay"),
            indent = false
        )
        TvSheetLinkRow(
            tr("Stop playback"),
            onStop,
            Modifier.focusRequester(stopFocus).testTag("player:stop"),
            indent = false,
            chevron = false
        )
    }
    LaunchedEffect(returnFrom, windowFocused, placed, returnPending, qualityEnabled, dialogueBoostEnabled, sleepTimer != null) {
        if (!placed || !windowFocused || !returnPending) return@LaunchedEffect
        val target = when (returnFrom) {
            TvPlayerSheet.Speed -> speedFocus
            TvPlayerSheet.Quality -> if (qualityEnabled) qualityFocus else speedFocus
            TvPlayerSheet.Boost -> if (dialogueBoost != null && dialogueBoostEnabled) dialogueBoostFocus else speedFocus
            TvPlayerSheet.Sleep -> if (sleepTimer != null) sleepTimerFocus else speedFocus
            TvPlayerSheet.Info -> infoFocus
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
        TvSheetLinkRow(tr("Subtitle delay"), onClick, Modifier.testTag("player:subtitle-delay"), value = value)
    }
}

/** SET-15 from the player: the same choices as Settings, over the video they change. */
@Composable
internal fun TvSubtitleAppearanceRow(subtitle: Int?, delivery: app.pictureshow.core.playback.SubtitleDeliveryMethod?, onClick: () -> Unit) {
    if (subtitle != null && subtitle >= 0 && delivery != app.pictureshow.core.playback.SubtitleDeliveryMethod.Encode) {
        TvSheetLinkRow(SettingsPage.SubtitleLook.title, onClick, Modifier.testTag("player:subtitle-appearance"))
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
        Modifier.tvSheetSurface(
            TV_TRACKS_SHEET_WIDTH
        ).padding(horizontal = TV_SHEET_EDGE, vertical = TvLook.marginTop).testTag("player:tracks-sheet"),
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
            Text(it, style = MaterialTheme.typography.bodyMedium, color = DarkLook.second, modifier = Modifier.padding(start = 12.dp))
        }
        Column(Modifier.focusGroup(), verticalArrangement = Arrangement.spacedBy(4.dp)) { actions() }
    }
}
