/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import android.app.Application
import android.graphics.Bitmap
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import app.pictureshow.core.Account
import app.pictureshow.core.Chapter
import app.pictureshow.core.ItemUserData
import app.pictureshow.core.MediaItem
import app.pictureshow.core.Server
import app.pictureshow.core.TrickplayInfo
import app.pictureshow.core.User
import app.pictureshow.core.chapterCards
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30], application = Application::class, qualifiers = "w960dp-h540dp-land-xhdpi")
class CardFramesAndChaptersTest {
    @get:Rule
    val compose = createComposeRule()

    private fun testFrame(color: Int = android.graphics.Color.GRAY): ImageBitmap =
        Bitmap.createBitmap(16, 9, Bitmap.Config.ARGB_8888).apply { eraseColor(color) }.asImageBitmap()

    private val account = Account(
        Server("srv", "Home", "https://media.example.test", "12.0.0"),
        User("u1", "Viewer"),
        "token"
    )

    private val trickplay = mapOf(
        "m1" to mapOf("320" to TrickplayInfo(320, 180, 10, 10, 100, 10_000))
    )

    @Test
    fun resumeCardShowsTrickplayFrameAndProgressLine() {
        val item = MediaItem(
            id = "m1",
            name = "Example Film",
            type = "Movie",
            runTimeTicks = 36_000_000_000L,
            userData = ItemUserData(playbackPositionTicks = 12_000_000_000L, played = false),
            trickplay = trickplay
        )
        val fakeFrames = object : CardFrameSource {
            override suspend fun resumeFrame(item: MediaItem): ImageBitmap = testFrame()
        }
        compose.setContent {
            CompositionLocalProvider(LocalCardFrames provides fakeFrames) {
                CatalogCard(
                    item = item,
                    account = account,
                    wide = true,
                    showResumeFrame = true,
                    onClick = {}
                )
            }
        }
        compose.waitForIdle()
        compose.onNodeWithTag("card:resume-frame", useUnmergedTree = true).assertExists()
        compose.onNodeWithTag("card:progress", useUnmergedTree = true).assertExists()
    }

    @Test
    fun resumeCardWithoutTrickplayFallsBackWithoutFrameOverlay() {
        val item = MediaItem(
            id = "m2",
            name = "No Trickplay Film",
            type = "Movie",
            runTimeTicks = 36_000_000_000L,
            userData = ItemUserData(playbackPositionTicks = 12_000_000_000L, played = false)
        )
        val fakeFrames = object : CardFrameSource {
            override suspend fun resumeFrame(item: MediaItem): ImageBitmap? = null
        }
        compose.setContent {
            CompositionLocalProvider(LocalCardFrames provides fakeFrames) {
                CatalogCard(
                    item = item,
                    account = account,
                    wide = true,
                    showResumeFrame = true,
                    onClick = {}
                )
            }
        }
        compose.waitForIdle()
        compose.onNodeWithTag("card:resume-frame", useUnmergedTree = true).assertDoesNotExist()
        compose.onNodeWithTag("card:progress", useUnmergedTree = true).assertExists()
    }

    @Test
    fun chapterWithoutImageOrTrickplayShowsQuietEdgedTileWithoutCentredTimeNeverFolderIcon() {
        val title = MediaItem(
            id = "m3",
            name = "Book of Stories",
            type = "Movie",
            backdropImageTags = listOf("bd-tag"),
            chapters = listOf(
                Chapter(startTicks = 0L, name = "Chapter 1"),
                Chapter(startTicks = 3_400_000_000L, name = "Chapter 2")
            )
        )
        val chapters = chapterCards(title.chapters)
        val chapter = chapters[1]
        compose.setContent {
            CatalogCard(
                item = chapter.chapterItem(title),
                account = account,
                wide = true,
                showArtPlaceholder = false,
                artworkUrl = "",
                artworkOverlay = { ChapterCardArt(account, title, chapter, chapterFrame = null) },
                onClick = {}
            )
        }
        compose.waitForIdle()
        compose.onNodeWithTag("chapter:quiet-tile", useUnmergedTree = true).assertExists()
        // CAT-33 (r6 item 6): a partial fallback is an edged tile; the time is the caption's, not centred on the art.
        compose.onNode(hasText("5:40") and hasAnyAncestor(hasTestTag("chapter:quiet-tile")), useUnmergedTree = true).assertDoesNotExist()
        compose.onNodeWithTag("card:placeholder-icon", useUnmergedTree = true).assertDoesNotExist()
    }

    @Test
    fun chapterWithTrickplayShowsFrameOverQuietTile() {
        val title = MediaItem(
            id = "m1",
            name = "Trickplay Film",
            type = "Movie",
            chapters = listOf(
                Chapter(startTicks = 0L, name = "Chapter 1"),
                Chapter(startTicks = 3_400_000_000L, name = "Chapter 2")
            ),
            trickplay = trickplay
        )
        val chapter = chapterCards(title.chapters)[1]
        compose.setContent {
            Box(Modifier.size(240.dp, 135.dp)) {
                ChapterCardArt(account, title, chapter) { _, _ -> testFrame() }
            }
        }
        // The picture is checked for black off the main thread, which waitForIdle doesn't wait for.
        compose.waitUntil(5_000) {
            compose.onAllNodesWithTag("chapter:frame", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithTag("card:placeholder-icon", useUnmergedTree = true).assertDoesNotExist()
    }

    @Test
    fun chapterOpeningOnBlackTakesAFrameFurtherIn() {
        val title = MediaItem(
            id = "m1",
            name = "Fade In",
            type = "Movie",
            chapters = listOf(Chapter(startTicks = 0L, name = "Chapter 1"), Chapter(startTicks = 300_000_000L, name = "Chapter 2")),
            trickplay = trickplay
        )
        val asked = mutableListOf<Long>()
        compose.setContent {
            Box(Modifier.size(240.dp, 135.dp)) {
                ChapterCardArt(account, title, chapterCards(title.chapters)[1]) { _, positionMs ->
                    asked += positionMs
                    testFrame(if (positionMs < 40_000L) android.graphics.Color.BLACK else android.graphics.Color.GRAY)
                }
            }
        }
        // The frame is asked for, then checked for black off the main thread: wait for the picture itself.
        compose.waitUntil(5_000) {
            compose.onAllNodesWithTag("chapter:frame", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
        }
        assertEquals(listOf(33_000L, 40_000L), asked)
    }

    @Test
    fun chapterWithOnlyBlackFramesKeepsItsTile() {
        val title = MediaItem(
            id = "m1",
            name = "Fade In",
            type = "Movie",
            chapters = listOf(Chapter(startTicks = 0L, name = "Chapter 1"), Chapter(startTicks = 120_000_000L, name = "Chapter 2")),
            trickplay = trickplay
        )
        val asked = mutableListOf<Long>()
        compose.setContent {
            Box(Modifier.size(240.dp, 135.dp)) {
                // Chapter 1 runs 12 s, so only the frames at 3 s and 10 s are its own.
                ChapterCardArt(account, title, chapterCards(title.chapters)[0]) { _, positionMs ->
                    asked += positionMs
                    testFrame(android.graphics.Color.BLACK)
                }
            }
        }
        compose.waitUntil(5_000) { asked.size >= 2 }
        compose.waitForIdle()
        compose.onNodeWithTag("chapter:frame", useUnmergedTree = true).assertDoesNotExist()
        compose.onNodeWithTag("chapter:quiet-tile", useUnmergedTree = true).assertExists()
        assertEquals(listOf(3_000L, 10_000L), asked)
    }
}
