/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.desktop

import androidx.compose.ui.platform.LocalDensity
import app.pictureshow.ui.Motion
import app.pictureshow.ui.WideLook
import androidx.compose.animation.Crossfade
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.blur
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asComposeImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.pictureshow.core.*
import app.pictureshow.ui.CatalogArtwork
import coil3.compose.AsyncImage
import coil3.toBitmap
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

/** Home's words, from the window's top edge: every title has the same lines at the same height, so the rows never jump. */
internal val HERO_LOGO_FOOT = 166.dp
/** Lower as the letters grow. */
@Composable internal fun heroButtons() = 274.dp + 76.dp * (LocalDensity.current.fontScale - 1f).coerceAtLeast(0f)

/** What the picture is: the title's own lettering, the episode, one line of facts and its story, then what to do with it. */
@Composable
internal fun DesktopHeroWords(account: Account, item: MediaItem, modifier: Modifier = Modifier) {
    val title = if (item.type == "Episode") item.seriesName ?: item.name else item.name
    val episode = if (item.type == "Episode" && item.seriesName != null) episodeTitle(item) else null
    val type = MaterialTheme.typography
    Column(modifier.widthIn(max = WideLook.textWidth).semantics(mergeDescendants = true) {}) {
        DesktopTitleArt(account, item, title, Modifier.height(HERO_LOGO_FOOT))
        if (episode != null) Text(episode, Modifier.padding(top = 8.dp), style = type.titleLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
        val now = remember(item) { System.currentTimeMillis() }
        val facts = heroFacts(item, now)
        // A title that was started says what is left of it, not how long it was from the beginning.
        val line = listOfNotNull(facts.episodeCode, facts.year?.toString(), detailPillTimeLeft(item) ?: facts.runtime, facts.officialRating,
            facts.communityRating?.let { "★ ${decimal(it.toDouble(), 1, fixed = true)}" }).joinToString(" · ")
        Text(if (homeHeroShowsFacts(item, now)) line else "", Modifier.padding(top = if (episode != null) 4.dp else 12.dp), style = type.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(homeHeroSummary(item).orEmpty(), Modifier.padding(top = 8.dp), style = type.bodyLarge, maxLines = if (episode != null) 1 else 2, overflow = TextOverflow.Ellipsis)
    }
}

/** A held arrow changes text immediately; image requests start after the selection settles. */
@Composable
internal fun DesktopHomeBackdrop(account: Account, item: MediaItem, modifier: Modifier, alignment: Alignment = Alignment.Center, onPicture: (String, ImageBitmap) -> Unit = { _, _ -> }) {
    val ref = shownBackdrop(item) ?: return
    var settled by remember(account) { mutableStateOf(item) }
    LaunchedEffect(account, ref) {
        if (heroBackdrop(settled) != ref) { delay(300); settled = item }
    }
    val selected = heroBackdrop(settled) ?: return
    val url = imageRefUrl(account.server, selected, 1920)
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
        // Not shown: animation label.
        Crossfade(shown, animationSpec = moving(Motion.hero), label = "Home backdrop") { painter ->
            if (painter != null) Image(painter, null, Modifier.fillMaxSize(), alignment = alignment, contentScale = ContentScale.Crop)
        }
        key(url) {
            AsyncImage(url, null, Modifier.fillMaxSize().alpha(0f), contentScale = ContentScale.Crop,
                onSuccess = { incoming = it.painter; previous = it.painter; runCatching { onPicture(url, it.result.image.toBitmap().asComposeImageBitmap()) } }, onError = { loading = false })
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
        // Not shown: animation label.
        Crossfade(bitmap, animationSpec = moving(240), label = "Resume frame") { loaded ->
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
                // Not shown: HTTP header name.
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
