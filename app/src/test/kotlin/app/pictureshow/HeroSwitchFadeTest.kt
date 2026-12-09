/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import app.pictureshow.core.Account
import app.pictureshow.core.ImageRef
import app.pictureshow.core.MediaItem
import app.pictureshow.core.Server
import app.pictureshow.core.User
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * HOME-29: every switch of a hero fades its title and picture up together, a switch that lands mid-fade starts a fresh
 * fade, and a logo that fails stops counting as loaded.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30], application = Application::class)
class HeroSwitchFadeTest {
    @get:Rule(order = -2)
    val timeLimit = PerTestTimeLimit(120)

    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private var now = 0L
    private val account = Account(Server("s", "Test", "https://example.test", "12"), User("u", "Viewer"), "fake")
    private val a = MediaItem("a", "Film A", "Movie")
    private val b = MediaItem("b", "Film B", "Movie")
    private val c = MediaItem("c", "Film C", "Movie")
    private val d = MediaItem("d", "Film D", "Movie")

    private class FakeImage : coil3.Image {
        override val size = 1L
        override val width = 1
        override val height = 1
        override val shareable = true
        override fun draw(canvas: android.graphics.Canvas) = Unit
    }

    /** Focus rests on [item] long enough to switch; these items have no art, so nothing else is waited for. */
    private fun HeroSwitchState.switchTo(item: MediaItem) {
        now += 1_000
        focus(item)
        now += 200
        tick()
        // What the next frame does on a device: publish the change to the effects that watch it.
        Snapshot.sendApplyNotifications()
    }

    @Test fun aSwitchMidFadeStartsAFreshFadeOverTheMoreVisiblePicture() {
        val state = HeroSwitchState { now }
        state.focus(a)
        state.switchTo(b)
        state.advanceFade(.3f)
        state.switchTo(c)
        assertEquals(0f, state.fade, "The new hero starts from nothing")
        assertEquals("a", state.outgoing?.id, "A at 70% was the more visible picture, so it stays underneath")
        state.advanceFade(.7f)
        state.switchTo(d)
        assertEquals(0f, state.fade)
        assertEquals("c", state.outgoing?.id, "C at 70% was the more visible picture, so it stays underneath")
    }

    @Test fun aLogoThatFailsNoLongerCountsAsLoaded() {
        val item = MediaItem("e", "Film E", "Movie", imageTags = mapOf("Logo" to "le"))
        val logo = ImageRef("e", "Logo", "le")
        val state = HeroSwitchState { now }
        state.focus(a)
        now += 1_000
        state.focus(item)
        state.settled(logo, loaded = true, image = FakeImage())
        assertTrue(logo in state.loaded)
        state.settled(logo, loaded = false)
        assertFalse(logo in state.loaded, "A logo that failed now must not keep the name hidden")
        assertNull(state.image(logo))
    }

    @Test fun artTheShownHeroAlreadyHoldsSettlesTheNextHeroWithoutAFetch() {
        // Two episodes of one series: the same series logo, decoded and on screen for the first.
        val one = MediaItem("e1", "Episode 1", "Episode", parentLogoItemId = "series", parentLogoImageTag = "sl")
        val two = MediaItem("e2", "Episode 2", "Episode", parentLogoItemId = "series", parentLogoImageTag = "sl")
        val logo = ImageRef("series", "Logo", "sl")
        val image = FakeImage()
        val state = HeroSwitchState { now }
        state.focus(one)
        state.settled(logo, loaded = true, image = image)
        assertEquals(image, state.image(logo))
        now += 1_000
        state.focus(two)
        now += 200
        assertTrue(state.settleHeld(logo), "Held art needs no second fetch, which could fail and drop it from the screen")
        assertEquals("e2", state.switch.shown?.id, "Its art in hand, the next episode switches once focus rests")
        assertEquals(image, state.image(logo))
    }

    @Test fun everySwitchFadesToTheEndAndANewSwitchRestartsTheFade() {
        val state = HeroSwitchState { now }
        compose.mainClock.autoAdvance = false
        compose.setContent { HeroSwitchEffects(state, account) }
        compose.runOnIdle { state.focus(a) }
        for (next in listOf(b, c)) {
            compose.runOnIdle { state.switchTo(next) }
            compose.mainClock.advanceTimeBy(HERO_SWITCH_FADE_MILLIS + 100L)
            compose.runOnIdle {
                assertEquals(1f, state.fade, "The switch to ${next.id} fades all the way up")
                assertNull(state.outgoing)
            }
        }
        compose.runOnIdle { state.switchTo(d) }
        compose.mainClock.advanceTimeBy(HERO_SWITCH_FADE_MILLIS / 2L)
        compose.runOnIdle {
            assertTrue(state.fade > 0f && state.fade < 1f, "Halfway through: ${state.fade}")
            state.switchTo(a)
            assertEquals(0f, state.fade)
        }
        compose.mainClock.advanceTimeBy(HERO_SWITCH_FADE_MILLIS / 2L + 32L)
        compose.runOnIdle {
            assertTrue(state.fade < 1f, "The new switch runs its own whole fade, not the rest of the old one: ${state.fade}")
        }
        compose.mainClock.advanceTimeBy(HERO_SWITCH_FADE_MILLIS.toLong())
        compose.runOnIdle {
            assertEquals(1f, state.fade)
            assertNull(state.outgoing)
        }
    }
}
