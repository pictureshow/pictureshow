/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import app.pictureshow.core.encodeQrCode

/**
 * AUTH-05: scannable QR code on the TV Quick Connect screen opening the server's Quick Connect approval page
 * with the current code prefilled. Pure black modules on a pure white card with a 4-module quiet zone for
 * reliable scanning from across a living room.
 */
@Composable
internal fun QuickConnectQrCard(url: String, modifier: Modifier = Modifier, size: Dp = 216.dp) {
    val matrix = remember(url) { encodeQrCode(url) } ?: return
    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Box(
            Modifier
                .size(size)
                .clip(RoundedCornerShape(14.dp))
                .background(Color.White)
                .padding(10.dp)
                .testTag("quick-connect:qr")
                .semantics { contentDescription = "QR code to open Quick Connect approval on your phone" }
        ) {
            Canvas(Modifier.matchParentSize()) {
                val quiet = 4
                val totalModules = matrix.size + quiet * 2
                val cell = minOf(this.size.width, this.size.height) / totalModules
                val originX = (this.size.width - cell * totalModules) / 2f
                val originY = (this.size.height - cell * totalModules) / 2f
                for (y in 0 until matrix.size) {
                    for (x in 0 until matrix.size) {
                        if (matrix[x, y]) {
                            drawRect(
                                color = Color.Black,
                                topLeft = Offset(originX + (x + quiet) * cell, originY + (y + quiet) * cell),
                                size = Size(cell + 0.5f, cell + 0.5f)
                            )
                        }
                    }
                }
            }
        }
        Text(
            "Scan with your phone",
            style = MaterialTheme.typography.bodyMedium,
            color = Color(0xFFC3C9D6)
        )
    }
}
