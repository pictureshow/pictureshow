/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.desktop

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.pictureshow.core.Words
import app.pictureshow.core.tr
import java.util.Locale

/** The language Pictureshow speaks on this computer: the viewer's pick, or the first of the computer's that is whole here. */
internal object DesktopLanguage {
    /** The files in spec/words/po with a sentence for everything desktop says. The row in Settings appears with the first one. */
    private val whole = emptyList<String>()

    /** A trial start may ask for any file or a made-up language, whole or not. */
    private val trial = System.getenv("PICTURESHOW_LANGUAGE")?.takeIf { Words.isTest(it) || file(it) != null }

    val offered: List<String> = (listOf(Words.ENGLISH) + whole + listOfNotNull(trial)).distinct()

    /** What [Words] speaks, as a state: whoever reads it is drawn again when it changes. */
    var spoken by mutableStateOf(Words.language)
        private set

    /** [chosen] is null for the computer's own. */
    fun load(chosen: String?) {
        val language = chosen?.let { Words.pick(listOf(it), offered) } ?: trial ?: Words.pick(listOf(Locale.getDefault().toLanguageTag()), offered) ?: Words.ENGLISH
        if (language != Words.language) Words.use(language, if (language == Words.ENGLISH || Words.isTest(language)) null else file(language))
        spoken = Words.language
    }

    /** A language in its own words, so whoever needs it can find it. */
    fun name(language: String): String = when (language) {
        Words.TEST -> tr("Test language")
        Words.TEST_RIGHT_TO_LEFT -> tr("Test language, right to left")
        else -> Locale.forLanguageTag(language).let { own -> own.getDisplayName(own).replaceFirstChar { it.titlecase(own) } }
    }

    private fun file(language: String): String? = runCatching {
        DesktopLanguage::class.java.getResourceAsStream("/words/$language.po")?.use { it.readBytes().decodeToString() }
    }.getOrNull()
}
