/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.desktop

import app.pictureshow.core.playback.FrameRateDisplayMode
import kotlin.test.Test
import kotlin.test.assertEquals

class DesktopScreenRateTest {
    private fun screen(id: Int, windowsSays: Int) = FrameRateDisplayMode(id, 3840, 2160, windowsScreenRate(windowsSays))

    /** A television says 23, 24, 50, 59, 60 and 120 to Windows; a screen that fits already isn't made to go black. */
    @Test fun theScreenChangesOnlyWhenTheFilmNeedsIt() {
        val offered = listOf(23, 24, 50, 59, 60, 120).mapIndexed { i, rate -> screen(i + 1, rate) }
        fun chosen(film: Float, at: Int) = screenRateFor(film, screen(99, at), offered)?.id
        assertEquals(listOf(1, 2, 3, null, null, null), listOf(chosen(23.976f, 60), chosen(24f, 60), chosen(25f, 60), chosen(29.97f, 60), chosen(59.94f, 60), chosen(23.976f, 120)))
        assertEquals(null, chosen(1000f, 60))
    }

    @Test fun aRateIsOnlyBelievedWhenThePicturesShowIt() {
        assertEquals(listOf(23.976f, 59.94f, 24000f / 1001f, null, null),
            listOf(filmRate(23.976f, 23.98f), filmRate(29.97f, 59.9f), filmRate(30f, 24f), filmRate(25f, 44.9f), filmRate(25f, null)))
    }

    private class Screen(override val id: String, private vararg val offered: Float) : DesktopScreen {
        var rate = 60f
        override fun now() = FrameRateDisplayMode(1, 3840, 2160, rate)
        override fun change(film: Float): DesktopScreen.Changed? {
            val found = rate
            rate = screenRateFor(film, FrameRateDisplayMode(99, 3840, 2160, rate), offered.mapIndexed { i, it -> FrameRateDisplayMode(i + 1, 3840, 2160, it) })?.refreshRate ?: return null
            return DesktopScreen.Changed(now()) { rate = found }
        }
    }

    /** A screen never stays at a film's rate: not after full screen, not on another screen, not for a title it doesn't suit. */
    @Test fun aScreenGoesBackToHowItWasFound() {
        var clock = 0L
        val keeper = DesktopScreenKeeper { clock }
        val one = Screen("one", 24f, 60f); val two = Screen("two", 24f, 60f)
        fun plays(screen: Screen?, title: Any?, film: Float?) = repeat(30) { clock += 250; keeper.look(screen, title, film)?.invoke() }
        plays(one, "a", 24f); assertEquals(24f, one.rate)
        plays(one, "b", 24f); assertEquals(24f, one.rate)
        plays(one, "c", 25f); assertEquals(60f, one.rate)
        plays(one, "d", 24f); plays(one, "e", null); assertEquals(60f, one.rate)
        plays(one, "f", 24f); plays(two, "f", 24f); assertEquals(60f to 24f, one.rate to two.rate)
        plays(null, null, null); assertEquals(60f, two.rate)
        // Somebody sets the screen themselves while a film plays: that is how it stays.
        plays(one, "g", 24f); one.rate = 120f; plays(one, "g", 24f); plays(null, null, null); assertEquals(120f, one.rate)
        keeper.release(); assertEquals(120f, one.rate)
    }
}
