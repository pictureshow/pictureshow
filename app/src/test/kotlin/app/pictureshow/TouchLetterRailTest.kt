/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performSemanticsAction
import app.pictureshow.core.Account
import app.pictureshow.core.JUMP_LETTERS
import app.pictureshow.core.MediaItem
import app.pictureshow.core.Server
import app.pictureshow.core.User
import kotlin.test.assertEquals
import kotlin.test.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** BROWSE-05, BROWSE-06 and the library's count on a phone. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30], application = Application::class)
class TouchLetterRailTest {
    @get:Rule
    val compose = createComposeRule()

    private val films = JUMP_LETTERS.drop(1).flatMap { letter ->
        (1..2).map { MediaItem("$letter$it", "$letter film $it", type = "Movie") }
    }
    private val state = CatalogGridState(
        Account(Server("s", "Test", "https://example.test", "12"), User("u", "Viewer"), "fake"),
        MediaItem("library", "Movies", type = "CollectionFolder", collectionType = "movies"),
        items = films.take(20),
        total = films.size,
        railIds = films.map(MediaItem::id),
        railNames = films.map(MediaItem::name)
    )

    @Test
    fun aThumbBetweenLettersMeansTheNearestOneWithTitles() {
        assertEquals("C", touchRailLetter(listOf("A", "C", "T"), JUMP_LETTERS.indexOf("D")))
        assertEquals("A", touchRailLetter(listOf("A", "C", "T"), -4))
        assertEquals("T", touchRailLetter(listOf("A", "C", "T"), 99))
        assertNull(touchRailLetter(emptyList(), 3))
    }

    @Test
    fun aLetterNotLoadedYetIsAskedForAndShownOnceItArrives() {
        var shown by mutableStateOf(state)
        val jumps = mutableListOf<String>()
        var shuffled = 0
        compose.setContent {
            MaterialTheme {
                TouchCatalogGrid(
                    shown, {}, {}, { _, _ -> }, {}, {}, {},
                    onJump = { jumps += it },
                    onJumpDone = { shown = shown.copy(jumpTarget = null) },
                    onShuffle = { shuffled++ }
                ) {}
            }
        }
        compose.onNodeWithTag("touch:count").assertIsDisplayed()
        compose.onNodeWithTag("touch:shuffle").performSemanticsAction(SemanticsActions.OnClick)
        assertEquals(1, shuffled)
        compose.onNodeWithTag("touch:rail").performSemanticsAction(SemanticsActions.SetProgress) { it(25f) }
        assertEquals(listOf("Z"), jumps)
        compose.onNodeWithTag("touch:card:Z1").assertDoesNotExist()
        shown = shown.copy(items = films, jumpTarget = "Z1")
        compose.waitForIdle()
        compose.onNodeWithTag("touch:card:Z1").assertIsDisplayed()
        assertNull(shown.jumpTarget)
    }

    @Test
    fun aShortLibraryOrAnotherOrderHasNoLetters() {
        var shown by mutableStateOf(state.copy(sortBy = "DateCreated"))
        compose.setContent { MaterialTheme { TouchCatalogGrid(shown, {}, {}, { _, _ -> }, {}, {}, {}, onJump = {}) {} } }
        compose.onNodeWithTag("touch:rail").assertDoesNotExist()
        val few = films.take(8)
        shown = state.copy(items = few, total = 8, railIds = few.map(MediaItem::id), railNames = few.map(MediaItem::name))
        compose.waitForIdle()
        compose.onNodeWithTag("touch:rail").assertDoesNotExist()
    }
}
