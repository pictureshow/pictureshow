/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package app.pictureshow

import android.view.KeyEvent
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.common.Tracks
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import app.pictureshow.core.playback.MediaStreamType
import app.pictureshow.core.playback.PlayDecision
import app.pictureshow.core.playback.PlaybackEngine
import app.pictureshow.core.playback.PlaybackEngineChoice
import app.pictureshow.core.playback.PlaybackInformation
import app.pictureshow.core.playback.PlaybackSpeeds
import app.pictureshow.core.tr
import kotlinx.coroutines.launch

@Composable
internal fun SpeedChoices(state: PlaybackSpeedState, transcode: Boolean, onSelect: (Float) -> Unit) {
    val available = availablePlaybackSpeeds(state)
    TrackChoices(
        available.map { (it * 100).toInt() to PlaybackSpeeds.label(it) },
        (state.speed * 100).toInt(),
        { onSelect(it / 100f) },
        title = tr("Playback speed"),
        touchEnabled = true,
        // TV TalkBack moves only between D-pad stops. With encoded audio 1× is the panel's only stop,
        // so its limitation must be part of that stop rather than footer text the reader never reaches.
        rowDescription = { index, label ->
            state.message?.takeIf { index == (state.speed * 100).toInt() }?.let { "$label. $it" }
        },
        footer = if (state.message != null || transcode) {
            {
                state.message?.let { Text(it) }
                if (transcode) Text(PlaybackSpeeds.TRANSCODE)
            }
        } else {
            null
        },
        pinnedFooter = state.message != null || transcode
    )
}

@Composable
internal fun PlaybackInformationContent(
    decision: PlayDecision?,
    audioIndex: Int,
    subtitleIndex: Int,
    qualityMbps: Int?,
    player: Player?,
    tuning: app.pictureshow.core.playback.PlaybackTuning = app.pictureshow.core.playback.PlaybackTuning(),
    activeBitrate: Int? = null,
    adaptiveNotice: String? = null,
    receiverAudio: Boolean = false,
    state: PlaybackState = PlaybackState(),
    /** PLAY-60: this title's engine and the switch, or null where mpv can't play this viewing. */
    engineChoice: PlaybackEngineChoice? = null,
    onEngine: (PlaybackEngineChoice) -> Unit = {},
    @Suppress("UNUSED_PARAMETER")
    onClose: () -> Unit = {}
) {
    val scroll = rememberScrollState()
    val scope = rememberCoroutineScope()
    val initialFocus = remember { FocusRequester() }
    val sheetColor = tvSheetColor()
    val hasEngineSwitch = decision != null && engineChoice != null

    Column(
        Modifier
            .tvSheetSurface(TV_INFO_SHEET_WIDTH)
            .padding(horizontal = 20.dp, vertical = 28.dp)
            .focusGroup()
            .onPreviewKeyEvent { event ->
                val key = event.nativeKeyEvent
                if (key.keyCode in listOf(KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_DPAD_UP)) {
                    if (key.action == KeyEvent.ACTION_DOWN) {
                        scope.launch {
                            scroll.scrollBy(if (key.keyCode == KeyEvent.KEYCODE_DPAD_DOWN) 180f else -180f)
                        }
                    }
                    true
                } else {
                    false
                }
            }
            .then(if (!hasEngineSwitch) Modifier.focusRequester(initialFocus).focusable() else Modifier),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(
            tr("Playback info"),
            style = MaterialTheme.typography.titleLarge,
            color = MaterialTheme.colorScheme.onSurface,
            // The window/pane already names Playback info; keep the visual title consistent with other sheets.
            modifier = Modifier.padding(start = 12.dp, bottom = 4.dp).clearAndSetSemantics { hideFromAccessibility() }
        )
        if (decision != null && engineChoice != null) {
            val next = if (engineChoice == PlaybackEngineChoice.Mpv) {
                PlaybackEngineChoice.Automatic
            } else {
                PlaybackEngineChoice.Mpv
            }
            val switch = { onEngine(next) }
            TvSheetLinkRow(
                label = engineSwitchLabel(toMpv = next == PlaybackEngineChoice.Mpv),
                onClick = switch,
                modifier = Modifier
                    .focusRequester(initialFocus)
                    .testTag("playback:engine-switch")
                    .playerTouchClick(switch),
                chevron = false
            )
        }
        Column(
            Modifier
                .weight(1f, fill = false)
                .fillMaxWidth()
                .drawWithContent {
                    drawContent()
                    val fade = 24.dp.toPx().coerceAtMost(size.height / 2)
                    if (scroll.canScrollBackward) {
                        drawRect(
                            Brush.verticalGradient(listOf(sheetColor, Color.Transparent), endY = fade),
                            size = Size(size.width, fade)
                        )
                    }
                    if (scroll.canScrollForward) {
                        drawRect(
                            Brush.verticalGradient(listOf(Color.Transparent, sheetColor), startY = size.height - fade, endY = size.height),
                            topLeft = Offset(0f, size.height - fade),
                            size = Size(size.width, fade)
                        )
                    }
                }
                .verticalScroll(scroll)
                .padding(horizontal = 12.dp, vertical = 4.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            if (decision == null) {
                Text(
                    tr("Waiting for playback information…"),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else {
                val mpv = decision.engine == PlaybackEngine.Mpv
                val lead = playbackInformationLead(
                    decision,
                    state.copy(subtitleIndex = subtitleIndex),
                    CONVERSION_NOTICE_DEVICE,
                    tuning,
                    activeBitrate ?: 0
                )
                Text(
                    lead.title,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    fontWeight = FontWeight.SemiBold
                )
                lead.lines.forEach {
                    Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface)
                }
                InformationLine(
                    if (mpv) tr("Player engine: MPV") else tr("Player engine: Built-in (Media3)"),
                    modifier = Modifier.testTag("playback:engine")
                )
                if (mpv) {
                    Text(
                        tr(
                            "Not with MPV: subtitle styles from your device's caption settings, image subtitle opacity, " +
                                "and lowering quality automatically when the network slows."
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                val tracks = rememberReceivedTracks(player)
                val sections = playbackInformationSections(
                    decision, audioIndex, subtitleIndex, qualityMbps, tracks, tuning, activeBitrate, adaptiveNotice, receiverAudio,
                    CONVERSION_NOTICE_DEVICE
                )
                sections.forEach { section ->
                    InformationSection(section.title) {
                        section.lines.forEach { line ->
                            if (section.reasons) {
                                Text(
                                    line,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                            } else {
                                InformationLine(line)
                            }
                        }
                    }
                }
                Text(
                    PLAYBACK_INFORMATION_NOTE,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 8.dp).testTag("playback:metadata-note")
                )
            }
        }
    }
    LaunchedEffect(hasEngineSwitch) {
        withFrameNanos { }
        initialFocus.requestFocus()
    }
}

@Composable
private fun InformationLine(line: String, modifier: Modifier = Modifier) {
    // Chinese writes the colon its own way, with no space.
    val label = LINE_LABEL.find(line)?.value
    val labelColor = MaterialTheme.colorScheme.onSurfaceVariant
    val valueColor = MaterialTheme.colorScheme.onSurface
    if (label != null) {
        Text(
            buildAnnotatedString {
                withStyle(SpanStyle(color = labelColor)) {
                    append(label)
                }
                withStyle(SpanStyle(color = valueColor, fontWeight = FontWeight.Medium)) {
                    append(line.substring(label.length))
                }
            },
            style = MaterialTheme.typography.bodyMedium,
            modifier = modifier
        )
    } else {
        Text(line, style = MaterialTheme.typography.bodyMedium, color = valueColor, modifier = modifier)
    }
}

/** What a line is about, up to its colon. */
private val LINE_LABEL = Regex("^.+?(?:: |：)")

internal val PLAYBACK_INFORMATION_NOTE: String
    get() = tr(
        "Server metadata may describe the converted stream. Received formats are read from the player; missing values are not estimated."
    )

internal val PLAYBACK_INFORMATION_FILE: String
    // For translators: a heading over the facts of the video file as the server has it.
    get() = tr("The file")

internal val PLAYBACK_SPEED_NOTE get() = tr("Pitch is preserved. Resets to 1× next time.")

internal fun engineSwitchLabel(toMpv: Boolean): String =
    if (toMpv) tr("Having trouble? Try the other player") else tr("Go back to the usual player")

/** What both modes offer in the speed panel: encoded audio can't change rate, so only what it allows is listed. */
internal fun availablePlaybackSpeeds(state: PlaybackSpeedState): List<Float> =
    PlaybackSpeeds.choices.filter { PlaybackSpeeds.allowed(it, state.encodedAudio) }

internal data class PlaybackInformationSection(val title: String, val lines: List<String>, val reasons: Boolean = false)

/** What Playback info opens with: what is happening, in a few words, and why. */
internal class PlaybackInformationLead(val title: String, val lines: List<String>)

internal fun playbackInformationLead(
    decision: PlayDecision,
    state: PlaybackState,
    device: String,
    tuning: app.pictureshow.core.playback.PlaybackTuning,
    maxBitrate: Int
): PlaybackInformationLead {
    val explanation = PlaybackInformation.explanation(decision, state.subtitleIndex, device, (maxBitrate / 1_000_000).takeIf { it > 0 })
    val converting = decision.method == app.pictureshow.core.playback.PlayMethod.Transcode
    return when {
        converting && (state.converted != null || explanation.kind != "remux") -> PlaybackInformationLead(
            tr("The server is converting this"),
            listOf(conversionReason(decision, state, device, tuning, maxBitrate)) +
                explanation.remedies.takeIf { state.converted == null }.orEmpty()
        )
        explanation.kind == "direct" -> PlaybackInformationLead(tr("Playing the original file"), emptyList())
        else -> PlaybackInformationLead(tr("Playing at original quality"), listOf(explanation.summary))
    }
}

/** The server's codes that core words as a cap on quality wherever one is set. */
private val CAP_REASONS = listOf("containerbitrateexceedslimit", "videobitratenotsupported")

/** PLAY-26's content after its lead: the file, what this device plays, then the server's reasons in its own terms. */
internal fun playbackInformationSections(
    decision: PlayDecision,
    audioIndex: Int,
    subtitleIndex: Int,
    qualityMbps: Int?,
    tracks: Tracks,
    tuning: app.pictureshow.core.playback.PlaybackTuning = app.pictureshow.core.playback.PlaybackTuning(),
    activeBitrate: Int? = null,
    adaptiveNotice: String? = null,
    receiverAudio: Boolean = false,
    // Not shown: see forDevice.
    device: String = "this device"
): List<PlaybackInformationSection> = buildList {
    val source = decision.mediaSource
    adaptiveNotice?.let { add(PlaybackInformationSection(tr("Quality"), listOf(it))) }
    val receivedGroup = tracks.groups.firstOrNull { it.type == C.TRACK_TYPE_VIDEO && it.isSelected }
    val received = receivedGroup?.let { group ->
        (0 until group.length).firstOrNull { group.isTrackSelected(it) }?.let(group::getTrackFormat)
    }
    val receivedCodec = when (received?.sampleMimeType) {
        "video/avc" -> "h264"
        "video/hevc" -> "hevc"
        "video/av01" -> "av1"
        "video/x-vnd.on2.vp9" -> "vp9"
        "video/x-vnd.on2.vp8" -> "vp8"
        "video/mpeg2" -> "mpeg2"
        "video/mp4v-es" -> "mpeg4"
        "video/wvc1" -> "vc1"
        else -> received?.sampleMimeType?.substringAfter('/')
    }
    val observations = PlaybackInformation.observations(
        decision,
        PlaybackInformation.ReceivedVideo(received?.width, received?.height, receivedCodec),
        device = device,
        receiverAudio = receiverAudio
    )
    val converting = decision.method == app.pictureshow.core.playback.PlayMethod.Transcode
    val video = source.mediaStreams.firstOrNull { it.type == MediaStreamType.Video }
    val audio = source.mediaStreams.firstOrNull { it.type == MediaStreamType.Audio && it.index == audioIndex }
    add(
        PlaybackInformationSection(
            PLAYBACK_INFORMATION_FILE,
            buildList {
                add(tr("Container: {value}", "value" to PlaybackInformation.codec(source.container)))
                add(tr("Total bitrate: {value}", "value" to PlaybackInformation.bitrate(source.bitrate)))
                add(tr("Video: {value}", "value" to PlaybackInformation.codec(video?.codec)))
                add(tr("Resolution: {value}", "value" to PlaybackInformation.resolution(video?.width, video?.height)))
                add(tr("Video bitrate: {value}", "value" to PlaybackInformation.bitrate(video?.bitRate)))
                add(if (audioIndex < 0) tr("Audio: Off") else tr("Audio: {value}", "value" to PlaybackInformation.codec(audio?.codec)))
                if (audioIndex >= 0) add(tr("Audio bitrate: {value}", "value" to PlaybackInformation.bitrate(audio?.bitRate)))
                add(tr("Subtitles: {value}", "value" to PlaybackInformation.subtitle(source, subtitleIndex)))
            }
        )
    )
    add(
        PlaybackInformationSection(
            // For translators: a heading over the picture and sound as they arrive here, after any conversion.
            forDevice(
                device,
                tr("What this TV plays"),
                tr("What this phone plays"),
                tr("What this tablet plays"),
                tr("What this device plays")
            ),
            buildList {
                if (!converting) addAll(observations)
                listOf(C.TRACK_TYPE_VIDEO, C.TRACK_TYPE_AUDIO).forEach { type ->
                    val group = tracks.groups.firstOrNull { it.type == type && it.isSelected }
                    val format = group?.let { selected ->
                        (0 until selected.length).firstOrNull { selected.isTrackSelected(it) }?.let(selected::getTrackFormat)
                    }
                    val codec = when (format?.sampleMimeType) {
                        "video/avc" -> "H264"
                        "video/hevc" -> "HEVC"
                        "video/av01" -> "AV1"
                        "audio/mp4a-latm" -> "AAC"
                        else -> format?.codecs ?: format?.sampleMimeType?.substringAfter('/')
                    }
                    val rate = format?.averageBitrate?.takeIf { it > 0 } ?: format?.peakBitrate
                    if (type == C.TRACK_TYPE_VIDEO) {
                        add(tr("Video: {value}", "value" to PlaybackInformation.codec(codec)))
                        add(tr("Resolution: {value}", "value" to PlaybackInformation.resolution(format?.width, format?.height)))
                        add(tr("Video bitrate: {value}", "value" to PlaybackInformation.bitrate(rate)))
                    } else {
                        add(tr("Audio: {value}", "value" to PlaybackInformation.codec(codec)))
                        add(tr("Audio bitrate: {value}", "value" to PlaybackInformation.bitrate(rate)))
                    }
                }
            }
        )
    )
    if (converting) {
        // The notice above already says that quality is capped.
        val capped = adaptiveNotice != null && ((activeBitrate ?: 0) > 0 || (qualityMbps ?: 0) > 0)
        val told = if (capped) CAP_REASONS.map { PlaybackInformation.reason(it, qualityMbps, tuning, activeBitrate) } else emptyList()
        val why = PlaybackInformation.reasons(decision, qualityMbps, tuning, activeBitrate, audioIndex) - told.toSet()
        add(PlaybackInformationSection(tr("The server's reasons"), why + observations, reasons = true))
    }
}

/** The player's current tracks, following its changes. */
@Composable
internal fun rememberReceivedTracks(player: Player?): Tracks {
    var tracks by remember(player) { mutableStateOf(player?.currentTracks ?: Tracks.EMPTY) }
    DisposableEffect(player) {
        val listener = object : Player.Listener {
            override fun onTracksChanged(value: Tracks) {
                tracks = value
            }
        }
        player?.addListener(listener)
        onDispose { player?.removeListener(listener) }
    }
    return tracks
}

@Composable
private fun InformationSection(title: String, content: @Composable () -> Unit) {
    Column(Modifier.padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Text(
            title,
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(bottom = 2.dp).semantics { heading() }
        )
        content()
    }
}
