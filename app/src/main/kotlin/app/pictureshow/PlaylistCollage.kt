/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import android.util.LruCache
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import app.pictureshow.core.Account
import app.pictureshow.core.ClientResult
import app.pictureshow.core.ImageRef
import app.pictureshow.core.MediaItem
import app.pictureshow.core.PLAYLIST_COLLAGE_READ
import app.pictureshow.core.imageRefUrl
import app.pictureshow.core.music.MusicService
import app.pictureshow.core.music.musicPlaylistItemsRequest
import app.pictureshow.core.playlistCollage
import coil3.compose.AsyncImage
import org.koin.compose.getKoin

/** Collage art per account and playlist, so a grid scrolled back into view does not ask the server again. */
private val collageCache = LruCache<String, List<ImageRef>>(64)

/**
 * BROWSE-09: the pictures a playlist's card is drawn from, read once (as this viewer) from its first entries in playlist
 * order. Empty until they arrive (and for a playlist with no art among its entries), so the neutral surface shows.
 */
@Composable
internal fun rememberPlaylistCollage(item: MediaItem, account: Account): List<ImageRef> {
    val key = "${account.key}/${item.id}"
    val koin = getKoin()
    val music = remember(koin) { koin.getOrNull<MusicService>() }
    val refs by produceState(collageCache.get(key) ?: emptyList(), key, music) {
        if (collageCache.get(key) != null || music == null) return@produceState
        val answer = music.music(account, musicPlaylistItemsRequest(item.id, 0, PLAYLIST_COLLAGE_READ))
        val page = (answer as? ClientResult.Success)?.value ?: return@produceState
        val art = playlistCollage(page.items)
        collageCache.put(key, art)
        value = art
    }
    return refs
}

/**
 * Draws [refs] over the playlist's neutral surface: one picture fills the tile, two split it side by side, three put
 * one tall picture beside two stacked, four make a 2x2 grid. Each picture fades in as it loads.
 */
@Composable
internal fun PlaylistCollage(refs: List<ImageRef>, account: Account, pixels: Int, modifier: Modifier = Modifier) {
    @Composable
    fun Tile(ref: ImageRef, width: Int, tileModifier: Modifier) {
        var loaded by remember(ref) { mutableStateOf(false) }
        val shown by androidx.compose.animation.core.animateFloatAsState(
            if (loaded) 1f else 0f,
            androidx.compose.animation.core.tween(200),
            label = "collage"
        )
        AsyncImage(
            model = imageRefUrl(account.server, ref, width),
            contentDescription = null,
            contentScale = ContentScale.Crop,
            alpha = shown,
            modifier = tileModifier,
            onSuccess = { loaded = true }
        )
    }
    val half = (pixels / 2).coerceAtLeast(1)
    Box(modifier.testTag("card:playlist-collage:${refs.size}")) {
        when (refs.size) {
            0 -> Unit
            1 -> Tile(refs[0], pixels, Modifier.fillMaxSize())
            2 -> Row(Modifier.fillMaxSize()) {
                Tile(refs[0], half, Modifier.weight(1f).fillMaxHeight())
                Tile(refs[1], half, Modifier.weight(1f).fillMaxHeight())
            }
            3 -> Row(Modifier.fillMaxSize()) {
                Tile(refs[0], half, Modifier.weight(1f).fillMaxHeight())
                Column(Modifier.weight(1f).fillMaxHeight()) {
                    Tile(refs[1], half, Modifier.weight(1f).fillMaxWidth())
                    Tile(refs[2], half, Modifier.weight(1f).fillMaxWidth())
                }
            }
            else -> Column(Modifier.fillMaxSize()) {
                for (row in 0..1) {
                    Row(Modifier.weight(1f).fillMaxWidth()) {
                        Tile(refs[row * 2], half, Modifier.weight(1f).fillMaxHeight())
                        Tile(refs[row * 2 + 1], half, Modifier.weight(1f).fillMaxHeight())
                    }
                }
            }
        }
    }
}
