/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import app.pictureshow.core.ClientError
import app.pictureshow.core.ClientResult
import app.pictureshow.core.ErrorKind
import app.pictureshow.core.ItemPage
import app.pictureshow.core.MediaItem
import app.pictureshow.core.music.MusicFilter
import app.pictureshow.core.music.MusicRequest
import app.pictureshow.core.music.MusicSection
import app.pictureshow.core.music.MusicSort
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest

/** MUS-01: a list open at any place. A wrong page or a late answer would show the wrong album under the right cover. */
@OptIn(ExperimentalCoroutinesApi::class)
class MusicBrowseTest {
    private val asked = mutableListOf<Int>()
    private var total = 1000
    private var failing = false

    private fun shelf(scope: TestScope) = MusicShelf(MusicSection.ALBUMS, "lib", scope) { request: MusicRequest ->
        val start = request.parameters.getValue("startIndex").toInt()
        val name = request.parameters["nameLessThan"]
        delay(10)
        when {
            failing -> ClientResult.Failure(ClientError(ErrorKind.entries.first(), "No answer"))
            name != null -> ClientResult.Success(ItemPage(emptyList(), (name[0] - 'a') * 40))
            else -> {
                asked += start
                val tag = request.parameters["sortBy"]
                ClientResult.Success(
                    ItemPage(
                        (start until minOf(start + 60, total)).map {
                            MediaItem(id = "$tag:$it", name = "$it", type = "MusicAlbum")
                        },
                        total
                    )
                )
            }
        }
    }

    @Test fun aJumpReadsOnlyWhereItLands() = runTest {
        val shelf = shelf(this)
        shelf.start()
        advanceUntilIdle()
        assertEquals(1000, shelf.state.value.total)
        assertEquals(480, shelf.state.value.letters["M"])
        // A fling passes these; nothing between is read.
        shelf.show(200, 215)
        shelf.show(600, 615)
        advanceUntilIdle()
        assertEquals("SortName:610", shelf.state.value.item(610)?.id)
        assertNull(shelf.state.value.item(210))
        assertEquals(listOf(0, 540, 600), asked.sorted())
    }

    @Test fun aNewOrderDropsTheOldListsLateAnswer() = runTest {
        val shelf = shelf(this)
        shelf.start()
        advanceUntilIdle()
        shelf.show(120, 130)
        shelf.sort(MusicSort.ADDED)
        advanceUntilIdle()
        assertEquals("DateCreated,SortName:0", shelf.state.value.item(0)?.id)
        assertNull(shelf.state.value.item(120))
        assertEquals(emptyMap(), shelf.state.value.letters, "Letters belong to A to Z")
        shelf.filter(MusicFilter(favorites = true))
        advanceUntilIdle()
        assertEquals(MusicSort.ADDED, shelf.state.value.sort, "A filter keeps the order")
    }

    @Test fun aFailedPageCanBeAskedForAgain() = runTest {
        val shelf = shelf(this)
        shelf.start()
        advanceUntilIdle()
        failing = true
        shelf.show(300, 310)
        advanceUntilIdle()
        assertNull(shelf.state.value.item(300))
        failing = false
        shelf.retry()
        shelf.show(300, 310)
        advanceUntilIdle()
        assertEquals("SortName:300", shelf.state.value.item(300)?.id)
        assertNull(shelf.state.value.error)
    }
}
