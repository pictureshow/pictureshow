/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.BasicText
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import app.pictureshow.core.Account
import app.pictureshow.core.ClientResult
import app.pictureshow.core.music.LyricLine
import app.pictureshow.core.music.Lyrics
import app.pictureshow.core.music.MusicService
import app.pictureshow.core.music.lyricLineAt
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

/*
 * MUS-16: the playing song's words, over the artist's photo. TV and phone share the reading, the following and the
 * lines themselves; what differs is how a viewer reaches a line, so each has its own frame at the end of this file.
 */

internal sealed interface SongWords {
    data object Looking : SongWords

    data class Found(val lyrics: Lyrics) : SongWords

    data object None : SongWords

    data object Failed : SongWords
}

/** Asks for a song's lyrics once. A song without any is an answer and is kept; a failed read isn't, so the next look asks again. */
internal class MusicLyricsFinder(private val music: MusicService) {
    private val answers = android.util.LruCache<String, SongWords>(64)

    private fun key(account: Account, song: String) = "${account.key}|$song"

    fun known(account: Account, song: String): SongWords = answers[key(account, song)] ?: SongWords.Looking

    suspend fun find(account: Account, song: String): SongWords = answers[key(account, song)] ?: when (
        val answer = music.lyrics(account, song)
    ) {
        is ClientResult.Failure -> SongWords.Failed
        is ClientResult.Success -> (answer.value?.let { SongWords.Found(it.withOpening()) } ?: SongWords.None).also {
            answers.put(key(account, song), it)
        }
    }
}

/** A long wait before the first line is a pause like any other: it gets its ♪, so the view isn't all dim until the singing starts. */
internal fun Lyrics.withOpening(): Lyrics {
    val first = lines.firstOrNull() ?: return this
    if (!synced || first.text.isEmpty() || (first.startMs ?: 0L) < OPENING_MILLIS) return this
    return copy(lines = listOf(LyricLine(0L, "")) + lines)
}

/** Which line is lit. A line the viewer picks is lit at once and holds until the song has moved there. */
@Stable
internal class LyricsFollow(val lyrics: Lyrics, private val host: MusicHost) {
    private val starts = lyrics.lines.map(LyricLine::startMs)
    private var picked: Long? = null
    private var pickedAt = 0L
    private var lastLook = -1L
    private var lastMovedAt = 0L

    /** The line being sung, or -1 before the first and in plain lyrics. */
    var sung by mutableIntStateOf(lyricLineAt(starts, host.positionMs()))
        private set

    /** Reads the song's place and says how long until the next look: sooner when a line is about to start. */
    fun look(): Long {
        val now = android.os.SystemClock.uptimeMillis()
        val told = host.positionMs()
        if (told != lastLook) lastMovedAt = now
        lastLook = told
        // A cast device says where it is once a second; the time since then is added, or every line would light late.
        val position = if (host.state.value.isPlaying) told + (now - lastMovedAt).coerceAtMost(CAST_STEP_MILLIS) else told
        picked?.let { to ->
            // A seek can land a moment short of the line. That is still the line the viewer asked for.
            if (position in to - PICK_SHORT_MILLIS until to) return LOOK_MILLIS
            if (position !in to..to + PICK_LANDED_MILLIS && now - pickedAt < PICK_HELD_MILLIS) return LOOK_SOON_MILLIS
            picked = null
        }
        sung = lyricLineAt(starts, position)
        // A paused song isn't about to reach anything.
        val still = !host.state.value.isPlaying
        val next = starts.firstOrNull { it != null && it > position }
        if (still || next == null) return LOOK_MILLIS
        return (next - position).coerceIn(LOOK_SOON_MILLIS, LOOK_MILLIS)
    }

    fun goTo(index: Int) {
        val start = starts.getOrNull(index) ?: return
        picked = start
        pickedAt = android.os.SystemClock.uptimeMillis()
        sung = index
        host.seekTo(start)
    }
}

/**
 * The words of [song] in whatever state they are: [found] draws them, [notice] says why there are none. Everything here
 * is keyed on the song, so the last one's words are gone the moment the title changes.
 */
@Composable
private fun SongLyrics(
    host: MusicHost,
    account: Account?,
    song: String,
    notice: @Composable (text: String, retry: (() -> Unit)?) -> Unit,
    found: @Composable (LyricsFollow) -> Unit
) {
    val finder = remember { org.koin.mp.KoinPlatform.getKoinOrNull()?.getOrNull<MusicLyricsFinder>() }
    var attempt by remember(account?.key, song) { mutableIntStateOf(0) }
    key(account?.key, song, attempt) {
        val start = if (finder == null || account == null) SongWords.Failed else finder.known(account, song)
        val words by produceState(start) {
            if (value is SongWords.Looking && finder != null && account != null) value = finder.find(account, song)
        }
        when (val now = words) {
            SongWords.Looking -> {
                // Most answers are here before a message could be read.
                var slow by remember { mutableStateOf(false) }
                LaunchedEffect(Unit) {
                    delay(SLOW_MILLIS)
                    slow = true
                }
                if (slow) notice("Finding the lyrics…", null)
            }
            SongWords.None -> notice("No lyrics for this song.", null)
            SongWords.Failed -> notice("Couldn't load the lyrics.") { attempt++ }
            is SongWords.Found -> {
                val follow = remember { LyricsFollow(now.lyrics, host) }
                val life = LocalLifecycleOwner.current
                if (now.lyrics.synced) {
                    LaunchedEffect(life) {
                        life.repeatOnLifecycle(Lifecycle.State.STARTED) {
                            while (true) delay(follow.look())
                        }
                    }
                }
                val shown = remember { Animatable(0f) }
                LaunchedEffect(Unit) { shown.animateTo(1f, tween(ARRIVE_MILLIS)) }
                Box(Modifier.fillMaxSize().graphicsLayer { alpha = shown.value }) { found(follow) }
            }
        }
    }
}

/** Opens at the line being sung rather than gliding there from the top. */
@Composable
private fun rememberLyricsList(follow: LyricsFollow, raised: Int): LazyListState = if (follow.lyrics.synced) {
    remember(follow) { LazyListState(follow.sung.coerceAtLeast(0), raised) }
} else {
    rememberLazyListState()
}

/**
 * The lines. [rest] is how far down the timed line in hand sits, set as the room above the first line, so the first and
 * the last can both reach it; [below] is what covers the foot of the view, which plain lyrics must scroll clear of.
 * The line's color changes as paint alpha: its size never does, and the list itself isn't composed again.
 */
@Composable
private fun LyricsLines(
    follow: LyricsFollow,
    list: LazyListState,
    style: TextStyle,
    rest: Dp,
    height: Dp,
    below: Dp,
    linePadding: PaddingValues,
    lineHeight: Dp,
    marked: (Int) -> Boolean = { false },
    scrolls: Boolean = true,
    press: (Int) -> Modifier
) {
    val synced = follow.lyrics.synced
    LazyColumn(
        Modifier.fillMaxSize().testTag("music:lyrics"),
        state = list,
        userScrollEnabled = scrolls,
        // A few plain lines stand in the middle instead of hanging from the top.
        verticalArrangement = if (synced) Arrangement.Top else Arrangement.Center,
        contentPadding = if (synced) {
            PaddingValues(top = rest, bottom = height - rest)
        } else {
            PaddingValues(top = LyricsFade, bottom = below + LyricsFade)
        }
    ) {
        itemsIndexed(follow.lyrics.lines) { index, line ->
            if (!synced && line.text.isEmpty()) {
                Spacer(Modifier.height(24.dp))
                return@itemsIndexed
            }
            val lit by remember(follow, index) { derivedStateOf { follow.sung == index } }
            val mark by remember(follow, index) { derivedStateOf { marked(index) } }
            val strength = animateFloatAsState(if (!synced || lit || mark) 1f else RESTING_LINE, tween(LINE_MILLIS), label = "line")
            Box(
                Modifier.fillMaxWidth().testTag("music:lyrics:$index").then(if (synced) press(index) else Modifier)
                    .semantics(mergeDescendants = true) { if (synced) selected = lit }
                    .drawBehind { if (mark) drawRoundRect(Color.White.copy(alpha = .24f), cornerRadius = CornerRadius(12.dp.toPx())) }
                    .heightIn(min = lineHeight).padding(linePadding),
                contentAlignment = Alignment.CenterStart
            ) {
                BasicText(
                    line.text.ifEmpty { "♪" },
                    Modifier.graphicsLayer {
                        alpha = strength.value
                        compositingStrategy = CompositingStrategy.ModulateAlpha
                    },
                    style = style
                )
            }
        }
    }
}

/** Brings line [index] to rest [raised] pixels above the list's own resting place. */
private suspend fun LazyListState.glideTo(index: Int, raised: Int) {
    val line = layoutInfo.visibleItemsInfo.firstOrNull { it.index == index }
    if (line == null) animateScrollToItem(index, raised) else animateScrollBy((line.offset + raised).toFloat(), tween(GLIDE_MILLIS))
}

/** Lines fade out at both edges. [covered] is how much of the foot is taken, read as it's drawn so it can move. */
private fun Modifier.lyricsEdges(covered: () -> Float = { 0f }): Modifier =
    graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }.drawWithContent {
        drawContent()
        val end = (size.height - covered()).coerceAtLeast(1f)
        val fade = LyricsFade.toPx().coerceAtMost(end / 3) / size.height
        val foot = end / size.height
        drawRect(
            Brush.verticalGradient(0f to Color.Transparent, fade to Color.Black, foot - fade to Color.Black, foot to Color.Transparent),
            blendMode = BlendMode.DstIn
        )
    }

private const val OPENING_MILLIS = 3_000L
private const val LOOK_MILLIS = 250L
private const val LOOK_SOON_MILLIS = 40L
private const val PICK_SHORT_MILLIS = 250L
private const val PICK_LANDED_MILLIS = 1_500L
private const val PICK_HELD_MILLIS = 3_000L
private const val CAST_STEP_MILLIS = 1_100L
private const val SLOW_MILLIS = 400L
private const val ARRIVE_MILLIS = 240
private const val LINE_MILLIS = 200
private const val GLIDE_MILLIS = 420
private const val RESTING_LINE = .45f
private val LyricsFade = 32.dp

/** How long after the finger leaves the words follow the song again. */
internal const val LYRICS_REST_MILLIS = 4_000L

// The TV.

/** The remote's way into the words. The view says whether there is anything there to move through. */
@Stable
internal class TvLyricsKeys {
    val requester = FocusRequester()

    /** The words may take focus only when asked to, so no arrow press or restored focus lands in them by chance. */
    var invited by mutableStateOf(false)
        private set
    var focused by mutableStateOf(false)
        private set
    private var ready: (() -> Boolean)? = null

    fun enter(): Boolean {
        if (ready?.invoke() != true) return false
        invited = true
        return requester.requestIfAttached().also { if (!it) invited = false }
    }

    fun focus(now: Boolean) {
        if (focused && !now) invited = false
        focused = now
    }

    fun attach(can: () -> Boolean) {
        ready = can
    }

    fun detach(can: () -> Boolean) {
        if (ready !== can) return
        ready = null
        invited = false
        focused = false
    }
}

/**
 * The words on the TV. Following needs no keys. Once the remote is in them, Up and Down carry a marked line, or scroll
 * plain lyrics, OK goes to that line, and Left is the way out.
 */
@Composable
internal fun TvLyrics(
    host: MusicHost,
    account: Account?,
    song: String,
    keys: TvLyricsKeys,
    /** Up while the controls stand over the foot of the view, [room] tall. [presence] is how far they are in. */
    controls: Boolean,
    room: Dp,
    presence: () -> Float,
    reader: Boolean,
    onLeave: () -> Unit,
    modifier: Modifier
) {
    BoxWithConstraints(modifier) {
        val height = maxHeight
        val open = (height - room).coerceAtLeast(0.dp)
        SongLyrics(host, account, song, notice = { text, _ ->
            BasicText(
                text,
                Modifier.offset(y = open * .42f).padding(horizontal = 14.dp).testTag("music:lyrics:notice")
                    .semantics { liveRegion = LiveRegionMode.Polite },
                style = MusicType.line.copy(color = Color.White)
            )
        }) { follow ->
            val density = LocalDensity.current
            val scope = rememberCoroutineScope()
            val synced = follow.lyrics.synced
            // A little above the middle of what shows, which grows as the controls leave.
            val rest = height * LYRICS_REST
            val raised = with(density) { (if (controls) rest - open * LYRICS_REST else 0.dp).roundToPx() }
            val list = rememberLyricsList(follow, raised)
            // Null while the mark goes along with the song: until an arrow moves it, and again once OK has taken the song to it.
            var cursor by remember { mutableStateOf<Int?>(null) }
            fun at() = cursor ?: follow.sung.coerceAtLeast(0)
            DisposableEffect(keys) {
                val can = { synced || list.canScrollForward || list.canScrollBackward }
                keys.attach(can)
                onDispose { keys.detach(can) }
            }
            LaunchedEffect(keys.focused) { if (!keys.focused) cursor = null }
            val lift by rememberUpdatedState(raised)
            if (synced) {
                LaunchedEffect(follow) { snapshotFlow { at() to lift }.collectLatest { (line, up) -> list.glideTo(line, up) } }
            }
            val step = with(density) { 120.dp.toPx() }
            val covered = with(density) { room.toPx() }

            fun press(event: KeyEvent): Boolean {
                val down = event.type == KeyEventType.KeyDown
                when (event.key) {
                    Key.DirectionUp, Key.DirectionDown -> if (down) {
                        val by = if (event.key == Key.DirectionUp) -1 else 1
                        if (synced) {
                            cursor = (at() + by).coerceIn(0, follow.lyrics.lines.lastIndex)
                        } else {
                            scope.launch { list.animateScrollBy(by * step, tween(LINE_MILLIS)) }
                        }
                    }
                    Key.DirectionLeft -> if (down) onLeave()
                    Key.DirectionRight -> Unit
                    Key.DirectionCenter, Key.Enter, Key.NumPadEnter -> if (down && event.nativeKeyEvent.repeatCount == 0 && synced) {
                        follow.goTo(at())
                        cursor = null
                    }
                    else -> return false
                }
                return true
            }
            Box(
                Modifier.fillMaxSize().testTag("music:lyrics:words").focusRequester(keys.requester)
                    .onFocusChanged { keys.focus(it.isFocused) }
                    .focusProperties { canFocus = keys.invited || reader }
                    .onPreviewKeyEvent(::press).focusable()
                    .drawWithContent {
                        drawContent()
                        // Plain lyrics have no line to mark, so a scroll bar shows that the arrows are here.
                        if (keys.focused && !synced) drawScroll(list, size.height - covered)
                    }
            ) {
                Box(Modifier.fillMaxSize().lyricsEdges { presence() * covered }) {
                    LyricsLines(
                        follow,
                        list,
                        MusicType.lyric.copy(color = Color.White),
                        rest,
                        height,
                        room,
                        PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                        0.dp,
                        marked = { synced && keys.focused && it == at() }
                    ) { index ->
                        // For a screen reader, which reads line by line and never uses the arrows above.
                        Modifier.semantics {
                            onClick("Go to this line") {
                                follow.goTo(index)
                                true
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawScroll(list: LazyListState, bottom: Float) {
    val info = list.layoutInfo
    val first = info.visibleItemsInfo.firstOrNull() ?: return
    val total = info.totalItemsCount.toFloat()
    val from = (first.index + (-first.offset.toFloat() / first.size.coerceAtLeast(1)).coerceIn(0f, 1f)) / total
    val seen = (info.visibleItemsInfo.size / total).coerceIn(.08f, 1f)
    val top = LyricsFade.toPx()
    val run = (bottom - top * 2).coerceAtLeast(0f)
    val wide = 4.dp.toPx()
    val round = CornerRadius(wide / 2)
    drawRoundRect(Color.White.copy(alpha = .24f), Offset(size.width - wide, top), Size(wide, run), round)
    val at = if (!list.canScrollForward) 1f - seen else from.coerceAtMost(1f - seen)
    drawRoundRect(Color.White, Offset(size.width - wide, top + run * at), Size(wide, run * seen), round)
}

private const val LYRICS_REST = .38f

// The phone.

/** The words on a phone or a tablet: a tap goes to a line, and a drag holds the list still until the finger has rested. */
@Composable
internal fun TouchLyrics(host: MusicHost, account: Account?, song: String, modifier: Modifier) {
    BoxWithConstraints(modifier) {
        val height = maxHeight
        SongLyrics(host, account, song, notice = { text, retry ->
            Column(Modifier.align(Alignment.CenterStart).padding(horizontal = 20.dp)) {
                BasicText(
                    text,
                    Modifier.testTag("music:lyrics:notice").semantics { liveRegion = LiveRegionMode.Polite },
                    style = MaterialTheme.typography.titleMedium.copy(color = Color.White)
                )
                if (retry != null) {
                    TextButton(
                        onClick = retry,
                        modifier = Modifier.offset(x = (-12).dp).heightIn(min = 48.dp).testTag("music:lyrics:retry")
                    ) { androidx.compose.material3.Text("Try again") }
                }
            }
        }) { follow ->
            val synced = follow.lyrics.synced
            val list = rememberLyricsList(follow, 0)
            val dragged by list.interactionSource.collectIsDraggedAsState()
            var following by remember { mutableStateOf(true) }
            LaunchedEffect(dragged) {
                if (dragged) {
                    following = false
                } else if (!following) {
                    delay(LYRICS_REST_MILLIS)
                    following = true
                }
            }
            if (synced && following) {
                LaunchedEffect(follow) { snapshotFlow { follow.sung.coerceAtLeast(0) }.collectLatest { list.glideTo(it, 0) } }
            }
            // Words that all fit don't take the finger, so a pull down over them still closes the player.
            val scrolls by remember(list) { derivedStateOf { list.canScrollForward || list.canScrollBackward } }
            Box(Modifier.fillMaxSize().lyricsEdges()) {
                LyricsLines(
                    follow,
                    list,
                    TouchLyric,
                    height * LYRICS_REST,
                    height,
                    0.dp,
                    PaddingValues(horizontal = 20.dp, vertical = 8.dp),
                    48.dp,
                    scrolls = scrolls
                ) { index ->
                    Modifier.clickable(onClickLabel = "Go to this line") {
                        follow.goTo(index)
                        following = true
                    }
                }
            }
        }
    }
}

private val TouchLyric = TextStyle(color = Color.White, fontSize = 24.sp, lineHeight = 31.sp, fontWeight = FontWeight.Medium)
