/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.desktop

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.pictureshow.core.*
import app.pictureshow.ui.CatalogArtwork
import coil3.compose.AsyncImage
import io.ktor.client.HttpClient
import io.ktor.client.request.header
import io.ktor.client.request.prepareGet
import io.ktor.client.statement.bodyAsChannel
import io.ktor.utils.io.readAvailable
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import java.awt.Rectangle
import java.awt.image.BufferedImage
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.text.DateFormat
import java.util.Date
import javax.imageio.ImageIO
import javax.imageio.stream.MemoryCacheImageInputStream

/** The catalog card owns focus and its announcement. This read-only preview follows keyboard and mouse. */
@Composable
internal fun DesktopHomeHero(account: Account, item: MediaItem, height: Dp) {
    val base = MaterialTheme.colorScheme.surface
    val title = if (item.type == "Episode") item.seriesName ?: item.name else item.name
    val episode = if (item.type == "Episode" && item.seriesName != null) episodeTitle(item) else null
    val logo = heroLogo(item)?.let { imageRefUrl(account.server, it, 400) }
    var logoReady by remember(logo) { mutableStateOf(false) }
    Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(base).semantics(mergeDescendants = true) {}) {
        Box(Modifier.fillMaxWidth().height(height)) {
            DesktopHomeBackdrop(account, item, Modifier.fillMaxSize())
            Box(Modifier.fillMaxSize().background(Brush.horizontalGradient(listOf(base, base.copy(alpha = .88f), base.copy(alpha = .14f)))))
            Column(Modifier.align(Alignment.CenterStart).fillMaxWidth(.78f).padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Box(Modifier.clearAndSetSemantics { contentDescription = title; heading() }, contentAlignment = Alignment.CenterStart) {
                    if (!logoReady) Text(title, style = MaterialTheme.typography.headlineSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (logo != null) AsyncImage(logo, null, Modifier.size(176.dp, 42.dp), alignment = Alignment.CenterStart,
                        contentScale = ContentScale.Inside, onSuccess = { logoReady = true }, onError = { logoReady = false })
                }
                if (episode != null) Text(episode, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                val now = remember(item) { System.currentTimeMillis() }
                val facts = heroFacts(item, now)
                val line = listOfNotNull(facts.episodeCode, facts.year?.toString(), facts.runtime, facts.officialRating,
                    facts.communityRating?.let { "★ ${"%.1f".format(it)}" },
                    facts.endsAtEpochMillis?.let { "Ends at ${DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(it))}" }).joinToString(" · ")
                if (homeHeroShowsFacts(item, now) && line.isNotBlank()) Text(line, style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (height >= 118.dp) homeHeroSummary(item)?.let { Text(it, style = MaterialTheme.typography.bodyMedium, maxLines = if (height >= 145.dp) 2 else 1, overflow = TextOverflow.Ellipsis) }
            }
        }
    }
}

/** A held arrow changes text immediately; image requests start after the selection settles. */
@Composable
internal fun DesktopHomeBackdrop(account: Account, item: MediaItem, modifier: Modifier) {
    val ref = heroBackdrop(item) ?: return
    var settled by remember(account) { mutableStateOf(item) }
    LaunchedEffect(account, ref) {
        if (heroBackdrop(settled) != ref) { delay(300); settled = item }
    }
    val selected = heroBackdrop(settled) ?: return
    val url = imageRefUrl(account.server, selected, 1280)
    val placeholder = remember(selected, settled.imageBlurHashes) {
        blurHashFor(settled, selected)?.let { BlurHash.decode(it, 24, 14) }?.let { pixels ->
            val image = BufferedImage(24, 14, BufferedImage.TYPE_INT_RGB)
            image.setRGB(0, 0, 24, 14, pixels, 0, 24)
            BitmapPainter(image.toHomeBitmap())
        }
    }
    var previous by remember(account) { mutableStateOf<Painter?>(null) }
    var incoming by remember(url) { mutableStateOf<Painter?>(null) }
    var loading by remember(url) { mutableStateOf(true) }
    // Give the new image a chance to arrive before replacing a complete picture by its placeholder.
    LaunchedEffect(url) { delay(600); loading = false }
    val shown = incoming ?: previous.takeIf { loading } ?: placeholder
    Box(modifier.clearAndSetSemantics {}) {
        Crossfade(shown, animationSpec = tween(450), label = "Home backdrop") { painter ->
            if (painter != null) Image(painter, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        }
        key(url) {
            AsyncImage(url, null, Modifier.fillMaxSize().alpha(0f), contentScale = ContentScale.Crop,
                onSuccess = { incoming = it.painter; previous = it.painter }, onError = { loading = false })
        }
    }
}

private fun BufferedImage.toHomeBitmap(): ImageBitmap {
    val output = ByteArrayOutputStream()
    ImageIO.write(this, "png", output)
    return org.jetbrains.skia.Image.makeFromEncoded(output.toByteArray()).toComposeImageBitmap()
}

@Composable
internal fun DesktopResumeArt(frames: DesktopHomeFrames, account: Account, item: MediaItem, target: ResumeTrickplayTarget, wide: Boolean, modifier: Modifier) {
    val key = HomeFrameKey(item.id, target.sourceId, target.tile)
    var bitmap by remember(frames, key) { mutableStateOf(frames.cached(key)) }
    LaunchedEffect(frames, key) {
        if (bitmap == null) {
            delay(400)
            bitmap = frames.read(item, target)
        }
    }
    Box(modifier) {
        Crossfade(bitmap, animationSpec = tween(240), label = "Resume frame") { loaded ->
            if (loaded == null) CatalogArtwork(item, account, wide, Modifier.fillMaxSize())
            else Image(loaded, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        }
    }
}

internal data class HomeFrameKey(val itemId: String, val sourceId: String, val tile: TrickplayTile)

/** Owned by one Home composition and account. The active card owns cancellation of its streaming request. */
internal class DesktopHomeFrames(private val account: Account, private val http: HttpClient, private val identity: ClientIdentity) {
    private val permit = Semaphore(1)
    private val cache = LinkedHashMap<HomeFrameKey, ImageBitmap>(16, .75f, true)
    private var cachedBytes = 0L

    fun cached(key: HomeFrameKey): ImageBitmap? = synchronized(cache) { cache[key] }

    suspend fun read(item: MediaItem, target: ResumeTrickplayTarget): ImageBitmap? = permit.withPermit {
        if (artworkWithheld(item)) return@withPermit null
        val key = HomeFrameKey(item.id, target.sourceId, target.tile)
        cached(key)?.let { return@withPermit it }
        val tile = target.tile
        if (tile.info.width.toLong() * tile.info.height > 1024 * 1024) return@withPermit null
        val result = try {
            withTimeoutOrNull(8_000) {
                val url = trickplaySheetUrl(account.server, item.id, target.sourceId, tile.info.width, tile.sheet)
                http.prepareGet(url) { header("Authorization", AuthorizationHeader.build(identity.forAccount(account), account.accessToken)) }
                    .execute { response ->
                        if (response.status.value != 200) return@execute null
                        val cap = 8 * 1024 * 1024
                        if ((response.headers["Content-Length"]?.toLongOrNull() ?: 0L) > cap) return@execute null
                        val channel = response.bodyAsChannel()
                        val bytes = ByteArrayOutputStream()
                        val chunk = ByteArray(32 * 1024)
                        while (true) {
                            val n = channel.readAvailable(chunk, 0, chunk.size)
                            if (n < 0) break
                            if (bytes.size() + n > cap) return@execute null
                            bytes.write(chunk, 0, n)
                        }
                        withContext(Dispatchers.IO) { decodeDesktopTile(bytes.toByteArray(), tile) }
                    }
            }
        } catch (cancelled: CancellationException) { throw cancelled } catch (_: Exception) { null }
        if (result != null) synchronized(cache) {
            cache[key] = result
            cachedBytes += 4L * result.width * result.height
            val entries = cache.entries.iterator()
            while (cachedBytes > 4 * 1024 * 1024 && entries.hasNext()) {
                val old = entries.next().value
                cachedBytes -= 4L * old.width * old.height
                entries.remove()
            }
        }
        result
    }
}

internal fun decodeDesktopTile(bytes: ByteArray, tile: TrickplayTile): ImageBitmap? =
    MemoryCacheImageInputStream(ByteArrayInputStream(bytes)).use { source ->
        val reader = ImageIO.getImageReadersByFormatName("JPEG").asSequence().firstOrNull() ?: return@use null
        try {
            reader.input = source
            val region = Rectangle(tile.column * tile.info.width, tile.row * tile.info.height, tile.info.width, tile.info.height)
            if (!Rectangle(reader.getWidth(0), reader.getHeight(0)).contains(region)) return@use null
            val image = reader.read(0, reader.defaultReadParam.apply { sourceRegion = region })
            image.toHomeBitmap()
        } finally { reader.dispose() }
    }
