/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import app.pictureshow.core.ImageRef
import app.pictureshow.core.MediaItem
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** HOME-29 on Android: the screen-side holder around core's HeroSwitch (focus with a fallback, art reports, ticks). */
class HeroSwitchStateTest {
    private var now = 0L
    private val shown = MediaItem("a", "Film A", "Movie", backdropImageTags = listOf("ba"))
    private val next = MediaItem("b", "Film B", "Movie", backdropImageTags = listOf("bb"), imageTags = mapOf("Logo" to "lb"))
    private val backdrop = ImageRef("b", "Backdrop", "bb")
    private val logo = ImageRef("b", "Logo", "lb")

    @Test fun theFirstFocusShowsAtOnce() {
        val state = HeroSwitchState { now }
        state.focus(next)
        assertEquals("b", state.shown?.id)
    }

    @Test fun aFallbackOnScreenCountsAsShown() {
        val state = HeroSwitchState { now }
        state.focus(next, fallback = shown)
        assertEquals("a", state.shown?.id, "The page's fallback hero stays whole until the new one is ready")
        assertEquals("b", state.switch.pending?.id)
        state.focus(shown, fallback = shown)
        assertEquals("a", state.shown?.id)
        assertNull(state.switch.pending)
    }

    @Test fun artReportsSwitchTheHeroAndRememberWhatLoaded() {
        val state = HeroSwitchState { now }
        state.focus(shown)
        now = 1_000
        state.focus(next)
        now = 1_200
        state.tick()
        state.settled(backdrop, loaded = true)
        assertEquals("a", state.shown?.id)
        state.settled(logo, loaded = false)
        assertEquals("b", state.shown?.id)
        assertTrue(backdrop in state.loaded)
        assertFalse(logo in state.loaded, "A failed logo leaves the name in its place")
    }

    @Test fun theBudgetSwitchesWithoutTheArt() {
        val state = HeroSwitchState { now }
        state.focus(shown)
        now = 1_000
        state.focus(next)
        now = 1_000 + app.pictureshow.core.HERO_ART_BUDGET_MILLIS
        state.tick()
        assertEquals("b", state.shown?.id)
    }
}
