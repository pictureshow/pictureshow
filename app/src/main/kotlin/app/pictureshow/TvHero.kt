/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import android.graphics.Bitmap
import android.os.Build
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositeShader
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.LinearGradientShader
import androidx.compose.ui.graphics.Shader
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import app.pictureshow.core.Account
import app.pictureshow.core.BlurHash
import app.pictureshow.core.HeroFacts
import app.pictureshow.core.ImageRef
import app.pictureshow.core.MediaItem
import app.pictureshow.core.blurHashFor
import app.pictureshow.core.heroBackdrop
import app.pictureshow.core.heroFacts
import app.pictureshow.core.heroLogo
import app.pictureshow.core.heroSummary
import app.pictureshow.core.imageRefUrl
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

/**
 * HOME-23: a BlurHash drawn small and scaled up; null for a malformed hash, so the caller keeps its tint.
 * Decoded once per hash and shared: a shelf recomposes its tiles as it scrolls, and a fresh bitmap per tile per pass was
 * main-thread decoding plus a new texture upload each time.
 */
@Composable
internal fun rememberBlurHash(hash: String?, width: Int = 32, height: Int = 18): ImageBitmap? = remember(hash, width, height) {
    hash?.let { blurHashBitmap(it, width, height) }
}

private const val BLURHASH_CACHE_ENTRIES = 256

/** A 32x18 placeholder is about 2 KB, so the whole cache stays near half a megabyte. */
private val blurHashBitmaps = android.util.LruCache<String, ImageBitmap>(BLURHASH_CACHE_ENTRIES)

private val malformedBlurHashes = android.util.LruCache<String, Boolean>(BLURHASH_CACHE_ENTRIES)

internal fun blurHashBitmap(hash: String, width: Int, height: Int): ImageBitmap? {
    val key = "$width:$height:$hash"
    blurHashBitmaps.get(key)?.let { return it }
    if (malformedBlurHashes.get(key) != null) return null
    val pixels = BlurHash.decode(hash, width, height)
    if (pixels == null) {
        malformedBlurHashes.put(key, true)
        return null
    }
    return Bitmap.createBitmap(pixels, width, height, Bitmap.Config.ARGB_8888).asImageBitmap().also { blurHashBitmaps.put(key, it) }
}

/**
 * A loading tile that is never flat grey: the item's own BlurHash when the server sent one, else a dim tint whose hue comes
 * from the item id, so neighbouring tiles differ and the shelf reads as artwork arriving rather than empty boxes.
 */
@Composable
internal fun ArtPlaceholder(item: MediaItem, ref: ImageRef?, modifier: Modifier = Modifier) {
    val blur = rememberBlurHash(ref?.let { blurHashFor(item, it) })
    // A playlist with no picture of its own is a list, not a title arriving: a quiet neutral surface, not a random hue
    // (judgement r6 item 9; a row of them read as arbitrary colour swatches).
    Box(modifier.background(if (item.type == "Playlist") PlaylistSurface else placeholderTint(item.id))) {
        if (blur != null) {
            Image(blur, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        }
    }
}

private val PlaylistSurface = Brush.linearGradient(listOf(Color(0xFF232A3A), Color(0xFF171C28)))

/** A dim, slightly coloured gradient seeded by [seed]; dark enough that white text on it stays readable. */
internal fun placeholderTint(seed: String): Brush {
    val hue = ((seed.hashCode() and 0x7FFFFFFF) % 360).toFloat()
    val top = Color.hsl(hue, 0.28f, 0.22f)
    val bottom = Color.hsl((hue + 24f) % 360f, 0.30f, 0.14f)
    return Brush.linearGradient(listOf(top, bottom))
}

/**
 * HOME-20: the full-bleed art behind the focused title. It crossfades when the title changes, draws the BlurHash first,
 * and fades into [background] on its left and bottom so text and shelves in front of it stay readable.
 * Every fade is paint alpha on the images themselves, never a layer alpha: a layer alpha below 1 renders the whole
 * screen-sized box offscreen, and allocating those per focus move crashed the TV emulator's renderer (OBSERVED leg 188).
 *
 * The hero is the largest blended area on Home, and TV GPUs are fill-bound there (Part R, projector framestats), so it
 * draws as few full-size layers as it can: when the incoming picture has loaded in time, it fades in over the outgoing
 * one held whole, so neither BlurHash is drawn and the scene never dips toward [background] halfway. A picture that
 * hasn't loaded in time fades through its BlurHash as before.
 */
@Composable
internal fun HeroBackdrop(item: MediaItem?, account: Account, background: Color, modifier: Modifier = Modifier) {
    val ref = item?.let(::heroBackdrop)
    val target = ref?.let { BackdropArt(it, blurHashFor(item, it)) }
    // Keyed on the image, not the item: a fresher copy of the same title must not fade its own picture out and in.
    var current by remember { mutableStateOf(target) }
    var previous by remember { mutableStateOf<BackdropArt?>(null) }
    val progress = remember { Animatable(1f) }
    // Pictures that have loaded, so a change can wait briefly for its picture instead of fading through a placeholder.
    val loaded = remember { mutableStateMapOf<ImageRef, Unit>() }
    var over by remember { mutableStateOf(false) }
    LaunchedEffect(target?.ref) {
        if (target?.ref != current?.ref) {
            // While focus travels the picture waits for it to rest, so a shelf crossed at key-repeat speed loads no
            // backdrops it would only throw away (each swap of a full-screen image crashed the TV emulator's renderer at
            // three moves a second, OBSERVED leg 188). The first picture comes at once.
            if (current != null) delay(BACKDROP_SETTLE_MILLIS)
            // Interrupted halfway, the change keeps whichever picture was the more visible as the outgoing one.
            if (previous == null || progress.value >= .5f) previous = current
            current = target
            over = false
            progress.snapTo(0f)
        }
        // A change runs to its end even when focus left before it finished and came back to its picture: otherwise the
        // hero would stay on the outgoing picture, or a blend of the two, under this title until the next change.
        if (progress.value < 1f) {
            val incoming = current
            if (previous != null && incoming != null && progress.value == 0f) {
                over = withTimeoutOrNull(BACKDROP_READY_MILLIS) { snapshotFlow { incoming.ref in loaded }.first { it } } != null
            }
            progress.animateTo(1f, tween(450))
            previous = null
            over = false
        }
    }
    Box(modifier.clearAndSetSemantics {}) {
        // One keyed loop, so the outgoing picture keeps its loaded state when it moves from current to previous.
        listOfNotNull(previous, current).forEach { art ->
            key(art.ref) {
                // A picture counts as loaded only while it is on screen: one that left and comes back loads again.
                DisposableEffect(Unit) { onDispose { loaded.remove(art.ref) } }
                val incoming = art === current
                BackdropImage(
                    art,
                    account,
                    alpha = when {
                        incoming -> progress.value
                        over -> 1f
                        else -> 1f - progress.value
                    },
                    // Over a whole outgoing picture the incoming one needs no placeholder under it.
                    placeholder = !(incoming && over),
                    onLoaded = { loaded[art.ref] = Unit }
                )
            }
        }
        HeroScrims(background)
    }
}

internal const val BACKDROP_SETTLE_MILLIS = 300L

/** How long a change waits for its picture before fading through the BlurHash instead. */
internal const val BACKDROP_READY_MILLIS = 700L

private data class BackdropArt(val ref: ImageRef, val blurHash: String?)

@Composable
private fun BackdropImage(art: BackdropArt, account: Account, alpha: Float, placeholder: Boolean, onLoaded: () -> Unit) {
    val blur = rememberBlurHash(art.blurHash)
    var loaded by remember { mutableStateOf(false) }
    val shown by animateFloatAsState(if (loaded) 1f else 0f, tween(300), label = "backdrop-load")
    // Under art that is loaded and fully opaque the placeholder can't be seen, and drawing it anyway is one more
    // screen-sized blend every frame on a TV GPU that is already the bottleneck on Home (Part R, projector framestats).
    if (placeholder && blur != null && alpha > 0f && (shown < 1f || alpha < 1f)) {
        Image(blur, contentDescription = null, contentScale = ContentScale.Crop, alpha = .7f * alpha, modifier = Modifier.fillMaxSize())
    }
    AsyncImage(
        model = heroImageRequest(imageRefUrl(account.server, art.ref, 1280, quality = 85)),
        contentDescription = null,
        contentScale = ContentScale.Crop,
        alignment = Alignment.TopCenter,
        alpha = shown * alpha,
        onSuccess = {
            loaded = true
            onLoaded()
        },
        modifier = Modifier.fillMaxSize()
    )
}

@Composable
private fun BoxScope.HeroScrims(background: Color) {
    // The left and bottom fades are one colour, so a single draw of the bottom fade composited over the left one is the
    // same picture as the two drawn in turn, at half the fill over the whole hero. Android's GPU renderer composes two
    // gradients in one shader from Android 9 (API 28, "Same type shaders inside ComposeShader" in the hardware
    // acceleration docs); before that, as on Fire OS 6, it draws them in turn.
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
        val brush = remember(background) { HeroScrimBrush(background) }
        Box(Modifier.matchParentSize().background(brush))
    } else {
        Box(Modifier.matchParentSize().background(Brush.horizontalGradient(*heroScrimLeft(background))))
        Box(Modifier.matchParentSize().background(Brush.verticalGradient(*heroScrimBottom(background))))
    }
}

private fun heroScrimLeft(background: Color) = arrayOf(0f to background, .38f to background.copy(alpha = .72f), .7f to Color.Transparent)

private fun heroScrimBottom(background: Color) = arrayOf(.45f to Color.Transparent, .82f to background.copy(alpha = .8f), 1f to background)

private class HeroScrimBrush(private val background: Color) : ShaderBrush() {
    override fun createShader(size: Size): Shader = CompositeShader(
        dst = heroScrimLeft(background).let { stops ->
            LinearGradientShader(Offset.Zero, Offset(size.width, 0f), stops.map { it.second }, stops.map { it.first })
        },
        src = heroScrimBottom(background).let { stops ->
            LinearGradientShader(Offset.Zero, Offset(0f, size.height), stops.map { it.second }, stops.map { it.first })
        },
        blendMode = BlendMode.SrcOver
    )

    override fun equals(other: Any?) = other is HeroScrimBrush && other.background == background

    override fun hashCode() = background.hashCode()
}

/**
 * Hero art loads as hardware bitmaps, Coil's default. Leg 188 tried ordinary bitmaps to stop a TV emulator renderer
 * crash and they did not stop it; on a device they cost twice: the pixels on the heap plus the texture the renderer
 * uploads and caches for every software bitmap it draws. On the rc42 projector (2 GB) Home grew from 147 to 347 MB PSS,
 * 90 MB of it graphics memory, while focus travelled (leg 190), and the low-memory killer took the app in the background.
 */
@Composable
internal fun heroImageRequest(url: String): ImageRequest {
    val context = LocalContext.current
    return remember(url) { ImageRequest.Builder(context).data(url).build() }
}

/** HOME-21: "S1 E1 · 2012 · 24m · TV-Y7 · ★ 6.4", without the end time, which [endsAtLabel] adds in its own style. */
internal fun heroFactsLine(facts: HeroFacts): String = listOfNotNull(
    facts.episodeCode,
    facts.year?.toString(),
    facts.runtime,
    facts.officialRating,
    facts.communityRating?.let(::communityRatingLabel)
).joinToString(" · ")

/** "Ends at 10:45 PM", or 22:45 when the device uses a 24-hour clock. */
@Composable
internal fun endsAtLabel(epochMillis: Long): String {
    val format = android.text.format.DateFormat.getTimeFormat(LocalContext.current)
    return "Ends at ${format.format(java.util.Date(epochMillis))}"
}

/**
 * The title block a hero shows: the logo when the server has one (the title text stands in until it loads, and stays the
 * spoken name), the facts line with when it would end, and a short summary.
 */
@Composable
internal fun HeroTitleBlock(
    item: MediaItem,
    account: Account,
    modifier: Modifier = Modifier,
    nowEpochMillis: Long = System.currentTimeMillis(),
    summaryLines: Int = 3,
    logoHeight: Dp = 72.dp,
    subtitle: String? = null,
    /** One line of smaller title type, for large font scales where every dp of height goes to the shelves. */
    compact: Boolean = false,
    /** The line under the facts; Home passes homeHeroSummary, which falls back to genres (HOME-28). */
    summary: String? = heroSummary(item),
    /** How many lines a title without a logo may take; Home keeps one so the summary is never pushed out. */
    titleMaxLines: Int = 2,
    /** False hides the facts line (Home: a bare "TV-14" with nothing else, HOME-28). */
    showFacts: Boolean = true
) {
    val facts = remember(item, nowEpochMillis / 60_000) { heroFacts(item, nowEpochMillis) }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        HeroLogoOrTitle(item, account, logoHeight, Modifier.testTag("home:hero:title"), compact = compact, maxLines = titleMaxLines)
        subtitle?.let {
            Text(it, style = MaterialTheme.typography.titleMedium, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        val line = heroFactsLine(facts)
        if (showFacts && (line.isNotEmpty() || facts.endsAtEpochMillis != null)) {
            Text(
                listOfNotNull(line.takeIf(String::isNotEmpty), facts.endsAtEpochMillis?.let { endsAtLabel(it) }).joinToString(" · "),
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                color = Color(0xFFE3E7F2),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.testTag("home:hero:facts")
            )
        }
        summary?.takeIf { summaryLines > 0 }?.let {
            Text(
                it,
                style = MaterialTheme.typography.bodyMedium,
                color = Color(0xFFC9CFDD),
                maxLines = summaryLines,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.testTag("home:hero:summary")
            )
        }
    }
}

/** The logo image when the title has one; the name in display type until it loads or when it fails. */
@Composable
internal fun HeroLogoOrTitle(
    item: MediaItem,
    account: Account,
    logoHeight: Dp,
    modifier: Modifier = Modifier,
    title: String = if (item.type == "Episode") item.seriesName ?: item.name else item.name,
    compact: Boolean = false,
    maxLines: Int = 2
) {
    val logo = heroLogo(item)
    var logoShown by remember(logo) { mutableStateOf(false) }
    Box(modifier.heightIn(min = if (logo != null) logoHeight else 0.dp), contentAlignment = Alignment.BottomStart) {
        Text(
            title,
            style = if (compact) MaterialTheme.typography.titleLarge else MaterialTheme.typography.displaySmall,
            fontWeight = FontWeight.SemiBold,
            color = Color.White,
            maxLines = if (compact) 1 else maxLines,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.alpha(if (logoShown) 0f else 1f).semantics { heading() }
        )
        if (logo != null) {
            AsyncImage(
                model = heroImageRequest(imageRefUrl(account.server, logo, 800)),
                contentDescription = null,
                contentScale = ContentScale.Fit,
                alignment = Alignment.BottomStart,
                onSuccess = { logoShown = true },
                onError = { logoShown = false },
                modifier = Modifier.widthIn(max = 420.dp).fillMaxWidth().height(logoHeight).clearAndSetSemantics {}
            )
        }
    }
}
