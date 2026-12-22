/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.DeviceConfigurationOverride
import androidx.compose.ui.test.Locales
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.text.intl.LocaleList
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import app.pictureshow.core.Account
import app.pictureshow.core.AccountStore
import app.pictureshow.core.MediaItem
import app.pictureshow.core.Server
import app.pictureshow.core.TextPersistence
import app.pictureshow.core.User
import app.pictureshow.core.playback.MediaSourceInfo
import app.pictureshow.core.playback.MediaStream
import app.pictureshow.core.playback.MediaStreamType
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpStatusCode
import kotlin.test.assertEquals
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin
import org.koin.dsl.module
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** PLAY-65 on the page itself: what it says will play, as the device changes under it. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class, qualifiers = "en")
class PlayChoicePageTest {
    @get:Rule(order = -2)
    val timeLimit = PerTestTimeLimit(180)

    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val http = HttpClient(MockEngine) { engine { addHandler { respond("", HttpStatusCode.NoContent) } } }

    @After fun cleanup() {
        stopKoin()
        http.close()
    }

    @Test fun aLanguageChangeUnderAnOpenPageUpdatesTheUsualTrackAndTheOrder() {
        val saved = object : DataStore<Preferences> {
            override val data = MutableStateFlow(emptyPreferences())
            override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences =
                transform(data.value).also { data.value = it }
        }
        startKoin {
            modules(
                module {
                    single { http }
                    single { DeviceIdentityStore(saved) }
                    single { PlaybackPreferencesStore(saved) }
                }
            )
        }
        val accounts = AccountStore(object : TextPersistence {
            override suspend fun read(): String? = null
            override suspend fun write(value: String) = Unit
        })
        val audio = listOf("eng", "fra").mapIndexed { i, language -> MediaStream(MediaStreamType.Audio, i + 1, "aac", language = language) }
        val film = MediaItem("film", "A film", "Movie", mediaSources = listOf(MediaSourceInfo(id = "film", mediaStreams = audio)))
        val account = Account(Server("s", "Test", "https://example.test", "12"), User("u", "Viewer"), "fake")
        val catalog = CatalogSession(CatalogModelsTest.FakeCatalog(), accounts)
        var choice: PlayChoiceState? = null
        var locales by mutableStateOf(LocaleList("en"))
        var pages = 0
        compose.setContent {
            DeviceConfigurationOverride(DeviceConfigurationOverride.Locales(locales)) {
                remember { pages++ }
                choice = rememberPlayChoice(account, CatalogDetailState(account, film), catalog, local = false)
            }
        }

        fun shows(language: String, first: String) {
            compose.waitUntil(10_000) {
                compose.waitForIdle()
                choice?.ready == true && choice?.line == language
            }
            assertEquals(first, choice!!.leading.rows.first().first)
        }
        shows("English", "1")
        compose.runOnIdle { locales = LocaleList("fr") }
        shows("French", "2")
        assertEquals(1, pages, "the page stayed open")
    }
}
