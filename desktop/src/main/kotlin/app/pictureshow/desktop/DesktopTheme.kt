/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.desktop

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.platform.Font
import app.pictureshow.ui.PictureshowTheme

/** The letters Android and the web app use, so the three read alike on every system (third_party/roboto/OFL.txt). */
private val Roboto: FontFamily by lazy {
    fun face(name: String, weight: FontWeight) = Font(
        "Roboto-$name",
        requireNotNull(DesktopInputMode::class.java.getResourceAsStream("/fonts/roboto-$name.ttf")) { "Roboto is missing" }.use { it.readBytes() },
        weight
    )
    FontFamily(face("regular", FontWeight.Normal), face("medium", FontWeight.Medium), face("bold", FontWeight.Bold))
}

private val typography: Typography by lazy {
    fun TextStyle.ours() = copy(fontFamily = Roboto)
    Typography().run {
        copy(
            displayLarge = displayLarge.ours(), displayMedium = displayMedium.ours(), displaySmall = displaySmall.ours(),
            headlineLarge = headlineLarge.ours(), headlineMedium = headlineMedium.ours(), headlineSmall = headlineSmall.ours(),
            titleLarge = titleLarge.ours(), titleMedium = titleMedium.ours(), titleSmall = titleSmall.ours(),
            bodyLarge = bodyLarge.ours(), bodyMedium = bodyMedium.ours(), bodySmall = bodySmall.ours(),
            labelLarge = labelLarge.ours(), labelMedium = labelMedium.ours(), labelSmall = labelSmall.ours()
        )
    }
}

/** SET-28. Without a look, as in the film's own window, it is the dark one. */
@Composable
internal fun DesktopTheme(look: DesktopLook = DesktopLook(), route: DesktopRoute = DesktopRoute.Player, content: @Composable () -> Unit) {
    val light = desktopIsLight(look, route)
    PictureshowTheme(light) {
        MaterialTheme(typography = typography) {
            CompositionLocalProvider(LocalDesktopLook provides look, LocalDesktopLight provides light, LocalLessMotion provides desktopLessMotion(look), content = content)
        }
    }
}

/** The focus ring is for people on the keyboard: a click puts it away, the next key brings it back. */
internal object DesktopInputMode {
    var keyboard by mutableStateOf(true)
}
