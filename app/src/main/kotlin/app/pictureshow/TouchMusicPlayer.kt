/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.pictureshow.core.MediaItem
import app.pictureshow.core.music.ArtistRole
import kotlin.coroutines.cancellation.CancellationException
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * The player over the app: how far it stands open, how far its queue does, and where the bar's cover is, which the
 * player's cover grows out of. The bar and the player are one thing at two sizes, so a drag on either moves both.
 */
@Stable
internal class MusicPlayerSheet(private val scope: CoroutineScope, open: Boolean = false) {
    var wanted by mutableStateOf(open)
        private set
    private val openness = Animatable(if (open) 1f else 0f)
    private val queueness = Animatable(0f)

    /** 0 is the bar, 1 is the whole screen. */
    val open: Float get() = openness.value.coerceIn(0f, 1f)

    /** 0 is the foot of the player, 1 is the queue drawn up over it. */
    val queue: Float get() = queueness.value.coerceIn(0f, 1f)
    var bar by mutableStateOf<Rect?>(null)
    var barCover by mutableStateOf<Rect?>(null)
    var height by mutableStateOf(1f)
    private var job: Job? = null

    private fun run(block: suspend () -> Unit) {
        job?.cancel()
        job = scope.launch { block() }
    }

    fun open(velocity: Float = 0f) {
        wanted = true
        run { openness.settle(1f, velocity) }
    }

    fun close(velocity: Float = 0f) {
        wanted = false
        run {
            openness.settle(0f, velocity)
            queueness.snapTo(0f)
        }
    }

    /** Nothing left to show, or it isn't this screen's to show any more: gone at once. */
    fun drop() {
        wanted = false
        run {
            openness.snapTo(0f)
            queueness.snapTo(0f)
        }
    }

    fun showQueue(velocity: Float = 0f) = run { queueness.settle(1f, velocity) }

    fun hideQueue(velocity: Float = 0f) = run { queueness.settle(0f, velocity) }

    /** A finger on the player: down puts it away, up brings the queue, and an open queue comes down before the player. */
    fun drag(by: Float, queue: Boolean = true) = run {
        val travel = height * QUEUE_TRAVEL
        if (queueness.value > 0f || by < 0f && openness.value >= 1f && queue) {
            queueness.snapTo((queueness.value - by / travel).coerceIn(0f, 1f))
        } else {
            openness.snapTo((openness.value - by / height).coerceIn(0f, 1f))
        }
    }

    fun dragQueue(by: Float) = run { queueness.snapTo((queueness.value - by / (height * QUEUE_TRAVEL)).coerceIn(0f, 1f)) }

    fun settle(velocity: Float) {
        if (queueness.value > 0f && openness.value >= 1f) return settleQueue(velocity)
        val up = if (kotlin.math.abs(velocity) > FLING) velocity < 0 else openness.value > if (wanted) 0.78f else 0.22f
        if (up) open(-velocity / height) else close(-velocity / height)
    }

    fun settleQueue(velocity: Float) {
        val up = if (kotlin.math.abs(velocity) > FLING) velocity < 0 else queueness.value > 0.5f
        val speed = -velocity / (height * QUEUE_TRAVEL)
        if (up) showQueue(speed) else hideQueue(speed)
    }

    fun pullBack(progress: Float) = run {
        if (queueness.value > 0f) queueness.snapTo(1f - progress * 0.2f) else openness.snapTo(1f - progress * 0.14f)
    }

    private suspend fun Animatable<Float, *>.settle(target: Float, velocity: Float) {
        if (velocity == 0f) {
            animateTo(target, tween(SETTLE_MILLIS, easing = FastOutSlowInEasing))
        } else {
            animateTo(target, spring(Spring.DampingRatioNoBouncy, Spring.StiffnessMediumLow), velocity)
        }
    }

    private companion object {
        const val SETTLE_MILLIS = 360
        const val FLING = 900f
        const val QUEUE_TRAVEL = 0.66f
    }
}

@Composable
internal fun rememberMusicPlayerSheet(): MusicPlayerSheet {
    val scope = rememberCoroutineScope()
    var open by rememberSaveable { mutableStateOf(false) }
    val sheet = remember { MusicPlayerSheet(scope, open) }
    LaunchedEffect(sheet.wanted) { open = sheet.wanted }
    return sheet
}

/** Where the song is, read a few times a second while it plays. */
@Composable
internal fun rememberMusicPosition(host: MusicHost, entry: String, playing: Boolean): State<Pair<Long, Long?>> =
    produceState(host.positionMs() to host.durationMs(), entry, playing) {
        while (true) {
            value = host.positionMs() to host.durationMs()
            delay(if (playing) 250 else 500)
        }
    }

/** The playing song, above the navigation on every page. A tap or a pull up opens the player. */
@Composable
internal fun TouchMusicBar(host: MusicHost, sheet: MusicPlayerSheet? = null, onOpen: () -> Unit) {
    val ui by host.state.collectAsStateWithLifecycle()
    val row = ui.current ?: return
    val position by rememberMusicPosition(host, row.entry, ui.isPlaying)
    val casting = host.castDestination()
    val line = MaterialTheme.colorScheme.primary
    val rest = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.16f)
    Row(
        Modifier.fillMaxWidth().onGloballyPositioned { sheet?.bar = it.boundsInWindow() }
            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
            .drawWithContent {
                drawContent()
                val (at, total) = position
                val done = if (total != null && total > 0) (at.toFloat() / total).coerceIn(0f, 1f) else 0f
                drawRect(rest, size = Size(size.width, 2.dp.toPx()))
                drawRect(line, size = Size(size.width * done, 2.dp.toPx()))
            }
            .then(
                if (sheet == null) {
                    Modifier
                } else {
                    Modifier.draggable(
                        rememberDraggableState { sheet.drag(it, queue = false) },
                        Orientation.Vertical,
                        onDragStopped = { sheet.settle(it) }
                    )
                }
            )
            .clickable(onClickLabel = "Open Now playing", onClick = onOpen)
            .testTag("music:bar").padding(start = 12.dp, end = 4.dp, top = 8.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        MusicCover(
            row.track.artUrl,
            row.track.albumId ?: row.track.id,
            null,
            Modifier.size(44.dp).onGloballyPositioned { sheet?.barCover = it.boundsInWindow() }
                .graphicsLayer { alpha = if ((sheet?.open ?: 0f) > 0f) 0f else 1f }
        )
        Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
            Text(
                row.track.title,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium
            )
            row.track.artist?.takeIf(String::isNotBlank)?.let {
                Text(
                    it,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        MusicIconButton(
            if (casting == null) "cast" else "casting",
            if (casting == null) "Play on" else "Playing on $casting. Change",
            Modifier.testTag("music:bar:cast"),
            on = casting != null,
            onClick = host::openCastChooser
        )
        MusicIconButton(
            if (ui.sounding) "pause" else "play",
            if (ui.sounding) "Pause" else "Play",
            Modifier.testTag("music:bar:toggle"),
            size = 28.dp,
            onClick = host::toggle
        )
        MusicIconButton("next", "Next", Modifier.testTag("music:bar:next"), enabled = host.hasNext(), onClick = host::next)
    }
}

/** The bar's outline growing to the window's. */
private class GrowingShape(private val left: Float, private val right: Float, private val height: Float, private val corner: Float) :
    Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline =
        Outline.Rounded(RoundRect(left, 0f, right, height, CornerRadius(corner)))
}

/**
 * Over the whole app. Closed it waits unplaced; on the way it is the player, moved and cut to the bar's own
 * place, with one cover travelling between the two.
 */
@Composable
internal fun TouchMusicPlayer(
    host: MusicHost,
    sheet: MusicPlayerSheet,
    catalog: CatalogSession?,
    onOpen: (MediaItem, ArtistRole?) -> Unit
) {
    // SET-28: the page grows out of a bar in the app's own theme, and is dark itself.
    val bar = MaterialTheme.colorScheme.surfaceContainerHigh
    app.pictureshow.ui.PictureshowTheme { MusicPlayerPage(host, sheet, catalog, bar, onOpen) }
}

@Composable
private fun MusicPlayerPage(
    host: MusicHost,
    sheet: MusicPlayerSheet,
    catalog: CatalogSession?,
    closedColor: Color,
    onOpen: (MediaItem, ArtistRole?) -> Unit
) {
    val ui by host.state.collectAsStateWithLifecycle()
    val row = ui.current
    // Asked for before the first song is in place, as from Downloads: it waits closed, then opens on the song.
    LaunchedEffect(row == null, sheet.wanted) {
        if (row == null && sheet.open > 0f) sheet.drop()
        if (row != null && sheet.wanted && sheet.open < 1f) sheet.open()
    }
    val shown by remember { derivedStateOf { sheet.open > 0f } }
    if (row == null) return
    PredictiveBackHandler(enabled = shown) { progress ->
        val fromQueue = sheet.queue > 0f
        try {
            progress.collect { sheet.pullBack(it.progress) }
            if (fromQueue) sheet.hideQueue() else sheet.close()
        } catch (cancelled: CancellationException) {
            if (fromQueue) sheet.showQueue() else sheet.open()
            throw cancelled
        }
    }
    var cover by remember { mutableStateOf<Rect?>(null) }
    val moving by remember { derivedStateOf { sheet.open < 1f } }
    if (shown) BarsFollow(false)
    val openColor = MaterialTheme.colorScheme.background
    // Built while the bar is up, but neither placed nor drawn, so the first pull finds it ready with its photo loaded.
    Box(
        Modifier.fillMaxSize().layout { measurable, constraints ->
            val placed = measurable.measure(constraints)
            layout(placed.width, placed.height) { if (shown) placed.place(0, 0) }
        }.onSizeChanged {
            sheet.height = it.height.toFloat().coerceAtLeast(1f)
        }
    ) {
        Box(
            Modifier.fillMaxSize().graphicsLayer {
                val p = sheet.open
                val bar = sheet.bar ?: Rect(0f, size.height, size.width, size.height)
                translationY = lerp(bar.top, 0f, p)
                alpha = (p / 0.1f).coerceAtMost(1f)
                if (p < 1f) {
                    clip = true
                    shape = GrowingShape(
                        lerp(bar.left, 0f, p),
                        lerp(bar.right, size.width, p),
                        lerp(bar.height, size.height, p),
                        24.dp.toPx() * p.coerceAtMost(1f - p) * 2
                    )
                }
            }.drawBehind { drawRect(lerp(closedColor, openColor, (sheet.open * 2).coerceAtMost(1f))) }
        ) {
            Box(Modifier.fillMaxSize().graphicsLayer { alpha = ((sheet.open - 0.12f) / 0.5f).coerceIn(0f, 1f) }) {
                TouchMusicNow(host, sheet::close, sheet, catalog, onOpen, coverHidden = {
                    sheet.open < 1f && sheet.barCover != null
                }, running = shown) {
                    cover = it
                }
            }
        }
        val from = sheet.barCover
        val to = cover
        if (moving && from != null && to != null) {
            MusicCover(
                row.track.artUrl,
                row.track.albumId ?: row.track.id,
                null,
                Modifier.layout { measurable, constraints ->
                    val p = sheet.open
                    val width = lerp(from.width, to.width, p).roundToInt().coerceAtLeast(1)
                    val height = lerp(from.height, to.height, p).roundToInt().coerceAtLeast(1)
                    val placed = measurable.measure(Constraints.fixed(width, height))
                    layout(constraints.maxWidth, constraints.maxHeight) {
                        val x = lerp(from.left, to.left, p)
                        val y = lerp(from.top, to.top, p)
                        placed.place(x.roundToInt(), y.roundToInt())
                    }
                }
            )
        }
    }
}
