/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import android.app.Application
import android.content.pm.PackageManager
import androidx.activity.ComponentActivity
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import app.pictureshow.core.Account
import app.pictureshow.core.ItemUserData
import app.pictureshow.core.MediaItem
import app.pictureshow.core.Server
import app.pictureshow.core.TrailerChoice
import app.pictureshow.core.User
import kotlin.math.abs
import kotlin.test.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode

/**
 * A movie with all seven action-row slots (Play/Resume, Play from start, Favorite, Download, Find subtitles, Trailer,
 * Mark watched) keeps one row after a playback return at 1x font on a 960 dp wide TV, as it does on first open.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30], application = Application::class, qualifiers = "w960dp-h540dp-land-xhdpi")
@LooperMode(LooperMode.Mode.PAUSED)
class DetailPlaybackReturnRowTest {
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

    private fun bounds(tag: String) = compose.onNodeWithTag(tag, useUnmergedTree = true).getUnclippedBoundsInRoot()

    private fun assertOneRow(tags: List<String>, label: String) {
        val firstTop = bounds(tags.first()).top
        tags.forEach { tag ->
            val rect = bounds(tag)
            assertTrue(abs((rect.top - firstTop).value) <= 6f, "$label: $tag wrapped onto another row: $rect vs firstTop=$firstTop")
            assertTrue(rect.right <= 916.dp, "$label: $tag extends past TV safe margin: $rect")
        }
    }

    @Test
    fun playbackReturnKeepsAllSevenActionsOnOneRowAtOneX() {
        val movie = MediaItem(
            "book",
            "The Book of Life",
            "Movie",
            productionYear = 2014,
            overview = "A short invented overview.",
            genres = listOf("Animation", "Adventure"),
            canDownload = true,
            userData = ItemUserData(playbackPositionTicks = 17_180_000_000L)
        )
        val state = mutableStateOf(CatalogDetailState(account, movie, loading = true, playbackPending = true))
        shadowOf(compose.activity.packageManager).setSystemFeature(PackageManager.FEATURE_LEANBACK, true)
        compose.setContent {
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
        compose.waitForIdle()
        // Pending: the fresh read is still held. Download, Find subtitles and Trailer are hidden until it lands.
        val pendingTags = listOf("detail:play-pending", "detail:from-start-pending", "detail:favorite-pending", "detail:played-pending")
        assertOneRow(pendingTags, "pending")
        val pendingWidths = pendingTags.associateWith { bounds(it).let { r -> r.right - r.left } }
        compose.runOnIdle { state.value = state.value.copy(loading = false, playbackPending = false, readSucceeded = true) }
        compose.waitForIdle()
        assertOneRow(seven, "ready")
        // Through the switch from "when ready" to the ready labels, no pill changes width.
        listOf("detail:play" to "detail:play-pending", "detail:from-start" to "detail:from-start-pending").forEach { (ready, pending) ->
            val width = bounds(ready).let { it.right - it.left }
            assertTrue(abs((width - pendingWidths.getValue(pending)).value) <= 0.5f, "$ready width $width != pending $pending width")
        }
    }
}
