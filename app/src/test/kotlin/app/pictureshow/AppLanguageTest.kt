/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import android.app.Application
import android.content.Context
import android.view.View
import androidx.test.core.app.ApplicationProvider
import app.pictureshow.core.Words
import java.util.Locale
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The viewer's pick is kept and wins over the device's language, on both of Android's ways of doing it. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30, 34], application = Application::class)
class AppLanguageTest {
    private val context get() = ApplicationProvider.getApplicationContext<Context>()
    private val before = Locale.getDefault()

    @After fun english() {
        AppLanguage.choose(context, null)
        Words.use(Words.ENGLISH)
        Locale.setDefault(before)
    }

    @Test fun thePickIsKeptAndSpoken() {
        AppLanguage.choose(context, Words.TEST)
        AppLanguage.load(context)
        assertEquals(Words.TEST, AppLanguage.chosen(context))
        assertEquals(Words.TEST, Words.language)
        AppLanguage.choose(context, null)
        AppLanguage.load(context)
        assertNull(AppLanguage.chosen(context))
        assertEquals(Words.ENGLISH, Words.language)
    }

    /** Someone whose TV is in a language we don't speak gets English, never a made-up one. */
    @Config(qualifiers = "ar-rXB")
    @Test
    fun aDeviceNeverGetsATestLanguageByItself() {
        AppLanguage.load(context)
        assertEquals(Words.ENGLISH, Words.language)
    }

    @Config(sdk = [30])
    @Test
    fun belowAndroid13TheLayoutTurnsAroundAndTheTextSizeStays() {
        AppLanguage.choose(context, Words.TEST_RIGHT_TO_LEFT)
        val override = AppLanguage.override(context)!!
        assertEquals(View.LAYOUT_DIRECTION_RTL, override.layoutDirection)
        assertEquals(0f, override.fontScale)
        AppLanguage.choose(context, null)
        assertNull(AppLanguage.override(context))
    }

    @Test fun arrowsTurnAroundWithTheReading() = listOf("back", "chevron-left", "chevron-right").forEach {
        assertTrue(touchActionIcon(it).autoMirror, it)
    }
}
