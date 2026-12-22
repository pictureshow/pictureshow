/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.*
import app.pictureshow.core.*

/** Values from spec/design/tokens.json touch palette. Native text scaling remains active. */
@Composable
fun PictureshowTheme(light: Boolean = false, content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = if (light) lightColors else darkColorScheme(
        primary = Color(0xFFD0BCFF), secondary = Color(0xFFCCC2DC),
        background = Color(0xFF10131C), surface = Color(0xFF10131C),
        surfaceContainer = Color(0xFF202330),
        surfaceContainerHigh = Color(0xFF262A38), surfaceContainerHighest = Color(0xFF30344A)
    )) {
        CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.onSurface, content = content)
    }
}

/** SET-28: the same violet on paper. Text on these holds 4.5:1. */
private val lightColors = lightColorScheme(
    primary = Color(0xFF5B45A0), secondary = Color(0xFF5D5872),
    background = Color(0xFFF7F6FB), surface = Color(0xFFF7F6FB),
    surfaceVariant = Color(0xFFE5E2EE),
    surfaceContainerLowest = Color(0xFFFFFFFF), surfaceContainerLow = Color(0xFFF1EFF7),
    surfaceContainer = Color(0xFFECEAF3),
    surfaceContainerHigh = Color(0xFFE6E3EE), surfaceContainerHighest = Color(0xFFDFDCE9)
)
