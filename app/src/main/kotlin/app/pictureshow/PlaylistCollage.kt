/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import app.pictureshow.core.Account
import app.pictureshow.core.CatalogService
import app.pictureshow.core.ImageRef
import app.pictureshow.core.MediaItem
import app.pictureshow.core.music.MusicService

/** The pictures a playlist's or library's card is drawn from (BROWSE-09, CAT-20), read with the app's own services. */
@Composable
internal fun rememberCollage(item: MediaItem, account: Account): List<ImageRef> {
    // A Home hosted without the app's services (a preview, a test) keeps its icons.
    val koin = remember { org.koin.mp.KoinPlatform.getKoinOrNull() }
    val music = remember(koin) { koin?.getOrNull<MusicService>() }
    val catalog = remember(koin) { koin?.getOrNull<CatalogService>() }
    return app.pictureshow.ui.rememberCollage(item, account, catalog, music)
}
