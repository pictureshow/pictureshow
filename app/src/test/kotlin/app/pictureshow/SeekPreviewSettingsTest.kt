/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import android.app.Application
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import androidx.tv.material3.MaterialTheme
import app.pictureshow.core.Account
import app.pictureshow.core.AccountStore
import app.pictureshow.core.ClientIdentity
import app.pictureshow.core.Server
import app.pictureshow.core.TextPersistence
import app.pictureshow.core.User
import app.pictureshow.core.previews.PreviewProgress
import app.pictureshow.core.previews.SeekPreviewClient
import app.pictureshow.core.previews.SeekPreviewMode
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.OutgoingContent
import java.util.Collections
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** SET-24 on the TV: what an admin sees, and that the one switch makes the change that upgrades previews. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30], application = Application::class, qualifiers = "w960dp-h540dp-land-xhdpi")
class SeekPreviewSettingsTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    @After fun stop() = scope.cancel()

    private val account = Account(Server("s-k", "Test", "http://localhost/jf", "12"), User("u", "Admin"), "fictional-token")
    private val posts: MutableMap<String, String> = Collections.synchronizedMap(mutableMapOf())

    private fun client(keyframes: Boolean, tile: Int = 10, failUsersMe: Boolean = false, failPost: Boolean = false) = SeekPreviewClient(
        HttpClient(MockEngine) {
            engine {
                addHandler { request ->
                    val path = request.url.encodedPath.removePrefix("/jf/")
                    if (request.method == HttpMethod.Post) {
                        if (failPost) return@addHandler respond("", HttpStatusCode.InternalServerError)
                        posts[path] = (request.body as OutgoingContent.ByteArrayContent).bytes().decodeToString()
                        return@addHandler respond("", HttpStatusCode.NoContent)
                    }
                    when (path) {
                        "Users/Me" -> if (failUsersMe) {
                            respond("", HttpStatusCode.InternalServerError)
                        } else {
                            respond("""{"Policy":{"IsAdministrator":true}}""")
                        }
                        "System/Configuration" -> respond(
                            """{"TrickplayOptions":{"EnableKeyFrameOnlyExtraction":$keyframes,"Interval":10000,"TileWidth":$tile,"TileHeight":$tile}}"""
                        )
                        "Library/VirtualFolders" -> respond(
                            """[{"Name":"Movies","ItemId":"m","CollectionType":"movies",""" +
                                """"LibraryOptions":{"EnableTrickplayImageExtraction":true}},""" +
                                """{"Name":"Shows","ItemId":"t","CollectionType":"tvshows","LibraryOptions":{"EnableTrickplayImageExtraction":false}}]"""
                        )
                        "ScheduledTasks" -> respond(
                            """[{"Key":"RefreshTrickplayImages","Id":"task","State":"Idle",""" +
                                """"Triggers":[{"Type":"DailyTrigger","TimeOfDayTicks":108000000000,"MaxRuntimeTicks":144000000000}]}]"""
                        )
                        "Items" -> respond(
                            """{"TotalRecordCount":4,"Items":[""" +
                                """{"RunTimeTicks":72000000000,"Trickplay":{"a":{"320":{"TileWidth":10,"TileHeight":10}}}},""" +
                                """{"RunTimeTicks":72000000000,"Trickplay":{"a":{"320":{"TileWidth":10,"TileHeight":10}}}},""" +
                                """{"RunTimeTicks":72000000000,"Trickplay":{"a":{"320":{"TileWidth":8,"TileHeight":8}}}},""" +
                                """{"RunTimeTicks":72000000000}]}"""
                        )
                        else -> respond("", HttpStatusCode.NotFound)
                    }
                }
            }
        },
        ClientIdentity("TV", "device")
    )

    private fun model(
        keyframes: Boolean,
        tile: Int = 10,
        failUsersMe: Boolean = false,
        failPost: Boolean = false,
        customClient: SeekPreviewClient? = null
    ): SeekPreviewModel {
        val context = RuntimeEnvironment.getApplication()
        context.getSharedPreferences("seek_previews", 0).edit().clear().commit()
        val accounts = AccountStore(
            object : TextPersistence {
                override suspend fun read(): String? = null
                override suspend fun write(value: String) = Unit
            }
        )
        return SeekPreviewModel(
            customClient ?: client(keyframes, tile, failUsersMe, failPost),
            account,
            SeekPreviewMemory(context),
            accounts,
            scope
        )
    }

    private fun waitFor(text: String) = compose.waitUntil(10_000) {
        compose.onAllNodesWithTextCount(text) > 0
    }

    private fun androidx.compose.ui.test.junit4.ComposeContentTestRule.onAllNodesWithTextCount(text: String) =
        onAllNodes(androidx.compose.ui.test.hasText(text, substring = true), useUnmergedTree = true).fetchSemanticsNodes().size

    @Test fun keyframeServerShowsProgressAndExactFramesStartsTheUpgrade() {
        val model = model(keyframes = true)
        compose.setContent { MaterialTheme { TvSeekPreviewPanel(model) {} } }
        waitFor("75% · 3 of 4")
        assertEquals("Keyframes · 75% made", seekPreviewSummary(model.state.value))
        compose.onNodeWithText("Runs every night at", substring = true, useUnmergedTree = true).assertExists()
        compose.onNodeWithTag("previews:exact").assertIsFocused().assertIsOff()
        compose.onNodeWithTag("previews:library:t").assertIsOff()

        // Select on the switch, through the row's click action (the panel is its own window).
        compose.onNodeWithTag("previews:exact").performSemanticsAction(SemanticsActions.OnClick)
        // The save resumes on the main looper, which a condition that reads no UI does not advance by itself.
        runCatching {
            compose.waitUntil(10_000) {
                shadowOf(Looper.getMainLooper()).idle()
                posts.containsKey("System/Configuration")
            }
        }
            .onFailure { throw AssertionError("No configuration saved; state ${model.state.value}, posts ${posts.keys}", it) }
        val saved = posts.getValue("System/Configuration")
        assertTrue(saved.contains("\"EnableKeyFrameOnlyExtraction\":false"), saved)
        assertTrue(saved.contains("\"TileWidth\":8") && saved.contains("\"TileHeight\":8"), saved)
        assertTrue(posts.keys.none { it.startsWith("Library/") }, "Upgrading leaves the libraries as they are")
    }

    @Test fun exactServerCountsOnlyPreviewsAtTheNewGrid() {
        val model = model(keyframes = false, tile = 8)
        compose.setContent { MaterialTheme { TvSeekPreviewPanel(model) {} } }
        // Two 10x10 items and one 8x8 item are made, but only the 8x8 item matches the configured Exact grid.
        waitFor("25% · 1 of 4")
        assertEquals(SeekPreviewMode.Exact, model.state.value.mode)
        assertEquals(PreviewProgress(4, 3, 1), model.state.value.progress)
        assertEquals("Exact frames · 25%", seekPreviewSummary(model.state.value))
    }

    @Test fun writeFailureKeepsItsErrorVisibleAndRetryUsable() {
        val model = model(keyframes = true, failPost = true)
        compose.setContent { MaterialTheme { TvSeekPreviewPanel(model) {} } }
        waitFor("75% · 3 of 4")
        compose.onNodeWithTag("previews:exact").performSemanticsAction(SemanticsActions.OnClick)
        compose.waitUntil(10_000) {
            shadowOf(Looper.getMainLooper()).idle()
            !model.state.value.saving && model.state.value.error != null
        }
        // Let any post-write reload finish and confirm it did not wipe the write failure.
        compose.waitForIdle()
        shadowOf(Looper.getMainLooper()).idle()
        assertNotNull(model.state.value.error, "A write failure must stay visible instead of being cleared by a follow-up GET")
        compose.onNodeWithTag("previews:retry").assertExists()
    }

    @Test fun initialLoadFailureFocusesRetry() {
        val model = model(keyframes = true, failUsersMe = true)
        compose.setContent { MaterialTheme { TvSeekPreviewPanel(model) {} } }
        compose.waitUntil(10_000) {
            shadowOf(Looper.getMainLooper()).idle()
            compose.onAllNodesWithTextCount("Retry") > 0
        }
        compose.waitForIdle()
        compose.onNodeWithTag("previews:retry").assertIsFocused()
    }

    @Test fun inFlightCountAndLoadDoNotOverwriteANewerWriteOrRetainStaleModeState() {
        var keyframes = true
        var tile = 10
        val holdStaleCount = CompletableDeferred<Unit>()
        val staleCountStarted = CompletableDeferred<Unit>()
        val holdExactCount = CompletableDeferred<Unit>()
        val exactCountStarted = CompletableDeferred<Unit>()
        var countCalls = 0
        val custom = SeekPreviewClient(
            HttpClient(MockEngine) {
                engine {
                    addHandler { request ->
                        val path = request.url.encodedPath.removePrefix("/jf/")
                        if (request.method == HttpMethod.Post) {
                            keyframes = false
                            tile = 8
                            return@addHandler respond("", HttpStatusCode.NoContent)
                        }
                        when (path) {
                            "Users/Me" -> respond("""{"Policy":{"IsAdministrator":true}}""")
                            "System/Configuration" -> respond(
                                """{"TrickplayOptions":{"EnableKeyFrameOnlyExtraction":$keyframes,"Interval":10000,"TileWidth":$tile,"TileHeight":$tile}}"""
                            )
                            "Library/VirtualFolders" -> respond(
                                """[{"Name":"Movies","ItemId":"m","CollectionType":"movies",""" +
                                    """"LibraryOptions":{"EnableTrickplayImageExtraction":true}}]"""
                            )
                            "ScheduledTasks" -> respond("""[]""")
                            "Items" -> {
                                val call = ++countCalls
                                when (call) {
                                    2 -> {
                                        staleCountStarted.complete(Unit)
                                        holdStaleCount.await()
                                    }
                                    3 -> {
                                        exactCountStarted.complete(Unit)
                                        holdExactCount.await()
                                    }
                                }
                                respond(
                                    """{"TotalRecordCount":4,"Items":[""" +
                                        """{"RunTimeTicks":72000000000,"Trickplay":{"a":{"320":{"TileWidth":10,"TileHeight":10}}}},""" +
                                        """{"RunTimeTicks":72000000000,"Trickplay":{"a":{"320":{"TileWidth":10,"TileHeight":10}}}},""" +
                                        """{"RunTimeTicks":72000000000,"Trickplay":{"a":{"320":{"TileWidth":8,"TileHeight":8}}}},""" +
                                        """{"RunTimeTicks":72000000000}]}"""
                                )
                            }
                            else -> respond("", HttpStatusCode.NotFound)
                        }
                    }
                }
            },
            ClientIdentity("TV", "device")
        )
        val model = model(keyframes = true, customClient = custom)
        // Seed a 24 h old Keyframes snapshot so the initial count computes a real daysLeft estimate.
        val prefs = RuntimeEnvironment.getApplication().getSharedPreferences("seek_previews", 0)
        prefs.edit()
            .putString("${account.server.id}.snapMode", SeekPreviewMode.Keyframes.name)
            .putLong("${account.server.id}.snapAt", System.currentTimeMillis() - 24L * 3_600_000L)
            .putInt("${account.server.id}.snapDone", 1)
            .commit()

        model.load(count = true)
        compose.waitUntil(10_000) {
            shadowOf(Looper.getMainLooper()).idle()
            model.state.value.progress == PreviewProgress(4, 3, 0) && model.state.value.daysLeft != null
        }

        // Start a Keyframes count and suspend it mid-flight, then switch to Exact while it is in flight.
        model.count()
        compose.waitUntil(10_000) {
            shadowOf(Looper.getMainLooper()).idle()
            staleCountStarted.isCompleted
        }
        model.setExact(true)
        // Unblock the stale Keyframes count while Exact is saving/loading; it must be cancelled and ignored.
        holdStaleCount.complete(Unit)
        compose.waitUntil(10_000) {
            shadowOf(Looper.getMainLooper()).idle()
            model.state.value.mode == SeekPreviewMode.Exact && exactCountStarted.isCompleted
        }
        assertNull(model.state.value.progress, "Stale Keyframes progress must not survive into Exact mode")
        assertNull(model.state.value.daysLeft, "Stale Keyframes daysLeft must be cleared on mode change")
        holdExactCount.complete(Unit)
        compose.waitUntil(10_000) {
            shadowOf(Looper.getMainLooper()).idle()
            model.state.value.progress == PreviewProgress(4, 3, 1)
        }
        assertNull(model.state.value.daysLeft)
    }
}
