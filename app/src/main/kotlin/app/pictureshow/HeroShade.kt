/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import android.content.Context
import android.graphics.Bitmap
import androidx.collection.LruCache
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.core.graphics.createBitmap
import app.pictureshow.ui.DarkLook
import app.pictureshow.ui.Motion
import app.pictureshow.ui.Shade
import coil3.SingletonImageLoader
import coil3.request.CachePolicy
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.allowHardware
import coil3.size.Scale
import coil3.toBitmap
import kotlin.math.ceil
import kotlin.math.roundToInt
import kotlin.math.sqrt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** A 16:9 picture on a 16:9 screen; on another shape faces sit high, so it is cut from the bottom first. */
internal val BackdropAlignment = BiasAlignment(0f, -.6f)

/**
 * What a full-screen picture is darkened with, always toward the page colour: from the left as far as the text reaches,
 * down to the rows, and under the clock. The left strength follows the picture ([pictureShade]), the rest is fixed.
 * Positions are shares of the screen; [text] is the box the words stand in (left, top, right, bottom).
 */
internal enum class HeroShade(val bottom: List<Pair<Float, Float>>, val text: FloatArray) {
    HOME(Shade.bottomHome, floatArrayOf(.1f, .218f, .517f, .435f)),
    TITLE(Shade.bottomTitle, floatArrayOf(.05f, .455f, .467f, .778f)),
    SHOW(Shade.bottomShow, floatArrayOf(.05f, .2f, .467f, .45f)),

    /** A title page whose name, written out, runs past [TITLE]'s words. */
    LONG_TITLE(Shade.bottomTitle, floatArrayOf(.05f, .455f, .675f, .778f)),

    /** A tablet on its side, whose words end at the middle of the page ([TOUCH_SIDEWAYS_END]). */
    SIDEWAYS(Shade.bottomTitle, floatArrayOf(.02f, .33f, .5f, .74f));

    /** Below this the page colour is whole and the picture need not be drawn. */
    val solidFrom: Float = bottom.first { it.second >= 1f }.first
}

private const val MASK_WIDTH = 160
private const val MASK_HEIGHT = 90

/** Strengths a hundredth or two apart look the same; whole steps keep the masks few enough to hold. */
private const val SHADE_STEP = .03f

private const val SHADE_STEPS = 12

/** Every mask there is, 14 KB each. */
private val masks = LruCache<Int, ImageBitmap>(HeroShade.entries.size * (SHADE_STEPS + 1))

internal fun shadeSteps(strength: Float): Int = ceil((strength - Shade.leftMinimum) / SHADE_STEP - .001f).toInt().coerceIn(0, SHADE_STEPS)

private fun ramp(stops: List<Pair<Float, Float>>, at: Float): Float {
    if (at <= stops.first().first) return stops.first().second
    for (i in 1 until stops.size) {
        val (from, a) = stops[i - 1]
        val (to, b) = stops[i]
        if (at <= to) return a + (b - a) * (at - from) / (to - from)
    }
    return stops.last().second
}

private fun maskKey(kind: HeroShade, steps: Int) = kind.ordinal * 100 + steps

/**
 * One small mask for all three, so a TV blends one full-screen layer over the picture rather than three: how much page
 * colour covers the picture at each point, with the strength of [steps] at the end of the text. Built off the main thread.
 */
private fun buildMask(kind: HeroShade, steps: Int) {
    if (masks[maskKey(kind, steps)] != null) return
    val strength = Shade.leftMinimum + steps * SHADE_STEP
    val end = kind.text[2]
    val leftStops = listOf(0f to Shade.leftEdge, end to strength, end + Shade.leftFade to 0f)
    val cornerStops = listOf(.35f to Shade.clock, 1f to 0f)
    val open = FloatArray(MASK_WIDTH) { 1f - ramp(leftStops, (it + .5f) / MASK_WIDTH) }
    val pixels = IntArray(MASK_WIDTH * MASK_HEIGHT)
    for (row in 0 until MASK_HEIGHT) {
        val y = (row + .5f) / MASK_HEIGHT
        val above = 1f - ramp(kind.bottom, y)
        val dy = y / .3f
        for (column in 0 until MASK_WIDTH) {
            val dx = (1f - (column + .5f) / MASK_WIDTH) / .4f
            val away = sqrt(dx * dx + dy * dy)
            val clear = if (away >= 1f) 1f else 1f - ramp(cornerStops, away)
            pixels[row * MASK_WIDTH + column] = ((1f - open[column] * above * clear) * 255f).roundToInt() shl 24
        }
    }
    val bitmap = createBitmap(MASK_WIDTH, MASK_HEIGHT, Bitmap.Config.ALPHA_8)
    bitmap.setPixels(pixels, 0, MASK_WIDTH, 0, 0, MASK_WIDTH, MASK_HEIGHT)
    masks.put(maskKey(kind, steps), bitmap.asImageBitmap())
}

/** Has the mask every page starts with ready before the first one draws. */
internal fun warmShades(scope: CoroutineScope) {
    scope.launch(Dispatchers.Default) { HeroShade.entries.forEach { buildMask(it, SHADE_STEPS) } }
}

private const val SAMPLE_WIDTH = 96
private const val SAMPLE_HEIGHT = 54

private fun linear(channel: Int): Double {
    val v = channel / 255.0
    return if (v <= .04045) v / 12.92 else Math.pow((v + .055) / 1.055, 2.4)
}

private fun luminance(r: Int, g: Int, b: Int) = .2126 * linear(r) + .7152 * linear(g) + .0722 * linear(b)

/**
 * The least page colour that keeps [DarkLook]'s text at [Shade.minimumTextContrast] against the worst fiftieth of
 * [pixels], so white letters painted in a picture count though most of it is dark, held between the look's two limits.
 */
internal fun neededShade(pixels: IntArray, page: Int = DarkLook.page.toArgb(), text: Int = DarkLook.text.toArgb()): Float {
    if (pixels.isEmpty()) return Shade.leftMaximum
    fun channel(argb: Int, shift: Int) = argb shr shift and 0xFF
    fun light(argb: Int) = luminance(channel(argb, 16), channel(argb, 8), channel(argb, 0))
    val words = light(text) + .05
    // Light words are lost in the brightest of the picture, dark ones (the light theme) in the darkest.
    val lightWords = words > light(page) + .05
    val worst = (if (lightWords) pixels.sortedByDescending(::light) else pixels.sortedBy(::light)).take((pixels.size / 50).coerceAtLeast(1))
    var strength = Shade.leftMinimum
    while (strength < Shade.leftMaximum) {
        fun mixed(argb: Int, shift: Int) = (channel(argb, shift) * (1 - strength) + channel(page, shift) * strength).roundToInt()
        val behind = worst.sumOf { luminance(mixed(it, 16), mixed(it, 8), mixed(it, 0)) } / worst.size + .05
        if ((if (lightWords) words / behind else behind / words) >= Shade.minimumTextContrast) return strength
        strength += .01f
    }
    return Shade.leftMaximum
}

private val shades = LruCache<String, Float>(128)

private fun shadeKey(kind: HeroShade, page: Color, url: String, aspect: Float) =
    "${kind.ordinal}:${page.toArgb()}:${(aspect * 100).roundToInt()}:$url"

/**
 * Where [box] (shares of the screen) lies in a picture of the shape [picture], cut to a screen of the shape [screen] as
 * [BackdropAlignment] cuts it.
 */
internal fun boxInPicture(box: FloatArray, picture: Float, screen: Float): FloatArray {
    val across = (screen / picture).coerceAtMost(1f)
    val down = (picture / screen).coerceAtMost(1f)
    val x = (1f - across) / 2f
    val y = (1f - down) * (1f + BackdropAlignment.verticalBias) / 2f
    return floatArrayOf(x + box[0] * across, y + box[1] * down, x + box[2] * across, y + box[3] * down)
}

/** [neededShade] of the picture at [url], read from a small copy of it off the main thread; null when it can't be read. */
private suspend fun pictureShade(context: Context, url: String, kind: HeroShade, page: Color, text: Color, aspect: Float): Float? {
    val key = shadeKey(kind, page, url, aspect)
    shades[key]?.let { return it }
    // The small copy stays out of the memory cache, where it would take the full picture's place.
    val request = ImageRequest.Builder(context).data(url).size(SAMPLE_WIDTH, SAMPLE_HEIGHT).scale(Scale.FILL).allowHardware(false)
        .memoryCachePolicy(CachePolicy.DISABLED).build()
    val image = (SingletonImageLoader.get(context).execute(request) as? SuccessResult)?.image ?: return null
    return withContext(Dispatchers.Default) {
        val bitmap = image.toBitmap()
        val (l, t, r, b) = boxInPicture(kind.text, bitmap.width / bitmap.height.toFloat(), aspect)
        val left = (bitmap.width * (l + r) / 2).toInt()
        val top = (bitmap.height * t).toInt()
        val width = (bitmap.width * r).toInt() - left
        val height = (bitmap.height * b).toInt() - top
        if (width <= 0 || height <= 0) return@withContext null
        val pixels = IntArray(width * height)
        bitmap.getPixels(pixels, 0, width, left, top, width, height)
        neededShade(pixels, page.toArgb(), text.toArgb()).also { shades.put(key, it) }
    }
}

/**
 * The shade over the picture at [url]; it moves to that picture's own strength once the picture has [arrived]. A TV of
 * 2 GB or less keeps the strongest one: measuring means decoding each picture a second time.
 */
@Composable
internal fun BoxScope.PictureShade(
    kind: HeroShade,
    url: String?,
    arrived: Boolean,
    background: Color,
    text: Color = DarkLook.text,
    /** The screen's shape, width by height; a TV's unless said. */
    aspect: Float = 16f / 9f
) {
    val context = LocalContext.current
    val strength = remember { Animatable(url?.let { shades[shadeKey(kind, background, it, aspect)] } ?: Shade.leftMaximum) }
    var placed by remember { mutableStateOf(false) }
    val fixed = remember(context) { lowEndDevice(context) }
    var built by remember(kind) { mutableStateOf(masks[maskKey(kind, shadeSteps(strength.value))] != null) }
    LaunchedEffect(url, arrived, aspect, kind) {
        if (!built) {
            withContext(Dispatchers.Default) { buildMask(kind, shadeSteps(strength.value)) }
            built = true
        }
        if (fixed || url == null || !arrived) return@LaunchedEffect
        val target = pictureShade(context, url, kind, background, text, aspect) ?: Shade.leftMaximum
        // Every step on the way there, so no frame has to build one.
        val from = shadeSteps(strength.value)
        val to = shadeSteps(target)
        withContext(Dispatchers.Default) { for (steps in minOf(from, to)..maxOf(from, to)) buildMask(kind, steps) }
        if (placed) strength.animateTo(target, tween(Motion.hero)) else strength.snapTo(target)
        placed = true
    }
    val tint = remember(background) { ColorFilter.tint(background) }
    Canvas(Modifier.matchParentSize()) {
        val mask = if (built) masks[maskKey(kind, shadeSteps(strength.value))] else null
        if (mask == null) {
            // The moment before the first mask is there: as dark as the text needs, everywhere.
            drawRect(background, alpha = Shade.leftMaximum)
            return@Canvas
        }
        // The last row the mask covers is solid page colour, and so is everything under it.
        clipRect(bottom = ceil(size.height * kind.solidFrom)) {
            drawImage(
                mask,
                dstOffset = IntOffset.Zero,
                dstSize = IntSize(size.width.toInt(), size.height.toInt()),
                colorFilter = tint,
                filterQuality = FilterQuality.Low
            )
        }
        if (kind.solidFrom < 1f) drawRect(background, Offset(0f, ceil(size.height * kind.solidFrom)))
    }
}
