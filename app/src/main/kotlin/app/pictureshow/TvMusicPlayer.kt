/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.compose.currentStateAsState
import androidx.tv.material3.Border
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Icon
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import app.pictureshow.core.Account
import app.pictureshow.core.ClientResult
import app.pictureshow.core.MediaItem
import app.pictureshow.core.music.ArtistRole
import app.pictureshow.core.playback.SeekSteps
import kotlin.math.abs
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import org.koin.compose.koinInject

/**
 * How long the controls stay over the photo once the remote is still and the music plays: as long as the film
 * player's (MUS-13). At 5 s they had faded before a viewer's first press on the TV emulator, so that press only
 * brought them back (rc66 play-through t42).
 */
internal const val MUSIC_CONTROLS_MILLIS = CONTROLS_TIMEOUT_MS
private const val FOCUS_RETRY_MILLIS = 100L

/** How far the song's name sinks into the room the controls leave. */
private val MusicControlsRoom = 118.dp
private val MusicQueueWidth = 400.dp
private val MusicLyricsWidth = 440.dp

private fun isDpad(key: Key) = key == Key.DirectionUp ||
    key == Key.DirectionDown ||
    key == Key.DirectionLeft ||
    key == Key.DirectionRight ||
    key == Key.DirectionCenter ||
    key == Key.Enter ||
    key == Key.NumPadEnter ||
    key == Key.Menu

/**
 * The music player, worked like the film player: the artist's photo is the screen, Up from a control lands on the seek
 * bar, Left and Right scrub there, and Down opens the queue. The controls leave while the music plays, so the photo
 * stays with the song's name; any key brings them back without doing anything else.
 */
@Composable
internal fun TvMusicNow(
    host: MusicHost,
    catalog: CatalogSession? = null,
    onOpen: (MediaItem, ArtistRole?) -> Unit = { _, _ -> },
    onBack: () -> Unit
) {
    val ui by host.state.collectAsStateWithLifecycle()
    var lyricsOpen by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(ui.queue?.current, ui.queue == null) {
        if (ui.queue != null && ui.queue?.current == null) onBack()
    }
    val row = ui.current
    if (row == null) {
        Box(Modifier.fillMaxSize().background(MusicInk), contentAlignment = Alignment.Center) {
            Text("Nothing is playing.", style = MusicType.line, color = Color.White)
        }
        return
    }
    val track = row.track
    val account = ui.account
    val sounding = ui.sounding
    val photo = rememberMusicPhoto(account, remember(track) { track.photoSource() })
    val reader = rememberAssistiveServiceInUse()
    val preferences by koinInject<PlaybackPreferencesStore>().values.collectAsState(null)

    var shown by remember { mutableStateOf(true) }
    var touched by remember { mutableIntStateOf(0) }
    var queueOpen by rememberSaveable { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    var picking by rememberSaveable { mutableStateOf(false) }
    var note by remember { mutableStateOf<String?>(null) }
    val root = remember { FocusRequester() }
    val bar = remember { FocusRequester() }
    val marks = remember { MusicControlMarks() }
    var barFocused by remember { mutableStateOf(false) }
    var swallow by remember { mutableStateOf<Key?>(null) }
    var inside by remember { mutableStateOf(false) }
    var backDown by remember { mutableStateOf(false) }
    val words = remember { TvLyricsKeys() }
    var controlsHeight by remember { mutableIntStateOf(0) }

    LaunchedEffect(shown, queueOpen) {
        if (queueOpen) return@LaunchedEffect
        marks.last = "music:toggle"
        repeat(8) {
            withFrameNanos { }
            if ((if (shown) marks.of("music:toggle") else root).requestIfAttached()) return@LaunchedEffect
        }
    }
    // Opened from Home, Home put the remote back on its card as it faded out, and then nothing on screen had it: every
    // press went nowhere. While it is the page on screen and holds nothing, the player takes the remote back. A player
    // on its way out never does, or it would take the remote from the page it leaves for.
    val life by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    val onScreen = life.isAtLeast(Lifecycle.State.RESUMED)
    LaunchedEffect(inside, onScreen, shown, queueOpen, menu, picking) {
        if (inside || !onScreen || queueOpen || menu || picking) return@LaunchedEffect
        while (!inside) {
            withFrameNanos { }
            // The control the viewer left can be off for now: the heart is, until the next song's own is known.
            if (!(if (shown) marks.of(marks.last) else root).requestIfAttached() && shown) marks.of("music:toggle").requestIfAttached()
            delay(FOCUS_RETRY_MILLIS)
        }
    }
    LaunchedEffect(shown, touched, sounding, queueOpen, menu, picking, reader, words.focused) {
        if (!sounding) {
            shown = true
        } else if (shown && !queueOpen && !menu && !picking && !reader && !words.focused) {
            delay(MUSIC_CONTROLS_MILLIS)
            shown = false
        }
    }
    // A song the server converts says why and what would play it whole, once, not on every song of the album.
    val reason = ui.output?.reason?.takeIf { preferences?.conversionNotice != false }
    var told by rememberSaveable { mutableStateOf<String?>(null) }
    LaunchedEffect(reason) {
        if (reason != null && reason != told) {
            told = reason
            note = reason
        }
    }
    LaunchedEffect(note) {
        if (note != null) {
            delay(MUSIC_NOTE_MILLIS)
            note = null
        }
    }
    BackHandler(enabled = queueOpen) { queueOpen = false }

    /** Out of the words or off the seek bar, onto the control the viewer left. Asked for by name: the row itself would take focus and show none. */
    fun toControls() {
        if (!marks.of(marks.last).requestIfAttached()) marks.of("music:toggle").requestIfAttached()
    }
    val presence by animateFloatAsState(if (shown) 1f else 0f, tween(if (shown) 180 else 600), label = "controls")
    val aside by animateDpAsState(if (queueOpen) (-190).dp else 0.dp, tween(260), label = "aside")
    Box(
        Modifier.fillMaxSize().background(MusicInk).testTag("music:now").onFocusChanged { inside = it.hasFocus }
            .focusRequester(root).onPreviewKeyEvent { event ->
                val key = event.key
                when {
                    // Back leaves the player on its own release. Left to the app, a Back pressed with a control focused had its
                    // press taken inside the page and its release ignored, so the player stayed (seen on a TV emulator).
                    key == Key.Back && !queueOpen -> {
                        if (event.type == KeyEventType.KeyDown) {
                            backDown = true
                        } else if (event.type == KeyEventType.KeyUp && backDown) {
                            backDown = false
                            // In the words it is the way back to the controls, as Left is.
                            if (words.focused) toControls() else onBack()
                        }
                        true
                    }
                    // The rest of the press that brought the controls back, or opened the queue. A new press is never eaten.
                    swallow == key && (event.type == KeyEventType.KeyUp || event.nativeKeyEvent.repeatCount > 0) -> {
                        if (event.type == KeyEventType.KeyUp) swallow = null
                        true
                    }
                    !shown && isDpad(key) -> {
                        if (event.type == KeyEventType.KeyDown) {
                            shown = true
                            swallow = key
                        }
                        true
                    }
                    else -> {
                        if (event.type == KeyEventType.KeyDown) touched++
                        false
                    }
                }
            }.focusable(!shown)
    ) {
        MusicPhotoImage(
            photo,
            account,
            Modifier.fillMaxSize().graphicsLayer { translationX = aside.toPx() },
            cover = track.artUrl
        )
        Box(
            Modifier.fillMaxSize().graphicsLayer { translationY = (1f - presence) * MusicControlsRoom.toPx() }.background(PlayerFoot)
        )
        AnimatedVisibility(lyricsOpen && !queueOpen, Modifier.fillMaxSize(), enter = fadeIn(tween(240)), exit = fadeOut(tween(200))) {
            Box(Modifier.fillMaxSize().background(LyricsSide)) {
                TvLyrics(
                    host,
                    account,
                    track.id,
                    words,
                    controls = shown,
                    room = with(LocalDensity.current) { controlsHeight.toDp() } + 12.dp,
                    presence = { presence },
                    reader = reader,
                    onLeave = {
                        swallow = Key.DirectionLeft
                        toControls()
                    },
                    modifier = Modifier.align(Alignment.TopEnd).padding(top = 64.dp, end = 48.dp, bottom = 26.dp)
                        .width(MusicLyricsWidth).fillMaxHeight()
                )
            }
        }
        if (!queueOpen) BrowseClockOverlay()
        // Beside the words the song's name has the width the queue leaves it, and as many lines as it needs.
        val beside = lyricsOpen && !queueOpen
        val small = queueOpen || beside
        Column(
            Modifier.align(Alignment.BottomStart).padding(start = 48.dp, bottom = 26.dp)
                .width(if (queueOpen) 480.dp else 864.dp)
        ) {
            Row(
                (if (beside) Modifier.width(400.dp) else Modifier.fillMaxWidth())
                    .graphicsLayer { translationY = (1f - presence) * MusicControlsRoom.toPx() },
                verticalAlignment = Alignment.Bottom
            ) {
                MusicCover(track.artUrl, track.album ?: track.title, if (small) 112.dp else 128.dp, seed = track.albumId ?: track.title)
                Spacer(Modifier.width(20.dp))
                Column(
                    Modifier.weight(1f).semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(
                        track.title,
                        Modifier.testTag("music:now:title").semantics { heading() },
                        style = MusicType.title(track.title, if (small) 30.sp else 36.sp),
                        color = Color.White,
                        maxLines = if (beside) {
                            8
                        } else if (track.title.length > 52) {
                            4
                        } else {
                            2
                        },
                        overflow = TextOverflow.Ellipsis
                    )
                    track.artist?.takeIf(String::isNotBlank)?.let {
                        Text(it, style = MusicType.line, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    track.album?.takeIf(String::isNotBlank)?.let {
                        Text(it, style = MusicType.facts, color = MusicSoft, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                if (!small) NextSong(ui, Modifier.graphicsLayer { alpha = presence })
            }
            Spacer(Modifier.height(12.dp))
            Column(
                Modifier.fillMaxWidth().onSizeChanged { controlsHeight = it.height }.graphicsLayer { alpha = presence }
                    .focusProperties { canFocus = shown && !queueOpen }
            ) {
                MusicTimeline(
                    host,
                    row,
                    sounding,
                    Modifier.focusProperties { canFocus = shown && !queueOpen }.focusRequester(bar).onFocusChanged {
                        barFocused = it.isFocused
                    },
                    barFocused,
                    onDown = {
                        // The rest of a held press must not run on into the queue.
                        swallow = Key.DirectionDown
                        toControls()
                    },
                    onUp = { if (lyricsOpen && words.enter()) swallow = Key.DirectionUp }
                )
                Spacer(Modifier.height(6.dp))
                MusicControls(
                    ui = ui,
                    host = host,
                    sounding = sounding,
                    narrow = queueOpen,
                    heart = rememberSongHeart(account, track.id, catalog) { note = it },
                    marks = marks,
                    modifier = Modifier.focusProperties { canFocus = shown && !queueOpen }
                        .onPreviewKeyEvent {
                            when {
                                it.type != KeyEventType.KeyDown -> false
                                it.key == Key.DirectionDown -> {
                                    queueOpen = true
                                    swallow = Key.DirectionDown
                                    true
                                }
                                it.key == Key.DirectionUp -> {
                                    if (reader) false else bar.requestIfAttached()
                                }
                                else -> false
                            }
                        },
                    lyrics = lyricsOpen,
                    onLyrics = { lyricsOpen = !lyricsOpen },
                    onQueue = { queueOpen = true },
                    onMenu = { menu = true }
                )
            }
        }
        MusicNote(
            note,
            Modifier.align(Alignment.TopStart).padding(start = 48.dp, top = 24.dp).widthIn(max = if (beside) 400.dp else 560.dp)
        )
        AnimatedVisibility(
            queueOpen,
            Modifier.align(Alignment.CenterEnd),
            enter = slideInHorizontally(tween(240)) { it } + fadeIn(tween(160)),
            exit = slideOutHorizontally(tween(200)) { it } + fadeOut(tween(200))
        ) {
            MusicQueuePanel(
                host,
                ui,
                onClear = host::clearUpcoming,
                onClose = { queueOpen = false }
            )
        }
    }
    if (menu) {
        TvMusicMenu(
            track.title,
            musicSongActions(
                track,
                onPlaylist = { picking = true },
                onOpen = onOpen,
                onStop = {
                    host.stop()
                    onBack()
                }
            ),
            facts = ui.output?.label
        ) { menu = false }
    }
    if (picking && account != null) TvPlaylistPicker(account, listOf(track.id)) { picking = false }
}

private const val MUSIC_NOTE_MILLIS = 8_000L

/** Dark enough on the right for resting lines over a white photo, and gone before the photo's left half. */
private val LyricsSide = Brush.horizontalGradient(
    .28f to Color.Transparent,
    .48f to MusicInk.copy(alpha = .72f),
    .64f to MusicInk.copy(alpha = .84f),
    1f to MusicInk.copy(alpha = .86f)
)

private val PlayerFoot = Brush.verticalGradient(
    .3f to Color.Transparent,
    .5f to MusicInk.copy(alpha = .46f),
    .64f to MusicInk.copy(alpha = .72f),
    .8f to MusicInk.copy(alpha = .88f),
    1f to MusicInk.copy(alpha = .97f)
)

/** What the player's More holds about the song that's playing. */
internal fun musicSongActions(
    track: MusicTrack,
    onPlaylist: () -> Unit,
    onOpen: (MediaItem, ArtistRole?) -> Unit,
    onStop: () -> Unit
): List<MusicPageAction> = buildList {
    track.albumId?.let { album ->
        add(
            MusicPageAction("Go to album", "music:now:album", true) {
                onOpen(MediaItem(id = album, name = track.album.orEmpty(), type = "MusicAlbum", albumArtist = track.artist), null)
            }
        )
    }
    track.artistId?.let { artist ->
        add(
            MusicPageAction("Go to artist", "music:now:artist", true) {
                onOpen(MediaItem(id = artist, name = track.artist.orEmpty(), type = "MusicArtist"), ArtistRole.ARTIST)
            }
        )
    }
    add(MusicPageAction("Add to playlist", "music:now:playlist", true, onPlaylist))
    add(MusicPageAction("Stop the music", "music:stop", true, onStop))
}

/** The song after this one, as it will really come: the same one under Repeat this song, the first again under Repeat all. */
@Composable
private fun NextSong(ui: MusicUi, modifier: Modifier) {
    val queue = ui.queue ?: return
    val next = when {
        queue.repeat == "one" -> ui.current
        ui.upNext.isNotEmpty() -> ui.upNext.first()
        queue.repeat == "all" -> ui.played.firstOrNull() ?: ui.current
        else -> null
    } ?: return
    Column(modifier.padding(start = 24.dp).widthIn(max = 260.dp).testTag("music:next-song"), horizontalAlignment = Alignment.End) {
        Text(if (queue.repeat == "one") "Repeating" else "Next", style = MusicType.facts, color = MusicSoft)
        Text(
            next.track.title,
            style = MusicType.song,
            color = Color.White,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.End
        )
    }
}

/** The film player's seek bar for a song. Presses add up and the song moves once they rest, so scrubbing never stutters it. */
@Composable
private fun MusicTimeline(
    host: MusicHost,
    row: MusicRow,
    sounding: Boolean,
    modifier: Modifier,
    barFocused: Boolean,
    onDown: () -> Unit,
    onUp: () -> Unit
) {
    var position by remember(row.entry) { mutableLongStateOf(host.positionMs()) }
    var duration by remember(row.entry) { mutableLongStateOf(host.durationMs() ?: 0L) }
    var target by remember(row.entry) { mutableStateOf<Long?>(null) }
    val held = remember { HeldSeekTracker() }
    LaunchedEffect(row.entry, sounding) {
        while (true) {
            position = host.positionMs()
            duration = host.durationMs() ?: 0L
            delay(500)
        }
    }
    LaunchedEffect(target) {
        val to = target ?: return@LaunchedEffect
        delay(SEEK_REST_MILLIS)
        host.seekTo(to)
        withTimeoutOrNull(1_500) { while (abs(host.positionMs() - to) > 1_500) delay(60) }
        position = host.positionMs()
        target = null
    }
    val at = target ?: position
    PlayerTimeline(
        positionMs = at,
        announcedPositionMs = rememberAnnouncedPosition(!sounding, target, duration, false, at),
        durationMs = duration,
        paused = !sounding,
        seeking = target != null,
        bar = modifier.onPreviewKeyEvent { event ->
            val back = event.key == Key.DirectionLeft
            if (!back && event.key != Key.DirectionRight) return@onPreviewKeyEvent false
            if (event.type == KeyEventType.KeyUp) {
                held.reset()
            } else if (duration > 0) {
                val native = event.nativeKeyEvent
                held.stepMs(native.repeatCount, native.downTime, native.eventTime, duration)?.let { step ->
                    target = ((target ?: position) + if (back) -step else step).coerceIn(0L, (duration - 1_000).coerceAtLeast(0))
                }
            }
            true
        }.playerSeekBarKeys(playPause = host::toggle, down = onDown, up = onUp),
        barFocused = barFocused,
        timeStyle = MusicType.time,
        // A screen reader works the position as a button: each press goes on by one step.
        onOpenSeek = { target = (position + SeekSteps.heldStepMs(0, duration)).coerceAtMost((duration - 1_000).coerceAtLeast(0)) }
    )
}

private const val SEEK_REST_MILLIS = 220L

/** Whether the playing song is a favorite, and the press that changes it. Null while the server hasn't said. */
internal class SongHeart(val on: Boolean?, val toggle: () -> Unit)

@Composable
private fun rememberSongHeart(account: Account?, id: String, catalog: CatalogSession?, onFailed: (String) -> Unit): SongHeart? {
    if (account == null || catalog == null) return null
    val scope = rememberCoroutineScope()
    var on by remember(account.key, id) { mutableStateOf<Boolean?>(null) }
    LaunchedEffect(account.key, id) {
        (catalog.call(account) { item(account, id) } as? ClientResult.Success)?.let { on = it.value.userData.isFavorite }
    }
    return SongHeart(on) {
        val before = on ?: return@SongHeart
        on = !before
        scope.launch {
            when (val answer = catalog.call(account) { favorite(account, id, !before) }) {
                is ClientResult.Failure -> {
                    on = before
                    onFailed(answer.error.message)
                }
                is ClientResult.Success -> on = answer.value.isFavorite
            }
        }
    }
}

/** Which control the viewer was on, so coming back down from the seek bar lands there. */
private class MusicControlMarks {
    var last = "music:toggle"
    private val requesters = mutableMapOf<String, FocusRequester>()

    fun of(tag: String) = requesters.getOrPut(tag) { FocusRequester() }
}

private fun Modifier.mark(marks: MusicControlMarks, tag: String): Modifier =
    focusRequester(marks.of(tag)).onFocusChanged { if (it.isFocused) marks.last = tag }

@Composable
private fun MusicControls(
    ui: MusicUi,
    host: MusicHost,
    sounding: Boolean,
    narrow: Boolean,
    heart: SongHeart?,
    marks: MusicControlMarks,
    modifier: Modifier,
    lyrics: Boolean,
    onLyrics: () -> Unit,
    onQueue: () -> Unit,
    onMenu: () -> Unit
) {
    val repeat = ui.queue?.repeat ?: "off"
    val shuffled = ui.queue?.shuffled == true
    Box(
        modifier.fillMaxWidth().height(56.dp)
            // Coming down from the seek bar lands on the control the viewer left, Play the first time.
            .focusProperties { onEnter = { marks.of(marks.last).requestFocus() } }.focusGroup().testTag("music:transport")
    ) {
        Row(Modifier.align(Alignment.CenterStart), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            if (heart != null && !narrow) {
                MusicIconButton(
                    tvIcon(if (heart.on == true) "heart" else "heart-outline"),
                    if (heart.on == true) "Remove from favorites" else "Add to favorites",
                    "music:now:favorite",
                    heart.toggle,
                    modifier = Modifier.mark(marks, "music:now:favorite"),
                    filled = false,
                    enabled = heart.on != null
                )
            }
            MusicIconButton(
                tvIcon("shuffle"),
                if (shuffled) "Shuffle on" else "Shuffle off",
                "music:shuffle-mode",
                host::toggleShuffle,
                on = shuffled,
                modifier = Modifier.mark(marks, "music:shuffle-mode"),
                filled = false
            )
        }
        Row(
            Modifier.align(Alignment.Center),
            horizontalArrangement = Arrangement.spacedBy(20.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            MusicIconButton(
                syncIcon("previous"),
                "Previous",
                "music:previous",
                host::previous,
                modifier = Modifier.mark(marks, "music:previous"),
                filled = false,
                caption = false
            )
            Surface(
                onClick = host::toggle,
                modifier = Modifier.musicRing().size(56.dp).then(Modifier.mark(marks, "music:toggle")).testTag("music:toggle").semantics {
                    contentDescription = if (sounding) "Pause" else "Play"
                },
                shape = ClickableSurfaceDefaults.shape(CircleShape),
                scale = ClickableSurfaceDefaults.scale(focusedScale = 1f),
                colors = ClickableSurfaceDefaults.colors(
                    containerColor = Color.White.copy(alpha = .24f),
                    contentColor = Color.White,
                    focusedContainerColor = Color.White,
                    focusedContentColor = MusicInk,
                    pressedContainerColor = Color.White,
                    pressedContentColor = MusicInk
                ),
                border = ClickableSurfaceDefaults.border(focusedBorder = Border.None)
            ) {
                Box(Modifier.size(56.dp), contentAlignment = Alignment.Center) {
                    Icon(syncIcon(if (sounding) "pause" else "play"), null, Modifier.size(30.dp))
                }
            }
            MusicIconButton(
                syncIcon("next"),
                "Next",
                "music:next",
                host::next,
                modifier = Modifier.mark(marks, "music:next"),
                filled = false,
                // Never disabled: a control that goes dead under the remote's focus strands it.
                caption = false,
                on = false
            )
        }
        Row(Modifier.align(Alignment.CenterEnd), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            MusicIconButton(
                tvIcon(if (repeat == "one") "repeat-one" else "repeat"),
                when (repeat) {
                    "one" -> "Repeat this song"
                    "all" -> "Repeat all"
                    else -> "Repeat off"
                },
                "music:repeat",
                host::cycleRepeat,
                on = repeat != "off",
                modifier = Modifier.mark(marks, "music:repeat"),
                filled = false
            )
            if (!narrow) {
                MusicIconButton(
                    tvIcon("lyrics"),
                    "Lyrics",
                    "music:now:lyrics",
                    onLyrics,
                    on = lyrics,
                    modifier = Modifier.mark(marks, "music:now:lyrics").semantics { stateDescription = if (lyrics) "On" else "Off" },
                    filled = false
                )
                MusicIconButton(
                    tvIcon("queue"),
                    "Up next",
                    "music:now:queue",
                    onQueue,
                    modifier = Modifier.mark(marks, "music:now:queue"),
                    filled = false
                )
                MusicIconButton(
                    tvIcon("more"),
                    "More",
                    "music:now:more",
                    onMenu,
                    modifier = Modifier.mark(marks, "music:now:more"),
                    filled = false
                )
            }
        }
    }
}

/** A short word at the top of the player: why a song is converted, or a press that didn't work. */
@Composable
private fun BoxScope.MusicNote(text: String?, modifier: Modifier) {
    var last by remember { mutableStateOf("") }
    if (text != null) last = text
    AnimatedVisibility(text != null, modifier, enter = fadeIn(), exit = fadeOut()) {
        Text(
            last,
            Modifier.widthIn(max = 560.dp).background(Color(0xF0161A26), RoundedCornerShape(12.dp))
                .padding(horizontal = 18.dp, vertical = 12.dp).testTag("music:note").semantics { liveRegion = LiveRegionMode.Polite },
            style = MusicType.facts,
            color = Color.White
        )
    }
}

private const val MUSIC_UNDO = "undo"

/** The song at [place] in the panel, which holds one more row while Undo stands at [undoAt]. */
private fun musicRow(place: Int, undoAt: Int?): Int = if (undoAt != null && place > undoAt) place - 1 else place

internal fun clearedWords(cleared: MusicCleared): String =
    if (cleared.coming.size == 1) "Cleared 1 song" else "Cleared ${cleared.coming.size} songs"

/**
 * What plays next, over the player's right side. Only the song with focus shows Move and Remove. Move picks the song
 * up: Up and Down carry it, OK puts it down, Back puts it back. Back or Left closes the panel.
 */
@Composable
private fun MusicQueuePanel(host: MusicHost, ui: MusicUi, onClear: () -> Unit, onClose: () -> Unit) {
    val list = rememberLazyListState()
    var lift by remember { mutableStateOf<MusicLift?>(null) }
    val rows = ui.upNext.withLift(lift, MusicRow::entry)
    val focus = remember { mutableMapOf<String, FocusRequester>() }
    val empty = remember { FocusRequester() }
    var inside by remember { mutableStateOf(false) }
    var spoken by remember { mutableStateOf("") }
    val artist = ui.current?.track?.artist
    val mixed = rows.any { it.track.artist != artist }

    fun base(): Int = (ui.queue?.let { q -> q.order.indexOf(q.current) } ?: 0) + 1
    fun hold() = list.requestScrollToItem(list.firstVisibleItemIndex, list.firstVisibleItemScrollOffset)
    fun drop() {
        val moved = lift ?: return
        if (ui.upNext.getOrNull(moved.index)?.entry == moved.entry) {
            lift = null
        } else {
            lift = moved.copy(dropped = true)
            host.move(moved.entry, base() + moved.index)
        }
        spoken = "Now ${moved.index + 1} of ${rows.size}"
    }
    fun leaveFor(entry: String) {
        val index = rows.indexOfFirst { it.entry == entry }
        val to = rows.getOrNull(index + 1) ?: rows.getOrNull(index - 1)
        if (to != null) focus[to.entry]?.requestIfAttached()
    }

    // The queue as saved has caught up with the drop, or refused it: either way its own order is the truth again.
    LaunchedEffect(lift, ui.upNext) {
        val moved = lift ?: return@LaunchedEffect
        if (ui.upNext.none { it.entry == moved.entry }) {
            lift = null
        } else if (moved.dropped) {
            if (ui.upNext.getOrNull(moved.index)?.entry != moved.entry) delay(1_500)
            lift = null
        }
    }
    // Undo stands where the song was. It goes with the panel, and while a song is carried.
    val removed = ui.removed.takeIf { lift == null }
    val cleared = ui.cleared.takeIf { lift == null }
    val undo = remember { FocusRequester() }
    var back by remember { mutableStateOf<String?>(null) }
    androidx.compose.runtime.DisposableEffect(host) { onDispose { host.forgetRemoved() } }
    // A song put back takes the remote: it stands where the pressed Undo was.
    LaunchedEffect(back, rows.any { it.entry == back }) {
        val entry = back ?: return@LaunchedEffect
        if (rows.none { it.entry == entry }) {
            // It couldn't be put back; the remote goes to the first song instead, below.
            delay(2_000)
            back = null
            return@LaunchedEffect
        }
        repeat(12) {
            withFrameNanos { }
            if (focus[entry]?.requestIfAttached() == true) {
                back = null
                return@LaunchedEffect
            }
        }
        back = null
    }
    // The song with focus can start playing and leave the list: the remote goes to what's first now.
    LaunchedEffect(cleared != null) {
        if (cleared == null) return@LaunchedEffect
        repeat(12) {
            withFrameNanos { }
            if (undo.requestIfAttached()) return@LaunchedEffect
        }
    }
    LaunchedEffect(inside, rows.firstOrNull()?.entry, back) {
        if (inside || back != null) return@LaunchedEffect
        repeat(12) {
            withFrameNanos { }
            val first = rows.getOrNull(list.firstVisibleItemIndex) ?: rows.firstOrNull()
            val to = when {
                cleared != null -> undo
                first == null -> empty
                else -> focus[first.entry]
            }
            if (to?.requestIfAttached() == true) return@LaunchedEffect
        }
    }
    BackHandler(enabled = lift?.dropped == false) {
        hold()
        lift = null
    }
    Column(
        Modifier.fillMaxHeight().width(MusicQueueWidth).background(MusicPanel).testTag("music:queue")
            .semantics { paneTitle = "Up next" }
            .onFocusChanged { inside = it.hasFocus }
            .musicLiftKeys(
                { lift },
                rows.lastIndex,
                onMove = { to ->
                    hold()
                    lift = lift?.copy(index = to)
                    spoken = "${to + 1} of ${rows.size}"
                },
                onDrop = ::drop
            )
            .focusProperties { onExit = { cancelFocusChange() } }.focusGroup()
    ) {
        LaunchedEffect(lift?.index) {
            val at = lift?.index ?: return@LaunchedEffect
            val info = list.layoutInfo
            val seen = info.visibleItemsInfo.firstOrNull { it.index == at }
            val bottom = info.viewportEndOffset - info.afterContentPadding
            if (seen == null || seen.offset < 0 || seen.offset + seen.size > bottom) {
                list.animateScrollToItem((at - 3).coerceAtLeast(0))
            }
        }
        Row(
            Modifier.fillMaxWidth().padding(start = 30.dp, end = 24.dp, top = 26.dp, bottom = 8.dp).height(46.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            MusicHeading(if (lift?.dropped == false) "Move with Up and Down" else "Up next", Modifier.weight(1f))
            if (rows.isNotEmpty() && lift == null) {
                Surface(
                    onClick = onClear,
                    shape = ClickableSurfaceDefaults.shape(CircleShape),
                    scale = ClickableSurfaceDefaults.scale(focusedScale = 1f),
                    colors = ClickableSurfaceDefaults.colors(
                        containerColor = Color(0x2EFFFFFF),
                        contentColor = Color.White,
                        focusedContainerColor = MusicFocus,
                        focusedContentColor = MusicInk,
                        pressedContainerColor = MusicFocus,
                        pressedContentColor = MusicInk
                    ),
                    modifier = Modifier.testTag("music:clear-upcoming").semantics { contentDescription = "Clear up next" }
                ) { Text("Clear", Modifier.padding(horizontal = 20.dp, vertical = 9.dp), style = MusicType.songDetail) }
            }
        }
        Box(Modifier.semantics { liveRegion = LiveRegionMode.Polite }.semantics { if (spoken.isNotEmpty()) contentDescription = spoken })
        if (rows.isEmpty()) {
            Column(
                Modifier.padding(horizontal = 30.dp, vertical = 12.dp).focusRequester(empty).onPreviewKeyEvent {
                    if (it.key == Key.DirectionLeft && it.type == KeyEventType.KeyDown) onClose()
                    it.key == Key.DirectionLeft
                }.focusable(),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text("Nothing after this song.", style = MusicType.song, color = Color.White)
                Text("Hold OK on any song or album to put it here.", style = MusicType.songDetail, color = MusicSoft)
            }
        }
        LazyColumn(
            Modifier.fillMaxSize(),
            state = list,
            contentPadding = PaddingValues(start = 16.dp, end = 24.dp, top = 6.dp, bottom = 40.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            val undoAt = if (cleared != null) 0 else removed?.place(ui)?.coerceIn(0, rows.size)
            items(
                rows.size + (if (undoAt == null) 0 else 1),
                key = { if (it == undoAt) MUSIC_UNDO else rows[musicRow(it, undoAt)].entry }
            ) { place ->
                if (place == undoAt && cleared != null) {
                    MusicSongRow(
                        title = "Undo",
                        tag = "music:queue:undo",
                        below = clearedWords(cleared),
                        belowAlways = true,
                        label = "Undo. ${clearedWords(cleared)}.",
                        onClick = {
                            back = cleared.coming.first()
                            spoken = "Up next is back."
                            host.putBackCleared()
                        },
                        modifier = Modifier.focusRequester(undo).onPreviewKeyEvent {
                            if (it.key == Key.DirectionLeft && it.type == KeyEventType.KeyDown) onClose()
                            it.key == Key.DirectionLeft
                        },
                        outer = Modifier.animateItem(fadeInSpec = null, fadeOutSpec = null)
                    )
                    return@items
                }
                if (place == undoAt && removed != null) {
                    MusicSongRow(
                        title = "Undo",
                        tag = "music:queue:undo",
                        below = "Removed ${removed.row.track.title}",
                        belowAlways = true,
                        label = "Undo. Puts ${removed.row.track.title} back.",
                        onClick = {
                            back = removed.row.entry
                            spoken = "${removed.row.track.title} is back."
                            host.putBack()
                        },
                        modifier = Modifier.onPreviewKeyEvent {
                            if (it.key == Key.DirectionLeft && it.type == KeyEventType.KeyDown) onClose()
                            it.key == Key.DirectionLeft
                        },
                        outer = Modifier.animateItem(fadeInSpec = null, fadeOutSpec = null)
                    )
                    return@items
                }
                val index = musicRow(place, undoAt)
                val upcoming = rows[index]
                val entry = upcoming.entry
                val requester = remember { FocusRequester() }
                androidx.compose.runtime.DisposableEffect(entry) {
                    focus[entry] = requester
                    onDispose { if (focus[entry] === requester) focus.remove(entry) }
                }
                val lifted = lift?.entry == entry && lift?.dropped == false
                val remove = {
                    spoken = "Removed ${upcoming.track.title}. Undo is where it was."
                    leaveFor(entry)
                    host.remove(entry)
                }
                MusicSongRow(
                    title = upcoming.track.title,
                    tag = "music:queue:$entry",
                    below = upcoming.track.artist?.takeIf(String::isNotBlank),
                    belowAlways = mixed,
                    time = upcoming.track.durationTicks?.takeIf { it > 0 }?.let { formatMusicTime(it / 10_000) },
                    moving = lifted,
                    onClick = {
                        leaveFor(entry)
                        host.jump(entry)
                    },
                    modifier = Modifier.focusRequester(requester).onPreviewKeyEvent {
                        if (it.key == Key.DirectionLeft && it.type == KeyEventType.KeyDown) onClose()
                        it.key == Key.DirectionLeft
                    },
                    outer = Modifier.animateItem(fadeInSpec = null, fadeOutSpec = null),
                    actions = listOf(
                        MusicRowAction(tvIcon("move"), "Move ${upcoming.track.title}", "music:queue:move:$entry") {
                            lift = MusicLift(entry, index)
                            spoken = "Moving. Up and Down carry it, OK puts it down."
                        },
                        MusicRowAction(
                            touchActionIcon("close"),
                            "Remove ${upcoming.track.title}",
                            "music:queue:remove:$entry",
                            run = remove
                        )
                    ),
                    readerActions = buildList {
                        fun step(label: String, to: Int) = CustomAccessibilityAction(label) {
                            host.move(entry, base() + to)
                            true
                        }
                        if (index > 0) add(step("Move up", index - 1))
                        if (index < rows.lastIndex) add(step("Move down", index + 1))
                        add(
                            CustomAccessibilityAction("Remove") {
                                remove()
                                true
                            }
                        )
                    }
                )
            }
        }
    }
}
