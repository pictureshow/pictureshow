/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import android.app.Application
import android.content.pm.PackageManager
import androidx.activity.ComponentActivity
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import app.pictureshow.core.Account
import app.pictureshow.core.ItemUserData
import app.pictureshow.core.MediaItem
import app.pictureshow.core.MediaPerson
import app.pictureshow.core.Server
import app.pictureshow.core.User
import app.pictureshow.core.playback.MediaSourceInfo
import app.pictureshow.core.playback.MediaStream
import app.pictureshow.core.playback.MediaStreamType
import app.pictureshow.core.playback.VideoRangeType
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.LooperMode

/** CAT-05a/05b on TV: the facts line, the file, tagline and credits at the foot, what is left on Resume, and cast in view. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30], application = Application::class, qualifiers = "w960dp-h540dp-land-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@LooperMode(LooperMode.Mode.PAUSED)
class DetailFactsHeaderTest {
    @get:Rule(order = -2)
    val timeLimit = PerTestTimeLimit(180)

    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val account = Account(Server("s", "Screen room", "https://media.example.test", "12.0.0"), User("u", "Jamie"), "fake")

    private val source = MediaSourceInfo(
        id = "v1",
        mediaStreams = listOf(
            MediaStream(
                type = MediaStreamType.Video,
                index = 0,
                codec = "hevc",
                width = 1920,
                height = 804,
                videoRangeType = VideoRangeType.SDR
            ),
            MediaStream(type = MediaStreamType.Audio, index = 1, codec = "ac3", language = "eng", channels = 6, isDefault = true),
            MediaStream(type = MediaStreamType.Audio, index = 2, codec = "dts", language = "eng", channels = 6),
            MediaStream(type = MediaStreamType.Subtitle, index = 3, codec = "subrip", language = "eng"),
            MediaStream(type = MediaStreamType.Subtitle, index = 4, codec = "subrip", language = "spa")
        ),
        defaultAudioStreamIndex = 1,
        defaultSubtitleStreamIndex = 3
    )

    private fun movie(position: Long = 0) = MediaItem(
        "movie", "An Invented Feature", "Movie",
        productionYear = 2014,
        overview = "A long description of an invented film. ".repeat(12),
        genres = listOf("Animation", "Family", "Fantasy"),
        runTimeTicks = 57_000_000_000,
        taglines = listOf("Two worlds. One love."),
        people = listOf(
            MediaPerson("d", "Invented Director", type = "Director"),
            MediaPerson("a1", "First Actor", "Lead", "Actor"),
            MediaPerson("a2", "Second Actor", "Friend", "Actor")
        ),
        mediaSources = listOf(source),
        userData = ItemUserData(playbackPositionTicks = position)
    )

    private fun show(item: MediaItem, captionLanguage: String? = null) {
        shadowOf(compose.activity.packageManager).setSystemFeature(PackageManager.FEATURE_LEANBACK, true)
        compose.setContent {
            PictureshowTheme {
                CatalogDetail(
                    CatalogDetailState(account, item, loading = false, captionLanguage = captionLanguage),
                    {},
                    {},
                    {},
                    {},
                    {},
                    { _, _ -> }
                )
            }
        }
    }

    /** The foot of the page: Down goes through the rows to it. */
    private fun about() {
        repeat(4) {
            if (compose.onAllNodesWithTagCount("detail:about") == 0 ||
                compose.onNodeWithTag("detail:about").fetchSemanticsNode().config.getOrElseNullable(SemanticsProperties.Focused) {
                    false
                } !=
                true
            ) {
                compose.onRoot().performKeyInput { pressKey(Key.DirectionDown) }
                compose.mainClock.advanceTimeBy(1_000)
                compose.waitForIdle()
            }
        }
        compose.onNodeWithTag("detail:about").assertIsFocused()
    }

    /** The whole credits line, with nobody's name cut, and Up goes back to the row above. */
    @Test
    fun aboutAtTheFootTakesTheRemoteAndGivesItBack() {
        val writers = listOf(
            MediaPerson("d", "Jorge R. Gutierrez", type = "Director"),
            MediaPerson("w1", "Jorge R. Gutierrez", type = "Writer"),
            MediaPerson("w2", "Doug Langdale", type = "Writer")
        )
        show(movie().copy(people = writers))
        compose.onNodeWithTag("detail:play").assertIsFocused()
        about()
        compose.onNodeWithText("Directed by Jorge R. Gutierrez · Written by Jorge R. Gutierrez and Doug Langdale").assertExists()
        compose.onNodeWithText("Animation · Family · Fantasy").assertExists()
        compose.onNodeWithTag("detail:ends-at", useUnmergedTree = true).assertExists()
        repeat(2) {
            compose.onRoot().performKeyInput { pressKey(Key.DirectionUp) }
            compose.mainClock.advanceTimeBy(1_000)
            compose.waitForIdle()
        }
        compose.onNodeWithTag("detail:play").assertIsFocused()
    }

    /** Review of Round 4, finding 8: with the TV's captions on, the chip names the caption Play fills in (PLAY-10). */
    @Test
    fun systemCaptionsFillTheSubtitleChipAsThePlayerDoes() {
        val noServerChoice = movie().copy(mediaSources = listOf(source.copy(defaultSubtitleStreamIndex = null)))
        show(noServerChoice, captionLanguage = "es")
        about()
        val facts = compose.onNodeWithTag("detail:facts", useUnmergedTree = true).fetchSemanticsNode()
            .config[SemanticsProperties.ContentDescription].single()
        assertTrue(facts.endsWith("Subtitles: Spanish, SRT, 1 more subtitle"), facts)
    }

    @Test
    fun movieKeepsTheFileAtTheFootAndCastAboveTheFold() {
        show(movie())
        compose.onNodeWithTag("detail:play").assertIsFocused()
        // The line under the title ends with the resolution; an ordinary range says nothing.
        compose.onNodeWithTag("detail:metadata").assertTextEquals("2014 · 1h 35m · 1080p")
        val cast = compose.onNodeWithText("Cast & crew").getUnclippedBoundsInRoot()
        // The heading and the top of the faces are in view, as other 10-foot clients show their cast.
        assertTrue(cast.top.value < 490f, "Cast & crew too low to show the faces: $cast")
        about()
        val facts = compose.onNodeWithTag("detail:facts", useUnmergedTree = true).fetchSemanticsNode()
        assertEquals(
            listOf("1080p, HEVC, SDR. Audio: English, AC-3 5.1, 1 more audio track. Subtitles: English, SRT, 1 more subtitle"),
            facts.config[SemanticsProperties.ContentDescription]
        )
        compose.onNodeWithTag("detail:tagline", useUnmergedTree = true).assertExists()
    }

    @Test
    fun largeTypeKeepsFactsAndActionsOnScreen() {
        RuntimeEnvironment.setFontScale(1.3f)
        try {
            show(movie(position = 18_000_000_000))
            compose.onNodeWithTag("detail:play").assertIsFocused()
            listOf("detail:metadata", "detail:play").forEach { tag ->
                val b = compose.onNodeWithTag(tag, useUnmergedTree = true).getUnclippedBoundsInRoot()
                assertTrue(b.bottom.value <= 540f && b.top.value >= 0f, "$tag off screen at 1.3x: $b")
            }
        } finally {
            RuntimeEnvironment.setFontScale(1f)
        }
    }

    @Test
    fun resumeSaysWhatIsLeftOnce() {
        show(movie(position = 18_000_000_000))
        compose.onNodeWithTag("detail:play").assertIsFocused()
        compose.onNodeWithText("Resume · 1h 5m left").assertExists()
        val play = compose.onNodeWithTag("detail:play").fetchSemanticsNode()
        assertEquals(null, play.config.getOrElseNullable(SemanticsProperties.StateDescription) { null })
    }

    /** review-f1 #10: a Season pill that shows "7m left" is not read a second, second-accurate time left. */
    @Test
    fun seasonPillSaysItsTimeLeftOnce() {
        val episode = MediaItem(
            "ep", "An Invented Episode", "Episode",
            seriesId = "series", seasonId = "season", indexNumber = 1, parentIndexNumber = 1,
            runTimeTicks = 13_200_000_000,
            mediaSources = listOf(source),
            userData = ItemUserData(playbackPositionTicks = 9_120_000_000)
        )
        val season = MediaItem("season", "Season 1", "Season", seriesId = "series", seriesName = "An Invented Show")
        shadowOf(compose.activity.packageManager).setSystemFeature(PackageManager.FEATURE_LEANBACK, true)
        compose.setContent {
            PictureshowTheme {
                CatalogDetail(
                    CatalogDetailState(account, season, loading = false, episodes = listOf(episode)),
                    {},
                    {},
                    {},
                    {},
                    {},
                    { _, _ -> }
                )
            }
        }
        compose.waitForIdle()
        val play = compose.onNodeWithTag("detail:play").fetchSemanticsNode()
        assertEquals(null, play.config.getOrElseNullable(SemanticsProperties.StateDescription) { null })
        val pill = compose.onAllNodes(androidx.compose.ui.test.hasText("7m left", substring = true), useUnmergedTree = true)
        assertTrue(pill.fetchSemanticsNodes().isNotEmpty(), "the pill shows the time left")
    }

    private fun androidx.compose.ui.test.junit4.ComposeTestRule.onAllNodesWithTagCount(tag: String) =
        onAllNodes(androidx.compose.ui.test.hasTestTag(tag), useUnmergedTree = true).fetchSemanticsNodes().size
}
