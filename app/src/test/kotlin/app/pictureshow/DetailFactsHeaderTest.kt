/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import android.app.Application
import android.content.pm.PackageManager
import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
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

/** CAT-05a/05b on TV: the file facts, tagline and credits show, the Resume pill carries progress, and cast stays in view. */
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

    private fun show(item: MediaItem) {
        shadowOf(compose.activity.packageManager).setSystemFeature(PackageManager.FEATURE_LEANBACK, true)
        compose.setContent {
            PictureshowTheme {
                CatalogDetail(CatalogDetailState(account, item, loading = false), {}, {}, {}, {}, {}, { _, _ -> })
            }
        }
    }

    @Test
    fun movieShowsFactsTaglineCreditsAndCastAboveTheFold() {
        show(movie())
        compose.onNodeWithTag("detail:play").assertIsFocused()
        val facts = compose.onNodeWithTag("detail:facts").fetchSemanticsNode()
        assertEquals(
            listOf("1080p, HEVC, SDR. Audio: English, AC-3 5.1, 1 more audio track. Subtitles: English, SRT, 1 more subtitle"),
            facts.config[SemanticsProperties.ContentDescription]
        )
        compose.onNodeWithTag("detail:tagline").assertExists()
        compose.onNodeWithText("Directed by Invented Director").assertExists()
        // No progress, no bar.
        assertTrue(compose.onAllNodesWithTagCount("detail:play-progress") == 0)
        val cast = compose.onNodeWithText("Cast & crew").getUnclippedBoundsInRoot()
        // The heading and the top of the cast cards are in view, as other 10-foot clients show their cast.
        assertTrue(cast.top.value < 470f, "Cast & crew too low to show the cards: $cast")
    }

    @Test
    fun largeTypeKeepsFactsAndActionsOnScreen() {
        RuntimeEnvironment.setFontScale(1.3f)
        try {
            show(movie(position = 18_000_000_000))
            compose.onNodeWithTag("detail:play").assertIsFocused()
            // Large type gives up the tagline so the facts and actions land together.
            assertEquals(0, compose.onAllNodesWithTagCount("detail:tagline"))
            listOf("detail:facts", "detail:play", "detail:play-progress").forEach { tag ->
                val b = compose.onNodeWithTag(tag, useUnmergedTree = true).getUnclippedBoundsInRoot()
                assertTrue(b.bottom.value <= 540f && b.top.value >= 0f, "$tag off screen at 1.3x: $b")
            }
        } finally {
            RuntimeEnvironment.setFontScale(1f)
        }
    }

    @Test
    fun resumePillDrawsProgressAndSpeaksTimeLeft() {
        show(movie(position = 18_000_000_000))
        compose.onNodeWithTag("detail:play").assertIsFocused()
        compose.onNodeWithTag("detail:play-progress", useUnmergedTree = true).assertExists()
        val play = compose.onNodeWithTag("detail:play").fetchSemanticsNode()
        assertEquals("1h 5m left", play.config[SemanticsProperties.StateDescription])
    }

    private fun androidx.compose.ui.test.junit4.ComposeTestRule.onAllNodesWithTagCount(tag: String) =
        onAllNodes(androidx.compose.ui.test.hasTestTag(tag), useUnmergedTree = true).fetchSemanticsNodes().size
}
