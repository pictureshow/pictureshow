/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.desktop

import androidx.compose.foundation.layout.*
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.unit.dp
import app.pictureshow.core.*
import app.pictureshow.ui.PictureshowTheme
import kotlin.test.*

/** Compose checks for the leg 172 pilot fixes (hosted gate only: the remote container lacks Skiko). */
@OptIn(ExperimentalTestApi::class)
class DesktopPilotFixesUiTest {
    /** D2: inside the clipping controls Surface, the frame still draws over the window, above the band and uncut. */
    @Test fun seekPreviewDrawsOverTheWindowNotInsideTheClippedControlsBand() = runComposeUiTest {
        val info = TrickplayInfo(width = 320, height = 180, tileWidth = 10, tileHeight = 10, thumbnailCount = 100, interval = 10_000)
        setContent { PictureshowTheme { DesktopHoverHost {
            Column(Modifier.size(800.dp, 600.dp)) {
                Spacer(Modifier.weight(1f))
                Surface(Modifier.fillMaxWidth().height(40.dp)) {
                    Box(Modifier.fillMaxWidth().height(20.dp)) {
                        SeekPreviewFrame(ImageBitmap(3200, 1800), info, TrickplayTile(info, 0, 1, 2), "0:33", 300f, 1000)
                    }
                }
            }
        } } }
        val frame = onNodeWithContentDescription("Preview at 0:33").assertIsDisplayed().fetchSemanticsNode()
        assertTrue(frame.boundsInRoot.bottom < with(density) { 560.dp.toPx() } && frame.boundsInRoot.height == frame.size.height.toFloat(), "above the band, and whole: ${frame.boundsInRoot}")
        assertEquals(1, onAllNodes(isRoot()).fetchSemanticsNodes().size, "a popup that goes away with the pointer closes the app")
    }

    private fun railState() = DesktopState(sortBy = "SortName",
        catalog = DesktopCatalogState(railIds = listOf("a", "z"), railNames = listOf("alpha", "zulu")))

    /** D5: at the height a 1280x800 window gives the rail (about 480 dp), every letter through Z is on screen. */
    @Test fun letterRailFitsItsHeightThroughZ() = runComposeUiTest {
        val c = DesktopController(java.nio.file.Files.createTempDirectory("pictureshow-rail-").toFile())
        setContent { PictureshowTheme { Box(Modifier.size(200.dp, 480.dp)) { LetterRail(railState(), c) } } }
        val z = onNodeWithTag("letter:Z").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        assertTrue(z.bottom <= with(density) { 480.dp.toPx() } + 0.5f, "Z must sit inside the rail's height")
    }

    /** D5: at 800x600 the rail is shorter than its smallest entries, so it scrolls and Z is reachable. */
    @Test fun letterRailScrollsToZWhenTooShort() = runComposeUiTest {
        val c = DesktopController(java.nio.file.Files.createTempDirectory("pictureshow-rail-").toFile())
        setContent { PictureshowTheme { Box(Modifier.size(200.dp, 240.dp)) { LetterRail(railState(), c) } } }
        onNodeWithTag("letter:Z").performScrollTo().assertIsDisplayed()
    }
}
