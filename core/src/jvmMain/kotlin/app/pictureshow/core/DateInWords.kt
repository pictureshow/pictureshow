/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.core

import java.time.DateTimeException
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

internal actual fun dateInWords(year: Int, month: Int, day: Int, short: Boolean): String = try {
    val style = if (short) FormatStyle.MEDIUM else FormatStyle.LONG
    DateTimeFormatter.ofLocalizedDate(style).withLocale(Words.locale).format(LocalDate.of(year, month, day))
} catch (_: DateTimeException) {
    // A server can send a day that isn't in the month.
    "$year-${month.toString().padStart(2, '0')}-${day.toString().padStart(2, '0')}"
}
