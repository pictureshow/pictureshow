/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.unit.dp
import androidx.tv.material3.ColorScheme
import androidx.tv.material3.MaterialTheme
import app.pictureshow.core.Account
import app.pictureshow.core.MediaItem
import app.pictureshow.core.Server
import app.pictureshow.core.User
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.test.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.LooperMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30], application = Application::class, qualifiers = "w960dp-h540dp-land-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@LooperMode(LooperMode.Mode.PAUSED)
class AccessibilityContrastTest {
    @get:Rule(order = -2)
    val timeLimit = PerTestTimeLimit(180)

    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private fun ratio(a: Color, b: Color): Float =
        (maxOf(a.luminance(), b.luminance()) + .05f) / (minOf(a.luminance(), b.luminance()) + .05f)

    /**
     * CAT-02a: the focus ring (white, 3dp) and a selected season's ring (2dp) sit on the art's own edge, inside it, with
     * at least 3:1 against the page around the card and against the art they frame (here a season's tint placeholder).
     */
    private fun assertArtworkRing(focused: Boolean) {
        val outline = if (focused) Color.White else SelectedSeasonOutline
        val account = Account(Server("s", "Screen room", "https://media.example.test", "12.0.0"), User("u", "Viewer"), "fake")
        compose.setContent {
            PictureshowTheme {
                Box(Modifier.fillMaxSize().background(Color(0xFF10131C)).padding(40.dp)) {
                    CatalogCard(MediaItem("season", "Season 1", "Season"), account, false, {
                    }, Modifier.testTag("card"), selected = !focused)
                }
            }
        }
        val node = compose.onNodeWithTag("card")
        if (focused) node.performSemanticsAction(SemanticsActions.RequestFocus) { it() }
        compose.mainClock.advanceTimeBy(1000)
        compose.waitForIdle()
        val bounds = node.getUnclippedBoundsInRoot()
        val width = bounds.right.value - bounds.left.value
        val scale = if (focused) CARD_FOCUS_SCALE else 1f
        // The art is the card's 2:3 top; focus scales the whole card about its centre.
        val centreX = (bounds.left.value + bounds.right.value) / 2
        val centreY = (bounds.top.value + bounds.bottom.value) / 2
        fun x(v: Float) = centreX + (v - centreX) * scale
        fun y(v: Float) = centreY + (v - centreY) * scale
        val left = x(bounds.left.value)
        val right = x(bounds.right.value)
        val top = y(bounds.top.value)
        val bottom = y(bounds.top.value + width * 1.5f)
        val midX = (left + right) / 2
        val midY = (top + bottom) / 2
        val inset = if (focused) 1.5f else 1f
        val density = compose.activity.resources.displayMetrics.density
        val bitmap = Bitmap.createBitmap(1920, 1080, Bitmap.Config.ARGB_8888)
        compose.runOnIdle { compose.activity.window.decorView.draw(Canvas(bitmap)) }
        fun at(px: Float, py: Float) = Color(bitmap.getPixel((px * density).roundToInt(), (py * density).roundToInt()))
        try {
            listOf(left + inset to midY, right - inset to midY, midX to top + inset, midX to bottom - inset).forEach { (px, py) ->
                val pixel = at(px, py)
                assertTrue(
                    listOf(pixel.red to outline.red, pixel.green to outline.green, pixel.blue to outline.blue)
                        .all { (seen, want) -> abs(seen - want) <= 35f / 255f },
                    "Ring missing at ($px,$py): ${Integer.toHexString(pixel.toArgb())}"
                )
            }
            val gutter = at(left - 4f, midY)
            assertTrue(ratio(outline, gutter) >= 3f, "Ring lost contrast against the page")
            val art = at(midX, top + 16f)
            assertTrue(ratio(outline, art) >= 3f, "Ring lost contrast against the art: ${Integer.toHexString(art.toArgb())}")
        } finally {
            bitmap.recycle()
        }
    }

    /** CAT-02a: the watched mark is a dark check on a solid light disc, so it reads over any artwork, focused or not. */
    @Test
    fun focusedWatchedMarkKeepsItsCheckAgainstItsOwnDisc() {
        compose.setContent {
            PictureshowTheme {
                CatalogCard(
                    MediaItem("movie", "A Film", "Movie", userData = app.pictureshow.core.ItemUserData(played = true)),
                    Account(Server("s", "Screen room", "https://media.example.test", "12.0.0"), User("u", "Viewer"), "fake"),
                    false,
                    {
                    },
                    Modifier.testTag("card")
                )
            }
        }
        compose.onNodeWithTag("card").performSemanticsAction(SemanticsActions.RequestFocus) { it() }
        compose.mainClock.advanceTimeBy(1000)
        compose.waitForIdle()
        val mark = compose.onNode(androidx.compose.ui.test.hasTestTag("card:watched"), useUnmergedTree = true).getBoundsInRoot()
        val density = compose.activity.resources.displayMetrics.density
        val bitmap = android.graphics.Bitmap.createBitmap(1920, 1080, android.graphics.Bitmap.Config.ARGB_8888)
        compose.runOnIdle { compose.activity.window.decorView.draw(android.graphics.Canvas(bitmap)) }
        val lums = mutableListOf<Float>()
        try {
            // The inner half of the disc: the check's strokes and the disc around them, none of the art behind.
            val cx = (mark.left.value + mark.right.value) / 2
            val cy = (mark.top.value + mark.bottom.value) / 2
            val r = (mark.right.value - mark.left.value) / 4
            var py = cy - r
            while (py <= cy + r) {
                var px = cx - r
                while (px <= cx + r) {
                    lums += androidx.compose.ui.graphics.Color(bitmap.getPixel((px * density).toInt(), (py * density).toInt())).luminance()
                    px += .5f
                }
                py += .5f
            }
        } finally {
            bitmap.recycle()
        }
        val ratio = (lums.max() + .05f) / (lums.min() + .05f)
        kotlin.test.assertTrue(ratio >= 4.5f, "watched mark contrast $ratio")
    }

    @Test
    fun focusedCardRingSitsOnTheArtsEdgeWithContrast() = assertArtworkRing(true)

    @Test
    fun selectedSeasonRingSitsOnTheArtsEdgeWithContrast() = assertArtworkRing(false)

    /** A music row's artist line and track number follow the row, so they stay readable when focus turns it light. */
    private fun assertMusicRowSecondaryText(focused: Boolean) {
        // Read from composition: a color-only change redraws text without a new layout, so a layout result can be stale.
        var muted = Color.Unspecified
        compose.setContent {
            PictureshowTheme {
                Box(Modifier.fillMaxSize().background(Color(0xFF10131C)).padding(40.dp)) {
                    androidx.tv.material3.Surface(onClick = {}, scale = musicRowScale, modifier = Modifier.testTag("row")) {
                        androidx.compose.foundation.layout.Column(Modifier.padding(horizontal = 10.dp, vertical = 6.dp)) {
                            androidx.tv.material3.Text("Slow Current")
                            muted = musicMutedOnRow
                            androidx.tv.material3.Text("Marta Oren", color = muted)
                        }
                    }
                }
            }
        }
        val row = compose.onNodeWithTag("row")
        if (focused) row.performSemanticsAction(SemanticsActions.RequestFocus) { it() }
        compose.mainClock.advanceTimeBy(1000)
        compose.waitForIdle()
        // The row merges its texts, so the text's own bounds come from the unmerged tree.
        val node = compose.onNodeWithText("Marta Oren", useUnmergedTree = true)
        val text = node.getUnclippedBoundsInRoot()
        val density = compose.activity.resources.displayMetrics.density
        val bitmap = Bitmap.createBitmap(1920, 1080, Bitmap.Config.ARGB_8888)
        compose.runOnIdle { compose.activity.window.decorView.draw(Canvas(bitmap)) }
        try {
            // Just left of the text, inside the row's padding: the row's own fill, focused or not.
            val background =
                Color(bitmap.getPixel(((text.left.value - 4f) * density).roundToInt(), ((text.top.value + 4f) * density).roundToInt()))
            val foreground = muted.compositeOver(background)
            val contrast = ratio(foreground, background)
            val colors = "${Integer.toHexString(muted.toArgb())} on ${Integer.toHexString(background.toArgb())}"
            assertTrue(contrast >= 4.5f, "music row secondary text contrast $contrast (focused=$focused): $colors")
            // A full-width row sits 12 dp from its More button, so focus mustn't grow it past its own bounds.
            val box = row.getUnclippedBoundsInRoot()
            val middle = (box.top.value + box.bottom.value) / 2
            val beside = bitmap.getPixel(((box.right.value + 4f) * density).roundToInt(), (middle * density).roundToInt())
            val page = Color(0xFF10131C).toArgb()
            assertTrue(
                listOf(16, 8, 0).all { shift -> abs(((beside shr shift) and 255) - ((page shr shift) and 255)) <= 8 },
                "focused music row grew past its bounds: ${Integer.toHexString(beside)}"
            )
        } finally {
            bitmap.recycle()
        }
    }

    /** A selected tab and a page's Play keep a #B8C4FF ring at rest, so they read as selected or primary with focus elsewhere. */
    @Test
    fun musicSelectedButtonCarriesTheSelectedRingAtRest() {
        compose.setContent {
            PictureshowTheme {
                Box(Modifier.fillMaxSize().background(Color(0xFF10131C)).padding(40.dp)) {
                    androidx.tv.material3.Button(onClick = {}, border = musicSelectedBorder, modifier = Modifier.testTag("selected")) {
                        androidx.tv.material3.Text("Songs")
                    }
                }
            }
        }
        compose.mainClock.advanceTimeBy(1000)
        compose.waitForIdle()
        val box = compose.onNodeWithTag("selected").getUnclippedBoundsInRoot()
        val density = compose.activity.resources.displayMetrics.density
        val bitmap = Bitmap.createBitmap(1920, 1080, Bitmap.Config.ARGB_8888)
        compose.runOnIdle { compose.activity.window.decorView.draw(Canvas(bitmap)) }
        try {
            // Across the left edge, halfway down: the ring may sit just inside or just outside the bounds.
            val middle = ((box.top.value + box.bottom.value) / 2 * density).roundToInt()
            val ring = SelectedSeasonOutline.toArgb()
            val edge = (-4..4).map { bitmap.getPixel(((box.left.value + it) * density).roundToInt(), middle) }
            assertTrue(
                edge.any { pixel -> listOf(16, 8, 0).all { shift -> abs(((pixel shr shift) and 255) - ((ring shr shift) and 255)) <= 24 } },
                "selected button edge is ${edge.map(Integer::toHexString)}, not the selected ring"
            )
        } finally {
            bitmap.recycle()
        }
    }

    @Test
    fun musicRowSecondaryTextStaysReadableWhenFocused() = assertMusicRowSecondaryText(true)

    @Test
    fun musicRowSecondaryTextIsReadableUnfocused() = assertMusicRowSecondaryText(false)

    @Test
    fun preparingStatusKeepsContrastOverAWhiteDecodedFrame() {
        compose.setContent {
            PictureshowTheme {
                Box(Modifier.fillMaxSize().background(Color.White).padding(40.dp)) { PlaybackStatus("Preparing playback…") }
            }
        }
        val node = compose.onNodeWithText("Preparing playback…")
        val layouts = mutableListOf<androidx.compose.ui.text.TextLayoutResult>()
        node.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
        val foreground = layouts.single().layoutInput.style.color
        val bounds = node.getUnclippedBoundsInRoot()
        val density = compose.activity.resources.displayMetrics.density
        val bitmap = Bitmap.createBitmap(1920, 1080, Bitmap.Config.ARGB_8888)
        compose.runOnIdle { compose.activity.window.decorView.draw(Canvas(bitmap)) }
        try {
            val background =
                Color(bitmap.getPixel(((bounds.left.value + 2f) * density).roundToInt(), ((bounds.top.value + 2f) * density).roundToInt()))
            assertTrue(ratio(foreground, background) >= 4.5f, "status text contrast ${ratio(foreground, background)}")
        } finally {
            bitmap.recycle()
        }
    }

    @Test
    fun themeTextFocusAndArtworkScrimsMeetAaIncludingWhiteVideoFrames() {
        lateinit var scheme: ColorScheme
        compose.setContent { PictureshowTheme { scheme = MaterialTheme.colorScheme } }
        compose.waitForIdle()
        val window = Color(0xFF10131C)
        val textPairs = listOf(
            "window" to (scheme.onSurface to window),
            "card" to (scheme.onSurfaceVariant to scheme.surfaceVariant),
            "button" to (scheme.onSurfaceVariant to scheme.surfaceVariant),
            "focused button" to (scheme.inverseOnSurface to scheme.inverseSurface),
            "muted" to (Color(0xFFB9C1D6) to window),
            "field" to (Color.White to Color(0xFF202635)),
            "error" to (Color(0xFFFFCCB8) to window),
            "badge over white art" to (scheme.onSurfaceVariant to Color(0xDD202635).compositeOver(Color.White)),
            "artwork fallback" to (scheme.onSurfaceVariant to Color(0xFF262D3D)),
            "controls over white video" to (scheme.onSurface to Color(0xE610131C).compositeOver(Color.White)),
            "track panel over white video" to (scheme.onSurface to Color(0xF510131C).compositeOver(Color.White)),
            "buffer error over white video" to (scheme.onSurface to Color(0xEE10131C).compositeOver(Color.White))
        )
        textPairs.forEach { (label, pair) ->
            val actual = ratio(pair.first, pair.second)
            println("$label: $actual")
            assertTrue(actual >= 4.5f, "$label contrast $actual")
        }
        listOf(window, scheme.surfaceVariant).forEach { background ->
            assertTrue(ratio(scheme.border, background) >= 3f, "card focus border against $background")
            assertTrue(ratio(Color(0xFFB8C4FF), background) >= 3f, "selection and field border against $background")
        }
        assertTrue(ratio(Color(0xFFB8C4FF), Color.DarkGray) >= 3f, "player progress")
    }
}
