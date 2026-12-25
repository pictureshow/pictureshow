/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import app.pictureshow.core.Account
import app.pictureshow.core.AccountStore
import app.pictureshow.core.ClientResult
import app.pictureshow.core.ItemUserData
import app.pictureshow.core.MediaItem
import app.pictureshow.core.Server
import app.pictureshow.core.TextPersistence
import app.pictureshow.core.User
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest
import org.junit.Test

/** CAT-40: one press on a card's menu must not take every place in a show with it. */
class WholeShowQuestionTest {
    private val account = Account(Server("s", "Screen room", "https://media.example.test", "12.0.0"), User("u", "Jamie"), "fake")
    private val service = CatalogModelsTest.FakeCatalog().apply { actionResult = ClientResult.Success(ItemUserData(played = true)) }
    private val session = CatalogSession(
        service,
        AccountStore(object : TextPersistence {
            override suspend fun read(): String? = null
            override suspend fun write(value: String) {}
        })
    )

    private fun CardMenuState.press(key: String) = page.rows.single { it.key == key }.onClick()

    @Test fun aWholeShowIsMarkedOnlyAfterTheQuestion() = runTest {
        val show = MediaItem("show", "Invented show", "Series", recursiveItemCount = 178)
        val menu = CardMenuState(show, false, account, session, this, {}, {}, {})
        menu.press("watched")
        testScheduler.advanceUntilIdle()
        assertTrue(service.actions.isEmpty(), "Asking must not mark anything")
        assertEquals("Mark all 178 episodes watched?", menu.page.title)
        menu.press("show-cancel")
        assertTrue(menu.isOpen)
        assertFalse(menu.inside)
        menu.press("watched")
        menu.press("show-mark")
        testScheduler.advanceUntilIdle()
        assertEquals(listOf(Triple("played", "show", true)), service.actions)
    }

    @Test fun oneEpisodeIsMarkedAtOnce() = runTest {
        val menu = CardMenuState(MediaItem("one", "Invented episode", "Episode"), false, account, session, this, {}, {}, {})
        menu.press("watched")
        testScheduler.advanceUntilIdle()
        assertEquals(listOf(Triple("played", "one", true)), service.actions)
    }
}
