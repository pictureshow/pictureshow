/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import android.app.LocaleManager
import android.app.NotificationManager
import android.content.Context
import android.content.res.Configuration
import android.content.res.Resources
import android.os.Build
import android.os.LocaleList
import androidx.core.content.edit
import androidx.core.os.ConfigurationCompat
import androidx.media3.session.DefaultMediaNotificationProvider
import app.pictureshow.core.Words
import app.pictureshow.core.tr
import java.util.Locale

/** The language Pictureshow speaks on this device: the viewer's pick, or the first of the device's that we have. */
internal object AppLanguage {
    private const val CHOSEN = "language"

    /** Our languages: English, one for each file in spec/words/po, and in a debug build the two made-up ones. */
    fun spoken(context: Context): List<String> {
        val files = context.assets.list("").orEmpty().filter { it.endsWith(".po") }.map { it.removeSuffix(".po") }
        val test = if (BuildConfig.DEBUG) listOf(Words.TEST, Words.TEST_RIGHT_TO_LEFT) else emptyList()
        return listOf(Words.ENGLISH) + files.sorted() + test
    }

    /** What the viewer picked, or null for "same as this device". Android 13 and later keep it, and show it in their own settings. */
    fun chosen(context: Context): String? {
        val tag = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            context.getSystemService(LocaleManager::class.java).applicationLocales.takeIf { !it.isEmpty }?.get(0)?.toLanguageTag()
        } else {
            stored(context).getString(CHOSEN, null)
        }
        return tag?.let { Words.pick(listOf(it), spoken(context)) }
    }

    /** Keeps the pick. The caller recreates the activity below Android 13; later ones do it themselves. */
    fun choose(context: Context, language: String?) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            context.getSystemService(LocaleManager::class.java).applicationLocales =
                language?.let(LocaleList::forLanguageTags) ?: LocaleList.getEmptyLocaleList()
        } else {
            stored(context).edit { if (language == null) remove(CHOSEN) else putString(CHOSEN, language) }
        }
    }

    /** Reads the words for the language in force. Called before anything is drawn, and again when the language changes. */
    fun load(context: Context) {
        val chosen = chosen(context)
        val language = chosen ?: Words.pick(deviceLanguages(), spoken(context).filterNot(Words::isTest)) ?: Words.ENGLISH
        // Dates and numbers follow the pick too; from Android 13 the system sets this itself.
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            Locale.setDefault(chosen?.let(Locale::forLanguageTag) ?: deviceLocales().first())
        }
        if (language == Words.language) return
        val file = if (language == Words.ENGLISH || Words.isTest(language)) {
            null
        } else {
            context.assets.open("$language.po").bufferedReader().use { it.readText() }
        }
        Words.use(language, file)
    }

    /** What the activity adds to its configuration so its layout and Android's own words follow the pick; null for nothing. */
    fun override(context: Context): Configuration? {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) return null
        val language = chosen(context) ?: return null
        return Configuration().apply {
            // Zero is "not set here": the default, 1, would undo the viewer's larger text.
            fontScale = 0f
            setLocale(Locale.forLanguageTag(language))
        }
    }

    /** For a service, whose notification the libraries write in the language of its context. */
    fun context(base: Context): Context = override(base)?.let(base::createConfigurationContext) ?: base

    /** Android keeps a channel's name from the day it was made, and shows it in its own settings. */
    @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
    fun nameChannels(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        for ((id, name) in listOf(
            OFFLINE_CHANNEL to tr("Downloads"),
            DefaultMediaNotificationProvider.DEFAULT_CHANNEL_ID to tr("Now playing")
        )) {
            val channel = manager.getNotificationChannel(id)?.takeIf { it.name.toString() != name } ?: continue
            channel.name = name
            manager.createNotificationChannel(channel)
        }
    }

    /** A language in its own words, so whoever needs it can find it. */
    fun name(language: String): String = when (language) {
        Words.TEST -> tr("Test language")
        Words.TEST_RIGHT_TO_LEFT -> tr("Test language, right to left")
        else -> Locale.forLanguageTag(language).let { own -> own.getDisplayName(own).replaceFirstChar { it.titlecase(own) } }
    }

    private fun stored(context: Context) = context.getSharedPreferences("appearance", Context.MODE_PRIVATE)

    private fun deviceLocales(): List<Locale> = ConfigurationCompat.getLocales(Resources.getSystem().configuration)
        .let { list -> List(list.size()) { list[it] ?: Locale.ENGLISH } }.ifEmpty { listOf(Locale.ENGLISH) }

    private fun deviceLanguages() = deviceLocales().map(Locale::toLanguageTag)
}
