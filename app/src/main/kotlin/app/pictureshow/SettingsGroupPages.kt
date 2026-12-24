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
import app.pictureshow.core.tr
import app.pictureshow.core.trIn
import app.pictureshow.core.trn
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

/** The sentence for this kind of device. Three whole ones, because other languages bend "this TV" to fit its place. */
@Composable
internal fun onThisDevice(touch: Boolean, tv: String, phone: String, tablet: String): String = when {
    !touch -> tv
    isTablet(LocalConfiguration.current.smallestScreenWidthDp) -> tablet
    else -> phone
}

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
        SettingsNote(
            account.server?.let { tr("Signed in as {user} on {server}", "user" to account.user, "server" to it) }
                ?: tr("Signed in as {user}", "user" to account.user),
            touch
        )
    }
    SettingsNav(tr("Switch user"), touch, "settings:switch-user", enabled = !env.signingOut, onClick = env.onSwitchUser)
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
            tr("Approve a TV sign-in"),
            touch,
            "settings:approve-sign-in",
            supporting = tr("Enter the code a TV shows to sign it in as you"),
            onClick = it
        )
    }
    if (account != null && account.address.isNotEmpty()) {
        SettingsNav(
            tr("Your server"),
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
            if (env.signingOut) tr("Signing out…") else tr("Sign out"),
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
        text = {
            val tablet = isTablet(LocalConfiguration.current.smallestScreenWidthDp)
            androidx.compose.material3.Text(signOutConsequence(if (tablet) "tablet" else "phone"))
        },
        confirmButton = {
            TextButton(onClick = onConfirm, modifier = Modifier.heightIn(min = 48.dp).testTag("sign-out:confirm-button")) {
                androidx.compose.material3.Text(tr("Sign out"))
            }
        },
        dismissButton = {
            TextButton(onClick = onCancel, modifier = Modifier.heightIn(min = 48.dp)) { androidx.compose.material3.Text(tr("Cancel")) }
        }
    )
}

@Composable
private fun HomeSettings(env: SettingsEnv, touch: Boolean) {
    env.onEditHome?.let {
        SettingsNav(tr("Edit Home"), touch, "settings:edit-home", supporting = tr("Choose the rows on Home and their order."), onClick = it)
    }
    val home = env.home
    if (home == null) {
        SettingsNote(tr("Reading your Home…"), touch)
        return
    }
    SettingsToggle(
        tr("Separate Next up row"),
        !home.mergeWatching,
        touch,
        "settings:separate-next-up",
        supporting = separateNextUpSummary(!home.mergeWatching)
    ) { value -> env.onHome { it.copy(mergeWatching = !value) } }
    val look = appearance()
    SettingsChoice(
        tr("Open libraries on"),
        look.libraryOpens,
        LibraryOpens.entries,
        touch,
        {
            when (it) {
                LibraryOpens.Recommended -> tr("Recommended")
                LibraryOpens.All -> tr("All titles")
                LibraryOpens.LastUsed -> tr("Where I left it")
            }
        },
        "settings:library-opens"
    ) { look.libraryOpens(it) }
    SettingsChoice(
        tr("Drop shows from Next up"),
        home.nextUp.days,
        NextUpRule.DAYS,
        touch,
        ::nextUpDaysLabel,
        "settings:next-up-days",
        supporting = tr("Clears out shows you gave up on. Watch one again and it comes back.")
    ) { value -> env.onHome { it.copy(nextUp = it.nextUp.copy(days = value)) } }
    SettingsToggle(
        tr("Next up for shows you watch again"),
        home.nextUp.rewatches,
        touch,
        "settings:rewatches",
        supporting = tr("Offers the next episode of a show you've finished and started over.")
    ) { value -> env.onHome { it.copy(nextUp = it.nextUp.copy(rewatches = value)) } }
    val configuration = env.state.configuration
    val ready = configuration != null && !env.state.loading && !env.state.saving
    SettingsToggle(
        tr("Hide watched from Latest"),
        configuration?.hidePlayedInLatest ?: true,
        touch,
        "settings:hide-watched-latest",
        supporting = tr("In every Jellyfin app you use."),
        enabled = ready
    ) { env.onSwitch("HidePlayedInLatest", it) }
    SettingsToggle(
        tr("Show missing episodes"),
        configuration?.displayMissingEpisodes ?: false,
        touch,
        "settings:missing-episodes",
        supporting = tr("Lists the episodes your server doesn't have yet."),
        enabled = ready
    ) { env.onSwitch("DisplayMissingEpisodes", it) }
    ServerProblem(env, touch)
}

private fun nextUpDaysLabel(days: Int?) = when (days) {
    null -> tr("Never")
    365 -> tr("After a year without watching")
    else -> trn(days / 30, "After a month without watching", "After {n} months without watching")
}

/** A choice kept on the server that couldn't be read or saved. */
@Composable
private fun ServerProblem(env: SettingsEnv, touch: Boolean) {
    if (env.state.saving) SettingsNote(tr("Saving…"), touch)
    env.state.error?.let { error ->
        SettingsNav(tr("Try again"), touch, "settings:retry", value = error, leaves = false, onClick = env.onRetry)
    }
}

/** Not shown while English is the only language there is. */
@Composable
private fun LanguageSetting(touch: Boolean) {
    val context = LocalContext.current
    val activity = androidx.activity.compose.LocalActivity.current
    val languages = remember { AppLanguage.spoken(context) }
    if (languages.size < 2) return
    val sameAsDevice = onThisDevice(
        touch,
        tr("Same as the rest of this TV"),
        tr("Same as the rest of this phone"),
        tr("Same as the rest of this tablet")
    )
    SettingsChoice(
        tr("Language"),
        remember { AppLanguage.chosen(context) },
        listOf(null) + languages,
        touch,
        { it?.let(AppLanguage::name) ?: sameAsDevice },
        "settings:language"
    ) { picked ->
        AppLanguage.choose(context, picked)
        if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.TIRAMISU) activity?.recreate()
    }
}

@Composable
private fun AppearanceSettingsRows(touch: Boolean) {
    val look = appearance()
    if (touch) {
        val sameAsDevice =
            onThisDevice(
                touch,
                tr("Same as the rest of this TV"),
                tr("Same as the rest of this phone"),
                tr("Same as the rest of this tablet")
            )
        SettingsChoice(
            tr("Theme"),
            look.theme,
            AppTheme.entries,
            touch,
            {
                when (it) {
                    AppTheme.System -> sameAsDevice
                    AppTheme.Light -> tr("Light")
                    AppTheme.Dark -> tr("Dark")
                }
            },
            "settings:theme",
            supporting = tr("Videos always play on black.")
        ) { look.theme(it) }
    }
    LanguageSetting(touch)
    SettingsToggle(
        tr("Artwork behind titles"),
        look.backdrops,
        touch,
        "settings:backdrops",
        supporting = tr("The large picture behind a film or show.")
    ) { look.backdrops(it) }
    SettingsToggle(
        tr("Title logos"),
        look.logos,
        touch,
        "settings:logos",
        supporting = tr("Shows a title's own lettering when it has any. Off writes the name out.")
    ) { look.logos(it) }
    SettingsToggle(
        tr("Ticks and counts on posters"),
        look.ticks,
        touch,
        "settings:ticks",
        supporting = tr("Marks what you've watched and how many episodes are left.")
    ) { look.ticks(it) }
    SettingsToggle(
        tr("Less motion"),
        look.lessMotion,
        touch,
        "settings:less-motion",
        supporting = tr("Pages and pictures change at once instead of sliding and fading.")
    ) { look.lessMotion(it) }
    SettingsToggle(
        tr("Theme music"),
        look.themeMusic,
        touch,
        "settings:theme-music",
        supporting = tr("Plays a show's or film's theme quietly on its page, if your server has it.")
    ) { look.themeMusic(it) }
    if (!touch) {
        SettingsToggle(tr("Clock"), look.clock, touch, "settings:clock") { look.clock(it) }
        TvScreensaverSettingsRows()
    }
}

@Composable
private fun PlaybackSettingsRows(env: SettingsEnv, touch: Boolean) {
    val local = env.state.local
    val tuning = local.tuning
    fun tune(change: (PlaybackTuning) -> PlaybackTuning) = env.onLocal { it.copy(tuning = change(it.tuning)) }
    SettingsHeading(tr("Quality"), touch)
    SettingsChoice(
        tr("At home"),
        local.bitrateMbps,
        PlaybackPreferences.BITRATES,
        touch,
        ::bitrateLabel,
        "settings:quality-home",
        supporting = tr("On the same network as your server."),
        optionSupporting = ::bitrateOptionSupporting
    ) { value -> env.onLocal { it.copy(bitrateMbps = value) } }
    SettingsChoice(
        tr("Away from home"),
        tuning.remoteBitrateMbps,
        PlaybackPreferences.BITRATES,
        touch,
        ::bitrateLabel,
        "settings:quality-away",
        optionSupporting = ::bitrateOptionSupporting
    ) { value -> tune { it.copy(remoteBitrateMbps = value) } }
    if (rememberMobileData()) {
        SettingsChoice(
            tr("On mobile data"),
            tuning.meteredBitrateMbps,
            PlaybackPreferences.BITRATES,
            touch,
            ::bitrateLabel,
            "settings:quality-mobile-data",
            supporting = tr("Choose a lower number to use less data. Also for a hotspot."),
            optionSupporting = ::bitrateOptionSupporting
        ) { value -> tune { it.copy(meteredBitrateMbps = value) } }
    }
    SettingsToggle(
        tr("Lower quality when it's slow"),
        tuning.autoAdjustQuality,
        touch,
        "settings:auto-quality",
        supporting = tr("Keeps playing instead of stopping to load.")
    ) { value -> tune { it.copy(autoAdjustQuality = value) } }
    SettingsChoice(
        tr("Music quality"),
        local.musicQuality,
        musicQualityOptions.map { it.first },
        touch,
        { if (it == "auto") tr("Auto") else musicQualityLabel(it) },
        "settings:music-quality",
        optionSupporting = { if (it == "auto") tr("256 kbps on mobile data") else null }
    ) { value -> env.onLocal { it.copy(musicQuality = value) } }

    SettingsHeading(tr("Controls"), touch)
    SettingsChoice(
        tr("Skip back"),
        tuning.skipBackSeconds,
        PlaybackTuning.SKIP_SECONDS,
        touch,
        ::secondsLabel,
        "settings:skip-back"
    ) { value ->
        tune { it.copy(skipBackSeconds = value) }
    }
    SettingsChoice(
        tr("Skip forward"),
        tuning.skipForwardSeconds,
        PlaybackTuning.SKIP_SECONDS,
        touch,
        ::secondsLabel,
        "settings:skip-forward"
    ) { value -> tune { it.copy(skipForwardSeconds = value) } }
    if (!touch) {
        SettingsChoice(
            tr("Left and Right buttons"),
            tuning.arrows,
            ArrowKeys.entries,
            touch,
            { if (it == ArrowKeys.Skip) tr("Skip") else tr("Show controls") },
            "settings:arrows"
        ) { value -> tune { it.copy(arrows = value) } }
    }
    SettingsChoice(
        tr("Hide controls after"),
        tuning.controlsSeconds,
        listOf<Int?>(null) + PlaybackTuning.CONTROLS_SECONDS,
        touch,
        { if (it == null) tr("Automatic") else secondsLabel(it) },
        "settings:controls-time"
    ) { value -> tune { it.copy(controlsSeconds = value) } }
    SettingsChoice(
        tr("Usual speed"),
        tuning.defaultSpeed,
        PlaybackSpeeds.choices,
        touch,
        { if (it == 1f) trIn("speed", "Normal") else tr("{speed}×", "speed" to it.toString().removeSuffix(".0")) },
        "settings:speed",
        supporting = tr("Every film and episode starts at this speed.")
    ) { value -> tune { it.copy(defaultSpeed = value) } }

    SettingsHeading(tr("Starting and ending"), touch)
    SettingsChoice(
        tr("Go back a little when resuming"),
        tuning.rewindSeconds,
        listOf(0, 5, 10, 15, 30),
        touch,
        { if (it == 0) tr("Off") else secondsLabel(it) },
        "settings:rewind"
    ) { value -> tune { it.copy(rewindSeconds = value) } }
    SettingsChoice(
        tr("When the credits start"),
        tuning.postCredits,
        PostCredits.entries,
        touch,
        { if (it == PostCredits.KeepScenes) tr("Play to the end") else tr("Next episode") },
        "settings:after-credits",
        supporting = if (tuning.postCredits == PostCredits.KeepScenes) {
            tr("Plays any scenes after the credits before the next episode starts.")
        } else {
            tr("The next episode starts during the credits, unless you cancel it.")
        }
    ) { value -> tune { it.copy(postCredits = value) } }
    SettingsChoice(
        tr("Countdown to the next episode"),
        tuning.nextEpisodeCountdownSeconds,
        PlaybackTuning.NEXT_EPISODE_COUNTDOWNS,
        touch,
        { if (it == 0) tr("Off") else secondsLabel(it) },
        "settings:next-countdown",
        supporting = tr("Waits for you to choose Play next.").takeIf { tuning.nextEpisodeCountdownSeconds == 0 }
    ) { value -> tune { it.copy(nextEpisodeCountdownSeconds = value) } }
    SettingsChoice(
        tr("Ask if I'm still watching"),
        tuning.stillWatching,
        StillWatching.entries,
        touch,
        ::stillWatchingLabel,
        "settings:still-watching",
        supporting = stillWatchingSupporting(tuning.stillWatching)
    ) { value -> tune { it.copy(stillWatching = value) } }

    SettingsHeading(tr("Skip intros and ads"), touch)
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

private fun secondsLabel(value: Int) = trn(value, "{n} second", "{n} seconds")

private fun segmentTitle(type: SegmentType) = when (type) {
    SegmentType.Intro -> tr("Intros")
    SegmentType.Recap -> tr("Recaps")
    SegmentType.Commercial -> tr("Ads")
    SegmentType.Preview -> tr("Previews")
    else -> tr("Credits")
}

private fun segmentModeLabel(mode: SegmentMode) = when (mode) {
    SegmentMode.Ask -> tr("Show a Skip button")
    SegmentMode.Automatic -> tr("Skip")
    SegmentMode.Off -> tr("Play")
}

@Composable
private fun SubtitleSettings(env: SettingsEnv, touch: Boolean) {
    val local = env.state.local
    val configuration = env.state.configuration
    val returning = LocalSettingsReturn.current
    val inner = LocalSettingsInnerPage.current
    var look by rememberSaveable { mutableStateOf(false) }
    SettingsNav(
        SettingsPage.SubtitleLook.title,
        touch,
        "settings:subtitle-look",
        value = subtitleLookSummary(local)
    ) { if (inner != null) inner(SettingsPage.SubtitleLook) else look = true }
    if (look) {
        AdvancedPlaybackSettings(SettingsPage.SubtitleLook, local, touch, env.onLocal, onClose = {
            look = false
            returning?.back()
        })
    }
    SettingsHeading(tr("Languages"), touch)
    if (touch) SettingsNote(tr("These follow your account to every Jellyfin app."), touch)
    val ready = !env.state.loading && !env.state.saving && configuration != null
    val loaded = { text: String -> if (configuration == null) tr("Loading…") else text }
    val spoken = preferenceLanguageOption(configuration?.audioLanguage)
    val written = preferenceLanguageOption(configuration?.subtitleLanguage)
    SettingsChoice(
        tr("Spoken language"),
        spoken,
        preferenceLanguageChoices(spoken),
        touch,
        { loaded(preferenceLanguageLabel(it)) },
        "settings:audio-language",
        enabled = ready
    ) { env.onServer("AudioLanguagePreference", it) }
    SettingsChoice(
        tr("Subtitle language"),
        written,
        preferenceLanguageChoices(written),
        touch,
        { loaded(preferenceLanguageLabel(it)) },
        "settings:subtitle-language",
        enabled = ready
    ) { env.onServer("SubtitleLanguagePreference", it) }
    SettingsChoice(
        tr("Show subtitles"),
        configuration?.subtitleMode ?: subtitleModes.first(),
        subtitleModes,
        touch,
        { loaded(subtitleModeLabel(it)) },
        "settings:subtitle-mode",
        optionSupporting = ::subtitleModeNote,
        enabled = ready
    ) { env.onServer("SubtitleMode", it) }
    SettingsToggle(
        tr("Use the file's main audio"),
        configuration?.playDefaultAudioTrack ?: true,
        touch,
        "settings:file-audio",
        supporting = tr("Off looks for your spoken language first."),
        enabled = ready
    ) { env.onSwitch("PlayDefaultAudioTrack", it) }
    SettingsToggle(
        tr("Remember the audio I pick"),
        configuration?.rememberAudioSelections ?: true,
        touch,
        "settings:remember-audio",
        supporting = tr("For the title, and for a show's next episodes."),
        enabled = ready
    ) { env.onSwitch("RememberAudioSelections", it) }
    SettingsToggle(
        tr("Remember the subtitles I pick"),
        configuration?.rememberSubtitleSelections ?: true,
        touch,
        "settings:remember-subtitles",
        supporting = tr("For the title, and for a show's next episodes."),
        enabled = ready
    ) { env.onSwitch("RememberSubtitleSelections", it) }
    ServerProblem(env, touch)
    SettingsHeading(tr("Subtitles that can't be shown here"), touch)
    SettingsChoice(
        tr("Draw subtitles into the video"),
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
    "Default" -> tr("As the file says")
    "Always" -> tr("Always")
    "OnlyForced" -> tr("Only foreign parts")
    "None" -> tr("Never")
    "Smart" -> tr("When I don't speak it")
    else -> mode
}

internal fun subtitleModeNote(mode: String): String? = when (mode) {
    "Default" -> tr("Subtitles the file marks to show by themselves.")
    "OnlyForced" -> tr("Only the lines the film expects you to need.")
    "Smart" -> tr("When the sound isn't in your spoken language.")
    else -> null
}

@Composable
private fun SoundSettings(env: SettingsEnv, touch: Boolean) {
    val local = env.state.local
    val tuning = local.tuning
    val supported = env.supportedPassthrough
    fun tune(change: (PlaybackTuning) -> PlaybackTuning) = env.onLocal { it.copy(tuning = change(it.tuning)) }
    SettingsHeading(tr("Sound"), touch)
    SettingsChoice(
        tr("Speakers"),
        tuning.maxAudioChannels,
        listOf(null, 2, 6, 8),
        touch,
        ::audioChannelLabel,
        "settings:speakers",
        supporting = tr("Automatic uses every speaker you have connected.")
    ) { value -> tune { it.copy(maxAudioChannels = value) } }
    SettingsToggle(
        tr("Mix everything to stereo"),
        tuning.downmix,
        touch,
        "settings:downmix",
        supporting = tr("For two speakers or headphones.")
    ) { value -> tune { it.copy(downmix = value) } }
    if (tuning.downmix) {
        SettingsChoice(
            tr("Stereo volume"),
            tuning.downmixBoostDb,
            PlaybackTuning.DOWNMIX_BOOSTS,
            touch,
            {
                when (it) {
                    0 -> trIn("volume", "Normal")
                    3 -> tr("Louder")
                    6 -> tr("Much louder")
                    else -> tr("Loudest")
                }
            },
            "settings:downmix-volume",
            supporting = tr("Films mixed down from many speakers can come out quiet.")
        ) { value -> tune { it.copy(downmixBoostDb = value) } }
    }
    SettingsChoice(
        tr("Dialogue boost"),
        tuning.dialogueBoost,
        DialogueBoostMode.entries,
        touch,
        ::dialogueBoostLabel,
        "settings:dialogue-boost",
        supporting = tr("Clearer speech, and loud and quiet parts closer together. Works when this device decodes the sound."),
        optionSupporting = {
            when (it) {
                DialogueBoostMode.Off -> null
                DialogueBoostMode.Dialogue -> tr("Lifts voices above music and effects.")
                DialogueBoostMode.Night -> tr("Evens out loud and quiet parts for late evenings.")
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
        tr("Let a receiver decode the sound"),
        local.passthrough,
        touch,
        "settings:passthrough",
        supporting = status + " " + tr("For Dolby and DTS on a receiver or soundbar.")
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

    SettingsHeading(tr("Picture"), touch)
    SettingsToggle(
        tr("Match the film's frame rate"),
        tuning.matchFrameRate,
        touch,
        "settings:frame-rate",
        supporting = tr("Smoother motion. The screen may go black for a moment when a video starts.")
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
        tr("Prefer Dolby Vision over HDR10+"),
        tuning.preferDolbyVision,
        touch,
        "settings:prefer-dolby-vision",
        supporting = tr("When a video has both.")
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
    val thisDevice = onThisDevice(touch, tr("This TV"), tr("This phone"), tr("This tablet"))
    val account = env.downloads ?: return
    val engine = remember { org.koin.mp.KoinPlatform.getKoinOrNull()?.getOrNull<OfflineEngine>() } ?: return
    val view = rememberOfflineDownloads(account) { _, _ -> }
    val manifest = view.library.manifest
    if (view.library.recoverable) {
        SettingsNote(offlineRecoverableText, touch)
        return
    }
    val storage by engine.storage.collectAsState()
    val scope = rememberCoroutineScope()
    var placeFailed by remember { mutableStateOf(false) }
    SettingsToggle(
        if (touch) tr("Download over Wi-Fi only") else tr("Download over Wi-Fi or Ethernet only"),
        manifest.wifiOnly,
        touch,
        "settings:downloads-wifi",
        supporting = if (touch) tr("Off also uses mobile data.") else tr("Off also uses a phone's hotspot.")
    ) { view.controller.setWifiOnly(it) }
    if (storage.cards.isNotEmpty()) {
        SettingsChoice(
            tr("Save new downloads on"),
            storage.place,
            listOf<java.io.File?>(null) + storage.cards,
            touch,
            {
                when {
                    it == null -> thisDevice
                    touch -> "SD card"
                    else -> tr("Other storage")
                }
            },
            "settings:downloads-place",
            supporting = tr("What's already saved stays where it is.")
        ) { chosen -> scope.launch { placeFailed = !engine.savePlace(chosen) } }
        if (placeFailed) SettingsNote(tr("That couldn't be saved. Free up some space and try again."), touch)
    }
    val room = offlineCapSteps(storage.totalBytes)
    SettingsChoice(
        tr("Most space downloads may use"),
        manifest.budget.capBytes,
        offlineCapChoices(room, manifest.budget.capBytes),
        touch,
        { if (it == null) tr("Not set") else offlineBytes(it) },
        "settings:downloads-limit",
        supporting = if (manifest.budget.usedBytes ==
            0L
        ) {
            tr("Nothing saved yet.")
        } else {
            tr("{size} used now.", "size" to offlineBytes(manifest.budget.usedBytes))
        }
    ) { if (it != null) view.controller.setCap(it) }
    SettingsNav(
        tr("Make room"),
        touch,
        "settings:downloads-room",
        supporting = tr("Remove what you've watched, or everything."),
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
        nameOfThisDevice(touch),
        touch,
        "settings:device-name",
        value = name,
        supporting = tr("What other devices and your server see."),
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
            tr("On the TV's home screen"),
            launcher,
            LauncherTitles.entries,
            touch,
            {
                when (it) {
                    LauncherTitles.WatchingAndNext -> tr("Continue and Next up")
                    LauncherTitles.Watching -> tr("Continue watching")
                    LauncherTitles.Nothing -> tr("Nothing")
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
        onThisDevice(touch, tr("Who can control this TV"), tr("Who can control this phone"), tr("Who can control this tablet")),
        local.remoteReceiver,
        listOf("same-viewer", "server-allowed", "off"),
        touch,
        {
            when (it) {
                "off" -> tr("Nobody")
                "server-allowed" -> tr("Anyone on the server")
                else -> tr("Only me")
            }
        },
        "settings:phone-remote",
        supporting = tr("From Pictureshow or Jellyfin on another device."),
        optionSupporting = { if (it == "server-allowed") tr("People your server lets control other devices.") else null }
    ) { value -> env.onLocal { it.copy(remoteReceiver = value) } }
    env.castEnabled?.let { on ->
        SettingsToggle(
            "Google Cast",
            on,
            touch,
            "settings:google-cast",
            supporting = if (env.onUpdateServices != null) {
                tr("Google Cast can't run until Google Play services is updated. This setting applies after that.")
            } else {
                tr("Shows your Cast devices when you choose where to play.")
            },
            change = env.onCastEnabled
        )
        env.onUpdateServices?.let { SettingsNav(tr("Update Google Play services"), touch, "settings:update-play-services", onClick = it) }
    }
    env.seerrUser?.let { name ->
        SettingsNav(
            tr("Requests (Seerr)"),
            touch,
            "settings:seerr",
            value = if (name.isEmpty()) {
                tr("Ask for movies and series that aren't in your library yet, with Jellyseerr or Overseerr.")
            } else {
                tr(
                    "Connected as {user}",
                    "user" to name
                )
            },
            onClick = env.onSeerr
        )
    }
    // SET-24: only a server admin sees seek previews; the row appears once the server says so.
    val previews = if (touch) null else rememberSeekPreviewModel()
    val previewState = previews?.let { it.state.collectAsStateWithLifecycle().value }
    var showPreviews by rememberSaveable { mutableStateOf(false) }
    if (previews != null && previewState?.server?.admin == true) {
        SettingsHeading(tr("Your server"), touch)
        SettingsNav(tr("Seek previews"), touch, "settings:seek-previews", value = seekPreviewSummary(previewState)) { showPreviews = true }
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
        SettingsPage.Troubleshooting.title,
        touch,
        "settings:troubleshooting",
        supporting = tr("Try these when a video won't play, stutters or has no sound.")
    ) { if (inner != null) inner(SettingsPage.Troubleshooting) else trouble = true }
    if (trouble) {
        AdvancedPlaybackSettings(SettingsPage.Troubleshooting, local, touch, env.onLocal, onClose = {
            trouble = false
            returning?.back()
        })
    }
    SettingsToggle(
        tr("Say when a video is converted"),
        local.conversionNotice,
        touch,
        "settings:conversion-notice",
        supporting = onThisDevice(
            touch,
            tr("A short note when your server has to change a video or a song for this TV, and how to avoid it."),
            tr("A short note when your server has to change a video or a song for this phone, and how to avoid it."),
            tr("A short note when your server has to change a video or a song for this tablet, and how to avoid it.")
        )
    ) { value -> env.onLocal { it.copy(conversionNotice = value) } }
    SettingsNav(
        onThisDevice(touch, tr("What this TV can play"), tr("What this phone can play"), tr("What this tablet can play")),
        touch,
        "settings:this-tv",
        supporting = tr("A report to share when you ask for help."),
        onClick = env.onThisDevice
    )
    SettingsNav(tr("Support Pictureshow"), touch, "settings:supporter", onClick = env.onSupport)
    SettingsNav(
        tr("About Pictureshow"),
        touch,
        "settings:about",
        value = tr("Version {version}", "version" to BuildConfig.VERSION_NAME),
        onClick = env.onAbout
    )
}

/** SET-34: the rows of [SettingsPage.Troubleshooting]. */
@Composable
internal fun TroubleshootingRows(
    local: PlaybackPreferences,
    touch: Boolean,
    modifier: Modifier,
    onLocal: ((PlaybackPreferences) -> PlaybackPreferences) -> Unit
) {
    val tuning = local.tuning
    // PLAY-60: where the second player didn't load, only Automatic is offered and the row says why.
    val available = MpvAvailability.available
    val help = tr("Uses the built-in player, and MPV when it would stop the server converting the video.")
    val mpvHelp = tr("Uses MPV for every video. Live TV, downloads, SyncPlay and music stay on the built-in player.")
    val automatic = tr("Automatic")
    val mpv = tr("MPV")
    SettingsChoice(
        tr("Player engine"),
        if (available) tuning.engine else PlaybackEngineChoice.Automatic,
        if (available) PlaybackEngineChoice.entries else listOf(PlaybackEngineChoice.Automatic),
        touch,
        { if (it == PlaybackEngineChoice.Mpv) mpv else automatic },
        "settings:engine",
        modifier,
        supporting = when {
            !available -> tr("MPV isn't available on this device, so the built-in player plays everything.")
            tuning.engine == PlaybackEngineChoice.Mpv -> mpvHelp
            else -> help
        },
        optionSupporting = { if (it == PlaybackEngineChoice.Mpv) mpvHelp else help }
    ) { value -> onLocal { it.copy(tuning = it.tuning.copy(engine = value)) } }
    fun tune(change: (PlaybackTuning) -> PlaybackTuning) = onLocal { it.copy(tuning = change(it.tuning)) }
    SettingsToggle(
        tr("Play files as they are"),
        tuning.playOriginals,
        touch,
        "settings:play-originals",
        supporting = tr("Off asks your server to repack every video first.")
    ) { value -> tune { it.copy(playOriginals = value) } }
    SettingsChoice(
        tr("Convert on the server"),
        tuning.convert,
        ConvertVideo.entries,
        touch,
        {
            when (it) {
                ConvertVideo.WhenNeeded -> tr("Only when needed")
                ConvertVideo.FourK -> "4K videos"
                ConvertVideo.Av1 -> "AV1 videos"
                ConvertVideo.FourKAndAv1 -> tr("4K and AV1 videos")
                ConvertVideo.Everything -> tr("Every video")
            }
        },
        "settings:convert",
        supporting = tr("For videos that stutter here. It makes your server work harder."),
        optionSupporting = { if (it.fourK) tr("4K plays in Full HD.") else null }
    ) { value -> tune { it.copy(convert = value) } }
    SettingsChoice(
        tr("Convert to"),
        tuning.convertedFormat,
        ConvertedFormat.entries,
        touch,
        {
            when (it) {
                ConvertedFormat.Automatic -> tr("Automatic")
                ConvertedFormat.H264 -> "H.264"
                ConvertedFormat.Hevc -> "HEVC"
            }
        },
        "settings:convert-to",
        optionSupporting = {
            when (it) {
                ConvertedFormat.Automatic -> null
                ConvertedFormat.H264 -> tr("Works almost everywhere.")
                ConvertedFormat.Hevc -> tr("Looks better on a slow connection, if your server can make it.")
            }
        }
    ) { value -> tune { it.copy(convertedFormat = value) } }
    SettingsChoice(
        tr("Picture decoding"),
        tuning.decoder,
        DecoderChoice.entries,
        touch,
        { if (it == DecoderChoice.Software) tr("Software") else tr("Automatic") },
        "settings:decoder",
        supporting = tr("Software can fix a green or broken picture. 4K may be too much for it.")
    ) { value -> tune { it.copy(decoder = value) } }
    SettingsChoice(
        tr("Loading ahead"),
        tuning.buffer,
        BufferChoice.entries,
        touch,
        { if (it == BufferChoice.Longer) tr("Longer") else tr("Automatic") },
        "settings:buffer",
        supporting = tr("Longer waits a few seconds more before playing, then rides out a connection that drops.")
    ) { value -> tune { it.copy(buffer = value) } }
}
