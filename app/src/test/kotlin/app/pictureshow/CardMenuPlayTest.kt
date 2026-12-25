/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import app.pictureshow.core.Account
import app.pictureshow.core.AccountStore
import app.pictureshow.core.CatalogService
import app.pictureshow.core.ClientResult
import app.pictureshow.core.ItemPage
import app.pictureshow.core.MediaItem
import app.pictureshow.core.Server
import app.pictureshow.core.TextPersistence
import app.pictureshow.core.User
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

@OptIn(ExperimentalCoroutinesApi::class)
class CardMenuPlayTest {
    private val account = Account(Server("s", "Test", "https://example.test", "12"), User("u", "Viewer"), "fake")

    /** Play on a show asks the server which episode comes next. The viewer closes the menu and goes on before it answers. */
    @Test fun aSlowAnswerNeverPlaysAfterTheMenuIsClosed() = runTest {
        val played = mutableListOf<String>()
        var answer = CompletableDeferred<ClientResult<ItemPage>>()
        val service = object : CatalogService by CatalogModelsTest.FakeCatalog() {
            override suspend fun nextUp(account: Account, seriesId: String?) = answer.await()
        }
        val session = CatalogSession(
            service,
            AccountStore(object : TextPersistence {
                override suspend fun read(): String? = null
                override suspend fun write(value: String) = Unit
            })
        )
        fun menu() = CardMenuState(
            MediaItem("show", "Invented show", "Series"),
            inWatching = false,
            account,
            session,
            backgroundScope,
            onPlay = { played += it.id },
            onOpen = {},
            onClosed = {}
        )
        val next: ClientResult<ItemPage> = ClientResult.Success(ItemPage(listOf(MediaItem("e2", "Second", "Episode"))))
        menu().run {
            page.rows.first { it.key == "play" }.onClick()
            runCurrent()
            back()
        }
        answer.complete(next)
        runCurrent()
        assertEquals(emptyList(), played)

        answer = CompletableDeferred(next)
        menu().page.rows.first { it.key == "play" }.onClick()
        runCurrent()
        assertEquals(listOf("e2"), played, "Still open: it plays")
    }
}
