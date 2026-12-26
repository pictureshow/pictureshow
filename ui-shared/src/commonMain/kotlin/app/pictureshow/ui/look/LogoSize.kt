/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.ui.look

import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import app.pictureshow.ui.LogoFit
import kotlin.math.sqrt

/**
 * The size a [width] x [height] logo is drawn at: every logo covers the same area, so a tall one and a long one weigh the
 * same, within the largest box; a very long one is raised to the least height as far as the box is wide.
 */
fun LogoFit.sizeOf(width: Float, height: Float): DpSize {
    if (width <= 0f || height <= 0f) return DpSize.Zero
    val ratio = width / height
    var wide = minOf(sqrt(area * ratio), maxWidth.value, maxHeight.value * ratio)
    if (wide / ratio < minHeight.value) wide = minOf(minHeight.value * ratio, maxWidth.value)
    return DpSize(wide.dp, (wide / ratio).dp)
}
