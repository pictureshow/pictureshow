/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color
import androidx.tv.material3.LocalContentColor
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.darkColorScheme

/**
 * The app's one page colour on TV: the window, the startup frame, browse, Settings and every account page (leg 199). A
 * second, raised navy is for sheets and panels that sit over a page. Before this, Settings and sheets used Material's
 * neutral grey (#1C1B1F) beside the navy pages, so moving between them flashed a colour change.
 */
internal val AppBackground = Color(0xFF10131C)
internal val AppRaised = Color(0xFF1A1F2C)

/** The accent the rail, focus marks and Settings group headers share. */
internal val AppAccent = Color(0xFFB8C4FF)

// The window background is dark (styles.xml) and screens don't sit on a tv-material Surface, so plain Text would take
// LocalContentColor's default, which is black. Buttons and cards still set their own content colors.
@Composable
internal fun PictureshowTheme(content: @Composable () -> Unit) {
    // The default #938F99 border is 2.95:1 against the #49454F card surface.
    val colors = darkColorScheme(background = AppBackground, surface = AppRaised, border = Color(0xFF9A95A1))
    MaterialTheme(colorScheme = colors) {
        CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.onSurface, content = content)
    }
}
