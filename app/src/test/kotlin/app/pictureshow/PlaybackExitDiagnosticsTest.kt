/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import android.app.Application
import android.content.Context
import android.view.View
import android.view.accessibility.AccessibilityManager
import androidx.activity.ComponentActivity
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import app.pictureshow.core.Account
import app.pictureshow.core.MediaItem
import app.pictureshow.core.Server
import app.pictureshow.core.User
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode
import org.robolectric.shadows.ShadowLog

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30], application = Application::class, qualifiers = "w960dp-h540dp-land-xhdpi")
@LooperMode(LooperMode.Mode.PAUSED)
class PlaybackExitDiagnosticsTest {
    @get:Rule(order = -2)
    val timeLimit = PerTestTimeLimit(180)

    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun hostOwnedObservationSurvivesPlayerRemovalAndReadsRealDetailFocusWithAccessibilityOff() {
        lateinit var nav: NavHostController
        lateinit var exit: (MediaItem?) -> Unit
        val account = Account(Server("server", "Test", "https://example.test", "12"), User("viewer", "Viewer"), "fake")
        val item = MediaItem("film", "Private invented title", "Movie")
        shadowOf(compose.activity.getSystemService(Context.ACCESSIBILITY_SERVICE) as AccessibilityManager).setEnabled(false)
        compose.setContent {
            PictureshowTheme {
                nav = rememberNavController()
                exit = rememberPlaybackExit(nav)
                NavHost(nav, startDestination = "item?item={item}") {
                    composable(
                        "item?item={item}",
                        listOf(
                            navArgument("item") {
                                type = NavType.StringType
                                defaultValue = "fixture"
                            }
                        )
                    ) {
                        CatalogDetail(CatalogDetailState(account, item, loading = false), {}, {}, {}, {}, {})
                    }
                    composable("player") { BasicText("Player") }
                }
            }
        }
        compose.onNodeWithTag("detail:play").assertIsFocused()
        compose.runOnIdle { nav.navigate("player") }
        compose.onNodeWithText("Player").assertExists()
        ShadowLog.clear()
        compose.runOnIdle { finishPlayback(null) { exit(null) } }
        compose.onNodeWithText("Player").assertDoesNotExist()
        compose.onNodeWithTag("detail:play").assertIsFocused()
        compose.mainClock.advanceTimeBy(1_100)
        compose.waitForIdle()
        val line = lines().single()
        assertTrue(line.contains("sampleMs=1000 destination=item lifecycle=RESUMED"), line)
        assertTrue(line.endsWith("contentFocused=true"), line)
        assertFalse(line.contains("Private") || line.contains("fixture") || line.contains("{item}"), line)
        compose.runOnIdle { assertEquals("item?item={item}", nav.currentDestination?.route) }
    }

    private val first = MediaItem("e1", "Episode one", "Episode", seriesId = "series")
    private val second = MediaItem("e2", "Episode two", "Episode", seriesId = "series")

    /** Play-through 2026-12-17 (tv23): Back after Next lands on the playing episode's page, not the one left. */
    @Test fun exitAfterNextReplacesTheLeftEpisodesPageWithThePlayingOne() {
        assertEquals(listOf("home", "item:e2"), exitScenario(first, second))
        compose.onNodeWithText("Page e2").assertExists()
    }

    @Test fun exitWithoutNextReturnsToTheSamePage() = assertEquals(listOf("home", "item:e1"), exitScenario(first, first))

    @Test fun exitAfterNextFromTheSeriesPageKeepsTheSeriesPage() =
        assertEquals(listOf("home", "item:series"), exitScenario(MediaItem("series", "A series", "Series"), second))

    /** Seen 2026-12-23: Back from a playlist's player left its page deaf to the remote, waiting for an answer it never gives. */
    @Test fun onlyATitlesPageHoldsTheRemoteAfterThePlayer() {
        val pages = listOf(first to true, MediaItem("list", "A playlist", "Playlist", isFolder = true) to false)
        val handoff = PlaybackExitHandoff({ 0L }, {})
        lateinit var nav: NavHostController
        lateinit var exit: (MediaItem?) -> Unit
        compose.setContent {
            nav = rememberNavController()
            exit = rememberPlaybackExit(nav, handoff)
            NavHost(nav, startDestination = "home") {
                composable("home") { BasicText("Home") }
                composable("item?item={item}", listOf(navArgument("item") { type = NavType.StringType })) { BasicText("Page") }
                composable("player") { BasicText("Player") }
            }
        }
        for ((item, holds) in pages) {
            compose.runOnIdle {
                nav.navigate(itemRoute(item))
                nav.navigate("player")
            }
            compose.waitForIdle()
            compose.runOnIdle { exit(null) }
            compose.waitForIdle()
            assertEquals(holds, handoff.defer(android.view.KeyEvent.KEYCODE_DPAD_DOWN, true, 0) {}, item.type)
            compose.runOnIdle { nav.popBackStack() }
        }
    }

    private fun decode(raw: String) = kotlinx.serialization.json.Json.decodeFromString(MediaItem.serializer(), raw)

    private fun exitScenario(detail: MediaItem, playing: MediaItem): List<String> {
        lateinit var nav: NavHostController
        lateinit var exit: (MediaItem?) -> Unit
        compose.setContent {
            nav = rememberNavController()
            exit = rememberPlaybackExit(nav)
            NavHost(nav, startDestination = "home") {
                composable("home") { BasicText("Home") }
                composable("item?item={item}", listOf(navArgument("item") { type = NavType.StringType })) {
                    BasicText("Page " + decode(it.arguments!!.getString("item")!!).id)
                }
                composable("player?item={item}", listOf(navArgument("item") { type = NavType.StringType })) { BasicText("Player") }
            }
        }
        compose.runOnIdle {
            nav.navigate(itemRoute(detail))
            nav.navigate(
                "player?item=" + android.net.Uri.encode(kotlinx.serialization.json.Json.encodeToString(MediaItem.serializer(), first))
            )
        }
        compose.waitForIdle()
        compose.runOnIdle { exit(playing) }
        compose.waitForIdle()
        return compose.runOnIdle {
            nav.currentBackStack.value.mapNotNull { entry ->
                val route = entry.destination.route ?: return@mapNotNull null
                entry.arguments?.getString("item")?.let { "item:" + decode(it).id } ?: route
            }
        }
    }

    @Test fun aScreenWithoutAnInputTargetReportsNoContentFocus() = focusScenario(target = false)

    @Test fun zeroSizeFocusedTargetDoesNotCountAsContentFocus() = focusScenario(zero = true)

    @Test fun semanticallyHiddenFocusedTargetDoesNotCountAsContentFocus() = focusScenario(hidden = true)

    private fun focusScenario(target: Boolean = true, zero: Boolean = false, hidden: Boolean = false) {
        lateinit var host: View
        compose.setContent {
            host = LocalView.current
            val focus = remember { FocusRequester() }
            Box(Modifier.fillMaxSize().then(if (hidden) Modifier.semantics { hideFromAccessibility() } else Modifier)) {
                if (target) {
                    Box(Modifier.size(if (zero) 0.dp else 100.dp).focusRequester(focus).focusable().testTag("target"))
                    LaunchedEffect(Unit) { focus.requestFocus() }
                }
            }
        }
        if (target) compose.onNodeWithTag("target", useUnmergedTree = true).assertIsFocused()
        compose.runOnIdle { assertEquals(false, playbackContentFocused(host)) }
    }

    private fun lines() = ShadowLog.getLogsForTag("PictureshowPlayback").map { it.msg }.filter { it.startsWith("exit-destination ") }
}
