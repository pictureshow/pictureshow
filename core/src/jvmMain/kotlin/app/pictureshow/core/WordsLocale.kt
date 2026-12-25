/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.core

import java.math.RoundingMode
import java.text.NumberFormat
import java.util.Locale

/** For dates, numbers and language names: the device's region where it speaks the app's language, else the app's language alone. */
val Words.locale: Locale
    get() {
        val spoken = Locale.forLanguageTag(if (isTest) Words.ENGLISH else language)
        return Locale.getDefault().takeIf { it.language == spoken.language } ?: spoken
    }

actual fun counted(number: Long): String = NumberFormat.getIntegerInstance(Words.locale).format(number)

actual fun decimal(number: Double, places: Int, fixed: Boolean): String = NumberFormat.getNumberInstance(Words.locale).run {
    maximumFractionDigits = places
    minimumFractionDigits = if (fixed) places else 0
    roundingMode = RoundingMode.HALF_UP
    format(number)
}
