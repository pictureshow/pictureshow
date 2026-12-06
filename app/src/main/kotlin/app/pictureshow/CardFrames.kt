/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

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
import app.pictureshow.core.ClientIdentity
import app.pictureshow.core.MediaItem
import app.pictureshow.core.resumeTrickplayTarget
import io.ktor.client.HttpClient

/**
 * CAT-02c: bounded trickplay frame cache for Continue watching cards and Season strips.
 * Frames load asynchronously off the main thread and fade in over the card's ordinary artwork, so no extra request
 * ever blocks a row.
 */
internal interface CardFrameSource {
    fun cachedResumeFrame(item: MediaItem): ImageBitmap? = null

    suspend fun resumeFrame(item: MediaItem): ImageBitmap?
}

internal class CardFrames(
    private val http: HttpClient,
    private val account: Account,
    private val identify: suspend () -> ClientIdentity
) : CardFrameSource {
    private val caches = LinkedHashMap<String, TrickplayCache>(MAX_CACHED_ITEMS, 0.75f, true)
    private var identity: ClientIdentity? = null

    override fun cachedResumeFrame(item: MediaItem): ImageBitmap? {
        val target = resumeTrickplayTarget(item, RESUME_FRAME_WIDTH) ?: return null
        val cache = synchronized(caches) { caches[item.id] } ?: return null
        return cache.cachedThumbnail(target.sourceId, target.tile)?.asImageBitmap()
    }

    override suspend fun resumeFrame(item: MediaItem): ImageBitmap? {
        val target = resumeTrickplayTarget(item, RESUME_FRAME_WIDTH) ?: return null
        val viewer = identity ?: identify().also { identity = it }
        val cache = synchronized(caches) {
            caches[item.id] ?: TrickplayCache(http, account, viewer, item.id).also { created ->
                caches[item.id] = created
                if (caches.size > MAX_CACHED_ITEMS) {
                    val eldestKey = caches.keys.firstOrNull { it != item.id }
                    if (eldestKey != null) caches.remove(eldestKey)?.close()
                }
            }
        }
        return cache.thumbnail(target.sourceId, target.tile)?.asImageBitmap()
    }

    fun close() = synchronized(caches) {
        caches.values.forEach(TrickplayCache::close)
        caches.clear()
    }

    private companion object {
        const val MAX_CACHED_ITEMS = 12
        const val RESUME_FRAME_WIDTH = 320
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
        if (value == null) value = frames.resumeFrame(item)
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
