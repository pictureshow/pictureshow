/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package app.pictureshow

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color as AndroidColor
import android.graphics.Paint
import android.graphics.Typeface
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.graphics.createBitmap
import androidx.media3.common.text.Cue
import androidx.media3.ui.SubtitleView
import app.pictureshow.core.playback.CapabilityOverride
import app.pictureshow.core.playback.PassthroughEncoding
import app.pictureshow.core.playback.PlaybackSettingsPresentation
import app.pictureshow.core.playback.PostCredits
import app.pictureshow.core.playback.SubtitleBurnIn
import app.pictureshow.core.playback.SubtitleStyle
import app.pictureshow.core.tr
import app.pictureshow.core.trn
import app.pictureshow.ui.TouchLook

/** A page inside a group. */
internal enum class SettingsPage {
    /** How subtitles look (SET-15), also opened from the player's subtitle menu. */
    SubtitleLook,

    /** SET-34: what to try when something won't play, kept off the pages people use every day. */
    Troubleshooting;

    val title: String
        get() = when (this) {
            SubtitleLook -> tr("Subtitle appearance")
            Troubleshooting -> tr("Playback troubleshooting")
        }
}

/** Settings opened over the video they change: the picture keeps its own light, or the change couldn't be judged. */
internal val LocalSettingsOverVideo = staticCompositionLocalOf { false }

@Composable
internal fun KeepVideoLight(window: android.view.Window?) {
    val overVideo = LocalSettingsOverVideo.current
    SideEffect { if (overVideo) window?.setDimAmount(0f) }
}

/** Opens a page inside a group, on phones and tablets; null where the page opens over its group instead. */
internal val LocalSettingsInnerPage = staticCompositionLocalOf<((SettingsPage) -> Unit)?> { null }

/** The rows of [page], as a page of their own. */
@Composable
internal fun TouchSettingsInnerPage(
    page: SettingsPage,
    local: PlaybackPreferences,
    onLocal: ((PlaybackPreferences) -> PlaybackPreferences) -> Unit
) {
    if (page == SettingsPage.Troubleshooting) return TroubleshootingRows(local, true, Modifier, onLocal)
    SubtitlePreview(local.appearance, true)
    SubtitleLookRows(local, true, Modifier, onLocal)
}

/** A page of settings over the one that opened it: a side panel on TV, a dialog over the player. */
@Composable
internal fun AdvancedPlaybackSettings(
    group: SettingsPage,
    local: PlaybackPreferences,
    touch: Boolean,
    onLocal: ((PlaybackPreferences) -> PlaybackPreferences) -> Unit,
    onClose: () -> Unit
) {
    val first = remember { FocusRequester() }
    val content: @Composable () -> Unit = {
        val firstRow = if (touch) Modifier else Modifier.focusRequester(first)
        if (group == SettingsPage.Troubleshooting) {
            TroubleshootingRows(local, touch, firstRow, onLocal)
        } else {
            SubtitleLookRows(local, touch, firstRow, onLocal)
        }
    }
    if (touch) {
        var picker by remember { mutableStateOf<TouchChoicePanel?>(null) }
        val groupScroll = rememberScrollState()
        val closePanel = { if (picker != null) picker = null else onClose() }
        val rows: @Composable () -> Unit = {
            CompositionLocalProvider(LocalTouchChoicePanel provides { picker = it }) { content() }
        }
        Dialog(onDismissRequest = closePanel, properties = DialogProperties(usePlatformDefaultWidth = false)) {
            KeepVideoLight((LocalView.current.parent as? DialogWindowProvider)?.window)
            // The covered Activity's window hint can lag live rotation. Measure the dialog's
            // own allocation so a portrait window cannot retain the two-pane landscape layout.
            BoxWithConstraints {
                val compact = maxHeight < 480.dp
                val besidePreview = compact && maxWidth >= 600.dp && group == SettingsPage.SubtitleLook && picker == null
                // Keep transparent window insets separate from the painted, width-capped dialog.
                Box(Modifier.padding(horizontal = 24.dp, vertical = if (compact) 16.dp else 24.dp)) {
                    androidx.compose.material3.Surface(
                        modifier = Modifier.widthIn(max = 600.dp).fillMaxWidth().testTag("settings:touch-panel")
                            .semantics { paneTitle = picker?.title ?: group.title },
                        shape = androidx.compose.foundation.shape.RoundedCornerShape(TouchLook.panelRadius),
                        color = androidx.compose.material3.MaterialTheme.colorScheme.surfaceContainerHigh
                    ) {
                        val panelModifier = Modifier.fillMaxWidth().heightIn(max = 640.dp)
                            .padding(horizontal = 24.dp, vertical = if (compact) 16.dp else 24.dp)
                        val currentPicker = picker
                        if (currentPicker != null) {
                            Column(panelModifier) {
                                TouchSettingsHeading(currentPicker.title)
                                Box(Modifier.weight(1f, fill = false)) {
                                    TouchChoiceOptions(currentPicker) { index ->
                                        currentPicker.onSelect(index)
                                        picker = null
                                    }
                                }
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                                    androidx.compose.material3.TextButton(onClick = {
                                        picker = null
                                    }, modifier = Modifier.heightIn(min = 48.dp)) {
                                        androidx.compose.material3.Text(tr("Cancel"))
                                    }
                                }
                            }
                        } else if (besidePreview) {
                            Row(
                                panelModifier,
                                horizontalArrangement = Arrangement.spacedBy(24.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Box(Modifier.width(240.dp)) { SubtitlePreview(local.appearance, touch, compact) }
                                Column(Modifier.weight(1f)) {
                                    TouchSettingsHeading(group.title)
                                    TouchSettingsList(onClose, groupScroll, rows)
                                }
                            }
                        } else {
                            Column(panelModifier) {
                                TouchSettingsHeading(group.title)
                                if (group == SettingsPage.SubtitleLook) SubtitlePreview(local.appearance, touch, compact)
                                TouchSettingsList(onClose, groupScroll, rows)
                            }
                        }
                    }
                }
            }
        }
    } else {
        TvSettingsPanel(
            title = group.title,
            onClose = onClose,
            firstFocus = first,
            preview = if (group == SettingsPage.SubtitleLook) ({ SubtitlePreview(local.appearance, touch) }) else null
        ) { CompositionLocalProvider(LocalTvChoiceStepping provides true) { content() } }
    }
}

@Composable
private fun TouchSettingsHeading(title: String) {
    androidx.compose.material3.Text(
        title,
        modifier = Modifier.semantics { heading() }.padding(bottom = 12.dp),
        style = androidx.compose.material3.MaterialTheme.typography.headlineSmall
    )
}

/** Keep the native scroll semantics and dividers, with a visible cue even when a row boundary fits exactly. */
@Composable
private fun ColumnScope.TouchSettingsList(onClose: () -> Unit, scroll: ScrollState, content: @Composable () -> Unit) {
    val scrolled by remember { derivedStateOf { scroll.value > 0 } }
    val surface = androidx.compose.material3.MaterialTheme.colorScheme.surfaceContainerHigh
    val indicator = androidx.compose.material3.MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f)
    if (scrolled) androidx.compose.material3.HorizontalDivider()
    Box(
        Modifier.weight(1f, fill = false).clipToBounds().drawWithContent {
            drawContent()
            if (scroll.canScrollBackward) {
                val height = 16.dp.toPx().coerceAtMost(size.height)
                drawRect(Brush.verticalGradient(listOf(surface, Color.Transparent), endY = height), size = size.copy(height = height))
            }
            if (scroll.canScrollForward) {
                val height = 24.dp.toPx().coerceAtMost(size.height)
                drawRect(
                    Brush.verticalGradient(listOf(Color.Transparent, surface), startY = size.height - height, endY = size.height),
                    topLeft = androidx.compose.ui.geometry.Offset(0f, size.height - height),
                    size = size.copy(height = height)
                )
            }
            if (scroll.maxValue > 0) {
                val total = size.height + scroll.maxValue
                val thumb = (size.height * size.height / total).coerceAtLeast(24.dp.toPx()).coerceAtMost(size.height)
                val top = (size.height - thumb) * scroll.value / scroll.maxValue
                drawRoundRect(
                    indicator,
                    topLeft = androidx.compose.ui.geometry.Offset(size.width - 2.dp.toPx(), top),
                    size = androidx.compose.ui.geometry.Size(2.dp.toPx(), thumb),
                    cornerRadius = androidx.compose.ui.geometry.CornerRadius(1.dp.toPx())
                )
            }
        }
    ) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(scroll).testTag("settings:touch-list"),
            verticalArrangement = Arrangement.spacedBy(0.dp)
        ) { content() }
    }
    if (scroll.canScrollForward) androidx.compose.material3.HorizontalDivider()
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
        androidx.compose.material3.TextButton(onClick = onClose, modifier = Modifier.heightIn(min = 48.dp)) {
            androidx.compose.material3.Text(tr("Done"))
        }
    }
}

@Composable
private fun SubtitleLookRows(
    local: PlaybackPreferences,
    touch: Boolean,
    modifier: Modifier,
    onLocal: ((PlaybackPreferences) -> PlaybackPreferences) -> Unit
) {
    val style = local.subtitleStyle
    SettingsChoice(
        tr("Font size"),
        local.subtitleSize,
        SubtitleSize.entries,
        touch,
        { subtitleSizeLabel(it) },
        "settings:Font size",
        modifier = modifier
    ) { value ->
        onLocal { it.copy(subtitleSize = value) }
    }
    SettingsChoice(tr("Text color"), style.foreground, SubtitleStyle.COLORS, touch, ::subtitleValueLabel, "settings:Text color") { value ->
        onLocal { it.copy(subtitleStyle = it.subtitleStyle.copy(foreground = value)) }
    }
    SettingsChoice(
        tr("Text opacity"),
        style.textOpacity,
        listOf(100, 80, 60, 40, 20, 0),
        touch,
        ::percentLabel,
        "settings:Text opacity"
    ) { value ->
        onLocal { it.copy(subtitleStyle = it.subtitleStyle.copy(textOpacity = value)) }
    }
    SettingsChoice(tr("Edge"), style.edge, SubtitleStyle.EDGES, touch, ::subtitleValueLabel, "settings:Edge") { value ->
        onLocal { it.copy(subtitleStyle = it.subtitleStyle.copy(edge = value)) }
    }
    SettingsChoice(
        tr("Edge color"),
        style.edgeColor,
        SubtitleStyle.COLORS.drop(1),
        touch,
        ::subtitleValueLabel,
        "settings:Edge color"
    ) { value ->
        onLocal { it.copy(subtitleStyle = it.subtitleStyle.copy(edgeColor = value)) }
    }
    SettingsChoice(
        tr("Background"),
        local.subtitleBackground,
        SubtitleBackground.entries,
        touch,
        { subtitleBackgroundLabel(it) },
        "settings:Background"
    ) { value ->
        onLocal { it.copy(subtitleBackground = value) }
    }
    SettingsChoice(
        tr("Background color"),
        style.backgroundColor,
        SubtitleStyle.COLORS.drop(1),
        touch,
        ::subtitleValueLabel,
        "settings:Background color"
    ) { value ->
        onLocal { it.copy(subtitleStyle = it.subtitleStyle.copy(backgroundColor = value)) }
    }
    SettingsChoice(
        tr("Background opacity"),
        style.backgroundOpacity,
        listOf(80, 100, 60, 40, 20, 0),
        touch,
        ::percentLabel,
        "settings:Background opacity"
    ) { value ->
        onLocal { it.copy(subtitleStyle = it.subtitleStyle.copy(backgroundOpacity = value)) }
    }
    SettingsChoice(
        tr("Position"),
        style.position,
        SubtitleStyle.POSITIONS,
        touch,
        ::subtitleValueLabel,
        "settings:Position",
        supporting = tr("Image subtitles keep their position from the file.")
    ) { value ->
        onLocal { it.copy(subtitleStyle = it.subtitleStyle.copy(position = value)) }
    }
    SettingsToggle(tr("Bold"), style.bold, touch, "settings:Bold") {
        onLocal { it.copy(subtitleStyle = it.subtitleStyle.copy(bold = !it.subtitleStyle.bold)) }
    }
    SettingsToggle(tr("Italic"), style.italic, touch, "settings:Italic") {
        onLocal { it.copy(subtitleStyle = it.subtitleStyle.copy(italic = !it.subtitleStyle.italic)) }
    }
    SettingsChoice(
        tr("Image subtitle opacity"),
        style.imageOpacity,
        listOf(100, 80, 60, 40, 20, 0),
        touch,
        ::percentLabel,
        "settings:Image subtitle opacity"
    ) { value ->
        onLocal { it.copy(subtitleStyle = it.subtitleStyle.copy(imageOpacity = value)) }
    }
    SettingsToggle(
        tr("Use my style for styled subtitles"),
        style.overrideEmbedded,
        touch,
        "settings:Use my style for styled subtitles",
        supporting = tr(
            "Replaces fonts and colors in styled (ASS/SSA) subtitles. Subtitles burned into the video " +
                "cannot use these changes."
        )
    ) {
        onLocal { it.copy(subtitleStyle = it.subtitleStyle.copy(overrideEmbedded = !it.subtitleStyle.overrideEmbedded)) }
    }
}

private fun percentLabel(value: Int) = tr("{n}%", "n" to value)

/** What the row says is chosen now: two things, each whole, so no language has to bend one word to fit another. */
internal fun subtitleLookSummary(local: PlaybackPreferences): String {
    val size = when (local.subtitleSize) {
        SubtitleSize.System -> tr("Default size")
        SubtitleSize.Small -> tr("Small size")
        SubtitleSize.Normal -> tr("Normal size")
        SubtitleSize.Large -> tr("Large size")
        SubtitleSize.ExtraLarge -> tr("Extra large size")
    }
    val background = when (local.subtitleBackground) {
        SubtitleBackground.System -> tr("default background")
        SubtitleBackground.None -> tr("none background")
        SubtitleBackground.Shadow -> tr("shadow background")
        SubtitleBackground.Box -> tr("box background")
    }
    return "$size, $background"
}

internal fun bitrateLabel(value: Int?) = value?.let { tr("{n} Mbps", "n" to it) } ?: tr("Auto")
internal fun bitrateOptionSupporting(value: Int?): String? = if (value ==
    null
) {
    tr("Up to 200 Mbps")
} else {
    null
}
internal fun subtitleSizeLabel(value: SubtitleSize) = PlaybackSettingsPresentation.subtitleSizeLabel(value)
internal fun subtitleBackgroundLabel(value: SubtitleBackground) = PlaybackSettingsPresentation.subtitleBackgroundLabel(value)
internal fun subtitleValueLabel(value: String) = PlaybackSettingsPresentation.subtitleValueLabel(value)
internal fun postCreditsLabel(value: PostCredits) = PlaybackSettingsPresentation.postCreditsLabel(value)
internal fun audioChannelLabel(value: Int?) = PlaybackSettingsPresentation.audioChannelLabel(value)
internal fun passthroughLabel(value: PassthroughEncoding) = PlaybackSettingsPresentation.passthroughLabel(value)
internal fun capabilityLabel(value: CapabilityOverride) = PlaybackSettingsPresentation.capabilityLabel(value)
internal fun capabilityConsequence(value: CapabilityOverride, hdr: Boolean) = PlaybackSettingsPresentation.capabilityConsequence(value, hdr)
internal fun burnLabel(value: SubtitleBurnIn) = when (value) {
    SubtitleBurnIn.Always -> tr("Always")
    SubtitleBurnIn.ImageOnly -> tr("Only image formats")
    else -> tr("Automatic")
}
internal fun burnConsequence(value: SubtitleBurnIn) = PlaybackSettingsPresentation.burnConsequence(value)

@Composable
internal fun SubtitlePreview(appearance: SubtitleAppearance, touch: Boolean = false, compact: Boolean = touch && isShortTouchWindow()) {
    val context = LocalContext.current
    val image = remember { imageSubtitleSample() }
    val previewHeight = if (touch && compact) 64.dp else 108.dp
    val cues = remember(appearance) {
        appearance.cues(
            listOf(
                Cue.Builder().setText(tr("Text subtitle")).setPosition(0.25f).setPositionAnchor(Cue.ANCHOR_TYPE_MIDDLE)
                    .setLine(0.5f, Cue.LINE_TYPE_FRACTION).setLineAnchor(Cue.ANCHOR_TYPE_MIDDLE).setSize(0.45f).build(),
                Cue.Builder().setBitmap(image).setPosition(0.75f).setPositionAnchor(Cue.ANCHOR_TYPE_MIDDLE)
                    .setLine(0.5f, Cue.LINE_TYPE_FRACTION).setLineAnchor(Cue.ANCHOR_TYPE_MIDDLE).setSize(0.45f).build()
            )
        )
    }
    Column {
        AndroidView(
            factory = {
                SubtitleView(it).apply {
                    isFocusable = false
                    contentDescription =
                        tr("Live subtitle preview: Text subtitle; image subtitle sample")
                }
            },
            modifier = Modifier.fillMaxWidth().height(previewHeight).testTag("settings:subtitle-preview")
                // look: bright and dark, to try the letters on
                .background(Brush.horizontalGradient(listOf(Color(0xFF152438), Color(0xFFE6D8AD), Color(0xFF152438), Color(0xFFE6D8AD)))),
            update = {
                // Normalize the sample height through the real caption resolver, preserving
                // the viewer's system caption scale when Font size is Default.
                appearance.applyTo(
                    it,
                    context,
                    heightScale = (14f / previewHeight.value) / SubtitleView.DEFAULT_TEXT_SIZE_FRACTION
                )
                it.setCues(cues)
            }
        )
        Row(Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 8.dp)) {
            listOf("Text" to tr("Text"), "Image" to tr("Image")).forEach { (kind, label) ->
                Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                    val modifier = Modifier.testTag("settings:subtitle-label:$kind")
                    if (touch) {
                        androidx.compose.material3.Text(
                            label,
                            modifier = modifier,
                            style = androidx.compose.material3.MaterialTheme.typography.labelSmall,
                            color = androidx.compose.material3.MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    } else {
                        androidx.tv.material3.Text(
                            label,
                            modifier = modifier,
                            style = androidx.tv.material3.MaterialTheme.typography.labelSmall,
                            color = androidx.tv.material3.MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
    }
}

/** A readable PGS-like image sample, never decoder data. Transparent pixels preserve the scene behind it. */
internal fun imageSubtitleSample(): Bitmap = createBitmap(480, 80, Bitmap.Config.ARGB_8888).also { image ->
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        textSize = 48f
        textAlign = Paint.Align.CENTER
        strokeJoin = Paint.Join.ROUND
    }
    val canvas = Canvas(image)
    val sample = tr("Image subtitle")
    // Longer in other languages: the words get smaller rather than run off the picture.
    val room = image.width - 24f
    val width = paint.measureText(sample)
    if (width > room) paint.textSize *= room / width
    paint.style = Paint.Style.STROKE
    paint.strokeWidth = 8f
    paint.color = AndroidColor.BLACK
    canvas.drawText(sample, 240f, 56f, paint)
    paint.style = Paint.Style.FILL
    paint.color = AndroidColor.WHITE
    canvas.drawText(sample, 240f, 56f, paint)
}

internal fun stillWatchingLabel(value: app.pictureshow.core.playback.StillWatching): String = if (value ==
    app.pictureshow.core.playback.StillWatching.Off
) {
    tr("Never")
} else {
    trn(value.episodes, "After {n} episode", "After {n} episodes")
}

/** The time half of the still-watching limit, in the row's supporting text so the value stays short enough to read. */
internal fun stillWatchingSupporting(value: app.pictureshow.core.playback.StillWatching): String {
    if (value == app.pictureshow.core.playback.StillWatching.Off) return tr("Episodes keep playing until you stop them.")
    val hours = value.minutes / 60
    return if (value.minutes % 60 == 30) {
        tr("Also asks after {n}½ hours without a button press, before the next episode starts.", "n" to hours)
    } else {
        trn(
            hours,
            "Also asks after {n} hour without a button press, before the next episode starts.",
            "Also asks after {n} hours without a button press, before the next episode starts."
        )
    }
}
