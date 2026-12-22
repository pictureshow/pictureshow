/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import android.graphics.Bitmap
import android.util.LruCache
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import app.pictureshow.core.Account
import app.pictureshow.core.AuthorizationHeader
import app.pictureshow.core.ClientIdentity
import app.pictureshow.core.MediaItem
import app.pictureshow.core.ResumeTrickplayTarget
import app.pictureshow.core.resumeTrickplayTarget
import app.pictureshow.core.trickplaySheetUrl
import io.ktor.client.HttpClient
import io.ktor.client.request.prepareGet
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.HttpHeaders
import io.ktor.utils.io.readAvailable
import java.io.ByteArrayInputStream
import java.io.InputStream
import java.io.SequenceInputStream
import java.util.Collections
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeout

/**
 * CAT-02c: trickplay frames for Continue watching cards and Season strips.
 * Frames load asynchronously off the main thread and fade in over the card's ordinary artwork, so no extra request
 * ever blocks a row.
 */
internal interface CardFrameSource {
    /** How long a card waits after it first shows before asking for its frame (lets the screen's own reads go first). */
    val settleMillis: Long get() = 0L

    fun cachedResumeFrame(item: MediaItem): ImageBitmap? = null

    suspend fun resumeFrame(item: MediaItem): ImageBitmap?
}

/**
 * Keeps only the cropped resume tiles (about 230 KB each at 320 px), never the decoded trickplay sheets they come from:
 * a default Jellyfin sheet is 10x10 tiles, 3200x1800, about 23 MB decoded, and holding one per card cost about 276 MB
 * after 12 resumable titles (leg 203 review, finding 4). The tile is decoded straight out of the sheet's JPEG.
 *
 * Downloads share one small limit across every card, and each card waits [settleMillis] first, so a row of resume
 * frames never takes the API client's per-host connections from the reads that paint the screen (finding 5).
 */
internal class CardFrames(
    private val http: HttpClient,
    private val account: Account,
    maxTileBytes: Int = MAX_TILE_BYTES,
    concurrentDownloads: Int = CONCURRENT_DOWNLOADS,
    override val settleMillis: Long = SETTLE_MILLIS,
    private val identify: suspend () -> ClientIdentity
) : CardFrameSource {
    private class PendingTile(val deferred: Deferred<Bitmap?>, var waiters: Int = 0)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val downloads = Semaphore(concurrentDownloads)
    private val pending = mutableMapOf<String, PendingTile>()
    private val tiles = object : LruCache<String, Bitmap>(maxTileBytes) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.allocationByteCount
    }

    @Volatile
    private var identity: ClientIdentity? = null

    /** Decoded bytes this cache holds right now (for the memory budget and its test). */
    fun heldBytes(): Int = tiles.size()

    override fun cachedResumeFrame(item: MediaItem): ImageBitmap? {
        val target = resumeTrickplayTarget(item, RESUME_FRAME_WIDTH) ?: return null
        return tiles.get(key(item, target))?.asImageBitmap()
    }

    override suspend fun resumeFrame(item: MediaItem): ImageBitmap? {
        val target = resumeTrickplayTarget(item, RESUME_FRAME_WIDTH) ?: return null
        val key = key(item, target)
        tiles.get(key)?.let { return it.asImageBitmap() }
        val entry = synchronized(pending) {
            if (!scope.isActive) return null
            val holder = pending[key]?.takeUnless { it.deferred.isCancelled } ?: newDownload(key, item, target)
            holder.waiters++
            holder
        }
        entry.deferred.start()
        return try {
            entry.deferred.await()?.asImageBitmap()
        } catch (_: CancellationException) {
            currentCoroutineContext().ensureActive()
            null
        } finally {
            val last = synchronized(pending) {
                entry.waiters--
                entry.waiters == 0 && pending.remove(key, entry)
            }
            if (last) entry.deferred.cancel()
        }
    }

    private fun newDownload(key: String, item: MediaItem, target: ResumeTrickplayTarget): PendingTile {
        val deferred = scope.async(start = CoroutineStart.LAZY) {
            downloads.withPermit {
                tiles.get(key) ?: download(item, target)?.also { bitmap ->
                    synchronized(pending) {
                        if (isActive) tiles.put(key, bitmap) else bitmap.recycle()
                    }
                    ensureActive()
                }
            }
        }
        return PendingTile(deferred).also { entry ->
            pending[key] = entry
            deferred.invokeOnCompletion { synchronized(pending) { pending.remove(key, entry) } }
        }
    }

    private suspend fun download(item: MediaItem, target: ResumeTrickplayTarget): Bitmap? = try {
        val viewer = identity ?: identify().also { identity = it }
        withTimeout(DOWNLOAD_TIMEOUT_MILLIS) {
            val url = trickplaySheetUrl(account.server, item.id, target.sourceId, target.tile.info.width, target.tile.sheet)
            http.prepareGet(url) {
                headers.append(HttpHeaders.Authorization, AuthorizationHeader.build(viewer.forAccount(account), account.accessToken))
            }.execute { response ->
                if (response.status.value != 200) return@execute null
                response.boundedTrickplayBytes()?.let { decodeTrickplayTile(it::open, target.tile) }
            }
        }
    } catch (_: kotlinx.coroutines.TimeoutCancellationException) {
        null
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        null
    }

    fun close() = synchronized(pending) {
        scope.cancel()
        tiles.evictAll()
    }

    private fun key(item: MediaItem, target: ResumeTrickplayTarget): String =
        "${item.id}|${target.sourceId}|${target.tile.info.width}|${target.tile.sheet}|${target.tile.column}|${target.tile.row}"

    private companion object {
        const val RESUME_FRAME_WIDTH = 320

        /** About 17 tiles of 320x180: more than a row of Continue watching plus a Season strip. */
        const val MAX_TILE_BYTES = 4 * 1024 * 1024
        const val CONCURRENT_DOWNLOADS = 1
        const val SETTLE_MILLIS = 400L
        const val DOWNLOAD_TIMEOUT_MILLIS = 8_000L
    }
}

internal const val MAX_TRICKPLAY_SHEET_BYTES = 8 * 1024 * 1024

/** Opens a fresh stream for each decode pass without flattening the compressed body into another array. */
internal class TrickplayBytes(private val chunks: List<ByteArray>, val size: Int) {
    internal val chunkCount: Int get() = chunks.size

    fun open(): InputStream {
        var remaining = size
        val streams = chunks.map { chunk ->
            val length = minOf(remaining, chunk.size)
            remaining -= length
            ByteArrayInputStream(chunk, 0, length)
        }
        return SequenceInputStream(Collections.enumeration(streams))
    }
}

internal suspend fun HttpResponse.boundedTrickplayBytes(limit: Int = MAX_TRICKPLAY_SHEET_BYTES): TrickplayBytes? {
    val length = headers[HttpHeaders.ContentLength]?.toLongOrNull()
    if (length != null && length > limit) return null
    val channel = bodyAsChannel()
    val chunks = mutableListOf<ByteArray>()
    var size = 0
    while (size < limit) {
        val chunk = ByteArray(minOf(64 * 1024, limit - size, if (size == 0 && length != null && length > 0) length.toInt() else limit))
        var used = 0
        while (used < chunk.size) {
            val count = channel.readAvailable(chunk, used, chunk.size - used)
            if (count == -1) {
                if (used > 0) chunks += chunk
                return TrickplayBytes(chunks, size + used)
            }
            used += count
        }
        chunks += chunk
        size += used
    }
    return if (channel.readAvailable(ByteArray(1), 0, 1) == -1) TrickplayBytes(chunks, size) else null
}

internal val LocalCardFrames = staticCompositionLocalOf<CardFrameSource?> { null }

/** The signed-in viewer's frames, kept while they stay signed in; null without an account that can read them. */
@Composable
internal fun rememberCardFrames(account: Account?): CardFrameSource? {
    val http = org.koin.mp.KoinPlatform.getKoinOrNull()?.getOrNull<HttpClient>()
    val identities = org.koin.mp.KoinPlatform.getKoinOrNull()?.getOrNull<DeviceIdentityStore>()
    val context = LocalContext.current
    val active = account?.takeIf { !it.expired }
    val frames = remember(active?.key, active?.accessToken, http, identities) {
        if (active != null && http != null && identities != null) {
            CardFrames(http, active) {
                ClientIdentity(
                    deviceDisplayName(context),
                    active.deviceId?.takeIf(String::isNotBlank) ?: identities.getOrCreate(),
                    BuildConfig.VERSION_NAME
                )
            }
        } else {
            null
        }
    }
    DisposableEffect(frames) { onDispose { frames?.close() } }
    return frames
}

/**
 * CAT-02c: draws the trickplay frame at [item]'s resume point when available, fading in smoothly over the underlying
 * card artwork. Sits below corner badges and the progress line.
 */
@Composable
internal fun BoxScope.ResumeFrameOverlay(item: MediaItem) {
    val frames = LocalCardFrames.current ?: return
    val target = remember(item.id, item.userData.playbackPositionTicks, item.userData.played, item.trickplay) {
        resumeTrickplayTarget(item)
    } ?: return
    val cached = remember(frames, item.id, target) { frames.cachedResumeFrame(item) }
    val image by produceState(cached, frames, item.id, target) {
        value = cached
        if (cached == null) {
            if (frames.settleMillis > 0) delay(frames.settleMillis)
            value = frames.resumeFrame(item)
        }
    }
    val alpha by animateFloatAsState(
        targetValue = if (image != null) 1f else 0f,
        animationSpec = tween(durationMillis = if (cached != null) 0 else 220),
        label = "resume-frame"
    )
    image?.let { bitmap ->
        Image(
            bitmap = bitmap,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            alpha = alpha,
            modifier = Modifier.matchParentSize().testTag("card:resume-frame")
        )
    }
}
