/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.ui

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily

/** The theme's own colours, for what Material has no name for: amber, badges, shades over a picture. */
val LocalLook = staticCompositionLocalOf { DarkLook }

/** Fraunces, for page names and titles without a logo. Each app loads the file its own way; null is the system face. */
val LocalNameFont = staticCompositionLocalOf<FontFamily?> { null }

/** The three phone and desktop sets of sizes differ only here. */
class LookType(
    val title: TextStyle,
    val pageName: TextStyle,
    val rowHeading: TextStyle,
    val body: TextStyle,
    val button: TextStyle,
    val cardTitle: TextStyle,
    val facts: TextStyle,
    val small: TextStyle
)

val TouchSizes = LookType(
    TouchType.title, TouchType.pageName, TouchType.rowHeading, TouchType.body,
    TouchType.button, TouchType.cardTitle, TouchType.facts, TouchType.small
)

val WideSizes = LookType(
    WideType.title, WideType.pageName, WideType.rowHeading, WideType.body,
    WideType.button, WideType.cardTitle, WideType.facts, WideType.small
)

/** The title of a film or show that has no logo. */
@Composable
@ReadOnlyComposable
fun titleStyle(type: LookType = TouchSizes): TextStyle = type.title.copy(fontFamily = LocalNameFont.current)

@Composable
fun PictureshowTheme(
    light: Boolean = false,
    nameFont: FontFamily? = LocalNameFont.current,
    type: LookType = TouchSizes,
    content: @Composable () -> Unit
) {
    val look = if (light) LightLook else DarkLook
    CompositionLocalProvider(LocalLook provides look, LocalNameFont provides nameFont) {
        MaterialTheme(colorScheme = look.scheme(light), typography = type.material(nameFont), shapes = shapes) {
            CompositionLocalProvider(LocalContentColor provides look.text, content = content)
        }
    }
}

/**
 * Material's names for the look's few colours. The quiet fill is flattened here, because Material puts it over its own surfaces.
 *
 * Material finds the ink for a surface by comparing colours, so a name with an ink of its own can't share the panel's exact
 * colour: every panel would be written on in that ink. An error's box is tinted, and surfaceVariant is one step of blue off.
 */
private fun LookColors.scheme(light: Boolean): ColorScheme {
    val quietFill = quietButton.compositeOver(page)
    val errorBox = error.copy(alpha = 0.12f).compositeOver(panel)
    val variant = panel.copy(blue = panel.blue - 1f / 255f)
    return (if (light) lightColorScheme() else darkColorScheme()).copy(
        primary = main, onPrimary = onMain, primaryContainer = main, onPrimaryContainer = onMain, inversePrimary = onMain,
        secondary = second, onSecondary = page, secondaryContainer = quietFill, onSecondaryContainer = text,
        tertiary = amber, onTertiary = onAmber, tertiaryContainer = amber, onTertiaryContainer = onAmber,
        background = page, onBackground = text, surface = page, onSurface = text,
        surfaceVariant = variant, onSurfaceVariant = second, surfaceTint = page,
        inverseSurface = main, inverseOnSurface = onMain,
        error = error, onError = page, errorContainer = errorBox, onErrorContainer = error,
        outline = quiet, outlineVariant = raised, scrim = shadow,
        surfaceBright = raised, surfaceDim = page,
        surfaceContainerLowest = page, surfaceContainerLow = panel, surfaceContainer = panel,
        surfaceContainerHigh = panel, surfaceContainerHighest = raised
    )
}

/** Six sizes under Material's fifteen names, so nothing that names a Material style can bring a seventh. */
private fun LookType.material(nameFont: FontFamily?): Typography {
    val name = pageName.copy(fontFamily = nameFont)
    val title = title.copy(fontFamily = nameFont)
    return Typography(
        displayLarge = title, displayMedium = title, displaySmall = title,
        headlineLarge = name, headlineMedium = name, headlineSmall = rowHeading,
        titleLarge = rowHeading, titleMedium = button, titleSmall = cardTitle,
        bodyLarge = body, bodyMedium = facts, bodySmall = small,
        labelLarge = button, labelMedium = small, labelSmall = small
    )
}

private val shapes = Shapes(
    extraSmall = RoundedCornerShape(TouchLook.pictureRadius),
    small = RoundedCornerShape(TouchLook.pictureRadius),
    medium = RoundedCornerShape(TouchLook.pictureRadius),
    large = RoundedCornerShape(TouchLook.panelRadius),
    extraLarge = RoundedCornerShape(TouchLook.panelRadius)
)
