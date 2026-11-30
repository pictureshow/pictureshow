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
import kotlin.test.assertTrue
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

    private fun client(keyframes: Boolean) = SeekPreviewClient(
        HttpClient(MockEngine) {
            engine {
                addHandler { request ->
                    val path = request.url.encodedPath.removePrefix("/jf/")
                    if (request.method == HttpMethod.Post) {
                        posts[path] = (request.body as OutgoingContent.ByteArrayContent).bytes().decodeToString()
                        return@addHandler respond("", HttpStatusCode.NoContent)
                    }
                    when (path) {
                        "Users/Me" -> respond("""{"Policy":{"IsAdministrator":true}}""")
                        "System/Configuration" -> respond(
                            """{"TrickplayOptions":{"EnableKeyFrameOnlyExtraction":$keyframes,"Interval":10000,"TileWidth":10,"TileHeight":10}}"""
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
                                """{"RunTimeTicks":72000000000,"Trickplay":{"a":{"320":{"TileWidth":10,"TileHeight":10}}}},""" +
                                """{"RunTimeTicks":72000000000}]}"""
                        )
                        else -> respond("", HttpStatusCode.NotFound)
                    }
                }
            }
        },
        ClientIdentity("TV", "device")
    )

    private fun model(keyframes: Boolean): SeekPreviewModel {
        val context = RuntimeEnvironment.getApplication()
        context.getSharedPreferences("seek_previews", 0).edit().clear().commit()
        val accounts = AccountStore(
            object : TextPersistence {
                override suspend fun read(): String? = null
                override suspend fun write(value: String) = Unit
            }
        )
        return SeekPreviewModel(client(keyframes), account, SeekPreviewMemory(context), accounts, scope)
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
        val model = model(keyframes = false)
        compose.setContent { MaterialTheme { TvSeekPreviewPanel(model) {} } }
        // All four sit at 10x10, the configured grid here, so every made preview counts as exact.
        waitFor("75% · 3 of 4")
        assertEquals(SeekPreviewMode.Exact, model.state.value.mode)
        assertEquals(PreviewProgress(4, 3, 3), model.state.value.progress)
        assertEquals("Exact frames · 75%", seekPreviewSummary(model.state.value))
    }
}
