/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.desktop

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.unit.Density
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import app.pictureshow.core.Account
import app.pictureshow.core.MediaItem
import app.pictureshow.core.imageRefUrl
import app.pictureshow.ui.*
import app.pictureshow.ui.look.sizeOf
import coil3.SingletonImageLoader
import coil3.compose.LocalPlatformContext
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.toBitmap
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** How far the side menu reaches into the window; a page's picture runs on under it. */
internal val LocalMenuWidth = staticCompositionLocalOf { 0.dp }

/** Over the whole window, the side menu's strip too, while the page's words stay beside the menu. */
internal fun Modifier.underMenu(menu: Dp): Modifier = layout { measurable, limits ->
    val more = menu.roundToPx()
    val placed = measurable.measure(limits.copy(minWidth = limits.maxWidth + more, maxWidth = limits.maxWidth + more))
    layout(limits.maxWidth, placed.height) { placed.place(-more, 0) }
}

/** On a window of another shape than the picture faces sit high, so it is cut from the bottom first. */
internal val PictureAlignment = BiasAlignment(0f, -.6f)

/**
 * The picture that is the page: as large as the window, darkened toward the page's colour from the left as far as the words
 * reach, down to the rows, and under the window's own buttons. How much on the left follows the picture ([neededShade]).
 * It stands still while the rows scroll over it and darkens as they do: [covered] is 0 to 1 of [underRows].
 */
@Composable
internal fun DesktopPagePicture(account: Account, item: MediaItem, bottom: List<Pair<Float, Float>>, words: Rect, modifier: Modifier = Modifier, underRows: Float = Shade.titleUnderRows, covered: () -> Float) {
    val page = LocalLook.current.page
    val text = LocalLook.current.text
    var window by remember { mutableStateOf(IntSize.Zero) }
    var picture by remember { mutableStateOf<Pair<String, ImageBitmap>?>(null) }
    val strength = remember { Animatable(Shade.leftMaximum) }
    val still = LocalLessMotion.current
    LaunchedEffect(picture?.first, window, words, page) {
        val (url, image) = picture ?: return@LaunchedEffect
        if (window == IntSize.Zero) return@LaunchedEffect
        val key = "$url ${page.toArgb()} $words ${window.width / 80} ${window.height / 80}"
        val need = needs[key] ?: withContext(Dispatchers.Default) { runCatching { neededShade(behind(image, window, words), page, text) }.getOrDefault(Shade.leftMaximum) }.also { if (needs.size > 200) needs.clear(); needs[key] = it }
        if (still) strength.snapTo(need) else strength.animateTo(need, tween(Motion.hero))
    }
    Box(modifier.fillMaxSize().underMenu(LocalMenuWidth.current)) {
        DesktopHomeBackdrop(account, item, Modifier.fillMaxSize(), PictureAlignment) { url, image -> picture = url to image }
        Canvas(Modifier.fillMaxSize()) {
            window = IntSize(size.width.roundToInt(), size.height.roundToInt())
            fun ground(alpha: Float) = page.copy(alpha = alpha)
            val end = (words.right / size.width).coerceIn(.05f, 1f)
            val gone = end + Shade.leftFade
            val span = maxOf(1f, gone)
            drawRect(Brush.horizontalGradient(0f to ground(Shade.leftEdge), end / span to ground(strength.value), gone / span to ground(0f), endX = size.width * span))
            drawRect(Brush.verticalGradient(*bottom.map { it.first to ground(it.second) }.toTypedArray()))
            val across = size.width * .4f
            val down = size.height * .3f
            scale(1f, down / across, Offset(size.width, 0f)) {
                drawCircle(Brush.radialGradient(0f to ground(Shade.clock), .35f to ground(Shade.clock), 1f to ground(0f), center = Offset(size.width, 0f), radius = across), across, Offset(size.width, 0f))
            }
            drawRect(ground(covered().coerceIn(0f, 1f) * underRows))
        }
    }
}

/** What scrolls up fades out before the strip with Back and the window's own buttons, and the picture behind it stays. */
internal fun Modifier.fadeUnderHeader(list: LazyListState): Modifier {
    fun gone(scope: Density) = with(scope) { if (list.firstVisibleItemIndex > 0) 1f else (list.firstVisibleItemScrollOffset / 32.dp.toPx()).coerceAtMost(1f) }
    return graphicsLayer { compositingStrategy = if (gone(this) > 0f) CompositingStrategy.Offscreen else CompositingStrategy.Auto }.drawWithContent {
        drawContent()
        val much = gone(this)
        if (much > 0f) drawRect(Brush.verticalGradient(0f to Color.Black.copy(alpha = 1f - much), .7f to Color.Black.copy(alpha = 1f - much), 1f to Color.Black, endY = (HEADER_HEIGHT + 16.dp).toPx()), blendMode = BlendMode.DstIn)
    }
}

private val needs = ConcurrentHashMap<String, Float>()

/** What of [image] lies behind the right half of [words] once it fills a [window], cut as [PictureAlignment] cuts it. */
private fun behind(image: ImageBitmap, window: IntSize, words: Rect): IntArray {
    val scale = maxOf(window.width / image.width.toFloat(), window.height / image.height.toFloat())
    val left = (image.width * scale - window.width) / 2f
    val top = (image.height * scale - window.height) * (1f + PictureAlignment.verticalBias) / 2f
    fun across(x: Float) = ((x + left) / scale).roundToInt().coerceIn(0, image.width - 1)
    fun down(y: Float) = ((y + top) / scale).roundToInt().coerceIn(0, image.height - 1)
    val from = across(words.center.x); val to = across(words.right); val first = down(words.top); val last = down(words.bottom)
    if (to <= from || last <= first) return IntArray(0)
    val wide = to - from; val high = last - first
    val all = IntArray(wide * high)
    image.readPixels(all, from, first, wide, high)
    // Every few pixels say as much as all of them.
    val step = maxOf(1, wide / 60)
    return (0 until high step step).flatMap { y -> (0 until wide step step).map { x -> all[y * wide + x] } }.toIntArray()
}

/** Dark letters on a half-covered picture read worse than white ones at the same contrast, so a light page asks for more and may take more. */
private const val LIGHT_PAGE_CONTRAST = 7f
private const val LIGHT_PAGE_MAXIMUM = .84f

/** The least page colour that keeps [text] at [Shade.minimumTextContrast] ([LIGHT_PAGE_CONTRAST] on a light page) against the worst fiftieth of [pixels], between the look's two limits. */
internal fun neededShade(pixels: IntArray, page: Color, text: Color): Float {
    if (pixels.isEmpty()) return Shade.leftMaximum
    val words = text.luminance() + .05f
    val lightWords = text.luminance() > page.luminance()
    val lit = pixels.map { it to Color(it or 0xFF000000.toInt()).luminance() }
    val worst = (if (lightWords) lit.sortedByDescending { it.second } else lit.sortedBy { it.second }).take((pixels.size / 50).coerceAtLeast(1)).map { Color(it.first or 0xFF000000.toInt()) }
    val contrast = if (lightWords) Shade.minimumTextContrast else LIGHT_PAGE_CONTRAST
    val most = if (lightWords) Shade.leftMaximum else LIGHT_PAGE_MAXIMUM
    var strength = Shade.leftMinimum
    while (strength < most) {
        val behind = worst.map { page.copy(alpha = strength).compositeOver(it).luminance() }.average().toFloat() + .05f
        if ((if (lightWords) words / behind else behind / words) >= contrast) return strength
        strength += .01f
    }
    return most
}

/** A title's own lettering without the empty edge many files have, and how much of it is near white. */
private class Lettering(val image: ImageBitmap, val pale: Float, val light: Float)
private val letterings = object : LinkedHashMap<String, Lettering>(32, .75f, true) {
    override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Lettering>) = size > 32
}

private fun lettering(source: ImageBitmap): Lettering? {
    val w = source.width; val h = source.height
    val all = IntArray(w * h).also { source.readPixels(it) }
    var left = w; var right = -1; var top = h; var bottom = -1
    var light = 0.0; var weight = 0.0
    for (y in 0 until h) for (x in 0 until w) {
        val pixel = all[y * w + x]
        val alpha = pixel ushr 24
        if (alpha < 8) continue
        if (x < left) left = x; if (x > right) right = x; if (y < top) top = y; if (y > bottom) bottom = y
        if (x % 4 == 0 && y % 4 == 0) { light += alpha / 255.0 * Color(pixel or 0xFF000000.toInt()).luminance(); weight += alpha / 255.0 }
    }
    if (right < 0) return null
    val cut = ImageBitmap(right - left + 1, bottom - top + 1)
    androidx.compose.ui.graphics.Canvas(cut).drawImage(source, Offset(-left.toFloat(), -top.toFloat()), Paint())
    return Lettering(cut, paleLettering(cut), if (weight > 0) (light / weight).toFloat() else 0f)
}

/** Under this a logo can't be read on the page's colour, and the title is set in type instead. */
private const val LOGO_CONTRAST = 3f

/**
 * A title in its own lettering, every one the same area so a tall one and a long one weigh the same; in type when it has
 * none, or none that can be read here. Nothing shows until that is known, so one never flashes before the other.
 */
@Composable
internal fun DesktopTitleArt(account: Account, item: MediaItem, name: String, modifier: Modifier = Modifier, alignment: Alignment = Alignment.BottomStart) {
    val url = shownLogo(item)?.let { imageRefUrl(account.server, it, 800) }
    val context = LocalPlatformContext.current
    val kept = url?.let { synchronized(letterings) { letterings[it] } }
    var art by remember(url) { mutableStateOf(kept) }
    var known by remember(url) { mutableStateOf(url == null || kept != null) }
    if (url != null) LaunchedEffect(url) {
        if (art == null) try {
            val loaded = SingletonImageLoader.get(context).execute(ImageRequest.Builder(context).data(url).build()) as? SuccessResult
            art = loaded?.let { withContext(Dispatchers.Default) { lettering(it.image.toBitmap().asComposeImageBitmap()) } }?.also { synchronized(letterings) { letterings[url] = it } }
        } catch (e: CancellationException) { throw e } catch (_: Exception) { }
        known = true
    }
    val page = LocalLook.current.page
    val tint = LocalLook.current.text
    val light = LocalDesktopLight.current
    val shown = art?.takeIf { l ->
        val drawing = l.light + .05f; val paper = page.luminance() + .05f
        light && l.pale > PALE_ALL || maxOf(drawing, paper) / minOf(drawing, paper) >= LOGO_CONTRAST
    }
    Box(modifier.clearAndSetSemantics { contentDescription = name; heading() }, contentAlignment = alignment) {
        if (shown != null) Image(shown.image, null, Modifier.size(WideLook.logo.sizeOf(shown.image.width.toFloat(), shown.image.height.toFloat())), contentScale = ContentScale.Fit,
            filterQuality = FilterQuality.High, colorFilter = ColorFilter.tint(tint).takeIf { light && shown.pale > PALE_ALL })
        else if (known) Text(name, Modifier.fillMaxWidth(), style = titleStyle(WideSizes), textAlign = if (alignment == Alignment.BottomCenter) androidx.compose.ui.text.style.TextAlign.Center else null, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}
