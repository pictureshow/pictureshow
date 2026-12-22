/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.desktop

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.pictureshow.core.playback.*

/** "In sync", or how far and which way: the buttons beside it say the direction. */
internal fun delayWords(ms: Int): String = if (SubtitleTiming.normalize(ms) == 0) "In sync" else "%s%.1f s".format(if (ms > 0) "+" else "−", kotlin.math.abs(ms) / 1000.0)

/** Audio beside subtitles, or above them in a narrow window. It stays open after a choice, so the viewer hears what they picked. */
@Composable
internal fun BoxScope.TracksSheet(open: Boolean, p: DesktopPlaybackState, c: DesktopController, opener: FocusRequester, wide: Dp, close: () -> Unit, download: () -> Unit) {
    val beside = wide / LocalDensity.current.fontScale >= 720.dp && p.audioTracks.isNotEmpty() && (p.subtitleTracks.isNotEmpty() || subtitleDownloadOffered(p))
    DesktopSheet(open, "Audio & subtitles", opener, close, width = if (beside) 680.dp else 420.dp, tag = "tracks-sheet") {
        val audio: @Composable ColumnScope.() -> Unit = {
            SheetHeading("Audio")
            desktopAudioChoices(p.audioTracks).forEach { (index, label) -> SheetChoice(label, index == p.audioIndex, "audio:$index") { if (index != p.audioIndex) c.selectAudio(index) } }
            val delay = p.extras.audioDelayMs
            if (!p.isLiveChannel) SheetStepper("Audio delay", delayWords(delay), "audio-delay", "Play the sound earlier", "Play the sound later",
                SubtitleTiming.canStep(delay, -1), SubtitleTiming.canStep(delay, 1), delay != 0, c::stepAudioDelay)
        }
        val subtitles: @Composable ColumnScope.() -> Unit = {
            SheetHeading("Subtitles")
            val labels = trackLabels(p.subtitleTracks)
            (listOf(-1 to "Off") + p.subtitleTracks.mapIndexed { i, track -> track.index to labels[i] }).forEach { (index, label) ->
                SheetChoice(label, index == p.subtitleIndex, "subtitles:$index", entry = p.audioTracks.isEmpty() && index == p.subtitleIndex) { if (index != p.subtitleIndex) c.selectSubtitle(index) }
            }
            SubtitleMenuFooter(p, c, download)
        }
        if (beside) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { Column(Modifier.weight(1f), content = audio); Column(Modifier.weight(1f), content = subtitles) }
        else { if (p.audioTracks.isNotEmpty()) audio(); subtitles() }
    }
}

/** PLAY-11 and SUB-DL under the subtitle choices: when the selected one shows, then finding another. */
@Composable
internal fun SubtitleMenuFooter(p: DesktopPlaybackState, c: DesktopController, onDownload: () -> Unit) {
    val delay = p.extras.subtitleDelayMs
    if (SubtitleTiming.section(p.subtitleIndex >= 0, desktopSubtitleBurnedIn(p.decision, p.subtitleIndex)) == SubtitleTiming.Section.Controls)
        SheetStepper("Subtitle delay", delayWords(delay), "subtitle", "Show subtitles earlier", "Show subtitles later",
            SubtitleTiming.canStep(delay, -1), SubtitleTiming.canStep(delay, 1), delay != 0, c::stepSubtitleDelay)
    if (subtitleDownloadOffered(p)) SheetRow("Find subtitles", tag = "subtitle-download", onClick = onDownload)
}

/** One list of names and what each is set to; the longer choices open as a page of the same sheet. */
@Composable
internal fun BoxScope.OptionsSheet(page: String?, p: DesktopPlaybackState, state: DesktopState, c: DesktopController, opener: FocusRequester,
    show: (String?) -> Unit, mini: (() -> Unit)?, openHelp: () -> Unit) {
    val movie = p.item.type == "Movie"
    val chapters = p.extras.chapters.takeUnless { p.isLiveChannel }.orEmpty()
    val chapter = desktopCurrentChapter(chapters, (p.positionSeconds * 1000).toLong())
    fun chapterName(i: Int) = chapters[i].name.trim().ifEmpty { "Chapter ${i + 1}" }
    val title = when (page) { "speed" -> "Speed"; "quality" -> "Quality"; "sleep" -> "Sleep timer"; "chapters" -> "Chapters"; "info" -> "Playback info"; else -> "Options" }
    DesktopSheet(page != null, title, opener, { show(null) }, width = if (page == "info") 480.dp else 380.dp, tag = "options-sheet", page = page, onBack = if (page == "options") null else ({ show("options") })) {
        when (page) {
            "speed" -> {
                PlaybackSpeeds.choices.forEachIndexed { i, speed -> SheetChoice(if (speed == 1f) "Normal" else PlaybackSpeeds.label(speed), speed == p.extras.speed, "speed:$i") { c.setSpeed(speed) } }
                p.extras.speedMessage?.let { SheetNote(it) }
            }
            "quality" -> PlaybackQualityPresentation.choices.forEachIndexed { i, rate ->
                SheetChoice(PlaybackQualityPresentation.choiceLabel(rate), rate == p.extras.qualityMbps, "quality:$i", note = if (rate == null) "As set in Settings" else null) { show("options"); if (rate != p.extras.qualityMbps) c.quality(rate) }
            }
            "sleep" -> SleepTimerChoice.entries.forEachIndexed { i, choice -> SheetChoice(sleepTimerLabel(choice, movie), choice == state.sleep.choice, "sleep:$i") { c.sleepAfter(choice); show("options") } }
            "chapters" -> chapters.forEachIndexed { i, item -> SheetChoice(chapterName(i), i == chapter, "chapters:$i", trailing = clock(item.startMs / 1000.0)) { show(null); c.seekChapter(i) } }
            "info" -> PlaybackInfo(playbackInfoSections(p, p.extras.qualityMbps ?: state.settings.bitrateMbps))
            else -> {
                if (!p.isLiveChannel) {
                    SheetRow("Speed", if (p.extras.speed == 1f) "Normal" else PlaybackSpeeds.label(p.extras.speed), "option-speed", entry = true) { show("speed") }
                    if (p.decision.localFile() == null) SheetRow("Quality", PlaybackQualityPresentation.choiceLabel(p.extras.qualityMbps), "option-quality") { show("quality") }
                    SheetRow("Sleep timer", sleepTimerLabel(state.sleep.choice, movie), "option-sleep") { show("sleep") }
                }
                if (p.zoom.offered) SheetRow("Zoom", if (p.zoom.zoomed) "Zoomed to picture" else "Whole frame", "picture-zoom", opens = false) { c.togglePictureZoom() }
                if (chapters.isNotEmpty()) SheetRow("Chapters", chapterName(chapter), "option-chapters") { show("chapters") }
                if (mini != null) SheetRow("Mini player", tag = "mini", opens = false) { show(null); mini() }
                SheetRow("Playback info", if (p.decision.method == PlayMethod.Transcode) "Converting" else null, "playback-info", entry = p.isLiveChannel) { show("info") }
                SheetRow("Keyboard shortcuts", tag = "option-shortcuts") { show(null); openHelp() }
            }
        }
    }
}

/** PLAY-26: what is playing and why, one group of facts after another. */
@Composable
internal fun PlaybackInfo(sections: List<PlaybackInfoSection>) = Column(Modifier.padding(horizontal = 12.dp, vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(18.dp)) {
    sections.forEach { section ->
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(section.title, Modifier.semantics { heading() }, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
            section.lines.forEach { Text(it, style = MaterialTheme.typography.bodyMedium) }
            section.fields.forEach { (label, value) ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    Text(label, Modifier.weight(.4f), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(value, Modifier.weight(.6f), style = MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings = "tnum"))
                }
            }
            section.note?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
    }
}
