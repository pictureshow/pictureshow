/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.pictureshow.core.Account
import app.pictureshow.core.HomePreferences
import app.pictureshow.core.NextUpRule
import app.pictureshow.core.SegmentMode
import app.pictureshow.core.SegmentType
import app.pictureshow.core.SettingsGroup
import app.pictureshow.core.playback.ArrowKeys
import app.pictureshow.core.playback.BufferChoice
import app.pictureshow.core.playback.CapabilityOverride
import app.pictureshow.core.playback.ConvertVideo
import app.pictureshow.core.playback.ConvertedFormat
import app.pictureshow.core.playback.DecoderChoice
import app.pictureshow.core.playback.DialogueBoostMode
import app.pictureshow.core.playback.PassthroughEncoding
import app.pictureshow.core.playback.PlaybackEngineChoice
import app.pictureshow.core.playback.PlaybackSettingsPresentation
import app.pictureshow.core.playback.PlaybackSpeeds
import app.pictureshow.core.playback.PlaybackTuning
import app.pictureshow.core.playback.PostCredits
import app.pictureshow.core.playback.StillWatching
import app.pictureshow.core.playback.SubtitleBurnIn
import kotlinx.coroutines.launch

/** What Settings shows and where its rows lead. A null part is something this device or server doesn't have. */
internal data class SettingsEnv(
    val state: PlaybackSettingsState = PlaybackSettingsState(),
    val onLocal: ((PlaybackPreferences) -> PlaybackPreferences) -> Unit = {},
    val onServer: (String, String) -> Unit = { _, _ -> },
    /** The server's on-and-off choices for this viewer. */
    val onSwitch: (String, Boolean) -> Unit = { _, _ -> },
    val onRetry: () -> Unit = {},
    val supportedPassthrough: Set<PassthroughEncoding> = emptySet(),
    val checkingAudio: Boolean = false,
    val account: SettingsAccount? = null,
    val signingOut: Boolean = false,
    val onSwitchUser: () -> Unit = {},
    val onSwitchServer: () -> Unit = {},
    val onSignOut: () -> Unit = {},
    /** AUTH-15: null where this device can't approve another's sign-in. */
    val onApproveSignIn: (() -> Unit)? = null,
    /** Null until the Home layout is read. */
    val home: HomePreferences? = null,
    val onHome: ((HomePreferences) -> HomePreferences) -> Unit = {},
    val onEditHome: (() -> Unit)? = null,
    /** Null where downloads can't be kept. */
    val downloads: Account? = null,
    val onStorage: () -> Unit = {},
    /** Null where Cast can't be used on this device. */
    val castEnabled: Boolean? = null,
    val onCastEnabled: (Boolean) -> Unit = {},
    /** Set while Google Play services need updating before Cast can run. */
    val onUpdateServices: (() -> Unit)? = null,
    /** Null hides the row; otherwise the connected name, or "" when not connected. */
    val seerrUser: String? = null,
    val onSeerr: () -> Unit = {},
    val onThisDevice: () -> Unit = {},
    val onSupport: () -> Unit = {},
    val onAbout: () -> Unit = {}
)

/** "this TV", "this phone" or "this tablet", for the middle of a sentence. */
@Composable
internal fun thisDevice(touch: Boolean): String =
    if (touch) touchDeviceName(LocalConfiguration.current.smallestScreenWidthDp).replaceFirstChar(Char::lowercase) else "this TV"

/** SET-25: everything in one group, the same on every screen. */
@Composable
internal fun SettingsGroupPage(group: SettingsGroup, env: SettingsEnv, touch: Boolean) {
    when (group) {
        SettingsGroup.Account -> AccountSettings(env, touch)
        SettingsGroup.Home -> HomeSettings(env, touch)
        SettingsGroup.Appearance -> AppearanceSettingsRows(touch)
        SettingsGroup.Playback -> PlaybackSettingsRows(env, touch)
        SettingsGroup.Subtitles -> SubtitleSettings(env, touch)
        SettingsGroup.Sound -> SoundSettings(env, touch)
        SettingsGroup.Downloads -> DownloadSettings(env, touch)
        SettingsGroup.Devices -> DeviceSettings(env, touch)
        SettingsGroup.Help -> HelpSettings(env, touch)
    }
}

@Composable
private fun AccountSettings(env: SettingsEnv, touch: Boolean) {
    var confirm by rememberSaveable { mutableStateOf(false) }
    val account = env.account
    if (account != null) {
        SettingsNote(account.server?.let { "Signed in as ${account.user} on $it" } ?: "Signed in as ${account.user}", touch)
    }
    SettingsNav("Switch user", touch, "settings:switch-user", enabled = !env.signingOut, onClick = env.onSwitchUser)
    ProfilePinSettings(
        tv = !touch,
        row = { title, supporting, tag, onClick ->
            SettingsNav(title, touch, tag, value = supporting, enabled = !env.signingOut, leaves = false, onClick = onClick)
        },
        toggle = { title, supporting, checked, tag, onChange ->
            SettingsToggle(
                title,
                checked,
                touch,
                tag,
                supporting = supporting.takeIf(String::isNotBlank),
                enabled = !env.signingOut,
                change = onChange
            )
        }
    )
    env.onApproveSignIn?.let {
        SettingsNav(
            stringResource(R.string.qc_approve_title),
            touch,
            "settings:approve-sign-in",
            supporting = stringResource(R.string.qc_approve_row_supporting),
            onClick = it
        )
    }
    if (account != null && account.address.isNotEmpty()) {
        SettingsNav(
            "Your server",
            touch,
            "settings:about-server",
            value = listOfNotNull(
                account.server,
                account.address,
                account.version.takeIf(String::isNotBlank)?.let { "Jellyfin $it" }
            ).joinToString(" · "),
            enabled = !env.signingOut,
            onClick = env.onSwitchServer
        )
    }
    if (account != null) {
        SettingsNav(
            if (env.signingOut) "Signing out…" else "Sign out",
            touch,
            "settings:sign-out",
            enabled = !env.signingOut,
            leaves = false
        ) { confirm = true }
    }
    if (confirm && account != null) {
        val done = {
            confirm = false
            env.onSignOut()
        }
        if (touch) {
            TouchSignOutConfirmation(account.user, { confirm = false }, done)
        } else {
            SignOutConfirmation(account.user, { confirm = false }, done)
        }
    }
}

@Composable
private fun TouchSignOutConfirmation(user: String, onCancel: () -> Unit, onConfirm: () -> Unit) {
    AlertDialog(
        onDismissRequest = onCancel,
        title = { androidx.compose.material3.Text(signOutQuestion(user)) },
        text = { androidx.compose.material3.Text(signOutConsequence(thisDevice(true).removePrefix("this "))) },
        confirmButton = {
            TextButton(onClick = onConfirm, modifier = Modifier.heightIn(min = 48.dp).testTag("sign-out:confirm-button")) {
                androidx.compose.material3.Text("Sign out")
            }
        },
        dismissButton = {
            TextButton(onClick = onCancel, modifier = Modifier.heightIn(min = 48.dp)) { androidx.compose.material3.Text("Cancel") }
        }
    )
}

@Composable
private fun HomeSettings(env: SettingsEnv, touch: Boolean) {
    env.onEditHome?.let {
        SettingsNav("Edit Home", touch, "settings:edit-home", supporting = "Choose the rows on Home and their order.", onClick = it)
    }
    val home = env.home
    if (home == null) {
        SettingsNote("Reading your Home…", touch)
        return
    }
    SettingsToggle(
        "Separate Next up row",
        !home.mergeWatching,
        touch,
        "settings:separate-next-up",
        supporting = separateNextUpSummary(!home.mergeWatching)
    ) { value -> env.onHome { it.copy(mergeWatching = !value) } }
    val look = appearance()
    SettingsChoice(
        "Open libraries on",
        look.libraryOpens,
        LibraryOpens.entries,
        touch,
        {
            when (it) {
                LibraryOpens.Recommended -> "Recommended"
                LibraryOpens.All -> "All titles"
                LibraryOpens.LastUsed -> "Where I left it"
            }
        },
        "settings:library-opens"
    ) { look.libraryOpens(it) }
    SettingsChoice(
        "Drop shows from Next up",
        home.nextUp.days,
        NextUpRule.DAYS,
        touch,
        ::nextUpDaysLabel,
        "settings:next-up-days",
        supporting = "Clears out shows you gave up on. Watch one again and it comes back."
    ) { value -> env.onHome { it.copy(nextUp = it.nextUp.copy(days = value)) } }
    SettingsToggle(
        "Next up for shows you watch again",
        home.nextUp.rewatches,
        touch,
        "settings:rewatches",
        supporting = "Offers the next episode of a show you've finished and started over."
    ) { value -> env.onHome { it.copy(nextUp = it.nextUp.copy(rewatches = value)) } }
    val configuration = env.state.configuration
    val ready = configuration != null && !env.state.loading && !env.state.saving
    SettingsToggle(
        "Hide watched from Latest",
        configuration?.hidePlayedInLatest ?: true,
        touch,
        "settings:hide-watched-latest",
        supporting = "In every Jellyfin app you use.",
        enabled = ready
    ) { env.onSwitch("HidePlayedInLatest", it) }
    SettingsToggle(
        "Show missing episodes",
        configuration?.displayMissingEpisodes ?: false,
        touch,
        "settings:missing-episodes",
        supporting = "Lists the episodes your server doesn't have yet.",
        enabled = ready
    ) { env.onSwitch("DisplayMissingEpisodes", it) }
    ServerProblem(env, touch)
}

private fun nextUpDaysLabel(days: Int?) = when (days) {
    null -> "Never"
    30 -> "After a month without watching"
    365 -> "After a year without watching"
    else -> "After ${days / 30} months without watching"
}

/** A choice kept on the server that couldn't be read or saved. */
@Composable
private fun ServerProblem(env: SettingsEnv, touch: Boolean) {
    if (env.state.saving) SettingsNote("Saving…", touch)
    env.state.error?.let { error ->
        SettingsNav("Try again", touch, "settings:retry", value = error, leaves = false, onClick = env.onRetry)
    }
}

@Composable
private fun AppearanceSettingsRows(touch: Boolean) {
    val look = appearance()
    if (touch) {
        val device = thisDevice(true)
        SettingsChoice(
            "Theme",
            look.theme,
            AppTheme.entries,
            touch,
            {
                when (it) {
                    AppTheme.System -> "Same as the rest of $device"
                    AppTheme.Light -> "Light"
                    AppTheme.Dark -> "Dark"
                }
            },
            "settings:theme",
            supporting = "Videos always play on black."
        ) { look.theme(it) }
    }
    SettingsToggle(
        "Artwork behind titles",
        look.backdrops,
        touch,
        "settings:backdrops",
        supporting = "The large picture behind a film or show."
    ) { look.backdrops(it) }
    SettingsToggle(
        "Title logos",
        look.logos,
        touch,
        "settings:logos",
        supporting = "Shows a title's own lettering when it has any. Off writes the name out."
    ) { look.logos(it) }
    SettingsToggle(
        "Ticks and counts on posters",
        look.ticks,
        touch,
        "settings:ticks",
        supporting = "Marks what you've watched and how many episodes are left."
    ) { look.ticks(it) }
    SettingsToggle(
        "Less motion",
        look.lessMotion,
        touch,
        "settings:less-motion",
        supporting = "Pages and pictures change at once instead of sliding and fading."
    ) { look.lessMotion(it) }
    SettingsToggle(
        "Theme music",
        look.themeMusic,
        touch,
        "settings:theme-music",
        supporting = "Plays a show's or film's theme quietly on its page, if your server has it."
    ) { look.themeMusic(it) }
    if (!touch) {
        SettingsToggle("Clock", look.clock, touch, "settings:clock") { look.clock(it) }
        TvScreensaverSettingsRows()
    }
}

@Composable
private fun PlaybackSettingsRows(env: SettingsEnv, touch: Boolean) {
    val local = env.state.local
    val tuning = local.tuning
    fun tune(change: (PlaybackTuning) -> PlaybackTuning) = env.onLocal { it.copy(tuning = change(it.tuning)) }
    SettingsHeading("Quality", touch)
    SettingsChoice(
        "At home",
        local.bitrateMbps,
        PlaybackPreferences.BITRATES,
        touch,
        ::bitrateLabel,
        "settings:quality-home",
        supporting = "On the same network as your server.",
        optionSupporting = ::bitrateOptionSupporting
    ) { value -> env.onLocal { it.copy(bitrateMbps = value) } }
    SettingsChoice(
        "Away from home",
        tuning.remoteBitrateMbps,
        PlaybackPreferences.BITRATES,
        touch,
        ::bitrateLabel,
        "settings:quality-away",
        optionSupporting = ::bitrateOptionSupporting
    ) { value -> tune { it.copy(remoteBitrateMbps = value) } }
    if (rememberMobileData()) {
        SettingsChoice(
            "On mobile data",
            tuning.meteredBitrateMbps,
            PlaybackPreferences.BITRATES,
            touch,
            ::bitrateLabel,
            "settings:quality-mobile-data",
            supporting = "Choose a lower number to use less data. Also for a hotspot.",
            optionSupporting = ::bitrateOptionSupporting
        ) { value -> tune { it.copy(meteredBitrateMbps = value) } }
    }
    SettingsToggle(
        "Lower quality when it's slow",
        tuning.autoAdjustQuality,
        touch,
        "settings:auto-quality",
        supporting = "Keeps playing instead of stopping to load."
    ) { value -> tune { it.copy(autoAdjustQuality = value) } }
    SettingsChoice(
        "Music quality",
        local.musicQuality,
        musicQualityOptions.map { it.first },
        touch,
        { if (it == "auto") "Auto" else musicQualityLabel(it) },
        "settings:music-quality",
        optionSupporting = { if (it == "auto") "256 kbps on mobile data" else null }
    ) { value -> env.onLocal { it.copy(musicQuality = value) } }

    SettingsHeading("Controls", touch)
    SettingsChoice("Skip back", tuning.skipBackSeconds, PlaybackTuning.SKIP_SECONDS, touch, ::secondsLabel, "settings:skip-back") { value ->
        tune { it.copy(skipBackSeconds = value) }
    }
    SettingsChoice(
        "Skip forward",
        tuning.skipForwardSeconds,
        PlaybackTuning.SKIP_SECONDS,
        touch,
        ::secondsLabel,
        "settings:skip-forward"
    ) { value -> tune { it.copy(skipForwardSeconds = value) } }
    if (!touch) {
        SettingsChoice(
            "Left and Right buttons",
            tuning.arrows,
            ArrowKeys.entries,
            touch,
            { if (it == ArrowKeys.Skip) "Skip" else "Show controls" },
            "settings:arrows"
        ) { value -> tune { it.copy(arrows = value) } }
    }
    SettingsChoice(
        "Hide controls after",
        tuning.controlsSeconds,
        listOf<Int?>(null) + PlaybackTuning.CONTROLS_SECONDS,
        touch,
        { if (it == null) "Automatic" else secondsLabel(it) },
        "settings:controls-time"
    ) { value -> tune { it.copy(controlsSeconds = value) } }
    SettingsChoice(
        "Usual speed",
        tuning.defaultSpeed,
        PlaybackSpeeds.choices,
        touch,
        { if (it == 1f) "Normal" else "${it.toString().removeSuffix(".0")}×" },
        "settings:speed",
        supporting = "Every film and episode starts at this speed."
    ) { value -> tune { it.copy(defaultSpeed = value) } }

    SettingsHeading("Starting and ending", touch)
    SettingsChoice(
        "Go back a little when resuming",
        tuning.rewindSeconds,
        listOf(0, 5, 10, 15, 30),
        touch,
        { if (it == 0) "Off" else secondsLabel(it) },
        "settings:rewind"
    ) { value -> tune { it.copy(rewindSeconds = value) } }
    SettingsChoice(
        "When the credits start",
        tuning.postCredits,
        PostCredits.entries,
        touch,
        { if (it == PostCredits.KeepScenes) "Play to the end" else "Next episode" },
        "settings:after-credits",
        supporting = if (tuning.postCredits == PostCredits.KeepScenes) {
            "Plays any scenes after the credits before the next episode starts."
        } else {
            "The next episode starts during the credits, unless you cancel it."
        }
    ) { value -> tune { it.copy(postCredits = value) } }
    SettingsChoice(
        "Countdown to the next episode",
        tuning.nextEpisodeCountdownSeconds,
        PlaybackTuning.NEXT_EPISODE_COUNTDOWNS,
        touch,
        { if (it == 0) "Off" else secondsLabel(it) },
        "settings:next-countdown",
        supporting = "Waits for you to choose Play next.".takeIf { tuning.nextEpisodeCountdownSeconds == 0 }
    ) { value -> tune { it.copy(nextEpisodeCountdownSeconds = value) } }
    SettingsChoice(
        "Ask if I'm still watching",
        tuning.stillWatching,
        StillWatching.entries,
        touch,
        ::stillWatchingLabel,
        "settings:still-watching",
        supporting = stillWatchingSupporting(tuning.stillWatching)
    ) { value -> tune { it.copy(stillWatching = value) } }

    SettingsHeading("Skip intros and ads", touch)
    listOf(SegmentType.Intro, SegmentType.Recap, SegmentType.Commercial, SegmentType.Preview, SegmentType.Outro).forEach { type ->
        SettingsChoice(
            segmentTitle(type),
            local.segmentModes[type] ?: SegmentMode.Ask,
            SegmentMode.entries,
            touch,
            ::segmentModeLabel,
            "settings:segment:$type"
        ) { value -> env.onLocal { it.copy(segmentModes = it.segmentModes + (type to value)) } }
    }
}

private fun secondsLabel(value: Int) = "$value seconds"

private fun segmentTitle(type: SegmentType) = when (type) {
    SegmentType.Intro -> "Intros"
    SegmentType.Recap -> "Recaps"
    SegmentType.Commercial -> "Ads"
    SegmentType.Preview -> "Previews"
    else -> "Credits"
}

private fun segmentModeLabel(mode: SegmentMode) = when (mode) {
    SegmentMode.Ask -> "Show a Skip button"
    SegmentMode.Automatic -> "Skip"
    SegmentMode.Off -> "Play"
}

@Composable
private fun SubtitleSettings(env: SettingsEnv, touch: Boolean) {
    val local = env.state.local
    val configuration = env.state.configuration
    val returning = LocalSettingsReturn.current
    val inner = LocalSettingsInnerPage.current
    var look by rememberSaveable { mutableStateOf(false) }
    SettingsNav(
        "Subtitle size and look",
        touch,
        "settings:subtitle-look",
        value = "${subtitleSizeLabel(local.subtitleSize)} size, " +
            "${subtitleBackgroundLabel(local.subtitleBackground).lowercase()} background"
    ) { if (inner != null) inner(SUBTITLE_APPEARANCE) else look = true }
    if (look) {
        AdvancedPlaybackSettings(SUBTITLE_APPEARANCE, local, touch, env.onLocal, onClose = {
            look = false
            returning?.back()
        })
    }
    SettingsHeading("Languages", touch)
    if (touch) SettingsNote("These follow your account to every Jellyfin app.", touch)
    val ready = !env.state.loading && !env.state.saving && configuration != null
    val loaded = { text: String -> if (configuration == null) "Loading…" else text }
    val spoken = preferenceLanguageOption(configuration?.audioLanguage)
    val written = preferenceLanguageOption(configuration?.subtitleLanguage)
    SettingsChoice(
        "Spoken language",
        spoken,
        preferenceLanguageChoices(spoken),
        touch,
        { loaded(preferenceLanguageLabel(it)) },
        "settings:audio-language",
        enabled = ready
    ) { env.onServer("AudioLanguagePreference", it) }
    SettingsChoice(
        "Subtitle language",
        written,
        preferenceLanguageChoices(written),
        touch,
        { loaded(preferenceLanguageLabel(it)) },
        "settings:subtitle-language",
        enabled = ready
    ) { env.onServer("SubtitleLanguagePreference", it) }
    SettingsChoice(
        "Show subtitles",
        configuration?.subtitleMode ?: "Default",
        subtitleModes,
        touch,
        { loaded(subtitleModeLabel(it)) },
        "settings:subtitle-mode",
        optionSupporting = ::subtitleModeNote,
        enabled = ready
    ) { env.onServer("SubtitleMode", it) }
    SettingsToggle(
        "Use the file's main audio",
        configuration?.playDefaultAudioTrack ?: true,
        touch,
        "settings:file-audio",
        supporting = "Off looks for your spoken language first.",
        enabled = ready
    ) { env.onSwitch("PlayDefaultAudioTrack", it) }
    SettingsToggle(
        "Remember the audio I pick",
        configuration?.rememberAudioSelections ?: true,
        touch,
        "settings:remember-audio",
        supporting = "For the title, and for a show's next episodes.",
        enabled = ready
    ) { env.onSwitch("RememberAudioSelections", it) }
    SettingsToggle(
        "Remember the subtitles I pick",
        configuration?.rememberSubtitleSelections ?: true,
        touch,
        "settings:remember-subtitles",
        supporting = "For the title, and for a show's next episodes.",
        enabled = ready
    ) { env.onSwitch("RememberSubtitleSelections", it) }
    ServerProblem(env, touch)
    SettingsHeading("Subtitles that can't be shown here", touch)
    SettingsChoice(
        "Draw subtitles into the video",
        local.tuning.subtitleBurnIn,
        SubtitleBurnIn.entries,
        touch,
        ::burnLabel,
        "settings:burn-in",
        supporting = burnConsequence(local.tuning.subtitleBurnIn)
    ) { value -> env.onLocal { it.copy(tuning = it.tuning.copy(subtitleBurnIn = value)) } }
}

/** The server's five answers to when subtitles show, in the words a viewer would use. */
internal fun subtitleModeLabel(mode: String) = when (mode) {
    "Default" -> "As the file says"
    "Always" -> "Always"
    "OnlyForced" -> "Only foreign parts"
    "None" -> "Never"
    "Smart" -> "When I don't speak it"
    else -> mode
}

internal fun subtitleModeNote(mode: String): String? = when (mode) {
    "Default" -> "Subtitles the file marks to show by themselves."
    "OnlyForced" -> "Only the lines the film expects you to need."
    "Smart" -> "When the sound isn't in your spoken language."
    else -> null
}

@Composable
private fun SoundSettings(env: SettingsEnv, touch: Boolean) {
    val local = env.state.local
    val tuning = local.tuning
    val supported = env.supportedPassthrough
    fun tune(change: (PlaybackTuning) -> PlaybackTuning) = env.onLocal { it.copy(tuning = change(it.tuning)) }
    SettingsHeading("Sound", touch)
    SettingsChoice(
        "Speakers",
        tuning.maxAudioChannels,
        listOf(null, 2, 6, 8),
        touch,
        ::audioChannelLabel,
        "settings:speakers",
        supporting = "Automatic uses every speaker you have connected."
    ) { value -> tune { it.copy(maxAudioChannels = value) } }
    SettingsToggle(
        "Mix everything to stereo",
        tuning.downmix,
        touch,
        "settings:downmix",
        supporting = "For two speakers or headphones."
    ) { value -> tune { it.copy(downmix = value) } }
    if (tuning.downmix) {
        SettingsChoice(
            "Stereo volume",
            tuning.downmixBoostDb,
            PlaybackTuning.DOWNMIX_BOOSTS,
            touch,
            {
                when (it) {
                    0 -> "Normal"
                    3 -> "Louder"
                    6 -> "Much louder"
                    else -> "Loudest"
                }
            },
            "settings:downmix-volume",
            supporting = "Films mixed down from many speakers can come out quiet."
        ) { value -> tune { it.copy(downmixBoostDb = value) } }
    }
    SettingsChoice(
        "Dialogue boost",
        tuning.dialogueBoost,
        DialogueBoostMode.entries,
        touch,
        ::dialogueBoostLabel,
        "settings:dialogue-boost",
        supporting = "Clearer speech, and loud and quiet parts closer together. Works when this device decodes the sound.",
        optionSupporting = {
            when (it) {
                DialogueBoostMode.Off -> null
                DialogueBoostMode.Dialogue -> "Lifts voices above music and effects."
                DialogueBoostMode.Night -> "Evens out loud and quiet parts for late evenings."
            }
        }
    ) { value -> tune { it.copy(dialogueBoost = value) } }
    val status = PlaybackSettingsPresentation.passthroughSummary(
        local.passthrough,
        supported,
        checking = env.checkingAudio,
        downmix = tuning.downmix
    )
    SettingsToggle(
        "Let a receiver decode the sound",
        local.passthrough,
        touch,
        "settings:passthrough",
        supporting = "$status For Dolby and DTS on a receiver or soundbar."
    ) { value -> env.onLocal { it.copy(passthrough = value) } }
    PassthroughEncoding.entries.filter { it in supported }.forEach { format ->
        SettingsToggle(
            passthroughLabel(format),
            format !in tuning.disabledPassthrough,
            touch,
            "settings:format:$format",
            enabled = PlaybackSettingsPresentation.canConfigurePassthrough(local.passthrough, tuning.downmix, true)
        ) { on -> tune { it.copy(disabledPassthrough = if (on) it.disabledPassthrough - format else it.disabledPassthrough + format) } }
    }

    SettingsHeading("Picture", touch)
    SettingsToggle(
        "Match the film's frame rate",
        tuning.matchFrameRate,
        touch,
        "settings:frame-rate",
        supporting = "Smoother motion. The screen may go black for a moment when a video starts."
    ) { value -> tune { it.copy(matchFrameRate = value) } }
    SettingsChoice(
        "HDR",
        tuning.hdr,
        CapabilityOverride.entries,
        touch,
        ::capabilityLabel,
        "settings:hdr",
        supporting = capabilityConsequence(tuning.hdr, hdr = true),
        optionSupporting = { capabilityConsequence(it, hdr = true) }
    ) { value -> tune { it.copy(hdr = value) } }
    SettingsChoice(
        "Dolby Vision",
        tuning.dolbyVision,
        CapabilityOverride.entries,
        touch,
        ::capabilityLabel,
        "settings:dolby-vision",
        supporting = capabilityConsequence(tuning.dolbyVision, hdr = false),
        optionSupporting = { capabilityConsequence(it, hdr = false) }
    ) { value -> tune { it.copy(dolbyVision = value) } }
    SettingsToggle(
        "Prefer Dolby Vision over HDR10+",
        tuning.preferDolbyVision,
        touch,
        "settings:prefer-dolby-vision",
        supporting = "When a video has both."
    ) { value -> tune { it.copy(preferDolbyVision = value) } }
}

/**
 * Whether the mobile data limit means anything here: the device has a mobile connection, or it is on a metered one now (a
 * phone's hotspot), where that limit is the one in force.
 */
@Composable
private fun rememberMobileData(): Boolean {
    val context = LocalContext.current
    return remember(context) {
        context.packageManager.hasSystemFeature(android.content.pm.PackageManager.FEATURE_TELEPHONY) ||
            context.getSystemService(android.net.ConnectivityManager::class.java)?.isActiveNetworkMetered == true
    }
}

@Composable
private fun DownloadSettings(env: SettingsEnv, touch: Boolean) {
    val thisDevice = thisDevice(touch).removePrefix("this ").let { "This $it" }
    val account = env.downloads ?: return
    val engine = remember { org.koin.mp.KoinPlatform.getKoinOrNull()?.getOrNull<OfflineEngine>() } ?: return
    val view = rememberOfflineDownloads(account) { _, _ -> }
    val manifest = view.library.manifest
    if (view.library.recoverable) {
        SettingsNote(OFFLINE_RECOVERABLE_TEXT, touch)
        return
    }
    val place by engine.place.collectAsState()
    val scope = rememberCoroutineScope()
    var placeFailed by remember { mutableStateOf(false) }
    val cards = remember(view.network) { engine.files.mountedCards() }
    SettingsToggle(
        if (touch) "Download over Wi-Fi only" else "Download over Wi-Fi or Ethernet only",
        manifest.wifiOnly,
        touch,
        "settings:downloads-wifi",
        supporting = if (touch) "Off also uses mobile data." else "Off also uses a phone's hotspot."
    ) { view.controller.setWifiOnly(it) }
    if (cards.isNotEmpty()) {
        SettingsChoice(
            "Save new downloads on",
            place,
            listOf<java.io.File?>(null) + cards,
            touch,
            {
                when {
                    it == null -> thisDevice
                    touch -> "SD card"
                    else -> "Other storage"
                }
            },
            "settings:downloads-place",
            supporting = "What's already saved stays where it is."
        ) { chosen -> scope.launch { placeFailed = !engine.savePlace(chosen) } }
        if (placeFailed) SettingsNote("That couldn't be saved. Free up some space and try again.", touch)
    }
    val room = offlineCapSteps(android.os.StatFs((place ?: requireNotNull(engine.files.root.parentFile)).path).totalBytes)
    SettingsChoice(
        "Most space downloads may use",
        manifest.budget.capBytes,
        offlineCapChoices(room, manifest.budget.capBytes),
        touch,
        { if (it == null) "Not set" else offlineBytes(it) },
        "settings:downloads-limit",
        supporting = if (manifest.budget.usedBytes == 0L) "Nothing saved yet." else "${offlineBytes(manifest.budget.usedBytes)} used now."
    ) { if (it != null) view.controller.setCap(it) }
    SettingsNav(
        "Make room",
        touch,
        "settings:downloads-room",
        supporting = "Remove what you've watched, or everything.",
        onClick = env.onStorage
    )
}

@Composable
private fun DeviceSettings(env: SettingsEnv, touch: Boolean) {
    val local = env.state.local
    val returning = LocalSettingsReturn.current
    val context = LocalContext.current
    val choices = remember(context) { DeviceChoices(context) }
    var name by remember { mutableStateOf(deviceDisplayName(context)) }
    var naming by rememberSaveable { mutableStateOf(false) }
    SettingsNav(
        "Name of ${thisDevice(touch)}",
        touch,
        "settings:device-name",
        value = name,
        supporting = "What other devices and your server see.",
        leaves = false
    ) { naming = true }
    if (naming) {
        DeviceNameDialog(name, touch, { naming = false }) { typed ->
            choices.name = typed.takeUnless { it.trim() == systemDeviceName(context) }
            name = deviceDisplayName(context)
        }
    }
    if (!touch && remember(context) { supportsWatchNext(context) }) {
        var launcher by remember { mutableStateOf(choices.launcher) }
        SettingsChoice(
            "On the TV's home screen",
            launcher,
            LauncherTitles.entries,
            touch,
            {
                when (it) {
                    LauncherTitles.WatchingAndNext -> "Continue and Next up"
                    LauncherTitles.Watching -> "Continue watching"
                    LauncherTitles.Nothing -> "Nothing"
                }
            },
            "settings:launcher"
        ) {
            launcher = it
            choices.launcher = it
            (context.applicationContext as? PictureshowApplication)?.refreshWatchNext()
        }
    }
    SettingsChoice(
        "Who can control ${thisDevice(touch)}",
        local.remoteReceiver,
        listOf("same-viewer", "server-allowed", "off"),
        touch,
        {
            when (it) {
                "off" -> "Nobody"
                "server-allowed" -> "Anyone on the server"
                else -> "Only me"
            }
        },
        "settings:phone-remote",
        supporting = "From Pictureshow or Jellyfin on another device.",
        optionSupporting = { if (it == "server-allowed") "People your server lets control other devices." else null }
    ) { value -> env.onLocal { it.copy(remoteReceiver = value) } }
    env.castEnabled?.let { on ->
        SettingsToggle(
            "Google Cast",
            on,
            touch,
            "settings:google-cast",
            supporting = if (env.onUpdateServices != null) {
                "Google Cast can't run until Google Play services is updated. This setting applies after that."
            } else {
                "Shows your Cast devices when you choose where to play."
            },
            change = env.onCastEnabled
        )
        env.onUpdateServices?.let { SettingsNav("Update Google Play services", touch, "settings:update-play-services", onClick = it) }
    }
    env.seerrUser?.let { name ->
        SettingsNav(
            stringResource(R.string.seerr_settings_title),
            touch,
            "settings:seerr",
            value = if (name.isEmpty()) stringResource(R.string.seerr_settings_off) else stringResource(R.string.seerr_settings_on, name),
            onClick = env.onSeerr
        )
    }
    // SET-24: only a server admin sees seek previews; the row appears once the server says so.
    val previews = if (touch) null else rememberSeekPreviewModel()
    val previewState = previews?.let { it.state.collectAsStateWithLifecycle().value }
    var showPreviews by rememberSaveable { mutableStateOf(false) }
    if (previews != null && previewState?.server?.admin == true) {
        SettingsHeading("Your server", touch)
        SettingsNav("Seek previews", touch, "settings:seek-previews", value = seekPreviewSummary(previewState)) { showPreviews = true }
        if (showPreviews) {
            TvSeekPreviewPanel(previews, onClose = {
                showPreviews = false
                returning?.back()
            })
        }
    }
}

@Composable
private fun HelpSettings(env: SettingsEnv, touch: Boolean) {
    val local = env.state.local
    val returning = LocalSettingsReturn.current
    val inner = LocalSettingsInnerPage.current
    var trouble by rememberSaveable { mutableStateOf(false) }
    SettingsNav(
        TROUBLESHOOTING,
        touch,
        "settings:troubleshooting",
        supporting = "Try these when a video won't play, stutters or has no sound."
    ) { if (inner != null) inner(TROUBLESHOOTING) else trouble = true }
    if (trouble) {
        AdvancedPlaybackSettings(TROUBLESHOOTING, local, touch, env.onLocal, onClose = {
            trouble = false
            returning?.back()
        })
    }
    SettingsToggle(
        "Say when a video is converted",
        local.conversionNotice,
        touch,
        "settings:conversion-notice",
        supporting = "A short note when your server has to change a video or a song for ${thisDevice(touch)}, and how to avoid it."
    ) { value -> env.onLocal { it.copy(conversionNotice = value) } }
    SettingsNav(
        "What ${thisDevice(touch)} can play",
        touch,
        "settings:this-tv",
        supporting = "A report to share when you ask for help.",
        onClick = env.onThisDevice
    )
    SettingsNav(stringResource(R.string.supporter_title), touch, "settings:supporter", onClick = env.onSupport)
    SettingsNav("About Pictureshow", touch, "settings:about", value = "Version ${BuildConfig.VERSION_NAME}", onClick = env.onAbout)
}

/** SET-34: the rows of [TROUBLESHOOTING]. */
@Composable
internal fun TroubleshootingRows(
    local: PlaybackPreferences,
    touch: Boolean,
    firstRow: Modifier,
    onLocal: ((PlaybackPreferences) -> PlaybackPreferences) -> Unit
) {
    val tuning = local.tuning
    // PLAY-60: where the second player didn't load, only Automatic is offered and the row says why.
    val available = MpvAvailability.available
    val help = stringResource(R.string.engine_automatic_supporting)
    val mpvHelp = stringResource(R.string.engine_mpv_supporting)
    val automatic = stringResource(R.string.engine_automatic)
    val mpv = stringResource(R.string.engine_mpv)
    SettingsChoice(
        stringResource(R.string.engine_title),
        if (available) tuning.engine else PlaybackEngineChoice.Automatic,
        if (available) PlaybackEngineChoice.entries else listOf(PlaybackEngineChoice.Automatic),
        touch,
        { if (it == PlaybackEngineChoice.Mpv) mpv else automatic },
        "settings:engine",
        firstRow,
        supporting = when {
            !available -> stringResource(R.string.engine_unavailable)
            tuning.engine == PlaybackEngineChoice.Mpv -> mpvHelp
            else -> help
        },
        optionSupporting = { if (it == PlaybackEngineChoice.Mpv) mpvHelp else help }
    ) { value -> onLocal { it.copy(tuning = it.tuning.copy(engine = value)) } }
    fun tune(change: (PlaybackTuning) -> PlaybackTuning) = onLocal { it.copy(tuning = change(it.tuning)) }
    SettingsToggle(
        "Play files as they are",
        tuning.playOriginals,
        touch,
        "settings:play-originals",
        supporting = "Off asks your server to repack every video first."
    ) { value -> tune { it.copy(playOriginals = value) } }
    SettingsChoice(
        "Convert on the server",
        tuning.convert,
        ConvertVideo.entries,
        touch,
        {
            when (it) {
                ConvertVideo.WhenNeeded -> "Only when needed"
                ConvertVideo.FourK -> "4K videos"
                ConvertVideo.Av1 -> "AV1 videos"
                ConvertVideo.FourKAndAv1 -> "4K and AV1 videos"
                ConvertVideo.Everything -> "Every video"
            }
        },
        "settings:convert",
        supporting = "For videos that stutter here. It makes your server work harder.",
        optionSupporting = { if (it.fourK) "4K plays in Full HD." else null }
    ) { value -> tune { it.copy(convert = value) } }
    SettingsChoice(
        "Convert to",
        tuning.convertedFormat,
        ConvertedFormat.entries,
        touch,
        {
            when (it) {
                ConvertedFormat.Automatic -> "Automatic"
                ConvertedFormat.H264 -> "H.264"
                ConvertedFormat.Hevc -> "HEVC"
            }
        },
        "settings:convert-to",
        optionSupporting = {
            when (it) {
                ConvertedFormat.Automatic -> null
                ConvertedFormat.H264 -> "Works almost everywhere."
                ConvertedFormat.Hevc -> "Looks better on a slow connection, if your server can make it."
            }
        }
    ) { value -> tune { it.copy(convertedFormat = value) } }
    SettingsChoice(
        "Picture decoding",
        tuning.decoder,
        DecoderChoice.entries,
        touch,
        { if (it == DecoderChoice.Software) "Software" else "Automatic" },
        "settings:decoder",
        supporting = "Software can fix a green or broken picture. 4K may be too much for it."
    ) { value -> tune { it.copy(decoder = value) } }
    SettingsChoice(
        "Loading ahead",
        tuning.buffer,
        BufferChoice.entries,
        touch,
        { if (it == BufferChoice.Longer) "Longer" else "Automatic" },
        "settings:buffer",
        supporting = "Longer waits a few seconds more before playing, then rides out a connection that drops."
    ) { value -> tune { it.copy(buffer = value) } }
}
