package app.pictureshow

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import app.pictureshow.core.SegmentMode
import app.pictureshow.core.SegmentType
import app.pictureshow.core.playback.CapabilityOverride
import app.pictureshow.core.playback.DialogueBoostMode
import app.pictureshow.core.playback.PassthroughEncoding
import app.pictureshow.core.playback.PlaybackEngineChoice
import app.pictureshow.core.playback.PlaybackTuning
import app.pictureshow.core.playback.PostCredits
import app.pictureshow.core.playback.StillWatching
import app.pictureshow.core.playback.SubtitleBurnIn
import java.nio.file.Files
import kotlin.test.assertEquals
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30], application = Application::class, qualifiers = "w960dp-h540dp-land-xhdpi")
@LooperMode(LooperMode.Mode.PAUSED)
class PlaybackSettingsTest {
    @get:Rule(order = -2)
    val timeLimit = PerTestTimeLimit(180)

    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun localPreferencesSurviveReopenAndEveryBitrateMapsToExplicitProtocolLimit() = runTest {
        val directory = Files.createTempDirectory("playback-preferences").toFile()
        var scope = CoroutineScope(coroutineContext + SupervisorJob())
        var preferences = PreferenceDataStoreFactory.create(scope = scope, produceFile = { directory.resolve("settings.preferences_pb") })
        try {
            val store = PlaybackPreferencesStore(preferences)
            assertEquals(200_000_000, store.read().deviceSettings().maxStreamingBitrate)
            for (value in PlaybackPreferences.BITRATES) {
                store.update { it.copy(bitrateMbps = value) }
                assertEquals(
                    value?.times(1_000_000) ?: 200_000_000,
                    PlaybackPreferencesStore(preferences).read().deviceSettings().maxStreamingBitrate
                )
            }
            store.update {
                it.copy(
                    passthrough = false,
                    subtitleSize = SubtitleSize.ExtraLarge,
                    subtitleBackground = SubtitleBackground.Box,
                    segmentModes = mapOf(app.pictureshow.core.SegmentType.Intro to app.pictureshow.core.SegmentMode.Off)
                )
            }
            scope.cancel()
            scope.coroutineContext[kotlinx.coroutines.Job]!!.join()
            scope = CoroutineScope(coroutineContext + SupervisorJob())
            preferences = PreferenceDataStoreFactory.create(scope = scope, produceFile = { directory.resolve("settings.preferences_pb") })
            val restored = PlaybackPreferencesStore(preferences).read()
            assertEquals(app.pictureshow.core.SegmentMode.Off, restored.segmentModes[app.pictureshow.core.SegmentType.Intro])
            assertEquals(app.pictureshow.core.SegmentMode.Ask, restored.segmentModes[app.pictureshow.core.SegmentType.Outro])
            assertEquals(false, restored.deviceSettings().passthroughEnabled)
            assertEquals(SubtitleAppearance(SubtitleSize.ExtraLarge, SubtitleBackground.Box), restored.appearance)
        } finally {
            scope.cancel()
            scope.coroutineContext[kotlinx.coroutines.Job]!!.join()
            directory.deleteRecursively()
        }
    }

    /** What 0.3.0-rc73 wrote, key by key: the nine groups only moved these, and a first save must not lose the rest. */
    @Test
    fun choicesMadeBeforeTheNineGroupsKeepTheirValues() = runTest {
        val directory = Files.createTempDirectory("playback-before-groups").toFile()
        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        val preferences = PreferenceDataStoreFactory.create(scope = scope, produceFile = { directory.resolve("settings.preferences_pb") })
        try {
            preferences.edit { data ->
                data[intPreferencesKey("playback_bitrate_mbps")] = 40
                data[booleanPreferencesKey("playback_passthrough")] = false
                data[booleanPreferencesKey("playback_conversion_notice")] = false
                data[stringPreferencesKey("music_quality")] = "original"
                data[stringPreferencesKey("remote_receiver")] = "off"
                data[stringPreferencesKey("subtitle_size")] = "ExtraLarge"
                data[stringPreferencesKey("subtitle_background")] = "Box"
                data[stringPreferencesKey("subtitle_style")] = """{"foreground":"Yellow","textOpacity":80,"bold":true}"""
                data[stringPreferencesKey("segment_intro")] = "Automatic"
                data[stringPreferencesKey("segment_commercial")] = "Off"
                data[stringPreferencesKey("playback_tuning")] = BEFORE_GROUPS
            }
            val store = PlaybackPreferencesStore(preferences)
            val expected = PlaybackPreferences(
                bitrateMbps = 40,
                passthrough = false,
                conversionNotice = false,
                musicQuality = "original",
                remoteReceiver = "off",
                subtitleSize = SubtitleSize.ExtraLarge,
                subtitleBackground = SubtitleBackground.Box,
                subtitleStyle = app.pictureshow.core.playback.SubtitleStyle(foreground = "Yellow", textOpacity = 80, bold = true),
                segmentModes = (SegmentType.entries - SegmentType.Unknown).associateWith { SegmentMode.Ask } +
                    mapOf(SegmentType.Intro to SegmentMode.Automatic, SegmentType.Commercial to SegmentMode.Off),
                tuning = PlaybackTuning(
                    remoteBitrateMbps = 10,
                    meteredBitrateMbps = null,
                    autoAdjustQuality = false,
                    subtitleBurnIn = SubtitleBurnIn.ImageOnly,
                    disabledPassthrough = setOf(PassthroughEncoding.DTS),
                    downmix = true,
                    maxAudioChannels = 6,
                    hdr = CapabilityOverride.Disable,
                    dolbyVision = CapabilityOverride.Force,
                    preferDolbyVision = true,
                    rewindSeconds = 15,
                    postCredits = PostCredits.NextEpisode,
                    matchFrameRate = true,
                    nextEpisodeCountdownSeconds = 0,
                    stillWatching = StillWatching.Off,
                    engine = PlaybackEngineChoice.Mpv,
                    dialogueBoost = DialogueBoostMode.Night
                )
            )
            assertEquals(expected, store.read())
            store.update { it.copy(tuning = it.tuning.copy(skipBackSeconds = 30)) }
            assertEquals(expected.copy(tuning = expected.tuning.copy(skipBackSeconds = 30)), store.read())
        } finally {
            scope.cancel()
            scope.coroutineContext[kotlinx.coroutines.Job]!!.join()
            directory.deleteRecursively()
        }
    }

    private companion object {
        const val BEFORE_GROUPS = """{"remoteBitrateMbps":10,"meteredBitrateMbps":null,"autoAdjustQuality":false,""" +
            """"subtitleBurnIn":"ImageOnly","disabledPassthrough":["DTS"],"downmix":true,"maxAudioChannels":6,"hdr":"Disable",""" +
            """"dolbyVision":"Force","preferDolbyVision":true,"rewindSeconds":15,"postCredits":"NextEpisode","matchFrameRate":true,""" +
            """"nextEpisodeCountdownSeconds":0,"stillWatching":"Off","engine":"Mpv","dialogueBoost":"Night"}"""
    }
}
