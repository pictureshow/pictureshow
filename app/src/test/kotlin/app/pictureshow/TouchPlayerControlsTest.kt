/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package app.pictureshow

import android.app.Application
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.graphics.Bitmap
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.click
import androidx.compose.ui.test.doubleClick
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.dp
import androidx.media3.common.Player
import androidx.media3.common.SimpleBasePlayer
import app.pictureshow.core.Account
import app.pictureshow.core.Chapter
import app.pictureshow.core.ClientIdentity
import app.pictureshow.core.ClientResult
import app.pictureshow.core.MediaItem
import app.pictureshow.core.MediaSegment
import app.pictureshow.core.SegmentType
import app.pictureshow.core.Server
import app.pictureshow.core.TrickplayInfo
import app.pictureshow.core.TrickplayTile
import app.pictureshow.core.User
import app.pictureshow.core.playback.MediaSourceInfo
import app.pictureshow.core.playback.PlayDecision
import app.pictureshow.core.playback.PlayMethod
import com.google.common.util.concurrent.Futures
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import java.io.ByteArrayOutputStream
import kotlin.math.abs
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.float
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.LooperMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30], application = Application::class, qualifiers = "w400dp-h800dp-port-xhdpi")
@LooperMode(LooperMode.Mode.PAUSED)
class TouchPlayerControlsTest {
    // The still-watching count (PLAY-30) is process-wide; each test starts as a viewer who just pressed something.
    @org.junit.Before
    fun freshViewer() = ViewerInput.input()

    @get:Rule(order = -2)
    val timeLimit = PerTestTimeLimit(180)

    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>(effectContext = kotlinx.coroutines.test.StandardTestDispatcher())
    private val account = Account(Server("server", "Server", "https://example.test", "12"), User("viewer", "Viewer"), "fake")
    private lateinit var output: Media3PlaybackOutput
    private lateinit var decoder: Decoder
    private lateinit var host: PlaybackHostState
    private var exits = 0
    private var liveFontScale by androidx.compose.runtime.mutableStateOf<Float?>(null)
    private var playerShown by androidx.compose.runtime.mutableStateOf(true)

    @After fun cleanup() {
        compose.runOnIdle {
            if (::decoder.isInitialized) decoder.release()
            if (::output.isInitialized) output.release()
        }
    }

    @Test fun tapHidesAndShowsControls() {
        launch()
        compose.onNodeWithTag("touch:toggle").assertIsDisplayed()
        compose.onNodeWithTag("touch:gestures").performClick()
        compose.mainClock.advanceTimeBy(400)
        compose.onNodeWithTag("touch:toggle").assertDoesNotExist()
        assertEquals("Show controls", compose.onNodeWithTag("touch:gestures").fetchSemanticsNode().config[SemanticsActions.OnClick].label)
        compose.onNodeWithTag("touch:gestures").performClick()
        compose.mainClock.advanceTimeBy(400)
        compose.onNodeWithTag("touch:toggle").assertIsDisplayed()
    }

    // Recheck D5: hidden controls aren't composed, so nothing of them is left for a reader. The surface keeps its seek actions.
    @Test fun hiddenControlsLeaveTheAccessibilityTree() {
        launch()
        compose.onNodeWithContentDescription("Back 10 seconds").assertExists()
        compose.onNodeWithTag("touch:gestures").performClick()
        compose.mainClock.advanceTimeBy(400)
        compose.onNodeWithContentDescription("Back 10 seconds", useUnmergedTree = true).assertDoesNotExist()
        compose.onNodeWithContentDescription("Forward 10 seconds", useUnmergedTree = true).assertDoesNotExist()
        compose.onNodeWithTag("touch:panel", useUnmergedTree = true).assertDoesNotExist()
        val actions = compose.onNodeWithTag("touch:gestures").fetchSemanticsNode().config[SemanticsActions.CustomActions]
        assertEquals(listOf("Back 10 seconds", "Forward 10 seconds"), actions.map { it.label })
    }

    // Why a tree dump can list them: any accessibility client coming up, uiautomator too, brings the controls back on purpose.
    @Test fun anAccessibilityClientArrivingBringsHiddenControlsBack() {
        launch()
        compose.onNodeWithTag("touch:gestures").performClick()
        compose.mainClock.advanceTimeBy(400)
        compose.onNodeWithContentDescription("Back 10 seconds", useUnmergedTree = true).assertDoesNotExist()
        compose.runOnIdle {
            val manager = compose.activity.getSystemService(
                android.content.Context.ACCESSIBILITY_SERVICE
            ) as android.view.accessibility.AccessibilityManager
            org.robolectric.Shadows.shadowOf(manager).setScreenReader(true)
        }
        compose.mainClock.advanceTimeBy(400)
        compose.onNodeWithContentDescription("Back 10 seconds").assertExists()
    }

    // PLAY-04: the shared 10 s, not a shorter touch one.
    @Test fun playingHidesAfterTenSecondsAndPausePinsControls() {
        compose.mainClock.autoAdvance = false
        launch()
        compose.mainClock.advanceTimeBy(9_000)
        compose.onNodeWithTag("touch:toggle").assertIsDisplayed()
        compose.mainClock.advanceTimeBy(1_100)
        compose.onNodeWithTag("touch:toggle").assertDoesNotExist()
        compose.runOnIdle { decoder.pause() }
        compose.mainClock.advanceTimeByFrame()
        compose.waitForIdle()
        compose.mainClock.advanceTimeBy(6_000)
        compose.onNodeWithTag("touch:toggle").assertIsDisplayed()
        compose.onNodeWithContentDescription("Play").assertIsDisplayed()
    }

    @Test fun leftAndRightDoubleTapSeekTenSecondsAndClamp() {
        launch(paused = true)
        compose.onNodeWithTag("touch:gestures").performTouchInput { doubleClick(Offset(width * 0.2f, height * 0.3f)) }
        compose.runOnIdle { assertEquals(10_000, host.position) }
        compose.onNodeWithTag("touch:gestures").performTouchInput { doubleClick(Offset(width * 0.8f, height * 0.3f)) }
        compose.runOnIdle { assertEquals(20_000, host.position) }
        compose.onNodeWithTag("touch:scrubber").performSemanticsAction(SemanticsActions.SetProgress) { assertTrue(it(58_000f)) }
        compose.onNodeWithTag("touch:gestures").performTouchInput { doubleClick(Offset(width * 0.8f, height * 0.3f)) }
        compose.runOnIdle { assertEquals(60_000, host.position) }
        compose.onNodeWithTag("touch:scrubber").performSemanticsAction(SemanticsActions.SetProgress) { assertTrue(it(2_000f)) }
        compose.onNodeWithTag("touch:gestures").performTouchInput { doubleClick(Offset(width * 0.2f, height * 0.3f)) }
        compose.runOnIdle { assertEquals(0, host.position) }
    }

    @Test fun scrubberSemanticsCommitsAbsolutePositionToDecoder() {
        launch(paused = true)
        compose.onNodeWithTag("touch:scrubber").performSemanticsAction(SemanticsActions.SetProgress) { assertTrue(it(37_000f)) }
        compose.runOnIdle {
            assertEquals(37_000, host.position)
            assertEquals(37_000, decoder.currentPosition)
        }
    }

    @Test fun quickDoubleTapsAccumulateAgainstTheLastTarget() {
        launch(paused = true)
        repeat(2) { compose.onNodeWithTag("touch:gestures").performTouchInput { doubleClick(Offset(width * 0.8f, height * 0.3f)) } }
        compose.runOnIdle { assertEquals(40_000, decoder.seeks.last()) }
    }

    @Test fun scrubberDragPreviewsBeforeCommitAndCommitsOnRelease() {
        launch(paused = true)
        compose.onNodeWithTag("touch:scrubber").performTouchInput {
            down(Offset(width * 0.25f, height / 2f))
            moveTo(Offset(width * 0.7f, height / 2f))
        }
        compose.runOnIdle {
            assertEquals(20_000, host.position, "Dragging previews without committing")
            assertEquals(20_000, decoder.currentPosition, "The decoder must not seek until release")
        }
        compose.onNodeWithTag("touch:scrubber").performTouchInput { up() }
        compose.runOnIdle {
            assertTrue(host.position > 20_000)
            assertEquals(host.position, decoder.currentPosition)
        }
    }

    @Test
    @Config(qualifiers = "w800dp-h360dp-land-xhdpi")
    fun loadedThumbnailDoesNotMoveSliderDuringHeldDrag() {
        launch(paused = true)
        val info = TrickplayInfo(16, 9, 10, 6, 60, 1_000)
        val image = ByteArrayOutputStream().also {
            Bitmap.createBitmap(160, 54, Bitmap.Config.ARGB_8888).compress(Bitmap.CompressFormat.PNG, 100, it)
        }.toByteArray()
        val http = HttpClient(MockEngine { respond(image) })
        val cache = TrickplayCache(http, account, ClientIdentity("Phone", "device"), "movie")
        try {
            // Load the actual sheet before the gesture, so the test includes bitmap layout.
            runBlocking { checkNotNull(cache.thumbnail("source", TrickplayTile(info, 0, 0, 0))) }
            compose.runOnIdle {
                host.metadata = host.metadata.copy(trickplay = mapOf("source" to mapOf("16" to info)))
                host.tiles = cache
                host.stateSource = androidx.compose.runtime.mutableStateOf(
                    PlaybackState(
                        preparing = false,
                        decision = PlayDecision(
                            "movie",
                            MediaSourceInfo(id = "source"),
                            PlayMethod.DirectPlay,
                            "https://example.test/video",
                            emptyMap(),
                            "session"
                        )
                    )
                )
            }
            val before = compose.onNodeWithTag("touch:scrubber").fetchSemanticsNode().boundsInRoot
            compose.onNodeWithTag("touch:scrubber").performTouchInput {
                down(Offset(width * 0.3f, height / 2f))
                moveTo(Offset(width * 0.7f, height / 2f))
            }
            compose.onNodeWithTag("touch:thumbnail").assertIsDisplayed()
            val during = compose.onNodeWithTag("touch:scrubber").fetchSemanticsNode().boundsInRoot
            assertEquals(before.center.y, during.center.y, "A loaded preview must not move the track away from the held finger")
            compose.runOnIdle { assertEquals(20_000, decoder.currentPosition) }
            compose.onNodeWithTag("touch:scrubber").performTouchInput { up() }
            compose.runOnIdle {
                assertTrue(host.position > 20_000)
                assertEquals(host.position, decoder.currentPosition)
            }
        } finally {
            cache.close()
            http.close()
        }
    }

    @Test fun heldScrubberSuspendsAutomaticNextEpisodeCountdown() {
        launch()
        compose.mainClock.autoAdvance = false
        compose.runOnIdle {
            // Default KeepScenes: inside the last tenth of the 60 s item, where its card appears.
            host.position = 55_000
            host.segments = listOf(MediaSegment("outro", SegmentType.Outro, 450_000_000, 600_000_000))
            host.nextLookup = EpisodeLookup(0, ClientResult.Success(MediaItem("next", "Another episode")))
        }
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
        compose.mainClock.autoAdvance = false
        compose.onNodeWithTag("next:play").assertIsDisplayed()
        compose.onNodeWithTag("touch:scrubber").performTouchInput {
            down(Offset(width * 0.8f, height / 2f))
            moveTo(Offset(width * 0.3f, height / 2f))
        }
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
        compose.mainClock.autoAdvance = false
        compose.mainClock.advanceTimeBy(15_000)
        compose.runOnIdle { assertEquals(0, exits, "Continuation must not replace the item during a held seek") }
        compose.onNodeWithTag("next:play").assertIsDisplayed()
        compose.onNodeWithTag("touch:scrubber").performTouchInput { up() }
        compose.runOnIdle {
            assertTrue(decoder.seeks.last() < 45_000, "Release commits the seek back before the outro")
            assertEquals(host.position, decoder.seeks.last())
        }
    }

    // PLAY-06 on the phone: from the resume point, at the speed the viewer chose.
    @Test fun endsAtCountsFromWhereItIsAtTheChosenSpeed() {
        launch()
        compose.runOnIdle {
            host.duration = 4 * 3_600_000L
            host.position = 2 * 3_600_000L
            output.setSpeed(2f)
        }
        settled()

        fun inAnHour() = "Ends at " + android.text.format.DateFormat.getTimeFormat(compose.activity)
            .format(java.util.Date(System.currentTimeMillis() + 3_600_000L))
        val before = inAnHour()
        compose.runOnIdle { host.position += 1 }
        compose.waitForIdle()
        val shown = compose.onNodeWithTag("touch:ends-at").fetchSemanticsNode().config[SemanticsProperties.Text].single().text
        assertTrue(shown in setOf(before, inAnHour()), "$shown, expected $before")
    }

    @Test fun allSheetsOpenAndDoneDismisses() {
        launch()
        TouchPlayerSheet.entries.forEach { sheet ->
            openSheet(sheet)
            compose.onNodeWithTag("touch:sheet:$sheet").assertIsDisplayed()
            compose.onNodeWithText("Done").performClick()
            compose.onNodeWithTag("touch:sheet:$sheet").assertDoesNotExist()
        }
    }

    @Test fun chapterSelectionSeeksAndDismisses() {
        launch()
        openSheet(TouchPlayerSheet.Chapters)
        compose.onNodeWithTag("touch:chapter:1").performClick()
        compose.runOnIdle { assertEquals(30_000, host.position) }
        compose.onNodeWithTag("touch:sheet:Chapters").assertDoesNotExist()
    }

    // TOUCH-11 (phone review P-4): a sheet takes Back first; with the controls showing, Back leaves rather than hiding them.
    @Test fun systemBackClosesTheSheetThenLeavesWithTheControlsShowing() {
        launch()
        compose.onNodeWithTag("touch:open:Audio").performClick()
        back()
        compose.onNodeWithTag("touch:sheet:Audio").assertDoesNotExist()
        compose.onNodeWithTag("touch:toggle").assertIsDisplayed()
        compose.runOnIdle { assertEquals(0, exits) }
        back()
        back()
        compose.runOnIdle { assertEquals(1, exits) }
    }

    @Test fun systemBackLeavesAPausedPlayerTheSameWay() {
        launch(paused = true)
        compose.onNodeWithTag("touch:open:Audio").performClick()
        back()
        compose.onNodeWithTag("touch:sheet:Audio").assertDoesNotExist()
        compose.onNodeWithTag("touch:toggle").assertIsDisplayed()
        compose.runOnIdle { assertEquals(0, exits) }
        back()
        compose.runOnIdle { assertEquals(1, exits) }
    }

    @Test fun systemBackWithTheControlsHiddenLeavesToo() {
        launch()
        compose.onNodeWithTag("touch:gestures").performClick()
        compose.mainClock.advanceTimeBy(400)
        compose.onNodeWithTag("touch:toggle").assertDoesNotExist()
        back()
        compose.runOnIdle { assertEquals(1, exits) }
    }

    // P-4: the visible way out, first in the panel's title row, with a spoken name.
    @Test fun theCloseArrowLeavesThePlayerOnce() {
        launch()
        compose.onNodeWithContentDescription("Close player").assertIsDisplayed().assertHasClickAction()
        compose.onNodeWithTag("touch:close").performClick()
        compose.runOnIdle { assertEquals(1, exits) }
    }

    // The sheet measures once as it opens: choices prepared with the player mean it never measures a waiting line.
    @Test fun aTrackSheetOpensWithItsChoicesAlreadyThere() {
        launch()
        decided(PlayMethod.DirectPlay)
        compose.waitUntil(5_000) { host.state.decision != null }
        Thread.sleep(200) // the labels are prepared on a background dispatcher
        settled()
        compose.mainClock.autoAdvance = false
        compose.onNodeWithTag("touch:open:Audio").performClick()
        compose.mainClock.advanceTimeByFrame()
        compose.onNodeWithText("Waiting for playback information…").assertDoesNotExist()
        settled()
    }

    // Phone 15b: a paused player with no controls looks dead, however the controls came to be down.
    @Test fun comingBackToAPausedPlayerShowsTheControls() {
        launch(paused = true)
        compose.onNodeWithTag("touch:gestures").performClick()
        compose.mainClock.advanceTimeBy(400)
        settled()
        compose.onNodeWithTag("touch:toggle").assertDoesNotExist()
        compose.runOnIdle { output.setForeground(false) }
        compose.waitForIdle()
        compose.runOnIdle { output.setForeground(true) }
        settled()
        compose.onNodeWithTag("touch:toggle").assertIsDisplayed()
    }

    // Tablet N1: every rate's word starts on the column's edge.
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(qualifiers = "w411dp-h914dp-port-xxhdpi")
    @Test
    fun speedIsANamedIconOnTheSecondaryRow() {
        launch()
        settled()
        assertIconLayout()
    }

    // Phone T2: a wide window holds the notice beside the column, so Skip stays at the top, on the player's one edge.
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(qualifiers = "w914dp-h411dp-land-xxhdpi")
    @Test
    fun aWideWindowHoldsTheNoticeBesideTheActions() {
        launch()
        decided(PlayMethod.Transcode)
        compose.runOnIdle { host.segments = listOf(MediaSegment("intro", SegmentType.Intro, 0, 600_000_000)) }
        settled()
        val notice = bounds("touch:conversion-notice")
        val actions = bounds("touch:actions")
        assertTrue(notice.right + 12.dp <= actions.left + 16.dp + 1.dp, "notice $notice beside column $actions")
        assertTrue(bounds("touch:skip").top < 24.dp, "Skip at the top: ${bounds("touch:skip")}")
        assertEquals(914f - 16f, bounds("touch:skip").right.value, 1f)
    }

    @Test fun subtitleDelayIsBoundedAndResettable() {
        launch()
        compose.runOnIdle {
            val source = MediaSourceInfo(
                id = "source",
                mediaStreams = listOf(
                    app.pictureshow.core.playback.MediaStream(
                        type = app.pictureshow.core.playback.MediaStreamType.Subtitle,
                        index = 3,
                        language = "en",
                        codec = "srt"
                    )
                )
            )
            host.stateSource = androidx.compose.runtime.mutableStateOf(
                PlaybackState(
                    preparing = false,
                    decision = PlayDecision("movie", source, PlayMethod.DirectPlay, "https://example.test/video", emptyMap(), "session")
                )
            )
        }
        compose.waitForIdle()
        compose.onNodeWithTag("touch:open:Subtitles").performClick()
        compose.onNodeWithText("Later").performClick()
        compose.runOnIdle { assertEquals(100, host.subtitleDelayMs) }
        compose.onNodeWithText("Reset").performClick()
        compose.runOnIdle { assertEquals(0, host.subtitleDelayMs) }
        // Held, it keeps going and speeds up; letting go doesn't add a step of its own.
        compose.mainClock.autoAdvance = false
        compose.onNodeWithText("Later").performTouchInput { down(center) }
        compose.mainClock.advanceTimeBy(3_000)
        compose.onNodeWithText("Later").performTouchInput { up() }
        val held = host.subtitleDelayMs
        assertTrue(held in 3_000..8_000, "held 3 s: $held")
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
        assertEquals(held, host.subtitleDelayMs)
        compose.onNodeWithText("Earlier").performClick()
        compose.runOnIdle { assertEquals(held - 100, host.subtitleDelayMs) }
    }

    // rc53 phone, landscape: with the last track chosen the sheet opened half-scrolled, Off cut under the title.
    @Config(qualifiers = "w914dp-h411dp-land-xxhdpi")
    @Test
    fun theSubtitlesSheetOpensAtTheTopInLandscapeAndSaysInSync() {
        launch()
        compose.runOnIdle {
            val source = MediaSourceInfo(
                id = "source",
                mediaStreams = listOf("en", "fr", "vi").mapIndexed { i, language ->
                    app.pictureshow.core.playback.MediaStream(
                        type = app.pictureshow.core.playback.MediaStreamType.Subtitle,
                        index = 3 + i,
                        language = language,
                        codec = "srt"
                    )
                }
            )
            host.stateSource = androidx.compose.runtime.mutableStateOf(
                PlaybackState(
                    preparing = false,
                    decision = PlayDecision("movie", source, PlayMethod.DirectPlay, "https://example.test/video", emptyMap(), "session"),
                    subtitleIndex = 5
                )
            )
        }
        compose.waitForIdle()
        compose.onNodeWithTag("touch:open:Subtitles").performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithTag("touch:track:-1").fetchSemanticsNodes().isNotEmpty() }
        compose.waitForIdle()
        val list = compose.onNode(hasScrollAction() and hasAnyDescendant(hasTestTag("touch:track:-1")))
        // Bounds in root are clipped to the list, so a half-hidden Off would still look whole: read the scroll itself.
        val opened = list.fetchSemanticsNode().config[androidx.compose.ui.semantics.SemanticsProperties.VerticalScrollAxisRange]
        assertEquals(0f, opened.value(), "the sheet opens at the top, Off first")
        list.performScrollToNode(hasTestTag("touch:subtitle-delay"))
        compose.onNodeWithTag("touch:subtitle-delay").assertTextEquals("Subtitle delay: In sync")
    }

    // PLAY-08 (T-10): no subtitles at all reads as such, with no lone Off and no delay controls.
    @Test fun aVideoWithoutSubtitlesSaysSoInsteadOfOfferingDelay() {
        launch()
        decided(PlayMethod.DirectPlay)
        compose.onNodeWithTag("touch:open:Subtitles").performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithText("This video has no subtitles.").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Later").assertDoesNotExist()
        compose.onNodeWithText("Off").assertDoesNotExist()
    }

    @Test fun talkBackCanShowControlsAndReachEveryActionWithoutAutoHide() {
        compose.mainClock.autoAdvance = false
        compose.runOnIdle {
            val manager = compose.activity.getSystemService(
                android.content.Context.ACCESSIBILITY_SERVICE
            ) as android.view.accessibility.AccessibilityManager
            org.robolectric.Shadows.shadowOf(manager).setScreenReader(true)
        }
        launch()
        compose.mainClock.advanceTimeBy(12_000)
        compose.mainClock.autoAdvance = true
        compose.onNodeWithTag("touch:toggle").assertIsDisplayed().assertHasClickAction()
        compose.onNodeWithTag("touch:gestures").assertHasClickAction()
        assertEquals("Hide controls", compose.onNodeWithTag("touch:gestures").fetchSemanticsNode().config[SemanticsActions.OnClick].label)
        compose.onNodeWithTag("touch:gestures").performSemanticsAction(SemanticsActions.OnClick) { assertTrue(it()) }
        compose.waitForIdle()
        compose.onNodeWithTag("touch:toggle").assertDoesNotExist()
        assertEquals("Show controls", compose.onNodeWithTag("touch:gestures").fetchSemanticsNode().config[SemanticsActions.OnClick].label)
        compose.onNodeWithTag("touch:gestures").performSemanticsAction(SemanticsActions.OnClick) { assertTrue(it()) }
        compose.waitForIdle()
        compose.onNodeWithTag("touch:toggle").assertIsDisplayed().assertHasClickAction()
        compose.onNodeWithTag("touch:open:Audio").assertHasClickAction()
        compose.onNodeWithTag("touch:open:Subtitles").assertHasClickAction()
        compose.onNodeWithTag("touch:more").performClick()
        compose.onNodeWithTag("touch:open:Chapters").assertHasClickAction()
        compose.onNodeWithTag("touch:stop").assertHasClickAction()
        back()
        compose.onNodeWithTag("touch:scrubber").performSemanticsAction(SemanticsActions.SetProgress) { assertTrue(it(25_000f)) }
        compose.runOnIdle { assertEquals(25_000, decoder.seeks.last()) }
    }

    @Test fun speedSheetChangesTheViewingSpeedAndTheButtonNamesIt() {
        launch()
        assertSpeed("1×")
        compose.onNodeWithTag("touch:open:Speed").performClick()
        compose.onNodeWithText(PLAYBACK_SPEED_NOTE).assertIsDisplayed()
        compose.onNodeWithTag("touch:speed:150").performClick()
        compose.onNodeWithTag("touch:sheet:Speed").assertDoesNotExist()
        compose.runOnIdle { assertEquals(1.5f, output.speed.value.speed) }
        assertSpeed("1.5×")
    }

    @Test fun encodedAudioOnlyOffersNormalSpeed() {
        assertEquals(listOf(1f), availablePlaybackSpeeds(PlaybackSpeedState(encodedAudio = true)))
        assertTrue(availablePlaybackSpeeds(PlaybackSpeedState()).size > 1)
    }

    @Test fun playbackInfoSheetCarriesWhyWhatTheServerReportsAndWhatArrived() {
        launch()
        decided(PlayMethod.Transcode)
        openSheet(TouchPlayerSheet.Info)
        compose.onNodeWithTag("touch:info").assertIsDisplayed()
        listOf("Why the server converts this stream", "Server-reported media", "Stream received by this device").forEach {
            compose.onNodeWithText(it).performScrollTo().assertIsDisplayed()
        }
        compose.onNodeWithText(PLAYBACK_INFORMATION_NOTE).performScrollTo().assertIsDisplayed()
    }

    @Test fun playbackInfoExplainsAConversionOnlyWhenThereIsOne() {
        val sections = { method: PlayMethod ->
            playbackInformationSections(decision(method), 1, -1, null, androidx.media3.common.Tracks.EMPTY).map { it.title }
        }
        assertEquals("Why the server converts this stream", sections(PlayMethod.Transcode).first())
        assertEquals(
            listOf("Playback on this device", "Server-reported media", "Stream received by this device"),
            sections(PlayMethod.DirectPlay)
        )
    }

    @Test fun conversionNoticeNamesThisPhoneAndATapOpensPlaybackInfo() {
        launch()
        decided(PlayMethod.Transcode)
        compose.onNodeWithTag("touch:conversion-notice").assertIsDisplayed()
        compose.onNodeWithText(TOUCH_CONVERSION_NOTICE_ACTION, substring = true).assertIsDisplayed()
        compose.onNodeWithText("this phone", substring = true).assertIsDisplayed()
        compose.onNodeWithTag("touch:conversion-notice").performClick()
        compose.onNodeWithTag("touch:sheet:Info").assertIsDisplayed()
        compose.onNodeWithTag("touch:conversion-notice").assertDoesNotExist()
    }

    // The notice says why and how to fix it; at 1.3 font its longest line still clears the controls on the smallest phone.
    private fun noticeFitsAtALargerFont(render: String, waitsForControls: Boolean) {
        launch(fontScale = 1.3f)
        decided(PlayMethod.Transcode, reason = "VideoProfileNotSupported")
        settled()
        compose.onNodeWithTag("touch:panel").assertIsDisplayed()
        if (waitsForControls) {
            // No room above the controls: the notice waits rather than covering them, and comes when they hide.
            compose.onNodeWithTag("touch:conversion-notice").assertDoesNotExist()
            // A tap above the controls, which cover the middle of a short window, hides them.
            compose.onNodeWithTag("touch:gestures").performTouchInput { click(Offset(centerX, 24f)) }
            compose.mainClock.advanceTimeBy(400)
            settled()
            compose.onNodeWithTag("touch:panel").assertDoesNotExist()
        }
        compose.onNodeWithText("An 8-bit 1080p H.264 copy would play as it is", substring = true).assertIsDisplayed()
        val notice = bounds("touch:conversion-notice")
        val root = compose.onRoot().getBoundsInRoot()
        assertTrue(notice.left >= root.left && notice.right <= root.right && notice.bottom <= root.bottom, "inside: $notice in $root")
        val density = compose.onRoot().fetchSemanticsNode().layoutInfo.density.density
        compose.onAllNodesWithTag("touch:panel").fetchSemanticsNodes().forEach {
            assertTrue(notice.bottom <= (it.boundsInRoot.top / density).dp, "notice $notice clears the controls")
        }
        // Each action sits beside the notice or below it (the column's own top is padding, not a control).
        compose.onAllNodes(hasAnyAncestor(hasTestTag("touch:actions")) and hasClickAction()).fetchSemanticsNodes().forEach {
            val action = it.boundsInRoot
            val clear = (action.left / density).dp >= notice.right || (action.top / density).dp >= notice.bottom
            assertTrue(clear, "notice $notice clears $action")
        }
        saveRender(render)
    }

    private fun saveRender(name: String) {
        val image = compose.onRoot().captureToImage().asAndroidBitmap()
        val dir = java.io.File("build/reports/notice-renders").apply { mkdirs() }
        java.io.FileOutputStream(java.io.File(dir, "$name.png")).use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(qualifiers = "w360dp-h780dp-port-xxhdpi")
    @Test
    fun theNoticeFitsANarrowPhoneAtALargerFont() = noticeFitsAtALargerFont("phone-portrait-360x780-font1.3", waitsForControls = false)

    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(qualifiers = "w780dp-h360dp-land-xxhdpi")
    @Test
    fun theNoticeFitsAShortLandscapePhoneAtALargerFont() =
        noticeFitsAtALargerFont("phone-landscape-780x360-font1.3", waitsForControls = true)

    // TalkBack keeps the controls up, so a notice that waited for them would never be heard: it shows at once there.
    // Native graphics, so text measures as it does on a phone (the legacy shadow makes the notice tiny and it fits).
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(qualifiers = "w780dp-h360dp-land-xxhdpi")
    @Test
    fun aScreenReaderHearsTheNoticeOnAShortPhoneAtALargerFont() {
        launch(fontScale = 1.3f)
        compose.runOnIdle {
            val manager = compose.activity.getSystemService(
                android.content.Context.ACCESSIBILITY_SERVICE
            ) as android.view.accessibility.AccessibilityManager
            org.robolectric.Shadows.shadowOf(manager).setScreenReader(true)
        }
        compose.mainClock.advanceTimeBy(400)
        decided(PlayMethod.Transcode, reason = "VideoProfileNotSupported")
        settled()
        compose.onNodeWithTag("touch:panel").assertIsDisplayed()
        compose.onNodeWithTag("touch:conversion-notice").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "sw800dp-w800dp-h1280dp-xhdpi")
    fun conversionNoticeNamesThisTablet() {
        launch()
        decided(PlayMethod.Transcode)
        compose.onNodeWithText("this tablet", substring = true).assertIsDisplayed()
    }

    @Test fun conversionNoticeStaysOffWhenDirectPlayOrSwitchedOff() {
        launch()
        decided(PlayMethod.DirectPlay)
        compose.onNodeWithTag("touch:conversion-notice").assertDoesNotExist()
        compose.runOnIdle { host.localPreferences = host.localPreferences.copy(conversionNotice = false) }
        decided(PlayMethod.Transcode)
        compose.onNodeWithTag("touch:conversion-notice").assertDoesNotExist()
    }

    @Test fun conversionNoticeLeavesAfterTenSeconds() {
        launch()
        decided(PlayMethod.Transcode)
        compose.onNodeWithTag("touch:conversion-notice").assertIsDisplayed()
        compose.mainClock.advanceTimeBy(CONVERSION_NOTICE_MS + 500)
        compose.onNodeWithTag("touch:conversion-notice").assertDoesNotExist()
    }

    @Test fun deferredNextWaitsForPlayWithoutACountdownAndThePlayButtonTakesIt() {
        var played: MediaItem? = null
        launch(paused = true, onNext = { played = it })
        val next = MediaItem("next", "Another episode")
        compose.runOnIdle {
            host.advanceReported = true
            host.deferredNext = next
        }
        compose.onNodeWithTag("next:play").assertIsDisplayed()
        compose.onNodeWithText("Next episode · ", substring = true).assertDoesNotExist()
        compose.mainClock.advanceTimeBy(20_000)
        compose.runOnIdle { assertEquals(null, played, "A deferred next never starts itself") }
        compose.onNodeWithTag("touch:toggle").performClick()
        compose.runOnIdle { assertEquals(next, played) }
    }

    @Test fun readerGetsSeekActionsWithoutShowingControlsAndNamedSteps() {
        launch()
        compose.onNodeWithContentDescription("Back 10 seconds").assertHasClickAction()
        compose.onNodeWithContentDescription("Forward 10 seconds").assertHasClickAction()
        compose.onNodeWithTag("touch:gestures").performClick()
        compose.mainClock.advanceTimeBy(400)
        val actions = compose.onNodeWithTag("touch:gestures").fetchSemanticsNode().config[SemanticsActions.CustomActions]
        assertEquals(listOf("Back 10 seconds", "Forward 10 seconds"), actions.map { it.label })
        compose.runOnIdle { assertTrue(actions.first().action!!()) }
        compose.runOnIdle { assertTrue(decoder.seeks.last() in 10_000..12_000, "A step moves from where playback really is") }
    }

    @Test fun scrubberSpeaksThePositionInWordsAndNeverPerTick() {
        launch(paused = true)
        val spoken = { compose.onNodeWithTag("touch:scrubber").fetchSemanticsNode().config[SemanticsProperties.StateDescription] }
        compose.waitForIdle()
        val first = spoken()
        assertEquals(spokenPlaybackPosition(20_000, 60_000), first)
        compose.runOnIdle { host.position = 21_000 }
        compose.waitForIdle()
        assertEquals(first, spoken(), "A paused clock's tick must not change what the reader hears")
    }

    // Skip sits at the card's end, so the inner margin matches both sides, and Cancel stays put whether it comes or goes.
    @Test fun skipEndsOnTheCardsMarginAndCancelHoldsStill() {
        var skip by mutableStateOf<String?>(null)
        compose.setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
                Box(Modifier.width(360.dp)) {
                    TouchNextEpisodeCard("Another episode", 12, true, onPlay = {}, onCancel = {}, skipLabel = skip)
                }
            }
        }
        compose.waitForIdle()
        val cancel = compose.onNodeWithTag("next:cancel").getBoundsInRoot()
        compose.runOnIdle { skip = "Skip credits" }
        compose.waitForIdle()
        assertEquals(cancel, compose.onNodeWithTag("next:cancel").getBoundsInRoot())
        assertEquals(
            compose.onNodeWithTag("next:card").getBoundsInRoot().right.value - 12f,
            compose.onNodeWithTag("touch:skip").getBoundsInRoot().right.value,
            1f
        )
    }

    @Test fun readerHearsTheNextEpisodeArriveAndCanActOnIt() {
        var plays = 0
        var cancels = 0
        compose.setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
                TouchNextEpisodeCard(
                    "Another episode",
                    12,
                    false,
                    onPlay = { plays++ },
                    onCancel = { cancels++ },
                    announcement = "Season 1, Episode 2, Another episode"
                )
            }
        }
        compose.onNodeWithContentDescription("Next episode, Season 1, Episode 2, Another episode").assert(
            androidx.compose.ui.test.SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite)
        )
        compose.onNodeWithContentDescription("Play now, next episode, Season 1, Episode 2, Another episode").performClick()
        compose.onNodeWithContentDescription("Cancel next episode").performClick()
        compose.runOnIdle { assertEquals(1 to 1, plays to cancels) }
    }

    @Test fun errorCardSaysWhenProgressCouldNotBeSaved() {
        launch()
        compose.runOnIdle {
            val failed = PlaybackState(preparing = false, error = "Playback failed", reportError = "Offline")
            host.stateSource = androidx.compose.runtime.mutableStateOf(failed)
        }
        compose.onNodeWithText("Could not save progress: Offline").assertIsDisplayed()
    }

    @Test fun leavingDoesNotBringTheControlsBackWhileTheExitFinishes() {
        launch()
        compose.onNodeWithTag("touch:gestures").performClick()
        compose.mainClock.advanceTimeBy(400)
        settled()
        compose.onNodeWithTag("touch:toggle").assertDoesNotExist()
        compose.runOnIdle {
            host.exitRequested = true
            decoder.pause()
        }
        settled()
        compose.onNodeWithTag("touch:toggle").assertDoesNotExist()
    }

    private fun settled() {
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
    }

    private fun creditsCard(position: Long = 50_000, earlyNext: Boolean = true) {
        compose.runOnIdle {
            if (earlyNext) host.enableCreditsCountdown()
            host.position = position
            host.segments = listOf(MediaSegment("outro", SegmentType.Outro, 450_000_000, 600_000_000))
            host.nextLookup = EpisodeLookup(0, ClientResult.Success(MediaItem("next", "Another episode")))
        }
        settled()
    }

    private fun bounds(tag: String) = compose.onNodeWithTag(tag).getBoundsInRoot()

    @Test fun keepScenesCardOffersManualPlayWithoutEarlyCountdown() {
        launch()
        // KeepScenes ignores the credits; on this 60 s item its card comes for the last tenth.
        creditsCard(position = 55_000, earlyNext = false)
        compose.onNodeWithText("s left", substring = true).assertDoesNotExist()
        compose.onNodeWithTag("next:play").assertIsDisplayed()
    }

    // TOUCH-13: a number shows only while it is really counting.
    @Test fun nextCardCountsOnlyWhileTheCountdownRuns() {
        launch()
        creditsCard()
        compose.onNodeWithText("Next episode · ", substring = true).assertIsDisplayed()
        compose.runOnIdle { decoder.pause() }
        settled()
        compose.onNodeWithText("s left", substring = true).assertDoesNotExist()
        compose.onNodeWithTag("next:play").assertIsDisplayed()
    }

    @Test fun nextCardShowsNoCountdownAfterABackgroundReturn() {
        launch()
        creditsCard()
        compose.runOnIdle {
            output.setForeground(false)
            output.setForeground(true)
        }
        settled()
        compose.onNodeWithText("s left", substring = true).assertDoesNotExist()
        compose.onNodeWithTag("next:play").assertIsDisplayed()
    }

    // TOUCH-13, at the call site: with no credits the number is real time at the current speed, not media time.
    @Test fun aNoCreditsCardCountsRealTimeAtTwiceSpeed() {
        launch()
        compose.onNodeWithTag("touch:open:Speed").performClick()
        settled()
        compose.onNodeWithTag("touch:speed:200").performScrollTo().performClick()
        settled()
        compose.runOnIdle {
            host.enableCreditsCountdown()
            // Inside the last tenth of the 60 s item, where a short item's card appears: 4 s of media at 2x is 2 s.
            host.position = 56_000
            host.nextLookup = EpisodeLookup(0, ClientResult.Success(MediaItem("next", "Another episode")))
        }
        settled()
        compose.onNodeWithText("Next episode · 2 s left").assertIsDisplayed()
    }

    // Tablet B1: a tap aimed at Cancel lands on Cancel, whatever else is happening.
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(qualifiers = "sw800dp-w1280dp-h800dp-land-mdpi")
    @Test
    fun cancelKeepsOnePlaceWithControlsShownOrHiddenAndWithOrWithoutSkip() {
        launch()
        compose.runOnIdle { host.deferredNext = MediaItem("next", "Another episode") }
        settled()
        val shown = bounds("next:cancel")
        compose.onNodeWithTag("touch:gestures").performClick()
        compose.mainClock.advanceTimeBy(400)
        settled()
        compose.onNodeWithTag("touch:toggle").assertDoesNotExist()
        assertEquals(shown, bounds("next:cancel"), "hiding the controls moved Cancel")
        compose.runOnIdle {
            host.position = 50_000
            host.segments = listOf(MediaSegment("outro", SegmentType.Outro, 450_000_000, 600_000_000))
        }
        settled()
        assertEquals(1, compose.onAllNodesWithTag("touch:skip").fetchSemanticsNodes().size, "Skip travels inside the card")
        assertTrue(bounds("touch:skip").let { it.top >= bounds("next:card").top && it.bottom <= bounds("next:card").bottom })
        assertEquals(shown, bounds("next:cancel"), "Skip arriving moved Cancel")
    }

    @Test fun cardsAndSkipShareOneRightEdge() {
        launch()
        compose.runOnIdle {
            host.position = 10_000
            host.segments = listOf(MediaSegment("intro", SegmentType.Intro, 0, 200_000_000))
        }
        settled()
        val skip = bounds("touch:skip")
        compose.runOnIdle { host.deferredNext = MediaItem("next", "Another episode") }
        settled()
        assertEquals(skip.right, bounds("next:card").right)
    }

    @Test fun narrowNoticeAndNextCardDoNotOverlap() {
        launch()
        decided(PlayMethod.Transcode)
        compose.runOnIdle { host.deferredNext = MediaItem("next", "Another episode") }
        settled()
        assertTrue(bounds("touch:conversion-notice").bottom <= bounds("next:card").top)
    }

    // TOUCH-13: Cancel never moves, across the notice's end too.
    @Test fun theNoticeEndingLeavesTheNextCardWhereItIs() {
        launch()
        decided(PlayMethod.Transcode)
        compose.runOnIdle { host.deferredNext = MediaItem("next", "Another episode") }
        settled()
        val cancel = bounds("next:cancel")
        compose.onNodeWithTag("touch:conversion-notice").assertIsDisplayed()
        compose.mainClock.advanceTimeBy(CONVERSION_NOTICE_MS + 100)
        compose.waitForIdle()
        compose.onNodeWithTag("touch:conversion-notice").assertDoesNotExist()
        assertEquals(cancel, bounds("next:cancel"))
    }

    @Test fun aFontChangeLetsGoOfTheGapHeldFromTheOldSize() {
        launch()
        decided(PlayMethod.Transcode)
        compose.runOnIdle {
            host.segments = listOf(MediaSegment("intro", SegmentType.Intro, 150_000_000, 300_000_000))
        }
        settled()
        val held = bounds("touch:skip")
        compose.runOnIdle { liveFontScale = 1.8f }
        settled()
        compose.onNodeWithTag("touch:conversion-notice").assertIsDisplayed()
        compose.runOnIdle { liveFontScale = 1f }
        settled()
        assertEquals(held, bounds("touch:skip"))
    }

    // The More menu drops down over the card's corner and hid its Cancel (play-through ph13): the card steps aside while
    // the menu is open and comes back, uncancelled, when it closes.
    @Test fun moreMenuAndNextCardNeverCoverEachOther() {
        launch()
        creditsCard(position = 55_000, earlyNext = false)
        compose.onNodeWithTag("next:cancel").assertIsDisplayed()
        compose.onNodeWithTag("touch:more").performClick()
        settled()
        compose.onNodeWithTag("touch:stop").assertIsDisplayed()
        compose.onNodeWithTag("next:card").assertDoesNotExist()
        compose.onNodeWithTag("next:cancel").assertDoesNotExist()
        compose.runOnIdle { compose.activity.onBackPressedDispatcher.onBackPressed() }
        settled()
        compose.onNodeWithTag("touch:stop").assertDoesNotExist()
        compose.runOnIdle { assertEquals(0, exits, "Back closed the menu, not the player") }
        compose.onNodeWithTag("next:cancel").assertIsDisplayed()
    }

    @Test fun stopsTargetAnswersRightToItsEdge() {
        launch()
        settled()
        compose.onNodeWithTag("touch:more").performClick()
        compose.onNodeWithTag("touch:stop").performTouchInput { click(Offset(width - 2f, height / 2f)) }
        compose.waitForIdle()
        compose.runOnIdle { assertEquals(1, exits) }
    }

    @Test fun theNoticeGapClosesOnceTheColumnIsEmpty() {
        launch()
        decided(PlayMethod.Transcode)
        compose.runOnIdle {
            host.segments = listOf(MediaSegment("intro", SegmentType.Intro, 150_000_000, 300_000_000))
        }
        settled()
        val held = bounds("touch:skip")
        assertTrue(bounds("touch:conversion-notice").bottom <= held.top)
        compose.mainClock.advanceTimeBy(CONVERSION_NOTICE_MS + 100)
        compose.waitForIdle()
        assertEquals(held, bounds("touch:skip"), "Skip keeps its place when the notice ends")
        compose.runOnIdle { host.position = 40_000 }
        settled()
        compose.onNodeWithTag("touch:skip").assertDoesNotExist()
        compose.runOnIdle { host.position = 20_000 }
        settled()
        assertTrue(bounds("touch:skip").top < held.top, "the next Skip starts at the top")
    }

    // Phone B9: the most used control moves nothing when it changes.
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Test
    fun playAndPauseTakeOneWidth() {
        launch()
        settled()
        val pausing = listOf("touch:toggle", "touch:back10", "touch:forward10", "touch:more").map(::bounds)
        compose.onNodeWithTag("touch:toggle").performClick()
        settled()
        compose.onNodeWithContentDescription("Play").assertIsDisplayed()
        assertEquals(pausing, listOf("touch:toggle", "touch:back10", "touch:forward10", "touch:more").map(::bounds))
    }

    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(qualifiers = "w320dp-h700dp-port-xhdpi")
    @Test
    fun qualityActionSharesTheTitleLineAndLeavesTransportAndOptionsSeparate() {
        launch(fontScale = 1.5f)
        decided(PlayMethod.DirectPlay)
        settled()
        val quality = bounds("touch:quality")
        val title = bounds("touch:title")
        assertTrue(title.right <= quality.left)
        assertTrue(quality.right <= bounds("touch:panel").right)
        assertTrue(bounds("touch:toggle").bottom <= quality.top, "Transport stays above the bottom title/Quality panel")
        assertTrue(quality.right - quality.left >= 48.dp)
        val before = host.position
        compose.onNodeWithTag("touch:quality").performClick()
        compose.runOnIdle { assertNull(host.qualityOverrideMbps) }
        compose.onNodeWithTag("player:quality-choice:4").performClick()
        compose.runOnIdle {
            assertEquals(4, host.qualityOverrideMbps)
            assertEquals(before, host.position)
        }
        compose.onNodeWithTag("touch:quality").assert(
            SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "4 Mbps")
        )
        compose.onNodeWithTag("touch:quality").performClick()
        compose.onNodeWithTag("player:quality-choice:auto").performClick()
        compose.runOnIdle {
            assertNull(host.qualityOverrideMbps)
            assertEquals(before, host.position)
        }
        compose.onNodeWithTag("touch:quality").assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Auto"))
    }

    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(qualifiers = "w1600dp-h700dp-land-xhdpi")
    @Test
    fun speedDoesNotReserveAnInvisibleOptionBeforePlaybackInfo() {
        launch(cast = null)
        settled()
        val audio = bounds("touch:open:Audio")
        val subtitles = bounds("touch:open:Subtitles")
        val speed = bounds("touch:open:Speed")
        val more = bounds("touch:more")
        assertEquals(audio.top.value, speed.top.value, 1f)
        assertEquals(speed.top.value, more.top.value, 1f)
        assertEquals((subtitles.left - audio.right).value, (speed.left - subtitles.right).value, 1f)
        assertEquals((speed.left - subtitles.right).value, (more.left - speed.right).value, 1f)
        assertEquals((audio.right - audio.left).value, (speed.right - speed.left).value, 1f)
        compose.onNodeWithTag("touch:more").performClick()
        compose.onNodeWithTag("touch:open:Chapters").assertIsDisplayed()
        compose.onNodeWithTag("touch:open:Info").assertIsDisplayed()
    }

    // Phone B4: a deliberate layout, not wherever the width ran out.
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Test
    fun portraitCentersTransportAboveOneSecondaryIconRow() {
        launch()
        settled()
        assertIconLayout()
    }

    // TOUCH-03: at a large font nothing in the transport is squeezed or pushed off the panel.
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(qualifiers = "w320dp-h700dp-port-xhdpi")
    @Test
    fun aLargeFontKeepsTheTransportWhole() {
        launch(fontScale = 1.5f)
        settled()
        assertIconLayout()
    }

    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(qualifiers = "w914dp-h411dp-land-xxhdpi")
    @Test
    fun landscapeCentersTransportAboveTheSecondaryRow() {
        launch()
        settled()
        assertIconLayout()
    }

    // Phone B3: on a short window every rate shows at once, and the video stays in view.
    @Config(qualifiers = "w914dp-h411dp-land-xxhdpi")
    @Test
    fun speedOnAShortWindowIsOneRowWithEveryRateInView() {
        launch()
        compose.onNodeWithTag("touch:open:Speed").performClick()
        settled()
        val row = bounds("touch:speed:50").top
        listOf(50, 75, 100, 125, 150, 175, 200).forEach {
            compose.onNodeWithTag("touch:speed:$it").assertIsDisplayed()
            assertEquals(row, bounds("touch:speed:$it").top)
        }
        compose.onNodeWithTag("touch:speed:100").assertIsSelected()
        compose.onNodeWithTag("touch:speed:200").performClick()
        settled()
        assertSpeed("2×")
    }

    // PLAY-25: panel entry is the current rate.
    @Config(qualifiers = "w620dp-h500dp-land-xhdpi")
    @Test
    fun speedListOpensOnTheCurrentRate() {
        launch()
        compose.onNodeWithTag("touch:open:Speed").performClick()
        settled()
        compose.onNodeWithTag("touch:speed:200").performScrollTo().performClick()
        settled()
        compose.onNodeWithTag("touch:open:Speed").performClick()
        settled()
        compose.onNodeWithTag("touch:speed:200").assertIsDisplayed().assertIsSelected()
    }

    // Phone B5, B6: the one shared row, and a header on one line.
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Test
    fun sheetChoicesAreRadioRowsAndDoneSitsOnTheTitleLine() {
        launch()
        compose.onNodeWithTag("touch:open:Speed").performClick()
        settled()
        compose.onNodeWithTag("touch:speed:100").assertIsSelected()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.RadioButton))
        val title = compose.onNodeWithText("Playback speed").getBoundsInRoot()
        val done = bounds("touch:sheet:done")
        assertEquals((title.top + title.bottom).value / 2, (done.top + done.bottom).value / 2, 1f)
    }

    // Check 2: guards the one route the latch could cross, a shared output. Whether the player really plays is a device fact.
    @Test fun aNewViewingDoesNotShareTheBackgroundLatch() {
        val hosts = mutableListOf<PlaybackHostState>()
        val first = MediaItem("first", "First episode")
        val next = MediaItem("next", "Next episode")
        compose.setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
                PlayerViewing(account, first, 0, {}) { current, start, onNext ->
                    val viewing = rememberPlaybackHostState(account, current, start, onNext, {})
                    SideEffect { if (viewing !in hosts) hosts += viewing }
                }
            }
        }
        compose.waitForIdle()
        compose.runOnIdle {
            hosts.single().output.setForeground(false)
            hosts.single().output.setForeground(true)
            assertTrue(hosts.single().output.pauseIntent.value, "the return keeps the viewing paused until a deliberate Play")
            hosts.single().advanceReported = true
            hosts.single().finish(next)
        }
        compose.waitForIdle()
        compose.runOnIdle {
            assertEquals(2, hosts.size)
            assertEquals(next.id, hosts.last().item.id)
            assertEquals(false, hosts.last().output.pauseIntent.value)
        }
    }

    private fun decision(method: PlayMethod, reason: String = "VideoCodecNotSupported") = PlayDecision(
        "movie",
        MediaSourceInfo(id = "source"),
        method,
        "https://example.test/video",
        emptyMap(),
        "session",
        if (method == PlayMethod.Transcode) listOf(reason) else emptyList()
    )

    private fun decided(method: PlayMethod, reason: String = "VideoCodecNotSupported") {
        compose.runOnIdle {
            val state = PlaybackState(preparing = false, decision = decision(method, reason))
            host.stateSource = androidx.compose.runtime.mutableStateOf(state)
        }
        compose.waitForIdle()
    }

    // TOUCH-10: on a large screen the lock left the whole player in a band across the display.
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(qualifiers = "sw800dp-w800dp-h1280dp-port-mdpi")
    @Test
    fun aLargeScreenOffersNoOrientationToggle() {
        launch()
        settled()
        compose.onNodeWithTag("touch:orientation").assertDoesNotExist()
        compose.onNodeWithTag("touch:open:Speed").assertExists()
    }

    @Config(qualifiers = "sw360dp-w360dp-h780dp-port-xxhdpi")
    @Test
    fun aPhoneKeepsItsToggle() {
        launch()
        settled()
        compose.onNodeWithTag("touch:orientation").performClick()
        compose.waitForIdle()
        assertEquals(ActivityInfo.SCREEN_ORIENTATION_USER_LANDSCAPE, compose.activity.requestedOrientation)
    }

    private fun playerWindow(smallestWidth: Int, before: Int = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED): PlayerWindowProbe {
        compose.runOnIdle { compose.activity.requestedOrientation = before }
        val probe = PlayerWindowProbe(smallestWidth)
        compose.setContent {
            if (probe.showing) {
                val base = LocalConfiguration.current
                val configuration = remember(base, probe.smallestWidth) {
                    Configuration(base).apply { smallestScreenWidthDp = probe.smallestWidth }
                }
                CompositionLocalProvider(LocalConfiguration provides configuration) { TouchPlayerWindow() }
            }
        }
        compose.waitForIdle()
        return probe
    }

    private class PlayerWindowProbe(smallestWidth: Int) {
        var showing by mutableStateOf(true)
        var smallestWidth by mutableStateOf(smallestWidth)
    }

    @Test fun aPhonePlayerHoldsTheWayItIsTurnedAndLeavesNoLockOnExit() {
        val probe = playerWindow(360, ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED)
        assertEquals(TOUCH_PLAYER_OPENING_ORIENTATION, compose.activity.requestedOrientation)
        compose.runOnIdle { probe.showing = false }
        compose.waitForIdle()
        assertEquals(ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED, compose.activity.requestedOrientation)
    }

    private class OverlappingPlayers {
        var first by mutableStateOf(true)
        var second by mutableStateOf(false)
    }

    private fun overlappingPlayers(before: Int): OverlappingPlayers {
        compose.runOnIdle { compose.activity.requestedOrientation = before }
        val players = OverlappingPlayers()
        compose.setContent {
            val base = LocalConfiguration.current
            val phone = remember(base) { Configuration(base).apply { smallestScreenWidthDp = 360 } }
            CompositionLocalProvider(LocalConfiguration provides phone) {
                if (players.first) key("first") { TouchPlayerWindow() }
                if (players.second) key("second") { TouchPlayerWindow() }
            }
        }
        compose.waitForIdle()
        return players
    }

    private fun show(change: () -> Unit) {
        compose.runOnIdle(change)
        compose.waitForIdle()
    }

    /** The next episode's route composes while the last one is still leaving; the phone stayed landscape until a force-stop. */
    @Test fun theNextEpisodeTakingOverLeavesNoLockBehindOnceTheLastPlayerGoes() {
        val players = overlappingPlayers(ActivityInfo.SCREEN_ORIENTATION_SENSOR)
        assertEquals(TOUCH_PLAYER_OPENING_ORIENTATION, compose.activity.requestedOrientation)
        show { players.second = true }
        assertEquals(TOUCH_PLAYER_OPENING_ORIENTATION, compose.activity.requestedOrientation)
        // The one leaving mustn't rotate the one playing.
        show { players.first = false }
        assertEquals(TOUCH_PLAYER_OPENING_ORIENTATION, compose.activity.requestedOrientation)
        show { players.second = false }
        assertEquals(ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED, compose.activity.requestedOrientation)
    }

    /** Android keeps the lock across a process death; the player that comes back must not take it for what was there before. */
    @Test fun aLockLeftOverFromBeforeARestartIsNotGivenBack() {
        val probe = playerWindow(360, ActivityInfo.SCREEN_ORIENTATION_USER_LANDSCAPE)
        assertEquals(TOUCH_PLAYER_OPENING_ORIENTATION, compose.activity.requestedOrientation)
        compose.runOnIdle { probe.showing = false }
        compose.waitForIdle()
        assertEquals(ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED, compose.activity.requestedOrientation)
    }

    @Test fun theViewersPortraitChoiceCarriesIntoTheNextEpisode() {
        val players = overlappingPlayers(ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED)
        show { compose.activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_USER_PORTRAIT }
        show { players.second = true }
        show { players.first = false }
        assertEquals(ActivityInfo.SCREEN_ORIENTATION_USER_PORTRAIT, compose.activity.requestedOrientation)
        show { players.second = false }
        assertEquals(ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED, compose.activity.requestedOrientation)
    }

    @Test fun aHoldGivesBackOnlyWhenTheLastHolderLeaves() {
        val hold = TouchPlayerWindowHold<String>()
        val restored = mutableListOf<String>()
        hold.acquire({ "before" }) {}
        hold.acquire({ "locked" }) { error("the first holder already took it") }
        hold.release(restored::add)
        assertEquals(emptyList<String>(), restored)
        hold.release(restored::add)
        assertEquals(listOf("before"), restored)
        hold.acquire({ "again" }) {}
        hold.release(restored::add)
        assertEquals(listOf("before", "again"), restored)
    }

    @Test fun aLargeScreenPlayerRequestsNothingOnTheWayInOrOut() {
        val probe = playerWindow(600, ActivityInfo.SCREEN_ORIENTATION_SENSOR)
        assertEquals(ActivityInfo.SCREEN_ORIENTATION_SENSOR, compose.activity.requestedOrientation)
        compose.runOnIdle { probe.showing = false }
        compose.waitForIdle()
        assertEquals(ActivityInfo.SCREEN_ORIENTATION_SENSOR, compose.activity.requestedOrientation)
    }

    // A foldable keeps the same player across the fold, so the rule has to follow the window while it plays.
    @Test fun unfoldingMidPlayHandsTheLockBackAndFoldingTakesItUpAgain() {
        val probe = playerWindow(360)
        assertEquals(TOUCH_PLAYER_OPENING_ORIENTATION, compose.activity.requestedOrientation)
        compose.runOnIdle { probe.smallestWidth = 673 }
        compose.waitForIdle()
        assertEquals(ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED, compose.activity.requestedOrientation)
        compose.runOnIdle { probe.smallestWidth = 360 }
        compose.waitForIdle()
        assertEquals(TOUCH_PLAYER_OPENING_ORIENTATION, compose.activity.requestedOrientation)
        compose.runOnIdle { probe.showing = false }
        compose.waitForIdle()
        assertEquals(ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED, compose.activity.requestedOrientation)
    }

    // Folded back, the viewer who chose Portrait still has Portrait, not a fresh landscape.
    @Test fun foldingAgainKeepsTheViewersToggle() {
        val probe = playerWindow(360)
        compose.runOnIdle { compose.activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_USER_PORTRAIT }
        compose.runOnIdle { probe.smallestWidth = 673 }
        compose.waitForIdle()
        assertEquals(ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED, compose.activity.requestedOrientation)
        compose.runOnIdle { probe.smallestWidth = 360 }
        compose.waitForIdle()
        assertEquals(ActivityInfo.SCREEN_ORIENTATION_USER_PORTRAIT, compose.activity.requestedOrientation)
        compose.runOnIdle { probe.showing = false }
        compose.waitForIdle()
        assertEquals(ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED, compose.activity.requestedOrientation)
    }

    // TextButton's minimum centred a short word, so Audio started right of Pause and of whatever shared its column.
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Test
    fun secondaryIconsHaveSeparateNamedTargets() {
        launch()
        settled()
        assertIconLayout()
    }

    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(qualifiers = "w914dp-h411dp-land-xxhdpi")
    @Test
    fun stopIsAWholeTargetInOverflowAndBackDismissesIt() {
        launch()
        settled()
        compose.onNodeWithTag("touch:stop").assertDoesNotExist()
        compose.onNodeWithTag("touch:open:Info").assertDoesNotExist()
        compose.onNodeWithTag("touch:more").performClick()
        compose.onNodeWithTag("touch:stop").assertIsDisplayed().assertHasClickAction()
        val stop = bounds("touch:stop")
        assertTrue(stop.bottom - stop.top >= 48.dp - 0.001.dp)
        back()
        compose.onNodeWithTag("touch:stop").assertDoesNotExist()
        compose.onNodeWithTag("touch:toggle").assertIsDisplayed()
    }

    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(qualifiers = "w780dp-h360dp-land-xxhdpi")
    @Test
    fun shortLandscapeKeepsTransportAndOneIconRow() {
        launch()
        settled()
        assertIconLayout()
    }

    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(qualifiers = "w780dp-h360dp-land-xxhdpi")
    @Test
    fun largeFontShortLandscapeKeepsIconTargets() {
        launch(fontScale = 1.3f)
        settled()
        assertIconLayout()
    }

    // The choice is what fits, not the window's width: the same window holds one line at 1x and two at 1.8x.
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(qualifiers = "w1000dp-h500dp-land-xhdpi")
    @Test
    fun wideWindowKeepsSecondaryActionsSeparateFromTransport() {
        launch()
        settled()
        assertIconLayout()
    }

    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(qualifiers = "w1000dp-h500dp-land-xhdpi")
    @Test
    fun wideWindowAtLargeFontKeepsWholeTargets() {
        launch(fontScale = 1.8f)
        settled()
        assertIconLayout()
    }

    // A title with no chapters needs less room, so it keeps the single line a chaptered title has to give up.
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(qualifiers = "w790dp-h360dp-land-xxhdpi")
    @Test
    fun removingChaptersDoesNotMoveTheSecondaryIconRow() {
        launch()
        settled()
        val before = bounds("touch:secondary")
        compose.runOnIdle { host.metadata = host.item.copy(chapters = emptyList()) }
        settled()
        assertIconLayout()
        assertEquals(before, bounds("touch:secondary"))
        compose.onNodeWithTag("touch:more").performClick()
        compose.onNodeWithTag("touch:open:Chapters").assertDoesNotExist()
        compose.onNodeWithTag("touch:open:Info").assertIsDisplayed()
        compose.onNodeWithTag("touch:stop").assertIsDisplayed()
    }

    @Test fun optionLinesKeepToTheRoomAndLeaveNoOptionAlone() {
        assertEquals(listOf(listOf(0, 1, 2)), touchOptionLines(listOf(100, 100, 100), 320, 4))
        assertEquals(listOf(listOf(0, 1), listOf(2)), touchOptionLines(listOf(150, 150, 400), 400, 4), "too wide to pair")
        assertEquals(listOf(listOf(0), listOf(1, 2)), touchOptionLines(listOf(100, 100, 100), 210, 4))
        assertEquals(listOf(listOf(0, 1), listOf(2, 3), listOf(4, 5)), touchOptionLines(List(6) { 100 }, 210, 4))
    }

    private fun openSheet(sheet: TouchPlayerSheet) {
        if (sheet !in setOf(TouchPlayerSheet.Audio, TouchPlayerSheet.Subtitles, TouchPlayerSheet.Speed)) {
            compose.onNodeWithTag("touch:more").performClick()
        }
        compose.onNodeWithTag("touch:open:$sheet").performClick()
    }

    private fun assertSpeed(rate: String) {
        compose.onNodeWithTag("touch:open:Speed")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, rate))
            .assertHasClickAction()
    }

    /** Three transport targets over the frame; native, named secondary targets on a single separate row.
     * Pixel-to-dp subtraction can round just below an integer; 0.001 dp admits only that numerical noise.
     */
    private fun assertIconLayout() {
        val transport = listOf("touch:back10", "touch:toggle", "touch:forward10").map(::bounds)
        val center = transport[1].let { (it.top + it.bottom) / 2 }
        transport.forEach {
            assertEquals(center.value, ((it.top + it.bottom) / 2).value, 1f)
            assertTrue(it.right - it.left >= 48.dp - 0.001.dp && it.bottom - it.top >= 48.dp - 0.001.dp, "whole transport target: $it")
            assertInsideTheWindow(it)
        }
        assertTrue(transport[1].right - transport[1].left >= 64.dp - 0.001.dp)
        transport.zipWithNext { a, b -> assertTrue(a.right <= b.left, "separate transport: $a $b") }
        val window = bounds("touch:player")
        assertEquals(((window.left + window.right) / 2).value, ((transport[1].left + transport[1].right) / 2).value, 1f)
        assertTrue(transport.last().bottom <= bounds("touch:panel").top, "transport above bottom controls")
        val tags = mutableListOf("touch:open:Audio", "touch:open:Subtitles", "touch:open:Speed")
        if (compose.onAllNodesWithTag("touch:play-on").fetchSemanticsNodes().isNotEmpty()) tags += "touch:play-on"
        if (compose.onAllNodesWithTag("touch:orientation").fetchSemanticsNodes().isNotEmpty()) tags += "touch:orientation"
        tags += "touch:more"
        val boxes = tags.map(::bounds)
        boxes.forEachIndexed { index, box ->
            assertEquals(boxes.first().top.value, box.top.value, 1f, "one secondary row")
            assertTrue(box.right - box.left >= 48.dp - 0.001.dp && box.bottom - box.top >= 48.dp - 0.001.dp, "whole secondary target: $box")
            assertInsideTheWindow(box)
            compose.onNodeWithTag(tags[index]).assertHasClickAction()
        }
        boxes.zipWithNext { a, b -> assertTrue(a.right <= b.left, "separate secondary targets: $a $b") }
        compose.onNodeWithTag("touch:open:Info").assertDoesNotExist()
        compose.onNodeWithTag("touch:open:Chapters").assertDoesNotExist()
        compose.onNodeWithTag("touch:stop").assertDoesNotExist()
    }

    private fun back() {
        compose.runOnIdle { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
    }

    /** Where this player's clock reads; the fixture's decoder never reaches the output. */
    private fun playerAt(ms: Long) = compose.runOnIdle {
        Media3PlaybackOutput::class.java.getDeclaredField("saved").apply { isAccessible = true }
            .set(output, PlaybackPosition(ms, false))
    }

    private fun tapPlayOn() = compose.onNodeWithTag("touch:play-on").performSemanticsAction(SemanticsActions.OnClick) { assertTrue(it()) }

    @Test
    fun playOnOpensTheChooserForThisPlayerAtItsPosition() {
        val sender = inertCastSender()
        launch(cast = TouchPlayerCast(sender, inertRemoteController()))
        decided(PlayMethod.DirectPlay)
        playerAt(37_000)
        tapPlayOn()
        compose.runOnIdle {
            assertTrue(sender.state.value.chooserOpen)
            val request = requireNotNull(sender.chooserRequest)
            assertEquals("movie", request.items.single().id)
            assertEquals(37_000, request.startMs, "where this player is; it opened at ${host.startMs}")
            assertEquals("source", request.mediaSourceId, "the source this player chose")
            assertTrue(request.local != null, "a handoff from this player has to be able to stop it")
        }
    }

    @Test
    fun aPausedPlayerAsksTheChooserToKeepItPaused() {
        val sender = inertCastSender()
        launch(paused = true, cast = TouchPlayerCast(sender, inertRemoteController()))
        settled()
        tapPlayOn()
        compose.runOnIdle {
            val local = requireNotNull(requireNotNull(sender.chooserRequest).local)
            assertEquals(true, kotlinx.coroutines.runBlocking { local.pauseAndRead() }.paused)
        }
    }

    @Test
    fun aPauseIntentCountsAsPausedForTheChooser() {
        val sender = inertCastSender()
        launch(cast = TouchPlayerCast(sender, inertRemoteController()))
        settled()
        compose.runOnIdle { output.pause() }
        settled()
        tapPlayOn()
        compose.runOnIdle {
            val local = requireNotNull(requireNotNull(sender.chooserRequest).local)
            assertEquals(true, kotlinx.coroutines.runBlocking { local.pauseAndRead() }.paused)
        }
    }

    // Headset keys and audio focus still reach the player under the dialog.
    @Test
    fun thePlayerSaysWhetherItWasPausedAsItStopsForTheReceiver() {
        val local = chooserLocal()
        assertEquals(false, readPaused(local), "it was playing")
        settled()
        assertEquals(false, readPaused(local), "the handoff's own stop isn't the viewer's pause, or a second try would load paused")
        compose.runOnIdle { output.pause() }
        settled()
        assertEquals(true, readPaused(local), "and now the viewer has paused")
    }

    private fun chooserLocal(): CastLocalOutput {
        val sender = inertCastSender()
        launch(cast = TouchPlayerCast(sender, inertRemoteController()))
        settled()
        tapPlayOn()
        return compose.runOnIdle { requireNotNull(requireNotNull(sender.chooserRequest).local) }
    }

    private fun readPaused(local: CastLocalOutput) = compose.runOnIdle { kotlinx.coroutines.runBlocking { local.pauseAndRead() }.paused }

    // The link takes seconds, and the viewer can lock the phone while it comes up: the TV should still play.
    @Test
    fun goingToTheBackgroundIsNotTheViewersPause() {
        val local = chooserLocal()
        compose.runOnIdle { output.setForeground(false) }
        settled()
        assertEquals(true, compose.runOnIdle { output.pauseIntent.value }, "the app has paused it")
        assertEquals(false, readPaused(local))
    }

    @Test
    fun comingBackDoesNotMakeTheAppsPauseTheViewers() {
        val local = chooserLocal()
        compose.runOnIdle { output.setForeground(false) }
        compose.runOnIdle { output.setForeground(true) }
        settled()
        assertEquals(false, readPaused(local))
    }

    @Test
    fun aViewersPauseSurvivesGoingToTheBackground() {
        val local = chooserLocal()
        compose.runOnIdle { output.pause() }
        compose.runOnIdle { output.setForeground(false) }
        compose.runOnIdle { output.setForeground(false) }
        settled()
        assertEquals(true, readPaused(local))
    }

    // Pressing play, here or from a controller, makes whatever the app remembered from earlier out of date.
    @Test
    fun aViewersPlayEndsTheirEarlierPause() {
        val local = chooserLocal()
        compose.runOnIdle {
            output.pause()
            output.setForeground(false)
            output.setForeground(true)
            output.playIntent(true)
            output.setForeground(false)
            output.setForeground(true)
        }
        settled()
        assertEquals(false, readPaused(local))
    }

    @Test
    fun leavingThePlayerIsNotTheViewersPause() {
        val local = chooserLocal()
        compose.runOnIdle { host.finish(reason = "back") }
        settled()
        assertEquals(false, readPaused(local))
    }

    @Test
    fun aPlaybackErrorsPauseIsNotTheViewers() {
        val local = chooserLocal()
        compose.runOnIdle { output.pauseForApp() }
        settled()
        assertEquals(false, readPaused(local), "the TV may play what this device can't")
    }

    @Test
    fun aPlayerWithoutTheSenderOffersNoPlayOn() {
        launch(cast = null)
        compose.onNodeWithTag("touch:more").performClick()
        compose.onNodeWithTag("touch:stop").assertHasClickAction()
        compose.onNodeWithTag("touch:play-on").assertDoesNotExist()
    }

    /** A TV that's attached and listening, and what it was told. */
    private fun attachedTv(body: (RemoteControllerHost, List<app.pictureshow.core.control.RemoteRequest>) -> Unit) {
        val sent = java.util.concurrent.CopyOnWriteArrayList<app.pictureshow.core.control.RemoteRequest>()
        val tv = app.pictureshow.core.control.RemoteTarget(
            session = "s1",
            device = "tv",
            name = "Living room",
            viewer = "viewer",
            sameViewer = true,
            commands = listOf("MoveUp", "SendString")
        )
        val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Unconfined)
        val remote = RemoteControllerHost(
            scope,
            object : RemoteControllerGateway {
                override suspend fun targets(account: Account) = app.pictureshow.core.ClientResult.Success(listOf(tv))
                override suspend fun send(account: Account, request: app.pictureshow.core.control.RemoteRequest): Int {
                    sent += request
                    return 204
                }
            }
        ) { 0L }
        try {
            remote.bind(account)
            remote.setForeground(true)
            remote.attach(tv)
            body(remote, sent)
        } finally {
            scope.coroutineContext[kotlinx.coroutines.Job]?.cancel()
        }
    }

    // CAST-23: the player keeps playing under the chooser, so the TV starts from the pick, in ticks.
    @Test
    fun aJellyfinPickStartsTheTvWhereThePlayerIsAtThePick() = attachedTv { remote, sent ->
        val sender = inertCastSender()
        launch(cast = TouchPlayerCast(sender, remote), itemId = "0123456789abcdef0123456789abcdef")
        playerAt(90_000)
        tapPlayOn()
        playerAt(110_000) // 20 s of reading the list
        compose.runOnIdle { requireNotNull(requireNotNull(sender.chooserRequest).onJellyfinPick).invoke() }
        compose.waitUntil(5_000) { sent.isNotEmpty() }
        compose.runOnIdle {
            assertEquals("1100000000", sent.single().query["startPositionTicks"])
            assertEquals(1, exits, "the local player gives way to the TV")
        }
    }

    /** A touch player under [PlayerViewing], as the app has it: autoplay swaps the host in place, under the chooser. */
    private fun launchEpisodes(cast: TouchPlayerCast, first: MediaItem): List<PlaybackHostState> {
        val hosts = mutableListOf<PlaybackHostState>()
        compose.setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
                CompositionLocalProvider(LocalTouchPlayerCast provides cast) {
                    PlayerViewing(account, first, 0, {}) { current, start, onNext ->
                        val viewing = remember {
                            val output = Media3PlaybackOutput(compose.activity, account.server)
                            PlaybackHostState(current, start, output, onNext, { exits++ }).apply {
                                playerSource = mutableStateOf(Decoder(true))
                                stateSource = mutableStateOf(PlaybackState(preparing = false))
                                duration = 60_000
                                advanceReported = true
                            }
                        }
                        SideEffect { if (viewing !in hosts) hosts += viewing }
                        TouchPlayerContent(account, viewing)
                    }
                }
            }
        }
        compose.waitForIdle()
        return hosts
    }

    private fun PlaybackHostState.enableCreditsCountdown() {
        localPreferences = localPreferences.copy(
            tuning = localPreferences.tuning.copy(postCredits = app.pictureshow.core.playback.PostCredits.NextEpisode)
        )
    }

    private fun PlaybackHostState.reachCredits() {
        enableCreditsCountdown()
        position = 50_000
        segments = listOf(MediaSegment("outro", SegmentType.Outro, 450_000_000, 600_000_000))
        nextLookup = EpisodeLookup(0, ClientResult.Success(MediaItem("0123456789abcdef0123456789abcde2", "Next episode")))
    }

    private val firstEpisode = MediaItem("0123456789abcdef0123456789abcde1", "First episode")

    // CAST-23: the chooser closes when this player goes: left open, a pick told the TV to play the finished episode and
    // the old host's exit popped the new episode's player.
    @Test
    fun anEndOfFileAdvanceClosesAChooserOpenedFromThatPlayer() {
        val sender = inertCastSender()
        val hosts = launchEpisodes(TouchPlayerCast(sender, inertRemoteController()), firstEpisode)
        tapPlayOn()
        compose.runOnIdle {
            hosts.single().reachCredits()
            hosts.single().ended = true
        }
        settled()
        compose.runOnIdle {
            assertEquals(2, hosts.size, "the end of a file advances whatever is open")
            assertEquals(false, sender.state.value.chooserOpen, "the player it was opened from has gone")
            assertEquals(null, sender.chooserRequest)
            assertEquals(0, exits)
        }
    }

    @Test
    fun anOpenChooserHoldsTheCreditsCountdownAsASheetDoes() {
        val sender = inertCastSender()
        val hosts = launchEpisodes(TouchPlayerCast(sender, inertRemoteController()), firstEpisode)
        tapPlayOn()
        compose.runOnIdle { hosts.single().reachCredits() }
        compose.waitForIdle()
        compose.mainClock.advanceTimeBy(15_000)
        compose.waitForIdle()
        compose.runOnIdle {
            assertEquals(1, hosts.size, "the viewer is choosing where this episode goes")
            assertTrue(sender.state.value.chooserOpen)
            sender.closeChooser()
        }
        compose.waitForIdle()
        compose.mainClock.advanceTimeBy(15_000)
        compose.waitForIdle()
        compose.runOnIdle { assertEquals(2, hosts.size, "closing it lets the countdown go on") }
    }

    // The link can take up to the load timeout, so a pick in the credits would otherwise lose to the countdown.
    @Test
    fun aPickStillStartingHoldsTheCreditsCountdown() {
        val sender = signedInCastSender()
        val hosts = launchEpisodes(TouchPlayerCast(sender, inertRemoteController()), firstEpisode)
        tapPlayOn()
        compose.runOnIdle {
            sender.pick(CHOOSER_ROUTE)
            assertNotNull(sender.state.value.cast?.owner?.candidate)
            hosts.single().reachCredits()
        }
        compose.waitForIdle()
        compose.mainClock.advanceTimeBy(15_000)
        compose.waitForIdle()
        compose.runOnIdle {
            assertEquals(1, hosts.size, "this episode is on its way somewhere")
            sender.cancel()
        }
        compose.waitForIdle()
        compose.mainClock.advanceTimeBy(15_000)
        compose.waitForIdle()
        compose.runOnIdle { assertEquals(2, hosts.size, "once the pick has resolved the countdown goes on") }
    }

    @Test
    fun reachingTheEndOfTheFileDropsAPickStillStarting() {
        val sender = signedInCastSender()
        launch(cast = TouchPlayerCast(sender, inertRemoteController()))
        settled()
        tapPlayOn()
        compose.runOnIdle { sender.pick(CHOOSER_ROUTE) }
        compose.waitForIdle()
        compose.runOnIdle { assertNotNull(sender.state.value.cast?.owner?.candidate) }
        compose.runOnIdle { host.ended = true }
        compose.waitForIdle()
        compose.runOnIdle { assertNull(sender.state.value.cast, "it would have read the finished title's last moment") }
        // Recheck D1: this is the order that reaches the message, the file running out before the link is up.
        compose.runOnIdle { assertEquals(CHOOSER_ROUTE.name, sender.state.value.droppedFrom) }
    }

    @Test
    fun takingTheNextEpisodeDropsAPickStillStarting() {
        val sender = signedInCastSender()
        launch(cast = TouchPlayerCast(sender, inertRemoteController()))
        settled()
        tapPlayOn()
        compose.runOnIdle { sender.pick(CHOOSER_ROUTE) }
        compose.waitForIdle()
        compose.runOnIdle { host.finish(MediaItem("0123456789abcdef0123456789abcde2", "Second episode")) }
        compose.waitForIdle()
        compose.runOnIdle { assertNull(sender.state.value.cast) }
    }

    @Test
    fun leavingForGoodLeavesAPickStillStartingToFinish() {
        val sender = signedInCastSender()
        launch(cast = TouchPlayerCast(sender, inertRemoteController()))
        settled()
        tapPlayOn()
        compose.runOnIdle { sender.pick(CHOOSER_ROUTE) }
        compose.waitForIdle()
        compose.runOnIdle { host.finish(reason = "system-stop") }
        compose.waitForIdle()
        compose.runOnIdle { assertNotNull(sender.state.value.cast?.owner?.candidate, "going to another app still asked for this") }
    }

    // With a screen reader on, or after a trip away, a finished player waits for the viewer; position() is then the duration.
    @Test
    fun reachingTheEndOfTheFileClosesTheChooser() {
        val sender = inertCastSender()
        launch(cast = TouchPlayerCast(sender, inertRemoteController()))
        settled()
        tapPlayOn()
        compose.runOnIdle { host.ended = true }
        compose.waitForIdle()
        compose.runOnIdle { assertEquals(false, sender.state.value.chooserOpen, "a pick here would start the TV at the last second") }
        compose.onNodeWithTag("touch:play-on").assertIsNotEnabled()
        compose.runOnIdle { host.ended = false }
        compose.waitForIdle()
        compose.onNodeWithTag("touch:play-on").assertIsEnabled()
    }

    // The next episode was found, then the viewer left: Stop was already reported, and this player waits with it deferred.
    @Test
    fun aDeferredNextEpisodeLeavesNothingToSend() {
        val sender = inertCastSender()
        launch(cast = TouchPlayerCast(sender, inertRemoteController()))
        settled()
        tapPlayOn()
        compose.runOnIdle { host.deferredNext = firstEpisode }
        compose.waitForIdle()
        compose.runOnIdle { assertEquals(false, sender.state.value.chooserOpen) }
        compose.onNodeWithTag("touch:play-on").assertIsNotEnabled()
    }

    // Nothing but the composition's own disposal calls this when a player goes without finishing.
    @Test
    fun aPlayerRemovedWithoutFinishingClosesItsChooser() {
        val sender = inertCastSender()
        launch(cast = TouchPlayerCast(sender, inertRemoteController()))
        settled()
        tapPlayOn()
        compose.runOnIdle { playerShown = false }
        compose.waitForIdle()
        compose.runOnIdle {
            assertEquals(false, sender.state.value.chooserOpen)
            assertEquals(false, host.exitRequested, "this path doesn't go through finish")
        }
    }

    @Test
    fun leavingThePlayerClosesItsChooserAtOnce() {
        val sender = inertCastSender()
        launch(cast = TouchPlayerCast(sender, inertRemoteController()))
        settled()
        tapPlayOn()
        compose.runOnIdle { host.finish(reason = "error-back") }
        compose.runOnIdle { assertEquals(false, sender.state.value.chooserOpen) }
    }

    @Test
    fun aChooserOpenedElsewhereStaysWhenThePlayerGoes() {
        val sender = inertCastSender()
        launch(cast = TouchPlayerCast(sender, inertRemoteController()))
        settled()
        compose.runOnIdle {
            sender.openChooser(CastPlayRequest(listOf(CastPlayItem("other", "Another"))))
            host.finish(reason = "error-back")
        }
        compose.runOnIdle { assertTrue(sender.state.value.chooserOpen, "not this player's to close") }
    }

    // M1: Play on is a mark just before Stop on the transport line, so it adds no height at any size.
    private fun assertMarkHasItsTarget() {
        val node = compose.onNodeWithTag("touch:play-on").fetchSemanticsNode()
        val density = node.layoutInfo.density.density
        val target = node.touchBoundsInRoot
        assertTrue(target.width / density >= 47.5f && target.height / density >= 47.5f, "a 48 dp target: $target at $density")
    }

    private fun assertInsideTheWindow(box: androidx.compose.ui.unit.DpRect) {
        val window = compose.onNodeWithTag("touch:player").getBoundsInRoot()
        val inside = box.left >= window.left && box.right <= window.right && box.top >= window.top && box.bottom <= window.bottom
        assertTrue(inside, "$box in $window")
    }

    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(qualifiers = "w780dp-h360dp-land-xxhdpi")
    @Test
    fun playOnIsANamedSecondaryIconInPhoneLandscape() {
        launch()
        settled()
        assertIconLayout()
    }

    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(qualifiers = "sw800dp-w1280dp-h800dp-land-mdpi")
    @Test
    fun tabletKeepsPlayOnInTheSecondaryIconRow() {
        launch()
        settled()
        assertIconLayout()
    }

    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(qualifiers = "w411dp-h914dp-port-xxhdpi")
    @Test
    fun chapteredPortraitHasOneSecondaryIconRow() {
        launch()
        settled()
        assertIconLayout()
    }

    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(qualifiers = "w411dp-h914dp-port-xxhdpi")
    @Test
    fun withoutChaptersOverflowKeepsInfoAndStop() {
        launch()
        settled()
        val before = bounds("touch:secondary")
        compose.runOnIdle { host.metadata = host.item.copy(chapters = emptyList()) }
        settled()
        assertIconLayout()
        assertEquals(before, bounds("touch:secondary"))
        compose.onNodeWithTag("touch:more").performClick()
        compose.onNodeWithTag("touch:open:Chapters").assertDoesNotExist()
        compose.onNodeWithTag("touch:open:Info").assertIsDisplayed()
        compose.onNodeWithTag("touch:stop").assertIsDisplayed()
    }

    /** No label wraps: each stays one text line tall and ends before the next one in its line starts. */

    private fun chooseSpeed(tag: String) {
        compose.onNodeWithTag("touch:open:Speed").performClick()
        settled()
        compose.onNodeWithTag(tag).performScrollTo().performClick()
        settled()
        // A choice closes the sheet by itself on a phone-sized list; a sheet with Done waits for it.
        if (compose.onAllNodesWithTag("touch:sheet:done").fetchSemanticsNodes().isNotEmpty()) {
            compose.onNodeWithTag("touch:sheet:done").performClick()
            settled()
        }
    }

    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(qualifiers = "w411dp-h914dp-port-xxhdpi")
    @Test
    fun largeFontKeepsOneSecondaryIconRow() {
        launch(fontScale = 1.3f)
        settled()
        assertIconLayout()
    }

    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(qualifiers = "w411dp-h914dp-port-xxhdpi")
    @Test
    fun speedChangesItsSpokenStateWithoutMovingIcons() {
        launch(fontScale = 1.3f)
        settled()
        val before = bounds("touch:secondary")
        listOf("touch:speed:175" to "1.75×", "touch:speed:125" to "1.25×").forEach { (tag, label) ->
            chooseSpeed(tag)
            assertSpeed(label)
            assertIconLayout()
            assertEquals(before, bounds("touch:secondary"))
        }
    }

    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(qualifiers = "w360dp-h780dp-port-xxhdpi")
    @Test
    fun narrowPhoneKeepsWholeSecondaryIcons() {
        launch()
        settled()
        assertIconLayout()
    }

    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(qualifiers = "w360dp-h780dp-port-xxhdpi")
    @Test
    fun narrowPhoneAtLargeFontKeepsWholeSecondaryIcons() {
        launch(fontScale = 1.3f)
        settled()
        assertIconLayout()
    }

    // Android applies a font change in place here, so the same grid has to choose again.
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(qualifiers = "w360dp-h780dp-port-xxhdpi")
    @Test
    fun fontChangesInPlacePreserveIconTargets() {
        launch()
        settled()
        assertIconLayout()
        compose.runOnIdle { liveFontScale = 1.3f }
        settled()
        assertIconLayout()
        compose.runOnIdle { liveFontScale = 1f }
        settled()
        assertIconLayout()
    }

    @Test fun columnsAreTheMostThatHoldEveryLabel() {
        assertEquals(3, touchOptionColumns(listOf(100, 100, 292), 900, 8), "292 fits in 300 less the air")
        assertEquals(2, touchOptionColumns(listOf(100, 100, 293), 900, 8), "one label decides for all")
        assertEquals(2, touchOptionColumns(listOf(442), 900, 8))
        assertEquals(1, touchOptionColumns(listOf(443), 900, 8), "still no wrap")
    }

    // While something plays elsewhere the mark fills in and a reader hears what; the browsing bar is hidden in the player.
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Test
    fun theMarkSaysWhenThisViewerIsCasting() {
        val sender = inertCastSender()
        launch(cast = TouchPlayerCast(sender, inertRemoteController()))
        settled()
        val mark = compose.onNodeWithContentDescription("Play on")
        mark.assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.StateDescription))
        val idle = compose.onNodeWithTag("touch:play-on").captureToImage()
        val identity = app.pictureshow.core.control.ViewingIdentity("server", "viewer", "route", "cast-1", 1, "cast")
        compose.runOnIdle {
            val flow = CastSenderHost::class.java.getDeclaredField("mutable").apply { isAccessible = true }.get(sender)
            @Suppress("UNCHECKED_CAST")
            (flow as kotlinx.coroutines.flow.MutableStateFlow<CastUi>).value = CastUi(
                cast = app.pictureshow.core.control.CastState(
                    app.pictureshow.core.control.OwnerState(identity),
                    observed = app.pictureshow.core.control.CastObservation(playerState = "playing")
                ),
                deviceName = "Living room"
            )
        }
        settled()
        mark.assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Living room: Playing"))
        val casting = compose.onNodeWithTag("touch:play-on").captureToImage()
        assertTrue(idle.toPixelMap().buffer.toList() != casting.toPixelMap().buffer.toList(), "the mark itself changes")
        val owner = app.pictureshow.core.control.OwnerState(identity)
        val notCasting = mapOf(
            "Living room: checking…" to app.pictureshow.core.control.CastState(owner),
            "Living room: not connected" to app.pictureshow.core.control.CastState(owner.copy(phase = "disconnected")),
            "Living room: reconnecting…" to app.pictureshow.core.control.CastState(owner, link = "suspended"),
            "Stopping on Living room…" to app.pictureshow.core.control.CastState(owner.copy(phase = "returning")),
            "Starting on Living room…" to app.pictureshow.core.control.CastState(owner.copy(candidate = identity))
        )
        notCasting.forEach { (line, state) ->
            compose.runOnIdle { castFlow(sender).value = CastUi(cast = state, deviceName = "Living room") }
            settled()
            mark.assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, line))
            val drawn = compose.onNodeWithTag("touch:play-on").captureToImage()
            assertEquals(idle.toPixelMap().buffer.toList(), drawn.toPixelMap().buffer.toList(), "the mark stays hollow for: $line")
        }
    }

    @Suppress("UNCHECKED_CAST")
    private fun castFlow(sender: CastSenderHost) =
        CastSenderHost::class.java.getDeclaredField("mutable").apply { isAccessible = true }.get(sender)
            as kotlinx.coroutines.flow.MutableStateFlow<CastUi>

    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(qualifiers = "w780dp-h360dp-land-xxhdpi")
    @Test
    fun centeredTransportLeavesNextEpisodeActionsUncoveredOnAShortPhone() {
        launch(paused = true)
        creditsCard()
        val card = bounds("next:card")
        listOf("touch:back10", "touch:toggle", "touch:forward10").map(::bounds).forEach { button ->
            assertTrue(
                button.right <= card.left || button.left >= card.right || button.bottom <= card.top || button.top >= card.bottom,
                "transport and next-episode targets stay separate: $button $card"
            )
            assertInsideTheWindow(button)
        }
        compose.onNodeWithTag("next:cancel").performClick()
        settled()
        assertIconLayout()
    }

    @Test fun overflowHoldsTheCreditsCountdownAndBackOnlyClosesTheMenu() {
        var advances = 0
        launch(onNext = { advances++ })
        creditsCard()
        compose.onNodeWithTag("touch:more").performClick()
        compose.mainClock.autoAdvance = false
        compose.mainClock.advanceTimeBy(12_000)
        compose.mainClock.autoAdvance = true
        compose.runOnIdle {
            assertEquals(0, advances)
            assertTrue(!host.switching)
            assertEquals(0, exits)
        }
        compose.onNodeWithTag("touch:stop").assertIsDisplayed()
        back()
        compose.onNodeWithTag("touch:stop").assertDoesNotExist()
        compose.onNodeWithTag("touch:toggle").assertIsDisplayed()
        compose.runOnIdle { assertEquals(0, exits) }
    }

    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Test
    fun liveControlsUseMeasuredRangeAndProgramMetadata() {
        launch(paused = true, live = true)
        compose.runOnIdle {
            host.liveWindow = app.pictureshow.core.playback.ObservedLiveWindow(100_000, 30_000, 27_000, true)
            host.position = 10_000
            host.liveNowMillis = 30_000
            host.liveChannel = app.pictureshow.core.livetv.LiveChannel(
                "movie",
                "Generated channel",
                currentProgram = app.pictureshow.core.livetv.LiveProgram(
                    "now",
                    "Current program",
                    "movie",
                    startDate = "1970-01-01T00:00:00Z",
                    endDate = "1970-01-01T01:00:00Z"
                )
            )
        }
        settled()
        compose.onNodeWithText("Current program").assertIsDisplayed()
        compose.onNodeWithText("Generated channel", substring = true).assertIsDisplayed()
        compose.onNodeWithContentDescription("Live playback status").assertIsDisplayed()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Paused · 17 sec behind live"))
        assertEquals("−0:17", behindLiveClock(17_000))
        compose.onNodeWithText("−0:17").assertDoesNotExist()
        val range = compose.onNodeWithTag("touch:scrubber").fetchSemanticsNode().config[SemanticsProperties.ProgressBarRangeInfo]
        assertEquals(
            0f..27_000f,
            range.range,
            "Displayed buffer and seek gestures end at the measured live target, not its later duration tail"
        )
        assertEquals(10_000f, range.current)
        compose.runOnIdle { host.position = 26_000 }
        settled()
        assertEquals(
            27_000f,
            compose.onNodeWithTag("touch:scrubber").fetchSemanticsNode().config[SemanticsProperties.ProgressBarRangeInfo].current,
            "The native thumb meets the custom fill inside the same measured live-edge tolerance"
        )
        compose.runOnIdle { host.position = 10_000 }
        settled()
        val spoken = compose.onNodeWithTag("touch:scrubber").fetchSemanticsNode().config[SemanticsProperties.StateDescription]
        compose.runOnIdle { host.position = 11_000 }
        settled()
        assertEquals(spoken, compose.onNodeWithTag("touch:scrubber").fetchSemanticsNode().config[SemanticsProperties.StateDescription])
        compose.onNodeWithText("Paused · 16 sec behind live").assertDoesNotExist()
        compose.runOnIdle { host.liveWindow = host.liveWindow?.copy(durationMs = 32_000, defaultPositionMs = 29_000) }
        settled()
        assertEquals(spoken, compose.onNodeWithTag("touch:scrubber").fetchSemanticsNode().config[SemanticsProperties.StateDescription])
        compose.runOnIdle { host.liveWindow = host.liveWindow?.copy(durationMs = 30_000, defaultPositionMs = 27_000) }
        settled()
        assertEquals(
            spoken,
            compose.onNodeWithTag("touch:live-status").fetchSemanticsNode().config[SemanticsProperties.StateDescription]
        )
        val slider = bounds("touch:scrubber")
        val chip = bounds("touch:go-live")
        assertTrue(slider.right < chip.left, "Go live beside measured slider")
        assertEquals(((slider.top + slider.bottom) / 2).value, ((chip.top + chip.bottom) / 2).value, 1f)
        compose.onNodeWithTag("touch:scrubber").performSemanticsAction(SemanticsActions.SetProgress) { assertTrue(it(25_000f)) }
        compose.runOnIdle { assertEquals(25_000, decoder.seeks.last()) }
        compose.runOnIdle { host.position = 27_000 }
        settled()
        compose.onNodeWithText("Go live").assertIsDisplayed()
        compose.onNodeWithTag("touch:go-live").assertIsEnabled()
    }

    @Test fun liveQualityMenuReturnsToTheSameMeasuredBufferAndTransport() {
        launch(paused = true, live = true)
        decided(PlayMethod.DirectPlay)
        compose.runOnIdle {
            host.liveWindow = app.pictureshow.core.playback.ObservedLiveWindow(100_000, 30_000, 27_000, true)
            host.position = 10_000
            host.liveNowMillis = 30_000
        }
        settled()
        val range = compose.onNodeWithTag("touch:scrubber").fetchSemanticsNode().config[SemanticsProperties.ProgressBarRangeInfo]
        compose.onNodeWithTag("touch:quality").performClick()
        compose.onNodeWithTag("player:quality-choice:4").assertIsDisplayed()
        compose.onNodeWithTag("touch:toggle").assertDoesNotExist()
        back()
        compose.onNodeWithTag("player:quality-choice:4").assertDoesNotExist()
        compose.onNodeWithTag("touch:toggle").assertIsDisplayed()
        compose.onNodeWithTag("touch:go-live").assertIsEnabled()
        assertEquals(range, compose.onNodeWithTag("touch:scrubber").fetchSemanticsNode().config[SemanticsProperties.ProgressBarRangeInfo])
        compose.runOnIdle { assertEquals(0, exits) }
    }

    @Test fun unknownAndExpiredLiveBuffersDoNotOfferSeekActions() {
        launch(paused = true, live = true)
        compose.onNodeWithTag("touch:scrubber").assertDoesNotExist()
        compose.onNodeWithTag("touch:back10").assertIsNotEnabled()
        compose.onNodeWithTag("touch:forward10").assertIsNotEnabled()
        compose.onNodeWithTag("touch:go-live").assertIsNotEnabled()
        assertTrue(compose.onNodeWithTag("touch:gestures").fetchSemanticsNode().config[SemanticsActions.CustomActions].isEmpty())
        compose.runOnIdle {
            host.liveWindow = app.pictureshow.core.playback.ObservedLiveWindow(100_000, 30_000, 27_000, true)
            host.liveBufferExpired = true
        }
        settled()
        // An expired buffer keeps its honest static track, with no draggable thumb or seek action.
        compose.onNodeWithTag("touch:scrubber").assertDoesNotExist()
        compose.onNodeWithTag("touch:back10").assertIsNotEnabled()
        compose.onNodeWithContentDescription("Live playback status").assertIsDisplayed()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Paused · Buffer expired. Go live to resume."))
        compose.onNodeWithTag("touch:go-live").assertIsEnabled()
        compose.runOnIdle { assertTrue(decoder.playWhenReady.not()) }
    }

    @Test fun liveEdgeDisablesWholePhoneForwardButtonGestureAndReaderAction() {
        launch(paused = false, live = true)
        compose.runOnIdle {
            host.liveWindow = app.pictureshow.core.playback.ObservedLiveWindow(100_000, 30_000, 27_000, true)
            host.position = 27_000
        }
        settled()
        compose.onNodeWithTag("touch:forward10").assertIsNotEnabled()
        compose.onNodeWithTag("touch:back10").assertIsEnabled()
        val edge = compose.onNodeWithTag("touch:go-live").fetchSemanticsNode().config
        assertTrue(!edge.contains(SemanticsActions.OnClick), "Playing edge is a status, not an inert action")
        val gestures = compose.onNodeWithTag("touch:gestures")
        assertTrue(gestures.fetchSemanticsNode().config[SemanticsActions.CustomActions].none { it.label == "Forward 10 seconds" })
        val before = compose.runOnIdle { decoder.seeks.size }
        gestures.performTouchInput { doubleClick(Offset(width * .8f, height * .5f)) }
        compose.runOnIdle { assertEquals(before, decoder.seeks.size, "An edge double tap must not request an ineffective seek") }
        compose.runOnIdle {
            decoder.pause()
            decoder.seekTo(10_000)
            decoder.seeks.clear()
            host.position = 10_000
            host.seekPreview = null
            assertEquals(10_000, decoder.currentPosition, "The decoder and displayed position must describe the same measured window")
        }
        settled()
        compose.onNodeWithTag("touch:forward10").assertIsEnabled().performClick()
        compose.runOnIdle {
            assertEquals(listOf(20_000L), decoder.seeks, "The enabled transport performs exactly one measured forward step")
        }
    }

    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(qualifiers = "w780dp-h360dp-land-xxhdpi")
    @Test
    fun liveSecondaryControlsUseTheWholeContentColumn() {
        launch(live = true)
        settled()
        val roots = generateSequence(java.io.File(requireNotNull(System.getProperty("user.dir")))) { it.parentFile }
        val file = roots.map { java.io.File(it, "spec/vectors/sync-phone-player-chrome.json") }.first { it.isFile }
        val case = kotlinx.serialization.json.Json.parseToJsonElement(file.readText()).jsonObject.getValue("cases").jsonArray
            .map { it.jsonObject }.single { it.getValue("id").jsonPrimitive.content == "live-secondary-header-alignment" }
        val input = case.getValue("input").jsonObject
        val frame = compose.onRoot().getBoundsInRoot()
        assertEquals(input.getValue("widthDp").jsonPrimitive.float, (frame.right - frame.left).value, 1f)
        assertEquals(input.getValue("heightDp").jsonPrimitive.float, (frame.bottom - frame.top).value, 1f)
        val expected = case.getValue("expected").jsonObject
        assertEquals(false, expected.getValue("syncEnabled").jsonPrimitive.boolean)
        // P-5: unavailable Watch together stays tappable and says why, rather than a silent disabled icon.
        val watch = compose.onNodeWithTag("touch:syncplay").assertIsDisplayed()
        watch.assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Watch together is unavailable for live streams."))
        val watchBox = watch.getBoundsInRoot()
        assertTrue((watchBox.right - watchBox.left).value >= expected.getValue("minimumTouchTargetDp").jsonPrimitive.float)
        assertTrue((watchBox.bottom - watchBox.top).value >= expected.getValue("minimumTouchTargetDp").jsonPrimitive.float)
        assertEquals(true, expected.getValue("qualityRightAligned").jsonPrimitive.boolean)
        val row = bounds("touch:secondary")
        assertEquals(row.left, bounds("touch:open:Audio").left)
        assertEquals(row.right, bounds("touch:more").right)
        // P-4: the Close player arrow leads the title row; the title follows it.
        assertEquals(row.left, bounds("touch:close").left)
        assertTrue(bounds("touch:close").right <= bounds("touch:title").left)
        assertEquals(row.right, bounds("touch:quality").right)
        val marks = compose.onAllNodesWithTag("touch:live-seek-mark", useUnmergedTree = true).fetchSemanticsNodes()
        assertEquals(2, marks.size)
        compose.onNodeWithTag("touch:syncplay").performClick()
        compose.onNodeWithTag("touch:note").assertIsDisplayed()
        compose.onNodeWithText("Watch together is unavailable for live streams.", useUnmergedTree = true).assertIsDisplayed()
        val toggle = compose.onNodeWithTag("touch:toggle")
        val scale = toggle.fetchSemanticsNode().layoutInfo.density.density
        val box = toggle.getBoundsInRoot()
        val pixels = compose.onRoot().captureToImage().toPixelMap()
        val scrim = pixels[((box.left.value + 8) * scale).toInt(), (((box.top.value + box.bottom.value) / 2) * scale).toInt()]
        assertTrue(
            scrim.red < .05f && scrim.green < .05f && scrim.blue < .05f,
            "Live toggle paints its black scrim over the black video fixture: $scrim"
        )
    }

    @Config(qualifiers = "w660dp-h800dp-port-xhdpi")
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Test
    fun reservedNoticeActionBandKeepsNarrowSkipBelowAndHoldsUntilTheColumnEmpties() {
        val roots = generateSequence(java.io.File(requireNotNull(System.getProperty("user.dir")))) { it.parentFile }
        val file = roots.map { java.io.File(it, "spec/vectors/touch-player-director-clearance-paint-edges.json") }.first { it.isFile }
        val case = kotlinx.serialization.json.Json.parseToJsonElement(file.readText()).jsonObject.getValue("cases").jsonArray
            .map { it.jsonObject }.single { it.getValue("id").jsonPrimitive.content == "conversion-notice-reserved-action-band" }
        assertEquals("conversion-notice-reserved-action-band", case.getValue("profile").jsonPrimitive.content)
        val input = case.getValue("input").jsonObject
        val expected = case.getValue("expected").jsonObject
        val positions = input.getValue("positionSequenceMs").jsonArray.map { it.jsonPrimitive.long }
        assertEquals(3, positions.size)
        val segment = input.getValue("segment").jsonObject
        val triggerOrder = input.getValue("triggerOrder").jsonArray.map { it.jsonPrimitive.content }
        assertEquals(
            listOf("measure-unreserved-skip", "remove-skip", "admit-notice-empty-column", "restore-same-skip"),
            triggerOrder
        )
        val admittedSegment = MediaSegment(
            segment.getValue("id").jsonPrimitive.content,
            SegmentType.valueOf(segment.getValue("type").jsonPrimitive.content),
            segment.getValue("startTicks").jsonPrimitive.long,
            segment.getValue("endTicks").jsonPrimitive.long
        )
        launch(fontScale = input.getValue("fontScale").jsonPrimitive.float)
        compose.runOnIdle {
            host.position = positions[0]
            host.segments = listOf(admittedSegment)
        }
        settled()
        val player = compose.onNodeWithTag("touch:player").fetchSemanticsNode()
        val frame = bounds("touch:player")
        assertEquals(input.getValue("widthDp").jsonPrimitive.float, (frame.right - frame.left).value, 1f)
        assertEquals(input.getValue("heightDp").jsonPrimitive.float, (frame.bottom - frame.top).value, 1f)
        assertEquals(input.getValue("densityDpi").jsonPrimitive.int, compose.activity.resources.displayMetrics.densityDpi)
        assertEquals(input.getValue("densityDpi").jsonPrimitive.float / 160f, player.layoutInfo.density.density, .001f)
        assertEquals(input.getValue("fontScale").jsonPrimitive.float, player.layoutInfo.density.fontScale, .01f)
        val skip = compose.onNodeWithTag("touch:skip").assertIsDisplayed().assertIsEnabled()
        val unreserved = skip.getBoundsInRoot()
        compose.onNodeWithTag("touch:conversion-notice").assertDoesNotExist()
        compose.runOnIdle { host.segments = emptyList() }
        settled()
        assertEquals(
            expected.getValue("emptyTargetCount").jsonPrimitive.int,
            compose.onAllNodesWithTag("touch:skip").fetchSemanticsNodes().size
        )
        skip.assertDoesNotExist()
        decided(PlayMethod.valueOf(input.getValue("noticeMethod").jsonPrimitive.content))
        settled()
        compose.onNodeWithTag("touch:conversion-notice").assertIsDisplayed()
        skip.assertDoesNotExist()
        compose.runOnIdle { host.segments = listOf(admittedSegment) }
        settled()
        val notice = compose.onNodeWithTag("touch:conversion-notice").assertIsDisplayed().getBoundsInRoot()
        val held = skip.assertIsDisplayed().assertIsEnabled().getBoundsInRoot()
        val band = expected.getValue("reservedActionBandWidthDp").jsonPrimitive.float
        val gap = expected.getValue("minimumNoticeToActionGapDp").jsonPrimitive.float
        val minimumSideGap = expected.getValue("minimumPhysicalSideGapDp").jsonPrimitive.float
        val actualSideGap = held.left.value - notice.right.value
        val availableAfterNotice = held.right.value - notice.right.value - minimumSideGap
        println(
            "notice-first nativeDp triggerOrder=$triggerOrder frame=$frame unreserved=$unreserved notice=$notice skip=$held " +
                "physicalSideGap=$actualSideGap minimumSideGap=$minimumSideGap availableAfterNotice=$availableAfterNotice band=$band"
        )
        assertTrue(
            notice.right.value + minimumSideGap <= held.left.value,
            "Geometry prerequisite: narrow Skip must fit physically beside the notice: " +
                "notice=$notice skip=$held actualSideGap=$actualSideGap required=$minimumSideGap"
        )
        assertTrue(
            availableAfterNotice < band,
            "Geometry prerequisite: actual space after notice must not fit the reserved band: " +
                "notice=$notice skip=$held available=$availableAfterNotice band=$band"
        )
        assertTrue(
            (held.right - held.left).value < band,
            "Real Skip stays naturally narrower than the reserved band: skip=$held band=$band"
        )
        assertTrue(
            notice.bottom.value + gap <= held.top.value,
            "The reserved action band must remain below the notice: frame=$frame notice=$notice skip=$held gap=$gap band=$band"
        )
        val expiry = expected.getValue("noticeDurationMs").jsonPrimitive.long
        assertEquals(CONVERSION_NOTICE_MS, expiry)
        compose.mainClock.advanceTimeBy(expiry + 100)
        compose.waitForIdle()
        compose.onNodeWithTag("touch:conversion-notice").assertDoesNotExist()
        fun targetChange(a: DpRect, b: DpRect) = listOf(
            abs((a.left - b.left).value),
            abs((a.top - b.top).value),
            abs((a.right - b.right).value),
            abs((a.bottom - b.bottom).value)
        ).maxOrNull()!!
        val unchanged = expected.getValue("maximumTargetChangeDp").jsonPrimitive.float
        assertEquals(0f, unchanged, "The target stability contract is exact")
        val afterExpiry = skip.assertIsDisplayed().getBoundsInRoot()
        assertEquals(
            unchanged,
            targetChange(held, afterExpiry),
            "Notice expiry cannot move the real target: before=$held after=$afterExpiry"
        )
        compose.runOnIdle { host.position = positions[1] }
        settled()
        assertEquals(
            expected.getValue("emptyTargetCount").jsonPrimitive.int,
            compose.onAllNodesWithTag("touch:skip").fetchSemanticsNodes().size
        )
        compose.onNodeWithTag("touch:skip").assertDoesNotExist()
        compose.runOnIdle { host.position = positions[2] }
        settled()
        val reset = skip.assertIsDisplayed().assertIsEnabled().getBoundsInRoot()
        println("notice-first nativeDp afterExpiry=$afterExpiry reset=$reset unreserved=$unreserved")
        assertEquals(
            unchanged,
            targetChange(unreserved, reset),
            "After the real column empties, Skip returns to its original top target: initial=$unreserved held=$held reset=$reset"
        )
    }

    private fun launch(
        paused: Boolean = false,
        live: Boolean = false,
        fontScale: Float? = null,
        // What the touch app ships: its only player route provides the sender, so layout is proven with Play on in it.
        cast: TouchPlayerCast? = TouchPlayerCast(inertCastSender(), inertRemoteController()),
        itemId: String = "movie",
        onNext: (MediaItem) -> Unit = {}
    ) {
        compose.runOnIdle {
            output = Media3PlaybackOutput(compose.activity, account.server)
            decoder = Decoder(!paused)
            host =
                PlaybackHostState(MediaItem(itemId, "A film", type = if (live) "TvChannel" else "Movie"), 20_000, output, onNext, {
                    exits++
                })
            host.playerSource = androidx.compose.runtime.mutableStateOf(decoder)
            host.stateSource = androidx.compose.runtime.mutableStateOf(PlaybackState(preparing = false))
            host.duration = 60_000
            host.metadata = host.item.copy(chapters = listOf(Chapter(0, "Opening"), Chapter(300_000_000, "Middle")))
        }
        compose.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, liveFontScale ?: fontScale ?: density.fontScale)) {
                MaterialTheme(colorScheme = darkColorScheme()) {
                    CompositionLocalProvider(LocalTouchPlayerCast provides cast, LocalPlayerSleep provides PlayerSleepState()) {
                        Surface(Modifier.fillMaxSize()) {
                            if (playerShown) TouchPlayerContent(account, host)
                        }
                    }
                }
            }
        }
    }

    private class Decoder(playing: Boolean) : SimpleBasePlayer(Looper.getMainLooper()) {
        val seeks = mutableListOf<Long>()
        private var value = State.Builder().setAvailableCommands(
            Player.Commands.Builder().addAll(
                Player.COMMAND_PLAY_PAUSE,
                Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM,
                Player.COMMAND_RELEASE,
                Player.COMMAND_GET_CURRENT_MEDIA_ITEM,
                Player.COMMAND_GET_TIMELINE
            ).build()
        ).setPlaylist(listOf(MediaItemData.Builder("example").setDurationUs(60_000_000).setIsSeekable(true).build()))
            .setPlaybackState(Player.STATE_READY).setPlayWhenReady(playing, Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST)
            .setContentPositionMs(20_000).build()
        override fun getState(): State = value
        override fun handleSetPlayWhenReady(playWhenReady: Boolean) = Futures.immediateVoidFuture().also {
            value = value.buildUpon().setPlayWhenReady(playWhenReady, Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST).build()
        }
        override fun handleSeek(mediaItemIndex: Int, positionMs: Long, seekCommand: Int) = Futures.immediateVoidFuture().also {
            seeks += positionMs
            value = value.buildUpon().setContentPositionMs(positionMs).build()
        }
        override fun handleRelease() = Futures.immediateVoidFuture()
    }
}
