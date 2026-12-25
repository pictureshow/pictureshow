/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import android.graphics.Bitmap
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.core.graphics.scale
import app.pictureshow.core.Account
import app.pictureshow.core.BlurHash
import app.pictureshow.core.ClientResult
import app.pictureshow.core.ImageRef
import app.pictureshow.core.MediaItem
import app.pictureshow.core.blurHashFor
import app.pictureshow.core.cardImage
import app.pictureshow.core.imageRefUrl
import app.pictureshow.core.imageUrl
import app.pictureshow.core.music.MusicService
import app.pictureshow.core.music.artistPhoto
import app.pictureshow.core.music.musicItemsByIdsRequest
import app.pictureshow.core.music.musicPhotoArtists
import app.pictureshow.ui.DarkLook
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.request.allowHardware
import coil3.request.transformations
import coil3.size.Size
import coil3.transform.Transformation

/*
 * MUS-12: the picture behind an album, an artist or the playing song. It is the artist's wide photo, and without one
 * the album cover, blurred. TV and phone both come here, so a song has one picture everywhere.
 */

/** What a screen knows before asking: who to look for, and the cover to fall back on. */
internal data class MusicPhotoSource(
    /** Artists to try, in order ([musicPhotoArtists]). */
    val artists: List<String>,
    /** The song or album itself, asked for its artists when a saved row doesn't carry them. */
    val item: String? = null,
    val cover: String? = null,
    /** The cover's BlurHash, when the read carried one: the color held until a picture arrives. */
    val coverHash: String? = null
)

internal fun MusicTrack.photoSource() = MusicPhotoSource(musicPhotoArtists(albumArtistId, artistId), id, artUrl)

/** For an artist, an album or a song as read from the server. */
internal fun Account.photoSource(item: MediaItem) = MusicPhotoSource(
    musicPhotoArtists(item),
    item.id,
    imageUrl(server, item, MUSIC_COVER_PIXELS),
    cardImage(item, wide = false)?.let { blurHashFor(item, it) }
)

/** Covers are asked for at one size, so the list, the player and the blurred picture share a cache entry. */
internal const val MUSIC_COVER_PIXELS = 512

internal sealed interface MusicPhoto {
    val hash: String?

    /** The artist is being read: hold a color, and don't show a blurred cover that a photo would replace at once. */
    data class Looking(override val hash: String?) : MusicPhoto

    data class Artist(val ref: ImageRef, override val hash: String?) : MusicPhoto

    /** No photo, or no way to ask: the cover, blurred. [url] is null when the album has no cover either. */
    data class Cover(val url: String?, override val hash: String?) : MusicPhoto
}

/**
 * Finds the photo. The artist is read as this viewer, so one they can't open gives no photo (ACCESS-01: an image URL
 * alone doesn't check that). Answers are kept for the life of the app; a failed read is not an answer.
 */
internal class MusicPhotoFinder(private val music: MusicService) {
    private data class Answer(val photo: MusicPhoto.Artist?)

    private val artists = android.util.LruCache<String, Answer>(512)
    private val owners = android.util.LruCache<String, List<String>>(512)

    private fun key(account: Account, id: String) = "${account.key}|$id"

    /** What is already known, so a page whose artist was read before opens with its photo in its first frame. */
    fun known(account: Account, source: MusicPhotoSource): MusicPhoto {
        val ids = source.artists.ifEmpty { source.item?.let { owners[key(account, it)] } ?: return MusicPhoto.Looking(source.coverHash) }
        for (id in ids) {
            val answer = artists[key(account, id)] ?: return MusicPhoto.Looking(source.coverHash)
            answer.photo?.let { return it }
        }
        return MusicPhoto.Cover(source.cover, source.coverHash)
    }

    suspend fun find(account: Account, source: MusicPhotoSource): MusicPhoto {
        val none = MusicPhoto.Cover(source.cover, source.coverHash)
        val ids = source.artists.ifEmpty {
            val item = source.item ?: return none
            owners[key(account, item)] ?: run {
                val read = read(account, listOf(item)) ?: return none
                read.firstOrNull()?.let(::musicPhotoArtists).orEmpty().also { owners.put(key(account, item), it) }
            }
        }
        val missing = ids.filter { artists[key(account, it)] == null }
        if (missing.isNotEmpty()) {
            val read = read(account, missing)?.associateBy(MediaItem::id) ?: return none
            missing.forEach { id ->
                val photo = read[id]?.let { artist -> artistPhoto(artist)?.let { MusicPhoto.Artist(it, blurHashFor(artist, it)) } }
                artists.put(key(account, id), Answer(photo))
            }
        }
        return ids.firstNotNullOfOrNull { artists[key(account, it)]?.photo } ?: none
    }

    private suspend fun read(account: Account, ids: List<String>): List<MediaItem>? =
        (music.music(account, musicItemsByIdsRequest(ids)) as? ClientResult.Success)?.value?.items
}

/** The photo for [source], starting from what is already known. Where the app's services aren't running, the cover. */
@Composable
internal fun rememberMusicPhoto(account: Account?, source: MusicPhotoSource?): MusicPhoto {
    val finder = remember { org.koin.mp.KoinPlatform.getKoinOrNull()?.getOrNull<MusicPhotoFinder>() }
    if (account == null || source == null) return MusicPhoto.Cover(null, null)
    if (finder == null) return MusicPhoto.Cover(source.cover, source.coverHash)
    // Keyed on who and what: a song of the same artist keeps the picture that is already up.
    return key(account.key, source) {
        val photo by produceState(finder.known(account, source)) {
            if (value is MusicPhoto.Looking) value = finder.find(account, source)
        }
        photo
    }
}

private const val PHOTO_FADE_MILLIS = 420
private const val AT_ONCE_MILLIS = 80L

/** How dark the held color is: near the page's own ground, so a photo arriving brightens the screen instead of replacing one. */
private const val HELD_LIGHT = 0.34f

/**
 * Draws [photo] to fill its box: a held color, then the picture fading in over it, then the next song's over that.
 * The last picture stays whole until its successor has loaded, so a change never dips to black. The fade is paint
 * alpha, not a layer (see [HeroBackdrop]). Decorative: the words beside it carry the meaning. Put scrims on top.
 */
@Composable
internal fun MusicPhotoImage(
    photo: MusicPhoto,
    account: Account?,
    modifier: Modifier = Modifier,
    /** A backdrop's faces sit in its upper half; a phone's tall crop keeps them. */
    alignment: Alignment = Alignment.TopCenter,
    /** Widest the photo is asked for, in pixels. */
    pixels: Int = 1920,
    /** Shown blurred when the photo itself can't be read, as with no server. */
    cover: String? = null,
    fadeMillis: Int = PHOTO_FADE_MILLIS,
    /** Told whether the cover stands in for a photo, there being none or none that can be read. */
    onCover: (Boolean) -> Unit = {}
) {
    val layers = remember { mutableStateListOf<MusicPhoto>() }
    val failed = remember { mutableStateMapOf<ImageRef, Unit>() }
    val wanted = if (photo is MusicPhoto.Artist && photo.ref in failed) MusicPhoto.Cover(cover, photo.hash) else photo
    if (wanted !is MusicPhoto.Looking && layers.lastOrNull() != wanted) {
        layers.remove(wanted)
        layers.add(wanted)
        // A quick run of skips holds the one on screen and the newest, never a pile of full-screen pictures.
        while (layers.size > 2) layers.removeAt(1)
    }
    val stands by rememberUpdatedState(onCover)
    LaunchedEffect(wanted) { if (wanted !is MusicPhoto.Looking) stands(wanted is MusicPhoto.Cover && wanted.url != null) }
    val tone = (photo.hash ?: layers.firstOrNull()?.hash)?.let(::heldColor) ?: HeldNeutral
    val held by animateColorAsState(tone, tween(fadeMillis), label = "held")
    Box(modifier.background(held).clearAndSetSemantics {}) {
        layers.toList().forEachIndexed { index, layer ->
            key(layer) {
                MusicPhotoLayer(
                    layer,
                    account,
                    alignment,
                    pixels,
                    fadeMillis,
                    first = index == 0,
                    onFailed = { if (layer is MusicPhoto.Artist) failed[layer.ref] = Unit }
                ) {
                    val at = layers.indexOf(layer)
                    if (at > 0) layers.removeRange(0, at)
                }
            }
        }
    }
}

@Composable
private fun MusicPhotoLayer(
    photo: MusicPhoto,
    account: Account?,
    alignment: Alignment,
    pixels: Int,
    fadeMillis: Int,
    first: Boolean,
    onFailed: () -> Unit,
    onShown: () -> Unit
) {
    val context = LocalContext.current
    val model = remember(photo, account?.server) {
        when (photo) {
            // Decoded at the size it is served, not the size it is drawn, so the album's page and the player share one picture.
            is MusicPhoto.Artist -> account?.let {
                ImageRequest.Builder(context).data(imageRefUrl(it.server, photo.ref, pixels, quality = 85)).size(Size.ORIGINAL).build()
            }
            is MusicPhoto.Cover -> photo.url?.let { softCover(context, it) }
            is MusicPhoto.Looking -> null
        }
    }
    var loaded by remember { mutableStateOf(model == null) }
    val alpha = remember { Animatable(0f) }
    val started = remember { android.os.SystemClock.uptimeMillis() }
    LaunchedEffect(loaded) {
        if (loaded) {
            // Already in memory, as when the player opens over its album's page: it is simply there.
            if (first && android.os.SystemClock.uptimeMillis() - started < AT_ONCE_MILLIS) alpha.snapTo(1f)
            alpha.animateTo(1f, tween(fadeMillis))
            onShown()
        }
    }
    if (model == null) {
        // Nothing to draw at all: the neutral ground covers whatever the last song left.
        Box(Modifier.fillMaxSize().background(HeldNeutral.copy(alpha = alpha.value)))
        return
    }
    val cover = photo is MusicPhoto.Cover
    AsyncImage(
        model = model,
        contentDescription = null,
        contentScale = ContentScale.Crop,
        alignment = if (cover) Alignment.Center else alignment,
        alpha = alpha.value,
        onSuccess = { loaded = true },
        onError = { onFailed() },
        modifier = Modifier.fillMaxSize().testTag(if (cover) "music:photo:cover" else "music:photo:artist")
    )
}

private val HeldNeutral = DarkLook.panel

private fun heldColor(hash: String): Color? = BlurHash.averageColor(hash)?.let { argb ->
    val color = Color(argb or 0xFF000000.toInt())
    Color(color.red * HELD_LIGHT, color.green * HELD_LIGHT, color.blue * HELD_LIGHT)
}

/**
 * The cover as a soft wash. Blurred here, on a copy a few dozen pixels wide, because the projector runs Android 11,
 * where Compose ignores its own blur. It works the same on a downloaded cover with no server.
 */
internal fun softCover(context: android.content.Context, url: String): ImageRequest = ImageRequest.Builder(context)
    .data(url)
    .size(Size(SOFT_PIXELS * 4, SOFT_PIXELS * 4))
    .allowHardware(false)
    .transformations(SoftCover)
    .build()

private const val SOFT_PIXELS = 48
private const val SOFT_RADIUS = 5

private object SoftCover : Transformation() {
    override val cacheKey = "music-soft-cover-1"

    override suspend fun transform(input: Bitmap, size: Size): Bitmap {
        val height = (SOFT_PIXELS * input.height / input.width.coerceAtLeast(1)).coerceIn(1, SOFT_PIXELS * 2)
        val small = input.scale(SOFT_PIXELS, height)
        val pixels = IntArray(SOFT_PIXELS * height)
        small.getPixels(pixels, 0, SOFT_PIXELS, 0, 0, SOFT_PIXELS, height)
        return Bitmap.createBitmap(softPixels(pixels, SOFT_PIXELS, height, SOFT_RADIUS), SOFT_PIXELS, height, Bitmap.Config.ARGB_8888)
    }
}

/** Three box blurs, which together look like one smooth one. Edges repeat, so the picture doesn't darken at its sides. */
internal fun softPixels(source: IntArray, width: Int, height: Int, radius: Int): IntArray {
    var from = source.copyOf()
    var to = IntArray(source.size)
    fun pass(lines: Int, length: Int, at: (Int, Int) -> Int) {
        for (line in 0 until lines) {
            for (i in 0 until length) {
                var r = 0
                var g = 0
                var b = 0
                for (k in -radius..radius) {
                    val p = from[at(line, (i + k).coerceIn(0, length - 1))]
                    r += p shr 16 and 0xFF
                    g += p shr 8 and 0xFF
                    b += p and 0xFF
                }
                val n = radius * 2 + 1
                to[at(line, i)] = 0xFF shl 24 or (r / n shl 16) or (g / n shl 8) or (b / n)
            }
        }
        val swap = from
        from = to
        to = swap
    }
    repeat(3) {
        pass(height, width) { y, x -> y * width + x }
        pass(width, height) { x, y -> y * width + x }
    }
    return from
}
