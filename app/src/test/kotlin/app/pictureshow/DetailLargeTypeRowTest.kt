/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import android.app.Application
import android.content.pm.PackageManager
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import app.pictureshow.core.Account
import app.pictureshow.core.ItemUserData
import app.pictureshow.core.MediaItem
import app.pictureshow.core.Server
import app.pictureshow.core.TrailerChoice
import app.pictureshow.core.User
import kotlin.math.abs
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.LooperMode

/**
 * At 1.3x system type on a 960x540 dp TV, every Detail action label shows whole (CAT-05: the row may wrap), on first
 * open and through a playback return, and no pill changes width while its "when ready" label becomes the ready one
 * (CAT-08).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30], application = Application::class, qualifiers = "w960dp-h540dp-land-xhdpi")
@LooperMode(LooperMode.Mode.PAUSED)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class DetailLargeTypeRowTest {
    @get:Rule(order = -2)
    val timeLimit = PerTestTimeLimit(180)

    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private val account = Account(Server("s", "Demo", "https://media.example.test", "12.0.0"), User("u", "Viewer"), "fake")
    private val trailerEntry = DiscoveryEntry(
        card = MediaItem("tr1", "Official Trailer", "Trailer"),
        subtitle = "YouTube",
        trailer = TrailerChoice(key = "tr1", title = "Official Trailer", url = "https://youtu.be/dQw4w9WgXcQ", youTubeId = "dQw4w9WgXcQ")
    )
    private val trailerRow = DiscoveryRow("trailers", "Trailer", true, listOf(trailerEntry))
    private val seven = listOf(
        "detail:play",
        "detail:from-start",
        "detail:favorite",
        "detail:download",
        "detail:subtitles",
        "detail:trailer",
        "detail:played"
    )
    private val movie = MediaItem(
        "book",
        "The Book of Life",
        "Movie",
        productionYear = 2014,
        overview = "A short invented overview.",
        genres = listOf("Animation", "Adventure"),
        canDownload = true,
        userData = ItemUserData(playbackPositionTicks = 17_180_000_000L)
    )

    private fun bounds(tag: String) = compose.onNodeWithTag(tag, useUnmergedTree = true).getUnclippedBoundsInRoot()

    private fun assertWhole(tags: List<String>, phase: String) {
        tags.forEach { tag ->
            val layouts = mutableListOf<TextLayoutResult>()
            compose.onNodeWithTag("$tag-label", useUnmergedTree = true)
                .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
            val layout = layouts.single()
            val text = layout.layoutInput.text.text
            val cut = layout.hasVisualOverflow || (0 until layout.lineCount).any { layout.isLineEllipsized(it) }
            assertFalse(cut, "$phase: \"$text\" on $tag is cut off at 1.3x type (layout ${layout.size})")
        }
    }

    private fun show(state: androidx.compose.runtime.State<CatalogDetailState>) {
        shadowOf(compose.activity.packageManager).setSystemFeature(PackageManager.FEATURE_LEANBACK, true)
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 1.3f)) {
                PictureshowTheme {
                    CatalogDetail(
                        state.value,
                        onOpen = {},
                        onSeason = {},
                        onPlayed = {},
                        onFavorite = {},
                        onRetry = {},
                        onPendingAction = { true },
                        origin = movie,
                        onDownload = { _, _, _ -> },
                        discovery = listOf(trailerRow),
                        onDiscovery = {},
                        onSubtitleDownload = {}
                    )
                }
            }
        }
        compose.waitForIdle()
    }

    @Test
    fun firstOpenShowsEveryLabelWholeAtLargeType() {
        show(mutableStateOf(CatalogDetailState(account, movie, loading = false, readSucceeded = true)))
        assertWhole(seven, "first open")
    }

    @Test
    fun playbackReturnShowsEveryLabelWholeAndKeepsPillWidthsAtLargeType() {
        val state = mutableStateOf(CatalogDetailState(account, movie, loading = true, playbackPending = true))
        show(state)
        val pendingTags = listOf("detail:play-pending", "detail:from-start-pending", "detail:favorite-pending", "detail:played-pending")
        assertWhole(pendingTags, "pending")
        val pendingWidths = pendingTags.associateWith { bounds(it).let { r -> r.right - r.left } }
        compose.runOnIdle { state.value = state.value.copy(loading = false, playbackPending = false, readSucceeded = true) }
        compose.waitForIdle()
        assertWhole(seven, "ready")
        listOf("detail:play" to "detail:play-pending", "detail:from-start" to "detail:from-start-pending").forEach { (ready, pending) ->
            val width = bounds(ready).let { it.right - it.left }
            assertTrue(abs((width - pendingWidths.getValue(pending)).value) <= 0.5f, "$ready width $width != pending $pending width")
        }
    }
}
