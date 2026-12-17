/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import android.app.Application
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import app.pictureshow.core.playback.PictureBand
import app.pictureshow.core.playback.PictureOrientation
import app.pictureshow.core.playback.pictureOrientation
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode

/** TOUCH-10 with PLAY-63: the phone's player turns to the picture, gives the window back, and never touches the system setting. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30], application = Application::class, qualifiers = "w360dp-h780dp-port-xxhdpi")
@LooperMode(LooperMode.Mode.PAUSED)
class TouchPlayerOrientationTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>(effectContext = kotlinx.coroutines.test.StandardTestDispatcher())

    private val band = PictureBand(0.341796875f, 0.658203125f)
    private val upright = 720f / 1280f

    // The rc53 play-through: a 9:16 TikTok played sideways as a narrow strip.
    @Test fun anUprightVideoPlaysUprightWithRotationLocked() {
        val shape = pictureOrientation(upright, null, zoomed = false)
        assertEquals(
            ActivityInfo.SCREEN_ORIENTATION_USER_PORTRAIT,
            touchPlayerOrientationRequest(shape, null, autoRotate = false, heldThatWay = false)
        )
    }

    @Test fun aWideVideoPlaysInLandscape() {
        val shape = pictureOrientation(16f / 9f, null, zoomed = false)
        assertEquals(
            ActivityInfo.SCREEN_ORIENTATION_USER_LANDSCAPE,
            touchPlayerOrientationRequest(shape, null, autoRotate = false, heldThatWay = false)
        )
    }

    @Test fun aTallFrameZoomedToItsWidePictureIsLandscapeAndWholeFrameIsUpright() {
        val zoomed = pictureOrientation(upright, band, zoomed = true)
        assertEquals(PictureOrientation.Landscape, zoomed)
        assertEquals(ActivityInfo.SCREEN_ORIENTATION_USER_LANDSCAPE, touchPlayerOrientationRequest(zoomed, null, false, false))
        val wholeFrame = pictureOrientation(upright, band, zoomed = false)
        assertEquals(ActivityInfo.SCREEN_ORIENTATION_USER_PORTRAIT, touchPlayerOrientationRequest(wholeFrame, null, false, false))
    }

    // An upright video opened from an upright phone must not swing to landscape and back while it loads.
    @Test fun beforeTheShapeIsKnownThePlayerHoldsTheWayThePhoneIsTurned() {
        assertEquals(
            ActivityInfo.SCREEN_ORIENTATION_LOCKED,
            touchPlayerOrientationRequest(pictureOrientation(null, null, false), null, autoRotate = true, heldThatWay = false)
        )
    }

    @Test fun theViewersToggleWinsOverThePicture() {
        assertEquals(
            ActivityInfo.SCREEN_ORIENTATION_USER_LANDSCAPE,
            touchPlayerOrientationRequest(PictureOrientation.Portrait, PictureOrientation.Landscape, false, false)
        )
    }

    // Auto-rotate on: once the phone is held the picture's way, turning it turns the picture. Locked: the picture holds.
    @Test fun autoRotateHandsThePhoneBackOnlyOnceItIsHeldThePicturesWay() {
        val portrait = PictureOrientation.Portrait
        assertEquals(ActivityInfo.SCREEN_ORIENTATION_USER_PORTRAIT, touchPlayerOrientationRequest(portrait, null, true, false))
        assertEquals(ActivityInfo.SCREEN_ORIENTATION_USER, touchPlayerOrientationRequest(portrait, null, true, true))
        assertEquals(
            ActivityInfo.SCREEN_ORIENTATION_USER_PORTRAIT,
            touchPlayerOrientationRequest(PictureOrientation.Portrait, null, false, true)
        )
    }

    @Test fun heldOrientationReadsTheSensorAndIgnoresDiagonalsAndFlat() {
        assertEquals(PictureOrientation.Portrait, heldOrientation(0))
        assertEquals(PictureOrientation.Portrait, heldOrientation(350))
        assertEquals(PictureOrientation.Landscape, heldOrientation(90))
        assertEquals(PictureOrientation.Landscape, heldOrientation(270))
        assertEquals(null, heldOrientation(45))
        assertEquals(null, heldOrientation(-1))
    }

    private class Probe {
        var showing by mutableStateOf(true)
        var picture by mutableStateOf<PictureOrientation?>(null)
        var choice by mutableStateOf<PictureOrientation?>(null)
    }

    private fun player(): Probe {
        val probe = Probe()
        compose.setContent {
            val base = LocalConfiguration.current
            val phone = remember(base) { Configuration(base).apply { smallestScreenWidthDp = 360 } }
            CompositionLocalProvider(LocalConfiguration provides phone) {
                if (probe.showing) {
                    TouchPlayerWindow()
                    TouchPlayerOrientation(probe.picture, probe.choice)
                }
            }
        }
        compose.waitForIdle()
        return probe
    }

    private fun change(block: () -> Unit) {
        compose.runOnIdle(block)
        compose.waitForIdle()
    }

    private fun requested() = compose.activity.requestedOrientation

    @Test fun thePlayerFollowsThePictureAndClosingLeavesNoRequestAndTheSystemSettingAlone() {
        val resolver = compose.activity.contentResolver
        compose.runOnIdle {
            Settings.System.putInt(resolver, Settings.System.ACCELEROMETER_ROTATION, 0)
            Settings.System.putInt(resolver, Settings.System.USER_ROTATION, 0)
        }
        val probe = player()
        assertEquals(ActivityInfo.SCREEN_ORIENTATION_LOCKED, requested())
        change { probe.picture = PictureOrientation.Portrait }
        assertEquals(ActivityInfo.SCREEN_ORIENTATION_USER_PORTRAIT, requested())
        // PLAY-63 finds the wide band and zooms.
        change { probe.picture = PictureOrientation.Landscape }
        assertEquals(ActivityInfo.SCREEN_ORIENTATION_USER_LANDSCAPE, requested())
        change { probe.choice = PictureOrientation.Portrait }
        assertEquals(ActivityInfo.SCREEN_ORIENTATION_USER_PORTRAIT, requested())
        change { probe.showing = false }
        assertEquals(ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED, requested())
        assertEquals(0, Settings.System.getInt(resolver, Settings.System.ACCELEROMETER_ROTATION))
        assertEquals(0, Settings.System.getInt(resolver, Settings.System.USER_ROTATION))
    }
}
