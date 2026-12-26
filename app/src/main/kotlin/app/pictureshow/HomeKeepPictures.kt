/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import android.content.Context
import androidx.compose.foundation.layout.size
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import app.pictureshow.core.Account
import app.pictureshow.core.KeptHome
import app.pictureshow.core.heroArt
import app.pictureshow.core.imageUrl
import coil3.SingletonImageLoader
import coil3.request.ImageRequest
import coil3.size.Size

/** The same addresses the first screen's cards ask for: a card is [wide] or a poster, and this many [pixels] across. */
internal fun keptHomePictures(account: Account, home: KeptHome, tv: Boolean, screenWidthDp: Int, pixels: (Int) -> Int): List<String> {
    val first = home.rows.firstOrNull()?.let { row -> row.items.firstOrNull()?.let { row.heroItems[it.id] ?: it } }
    val hero = if (tv) first?.let(::heroArt).orEmpty().map { heroArtUrl(account, it) } else emptyList()
    val cards = home.rows.take(2).flatMap { row ->
        val across = if (row.wide || row.library) 240 else 144
        row.items.take(screenWidthDp / across + 1).mapNotNull { item ->
            val wide = row.wide || row.library || (tv && item.type == "Episode")
            imageUrl(account.server, item, if (tv) pixels(if (wide) 240 else 144) else 720, wide = wide)
        }
    }
    return (cards + hero).distinct()
}

/**
 * HOME-31: the first screen's pictures are decoded while the app's mark is still up, so the kept Home is drawn with
 * them and not with their placeholders. They come from the picture cache on this device; the cards ask again anyway.
 */
internal fun warmKeptHomePictures(context: Context, account: Account, home: KeptHome) {
    val density = Density(context)
    val loader = SingletonImageLoader.get(context)
    keptHomePictures(account, home, usesTvInterface(context), context.resources.configuration.screenWidthDp) {
        with(density) { it.dp.roundToPx() }
    }.forEach { url ->
        // Already the size it was asked from the server in, and unscaled it fits whatever a card measures.
        loader.enqueue(ImageRequest.Builder(context).data(url).size(Size.ORIGINAL).build())
    }
}
