/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package app.pictureshow

import android.app.Application
import android.content.Context
import android.view.accessibility.AccessibilityManager
import androidx.activity.ComponentActivity
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.pressKey
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import androidx.lifecycle.Lifecycle
import androidx.media3.common.C
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener
import app.pictureshow.core.Account
import app.pictureshow.core.AccountStore
import app.pictureshow.core.MediaItem
import app.pictureshow.core.Server
import app.pictureshow.core.TextPersistence
import app.pictureshow.core.User
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import java.io.InterruptedIOException
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin
import org.koin.dsl.module
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30], application = Application::class, qualifiers = "w960dp-h540dp-land-xhdpi")
@LooperMode(LooperMode.Mode.PAUSED)
class PlayerBackFeedbackTest {
    @get:Rule(order = -2)
    val timeLimit = PerTestTimeLimit(180)

    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private lateinit var output: Media3PlaybackOutput
    private lateinit var http: HttpClient
    private var exits = 0
    private val playbackRequested = CompletableDeferred<Unit>()

    @Volatile private var streamsAsked = 0

    @After fun cleanup() {
        compose.runOnIdle { if (::output.isInitialized) output.release() }
        stopKoin()
        if (::http.isInitialized) http.close()
    }

    @Test fun accessibleFirstBackNamesTheHiddenControlsAndSecondBackStillExits() {
        launch(true)
        compose.onRoot().performKeyInput { pressKey(Key.Back) }
        compose.onNodeWithContentDescription("Controls hidden")
            .assertIsFocused()
        compose.runOnIdle {
            assertEquals(0, exits)
            assertTrue(output.player.value!!.playWhenReady)
        }
        compose.onRoot().performKeyInput { pressKey(Key.Back) }
        compose.waitUntil(10_000) {
            shadowOf(android.os.Looper.getMainLooper()).idle()
            exits == 1
        }
    }

    @Test fun actualTvQualityButtonOpensExplicitChoicesAndReturnsFocusAfterSelection() {
        launch(false)
        fun readyPaused() {
            compose.runOnIdle {
                val decision = Media3PlaybackOutput::class.java.getDeclaredField("current")
                    .apply { isAccessible = true }.get(output) as app.pictureshow.core.playback.PlayDecision
                output.player.value!!.pause()
                output.onReady(decision, output.position(), output.position().milliseconds)
                output.onMoved(decision)
                shadowOf(android.os.Looper.getMainLooper()).idle()
            }
            compose.waitForIdle()
        }
        readyPaused()
        openQuality()
        compose.onNodeWithText("Auto").assertIsFocused().assertIsSelected()
        val firstPlayer = output.player.value
        compose.onNodeWithText("40 Mbps").performScrollTo().performSemanticsAction(SemanticsActions.OnClick) { check(it()) }
        compose.waitUntil(10_000) {
            shadowOf(android.os.Looper.getMainLooper()).idle()
            output.player.value != null && output.player.value !== firstPlayer
        }
        readyPaused()
        // Round 4: Quality lives in the Options sheet; closing the choice returns to the gear that opened it.
        compose.onNodeWithTag("player:more").assertIsDisplayed().assertIsFocused()
        openQuality(expected = "40 Mbps")
        compose.onNodeWithText("40 Mbps").assertIsFocused().assertIsSelected()
        val manualPlayer = output.player.value
        compose.onNodeWithText("Auto").performScrollTo().performSemanticsAction(SemanticsActions.OnClick) { check(it()) }
        compose.waitUntil(10_000) {
            shadowOf(android.os.Looper.getMainLooper()).idle()
            output.player.value != null && output.player.value !== manualPlayer
        }
        readyPaused()
        compose.onNodeWithTag("player:more").assertIsDisplayed().assertIsFocused()
        compose.runOnIdle {
            assertTrue(!output.player.value!!.playWhenReady)
            assertEquals(0, exits)
        }
    }

    private fun openQuality(expected: String = "Auto") {
        compose.onNodeWithTag("player:more").performSemanticsAction(SemanticsActions.OnClick) { check(it()) }
        compose.waitUntil(5_000) { compose.onAllNodesWithTag("player:quality").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag("player:quality").assert(hasText(expected))
        compose.onNodeWithTag("player:quality").performSemanticsAction(SemanticsActions.OnClick) { check(it()) }
        compose.waitUntil(5_000) { compose.onAllNodesWithTag("player:quality").fetchSemanticsNodes().isEmpty() }
    }

    /** PLAY-02: nothing on the opening page shows a new starting place, so the arrows don't move it. */
    @Test fun theArrowsOnTheOpeningPageLeaveTheStartingPlaceAlone() {
        launch(false, opened = false)
        compose.onNodeWithTag("player:wait").assertExists()
        repeat(3) { compose.onRoot().performKeyInput { pressKey(Key.DirectionRight) } }
        repeat(20) {
            compose.mainClock.advanceTimeBy(100)
            shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(100))
        }
        compose.runOnIdle {
            assertEquals(1, streamsAsked, "A new place asks the server for a new stream")
            assertEquals(0, output.position().milliseconds)
        }
        compose.onNodeWithTag("player:transport").assertDoesNotExist()
    }

    @Test fun ordinaryFirstBackKeepsItsExistingSilentHideAndPlaybackIntent() {
        launch(false)
        compose.onRoot().performKeyInput { pressKey(Key.DirectionUp) }
        compose.onRoot().performKeyInput { pressKey(Key.Back) }
        compose.onNodeWithContentDescription("Video player")
            .assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.StateDescription))
        compose.onNodeWithTag("player:back-hint").assertIsDisplayed()
        compose.onNodeWithText("Press Back again to stop").assertIsDisplayed()
        compose.runOnIdle {
            assertEquals(0, exits)
            assertTrue(output.player.value!!.playWhenReady)
        }
        compose.onRoot().performKeyInput { pressKey(Key.Back) }
        compose.waitUntil(10_000) {
            shadowOf(android.os.Looper.getMainLooper()).idle()
            exits == 1
        }
    }

    /** PLAY-05 (play-through 2026-12-17): one rule, as the official TV client. Hidden controls: Back leaves, at once. */
    @Test fun backRightAfterAutoHideLeavesLikeAnyBackWithControlsHidden() {
        launch(false)
        compose.onRoot().performKeyInput { pressKey(Key.DirectionUp) }
        compose.onNodeWithText("Audio & subtitles").assertIsDisplayed()
        // Wait for the 10 s auto-hide to trigger while playback is playing.
        compose.mainClock.autoAdvance = false
        compose.mainClock.advanceTimeBy(11_000)
        compose.mainClock.advanceTimeByFrame()
        compose.waitForIdle()
        compose.onNodeWithText("Audio & subtitles").assertDoesNotExist()
        org.robolectric.shadows.ShadowSystemClock.advanceBy(java.time.Duration.ofMillis(1_500))
        compose.mainClock.autoAdvance = true
        compose.onRoot().performKeyInput { pressKey(Key.Back) }
        compose.waitUntil(10_000) {
            shadowOf(android.os.Looper.getMainLooper()).idle()
            exits == 1
        }
        compose.onNodeWithText("Audio & subtitles").assertDoesNotExist()
    }

    @Test fun pairedKeyAndSystemBackHidesControlsOnceWithoutExitingPlayback() {
        launch(false)
        compose.onRoot().performKeyInput { pressKey(Key.DirectionUp) }
        compose.onNodeWithText("Audio & subtitles").assertIsDisplayed()
        // Android 14+ predictive back can deliver one physical BACK press to both Key.Back and BackHandler.
        compose.onRoot().performKeyInput { pressKey(Key.Back) }
        compose.runOnIdle { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
        compose.onNodeWithText("Audio & subtitles").assertDoesNotExist()
        compose.onNodeWithTag("player:back-hint").assertIsDisplayed()
        compose.runOnIdle { assertEquals(0, exits) }
        // A second physical BACK press (also paired) exits cleanly.
        compose.onRoot().performKeyInput { pressKey(Key.Back) }
        compose.runOnIdle { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.waitUntil(10_000) {
            shadowOf(android.os.Looper.getMainLooper()).idle()
            exits == 1
        }
    }

    @Test fun backCancelsAPreDecisionTrackOpenWithoutALateWindow() {
        verifyPendingOpenCancellation(stopActivity = false)
    }

    @Test fun stoppingCancelsAPreDecisionTrackOpenWithoutALateWindow() {
        verifyPendingOpenCancellation(stopActivity = true)
    }

    /** PLAY-11 round 4: the delay sheet is a sheet like the others, so the controls stand aside and Back returns to Subtitles. */
    @Test fun theSubtitleDelaySheetHidesTheControlsAndBackReturnsToSubtitles() {
        launch(false)
        compose.waitUntil(10_000) {
            shadowOf(android.os.Looper.getMainLooper()).idle()
            output.player.value != null
        }
        compose.onRoot().performKeyInput { pressKey(Key.DirectionUp) }
        compose.onNodeWithText("Audio & subtitles").performSemanticsAction(SemanticsActions.RequestFocus) { it() }
        compose.onNodeWithText("Audio & subtitles").performSemanticsAction(SemanticsActions.OnClick) { check(it()) }
        compose.waitUntil(10_000) {
            shadowOf(android.os.Looper.getMainLooper()).idle()
            compose.onAllNodesWithTag("player:subtitle-delay").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithTag("player:subtitle-delay").performSemanticsAction(SemanticsActions.OnClick) { check(it()) }
        compose.waitUntil(10_000) {
            shadowOf(android.os.Looper.getMainLooper()).idle()
            compose.onAllNodesWithTag("delay:later").fetchSemanticsNodes().isNotEmpty()
        }
        // Without the fix the whole control row stayed drawn behind the delay sheet.
        compose.onNodeWithTag("player:transport").assertDoesNotExist()
        compose.onNodeWithTag("player:more").assertDoesNotExist()
        // The sheet is its own window: Back goes to it, not to the activity.
        compose.runOnIdle {
            (org.robolectric.shadows.ShadowDialog.getLatestDialog() as androidx.activity.ComponentDialog)
                .onBackPressedDispatcher.onBackPressed()
        }
        compose.waitUntil(10_000) {
            shadowOf(android.os.Looper.getMainLooper()).idle()
            compose.onAllNodesWithTag("delay:later").fetchSemanticsNodes().isEmpty()
        }
        compose.waitUntil(10_000) {
            shadowOf(android.os.Looper.getMainLooper()).idle()
            compose.onAllNodesWithText("Audio & subtitles").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText("Audio & subtitles").assertIsFocused()
        compose.runOnIdle { assertEquals(0, exits) }
    }

    /** Review finding 6: focusControls firing while Subtitle delay is open must not touch detached control FocusRequesters. */
    @Test fun enablingAccessibilityWhileSubtitleDelayIsOpenDoesNotCrashFocusRequest() {
        launch(false)
        compose.waitUntil(10_000) {
            shadowOf(android.os.Looper.getMainLooper()).idle()
            output.player.value != null
        }
        compose.onRoot().performKeyInput { pressKey(Key.DirectionUp) }
        compose.onNodeWithText("Audio & subtitles").performSemanticsAction(SemanticsActions.RequestFocus) { it() }
        compose.onNodeWithText("Audio & subtitles").performSemanticsAction(SemanticsActions.OnClick) { check(it()) }
        compose.waitUntil(10_000) {
            shadowOf(android.os.Looper.getMainLooper()).idle()
            compose.onAllNodesWithTag("player:subtitle-delay").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithTag("player:subtitle-delay").performSemanticsAction(SemanticsActions.OnClick) { check(it()) }
        compose.waitUntil(10_000) {
            shadowOf(android.os.Looper.getMainLooper()).idle()
            compose.onAllNodesWithTag("delay:later").fetchSemanticsNodes().isNotEmpty()
        }
        // Enabling TalkBack sets controls = true; focusControls = true while controls are unmounted behind the delay sheet.
        val out = java.io.ByteArrayOutputStream()
        val prevOut = System.out
        System.setOut(java.io.PrintStream(out))
        try {
            compose.runOnIdle {
                val manager = compose.activity.getSystemService(Context.ACCESSIBILITY_SERVICE) as AccessibilityManager
                shadowOf(manager).setScreenReader(true)
                androidx.compose.runtime.snapshots.Snapshot.sendApplyNotifications()
            }
            compose.waitForIdle()
            compose.onNodeWithTag("delay:later").assertExists()
            // Direct Back through the activity's handleBack() must close the delay sheet rather than hiding controls or exiting.
            compose.runOnIdle { compose.activity.onBackPressedDispatcher.onBackPressed() }
            compose.waitUntil(10_000) {
                shadowOf(android.os.Looper.getMainLooper()).idle()
                compose.onAllNodesWithTag("delay:later").fetchSemanticsNodes().isEmpty()
            }
            compose.waitUntil(10_000) {
                shadowOf(android.os.Looper.getMainLooper()).idle()
                compose.onAllNodesWithText("Audio & subtitles").fetchSemanticsNodes().isNotEmpty()
            }
            compose.runOnIdle { assertEquals(0, exits) }
        } finally {
            System.setOut(prevOut)
        }
        val printed = out.toString()
        assertTrue("FocusRequester is not initialized" !in printed, "Must not request focus on detached controls: $printed")
    }

    /** Review finding 6: a playback error closes the Subtitle delay sheet cleanly. */
    @Test fun playbackErrorClosesSubtitleDelaySheet() {
        launch(false)
        compose.waitUntil(10_000) {
            shadowOf(android.os.Looper.getMainLooper()).idle()
            output.player.value != null
        }
        compose.onRoot().performKeyInput { pressKey(Key.DirectionUp) }
        compose.onNodeWithText("Audio & subtitles").performSemanticsAction(SemanticsActions.RequestFocus) { it() }
        compose.onNodeWithText("Audio & subtitles").performSemanticsAction(SemanticsActions.OnClick) { check(it()) }
        compose.waitUntil(10_000) {
            shadowOf(android.os.Looper.getMainLooper()).idle()
            compose.onAllNodesWithTag("player:subtitle-delay").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithTag("player:subtitle-delay").performSemanticsAction(SemanticsActions.OnClick) { check(it()) }
        compose.waitUntil(10_000) {
            shadowOf(android.os.Looper.getMainLooper()).idle()
            compose.onAllNodesWithTag("delay:later").fetchSemanticsNodes().isNotEmpty()
        }
        compose.runOnIdle {
            val decision = Media3PlaybackOutput::class.java.getDeclaredField("current")
                .apply { isAccessible = true }.get(output) as app.pictureshow.core.playback.PlayDecision
            output.onFailure(false, decision)
            shadowOf(android.os.Looper.getMainLooper()).idle()
        }
        compose.waitUntil(10_000) {
            shadowOf(android.os.Looper.getMainLooper()).idle()
            compose.onAllNodesWithTag("delay:later").fetchSemanticsNodes().isEmpty()
        }
        compose.onNodeWithText("Go back").assertExists()
    }

    /** PLAY-11: burned-in subtitles have no timing control or explanatory caption. */
    @Test fun burnedInSubtitlesKeepTheTrackListAndOmitDelayAndCaption() {
        launch(false, subtitleDeliveryMethod = "Encode")
        compose.waitUntil(10_000) {
            shadowOf(android.os.Looper.getMainLooper()).idle()
            output.player.value != null
        }
        compose.onRoot().performKeyInput { pressKey(Key.DirectionUp) }
        compose.onNodeWithText("Audio & subtitles").performSemanticsAction(SemanticsActions.RequestFocus) { it() }
        compose.onNodeWithText("Audio & subtitles").performSemanticsAction(SemanticsActions.OnClick) { check(it()) }
        compose.waitUntil(10_000) {
            shadowOf(android.os.Looper.getMainLooper()).idle()
            compose.onAllNodesWithTag("track:-1").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText(app.pictureshow.core.playback.SubtitleTiming.BURNED_IN).assertDoesNotExist()
        compose.onNodeWithTag("player:subtitle-delay").assertDoesNotExist()
    }

    /** PLAY-26 (review finding 4): pausing with no transfers during the pause must still interrupt the quality guard. */
    @Test fun pausingWithoutBandwidthCallbacksInterruptsQualitySamples() {
        val account = Account(Server("server", "Test", "https://example.test", "12"), User("viewer", "Viewer"), "fake")
        val item = MediaItem("movie", "A film", "Movie")
        val store = object : DataStore<Preferences> {
            override val data = MutableStateFlow(emptyPreferences())
            override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences =
                transform(data.value).also { data.value = it }
        }
        http = HttpClient(MockEngine) {
            engine {
                addHandler { request ->
                    val json = when {
                        request.url.encodedPath.endsWith("/PlaybackInfo") ->
                            """{"PlaySessionId":"viewing","MediaSources":[{"Id":"source","RunTimeTicks":600000000,
                                "SupportsDirectPlay":true,"Container":"mkv","Bitrate":12000000,
                                "MediaStreams":[{"Type":"Video","Index":0,"Codec":"h264","BitRate":12000000}]}]}"""
                        request.url.encodedPath == "/Items/movie" -> """{"Id":"movie","Name":"A film","Type":"Movie"}"""
                        request.url.encodedPath.startsWith("/MediaSegments") -> """{"Items":[]}"""
                        else -> return@addHandler respond("", HttpStatusCode.NoContent)
                    }
                    respond(json, headers = headersOf(HttpHeaders.ContentType, "application/json"))
                }
            }
        }
        startKoin {
            modules(
                module {
                    syncPlayFixture()
                    single { inertRemoteTarget() }
                    single { http }
                    single { DeviceIdentityStore(store) }
                    single { PlaybackPreferencesStore(store) }
                }
            )
        }
        val accounts = AccountStore(object : TextPersistence {
            override suspend fun read(): String? = null
            override suspend fun write(value: String) = Unit
        })
        val catalog = CatalogSession(CatalogModelsTest.FakeCatalog(), accounts)
        output = Media3PlaybackOutput(compose.activity, account.server, upstream = DataSource.Factory { WaitingSource() })
        lateinit var host: PlaybackHostState
        compose.setContent {
            PictureshowTheme {
                host = rememberPlaybackHost(account, item, 0, catalog, {}, { exits++ }, providedOutput = output)
            }
        }
        compose.waitUntil(10_000) {
            shadowOf(android.os.Looper.getMainLooper()).idle()
            output.player.value != null && host.state.decision != null
        }
        compose.runOnIdle {
            val decision = host.state.decision!!
            output.onReady(decision, output.position(), output.position().milliseconds)
            output.onMoved(decision)
            shadowOf(android.os.Looper.getMainLooper()).idle()
        }
        compose.waitUntil(10_000) {
            shadowOf(android.os.Looper.getMainLooper()).idle()
            !host.state.preparing
        }
        compose.runOnIdle {
            // Robolectric's default ConnectivityManager reports metered (4 Mbps cap); use Remote (20 Mbps) so 4 Mbps samples can reduce.
            host.network = app.pictureshow.core.playback.PlaybackNetwork.Remote
            assertEquals(20_000_000, host.effectiveSettings.maxStreamingBitrate)
            assertEquals(12_000_000, app.pictureshow.core.playback.PlaybackInformation.streamBitrate(host.state.decision))
            for (step in 0L..9L) {
                host.bandwidthSample(4_000_000, 262_144, step * 1_000, 14_000 + step * 900, 10_000 + step * 1_000)
            }
            assertNull(host.estimatedBandwidth)
            // Pause and resume with no onBandwidthEstimate callbacks during the pause.
            output.player.value!!.playWhenReady = false
            shadowOf(android.os.Looper.getMainLooper()).idle()
        }
        compose.waitForIdle()
        compose.runOnIdle {
            output.player.value!!.playWhenReady = true
            shadowOf(android.os.Looper.getMainLooper()).idle()
        }
        compose.waitForIdle()
        compose.runOnIdle {
            host.bandwidthSample(4_000_000, 262_144, 10_000, 23_000, 20_000)
            assertNull(host.estimatedBandwidth, "A pause with no transfers must interrupt the shortage baseline")
        }
    }

    /** PLAY-27 since round 4: touching the notice opens Playback info from the gear, the button that leads there. */
    @Test fun touchingTheConversionNoticeOpensPlaybackInfoAndReturnsToTheGear() {
        launch(false, transcodeReasons = "VideoCodecNotSupported")
        compose.waitUntil(10_000) {
            shadowOf(android.os.Looper.getMainLooper()).idle()
            output.player.value != null
        }
        // The notice waits for playback to be ready.
        compose.runOnIdle {
            val decision = Media3PlaybackOutput::class.java.getDeclaredField("current")
                .apply { isAccessible = true }.get(output) as app.pictureshow.core.playback.PlayDecision
            output.onReady(decision, output.position(), output.position().milliseconds)
            output.onMoved(decision)
            shadowOf(android.os.Looper.getMainLooper()).idle()
        }
        compose.waitUntil(10_000) {
            shadowOf(android.os.Looper.getMainLooper()).idle()
            compose.onAllNodesWithTag("player:conversion-notice").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText("Press Down, then Options, Playback info.", substring = true).assertExists()
        compose.onNodeWithTag("player:conversion-notice").performSemanticsAction(SemanticsActions.OnClick) { check(it()) }
        compose.waitUntil(10_000) {
            shadowOf(android.os.Looper.getMainLooper()).idle()
            compose.onAllNodesWithText(PLAYBACK_INFORMATION_FILE).fetchSemanticsNodes().isNotEmpty()
        }
        compose.runOnIdle { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.waitUntil(10_000) {
            shadowOf(android.os.Looper.getMainLooper()).idle()
            compose.onAllNodesWithText(PLAYBACK_INFORMATION_FILE).fetchSemanticsNodes().isEmpty()
        }
        compose.onNodeWithTag("player:more").assertIsFocused()
        compose.runOnIdle { assertEquals(0, exits) }
    }

    @Test fun aPreDecisionTrackOpenUsesTheFirstSourceWhenItsMetadataArrives() = verifyPreDecisionTrackOpen(true)

    @Test fun aPreDecisionTrackOpenAlsoUsesAPlayableSourceWithoutAnId() = verifyPreDecisionTrackOpen(false)

    private fun verifyPreDecisionTrackOpen(sourceWithId: Boolean) {
        val decision = CompletableDeferred<Unit>()
        try {
            launch(true, decision, sourceWithId)
            compose.onNodeWithText("Audio & subtitles").performSemanticsAction(SemanticsActions.RequestFocus) { it() }
            compose.onNodeWithText("Audio & subtitles").assertIsFocused()
            compose.onRoot().performKeyInput { pressKey(Key.DirectionCenter) }
            compose.waitUntil(5_000) {
                shadowOf(android.os.Looper.getMainLooper()).idle()
                compose.onAllNodesWithText("Audio & subtitles").fetchSemanticsNodes().isEmpty()
            }
            compose.onNodeWithTag("player:panel").assertDoesNotExist()
            decision.complete(Unit)
            compose.waitUntil(10_000) {
                shadowOf(android.os.Looper.getMainLooper()).idle()
                output.player.value != null
            }
            if (!sourceWithId) println("nullable-source-player-ready")
            compose.waitUntil(10_000) {
                shadowOf(android.os.Looper.getMainLooper()).idle()
                compose.onAllNodesWithTag("track:73").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithTag("player:panel").assertIsDisplayed()
            compose.onNodeWithTag("track:73").assertIsDisplayed()
            compose.onNodeWithTag("track:73").assertIsFocused()
            assertEquals(0, exits)
        } finally {
            decision.complete(Unit)
        }
    }

    private fun verifyPendingOpenCancellation(stopActivity: Boolean) {
        val decision = CompletableDeferred<Unit>()
        try {
            launch(true, decision)
            compose.onNodeWithText("Audio & subtitles").performSemanticsAction(SemanticsActions.RequestFocus) { it() }
            compose.onNodeWithText("Audio & subtitles").assertIsFocused()
            compose.onRoot().performKeyInput { pressKey(Key.DirectionCenter) }
            compose.waitUntil(5_000) {
                shadowOf(android.os.Looper.getMainLooper()).idle()
                compose.onAllNodesWithText("Audio & subtitles").fetchSemanticsNodes().isEmpty()
            }
            compose.onNodeWithText("Audio & subtitles").assertDoesNotExist()
            compose.onNodeWithTag("player:panel").assertDoesNotExist()
            if (stopActivity) {
                compose.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
                compose.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
            } else {
                compose.runOnIdle { compose.activity.onBackPressedDispatcher.onBackPressed() }
            }
            compose.waitUntil(5_000) {
                shadowOf(android.os.Looper.getMainLooper()).idle()
                compose.onAllNodesWithText("Audio & subtitles").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithText("Audio & subtitles").assertIsDisplayed()
            decision.complete(Unit)
            compose.waitUntil(10_000) {
                shadowOf(android.os.Looper.getMainLooper()).idle()
                output.player.value != null
            }
            compose.waitForIdle()
            compose.onNodeWithTag("player:panel").assertDoesNotExist()
            compose.onNodeWithText("Audio & subtitles").assertIsDisplayed()
            assertEquals(0, exits)
        } finally {
            decision.complete(Unit)
        }
    }

    private fun launch(
        accessible: Boolean,
        pendingDecision: CompletableDeferred<Unit>? = null,
        sourceWithId: Boolean = true,
        transcodeReasons: String? = null,
        subtitleDeliveryMethod: String? = null,
        opened: Boolean = true
    ) {
        val account = Account(Server("server", "Test", "https://example.test", "12"), User("viewer", "Viewer"), "fake")
        val item = MediaItem("episode", "An episode", "Episode", seriesId = "series")
        val store = object : DataStore<Preferences> {
            override val data = MutableStateFlow(emptyPreferences())
            override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences =
                transform(data.value).also { data.value = it }
        }
        val sourceIdField = if (sourceWithId) "\"Id\":\"source\"," else ""
        val reasonsQuery = transcodeReasons?.let { "?TranscodeReasons=$it" } ?: ""
        val deliveryField = subtitleDeliveryMethod?.let { ",\"DeliveryMethod\":\"$it\"" } ?: ""
        http = HttpClient(MockEngine) {
            engine {
                addHandler { request ->
                    if (request.url.encodedPath.endsWith("/PlaybackInfo")) {
                        playbackRequested.complete(Unit)
                        streamsAsked++
                        pendingDecision?.await()
                    }
                    val json = when {
                        request.url.encodedPath.endsWith(
                            "/PlaybackInfo"
                        ) ->
                            """{"PlaySessionId":"viewing","MediaSources":[{$sourceIdField"RunTimeTicks":600000000,
                                "SupportsTranscoding":true,"DefaultSubtitleStreamIndex":73,"TranscodingContainer":"ts","TranscodingSubProtocol":"hls",
                                "TranscodingUrl":"/Videos/episode/master.m3u8$reasonsQuery","MediaStreams":[{"Type":"Video","Index":0,"Codec":"h264"},
                                {"Type":"Subtitle","Index":73,"Language":"en","Codec":"srt","Title":"Source track"$deliveryField}]}]}"""
                        request.url.encodedPath.endsWith(
                            "/Episodes"
                        ) ->
                            """{"Items":[{"Id":"episode","Type":"Episode"},
                                {"Id":"next","Name":"Next story","Type":"Episode"}]}"""
                        request.url.encodedPath == "/Items/episode" ->
                            """{"Id":"episode","Name":"An episode",
                                "Type":"Episode","SeriesId":"series"}"""
                        request.url.encodedPath.startsWith("/MediaSegments") -> """{"Items":[]}"""
                        else -> return@addHandler respond("", HttpStatusCode.NoContent)
                    }
                    respond(json, headers = headersOf(HttpHeaders.ContentType, "application/json"))
                }
            }
        }
        startKoin {
            modules(
                module {
                    syncPlayFixture()
                    single { inertRemoteTarget() }
                    single { http }
                    single { DeviceIdentityStore(store) }
                    single { PlaybackPreferencesStore(store) }
                }
            )
        }
        val accounts = AccountStore(object : TextPersistence {
            override suspend fun read(): String? = null
            override suspend fun write(value: String) = Unit
        })
        val catalog = CatalogSession(CatalogModelsTest.FakeCatalog(), accounts)
        output = Media3PlaybackOutput(compose.activity, account.server, upstream = DataSource.Factory { WaitingSource() })
        shadowOf(compose.activity.getSystemService(Context.ACCESSIBILITY_SERVICE) as AccessibilityManager).setScreenReader(accessible)
        compose.setContent {
            PictureshowTheme { PlayerItemScreen(account, item, 0, catalog, {}, { exits++ }, providedOutput = output, opened = opened) }
        }
        compose.waitUntil(10_000) {
            shadowOf(android.os.Looper.getMainLooper()).idle()
            if (pendingDecision == null) output.player.value != null else playbackRequested.isCompleted
        }
        compose.waitForIdle()
    }

    /** The decoder is deliberately held; renderer timing is supplied at the real output callback boundary. */
    private class WaitingSource : DataSource {
        override fun addTransferListener(transferListener: TransferListener) = Unit
        private var uri: android.net.Uri? = null
        private var manifest: java.io.ByteArrayInputStream? = null
        override fun getUri(): android.net.Uri? = uri
        override fun open(dataSpec: DataSpec): Long {
            uri = dataSpec.uri
            manifest = if (dataSpec.uri.path?.endsWith(".m3u8") == true) {
                (
                    "#EXTM3U\n#EXT-X-TARGETDURATION:61\n#EXT-X-MEDIA-SEQUENCE:0\n" +
                        "#EXTINF:60.008,\nsegment.ts\n#EXT-X-ENDLIST\n"
                    ).byteInputStream()
            } else {
                null
            }
            return C.LENGTH_UNSET.toLong()
        }
        override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
            manifest?.let { return it.read(buffer, offset, length) }
            return try {
                Thread.sleep(Long.MAX_VALUE)
                C.RESULT_END_OF_INPUT
            } catch (_: InterruptedException) {
                throw InterruptedIOException()
            }
        }
        override fun close() = Unit
    }
}
