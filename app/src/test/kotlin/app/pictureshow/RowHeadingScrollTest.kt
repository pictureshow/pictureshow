/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import kotlin.test.assertEquals
import org.junit.Test

class RowHeadingScrollTest {
    @Test fun goingDownTakesTheHeadingAboveWhollyOut() {
        // The row above starts at 100 with a heading 30 tall; a scroll of 115 would cut it, 130 clears it.
        assertEquals(130f, wholeHeadings(115f, offset = 450f, rows = listOf(100f, 410f), heading = 30f))
        assertEquals(90f, wholeHeadings(90f, offset = 450f, rows = listOf(100f, 410f), heading = 30f))
        assertEquals(140f, wholeHeadings(140f, offset = 450f, rows = listOf(100f, 410f), heading = 30f))
    }

    @Test fun goingUpBringsTheRowsOwnHeadingIn() {
        assertEquals(-90f, wholeHeadings(-50f, offset = -50f, rows = listOf(-90f, 250f), heading = 30f))
    }

    // A scroll is asked again every frame; it stopped as soon as the card was in view, with the heading still cut.
    @Test fun aScrollGoesOnUntilNoHeadingIsCut() {
        assertEquals(15f, wholeHeadings(0f, offset = 340f, rows = listOf(-15f, 295f), heading = 30f))
        assertEquals(-40f, wholeHeadings(0f, offset = 0f, rows = listOf(-40f, 300f), heading = 30f))
        assertEquals(0f, wholeHeadings(0f, offset = 325f, rows = listOf(-30f, 280f), heading = 30f))
    }

    @Test fun aTallRowStartsAtItsHeading() {
        assertEquals(200f, wholeHeadings(215f, offset = 240f, rows = listOf(200f), heading = 30f))
    }

    @Test fun captionsGetTheirRoomFromTheButtonsOnlyWhenTheyWouldMeet() {
        assertEquals(0, captionRoom(buttonsBottom = 300, panelTop = 400, captions = 80, buttonsHeight = 64, safeTop = 0))
        assertEquals(65, captionRoom(buttonsBottom = 107, panelTop = 150, captions = 65, buttonsHeight = 64, safeTop = 0))
        // Never so much that the buttons leave the screen.
        assertEquals(46, captionRoom(buttonsBottom = 87, panelTop = 110, captions = 65, buttonsHeight = 64, safeTop = 0))
    }
}
