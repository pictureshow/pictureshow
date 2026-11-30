/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Row
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import app.pictureshow.core.Account
import app.pictureshow.core.MediaItem
import app.pictureshow.core.Server
import app.pictureshow.core.User
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.LooperMode

/** Design review, Round 4, D3: a genre or collection tile shows its name once, on the tint, with nothing under the art. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30], application = Application::class, qualifiers = "w960dp-h540dp-land-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@LooperMode(LooperMode.Mode.PAUSED)
class CatalogCardNameOnArtTest {
    @get:Rule(order = -2)
    val timeLimit = PerTestTimeLimit(180)

    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val account = Account(Server("s", "Screen room", "https://media.example.test", "12.0.0"), User("u", "Jamie"), "fake")

    @Test
    fun containerTilesCarryTheirNameOnTheArtAlone() {
        val cards = listOf(
            MediaItem("drama", "Drama", "Genre"),
            MediaItem("set", "Halloween Collection", "BoxSet", productionYear = 1949),
            MediaItem("film", "An Invented Feature", "Movie", productionYear = 2014)
        )
        compose.setContent {
            PictureshowTheme {
                Row {
                    cards.forEach { CatalogCard(it, account, wide = false, onClick = {}, modifier = Modifier.testTag("card:${it.id}")) }
                }
            }
        }
        compose.waitForIdle()
        fun height(id: String) = compose.onNodeWithTag("card:$id").getUnclippedBoundsInRoot().let { it.bottom - it.top }.value
        // A 144 dp poster's art is 216 dp tall; a genre or collection card is the art and nothing under it.
        assertEquals(216f, height("drama"), 1f)
        assertEquals(216f, height("set"), 1f)
        assertTrue(height("film") > 240f, "A film keeps its title and year under the art: ${height("film")}")
    }
}
