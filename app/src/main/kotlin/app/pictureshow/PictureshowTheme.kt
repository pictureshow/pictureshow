/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.tv.material3.LocalContentColor
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Shapes
import androidx.tv.material3.Typography
import androidx.tv.material3.darkColorScheme
import app.pictureshow.ui.DarkLook
import app.pictureshow.ui.LocalNameFont
import app.pictureshow.ui.TvLook
import app.pictureshow.ui.TvType

/** Page names, and a title that has no logo. */
internal val Fraunces = FontFamily(Font(R.font.fraunces, FontWeight.Bold))

/**
 * The app's one page colour on TV: the window, the startup frame, browse, Settings and every account page (leg 199). The
 * raised colour is for sheets and panels that sit over a page.
 */
internal val AppBackground = DarkLook.page

/** The title of a film or show that has no logo, on TV. */
internal val TvTitle: TextStyle = TvType.title.copy(fontFamily = Fraunces)

/** A page's own name: a library, a playlist, a person. */
internal val TvPageName: TextStyle = TvType.pageName.copy(fontFamily = Fraunces)

/** Six sizes under Material's fifteen names, so nothing that names a Material style can bring a seventh. */
private val tvTypography = Typography(
    displayLarge = TvTitle, displayMedium = TvTitle, displaySmall = TvTitle,
    headlineLarge = TvPageName, headlineMedium = TvPageName, headlineSmall = TvType.rowHeading,
    titleLarge = TvType.rowHeading, titleMedium = TvType.button, titleSmall = TvType.cardTitle,
    bodyLarge = TvType.body, bodyMedium = TvType.facts, bodySmall = TvType.small,
    labelLarge = TvType.button, labelMedium = TvType.small, labelSmall = TvType.small
)

private val tvColors = with(DarkLook) {
    darkColorScheme(
        primary = main, onPrimary = onMain, primaryContainer = raised, onPrimaryContainer = text, inversePrimary = onMain,
        secondary = second, onSecondary = page, secondaryContainer = raised, onSecondaryContainer = text,
        tertiary = amber, onTertiary = onAmber, tertiaryContainer = amber, onTertiaryContainer = onAmber,
        background = page, onBackground = text, surface = panel, onSurface = text,
        surfaceVariant = raised, onSurfaceVariant = second, surfaceTint = panel,
        inverseSurface = focus, inverseOnSurface = onFocus,
        error = error, onError = page, errorContainer = raised, onErrorContainer = error,
        border = fieldEdge, borderVariant = raised, scrim = Color.Black
    )
}

private val tvShapes = Shapes(
    extraSmall = RoundedCornerShape(TvLook.pictureRadius),
    small = RoundedCornerShape(TvLook.pictureRadius),
    medium = RoundedCornerShape(TvLook.pictureRadius),
    large = RoundedCornerShape(TvLook.panelRadius),
    extraLarge = RoundedCornerShape(TvLook.panelRadius)
)

// The window background is dark (styles.xml) and screens don't sit on a tv-material Surface, so plain Text would take
// LocalContentColor's default, which is black. Buttons and cards still set their own content colors.
@Composable
internal fun PictureshowTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = tvColors, shapes = tvShapes, typography = tvTypography) {
        CompositionLocalProvider(LocalContentColor provides DarkLook.text, LocalNameFont provides Fraunces, content = content)
    }
}
