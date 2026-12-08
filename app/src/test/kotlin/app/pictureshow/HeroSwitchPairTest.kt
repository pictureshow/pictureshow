/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import app.pictureshow.core.ImageRef
import app.pictureshow.core.MediaItem
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertSame

/**
 * HOME-29 on Android, round 2: the title and the picture of a switched hero change from one value. The holder keeps the
 * decoded art the switch waited for (so the screen draws it in the same frame as the new text) and one fade value that
 * both the title block and the backdrop read.
 */
class HeroSwitchPairTest {
    private var now = 0L
    private val a = MediaItem("a", "Film A", "Movie", backdropImageTags = listOf("ba"))
    private val b = MediaItem("b", "Film B", "Movie", backdropImageTags = listOf("bb"))
    private val c = MediaItem("c", "Film C", "Movie", backdropImageTags = listOf("bc"))
    private val backdropA = ImageRef("a", "Backdrop", "ba")
    private val backdropB = ImageRef("b", "Backdrop", "bb")
    private val backdropC = ImageRef("c", "Backdrop", "bc")

    private class FakeImage : coil3.Image {
        override val size = 1L
        override val width = 1
        override val height = 1
        override val shareable = true
        override fun draw(canvas: android.graphics.Canvas) = Unit
    }

    private fun switchTo(state: HeroSwitchState, item: MediaItem, ref: ImageRef, image: coil3.Image?) {
        now += 1_000
        state.focus(item)
        now += 200
        state.tick()
        state.settled(ref, loaded = image != null, image = image)
    }

    @Test fun theFirstHeroShowsWholeWithNoFade() {
        val state = HeroSwitchState { now }
        state.focus(a)
        assertEquals(1f, state.fade)
        assertNull(state.outgoing)
    }

    @Test fun aSwitchStartsTheFadeInTheSameStateChangeAndKeepsItsArt() {
        val state = HeroSwitchState { now }
        state.focus(a)
        val art = FakeImage()
        switchTo(state, b, backdropB, art)
        assertEquals("b", state.shown?.id)
        assertEquals(0f, state.fade, "The new title and picture start from the same value in the frame they first show")
        assertEquals("a", state.outgoing?.id, "The outgoing hero is what fades out")
        assertSame(art, state.image(backdropB), "The art the switch waited for is drawn directly, not loaded again")
    }

    @Test fun theFadeEndsWithNoOutgoingHero() {
        val state = HeroSwitchState { now }
        state.focus(a)
        switchTo(state, b, backdropB, FakeImage())
        state.advanceFade(.5f)
        assertEquals(.5f, state.fade)
        assertEquals("a", state.outgoing?.id)
        state.advanceFade(1f)
        assertEquals(1f, state.fade)
        assertNull(state.outgoing)
    }

    @Test fun onlyTheShownOutgoingAndPendingHeroesKeepTheirArt() {
        val state = HeroSwitchState { now }
        state.focus(a)
        switchTo(state, b, backdropB, FakeImage())
        state.advanceFade(1f)
        switchTo(state, c, backdropC, FakeImage())
        assertEquals(true, state.image(backdropB) != null, "The outgoing picture is still drawn while it fades out")
        state.advanceFade(1f)
        assertNull(state.image(backdropB), "Art of a hero that is neither shown, outgoing nor pending is let go")
        assertEquals(true, state.image(backdropC) != null)
        assertNull(state.image(backdropA))
    }

    @Test fun artOfAHeroFocusLeftBeforeItShowedIsLetGo() {
        val state = HeroSwitchState { now }
        state.focus(a)
        now += 1_000
        state.focus(b)
        state.settled(backdropB, loaded = true, image = FakeImage())
        now += 50
        state.focus(c)
        assertNull(state.image(backdropB), "Focus left B before it showed; its art is not kept")
    }

    @Test fun aFailedArtHoldsNoImage() {
        val state = HeroSwitchState { now }
        state.focus(a)
        switchTo(state, b, backdropB, null)
        assertNull(state.image(backdropB))
    }
}
