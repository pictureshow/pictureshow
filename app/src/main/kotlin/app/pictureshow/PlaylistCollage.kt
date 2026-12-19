/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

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
import app.pictureshow.core.CatalogService
import app.pictureshow.core.ClientResult
import app.pictureshow.core.ImageRef
import app.pictureshow.core.MediaItem
import app.pictureshow.core.imageRefUrl
import app.pictureshow.core.libraryArt
import app.pictureshow.core.libraryArtQuery
import app.pictureshow.core.music.MusicService
import app.pictureshow.core.playlistCollage
import app.pictureshow.core.playlistCollageRequest
import app.pictureshow.core.playlistNeedsCollage
import coil3.compose.AsyncImage
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

/**
 * Collage art per account and playlist or library, so a grid scrolled back into view does not ask the server again. A playlist edit
 * forgets that playlist and sign-out forgets the account (review-f1 #6).
 */
internal object PlaylistCollageCache {
    // Plain Kotlin rather than android.util.LruCache: sign-out clears it, and plain JVM tests of sign-out can't load the
    // Android stub (it threw before the token was revoked).
    private val art = object : LinkedHashMap<String, List<ImageRef>>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, List<ImageRef>>?) = size > 64
    }

    private fun key(account: String, playlist: String) = "$account/$playlist"

    fun get(account: String, playlist: String): List<ImageRef>? = synchronized(art) { art[key(account, playlist)] }

    fun put(account: String, playlist: String, refs: List<ImageRef>) {
        synchronized(art) { art[key(account, playlist)] = refs }
    }

    fun forget(account: String, playlist: String) {
        synchronized(art) { art.remove(key(account, playlist)) }
    }

    fun forgetAccount(account: String) {
        synchronized(art) { art.keys.removeAll { it.startsWith("$account/") } }
    }
}

/** A grid of playlists asks for at most this many collages at once, so a fast scroll can't stack up reads. */
private val collageReads = Semaphore(4)

/** Whether [item]'s card is drawn from pictures of what it holds: a playlist (BROWSE-09) or a library (CAT-20). */
internal fun hasCollage(item: MediaItem): Boolean = playlistNeedsCollage(item) || libraryArtQuery(item) != null

/**
 * The pictures such a card is drawn from, read once as this viewer: a playlist's first entries in its own order, a library's
 * newest titles. Empty until they arrive, and when nothing inside has art, so the neutral surface shows.
 */
@Composable
internal fun rememberCollage(item: MediaItem, account: Account): List<ImageRef> {
    // A Home hosted without the app's services (a preview, a test) keeps its icons.
    val koin = remember { org.koin.mp.KoinPlatform.getKoinOrNull() }
    val music = remember(koin) { koin?.getOrNull<MusicService>() }
    val catalog = remember(koin) { koin?.getOrNull<CatalogService>() }
    val refs by produceState(PlaylistCollageCache.get(account.key, item.id) ?: emptyList(), account.key, item.id, music, catalog) {
        if (PlaylistCollageCache.get(account.key, item.id) != null) return@produceState
        val query = libraryArtQuery(item)
        val art = collageReads.withPermit {
            if (query != null) {
                (catalog?.items(account, query) as? ClientResult.Success)?.value?.let { libraryArt(it.items) }
            } else {
                (music?.music(account, playlistCollageRequest(item.id)) as? ClientResult.Success)?.value?.let { playlistCollage(it.items) }
            }
        } ?: return@produceState
        PlaylistCollageCache.put(account.key, item.id, art)
        value = art
    }
    return refs
}

/**
 * Draws [refs] over the card's neutral surface: one picture fills the tile, two split it side by side, three put
 * one tall picture beside two stacked, four make a 2x2 grid. Each picture fades in as it loads.
 */
@Composable
internal fun PlaylistCollage(refs: List<ImageRef>, account: Account, pixels: Int, modifier: Modifier = Modifier) {
    @Composable
    fun Tile(ref: ImageRef, width: Int, tileModifier: Modifier) {
        // [width] is the tile's longer side: a crop-filled tile needs that many pixels across whichever way it runs.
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
                Tile(refs[0], pixels, Modifier.weight(1f).fillMaxHeight())
                Tile(refs[1], pixels, Modifier.weight(1f).fillMaxHeight())
            }
            3 -> Row(Modifier.fillMaxSize()) {
                // The tall tile is half the card wide and the card's full height (review-f1 #7).
                Tile(refs[0], pixels, Modifier.weight(1f).fillMaxHeight())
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
