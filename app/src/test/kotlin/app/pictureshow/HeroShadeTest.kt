/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import app.pictureshow.ui.Shade
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30], application = android.app.Application::class)
class HeroShadeTest {
    private val black = 0xFF000000.toInt()
    private val white = 0xFFFFFFFF.toInt()

    // A title card with the film's name painted on black: its white letters stood in the middle of the description.
    @Test fun whiteLettersInADarkPictureAreShadedAsAWhitePictureIs() {
        val letters = IntArray(1000) { if (it < 30) white else black }
        assertEquals(neededShade(IntArray(1000) { white }), neededShade(letters), .011f)
        assertEquals(Shade.leftMinimum, neededShade(IntArray(1000) { black }))
    }

    @Test fun theWordsAreLookedForWhereThePictureWasCut() {
        val box = floatArrayOf(.05f, .4f, .5f, .8f)
        assertContentEquals(box, boxInPicture(box, 16f / 9f, 16f / 9f))
        // A 4:3 screen shows the middle three quarters of a wide picture.
        val cut = boxInPicture(box, 16f / 9f, 4f / 3f)
        assertEquals(.1625f, cut[0], .001f)
        assertEquals(.5f, cut[2], .001f)
        // A square picture on a wide screen loses more of its foot than of its head.
        assertTrue(boxInPicture(floatArrayOf(0f, 0f, 1f, 1f), 1f, 16f / 9f)[1] < .1f)
    }
}
