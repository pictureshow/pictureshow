/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import app.pictureshow.core.Account
import app.pictureshow.core.ClientError
import app.pictureshow.core.ClientResult
import app.pictureshow.core.ErrorKind
import app.pictureshow.core.Server
import app.pictureshow.core.User
import app.pictureshow.core.livetv.LiveInfo
import app.pictureshow.core.livetv.LiveTvService
import kotlin.test.assertEquals
import kotlinx.coroutines.CompletableDeferred
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.compose.KoinIsolatedContext
import org.koin.core.KoinApplication
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin
import org.koin.dsl.module
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** review-f1 #2: on a server without tuners the rail never shows Live TV, not even while LiveTv/Info is answering. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30], application = Application::class)
class LiveTvOfferTest {
    @get:Rule(order = -2)
    val timeLimit = PerTestTimeLimit(120)

    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private val account = Account(Server("s", "Test", "https://example.test", "12"), User("u1", "Viewer"), "fake")
    private val tunerless = LiveInfo(
        enabled = true,
        services = listOf(
            buildJsonObject {
                put("Name", JsonPrimitive("Emby"))
                put("Tuners", JsonArray(emptyList()))
            }
        ),
        enabledUsers = emptyList()
    )
    private val refused = Account(Server("s", "Test", "https://example.test", "12"), User("u2", "Guest"), "fake")
    private val held = CompletableDeferred<Unit>()

    private lateinit var koin: KoinApplication

    @Before fun koin() {
        LiveTvOfferCache.clear()
        val fake = LiveFake()
        val service = object : LiveTvService by fake {
            override suspend fun info(account: Account): ClientResult<LiveInfo> = if (account.user.id == refused.user.id) {
                ClientResult.Failure(ClientError(ErrorKind.SERVER, "Forbidden", status = 403))
            } else {
                held.await()
                ClientResult.Success(tunerless)
            }
        }
        koin = startKoin { modules(module { single<LiveTvService> { service } }) }
    }

    @After fun stop() {
        stopKoin()
        LiveTvOfferCache.clear()
    }

    // One composition for both cases, written before the container was pinned with KoinIsolatedContext.
    @Test fun tunerlessNeverShowsTheEntryAndARefusalHidesIt() {
        LiveTvOfferCache.put(refused.key, true)
        val tunerlessFrames = mutableListOf<Boolean>()
        val refusedFrames = mutableListOf<Boolean>()
        compose.setContent {
            // Pinned to this test's container: in the full suite the composition otherwise found another test's.
            KoinIsolatedContext(koin) {
                tunerlessFrames += rememberLiveTvOffered(account)
                refusedFrames += rememberLiveTvOffered(refused)
            }
        }
        compose.waitForIdle()
        held.complete(Unit)
        compose.waitForIdle()
        // Never true while LiveTv/Info is answering, nor after it says there's no tuner (it blinked in and out before).
        assertEquals(listOf(false), tunerlessFrames.distinct())
        // A viewer without Live TV access gets 403: not offered, whatever was known before.
        assertEquals(false, refusedFrames.last())
    }
}
