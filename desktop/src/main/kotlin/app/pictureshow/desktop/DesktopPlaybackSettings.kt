/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.desktop

import app.pictureshow.ui.look.OutlinedTextField
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.pictureshow.core.*
import app.pictureshow.core.playback.*
import java.util.Properties
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * Desktop's playback defaults. Audio passthrough starts Off here (SET-02's default is On): a desktop OS doesn't report
 * whether a receiver is attached, and most computers play through speakers or headphones.
 */
internal fun desktopDefaultPlayback(): PlaybackPreferences = PlaybackPreferences.decode(passthrough = false)

private val preferenceJson = Json { ignoreUnknownKeys = true; encodeDefaults = true }

private fun segmentKey(type: SegmentType) = "segment.${type.name.lowercase()}"

/** Invalid stored values fall back one field at a time, as on Android (core PlaybackPreferences/PlaybackPreferenceJson). */
internal fun readDesktopPlayback(p: Properties): PlaybackPreferences = PlaybackPreferences.decode(
    passthrough = p.getProperty("passthrough")?.toBooleanStrictOrNull() ?: false,
    subtitleSize = p.getProperty("subtitleSize"),
    subtitleBackground = p.getProperty("subtitleBackground"),
    segmentModes = SegmentType.entries.filter { it != SegmentType.Unknown }.associateWith { p.getProperty(segmentKey(it)) },
    remoteReceiver = p.getProperty("remoteReceiver")
).copy(
    tuning = PlaybackPreferenceJson.tuning(p.getProperty("tuning")),
    subtitleStyle = PlaybackPreferenceJson.style(p.getProperty("subtitleStyle"))
)

internal fun writeDesktopPlayback(p: Properties, prefs: PlaybackPreferences) {
    p.setProperty("passthrough", prefs.passthrough.toString())
    p.setProperty("remoteReceiver", prefs.remoteReceiver)
    p.setProperty("subtitleSize", prefs.subtitleSize.name)
    p.setProperty("subtitleBackground", prefs.subtitleBackground.name)
    SegmentType.entries.filter { it != SegmentType.Unknown }.forEach { type ->
        p.setProperty(segmentKey(type), (prefs.segmentModes[type] ?: SegmentMode.Ask).name)
    }
    p.setProperty("tuning", preferenceJson.encodeToString(prefs.tuning.normalized()))
    p.setProperty("subtitleStyle", preferenceJson.encodeToString(prefs.subtitleStyle.normalized()))
}

/** SET-06/07/08: the viewer's server preferences. Saving sends the whole configuration back, unknown fields intact. */
internal data class DesktopServerPreferencesState(
    val loading: Boolean = false,
    val configuration: UserConfiguration? = null,
    val saving: Boolean = false,
    val error: String? = null
)

internal class DesktopServerPreferences(private val service: UserConfigurationService, private val scope: CoroutineScope, private val account: () -> Account?) {
    private val mutable = MutableStateFlow(DesktopServerPreferencesState())
    val state: StateFlow<DesktopServerPreferencesState> = mutable.asStateFlow()
    @Volatile private var loadedFor: String? = null
    private val turns = Mutex()
    private val waiting = AtomicInteger()
    /** The settings as the server last had them, without the changes still on their way. */
    @Volatile private var known: UserConfiguration? = null

    fun load(force: Boolean = false) {
        val a = account() ?: return
        if (loadedFor == a.key && (mutable.value.loading || mutable.value.saving || !force && mutable.value.configuration != null)) return
        loadedFor = a.key
        mutable.value = DesktopServerPreferencesState(loading = true)
        scope.launch {
            val result = service.configuration(a)
            if (loadedFor != a.key) return@launch
            known = (result as? ClientResult.Success)?.value
            mutable.value = when (val r = result) {
                is ClientResult.Success -> DesktopServerPreferencesState(configuration = r.value)
                is ClientResult.Failure -> DesktopServerPreferencesState(error = sentences(listOf(tr("Your server preferences couldn't be loaded."), r.error.message)))
            }
        }
    }

    fun save(name: String, value: String) = change { it.withPreference(name, value) }
    fun save(name: String, value: Boolean) = change { it.withPreference(name, value) }

    /**
     * The server keeps a person's settings as one whole document. Every change starts from what it has now, so one made on
     * another device stays, and they are made one after the other, so a quick second change is neither lost nor undoes the first.
     */
    private fun change(edit: (UserConfiguration) -> UserConfiguration) {
        val a = account() ?: return
        if (loadedFor != a.key || mutable.value.configuration == null) return
        waiting.incrementAndGet()
        mutable.update { it.copy(configuration = it.configuration?.let(edit), saving = true, error = null) }
        scope.launch {
            turns.withLock {
                val now = service.configuration(a)
                val next = (now as? ClientResult.Success)?.value?.let(edit)
                val failed = if (next == null) (now as? ClientResult.Failure)?.error else (service.saveConfiguration(a, next) as? ClientResult.Failure)?.error
                val left = waiting.decrementAndGet()
                if (loadedFor != a.key) return@withLock
                // What the server has now; unknown when it didn't answer, and then what was last known.
                (if (failed == null) next else (now as? ClientResult.Success)?.value)?.let { known = it }
                mutable.update { s -> s.copy(configuration = if (left == 0) known ?: s.configuration else s.configuration, saving = left > 0,
                    error = failed?.let { sentences(listOf(tr("That change wasn't saved."), it.message)) } ?: s.error) }
            }
        }
    }
}

internal val DESKTOP_PREFERENCE_LANGUAGES = listOf("", "eng", "spa", "fra", "deu", "jpn", "zho", "kor", "por", "ita", "rus", "ara", "hin")
// Not shown: the server's names for them.
internal val DESKTOP_SUBTITLE_MODES = listOf("Default", "Always", "OnlyForced", "None", "Smart")
internal fun desktopLanguageLabel(code: String) = if (code.isBlank()) tr("No preference") else trackLanguage(code) ?: code
internal fun desktopSubtitleModeLabel(mode: String) = when (mode) {
    "Default" -> tr("Default")
    "Always" -> tr("Always")
    "OnlyForced" -> tr("Only forced")
    // For translators: a subtitle mode: the server doesn't turn subtitles on by itself.
    "None" -> trIn("subtitle mode", "None")
    // For translators: a subtitle mode: subtitles turn on when the audio isn't in your preferred language.
    "Smart" -> tr("Smart")
    else -> mode
}
internal fun desktopSecondsLabel(seconds: Int) = if (seconds == 0) tr("Off") else trn(seconds, "{n} second", "{n} seconds")
internal fun desktopStillWatchingLabel(value: StillWatching) = if (value == StillWatching.Off) tr("Never") else trn(value.episodes, "After {n} episode", "After {n} episodes")
internal fun desktopStillWatchingCaption(value: StillWatching): String {
    if (value == StillWatching.Off) return tr("Episodes keep playing until you stop them.")
    val hours = value.minutes / 60
    return if (value.minutes % 60 == 30) {
        tr("Also asks after {n}½ hours without a key press or click, before the next episode starts.", "n" to hours)
    } else {
        trn(
            hours,
            "Also asks after {n} hour without a key press or click, before the next episode starts.",
            "Also asks after {n} hours without a key press or click, before the next episode starts."
        )
    }
}
internal fun bitrateLabel(mbps: Int?) = if (mbps == null) tr("Original") else tr("{n} Mbps", "n" to mbps)

@Composable
internal fun <T> ChoiceRow(title: String, caption: String, items: List<Pair<T, String>>, selected: T, tag: String, enabled: Boolean = true, fact: Boolean = false, onChoose: (T) -> Unit) {
    SettingRow(title, caption, fact) {
        Choice(title, items, selected, tag, buttonValue = items.firstOrNull { it.first == selected }?.second ?: tr("Default"), buttonWidth = 230.dp, fixedWidth = true, menuMinWidth = 240.dp, enabled = enabled, onChoose = onChoose)
    }
}

internal fun desktopLibraryOpensLabel(value: DesktopLibraryOpens) = when (value) {
    DesktopLibraryOpens.Recommended -> tr("Recommended")
    DesktopLibraryOpens.All -> tr("All titles")
    DesktopLibraryOpens.LastUsed -> tr("Where I left it")
}
internal fun desktopNextUpDaysLabel(days: Int?) = when (days) {
    null -> tr("Never")
    365 -> tr("After a year")
    else -> trn(days / 30, "After a month", "After {n} months")
}
internal fun desktopThemeLabel(value: DesktopThemeChoice) = when (value) {
    DesktopThemeChoice.Dark -> tr("Dark")
    DesktopThemeChoice.Light -> tr("Light")
    DesktopThemeChoice.System -> tr("Same as this computer")
}
internal fun desktopBoostLabel(value: DialogueBoostMode) = when (value) {
    DialogueBoostMode.Off -> tr("Off")
    DialogueBoostMode.Dialogue -> tr("Clear dialogue")
    DialogueBoostMode.Night -> tr("Night mode")
}
internal fun desktopBoostNote(value: DialogueBoostMode) = when (value) {
    DialogueBoostMode.Off -> null
    DialogueBoostMode.Dialogue -> tr("Lifts voices above music and effects.")
    DialogueBoostMode.Night -> tr("Evens out loud and quiet parts for late evenings.")
}
internal fun desktopLoudnessLabel(db: Int) = when (db) { 0 -> trIn("volume", "Normal"); 3 -> tr("Louder"); 6 -> tr("Much louder"); else -> tr("Loudest") }
private fun convertLabel(value: ConvertVideo) = when (value) {
    ConvertVideo.WhenNeeded -> tr("Only when needed")
    ConvertVideo.FourK -> tr("4K videos")
    ConvertVideo.Av1 -> tr("AV1 videos")
    ConvertVideo.FourKAndAv1 -> tr("4K and AV1 videos")
    ConvertVideo.Everything -> tr("Every video")
}

/** SET-25..27: the keys and buttons of the player, and the speed it starts at. */
@Composable
internal fun DesktopControlsRows(s: DesktopSettings, c: DesktopController) = SettingsSection(tr("Controls")) {
    val tuning = s.playback.tuning
    fun tune(change: (PlaybackTuning) -> PlaybackTuning) = c.saveSettings(s.copy(playback = s.playback.copy(tuning = change(tuning).normalized())))
    val steps = PlaybackTuning.SKIP_SECONDS.map { it to trn(it, "{n} second", "{n} seconds") }
    ChoiceRow(tr("Skip back"), tr("The left arrow and the button in the player."), steps, tuning.skipBackSeconds, "skip-back") { v -> tune { it.copy(skipBackSeconds = v) } }
    ChoiceRow(tr("Skip forward"), tr("The right arrow and the button in the player."), steps, tuning.skipForwardSeconds, "skip-forward") { v -> tune { it.copy(skipForwardSeconds = v) } }
    ChoiceRow(tr("Hide controls after"), tr("How long they stay once the pointer rests."),
        (listOf(null) + PlaybackTuning.CONTROLS_SECONDS).distinct().map { it to if (it == null) tr("Automatic") else trn(it, "{n} second", "{n} seconds") }, tuning.controlsSeconds, "controls-seconds") { v -> tune { it.copy(controlsSeconds = v) } }
    ChoiceRow(tr("Usual speed"), tr("Every film and episode starts at this speed."),
        PlaybackSpeeds.choices.map { it to if (it == 1f) trIn("speed", "Normal") else PlaybackSpeeds.label(it) }, tuning.defaultSpeed, "usual-speed") { v -> tune { it.copy(defaultSpeed = v) } }
    ChoiceRow(tr("Rewind on resume"), tr("Replays a few seconds when you return to a saved position."), listOf(0, 5, 10, 15, 30).map { it to desktopSecondsLabel(it) }, tuning.rewindSeconds, "rewind") { v -> tune { it.copy(rewindSeconds = v) } }
}

/** SET-32: what other devices and the server call this computer. */
@Composable
internal fun DesktopNameRow(s: DesktopSettings, c: DesktopController) {
    var naming by remember { mutableStateOf(false) }
    val opener = remember { FocusRequester() }
    val name = s.deviceName ?: c.computerName
    SettingRow(tr("Name of this computer"), tr("What other devices and your server see.")) {
        Box {
            QuietButton({ naming = true }, Modifier.focusRequester(opener).controlFocus().probe("device-name")) { Text(name, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis) }
            DesktopSheet(naming, tr("Name of this computer"), opener, { naming = false }, width = 380.dp, tag = "device-name-sheet") {
                var typed by remember { mutableStateOf(name) }
                val field = remember { FocusRequester() }
                LaunchedEffect(Unit) { withFrameNanos { }; withFrameNanos { }; runCatching { field.requestFocus() } }
                // Emptied, or typed as it was, it goes by the computer's own name again.
                fun save() { c.saveSettings(s.copy(deviceName = app.pictureshow.core.cleanDeviceName(typed)?.takeIf { it != c.computerName })); naming = false }
                OutlinedTextField(typed, { typed = it }, label = { Text(tr("Name")) }, singleLine = true, modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp).fillMaxWidth().focusRequester(field).probe("device-name-field"),
                    keyboardActions = androidx.compose.foundation.text.KeyboardActions(onDone = { save() }), keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(imeAction = androidx.compose.ui.text.input.ImeAction.Done))
                SheetNote(tr("Leave it empty to use the computer's own name, {name}.", "name" to c.computerName))
                Row(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(::save, Modifier.controlFocus(allowInModal = true).probe("device-name-save")) { Text(tr("Save")) }
                    TextButton({ naming = false }, Modifier.controlFocus(allowInModal = true).probe("device-name-cancel")) { Text(tr("Cancel")) }
                }
            }
        }
    }
}

/** SET-34: one page of its own, so nobody comes across it by accident. Everything on it is Automatic until something won't play. */
@Composable
internal fun DesktopTroubleshootingRow(s: DesktopSettings, c: DesktopController) {
    var open by remember { mutableStateOf(false) }
    var page by remember { mutableStateOf<String?>(null) }
    val opener = remember { FocusRequester() }
    val tuning = s.playback.tuning
    fun tune(change: (PlaybackTuning) -> PlaybackTuning) = c.saveSettings(s.copy(playback = s.playback.copy(tuning = change(tuning).normalized())))
    SettingRow(tr("Playback troubleshooting"), tr("Try these when a video won't play, stutters or has no sound.")) {
        Box {
            QuietButton({ open = true }, Modifier.focusRequester(opener).controlFocus().probe("troubleshooting")) { Text(tr("Open")) }
            val title = when (page) { "convert" -> tr("Convert on the server"); "format" -> tr("Convert to"); "decoder" -> tr("Picture decoding"); "buffer" -> tr("Loading ahead"); else -> tr("Playback troubleshooting") }
            DesktopSheet(open, title, opener, { open = false; page = null }, width = 460.dp, tag = "troubleshooting-sheet", page = page ?: "all", onBack = if (page != null) ({ page = null }) else null) {
                @Composable fun <T> choices(items: List<Triple<T, String, String?>>, selected: T, pick: (T) -> Unit) = items.forEachIndexed { i, (value, label, note) ->
                    SheetChoice(label, value == selected, "trouble:$page:$i", note = note) { pick(value); page = null }
                }
                when (page) {
                    "convert" -> choices(ConvertVideo.entries.map { Triple(it, convertLabel(it), if (it.fourK) tr("4K plays in Full HD.") else null) }, tuning.convert) { v -> tune { it.copy(convert = v) } }
                    "format" -> choices(listOf(Triple(ConvertedFormat.Automatic, tr("Automatic"), null), Triple(ConvertedFormat.H264, "H.264", tr("Works almost everywhere.")),
                        Triple(ConvertedFormat.Hevc, "HEVC", tr("Looks better on a slow connection, if your server can make it."))), tuning.convertedFormat) { v -> tune { it.copy(convertedFormat = v) } }
                    "decoder" -> choices(listOf(Triple(DecoderChoice.Automatic, tr("Automatic"), null), Triple(DecoderChoice.Software, tr("Software"), tr("Can fix a green or broken picture. 4K may be too much for it."))), tuning.decoder) { v -> tune { it.copy(decoder = v) } }
                    "buffer" -> choices(listOf(Triple(BufferChoice.Automatic, tr("Automatic"), null), Triple(BufferChoice.Longer, tr("Longer"), tr("Waits a few seconds more before playing, then rides out a connection that drops."))), tuning.buffer) { v -> tune { it.copy(buffer = v) } }
                    else -> {
                        SheetSwitch(tr("Play files as they are"), tuning.playOriginals, "trouble:originals", note = tr("Off asks your server to repack every video first."), entry = true) { v -> tune { it.copy(playOriginals = v) } }
                        SheetRow(tr("Convert on the server"), convertLabel(tuning.convert), "trouble:convert", note = tr("For videos that stutter here. It makes your server work harder.")) { page = "convert" }
                        SheetRow(tr("Convert to"), when (tuning.convertedFormat) { ConvertedFormat.Automatic -> tr("Automatic"); ConvertedFormat.H264 -> "H.264"; ConvertedFormat.Hevc -> "HEVC" }, "trouble:format") { page = "format" }
                        SheetRow(tr("Picture decoding"), if (tuning.decoder == DecoderChoice.Software) tr("Software") else tr("Automatic"), "trouble:decoder") { page = "decoder" }
                        SheetRow(tr("Loading ahead"), if (tuning.buffer == BufferChoice.Longer) tr("Longer") else tr("Automatic"), "trouble:buffer") { page = "buffer" }
                        SheetNote(tr("Changes count from the next video you open."))
                    }
                }
            }
        }
    }
}

/** One choice of the subtitle look, the same in Settings and beside the film (SET-03/04/15). */
internal class DesktopLookChoice(val title: String, val caption: String, val tag: String, val value: String, val options: List<Pair<String, Boolean>>, val choose: (Int) -> PlaybackPreferences)
internal class DesktopLookSwitch(val title: String, val caption: String, val tag: String, val on: Boolean, val change: (Boolean) -> PlaybackPreferences)

internal fun desktopSubtitleLook(prefs: PlaybackPreferences): Pair<List<DesktopLookChoice>, List<DesktopLookSwitch>> {
    val style = prefs.subtitleStyle
    fun styled(change: (SubtitleStyle) -> SubtitleStyle) = prefs.copy(subtitleStyle = change(style).normalized())
    fun <T> choice(title: String, caption: String, tag: String, items: List<Pair<T, String>>, selected: T, apply: (T) -> PlaybackPreferences) =
        DesktopLookChoice(title, caption, tag, items.firstOrNull { it.first == selected }?.second ?: tr("Default"), items.map { it.second to (it.first == selected) }) { apply(items[it].first) }
    val choices = buildList {
        add(choice(tr("Size"), tr("Text subtitles only. Image subtitles keep their size."), "subtitle-size", SubtitleSize.entries.map { it to PlaybackSettingsPresentation.subtitleSizeLabel(it) }, prefs.subtitleSize) { prefs.copy(subtitleSize = it) })
        add(choice(tr("Text color"), tr("Default keeps the file's colors."), "subtitle-color", COLOR_CHOICES, style.foreground) { v -> styled { it.copy(foreground = v) } })
        add(choice(tr("Text opacity"), tr("How solid the letters are."), "subtitle-text-opacity", OPACITY_CHOICES, style.textOpacity) { v -> styled { it.copy(textOpacity = v) } })
        add(choice(tr("Edge"), tr("An outline or shadow keeps text readable on bright scenes."), "subtitle-edge", SubtitleStyle.EDGES.map { it to PlaybackSettingsPresentation.subtitleValueLabel(it) }, style.edge) { v -> styled { it.copy(edge = v) } })
        if (style.edge == "Outline" || style.edge == "Shadow") add(choice(tr("Edge color"), tr("The outline or shadow color."), "subtitle-edge-color", COLOR_CHOICES.drop(1), style.edgeColor) { v -> styled { it.copy(edgeColor = v) } })
        add(choice(tr("Background"), tr("Behind text subtitles."), "subtitle-background", SubtitleBackground.entries.map { it to PlaybackSettingsPresentation.subtitleBackgroundLabel(it) }, prefs.subtitleBackground) { prefs.copy(subtitleBackground = it) })
        if (prefs.subtitleBackground == SubtitleBackground.Box) {
            add(choice(tr("Box color"), tr("The box behind the text."), "subtitle-box-color", COLOR_CHOICES.drop(1), style.backgroundColor) { v -> styled { it.copy(backgroundColor = v) } })
            add(choice(tr("Box opacity"), tr("How solid the box is."), "subtitle-box-opacity", OPACITY_CHOICES, style.backgroundOpacity) { v -> styled { it.copy(backgroundOpacity = v) } })
        }
        add(choice(tr("Position"), tr("Where text subtitles sit on the picture."), "subtitle-position", SubtitleStyle.POSITIONS.map { it to PlaybackSettingsPresentation.subtitleValueLabel(it) }, style.position) { v -> styled { it.copy(position = v) } })
    }
    return choices to listOf(
        DesktopLookSwitch(tr("Bold"), tr("Heavier letters."), "subtitle-bold", style.bold) { v -> styled { it.copy(bold = v) } },
        DesktopLookSwitch(tr("Italic"), tr("Slanted letters."), "subtitle-italic", style.italic) { v -> styled { it.copy(italic = v) } },
        DesktopLookSwitch(tr("Override styled subtitles"), tr("Use these choices even for subtitles with their own styling (ASS/SSA)."), "subtitle-override", style.overrideEmbedded) { v -> styled { it.copy(overrideEmbedded = v) } }
    )
}

/** Playback rows added to the existing Playback section (SET-13, SET-17, SET-18, PLAY-30). */
@Composable
internal fun DesktopPlaybackRows(s: DesktopSettings, c: DesktopController) {
    val prefs = s.playback
    val tuning = prefs.tuning
    fun tune(change: (PlaybackTuning) -> PlaybackTuning) = c.saveSettings(s.copy(playback = prefs.copy(tuning = change(tuning).normalized())))
    ChoiceRow(tr("Next episode countdown"),
        if (tuning.nextEpisodeCountdownSeconds == 0) tr("The next episode waits for you to choose Play next.") else tr("How long the next episode card counts down before it plays."),
        PlaybackTuning.NEXT_EPISODE_COUNTDOWNS.map { it to desktopSecondsLabel(it) }, tuning.nextEpisodeCountdownSeconds, "countdown") { v -> tune { it.copy(nextEpisodeCountdownSeconds = v) } }
    ChoiceRow(tr("After credits"),
        if (tuning.postCredits == PostCredits.KeepScenes) tr("Plays any scenes after the credits before the next episode starts.")
        else tr("Starts the next episode during the credits. You can cancel the countdown to keep watching."),
        PostCredits.entries.map { it to PlaybackSettingsPresentation.postCreditsLabel(it) }, tuning.postCredits, "post-credits") { v -> tune { it.copy(postCredits = v) } }
    ChoiceRow(tr("Ask if I'm still watching"), desktopStillWatchingCaption(tuning.stillWatching),
        StillWatching.entries.map { it to desktopStillWatchingLabel(it) }, tuning.stillWatching, "still-watching") { v -> tune { it.copy(stillWatching = v) } }
}

private val COLOR_CHOICES get() = SubtitleStyle.COLORS.map { it to PlaybackSettingsPresentation.subtitleValueLabel(it) }
internal val DESKTOP_REMOTE_RECEIVER_CHOICES get() = listOf("same-viewer" to tr("Only you"), "server-allowed" to tr("Anyone this server allows"), "off" to tr("Off"))

private val OPACITY_CHOICES get() = listOf(0, 25, 50, 75, 80, 100).map { it to tr("{n}%", "n" to it) }

/** SET-03/04/15 and SET-05, SET-06..08, SET-02/19: the sections after Playback. */
@Composable
internal fun DesktopPlaybackSections(group: SettingsGroup, state: DesktopState, c: DesktopController) {
    val s = state.settings
    val prefs = s.playback
    fun save(next: PlaybackPreferences) = c.saveSettings(s.copy(playback = next))
    if (group == SettingsGroup.Subtitles) SettingsSection(tr("Subtitles")) {
        val (choices, switches) = desktopSubtitleLook(prefs)
        choices.forEach { look -> ChoiceRow(look.title, look.caption, look.options.mapIndexed { i, option -> i to option.first }, look.options.indexOfFirst { it.second }, look.tag) { save(look.choose(it)) } }
        switches.forEach { look -> SettingSwitch(look.title, look.caption, look.on, look.tag) { save(look.change(it)) } }
        Text(tr("Also under Audio & subtitles while a video plays. Subtitles the server draws into the video can't be restyled."), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    if (group == SettingsGroup.Playback) SettingsSection(tr("Skip segments")) {
        listOf(SegmentType.Intro to tr("Intros"), SegmentType.Recap to tr("Recaps"), SegmentType.Preview to tr("Previews"), SegmentType.Commercial to tr("Commercials"), SegmentType.Outro to tr("Credits")).forEachIndexed { i, (type, title) ->
            ChoiceRow(title, tr("When your server has marked them."),
                SegmentMode.entries.map {
                    it to when (it) {
                        // For translators: a setting's value: show a Skip button and let the viewer decide.
                        SegmentMode.Ask -> tr("Ask")
                        SegmentMode.Automatic -> tr("Skip automatically")
                        SegmentMode.Off -> tr("Off")
                    }
                },
                prefs.segmentModes[type] ?: SegmentMode.Ask, "segment-${type.name.lowercase()}") { v -> save(prefs.copy(segmentModes = prefs.segmentModes + (type to v))) }
        }
    }
    if (group == SettingsGroup.Subtitles || group == SettingsGroup.Home) SettingsSection(if (group == SettingsGroup.Home) tr("On your server") else tr("Languages")) {
        val server by c.serverPreferences.state.collectAsState()
        LaunchedEffect(state.account?.key) { c.serverPreferences.load() }
        val config = server.configuration
        when {
            config != null -> {
                fun saveSwitch(field: String): (Boolean) -> Unit = { c.serverPreferences.save(field, it) }
                if (group == SettingsGroup.Home) {
                    SettingSwitch(tr("Hide watched from Latest"), tr("In every Jellyfin app you use."),
                        config.hidePlayedInLatest, "hide-watched-latest", !server.saving, saveSwitch("HidePlayedInLatest"))
                    SettingSwitch(tr("Show missing episodes"), tr("Lists the episodes your server doesn't have yet."),
                        config.displayMissingEpisodes, "missing-episodes", !server.saving, saveSwitch("DisplayMissingEpisodes"))
                } else {
                    fun current(saved: String) =
                        app.pictureshow.core.playback.StreamDefaults.languagePreferenceOption(saved, DESKTOP_PREFERENCE_LANGUAGES)
                    fun choices(current: String) =
                        (DESKTOP_PREFERENCE_LANGUAGES + current).distinct().map { it to desktopLanguageLabel(it) }
                    val audioOption = current(config.audioLanguage)
                    val subtitleOption = current(config.subtitleLanguage)
                    ChoiceRow(tr("Audio language"), tr("Preferred when a title has several."), choices(audioOption), audioOption, "audio-language", enabled = !server.saving) { c.serverPreferences.save("AudioLanguagePreference", it) }
                    ChoiceRow(tr("Subtitle language"), tr("Preferred when a title has several."), choices(subtitleOption), subtitleOption, "subtitle-language", enabled = !server.saving) { c.serverPreferences.save("SubtitleLanguagePreference", it) }
                    ChoiceRow(tr("Subtitle mode"), tr("When the server turns subtitles on by itself."), DESKTOP_SUBTITLE_MODES.map { it to desktopSubtitleModeLabel(it) }, config.subtitleMode.takeIf { it in DESKTOP_SUBTITLE_MODES } ?: DESKTOP_SUBTITLE_MODES.first(), "subtitle-mode", enabled = !server.saving) { c.serverPreferences.save("SubtitleMode", it) }
                    SettingSwitch(tr("Use the file's main audio"), tr("Turn off to look for your spoken language first."),
                        config.playDefaultAudioTrack, "file-audio", !server.saving, saveSwitch("PlayDefaultAudioTrack"))
                    SettingSwitch(tr("Remember the audio I pick"), tr("For this title and the next episodes of a show."),
                        config.rememberAudioSelections, "remember-audio", !server.saving, saveSwitch("RememberAudioSelections"))
                    SettingSwitch(tr("Remember the subtitles I pick"), tr("For this title and the next episodes of a show."),
                        config.rememberSubtitleSelections, "remember-subtitles", !server.saving, saveSwitch("RememberSubtitleSelections"))
                }
            }
            server.loading -> Text(tr("Loading your server preferences…"))
            else -> Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(server.error ?: tr("Sign in to change these."), Modifier.weight(1f))
                if (server.error != null) QuietButton(onClick = { c.serverPreferences.load(force = true) }, modifier = Modifier.controlFocus().probe("languages-retry")) { Text(tr("Try again")) }
            }
        }
        server.error?.takeIf { config != null }?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
    }
    // Stream E, REM-07: who may play and control things on this computer from another device.
    if (group == SettingsGroup.Devices) SettingsSection(tr("Remote control")) {
        ChoiceRow(tr("Control from other devices"), tr("Who can play and control things on this computer from a phone or another Pictureshow while it's open."),
            DESKTOP_REMOTE_RECEIVER_CHOICES, prefs.remoteReceiver, "remote-receiver") { save(prefs.copy(remoteReceiver = it)) }
    }
    if (group == SettingsGroup.Sound) SettingsSection(tr("Audio")) {
        val tuning = prefs.tuning
        fun tune(change: (PlaybackTuning) -> PlaybackTuning) = save(prefs.copy(tuning = change(tuning).normalized()))
        val outputs = rememberSoundOutputs(c)
        ChoiceRow(tr("Sound output"), tr("The speakers, headphones or receiver Pictureshow plays through."),
            soundOutputChoices(outputs.orEmpty(), s.soundOutput.takeIf { outputs != null }), s.soundOutput.takeIf { outputs != null }, "sound-output", enabled = outputs != null) { c.saveSettings(s.copy(soundOutput = it)) }
        ChoiceRow(tr("Dialogue boost"), tr("Clearer speech, and loud and quiet parts closer together. Works when this computer decodes the sound."),
            DialogueBoostMode.entries.map { it to desktopBoostLabel(it) }, tuning.dialogueBoost, "dialogue-boost") { v -> tune { it.copy(dialogueBoost = v) } }
        SettingSwitch(tr("Audio passthrough"),
            tr("Sends Dolby and DTS audio undecoded to a receiver over HDMI or S/PDIF. Leave it off for speakers and headphones. Speed stays at 1× while it's in use."),
            prefs.passthrough, "passthrough") { save(prefs.copy(passthrough = it)) }
        if (prefs.passthrough && !tuning.downmix) {
            PassthroughEncoding.entries.filter { it != PassthroughEncoding.EAC3_JOC }.forEach { format ->
                SettingSwitch(PlaybackSettingsPresentation.passthroughLabel(format), tr("Allow this format to pass through."), format !in tuning.disabledPassthrough, "passthrough-${format.name.lowercase()}") { on ->
                    tune { t ->
                        val formats = if (format == PassthroughEncoding.EAC3) setOf(PassthroughEncoding.EAC3, PassthroughEncoding.EAC3_JOC) else setOf(format)
                        t.copy(disabledPassthrough = if (on) t.disabledPassthrough - formats else t.disabledPassthrough + formats)
                    }
                }
            }
        }
        SettingSwitch(tr("Downmix to stereo"), tr("Mixes surround sound down to two channels. Turns passthrough off."), tuning.downmix, "downmix") { v -> tune { it.copy(downmix = v) } }
        if (tuning.downmix) ChoiceRow(tr("Stereo volume"), tr("Films mixed down from many speakers can come out quiet."),
            PlaybackTuning.DOWNMIX_BOOSTS.map { it to desktopLoudnessLabel(it) }, tuning.downmixBoostDb, "stereo-volume") { v -> tune { it.copy(downmixBoostDb = v) } }
        if (!tuning.downmix) ChoiceRow(tr("Channel limit"), tr("The most channels this computer sends to its speakers."), listOf(null, 2, 6, 8).map { it to PlaybackSettingsPresentation.audioChannelLabel(it) }, tuning.maxAudioChannels, "channels") { v -> tune { it.copy(maxAudioChannels = v) } }
    }
}
