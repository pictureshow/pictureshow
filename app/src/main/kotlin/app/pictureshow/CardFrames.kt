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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import app.pictureshow.core.Account
import app.pictureshow.core.AuthorizationHeader
import app.pictureshow.core.ClientIdentity
import app.pictureshow.core.MediaItem
import app.pictureshow.core.ResumeTrickplayTarget
import app.pictureshow.core.resumeTrickplayTarget
import app.pictureshow.core.trickplaySheetUrl
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.request.get
import io.ktor.http.HttpHeaders
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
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
            (
                pending[key] ?: run {
                    val created = scope.async(start = CoroutineStart.LAZY) {
                        downloads.withPermit { tiles.get(key) ?: download(item, target)?.also { tiles.put(key, it) } }
                    }
                    PendingTile(created).also { holder ->
                        pending[key] = holder
                        created.invokeOnCompletion { synchronized(pending) { pending.remove(key, holder) } }
                    }
                }
                ).also { holder ->
                holder.waiters++
            }
        }
        entry.deferred.start()
        return try {
            entry.deferred.await()?.asImageBitmap()
        } catch (cancelled: CancellationException) {
            // Release the download slot and abort queued/in-flight work when the last visible card scrolls away.
            val shouldCancel = synchronized(pending) {
                entry.waiters--
                if (entry.waiters <= 0 && pending[key] === entry) {
                    pending.remove(key, entry)
                    true
                } else {
                    false
                }
            }
            if (shouldCancel) entry.deferred.cancel()
            throw cancelled
        }
    }

    private suspend fun download(item: MediaItem, target: ResumeTrickplayTarget): Bitmap? = try {
        val viewer = identity ?: identify().also { identity = it }
        withTimeout(DOWNLOAD_TIMEOUT_MILLIS) {
            val url = trickplaySheetUrl(account.server, item.id, target.sourceId, target.tile.info.width, target.tile.sheet)
            val response = http.get(url) {
                headers.append(HttpHeaders.Authorization, AuthorizationHeader.build(viewer.forAccount(account), account.accessToken))
            }
            if (response.status.value != 200) return@withTimeout null
            decodeTrickplayTile(response.body<ByteArray>(), target.tile)
        }
    } catch (_: kotlinx.coroutines.TimeoutCancellationException) {
        null
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        null
    }

    fun close() {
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

internal val LocalCardFrames = staticCompositionLocalOf<CardFrameSource?> { null }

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
        if (value == null) {
            // Cancelled with the card if it scrolls away before its turn.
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
