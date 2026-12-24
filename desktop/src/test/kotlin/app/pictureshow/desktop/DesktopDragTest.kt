/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.desktop

import java.io.File
import kotlin.test.*

class DesktopDragTest {
    private val middles = (0..4).associateWith { it * 60f + 30f }

    @Test fun aRowLandsPastTheRowsItsEdgeHasHalfCovered() {
        fun at(from: Int, middle: Float) = landing(from, middle, 30f, middles)
        assertEquals(1, at(1, 90f)); assertEquals(1, at(1, 120f))
        assertEquals(2, at(1, 121f)); assertEquals(3, at(1, 210f)); assertEquals(4, at(1, 900f))
        assertEquals(3, at(3, 180f)); assertEquals(2, at(3, 179f)); assertEquals(0, at(3, -10f))
    }

    @Test fun aRowCarriedFarFromItsPlaceStillLandsAmongTheRowsInSight() {
        val top = (0..9).associateWith { 40f + it * 80f }
        assertEquals(2, landing(25, 200f, 40f, top), "row 25 itself has scrolled away below")
        assertEquals(27, landing(3, 200f, 40f, (25..34).associateWith { 40f + (it - 25) * 80f }), "and above")
    }

    @Test fun onlyASubtitleIsTakenFromWhatWasDropped() {
        val folder = File(System.getProperty("java.io.tmpdir"), "a film (2010)")
        val film = File(folder, "film.mkv").toURI().toString(); val words = File(folder, "film.en.SRT")
        assertEquals(words.absoluteFile, droppedSubtitle(listOf(film, words.toURI().toString()))?.absoluteFile)
        assertNull(droppedSubtitle(listOf(film, "not an address")))
    }

    @Test fun aCardsButtonsWaitForTheMousesSecondMovement() {
        val steps = MouseSteps()
        val at = androidx.compose.ui.geometry.Offset(400f, 300f)
        steps.seen(at); steps.seen(at)
        assertFalse(steps.moving, "it only came to stand there")
        steps.seen(at.copy(x = 404f))
        assertTrue(steps.moving)
        steps.left(); steps.seen(at)
        assertFalse(steps.moving)
    }
}
