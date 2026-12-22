/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.desktop

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.dp
import app.pictureshow.core.SettingsGroup

/** One line drawing per settings group, all on the same 24 grid with the same 2-unit stroke. */
internal fun settingsIcon(group: SettingsGroup): ImageVector = drawn.getOrPut(group) {
    ImageVector.Builder("settings-${group.name}", 24.dp, 24.dp, 24f, 24f).addPath(
        addPathNodes(
            when (group) {
                SettingsGroup.Account -> "M16 8a4 4 0 1 1-8 0a4 4 0 1 1 8 0M4 21c0-4 3.5-6 8-6s8 2 8 6"
                SettingsGroup.Home -> "M3 11l9-8l9 8M6 9v11h12V9"
                SettingsGroup.Appearance -> "M12 3a9 9 0 1 0 0 18a9 9 0 1 0 0-18M12 3v18M12 8h7M12 13h8.5M12 18h5"
                SettingsGroup.Playback -> "M7 4l12 8l-12 8z"
                SettingsGroup.Subtitles -> "M3 5h18v14H3zM7 11h4M14 11h3M7 15h7M17 15h0"
                SettingsGroup.Sound -> "M4 9v6h4l5 4V5L8 9zM16.5 9a4 4 0 0 1 0 6M19 6.5a8 8 0 0 1 0 11"
                SettingsGroup.Downloads -> "M12 3v12M7 10.5l5 5l5-5M4 20h16"
                SettingsGroup.Devices -> "M3 5h18v11H3zM8 20h8M12 16v4"
                SettingsGroup.Help -> "M12 3a9 9 0 1 0 0 18a9 9 0 1 0 0-18M9.5 9.5a2.5 2.5 0 1 1 3.6 2.3c-.8.4-1.1.9-1.1 1.7M12 17h0"
            }
        ),
        stroke = SolidColor(Color.White),
        strokeLineWidth = 2f,
        strokeLineCap = StrokeCap.Round,
        strokeLineJoin = StrokeJoin.Round
    ).build()
}

private val drawn = mutableMapOf<SettingsGroup, ImageVector>()
