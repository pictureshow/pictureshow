/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.desktop

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.pictureshow.core.playback.*
import app.pictureshow.core.tr

/** "In sync", or how far and which way: the buttons beside it say the direction. */
internal fun delayWords(ms: Int): String = if (SubtitleTiming.normalize(ms) == 0) "In sync" else "%s%.1f s".format(if (ms > 0) "+" else "−", kotlin.math.abs(ms) / 1000.0)

/** Audio beside subtitles, or above them in a narrow window. It stays open after a choice, so the viewer hears what they picked. */
@Composable
internal fun BoxScope.TracksSheet(open: Boolean, p: DesktopPlaybackState, c: DesktopController, opener: FocusRequester, wide: Dp, close: () -> Unit, download: () -> Unit) {
    val beside = wide / LocalDensity.current.fontScale >= 720.dp && p.audioTracks.isNotEmpty() && (p.subtitleTracks.isNotEmpty() || subtitleDownloadOffered(p))
    val order = rememberTrackOrder(c)
    // The look is a page of this sheet, narrow and to the side, so the film's own subtitles show each change.
    var look by remember(open) { mutableStateOf<String?>(null) }
    if (look != null) { SubtitleLookSheet(open, look.orEmpty(), { look = it }, c, opener, close); return }
    DesktopSheet(open, "Audio & subtitles", opener, close, width = if (beside) 680.dp else 420.dp, tag = "tracks-sheet") {
        val audio: @Composable ColumnScope.() -> Unit = {
            SheetHeading("Audio")
            desktopAudioChoices(order.audio(p.audioTracks)).forEach { (index, label) -> SheetChoice(label, index == p.audioIndex, "audio:$index") { c.selectAudio(index) } }
            val delay = p.extras.audioDelayMs
            if (!p.isLiveChannel) SheetStepper("Audio delay", delayWords(delay), "audio-delay", "Play the sound earlier", "Play the sound later",
                SubtitleTiming.canStep(delay, -1), SubtitleTiming.canStep(delay, 1), delay != 0, c::stepAudioDelay)
        }
        val subtitles: @Composable ColumnScope.() -> Unit = {
            SheetHeading("Subtitles")
            val tracks = order.subtitles(p.subtitleTracks)
            val labels = trackLabels(tracks)
            (listOf(-1 to "Off") + tracks.mapIndexed { i, track -> track.index to labels[i] }).forEach { (index, label) ->
                SheetChoice(label, index == p.subtitleIndex && p.ownSubtitles == null, "subtitles:$index", entry = p.audioTracks.isEmpty() && index == p.subtitleIndex) { c.selectSubtitle(index) }
            }
            p.ownSubtitles?.let { name -> SheetChoice(name, true, "subtitles:own") {} }
            SubtitleMenuFooter(p, c, { look = "look" }, download)
        }
        if (beside) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { Column(Modifier.weight(1f), content = audio); Column(Modifier.weight(1f), content = subtitles) }
        else { if (p.audioTracks.isNotEmpty()) audio(); subtitles() }
    }
}

/** PLAY-11 and SUB-DL under the subtitle choices: when the selected one shows, then finding another. */
@Composable
internal fun SubtitleMenuFooter(p: DesktopPlaybackState, c: DesktopController, onLook: () -> Unit = {}, onDownload: () -> Unit) {
    val delay = p.extras.subtitleDelayMs
    if (SubtitleTiming.section(p.subtitleIndex >= 0, desktopSubtitleBurnedIn(p.decision, p.subtitleIndex)) == SubtitleTiming.Section.Controls)
        SheetStepper("Subtitle delay", delayWords(delay), "subtitle", "Show subtitles earlier", "Show subtitles later",
            SubtitleTiming.canStep(delay, -1), SubtitleTiming.canStep(delay, 1), delay != 0, c::stepSubtitleDelay)
    if (!desktopSubtitleBurnedIn(p.decision, p.subtitleIndex)) SheetRow("Subtitle appearance", tag = "subtitle-look", onClick = onLook)
    if (subtitleDownloadOffered(p)) SheetRow("Find subtitles", tag = "subtitle-download", onClick = onDownload)
}

/** SET-03/04/15 beside the film: what each part is set to, and its choices one page further. */
@Composable
private fun BoxScope.SubtitleLookSheet(open: Boolean, page: String, show: (String?) -> Unit, c: DesktopController, opener: FocusRequester, close: () -> Unit) {
    val state by c.state.collectAsState()
    val (choices, switches) = desktopSubtitleLook(state.settings.playback)
    val one = choices.firstOrNull { it.tag == page }
    var from by remember { mutableStateOf<String?>(null) }
    DesktopSheet(open, one?.title ?: "Subtitle appearance", opener, close, width = 380.dp, tag = "subtitle-look-sheet", page = page, onBack = { if (one != null) { from = one.tag; show("look") } else show(null) }) {
        if (one != null) one.options.forEachIndexed { i, (label, selected) -> SheetChoice(label, selected, "${one.tag}:$i") { c.tunePlaying { prefs -> desktopSubtitleLook(prefs).first.firstOrNull { it.tag == one.tag }?.choose?.invoke(i) ?: prefs } } }
        else {
            choices.forEachIndexed { i, look -> SheetRow(look.title, look.value, look.tag, entry = if (from == null) i == 0 else look.tag == from) { show(look.tag) } }
            switches.forEach { look -> SheetSwitch(look.title, look.on, look.tag, note = look.caption.takeIf { look.tag == "subtitle-override" }) { on -> c.tunePlaying { prefs -> desktopSubtitleLook(prefs).second.first { it.tag == look.tag }.change(on) } } }
            SheetNote("Image subtitles keep the look they have in the file.")
        }
    }
}

/** One list of names and what each is set to; the longer choices open as a page of the same sheet. */
@Composable
internal fun BoxScope.OptionsSheet(page: String?, p: DesktopPlaybackState, state: DesktopState, c: DesktopController, opener: FocusRequester,
    show: (String?) -> Unit, mini: (() -> Unit)?, openHelp: () -> Unit) {
    val movie = p.item.type == "Movie"
    val chapters = p.extras.chapters.takeUnless { p.isLiveChannel }.orEmpty()
    val chapter = desktopCurrentChapter(chapters, (p.positionSeconds * 1000).toLong())
    val tuning = state.settings.playback.tuning
    // Sound that goes to the receiver undecoded can't be shaped here.
    val encoded = remember(page, p.audioIndex, p.ready) { page == "options" && c.soundPassesThrough() }
    val outputs = if (page != null) rememberSoundOutputs(c) else null
    fun chapterName(i: Int) = chapters[i].name.trim().ifEmpty { "Chapter ${i + 1}" }
    val title = when (page) { "speed" -> "Speed"; "quality" -> "Quality"; "sleep" -> "Sleep timer"; "chapters" -> "Chapters"; "info" -> "Playback info"; "boost" -> "Dialogue boost"; "stereo" -> "Stereo volume"; "together" -> "Watch together"; "sound" -> tr("Sound output"); else -> "Options" }
    DesktopSheet(page != null, title, opener, { show(null) }, width = if (page == "info" || page == "together") 480.dp else 380.dp, tag = "options-sheet", page = page, onBack = if (page == "options") null else ({ show("options") })) {
        when (page) {
            "speed" -> {
                PlaybackSpeeds.choices.forEachIndexed { i, speed -> SheetChoice(if (speed == 1f) "Normal" else PlaybackSpeeds.label(speed), speed == p.extras.speed, "speed:$i") { c.setSpeed(speed) } }
                p.extras.speedMessage?.let { SheetNote(it) }
            }
            "quality" -> PlaybackQualityPresentation.choices.forEachIndexed { i, rate ->
                SheetChoice(PlaybackQualityPresentation.choiceLabel(rate), rate == p.extras.qualityMbps, "quality:$i", note = if (rate == null) c.loweredNotice(p) ?: "As set in Settings" else null) { show("options"); if (rate != p.extras.qualityMbps || p.extras.lowered != null) c.quality(rate) }
            }
            "sleep" -> SleepTimerChoice.entries.forEachIndexed { i, choice -> SheetChoice(sleepTimerLabel(choice, movie), choice == state.sleep.choice, "sleep:$i") { c.sleepAfter(choice); show("options") } }
            "boost" -> DialogueBoostMode.entries.forEachIndexed { i, mode ->
                SheetChoice(desktopBoostLabel(mode), mode == tuning.dialogueBoost, "boost:$i", note = desktopBoostNote(mode)) { c.tunePlaying { it.copy(tuning = it.tuning.copy(dialogueBoost = mode)) } }
            }
            "stereo" -> PlaybackTuning.DOWNMIX_BOOSTS.forEachIndexed { i, db ->
                SheetChoice(desktopLoudnessLabel(db), db == tuning.downmixBoostDb, "stereo:$i") { c.tunePlaying { it.copy(tuning = it.tuning.copy(downmixBoostDb = db)) } }
            }
            "together" -> DesktopTogetherInPlayer(c)
            "sound" -> soundOutputChoices(outputs.orEmpty(), state.settings.soundOutput).forEachIndexed { i, (output, label) ->
                SheetChoice(label, output == state.settings.soundOutput, "sound:$i") { c.keepSettings { it.copy(soundOutput = output) } }
            }
            "chapters" -> chapters.forEachIndexed { i, item -> SheetChoice(chapterName(i), i == chapter, "chapters:$i", trailing = clock(item.startMs / 1000.0)) { show(null); c.seekChapter(i) } }
            "info" -> { c.loweredNotice(p)?.let { SheetNote(it) }; PlaybackInfo(playbackInfoSections(p, p.extras.qualityMbps ?: state.settings.bitrateMbps)) }
            else -> {
                if (!p.isLiveChannel) {
                    SheetRow("Speed", if (p.extras.speed == 1f) "Normal" else PlaybackSpeeds.label(p.extras.speed), "option-speed", entry = true) { show("speed") }
                    if (p.decision.localFile() == null) SheetRow("Quality", PlaybackQualityPresentation.choiceLabel(p.extras.qualityMbps), "option-quality", note = c.loweredNotice(p)) { show("quality") }
                    SheetRow("Sleep timer", sleepTimerLabel(state.sleep.choice, movie), "option-sleep") { show("sleep") }
                }
                if (outputs != null && (outputs.size > 1 || state.settings.soundOutput != null))
                    SheetRow(tr("Sound output"), soundOutputChoices(outputs, state.settings.soundOutput).first { it.first == state.settings.soundOutput }.second, "option-sound") { show("sound") }
                val passes = "Unavailable with passthrough".takeIf { encoded }
                SheetRow("Dialogue boost", desktopBoostLabel(tuning.dialogueBoost).takeIf { passes == null }, "option-boost", note = passes, enabled = passes == null, entry = p.isLiveChannel) { show("boost") }
                if (tuning.downmix) SheetRow("Stereo volume", desktopLoudnessLabel(tuning.downmixBoostDb), "option-stereo") { show("stereo") }
                if (p.zoom.offered) SheetRow("Zoom", if (p.zoom.zoomed) "Zoomed to picture" else "Whole frame", "picture-zoom", opens = false) { c.togglePictureZoom() }
                if (chapters.isNotEmpty() && c.stripOf(p) != app.pictureshow.core.PlayerStrip.Chapters) SheetRow("Chapters", chapterName(chapter), "option-chapters") { show("chapters") }
                if (mini != null) SheetRow("Mini player", tag = "mini", opens = false) { show(null); mini() }
                SheetRow("Playback info", if (p.decision.method == PlayMethod.Transcode) "Converting" else null, "playback-info") { show("info") }
                if (c.together != null && !p.isLiveChannel) (p.decision.localFile() != null).let { local ->
                    SheetRow("Watch together", tag = "option-together", note = if (local) "Not with a download." else null, enabled = !local) { show("together") }
                }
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
