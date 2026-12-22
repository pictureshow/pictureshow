/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.edit
import app.pictureshow.core.ImageRef
import app.pictureshow.core.MediaItem
import app.pictureshow.core.heroBackdrop
import app.pictureshow.core.heroLogo

/** SET-28: phones and tablets; a TV is always dark. */
internal enum class AppTheme { System, Light, Dark }

/** SET-28: the tab a Movies or Shows library opens on (BROWSE-08). */
internal enum class LibraryOpens { Recommended, All, LastUsed }

/** SET-28: how Pictureshow looks on this device. Every default is how it looked before the setting existed. */
internal class AppearanceSettings(context: Context) {
    private val application = context.applicationContext
    private val stored = application.getSharedPreferences("appearance", Context.MODE_PRIVATE)

    /** Pictures behind a title. */
    var backdrops by mutableStateOf(stored.getBoolean(BACKDROPS, true))
        private set

    /** A title's own lettering; off writes every name out. */
    var logos by mutableStateOf(stored.getBoolean(LOGOS, true))
        private set

    /** The time in the corner of the TV's browse pages. */
    var clock by mutableStateOf(stored.getBoolean(CLOCK, true))
        private set

    /** The tick on what's been watched, and the count of episodes left. */
    var ticks by mutableStateOf(stored.getBoolean(TICKS, true))
        private set

    var theme by mutableStateOf(AppTheme.entries.find { it.name == stored.getString(THEME, null) } ?: AppTheme.Dark)
        private set

    /** Pages and pictures change at once instead of sliding and fading. */
    var lessMotion by mutableStateOf(stored.getBoolean(LESS_MOTION, false))
        private set

    /** A film's or show's own theme on its page. */
    var themeMusic by mutableStateOf(stored.getBoolean(THEME_MUSIC, false))
        private set

    var libraryOpens by mutableStateOf(
        LibraryOpens.entries.find { it.name == stored.getString(LIBRARY_OPENS, null) } ?: LibraryOpens.Recommended
    )
        private set

    fun libraryOpens(value: LibraryOpens) {
        libraryOpens = value
        stored.edit { putString(LIBRARY_OPENS, value.name) }
    }

    /** The tab [library] was last left on, remembered whatever the choice above, so switching to it works at once. */
    fun lastTab(library: String): String? = stored.getString("$LAST_TAB$library", null)

    fun lastTab(library: String, tab: String) = stored.edit { putString("$LAST_TAB$library", tab) }

    fun theme(value: AppTheme) {
        theme = value
        stored.edit { putString(THEME, value.name) }
    }

    fun lessMotion(value: Boolean) {
        lessMotion = value
        keep(LESS_MOTION, value)
    }

    fun themeMusic(value: Boolean) {
        themeMusic = value
        keep(THEME_MUSIC, value)
    }

    fun backdrops(value: Boolean) {
        backdrops = value
        keep(BACKDROPS, value)
    }

    fun logos(value: Boolean) {
        logos = value
        keep(LOGOS, value)
    }

    fun clock(value: Boolean) {
        clock = value
        keep(CLOCK, value)
    }

    fun ticks(value: Boolean) {
        ticks = value
        keep(TICKS, value)
    }

    private fun keep(key: String, value: Boolean) = stored.edit { putBoolean(key, value) }

    companion object {
        private const val BACKDROPS = "backdrops"
        private const val LOGOS = "logos"
        private const val CLOCK = "clock"
        private const val TICKS = "ticks"
        private const val LIBRARY_OPENS = "library_opens"
        private const val LAST_TAB = "tab:"
        private const val THEME = "theme"
        private const val LESS_MOTION = "less_motion"
        private const val THEME_MUSIC = "theme_music"

        @Volatile private var instance: AppearanceSettings? = null
        fun of(context: Context): AppearanceSettings = current(context) ?: synchronized(this) {
            current(context) ?: AppearanceSettings(context).also { instance = it }
        }

        private fun current(context: Context) = instance?.takeIf { it.application === context.applicationContext }
    }
}

@Composable
internal fun appearance(): AppearanceSettings = AppearanceSettings.of(LocalContext.current)

/** The title's logo, unless this device writes names out. */
@Composable
internal fun shownLogo(item: MediaItem): ImageRef? = if (appearance().logos) heroLogo(item) else null

/** The picture behind a title, unless this device shows none. */
@Composable
internal fun shownBackdrop(item: MediaItem): ImageRef? = if (appearance().backdrops) heroBackdrop(item) else null
