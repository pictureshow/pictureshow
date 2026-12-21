/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Border
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Icon
import androidx.tv.material3.LocalContentColor
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import coil3.compose.AsyncImage
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.delay

/*
 * What the TV's music pages and player share: the photo behind them, a song's row, the cover and the round icon buttons.
 * Text here is never under 15 sp and a song's title is 18 to 21 sp, so it reads across a room from a projector.
 */

internal val MusicInk = Color(0xFF10131C)
internal val MusicSoft = Color(0xFFCDD3E1)
internal val MusicPanel = Color(0xFF161A26)

/** The focused control: white, with dark words, on every music screen. */
internal val MusicFocus = Color(0xFFF6F7FB)

internal object MusicType {
    private fun style(size: TextUnit, weight: FontWeight, line: Float = 1.25f) =
        TextStyle(fontSize = size, fontWeight = weight, lineHeight = line.em, letterSpacing = 0.sp)

    val song = style(19.sp, FontWeight.Medium)
    val songDetail = style(16.sp, FontWeight.Normal)
    val time = style(16.sp, FontWeight.Normal)
    val facts = style(16.sp, FontWeight.Normal)
    val line = style(20.sp, FontWeight.Medium)
    val heading = style(25.sp, FontWeight.SemiBold)
    val button = style(18.sp, FontWeight.SemiBold)
    val caption = style(15.sp, FontWeight.Medium)
    val lyric = style(26.sp, FontWeight.Medium, 1.35f)

    /** A short name is the biggest thing on the page; one of 149 letters still shows whole. */
    fun title(text: String, largest: TextUnit = 42.sp): TextStyle = when {
        text.length <= 24 -> style(largest, FontWeight.Bold, 1.1f)
        text.length <= 52 -> style((largest.value * .74f).sp, FontWeight.Bold, 1.14f)
        else -> style(21.sp, FontWeight.Bold, 1.2f)
    }
}

/** True while the device asks for no animation, read the way Compose's own animations read it. */
internal suspend fun motionOff(): Boolean = coroutineContext[MotionDurationScale]?.scaleFactor == 0f

/**
 * The playing song's mark: three bars, moving while it sounds and still while it's paused or the device asks for no
 * motion. It steps a few times a second instead of running every frame, so a page left up costs a TV nearly nothing.
 */
@Composable
internal fun MusicBars(playing: Boolean, color: Color, modifier: Modifier = Modifier, size: Dp = 20.dp) {
    var step by remember { mutableIntStateOf(0) }
    LaunchedEffect(playing) {
        if (motionOff()) return@LaunchedEffect
        while (playing) {
            delay(BAR_STEP_MILLIS)
            step++
        }
    }
    Canvas(modifier.size(size)) {
        val bar = this.size.width * .18f
        BAR_HEIGHTS.forEachIndexed { index, heights ->
            val tall = this.size.height * (if (playing) heights[step % heights.size] else BAR_RESTING[index])
            drawRoundRect(
                color,
                Offset(this.size.width * (.14f + index * .27f), this.size.height * .9f - tall),
                Size(bar, tall),
                CornerRadius(bar / 2f, bar / 2f)
            )
        }
    }
}

private const val BAR_STEP_MILLIS = 170L
private val BAR_RESTING = listOf(.45f, .8f, .3f)
private val BAR_HEIGHTS = listOf(
    listOf(.45f, .7f, .35f, .6f, .8f, .5f),
    listOf(.8f, .45f, .65f, .3f, .55f, .75f, .4f),
    listOf(.3f, .6f, .75f, .5f, .35f)
)

/** A cover, or a tile in the album's own color with its name when there is none. */
@Composable
internal fun MusicCover(url: String?, name: String, size: Dp, modifier: Modifier = Modifier, seed: String = name) {
    var failed by remember(url) { mutableStateOf(false) }
    var last by remember { mutableStateOf<String?>(null) }
    Box(
        modifier.size(size).clip(RoundedCornerShape(if (size < 80.dp) 6.dp else 10.dp)).background(placeholderTint(seed))
            .clearAndSetSemantics {},
        contentAlignment = Alignment.Center
    ) {
        if (url == null || failed) {
            if (size < 80.dp) {
                Icon(tvIcon("music"), null, Modifier.size(size / 2), tint = Color.White.copy(alpha = .7f))
            } else {
                Text(
                    name,
                    Modifier.padding(10.dp),
                    style = TextStyle(fontSize = 13.sp, fontWeight = FontWeight.SemiBold, lineHeight = 16.sp),
                    color = Color.White,
                    maxLines = 5,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Center
                )
            }
        }
        if (url != null && !failed) {
            // The last song's cover stays under the next one until that has loaded, so a skip never blinks.
            if (last != null && last != url) AsyncImage(last, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            AsyncImage(
                url,
                null,
                Modifier.fillMaxSize(),
                contentScale = ContentScale.Crop,
                onSuccess = { last = url },
                onError = { failed = true }
            )
        }
    }
}

/**
 * The picture a music page stands on. The photo holds the left of the page and melts into the ground under the songs at
 * right; [words] is the block at its foot, over a shade as tall as the words are, so a white cover or a six-line title
 * reads as well as a dark photo's.
 */
@Composable
internal fun TvMusicStage(
    photo: MusicPhoto,
    account: app.pictureshow.core.Account?,
    cover: String?,
    modifier: Modifier = Modifier,
    songs: @Composable () -> Unit,
    words: @Composable () -> Unit
) {
    Box(modifier.fillMaxSize().background(MusicInk)) {
        MusicPhotoImage(photo, account, Modifier.fillMaxHeight().fillMaxWidth(STAGE_PHOTO), cover = cover, pixels = 1280)
        Box(Modifier.fillMaxHeight().fillMaxWidth(STAGE_PHOTO).background(StageSide))
        Box(Modifier.align(Alignment.BottomStart).fillMaxWidth(STAGE_PHOTO)) {
            Box(Modifier.matchParentSize().background(StageFoot))
            Box(Modifier.padding(start = 48.dp, top = STAGE_FOOT_RISE, bottom = 30.dp).width(STAGE_WORDS)) { words() }
        }
        Box(Modifier.align(Alignment.CenterEnd).fillMaxHeight().padding(end = 40.dp).width(STAGE_SONGS)) { songs() }
        HomeClock(Modifier.align(Alignment.TopEnd).padding(top = 18.dp, end = 48.dp))
    }
}

/**
 * What has scrolled up past [height] melts away under the clock. The fade is cut into the list itself, so nothing is
 * painted over the photo behind it, and only while the list is scrolled does it cost a layer.
 */
internal fun Modifier.fadesUnder(height: Dp, scrolled: () -> Boolean): Modifier = graphicsLayer {
    compositingStrategy = if (scrolled()) CompositingStrategy.Offscreen else CompositingStrategy.Auto
}.drawWithContent {
    drawContent()
    if (scrolled()) {
        val strip = height.toPx() + 12.dp.toPx()
        drawRect(
            Brush.verticalGradient(.7f to Color.Transparent, 1f to Color.Black, startY = 0f, endY = strip),
            size = Size(size.width, strip),
            blendMode = BlendMode.DstIn
        )
    }
}

/** The ring around a filled white button that has focus. Drawn outside it, so nothing moves when it comes. */
@Composable
internal fun Modifier.musicRing(): Modifier {
    var focused by remember { mutableStateOf(false) }
    return onFocusChanged { focused = it.isFocused }.drawBehind {
        if (focused) {
            val out = 5.dp.toPx()
            val box = Size(size.width + out * 2, size.height + out * 2)
            drawRoundRect(
                Color.White,
                Offset(-out, -out),
                box,
                CornerRadius(box.height / 2, box.height / 2),
                Stroke(2.5.dp.toPx())
            )
        }
    }
}

private const val STAGE_PHOTO = .68f
private val STAGE_WORDS = 424.dp
internal val STAGE_SONGS = 436.dp

/** Where the songs start, under the clock. */
internal val STAGE_TOP = 62.dp
private val STAGE_FOOT_RISE = 88.dp
private val StageSide = Brush.horizontalGradient(
    0f to MusicInk.copy(alpha = .12f),
    .42f to MusicInk.copy(alpha = .22f),
    .74f to MusicInk.copy(alpha = .88f),
    .9f to MusicInk
)
private val StageFoot = Brush.verticalGradient(
    0f to Color.Transparent,
    .24f to MusicInk.copy(alpha = .66f),
    .5f to MusicInk.copy(alpha = .84f),
    1f to MusicInk.copy(alpha = .97f)
)

/** A round icon button. Its name shows under it while it has focus, and is always there for a screen reader. */
@Composable
internal fun MusicIconButton(
    icon: ImageVector,
    label: String,
    tag: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    size: Dp = 46.dp,
    enabled: Boolean = true,
    /** Shuffle or repeat is on: the mark takes the accent and a dot sits under it, so it shows without the caption. */
    on: Boolean = false,
    /** Resting fill: filled on a page, clear in the player's row. */
    filled: Boolean = true,
    caption: Boolean = true
) {
    var focused by remember { mutableStateOf(false) }
    Box(contentAlignment = Alignment.TopCenter) {
        Surface(
            onClick = onClick,
            enabled = enabled,
            modifier = modifier.size(size).onFocusChanged { focused = it.isFocused }.testTag(tag).semantics { contentDescription = label },
            shape = ClickableSurfaceDefaults.shape(CircleShape),
            scale = ClickableSurfaceDefaults.scale(focusedScale = 1.06f),
            colors = ClickableSurfaceDefaults.colors(
                containerColor = if (filled) Color(0x3DFFFFFF) else Color.Transparent,
                contentColor = if (on) AppAccent else Color.White,
                focusedContainerColor = MusicFocus,
                focusedContentColor = MusicInk,
                pressedContainerColor = MusicFocus,
                pressedContentColor = MusicInk,
                disabledContainerColor = Color.Transparent,
                disabledContentColor = Color.White.copy(alpha = .35f)
            ),
            border = ClickableSurfaceDefaults.border(focusedBorder = Border.None)
        ) {
            Box(Modifier.size(size), contentAlignment = Alignment.Center) {
                Icon(icon, null, Modifier.size(size * .54f))
                if (on) {
                    Box(
                        Modifier.align(Alignment.BottomCenter).padding(bottom = size * .1f).size(4.dp)
                            .background(LocalContentColor.current, CircleShape)
                    )
                }
            }
        }
        if (caption && focused) {
            Text(
                label,
                style = MusicType.caption,
                color = Color.White,
                maxLines = 1,
                // Laid out at no size and centred under the icon, so a long name never moves the row.
                modifier = Modifier.offset(y = size + 5.dp).clearAndSetSemantics {}.layout { measurable, _ ->
                    val words = measurable.measure(Constraints())
                    layout(0, 0) { words.place(-words.width / 2, 0) }
                }
            )
        }
    }
}

/** The page's one worded button. It's white at rest too, so it is where the eye lands, and focus rings it. */
@Composable
internal fun MusicMainButton(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    icon: @Composable () -> Unit
) {
    Surface(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier.musicRing().heightIn(min = 48.dp),
        shape = ClickableSurfaceDefaults.shape(CircleShape),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1f),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = Color(0x4DFFFFFF),
            contentColor = Color.White,
            focusedContainerColor = Color.White,
            focusedContentColor = MusicInk,
            pressedContainerColor = Color.White,
            pressedContentColor = MusicInk,
            disabledContainerColor = Color(0x26FFFFFF),
            disabledContentColor = Color.White.copy(alpha = .5f)
        ),
        border = ClickableSurfaceDefaults.border(focusedBorder = Border.None)
    ) {
        Row(
            Modifier.heightIn(min = 48.dp).padding(horizontal = 20.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            icon()
            Text(label, style = MusicType.button, maxLines = 1)
        }
    }
}

/** One of a row's own buttons, seen only while the row has focus: Move, Remove, More. */
internal class MusicRowAction(
    val icon: ImageVector,
    val label: String,
    val tag: String,
    val focus: FocusRequester? = null,
    val run: () -> Unit
)

/**
 * One song. OK plays it; holding OK, or Right to its own buttons, does the rest. Only the row with focus shows its
 * buttons, so a list reads as titles rather than as a wall of controls.
 */
@Composable
internal fun MusicSongRow(
    title: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    /** For the row as a whole: its place in a list, or its lift while it is being moved. */
    outer: Modifier = Modifier,
    tag: String,
    /** Other artists on a compilation sit beside the title; [below] puts a line under it while the row has focus. */
    beside: String? = null,
    below: String? = null,
    belowAlways: Boolean = false,
    time: String? = null,
    playing: Boolean = false,
    sounding: Boolean = false,
    enabled: Boolean = true,
    moving: Boolean = false,
    minHeight: Dp = 46.dp,
    onHold: (() -> Unit)? = null,
    actions: List<MusicRowAction> = emptyList(),
    readerActions: List<CustomAccessibilityAction> = emptyList(),
    /** What a screen reader says instead of the title, the line and the time. */
    label: String? = null,
    lead: (@Composable (Color) -> Unit)? = null
) {
    var held by remember { mutableStateOf(false) }
    var onSong by remember { mutableStateOf(false) }
    val ink = when {
        held -> MusicInk
        !enabled -> Color.White.copy(alpha = .45f)
        playing -> AppAccent
        else -> Color.White
    }
    val under = below?.takeIf { held || belowAlways }
    val soft = if (held) {
        MusicInk.copy(alpha = .74f)
    } else if (enabled) {
        MusicSoft
    } else {
        ink
    }
    Row(
        outer.fillMaxWidth().onFocusChanged { held = it.hasFocus }
            .background(
                when {
                    moving -> AppAccent
                    held -> MusicFocus
                    playing -> Color(0xFF2D2D42)
                    else -> Color.Transparent
                },
                RoundedCornerShape(8.dp)
            ),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Surface(
            onClick = onClick,
            onLongClick = onHold,
            enabled = enabled,
            shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(8.dp)),
            scale = ClickableSurfaceDefaults.scale(focusedScale = 1f),
            colors = ClickableSurfaceDefaults.colors(
                containerColor = Color.Transparent,
                contentColor = ink,
                focusedContainerColor = Color.Transparent,
                focusedContentColor = ink,
                pressedContainerColor = Color.Transparent,
                pressedContentColor = ink,
                disabledContainerColor = Color.Transparent,
                disabledContentColor = ink
            ),
            border = ClickableSurfaceDefaults.border(focusedBorder = Border.None),
            modifier = modifier.weight(1f).onFocusChanged { onSong = it.isFocused }.testTag(tag).semantics {
                role = Role.Button
                contentDescription = label ?: listOfNotNull(title, beside ?: below, time).joinToString(", ")
                if (!enabled) {
                    stateDescription = "Not available"
                } else if (playing) {
                    stateDescription = if (sounding) "Playing" else "Paused"
                }
                if (readerActions.isNotEmpty()) customActions = readerActions
            }
        ) {
            Row(
                Modifier.fillMaxWidth().heightIn(min = if (under != null) minHeight + 10.dp else minHeight)
                    .padding(horizontal = 14.dp).clearAndSetSemantics {},
                verticalAlignment = Alignment.CenterVertically
            ) {
                lead?.invoke(if (playing || held) ink else soft)
                Column(Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        MusicMarquee(title, onSong, MusicType.song, Modifier.weight(1f, fill = false), playing)
                        beside?.let { Text(it, style = MusicType.songDetail, color = soft, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                    }
                    if (under != null) {
                        Text(under, style = MusicType.songDetail, color = soft, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                if (time != null && !(held && actions.size > 1)) {
                    Spacer(Modifier.width(12.dp))
                    Text(time, style = MusicType.time, color = soft, maxLines = 1)
                }
            }
        }
        if (held) {
            MusicRowButtons(actions, moving)
        }
    }
}

@Composable
private fun RowScope.MusicRowButtons(actions: List<MusicRowAction>, moving: Boolean) {
    actions.forEach { action ->
        Surface(
            onClick = action.run,
            shape = ClickableSurfaceDefaults.shape(CircleShape),
            scale = ClickableSurfaceDefaults.scale(focusedScale = 1f),
            colors = ClickableSurfaceDefaults.colors(
                containerColor = MusicInk.copy(alpha = if (moving) 0f else .13f),
                contentColor = MusicInk,
                focusedContainerColor = MusicInk,
                focusedContentColor = Color.White,
                pressedContainerColor = MusicInk,
                pressedContentColor = Color.White
            ),
            border = ClickableSurfaceDefaults.border(focusedBorder = Border.None),
            modifier = (action.focus?.let { Modifier.focusRequester(it) } ?: Modifier).size(38.dp).testTag(action.tag)
                .semantics { contentDescription = action.label }
        ) {
            Box(Modifier.size(38.dp), contentAlignment = Alignment.Center) { Icon(action.icon, null, Modifier.size(21.dp)) }
        }
        Spacer(Modifier.width(10.dp))
    }
}

/** One line that scrolls to show the rest of itself while its row has focus, only when it doesn't fit. */
@Composable
internal fun MusicMarquee(text: String, focused: Boolean, style: TextStyle, modifier: Modifier = Modifier, strong: Boolean = false) {
    var cut by remember(text) { mutableStateOf(false) }
    val moves = focused && cut
    Text(
        text,
        style = if (strong) style.copy(fontWeight = FontWeight.SemiBold) else style,
        maxLines = 1,
        overflow = if (moves) TextOverflow.Clip else TextOverflow.Ellipsis,
        onTextLayout = { if (!focused) cut = it.hasVisualOverflow },
        modifier = modifier.then(
            if (moves) {
                Modifier.marqueeEdges(MarqueeFade).basicMarquee(
                    iterations = Int.MAX_VALUE,
                    initialDelayMillis = 900,
                    repeatDelayMillis = 1_600
                ).padding(horizontal = MarqueeFade)
            } else {
                Modifier
            }
        )
    )
}

@Composable
internal fun MusicHeading(text: String, modifier: Modifier = Modifier, style: TextStyle = MusicType.heading) {
    Text(text, modifier.semantics { heading() }, style = style, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
}

/** A song's or a page's other actions, on the app's one side sheet. */
@Composable
internal fun TvMusicMenu(title: String, actions: List<MusicPageAction>, facts: String? = null, onClose: () -> Unit) {
    val first = remember { FocusRequester() }
    val landing = actions.indexOfFirst(MusicPageAction::enabled).coerceAtLeast(0)
    TvSettingsPanel(title, onClose, first) {
        facts?.let {
            Text(it, Modifier.padding(start = 16.dp, bottom = 8.dp).testTag("music:output"), style = MusicType.facts, color = MusicSoft)
        }
        actions.forEachIndexed { index, action ->
            TvSettingsRow(
                action.label,
                null,
                enabled = action.enabled,
                modifier = (if (index == landing) Modifier.focusRequester(first) else Modifier).testTag(action.tag),
                onClick = {
                    onClose()
                    action.run()
                }
            )
        }
    }
}

/** The song being carried and the place it would take, or took a moment ago while the list saves it. */
internal data class MusicLift(val entry: String, val index: Int, val dropped: Boolean = false)

/** The list as it looks with the carried song where the viewer is holding it. */
internal fun <T> List<T>.withLift(lift: MusicLift?, key: (T) -> String): List<T> {
    val from = lift?.let { held -> indexOfFirst { key(it) == held.entry } } ?: -1
    if (lift == null || from < 0) return this
    return toMutableList().apply { add(lift.index.coerceIn(0, lastIndex), removeAt(from)) }
}

/** While a song is carried, Up and Down move it, OK puts it down, and no other arrow leaves the list. */
internal fun Modifier.musicLiftKeys(lift: () -> MusicLift?, last: Int, onMove: (Int) -> Unit, onDrop: () -> Unit): Modifier =
    onPreviewKeyEvent { event ->
        val held = lift()?.takeIf { !it.dropped }
        val pressed = event.type == KeyEventType.KeyDown
        when {
            held == null -> false
            event.key == Key.DirectionUp || event.key == Key.DirectionDown -> {
                val to = (held.index + if (event.key == Key.DirectionUp) -1 else 1).coerceIn(0, last.coerceAtLeast(0))
                if (pressed && to != held.index) onMove(to)
                true
            }
            event.key == Key.DirectionCenter || event.key == Key.Enter || event.key == Key.NumPadEnter -> {
                if (!pressed) onDrop()
                true
            }
            event.key == Key.DirectionLeft || event.key == Key.DirectionRight -> true
            else -> false
        }
    }

/**
 * Play on the remote carries on music that was paused and let go, in one press from any screen. While music sounds its own
 * media session has the keys, and a player's screen keeps Play for what it is showing.
 */
internal fun Modifier.musicPlayKey(host: MusicHost, enabled: Boolean): Modifier = onKeyEvent { event ->
    val ui = host.state.value
    val play = event.key == Key.MediaPlayPause || event.key == Key.MediaPlay
    if (!enabled || !play || ui.outputActive || !ui.visible) return@onKeyEvent false
    if (event.type == KeyEventType.KeyDown && event.nativeKeyEvent.repeatCount == 0) host.play()
    true
}
