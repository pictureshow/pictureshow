/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import androidx.lifecycle.ViewModelStore
import app.pictureshow.core.Account
import app.pictureshow.core.AccountStore
import app.pictureshow.core.CatalogService
import app.pictureshow.core.ClientResult
import app.pictureshow.core.MediaItem
import app.pictureshow.core.Server
import app.pictureshow.core.TextPersistence
import app.pictureshow.core.User
import app.pictureshow.core.UserConfiguration
import app.pictureshow.core.UserConfigurationService
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject

/**
 * Review of Round 4, finding 8: with the TV's system captions on, Detail learns the caption language the player fills a
 * missing subtitle with (PLAY-10), from the same user configuration the player reads.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class DetailCaptionLanguageTest {
    private val dispatcher = StandardTestDispatcher()
    private val store = ViewModelStore()
    private val account = Account(Server("s", "Test", "https://example.test", "12"), User("u", "Viewer"), "fake")
    private val film = MediaItem("film", "Invented film", "Movie")
    private val accounts = AccountStore(object : TextPersistence {
        override suspend fun read(): String? = null
        override suspend fun write(value: String) {}
    })

    private class Service(private val mode: String) :
        CatalogService by CatalogModelsTest.FakeCatalog(),
        UserConfigurationService {
        override suspend fun configuration(account: Account) = ClientResult.Success(
            UserConfiguration(
                buildJsonObject {
                    put("SubtitleMode", JsonPrimitive(mode))
                    put("SubtitleLanguagePreference", JsonPrimitive("spa"))
                }
            )
        )

        override suspend fun saveConfiguration(account: Account, configuration: UserConfiguration) = ClientResult.Success(Unit)
    }

    @BeforeTest fun setup() = Dispatchers.setMain(dispatcher)

    @AfterTest fun teardown() {
        store.clear()
        Dispatchers.resetMain()
    }

    private fun detail(mode: String, captions: Boolean) =
        CatalogDetailViewModel(account, film, CatalogSession(Service(mode), accounts)) { captions }.also { store.put(mode + captions, it) }

    @Test fun captionsOnTakeTheViewersSubtitleLanguage() = runTest(dispatcher) {
        val vm = detail("Default", captions = true)
        runCurrent()
        assertEquals("spa", vm.state.value.captionLanguage)
    }

    @Test fun captionsOffOrModeNoneLeaveTheServersChoice() = runTest(dispatcher) {
        val off = detail("Default", captions = false)
        val none = detail("None", captions = true)
        runCurrent()
        assertNull(off.state.value.captionLanguage)
        assertNull(none.state.value.captionLanguage)
    }
}
