/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import app.pictureshow.core.Account
import app.pictureshow.core.AccountStore
import app.pictureshow.core.Chapter
import app.pictureshow.core.ClientResult
import app.pictureshow.core.ItemPage
import app.pictureshow.core.MediaItem
import app.pictureshow.core.PlayerStrip
import app.pictureshow.core.Server
import app.pictureshow.core.TextPersistence
import app.pictureshow.core.User
import kotlin.test.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** PLAY-67: the strip opens on what is playing, and OK plays exactly the episode, or jumps to exactly the chapter, in focus. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30], application = Application::class, qualifiers = "w960dp-h540dp-land-xhdpi")
class PlayerStripTest {
    @get:Rule(order = -2)
    val timeLimit = PerTestTimeLimit(180)

    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val account = Account(Server("s", "Screen room", "https://media.example.test", "12.0.0"), User("u", "Sam"), "fake-token")
    private val season = (1..8).map {
        MediaItem("e$it", "Part $it", "Episode", seriesId = "show", seasonId = "one", parentIndexNumber = 1, indexNumber = it)
    }
    private val played = mutableListOf<String>()
    private val jumps = mutableListOf<Long>()
    private var closed = 0

    private fun show(strip: PlayerStrip, playing: MediaItem, positionMs: Long = 0, list: PlayingList? = null) {
        val fake = CatalogModelsTest.FakeCatalog()
        fake.episodeBlock = { _, _ -> ClientResult.Success(ItemPage(season)) }
        val session = CatalogSession(fake, AccountStore(NoPersistence))
        compose.setContent {
            PictureshowTheme {
                TvPlayerStrip(strip, account, playing, positionMs, session, null, {
                    played += it.id
                }, { jumps += it }, { closed++ }, list = list)
            }
        }
        compose.waitForIdle()
    }

    private fun key(key: Key) {
        compose.onRoot().performKeyInput { pressKey(key) }
        compose.waitForIdle()
    }

    @Test fun okPlaysTheEpisodeInFocus() {
        show(PlayerStrip.Episodes, season[4])
        compose.waitUntil(5_000) { compose.onAllNodesWithTag("strip:episode:e6").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag("strip:episode:e5").assertIsFocused()
        key(Key.DirectionRight)
        compose.onNodeWithTag("strip:episode:e6").assertIsFocused()
        key(Key.DirectionCenter)
        assertEquals(listOf("e6"), played)
        key(Key.DirectionLeft)
        key(Key.DirectionLeft)
        compose.onNodeWithTag("strip:episode:e4").assertIsFocused()
        key(Key.DirectionUp)
        assertEquals(1, closed)
    }

    @Test fun aListShowsItsOwnTitlesAndGoesOnFromTheOneChosen() {
        val other = MediaItem("x", "Elsewhere", "Episode", seriesId = "other", seasonId = "two", seriesName = "Other show")
        val list = PlayingList(listOf(season[0], other, season[0], season[5]), "Rainy days")
        list.after("e1")
        list.after("x")
        show(PlayerStrip.Titles, other, list = list)
        compose.onNodeWithText("Rainy days").assertExists()
        compose.onNodeWithTag("strip:title:1").assertIsFocused()
        key(Key.DirectionLeft)
        key(Key.DirectionCenter)
        assertEquals(listOf("e1"), played)
        assertEquals("x", list.after("e1")?.id)
    }

    @Test fun okJumpsToTheChapterInFocus() {
        val film = MediaItem("film", "Film", "Movie", chapters = (0..4).map { Chapter(it * 600_000_000L, "Part ${it + 1}") })
        show(PlayerStrip.Chapters, film, positionMs = 125_000)
        compose.onNodeWithTag("strip:chapter:2").assertIsFocused()
        key(Key.DirectionRight)
        key(Key.DirectionCenter)
        assertEquals(listOf(180_000L), jumps)
    }

    private object NoPersistence : TextPersistence {
        override suspend fun read(): String? = null
        override suspend fun write(value: String) {}
    }
}
