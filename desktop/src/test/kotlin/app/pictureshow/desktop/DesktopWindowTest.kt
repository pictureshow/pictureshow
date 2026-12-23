/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.desktop

import androidx.compose.ui.geometry.Rect
import java.awt.Rectangle
import kotlin.test.*

class DesktopWindowTest {
    private val main = Rectangle(0, 0, 1920, 1040)
    private val second = Rectangle(1920, 0, 2560, 1400)

    @Test fun theWindowOpensWhereItWasLeft() {
        val left = DesktopWindowPlace(2100, 120, 1500, 900, maximized = true)
        assertEquals(left, openingPlace(left, listOf(main, second)))
    }

    @Test fun aScreenThatIsGoneBringsTheWindowBackToTheFirst() {
        val back = openingPlace(DesktopWindowPlace(2100, 120, 1500, 900), listOf(main))
        assertTrue(main.contains(Rectangle(back.x, back.y, back.width, back.height)), "$back")
        // Only a sliver of the top line is left to take hold of.
        val sliver = openingPlace(DesktopWindowPlace(1900, 100, 1200, 800), listOf(main))
        assertTrue(main.contains(Rectangle(sliver.x, sliver.y, sliver.width, sliver.height)), "$sliver")
    }

    @Test fun theFirstStartFitsSmallAndLargeScreens() {
        for (screen in listOf(Rectangle(0, 0, 1366, 728), main, Rectangle(0, 0, 3840, 2120))) {
            val first = openingPlace(null, listOf(screen))
            assertTrue(screen.contains(Rectangle(first.x, first.y, first.width, first.height)), "$screen $first")
        }
    }

    @Test fun edgesPullMaximizeOffersLayoutsAndTheRestIsThePage() {
        val button = Rect(1100f, 4f, 1144f, 48f)
        fun at(x: Int, y: Int, edge: Int = 8) = framePart(x, y, 1200, 800, edge, button)
        assertEquals(FramePart.TopLeft, at(2, 2)); assertEquals(FramePart.Right, at(1197, 400)); assertEquals(FramePart.Bottom, at(600, 799))
        assertEquals(FramePart.Maximize, at(1120, 20)); assertEquals(FramePart.Inside, at(600, 20))
        // Large or full, no edge can be pulled: the very corner is the page's.
        assertEquals(FramePart.Inside, at(0, 0, edge = 0))
    }

    @Test fun aMaximizedWindowStopsAtTheTaskbarAndFullScreenKeepsTheWholeScreen() {
        val free = Rectangle(0, 0, 1920, 1032)
        assertTrue(hangsOver(Rectangle(-8, -8, 1936, 1048), free))
        assertFalse(hangsOver(Rectangle(0, 0, 1920, 1080), free))
        assertFalse(hangsOver(Rectangle(100, 100, 1500, 800), free))
    }
}
