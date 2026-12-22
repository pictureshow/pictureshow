/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapRegionDecoder
import android.graphics.Rect
import android.os.Build
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import app.pictureshow.core.Account
import app.pictureshow.core.AuthorizationHeader
import app.pictureshow.core.Chapter
import app.pictureshow.core.ClientIdentity
import app.pictureshow.core.TrickplayTile
import app.pictureshow.core.trickplaySheetUrl
import coil3.compose.AsyncImage
import io.ktor.client.HttpClient
import io.ktor.client.request.prepareGet
import io.ktor.http.HttpHeaders
import java.io.ByteArrayInputStream
import java.io.InputStream
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout

/** Item-owned, byte-bounded sheet cache. Network and bitmap decoding never run on the player thread. */
internal class TrickplayCache(
    private val http: HttpClient,
    private val account: Account,
    private val identity: ClientIdentity,
    private val itemId: String
) {
    private data class Sheet(val bitmap: Bitmap, val sample: Int)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val downloads = Semaphore(2)
    private val pending = mutableMapOf<String, Deferred<Sheet?>>()
    private val sheets = object : LruCache<String, Sheet>(32 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Sheet): Int = value.bitmap.allocationByteCount
    }

    private fun crop(sheet: Sheet, tile: TrickplayTile): Bitmap? {
        val info = tile.info
        val width = (info.width / sheet.sample).coerceAtLeast(1)
        val height = (info.height / sheet.sample).coerceAtLeast(1)
        val x = tile.column * info.width / sheet.sample
        val y = tile.row * info.height / sheet.sample
        if (x < 0 || y < 0 || x + width > sheet.bitmap.width || y + height > sheet.bitmap.height) return null
        return Bitmap.createBitmap(sheet.bitmap, x, y, width, height)
    }

    /** Synchronous lookup for an already-cached sheet so scrubbing across tiles never flashes blank. */
    fun cachedThumbnail(sourceId: String, tile: TrickplayTile): Bitmap? {
        val url = trickplaySheetUrl(account.server, itemId, sourceId, tile.info.width, tile.sheet)
        return sheets.get(url)?.let { crop(it, tile) }
    }

    /** Warm a sheet in the background so the first seek press already has a decoded frame ready. */
    fun prefetch(sourceId: String, tile: TrickplayTile) {
        val url = trickplaySheetUrl(account.server, itemId, sourceId, tile.info.width, tile.sheet)
        if (sheets.get(url) != null) return
        synchronized(pending) {
            if (url !in pending) {
                val deferred = scope.async(start = CoroutineStart.LAZY) {
                    downloads.withPermit { download(url) }
                }
                pending[url] = deferred
                deferred.invokeOnCompletion { synchronized(pending) { pending.remove(url, deferred) } }
                deferred.start()
            }
        }
    }

    suspend fun thumbnail(sourceId: String, tile: TrickplayTile): Bitmap? = withContext(Dispatchers.IO) {
        val info = tile.info
        val url = trickplaySheetUrl(account.server, itemId, sourceId, info.width, tile.sheet)
        // The item owns downloads, so repeating the remote cancels stale crops, not useful sheet loads.
        val sheet = sheets.get(url) ?: synchronized(pending) {
            pending[url] ?: scope.async(start = CoroutineStart.LAZY) {
                downloads.withPermit { download(url) }
            }.also { deferred ->
                pending[url] = deferred
                deferred.invokeOnCompletion { synchronized(pending) { pending.remove(url, deferred) } }
                deferred.start()
            }
        }.await() ?: return@withContext null
        crop(sheet, tile)
    }

    private suspend fun download(url: String): Sheet? = try {
        withTimeout(8_000) {
            http.prepareGet(url) {
                headers.append(HttpHeaders.Authorization, AuthorizationHeader.build(identity.forAccount(account), account.accessToken))
            }.execute { response ->
                if (response.status.value != 200) return@execute null
                val bytes = response.boundedTrickplayBytes() ?: return@execute null
                val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                bytes.open().use { BitmapFactory.decodeStream(it, null, options) }
                val pixels = options.outWidth.toLong() * options.outHeight
                if (options.outWidth <= 0 || options.outHeight <= 0 || pixels > 100_000_000) return@execute null
                options.inJustDecodeBounds = false
                options.inPreferredConfig = Bitmap.Config.RGB_565
                options.inSampleSize = 1
                while (pixels / (options.inSampleSize * options.inSampleSize) > 8_000_000) options.inSampleSize *= 2
                val bitmap = bytes.open().use { BitmapFactory.decodeStream(it, null, options) } ?: return@execute null
                val downloading = currentCoroutineContext()
                synchronized(pending) {
                    if (!downloading.isActive || !scope.isActive) {
                        bitmap.recycle()
                        null
                    } else {
                        Sheet(bitmap, options.inSampleSize).also { sheets.put(url, it) }
                    }
                }
            }
        }
    } catch (_: kotlinx.coroutines.TimeoutCancellationException) {
        null
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        null
    }

    fun clear() = sheets.evictAll()

    fun close() = synchronized(pending) {
        scope.cancel()
        clear()
    }
}

/**
 * Decodes only [tile]'s rectangle out of a trickplay sheet's JPEG [bytes], so a single frame never costs the whole
 * decoded sheet (a default 10x10 sheet at 320 px is about 23 MB). Decodes as RGB_565 (JPEGs carry no alpha) and
 * downsamples tiles larger than [maxTileDimension] so non-default trickplay widths (640 px, 1080p) never thrash
 * the card cache or spike memory on a 2 GB TV. Falls back to decoding the sheet, cropping and releasing it at once
 * when the region decoder can't read the file. Null when the tile lies outside the sheet.
 */
internal fun decodeTrickplayTile(bytes: ByteArray, tile: TrickplayTile, maxTileDimension: Int = 480): Bitmap? =
    decodeTrickplayTile({ ByteArrayInputStream(bytes) }, tile, maxTileDimension)

internal fun decodeTrickplayTile(open: () -> InputStream, tile: TrickplayTile, maxTileDimension: Int = 480): Bitmap? {
    val info = tile.info
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    open().use { BitmapFactory.decodeStream(it, null, bounds) }
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
    val pixels = bounds.outWidth.toLong() * bounds.outHeight
    if (pixels > 100_000_000) return null
    val rect = Rect(tile.column * info.width, tile.row * info.height, (tile.column + 1) * info.width, (tile.row + 1) * info.height)
    if (rect.isEmpty || rect.left < 0 || rect.top < 0 || rect.right > bounds.outWidth || rect.bottom > bounds.outHeight) return null
    var tileSample = 1
    val largestTileSide = maxOf(info.width, info.height)
    while (maxTileDimension > 0 && largestTileSide / tileSample > maxTileDimension) tileSample *= 2
    return open().use { decodeTrickplayRegion(it, rect, tileSample) }
        ?: decodeTrickplayFallback(open, rect, bounds.outWidth, bounds.outHeight, tileSample)
}

private fun decodeTrickplayRegion(stream: InputStream, rect: Rect, sample: Int): Bitmap? = try {
    val decoder = if (Build.VERSION.SDK_INT >= 31) {
        BitmapRegionDecoder.newInstance(stream)
    } else {
        @Suppress("DEPRECATION")
        BitmapRegionDecoder.newInstance(stream, false)
    }
    try {
        decoder?.decodeRegion(
            rect,
            BitmapFactory.Options().apply {
                inSampleSize = sample
                inPreferredConfig = Bitmap.Config.RGB_565
            }
        )
    } finally {
        decoder?.recycle()
    }
} catch (_: Exception) {
    null
}

internal fun decodeTrickplayFallback(bytes: ByteArray, rect: Rect, width: Int, height: Int, tileSample: Int): Bitmap? =
    decodeTrickplayFallback({ ByteArrayInputStream(bytes) }, rect, width, height, tileSample)

private fun decodeTrickplayFallback(open: () -> InputStream, rect: Rect, width: Int, height: Int, tileSample: Int): Bitmap? {
    val pixels = width.toLong() * height
    val options = BitmapFactory.Options().apply {
        inSampleSize = tileSample
        inPreferredConfig = Bitmap.Config.RGB_565
        while (pixels / (inSampleSize.toLong() * inSampleSize) > 8_000_000) inSampleSize *= 2
    }
    val sample = options.inSampleSize
    // Whole-sheet sampling mixes source pixels across unaligned tile edges. Use the poster in that case.
    if (rect.left % sample != 0 || rect.top % sample != 0 || rect.right % sample != 0 || rect.bottom % sample != 0) return null
    val sheet = open().use { BitmapFactory.decodeStream(it, null, options) } ?: return null
    var crop: Bitmap? = null
    try {
        if (rect.right / sample <= sheet.width && rect.bottom / sample <= sheet.height) {
            crop = Bitmap.createBitmap(sheet, rect.left / sample, rect.top / sample, rect.width() / sample, rect.height() / sample)
        }
        return crop
    } finally {
        if (crop !== sheet) sheet.recycle()
    }
}

/** The chapter a seek to [positionMs] lands in, or -1 before the first. */
internal fun seekChapterIndex(chapters: List<Chapter>, positionMs: Long): Int =
    chapters.indexOfLast { it.startMs <= positionMs.coerceAtLeast(0L) }

internal fun seekChapterName(chapters: List<Chapter>, positionMs: Long): String? =
    chapters.getOrNull(seekChapterIndex(chapters, positionMs))?.name?.trim()?.takeIf(String::isNotEmpty)

/** Where a seek would land: the time, and the chapter's name under it. */
@Composable
internal fun SeekPreviewLabel(positionMs: Long, chapterName: String?, modifier: Modifier = Modifier) {
    Text(
        playerTime(positionMs),
        color = Color.White,
        style = MaterialTheme.typography.titleSmall,
        fontWeight = FontWeight.SemiBold,
        modifier = modifier
    )
    chapterName?.takeIf(String::isNotBlank)?.let { chapter ->
        Text(
            chapter,
            color = Color(0xFFD0D5E2),
            style = MaterialTheme.typography.bodySmall,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
internal fun TrickplayPreview(
    cache: TrickplayCache,
    sourceId: String,
    tile: TrickplayTile,
    positionMs: Long,
    thumbnailHeight: Dp = 135.dp,
    chapterName: String? = null
) {
    val cached = remember(cache, sourceId, tile) { cache.cachedThumbnail(sourceId, tile) }
    val bitmap by produceState<Bitmap?>(cached, cache, sourceId, tile) {
        if (cached != null) {
            value = cached
        } else {
            val loaded = cache.thumbnail(sourceId, tile)
            if (loaded != null) value = loaded
        }
    }
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        bitmap?.let {
            Image(
                it.asImageBitmap(),
                null,
                Modifier
                    .size(thumbnailHeight * 16 / 9, thumbnailHeight)
                    .clip(RoundedCornerShape(8.dp)),
                contentScale = ContentScale.Crop
            )
        }
        SeekPreviewLabel(positionMs, chapterName, Modifier.padding(top = if (bitmap != null) 6.dp else 0.dp))
    }
}

/**
 * Positioned seek preview bubble anchored above the TV seek bar at [fraction]. Shows a trickplay thumbnail when
 * available, and falls back cleanly to a target-time + chapter pill when the item has no trickplay metadata.
 */
@Composable
internal fun TvSeekPreviewBubble(
    fraction: Float,
    positionMs: Long,
    chapterName: String?,
    cache: TrickplayCache?,
    sourceId: String?,
    tile: TrickplayTile?,
    modifier: Modifier = Modifier,
    thumbnailHeight: Dp = 126.dp,
    chapterImageUrl: String? = null
) {
    val density = LocalDensity.current
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    var bubbleWidthPx by remember { mutableIntStateOf(0) }
    BoxWithConstraints(modifier.fillMaxWidth().semantics { hideFromAccessibility() }) {
        val maxWidthPx = with(density) { maxWidth.roundToPx() }
        val visualFraction = (if (rtl) 1f - fraction else fraction).coerceIn(0f, 1f)
        val anchorPx = (maxWidthPx * visualFraction).roundToInt()
        val maxOffset = (maxWidthPx - bubbleWidthPx).coerceAtLeast(0)
        val offsetX = (anchorPx - bubbleWidthPx / 2).coerceIn(0, maxOffset)
        val hasTrickplay = tile != null && cache != null && sourceId != null
        val hasChapterThumb = !hasTrickplay && !chapterImageUrl.isNullOrBlank()
        val hasVisual = hasTrickplay || hasChapterThumb
        Column(
            modifier = Modifier
                .offset { IntOffset(offsetX, 0) }
                .onSizeChanged { bubbleWidthPx = it.width }
                .widthIn(min = 84.dp, max = if (hasVisual) thumbnailHeight * 16 / 9 + 16.dp else 280.dp)
                .background(Color(0xF2121622), RoundedCornerShape(10.dp))
                .border(1.dp, Color.White.copy(alpha = 0.24f), RoundedCornerShape(10.dp))
                .padding(horizontal = if (hasVisual) 8.dp else 14.dp, vertical = 8.dp)
                .testTag("player:seek-preview"),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            if (hasTrickplay) {
                TrickplayPreview(cache, sourceId, tile, positionMs, thumbnailHeight, chapterName)
            } else {
                if (hasChapterThumb) {
                    AsyncImage(
                        model = chapterImageUrl,
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .size(thumbnailHeight * 16 / 9, thumbnailHeight)
                            .clip(RoundedCornerShape(8.dp))
                    )
                }
                SeekPreviewLabel(positionMs, chapterName, Modifier.padding(top = if (hasChapterThumb) 6.dp else 0.dp))
            }
        }
    }
}
