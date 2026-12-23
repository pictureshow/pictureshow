/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.painter.Painter
import coil3.SingletonImageLoader
import coil3.compose.LocalPlatformContext
import coil3.compose.asPainter
import coil3.memory.MemoryCache

/** The picture at [url] if it is already decoded, so it can be drawn in the very first frame; AsyncImage needs a few. */
@Composable
fun rememberPictureInMemory(url: String?): Painter? {
    val context = LocalPlatformContext.current
    return remember(url) {
        url?.let { SingletonImageLoader.get(context).memoryCache?.get(MemoryCache.Key(it))?.image?.asPainter(context) }
    }
}
