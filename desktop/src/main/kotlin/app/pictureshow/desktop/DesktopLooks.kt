/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.desktop

import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.produceState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toPixelMap
import app.pictureshow.core.ImageRef
import app.pictureshow.core.MediaItem
import app.pictureshow.core.heroBackdrop
import app.pictureshow.core.heroLogo
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** SET-28, for the page being drawn. */
internal val LocalDesktopLook = staticCompositionLocalOf { DesktopLook() }
internal val LocalDesktopLight = staticCompositionLocalOf { false }

/** The film and the music player are dark whatever the theme: the picture is the light in the room. */
private val DESKTOP_DARK_PAGES = setOf(DesktopRoute.Player, DesktopRoute.Cast, DesktopRoute.MusicNow, DesktopRoute.Photo)

@Composable
internal fun desktopIsLight(look: DesktopLook, route: DesktopRoute): Boolean {
    val dark = isSystemInDarkTheme()
    return route !in DESKTOP_DARK_PAGES && when (look.theme) { DesktopThemeChoice.Dark -> false; DesktopThemeChoice.Light -> true; DesktopThemeChoice.System -> !dark }
}

/** Words and marks: white on the dark pages, near black on the light ones. A thin veil of it lifts a surface off the page. */
internal val Ink: Color @Composable @ReadOnlyComposable get() = app.pictureshow.ui.LocalLook.current.text
@Composable @ReadOnlyComposable internal fun veil(alpha: Float): Color = Ink.copy(alpha = alpha)

/** What lies between a picture and the words on it. */
internal val Wash: Color @Composable @ReadOnlyComposable get() = app.pictureshow.ui.LocalLook.current.page
/** The soft edge behind letters over a picture. */
internal val LetterShade: Color @Composable @ReadOnlyComposable get() = if (LocalDesktopLight.current) Color.White else Color.Black
/** The ground a button brings with it over a picture. */
internal val OverArtGround: Color @Composable @ReadOnlyComposable get() = app.pictureshow.ui.LocalLook.current.overPicture
internal val OverArtHovered: Color @Composable @ReadOnlyComposable get() = app.pictureshow.ui.LocalLook.current.raised

@Composable internal fun shownLogo(item: MediaItem): ImageRef? = if (LocalDesktopLook.current.logos) heroLogo(item) else null
@Composable internal fun shownBackdrop(item: MediaItem): ImageRef? = if (LocalDesktopLook.current.backdrops) heroBackdrop(item) else null

/** SET-28: less motion when the viewer asks for it here, or asked the whole computer for it. */
internal val LocalLessMotion = staticCompositionLocalOf { false }
@Composable internal fun desktopLessMotion(look: DesktopLook): Boolean {
    val system by produceState(false) { value = withContext(Dispatchers.IO) { systemLessMotion() } }
    return look.lessMotion || system
}
@Composable internal fun <T> moving(millis: Int): FiniteAnimationSpec<T> = if (LocalLessMotion.current) snap() else tween(millis)

/** What a short command of the system's own says; null when it fails or takes too long. */
internal fun desktopSaid(vararg command: String): String? = ProcessBuilder(*command).start().run {
    if (!waitFor(2, TimeUnit.SECONDS)) { destroyForcibly(); null } else if (exitValue() == 0) inputStream.bufferedReader().use { it.readText().trim() } else null
}

private fun systemLessMotion(): Boolean = runCatching {
    val os = System.getProperty("os.name")
    when {
        os.startsWith("Mac") -> desktopSaid("/usr/bin/defaults", "read", "com.apple.universalaccess", "reduceMotion") == "1"
        // The first byte's second bit is "Animate controls and elements inside windows".
        os.startsWith("Windows") -> desktopSaid("reg", "query", "HKCU\\Control Panel\\Desktop\\WindowMetrics", "/v", "MinAnimate")?.trimEnd()?.endsWith("0") == true
        else -> desktopSaid("gsettings", "get", "org.gnome.desktop.interface", "enable-animations") == "false"
    }
}.getOrDefault(false)

/** How much of a title's lettering is near white, as it is made for dark pictures. On a light page nearly all of it (over [PALE_ALL]) is drawn in ink. */
internal const val PALE_ALL = .8f
internal fun paleLettering(image: ImageBitmap): Float {
    val pixels = image.toPixelMap()
    val step = maxOf(1, maxOf(image.width, image.height) / 96)
    var solid = 0
    var pale = 0
    for (y in 0 until image.height step step) for (x in 0 until image.width step step) {
        val c = pixels[x, y]
        if (c.alpha < .6f) continue
        solid++
        if (minOf(c.red, c.green, c.blue) > .72f) pale++
    }
    return if (solid == 0) 0f else pale.toFloat() / solid
}
