/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import android.app.Application
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.pressKey
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import app.pictureshow.core.HomePreferences
import app.pictureshow.core.NextUpRule
import app.pictureshow.core.SegmentMode
import app.pictureshow.core.SegmentType
import app.pictureshow.core.SettingsGroup
import app.pictureshow.core.UserConfiguration
import app.pictureshow.core.cleanDeviceName
import app.pictureshow.core.playback.ArrowKeys
import app.pictureshow.core.playback.BufferChoice
import app.pictureshow.core.playback.ConvertVideo
import app.pictureshow.core.playback.ConvertedFormat
import app.pictureshow.core.playback.DecoderChoice
import app.pictureshow.core.playback.DialogueBoostMode
import app.pictureshow.core.playback.PassthroughEncoding
import app.pictureshow.core.playback.PostCredits
import app.pictureshow.core.playback.StillWatching
import kotlin.test.assertEquals
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode

/** SET-25: every row of the nine groups keeps what's picked, and the remote always knows where it is. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30], application = Application::class, qualifiers = "w960dp-h540dp-land-xhdpi")
@LooperMode(LooperMode.Mode.PAUSED)
class SettingsGroupsTest {
    @get:Rule(order = -2)
    val timeLimit = PerTestTimeLimit(180)

    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private var state by mutableStateOf(
        PlaybackSettingsState(
            configuration = UserConfiguration(
                Json.parseToJsonElement(
                    """{"AudioLanguagePreference":"eng","SubtitleLanguagePreference":"eng","SubtitleMode":"Always"}"""
                ).jsonObject
            ),
            loading = false
        )
    )

    private var home by mutableStateOf(HomePreferences())

    private fun env() = SettingsEnv(
        state,
        onLocal = { change -> state = state.copy(local = change(state.local)) },
        onServer = { name, value -> state = state.copy(configuration = state.configuration!!.withPreference(name, value)) },
        onSwitch = { name, value -> state = state.copy(configuration = state.configuration!!.withPreference(name, value)) },
        home = home,
        onHome = { change -> home = change(home) }
    )

    private fun open(group: SettingsGroup) = compose.setContent { PictureshowTheme { TvSettings(env(), group) {} } }

    private fun click(tag: String) {
        compose.onNodeWithTag(tag).performSemanticsAction(SemanticsActions.OnClick) { it() }
        compose.waitForIdle()
    }

    private fun pick(row: String, option: Int) {
        click(row)
        click("tv-settings:option:$option")
    }

    private fun key(key: Key) {
        compose.onRoot().performKeyInput { pressKey(key) }
        compose.waitForIdle()
    }

    private fun back() {
        compose.runOnIdle { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
    }

    private fun mobileConnection(has: Boolean) {
        val context = compose.activity
        shadowOf(context.packageManager).setSystemFeature(PackageManager.FEATURE_TELEPHONY, has)
        shadowOf(context.getSystemService(ConnectivityManager::class.java)).setActiveNetworkInfo(null)
    }

    /** A TV has no mobile data, so nothing about it is asked there. */
    @Test fun theMobileDataLimitNeedsAMobileConnection() {
        mobileConnection(false)
        open(SettingsGroup.Playback)
        compose.onNodeWithTag("settings:quality-away").assertExists()
        compose.onNodeWithTag("settings:quality-mobile-data").assertDoesNotExist()
    }

    @Test fun everyPlaybackRowKeepsWhatIsPicked() {
        mobileConnection(true)
        open(SettingsGroup.Playback)
        pick("settings:quality-home", 2)
        pick("settings:quality-away", 3)
        pick("settings:quality-mobile-data", 4)
        click("settings:auto-quality")
        pick("settings:music-quality", 1)
        pick("settings:skip-back", 0)
        pick("settings:skip-forward", 4)
        pick("settings:arrows", 1)
        pick("settings:controls-time", 2)
        pick("settings:speed", 3)
        pick("settings:rewind", 2)
        pick("settings:after-credits", 1)
        pick("settings:next-countdown", 0)
        pick("settings:still-watching", 1)
        pick("settings:segment:Intro", 1)
        pick("settings:segment:Outro", 2)
        val local = state.local
        val tuning = local.tuning
        assertEquals(PlaybackPreferences.BITRATES[2], local.bitrateMbps)
        assertEquals(PlaybackPreferences.BITRATES[3], tuning.remoteBitrateMbps)
        assertEquals(PlaybackPreferences.BITRATES[4], tuning.meteredBitrateMbps)
        assertEquals(!PlaybackPreferences().tuning.autoAdjustQuality, tuning.autoAdjustQuality)
        assertEquals("original", local.musicQuality)
        assertEquals(5 to 30, tuning.skipBackSeconds to tuning.skipForwardSeconds)
        assertEquals(ArrowKeys.ShowControls, tuning.arrows)
        assertEquals(5, tuning.controlsSeconds)
        assertEquals(1.25f, tuning.defaultSpeed)
        assertEquals(10, tuning.rewindSeconds)
        assertEquals(PostCredits.entries[1], tuning.postCredits)
        assertEquals(app.pictureshow.core.playback.PlaybackTuning.NEXT_EPISODE_COUNTDOWNS[0], tuning.nextEpisodeCountdownSeconds)
        assertEquals(StillWatching.entries[1], tuning.stillWatching)
        assertEquals(SegmentMode.Automatic, local.segmentModes[SegmentType.Intro])
        assertEquals(SegmentMode.Off, local.segmentModes[SegmentType.Outro])
    }

    @Test fun languagesGoToTheServerAndTheRestStaysOnThisDevice() {
        open(SettingsGroup.Subtitles)
        pick("settings:audio-language", 2)
        pick("settings:subtitle-language", 3)
        pick("settings:subtitle-mode", 4)
        pick("settings:burn-in", 1)
        val saved = state.configuration!!
        assertEquals("spa" to "fra", saved.audioLanguage to saved.subtitleLanguage)
        assertEquals("Smart", saved.subtitleMode)
        listOf("file-audio", "remember-audio", "remember-subtitles").forEach { click("settings:$it") }
        val switched = state.configuration!!
        assertEquals(
            listOf(false, false, false),
            listOf(switched.playDefaultAudioTrack, switched.rememberAudioSelections, switched.rememberSubtitleSelections)
        )
        assertEquals("spa", switched.audioLanguage)
        assertEquals(app.pictureshow.core.playback.SubtitleBurnIn.entries[1], state.local.tuning.subtitleBurnIn)
    }

    @Test fun homeChoicesGoWhereHomeReadsThem() {
        open(SettingsGroup.Home)
        click("settings:separate-next-up")
        pick("settings:next-up-days", 1)
        click("settings:rewatches")
        click("settings:hide-watched-latest")
        click("settings:missing-episodes")
        assertEquals(HomePreferences(mergeWatching = false, nextUp = NextUpRule(30, true)), home)
        assertEquals(false to true, state.configuration!!.hidePlayedInLatest to state.configuration!!.displayMissingEpisodes)
    }

    @Test fun theTroubleshootingChoicesAreKept() {
        open(SettingsGroup.Help)
        click("settings:troubleshooting")
        click("settings:play-originals")
        pick("settings:convert", 3)
        pick("settings:convert-to", 2)
        pick("settings:decoder", 1)
        pick("settings:buffer", 1)
        val tuning = state.local.tuning
        assertEquals(false, tuning.playOriginals)
        assertEquals(ConvertVideo.FourKAndAv1, tuning.convert)
        assertEquals(ConvertedFormat.Hevc, tuning.convertedFormat)
        assertEquals(DecoderChoice.Software to BufferChoice.Longer, tuning.decoder to tuning.buffer)
    }

    @Test fun aDeviceNameFitsTheHeaderItTravelsIn() {
        assertEquals("Den TV", cleanDeviceName("  \"Den\" TV\n"))
        assertEquals(null, cleanDeviceName("  "))
    }

    @Test fun loudAndClearSoundIsKept() {
        open(SettingsGroup.Sound)
        pick("settings:speakers", 1)
        pick("settings:dialogue-boost", 2)
        click("settings:downmix")
        pick("settings:downmix-volume", 2)
        val tuning = state.local.tuning
        assertEquals(2, tuning.maxAudioChannels)
        assertEquals(DialogueBoostMode.Night, tuning.dialogueBoost)
        assertEquals(true to 6, tuning.downmix to tuning.downmixBoostDb)
    }

    @Test fun aReceiverFormatTurnedOffStaysOffWhileTheReceiverIsAway() {
        var supported by mutableStateOf(setOf(PassthroughEncoding.AC3))
        compose.setContent { PictureshowTheme { TvSettings(env().copy(supportedPassthrough = supported), SettingsGroup.Sound) {} } }
        click("settings:format:AC3")
        assertEquals(setOf(PassthroughEncoding.AC3), state.local.tuning.disabledPassthrough)
        compose.onNodeWithTag("settings:format:DTS").assertDoesNotExist()
        compose.runOnIdle { supported = emptySet() }
        compose.onNodeWithTag("settings:format:AC3").assertDoesNotExist()
        assertEquals(setOf(PassthroughEncoding.AC3), state.local.tuning.disabledPassthrough)
        compose.runOnIdle { supported = setOf(PassthroughEncoding.AC3) }
        click("settings:downmix")
        compose.onNodeWithTag("settings:format:AC3").assertIsNotEnabled()
    }

    @Test fun whoCanControlThisTvIsKept() {
        open(SettingsGroup.Devices)
        pick("settings:phone-remote", 2)
        assertEquals("off", state.local.remoteReceiver)
    }

    @Test fun howThisDeviceLooksIsKept() {
        open(SettingsGroup.Appearance)
        listOf("backdrops", "logos", "ticks", "clock", "less-motion", "theme-music").forEach { click("settings:$it") }
        val read = AppearanceSettings(compose.activity)
        assertEquals(
            listOf(false, false, false, false, true, true),
            listOf(read.backdrops, read.logos, read.ticks, read.clock, read.lessMotion, read.themeMusic)
        )
    }

    @Test fun whereLibrariesOpenAndWhereEachWasLeftAreKept() {
        open(SettingsGroup.Home)
        pick("settings:library-opens", 2)
        AppearanceSettings(compose.activity).lastTab("viewer:films", "GENRES")
        val later = AppearanceSettings(compose.activity)
        assertEquals(LibraryOpens.LastUsed, later.libraryOpens)
        assertEquals("GENRES", later.lastTab("viewer:films"))
        assertEquals(null, later.lastTab("viewer:shows"))
    }

    @Test fun signOutAsksFirst() {
        var signedOut = 0
        compose.setContent {
            PictureshowTheme { TvSettings(SettingsEnv(account = SettingsAccount("Sam", "Films"), onSignOut = { signedOut++ })) {} }
        }
        click("settings:sign-out")
        assertEquals(0, signedOut)
        click("sign-out:confirm-button")
        assertEquals(1, signedOut)
    }

    @Test fun theRemoteGoesIntoAGroupAndBackOutToItThenLeaves() {
        var left = 0
        compose.setContent { PictureshowTheme { TvSettings(env()) { left++ } } }
        compose.onNodeWithTag("settings:group:Account").assertIsFocused()
        repeat(3) { key(Key.DirectionDown) }
        compose.onNodeWithTag("settings:group:Playback").assertIsFocused()
        key(Key.DirectionRight)
        compose.onNodeWithTag("settings:quality-home").assertIsFocused()
        key(Key.DirectionDown)
        key(Key.DirectionLeft)
        compose.onNodeWithTag("settings:group:Playback").assertIsFocused()
        assertEquals(PlaybackPreferences().tuning, state.local.tuning)
        key(Key.DirectionCenter)
        compose.onNodeWithTag("settings:quality-home").assertIsFocused()
        back()
        compose.onNodeWithTag("settings:group:Playback").assertIsFocused()
        assertEquals(0, left)
        back()
        assertEquals(1, left)
    }

    @Test fun aPageOpenedFromSettingsComesBackToItsRow() {
        compose.setContent {
            PictureshowTheme {
                val nav = rememberNavController()
                NavHost(nav, "settings") {
                    composable("settings") { TvSettings(env().copy(onAbout = { nav.navigate("about") }), SettingsGroup.Help) {} }
                    aboutScreens(nav)
                }
            }
        }
        click("settings:troubleshooting")
        compose.onNodeWithTag("settings:engine").assertIsFocused()
        back()
        compose.onNodeWithTag("settings:troubleshooting").assertIsFocused()
        click("settings:about")
        compose.onNodeWithTag("about:licenses").assertIsFocused()
        back()
        compose.onNodeWithTag("settings:about").assertIsFocused()
    }
}
