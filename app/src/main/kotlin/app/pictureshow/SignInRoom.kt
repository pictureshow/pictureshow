/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */

/** The room in front of the app: a drifting wall of posters behind choosing a server, signing in and choosing who watches. */
package app.pictureshow

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.pictureshow.core.AccountSnapshot
import app.pictureshow.core.AccountStore
import app.pictureshow.core.DiscoveredServer
import app.pictureshow.core.ProfileLockStore
import app.pictureshow.core.Server
import app.pictureshow.core.cardImage
import app.pictureshow.core.discoveredServerLabel
import app.pictureshow.core.imageRefUrl
import app.pictureshow.core.serverDisplayName
import app.pictureshow.core.tr
import app.pictureshow.ui.DarkLook
import app.pictureshow.ui.Loading
import app.pictureshow.ui.LocalLook
import app.pictureshow.ui.TouchLook
import app.pictureshow.ui.TvLook
import app.pictureshow.ui.TvType
import coil3.compose.AsyncImage
import kotlin.math.ceil

private const val WALL = .35f
private const val WALL_POSTERS = 12
private const val WALL_DRIFT_MS = 90_000

/** The app's own posters, of films that don't exist (spec/design/signin-wall). */
private val ownPosters = (1..WALL_POSTERS).map { "file:///android_asset/%02d.webp".format(java.util.Locale.ROOT, it) }

/**
 * Posters for the wall: the server's, out of the Home this device keeps for a viewer signed in there, else the app's own. A
 * viewer behind a PIN lends none, because whoever stands here hasn't typed it. Null until that is known.
 */
@Composable
private fun wallPosters(server: Server?): List<String>? {
    val posters by produceState<List<String>?>(null, server?.id, server?.url) {
        value = (if (server == null) null else serverPosters(server)) ?: ownPosters
    }
    return posters
}

private suspend fun serverPosters(server: Server): List<String>? {
    val koin = org.koin.mp.KoinPlatform.getKoinOrNull() ?: return null
    val home = koin.getOrNull<HomeKeep>() ?: return null
    val locks = koin.getOrNull<ProfileLockStore>()?.apply { load() }
    val viewer = koin.getOrNull<AccountStore>()?.load()?.privateStateOwners
        ?.firstOrNull { it.server.id == server.id && it.server.url == server.url && locks?.lock(it.key) == null } ?: return null
    return home.read(viewer)?.rows.orEmpty().flatMap { it.items }
        .filter { it.type == "Movie" || it.type == "Series" }
        .distinctBy { it.id }
        .mapNotNull { item -> cardImage(item, wide = false)?.let { imageRefUrl(server, it, 336) } }
        .take(WALL_POSTERS * 2)
        .takeIf { it.size >= WALL_POSTERS }
}

/** With less motion the wall stands still: the app's motion scale is 0 then, and an endless animation stops at its end. */
@Composable
private fun PosterWall(server: Server?, page: Color, poster: Dp, gap: Dp, radius: Dp, start: Dp) {
    val posters = wallPosters(server) ?: return
    val drift by rememberInfiniteTransition(label = "posters").animateFloat(
        0f,
        1f,
        infiniteRepeatable(tween(WALL_DRIFT_MS, easing = LinearEasing), RepeatMode.Reverse),
        label = "posters"
    )
    BoxWithConstraints(Modifier.fillMaxSize().background(page).clipToBounds().clearAndSetSemantics {}) {
        val tall = poster * 3 / 2
        val columns = ceil((maxWidth - start) / (poster + gap)).toInt() + 2
        val rows = ceil((maxHeight - start) / (tall + gap)).toInt() + 1
        Column(
            Modifier.wrapContentSize(Alignment.TopStart, unbounded = true).graphicsLayer {
                alpha = WALL
                // Posters never lie over each other, so each can be faded by itself instead of the whole wall in a buffer.
                compositingStrategy = CompositingStrategy.ModulateAlpha
                translationX = start.toPx() - (poster + gap).toPx() * .5f * drift
                translationY = start.toPx() - (tall + gap).toPx() * .8f * drift
            },
            verticalArrangement = Arrangement.spacedBy(gap)
        ) {
            repeat(rows) { row ->
                Row(
                    Modifier.offset(x = if (row % 2 == 0) 0.dp else -(poster + gap) / 2),
                    horizontalArrangement = Arrangement.spacedBy(gap)
                ) {
                    repeat(columns) { column ->
                        AsyncImage(
                            // Each row starts elsewhere, so no poster stands under itself.
                            model = posters[(row * 5 + column) % posters.size],
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.size(poster, tall).clip(RoundedCornerShape(radius))
                        )
                    }
                }
            }
        }
    }
}

/** Page colour from the side the words start on: [near] as far as [until] of the width, down to [far] at the other side. */
internal fun Modifier.sideShade(page: Color, near: Float, until: Float, far: Float) = drawWithCache {
    val stops = arrayOf(0f to page.copy(alpha = near), until to page.copy(alpha = near), 1f to page.copy(alpha = far))
    val rtl = layoutDirection == LayoutDirection.Rtl
    val brush = Brush.horizontalGradient(
        *stops,
        startX = if (rtl) size.width else 0f,
        endX = if (rtl) 0f else size.width
    )
    onDrawBehind { drawRect(brush) }
}

/**
 * On TV: the name of the app top left, the words on the left third. [wide] shades it all, for words on both sides. A page that
 * scrolls under a name of its own goes without the app's ([named] false).
 */
@Composable
internal fun TvRoom(
    server: Server?,
    modifier: Modifier = Modifier,
    wide: Boolean = false,
    named: Boolean = true,
    content: @Composable BoxScope.() -> Unit
) {
    Box(modifier.fillMaxSize()) {
        PosterWall(server, DarkLook.page, 110.dp, 12.dp, TvLook.pictureRadius, (-30).dp)
        Box(Modifier.fillMaxSize().sideShade(DarkLook.page, .85f, if (wide) .8f else .45f, if (wide) .6f else .2f))
        if (named) {
            androidx.tv.material3.Text(
                "Pictureshow",
                style = TvPageName,
                color = DarkLook.text,
                modifier = Modifier.padding(start = TvLook.marginBesideMenu, top = TvLook.marginTop).clearAndSetSemantics {}
            )
        }
        content()
    }
}

/** On a phone or tablet: the wall fades into the page under the name of the app, and the form stands on the page. */
@Composable
internal fun TouchRoom(title: String, server: Server?, onBack: (() -> Unit)? = null, content: @Composable ColumnScope.() -> Unit) {
    val look = LocalLook.current
    Box(Modifier.fillMaxSize()) {
        PosterWall(server, look.page, 104.dp, TouchLook.cardGap, TouchLook.pictureRadius, (-60).dp)
        // Dark words over pale posters need more of the page between them. A tall tablet has its form no lower than a phone.
        val light = look.page.luminance() > .5f
        Box(
            Modifier.fillMaxSize().drawWithCache {
                val solid = minOf(size.height * .62f, 560.dp.toPx())
                val brush = Brush.verticalGradient(
                    0f to look.page.copy(alpha = if (light) .3f else 0f),
                    .48f to look.page.copy(alpha = if (light) .75f else .55f),
                    1f to look.page,
                    endY = solid
                )
                onDrawBehind { drawRect(brush) }
            }
        )
        BoxWithConstraints(Modifier.fillMaxSize().safeDrawingPadding().imePadding(), contentAlignment = Alignment.TopCenter) {
            // The keyboard, a phone on its side or large letters take the air around the name, never the form.
            val air = (maxHeight - 480.dp).coerceIn(0.dp, 360.dp)
            Column(
                Modifier.widthIn(max = 480.dp).fillMaxSize().verticalScroll(rememberScrollState())
                    .padding(horizontal = touchMargin()).padding(bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Spacer(Modifier.height(if (onBack == null) air * .3f else maxOf(air * .3f, 48.dp)))
                Wordmark(Modifier.fillMaxWidth())
                Spacer(Modifier.height(air * .35f))
                Text(title, style = MaterialTheme.typography.titleLarge, modifier = Modifier.semantics { heading() })
                content()
            }
            if (onBack != null) {
                Box(Modifier.align(Alignment.TopStart).padding(start = touchMargin(), top = 4.dp)) { TouchBack(onBack, overArt = true) }
            }
        }
    }
}

/** As large as the drawing has it, and smaller where the letters or the window leave less room. */
@Composable
private fun Wordmark(modifier: Modifier) = BasicText(
    "Pictureshow",
    modifier.clearAndSetSemantics {},
    style = MaterialTheme.typography.displayLarge.copy(color = LocalLook.current.text, textAlign = TextAlign.Center),
    maxLines = 1,
    autoSize = TextAutoSize.StepBased(minFontSize = 24.sp, maxFontSize = 48.sp)
)

/** A sign-in code read across a room, in two halves; it shrinks rather than losing a figure. */
@Composable
internal fun CodeFigures(code: String, color: Color, modifier: Modifier = Modifier, style: TextStyle = TvType.code) = BasicText(
    spacedCode(code),
    modifier,
    style = style.copy(color = color),
    maxLines = 1,
    softWrap = false,
    autoSize = TextAutoSize.StepBased(minFontSize = 24.sp, maxFontSize = style.fontSize)
)

/** "123456" as "123 456": the way people read it out. Any other length stays as it came. */
internal fun spacedCode(code: String) = if (code.length == 6) code.take(3) + " " + code.drop(3) else code

/**
 * Something on its way, as the shape it will have: nothing for a moment, then the panel colour with a slow light over it.
 * [spoken] tells a screen reader what is being waited for.
 */
@Composable
internal fun LoadingShape(modifier: Modifier, radius: Dp, spoken: String? = null) {
    val look = LocalLook.current
    val shown by produceState(false) {
        kotlinx.coroutines.delay(Loading.delay.toLong())
        value = true
    }
    val sweep by rememberInfiniteTransition(label = "loading")
        .animateFloat(0f, 1f, infiniteRepeatable(tween(Loading.sweep, easing = LinearEasing)), label = "loading")
    val shape = remember(radius) { RoundedCornerShape(radius) }
    val speech = if (spoken == null) {
        Modifier.clearAndSetSemantics {}
    } else {
        Modifier.semantics {
            contentDescription = spoken
            liveRegion = LiveRegionMode.Polite
        }
    }
    Box(
        modifier.then(speech).clip(shape).drawWithCache {
            onDrawBehind {
                if (!shown) return@onDrawBehind
                drawRect(look.panel)
                // At either end the light is outside the shape, which is also where it stops with less motion.
                val middle = size.width * (sweep * 2f - .5f)
                drawRect(
                    Brush.horizontalGradient(
                        listOf(look.raised.copy(alpha = 0f), look.raised, look.raised.copy(alpha = 0f)),
                        startX = middle - size.width / 2,
                        endX = middle + size.width / 2
                    )
                )
            }
        }
    )
}

/** These pages fill the window themselves, posters behind the clock included. */
internal fun isSignInRoute(route: String?) =
    route == "servers" || route?.startsWith("login?") == true || route?.startsWith("quick?") == true

/** "Custom headers", and how many are set. */
internal fun customHeadersTitle(count: Int) =
    if (count == 0) tr("Custom headers") else tr("Custom headers ({count})", "count" to count.toString())

/** A server used before on two lines: its name, or Jellyfin when nobody named it, and its address as people type it. */
internal fun usedServerLines(snapshot: AccountSnapshot, server: Server): Pair<String, String> =
    (snapshot.serverDisplayName(server) ?: "Jellyfin") to server.url.substringAfter("://").trimEnd('/')

/** A found server on two lines: its name, or what it is when nobody named it, and its address (AUTH-22). */
internal fun foundServerLines(server: DiscoveredServer, all: List<DiscoveredServer>): Pair<String, String> {
    val label = discoveredServerLabel(server, all)
    return if (" · " in label) {
        label.substringBeforeLast(" · ") to label.substringAfterLast(" · ")
    } else {
        tr("Jellyfin on this network") to label
    }
}

/** Two boxes of a rack, each with its light. */
internal val ServerGlyph: ImageVector = ImageVector.Builder("server", 24.dp, 24.dp, 24f, 24f).apply {
    path(stroke = SolidColor(Color.White), strokeLineWidth = 2f, strokeLineJoin = StrokeJoin.Round) {
        for (top in listOf(4f, 14f)) {
            moveTo(4f, top)
            lineTo(20f, top)
            lineTo(20f, top + 6f)
            lineTo(4f, top + 6f)
            close()
        }
    }
    path(stroke = SolidColor(Color.White), strokeLineWidth = 2f, strokeLineCap = StrokeCap.Round) {
        for (middle in listOf(7f, 17f)) {
            moveTo(7.5f, middle)
            lineTo(7.6f, middle)
        }
    }
}.build()

internal val KeyboardGlyph: ImageVector = ImageVector.Builder("keyboard", 24.dp, 24.dp, 24f, 24f).apply {
    path(stroke = SolidColor(Color.White), strokeLineWidth = 2f, strokeLineJoin = StrokeJoin.Round) {
        moveTo(3f, 6f)
        lineTo(21f, 6f)
        lineTo(21f, 18f)
        lineTo(3f, 18f)
        close()
    }
    path(stroke = SolidColor(Color.White), strokeLineWidth = 2f, strokeLineCap = StrokeCap.Round) {
        for (key in listOf(7f, 10.33f, 13.67f, 17f)) {
            moveTo(key - .05f, 10f)
            lineTo(key + .05f, 10f)
        }
        moveTo(9f, 14f)
        lineTo(15f, 14f)
    }
}.build()
