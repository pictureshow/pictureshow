/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxDefaults
import androidx.compose.material3.SwipeToDismissBoxState
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.util.lerp
import androidx.compose.ui.zIndex
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.pictureshow.core.MediaItem
import app.pictureshow.core.music.ArtistRole
import app.pictureshow.core.tr
import app.pictureshow.core.trIn
import app.pictureshow.ui.DarkLook
import app.pictureshow.ui.PlayerLook
import app.pictureshow.ui.TouchLook
import app.pictureshow.ui.look.Slider
import coil3.compose.AsyncImage
import kotlin.math.roundToInt
import kotlinx.coroutines.launch
import org.koin.compose.koinInject

/**
 * The music player, laid out like the film player: the artist's photo, then the cover, the song and its controls over
 * the photo's foot. The queue waits at the bottom edge and is drawn up over it, or stands beside it on a big tablet.
 */
@Composable
internal fun TouchMusicNow(
    host: MusicHost,
    onBack: () -> Unit,
    sheet: MusicPlayerSheet = rememberCoroutineScope().let { scope -> remember { MusicPlayerSheet(scope, open = true) } },
    catalog: CatalogSession? = null,
    onOpen: (MediaItem, ArtistRole?) -> Unit = { _, _ -> },
    /** True while the travelling cover stands in for this one. */
    coverHidden: () -> Boolean = { false },
    /** False while the player waits out of sight, where its clock has nobody to tell. */
    running: Boolean = true,
    onCover: (Rect) -> Unit = {}
) {
    val ui by host.state.collectAsStateWithLifecycle()
    var lyrics by rememberSaveable { mutableStateOf(false) }
    val row = ui.current ?: return
    val account = ui.account
    val source = remember(row.track) { row.track.photoSource() }
    val photo = rememberMusicPhoto(account, source)
    val ground = MaterialTheme.colorScheme.background
    val density = LocalDensity.current
    var root by remember { mutableStateOf<LayoutCoordinates?>(null) }
    var wordsHeight by remember { mutableIntStateOf(0) }
    var footHeight by remember { mutableIntStateOf(0) }
    // No photo to stand on: only the wash of the cover, so the cover itself takes the room a photo would have.
    var washed by remember { mutableStateOf(photo is MusicPhoto.Cover && row.track.artUrl != null) }
    val dim by animateFloatAsState(if (lyrics) LYRICS_DIM else 0f, tween(240), label = "dim")
    BoxWithConstraints(
        Modifier.fillMaxSize().testTag("music:now").onGloballyPositioned { root = it }
            .draggable(
                rememberDraggableState { sheet.drag(it) },
                Orientation.Vertical,
                onDragStopped = { sheet.settle(it) }
            )
    ) {
        val short = maxHeight < 480.dp && maxWidth > maxHeight
        val beside = !short && maxWidth >= 840.dp
        val full = maxHeight
        val panelWidth = if (beside) 380.dp else 0.dp
        // The photo, and the ground it runs into.
        MusicPhotoImage(
            photo,
            account,
            when {
                short -> Modifier.fillMaxHeight().width(maxWidth * 0.6f)
                beside -> Modifier.fillMaxHeight().width(maxWidth - panelWidth)
                else -> Modifier.fillMaxWidth().height(maxHeight * 0.66f)
            }.drawWithContent {
                drawContent()
                if (dim > 0f) drawRect(ground.copy(alpha = dim))
                drawRect(Brush.verticalGradient(0f to PlayerLook.shade.copy(alpha = 0.3f), 0.2f to Color.Transparent))
                if (short) {
                    drawRect(Brush.horizontalGradient(0.35f to Color.Transparent, 0.8f to ground.copy(alpha = 0.82f), 1f to ground))
                } else {
                    // Up past the words however many lines they take, so they never stand on a bare photo.
                    val bottom = full.toPx()
                    val words = ((bottom - footHeight - wordsHeight - 72.dp.toPx()) / size.height).coerceIn(0.15f, 0.7f)
                    val solid = ((bottom - footHeight - wordsHeight + 24.dp.toPx()) / size.height).coerceIn(words + 0.1f, 1f)
                    drawRect(
                        Brush.verticalGradient(
                            words to Color.Transparent,
                            (words + solid) / 2 to ground.copy(alpha = 0.55f),
                            solid to ground.copy(alpha = if (solid < 1f) 0.9f else 1f),
                            1f to ground
                        )
                    )
                }
            },
            cover = source.cover,
            onCover = { washed = it }
        )
        val safeTop = WindowInsets.safeDrawing.asPaddingValues().calculateTopPadding()
        // Sideways it stands beside the song, between the edge's Back button and the words.
        val top = if (short) safeTop + 8.dp else safeTop + 60.dp
        val under = with(density) { (if (short) footHeight else footHeight + wordsHeight).toDp() }
        val room = minOf(
            if (short) maxWidth * 0.48f - 136.dp else maxWidth - panelWidth - touchMargin() * 2,
            maxHeight - top - under - if (short) 12.dp else 28.dp,
            BIG_COVER_LARGEST
        )
        val coverUp = washed && !lyrics && footHeight > 0 && wordsHeight > 0 && room >= BIG_COVER_SMALLEST
        Box(Modifier.fillMaxSize().graphicsLayer { alpha = 0.6f * sheet.queue }.background(ground))
        Box(Modifier.fillMaxSize().padding(end = panelWidth).graphicsLayer { alpha = 1f - 0.55f * sheet.queue }) {
            // Over the photo, from under the top buttons down to the cover and title, which stay where they are.
            AnimatedVisibility(
                lyrics && running,
                if (short) {
                    Modifier.align(Alignment.TopStart).width(this@BoxWithConstraints.maxWidth * 0.48f)
                        .padding(bottom = with(density) { footHeight.toDp() })
                } else {
                    Modifier.align(Alignment.TopCenter).widthIn(max = 620.dp).fillMaxWidth()
                        .padding(bottom = with(density) { (footHeight + wordsHeight).toDp() })
                },
                enter = fadeIn(tween(240)),
                exit = fadeOut(tween(200))
            ) {
                TouchLyrics(
                    host,
                    account,
                    row.track.id,
                    Modifier.fillMaxSize().windowInsetsPadding(
                        WindowInsets.safeDrawing.only(
                            if (short) {
                                WindowInsetsSides.Top + WindowInsetsSides.Start
                            } else {
                                WindowInsetsSides.Top +
                                    WindowInsetsSides.Horizontal
                            }
                        )
                    ).padding(top = 56.dp)
                )
            }
            if (coverUp) {
                Box(
                    (if (short) Modifier.fillMaxWidth(0.48f).padding(start = 64.dp) else Modifier.align(Alignment.TopCenter))
                        .padding(top = top, bottom = under).fillMaxHeight(),
                    contentAlignment = Alignment.Center
                ) {
                    BigCover(row, Modifier.size(room), coverHidden) { at ->
                        root?.takeIf { it.isAttached }?.let { onCover(it.localBoundingBoxOf(at)) }
                    }
                }
            }
            MusicNowTop(host, ui, row, catalog, onBack, onOpen, lyrics = lyrics.takeIf { beside }, onLyrics = { lyrics = !lyrics })
            Column(
                Modifier.align(if (short) Alignment.BottomEnd else Alignment.BottomCenter)
                    .then(
                        if (short) {
                            Modifier.width(
                                this@BoxWithConstraints.maxWidth * 0.52f
                            )
                        } else {
                            Modifier.widthIn(max = 620.dp).fillMaxWidth()
                        }
                    )
                    .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
                    .padding(bottom = with(density) { footHeight.toDp() })
                    .onSizeChanged { wordsHeight = it.height }
                    .animateContentSize()
                    .padding(horizontal = touchMargin())
            ) {
                MusicNowSong(ui, row, catalog, short, coverBeside = !coverUp, coverHidden) { at ->
                    root?.takeIf { it.isAttached }?.let { onCover(it.localBoundingBoxOf(at)) }
                }
                MusicNowSeek(host, ui, row, running = ui.isPlaying && running)
                MusicNowControls(host, ui, short)
            }
        }
        if (beside) {
            Box(
                Modifier.align(Alignment.CenterEnd).fillMaxHeight().width(panelWidth)
                    .windowInsetsPadding(WindowInsets.statusBars).padding(top = 12.dp, end = 12.dp)
                    .clip(
                        RoundedCornerShape(topStart = TouchLook.panelRadius, topEnd = TouchLook.panelRadius)
                    ).background(MaterialTheme.colorScheme.surfaceContainer)
            ) {
                MusicQueue(host, ui, sheet = null)
            }
            LaunchedEffect(Unit) { footHeight = with(density) { 24.dp.roundToPx() } }
        } else {
            MusicQueuePanel(host, ui, sheet, full, short, lyrics, onLyrics = { lyrics = !lyrics }) { footHeight = it }
        }
    }
}

@Composable
private fun BoxScope.MusicNowTop(
    host: MusicHost,
    ui: MusicUi,
    row: MusicRow,
    catalog: CatalogSession?,
    onBack: () -> Unit,
    onOpen: (MediaItem, ArtistRole?) -> Unit,
    /** Whether the words are open, where the button is here: beside the open queue there is no foot to hold it. */
    lyrics: Boolean?,
    onLyrics: () -> Unit
) {
    var picking by rememberSaveable { mutableStateOf(false) }
    val destination = host.castDestination()
    Row(
        Modifier.align(Alignment.TopCenter).fillMaxWidth()
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))
            .padding(horizontal = 6.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        MusicDiscButton("chevron-down", tr("Close the player"), Modifier.testTag("touch:back"), onClick = onBack)
        Box(Modifier.weight(1f))
        if (lyrics != null) {
            MusicDiscButton(
                "lyrics",
                tr("Lyrics"),
                Modifier.testTag("music:now:lyrics").semantics { stateDescription = if (lyrics) tr("On") else tr("Off") },
                on = lyrics,
                onClick = onLyrics
            )
        }
        MusicDiscButton(
            if (destination == null) "cast" else "casting",
            destination?.let { tr("Playing on {device}. Change device", "device" to it) }
                ?: tr("Play on"),
            Modifier.testTag("music:play-on"),
            on = destination != null,
            onClick = host::openCastChooser
        )
        MusicMenuButton(tr("More"), Modifier.testTag("music:now:more"), disc = true) {
            buildList {
                row.track.albumId?.takeIf { catalog != null }?.let { album ->
                    add(
                        MusicPageAction(tr("Go to album"), "music:now:album", true) {
                            onOpen(
                                MediaItem(
                                    id = album,
                                    name = row.track.album.orEmpty(),
                                    type = "MusicAlbum",
                                    albumArtist = row.track.artist
                                ),
                                null
                            )
                        }
                    )
                }
                (row.track.artistId ?: row.track.albumArtistId)?.takeIf { catalog != null }?.let { artist ->
                    add(
                        MusicPageAction(tr("Go to artist"), "music:now:artist", true) {
                            val role = if (row.track.artistId == null) ArtistRole.ALBUM_ARTIST else ArtistRole.ARTIST
                            onOpen(MediaItem(id = artist, name = row.track.artist.orEmpty(), type = "MusicArtist"), role)
                        }
                    )
                }
                add(MusicPageAction(tr("Add to playlist"), "music:now:playlist", true) { picking = true })
                add(MusicPageAction(tr("Stop"), "music:stop", ui.outputActive, host::stop))
                add(MusicPageAction(tr("Stop and clear"), "music:clear", true, host::clear))
            }
        }
    }
    if (picking) ui.account?.let { TouchPlaylistPicker(it, listOf(row.track.id)) { picking = false } }
}

private val BIG_COVER_SMALLEST = 160.dp
private val BIG_COVER_LARGEST = 420.dp

/** The cover where a photo would be: the bar's own picture at once, then a copy sharp enough for its size over it. */
@Composable
private fun BigCover(row: MusicRow, modifier: Modifier, hidden: () -> Boolean, onPlaced: (LayoutCoordinates) -> Unit) {
    Box(
        modifier.onGloballyPositioned(onPlaced).graphicsLayer { alpha = if (hidden()) 0f else 1f }
            .shadow(24.dp, MaterialTheme.shapes.medium).testTag("music:art")
    ) {
        val seed = row.track.albumId ?: row.track.id
        MusicCover(row.track.artUrl, seed, row.track.album, Modifier.fillMaxSize(), MaterialTheme.shapes.medium)
        AsyncImage(
            model = row.track.artUrl?.replace("maxWidth=512", "maxWidth=1200"),
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize().clip(MaterialTheme.shapes.medium)
        )
    }
}

@Composable
private fun MusicNowSong(
    ui: MusicUi,
    row: MusicRow,
    catalog: CatalogSession?,
    short: Boolean,
    /** False while the cover stands large above the song. */
    coverBeside: Boolean,
    coverHidden: () -> Boolean,
    onCover: (LayoutCoordinates) -> Unit
) {
    Row(Modifier.fillMaxWidth().padding(bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        if (coverBeside) {
            MusicCover(
                row.track.artUrl,
                row.track.albumId ?: row.track.id,
                row.track.album,
                Modifier.size(if (short) 72.dp else 92.dp).onGloballyPositioned(onCover)
                    .graphicsLayer { alpha = if (coverHidden()) 0f else 1f }.shadow(12.dp, MaterialTheme.shapes.small).testTag("music:art")
            )
        }
        Column(Modifier.weight(1f).padding(start = if (coverBeside) 14.dp else 0.dp)) {
            BoxWithConstraints {
                val full = musicTitleSize(row.track.title, if (short) 20 else 24)
                // One long word is drawn smaller rather than broken in two, but never below the size of the lines under it.
                val measurer = rememberTextMeasurer()
                val style = LocalTextStyle.current.copy(fontSize = full, fontWeight = FontWeight.Bold, letterSpacing = 0.sp)
                // The measurer is a new one when the screen's density or the text size changes.
                val word = remember(row.track.title, style, measurer) {
                    val widths = unbrokenWords(row.track.title).map {
                        measurer.measure(it, style, maxLines = 1, softWrap = false).size.width
                    }
                    widths.maxOrNull() ?: 0
                }
                val fits = full.value * (constraints.maxWidth - 2) / word.coerceAtLeast(1)
                val size = fits.coerceIn(minOf(MUSIC_TITLE_SMALLEST, full.value), full.value).sp
                Text(
                    row.track.title,
                    Modifier.testTag("music:now:title").semantics { liveRegion = LiveRegionMode.Polite },
                    fontSize = size,
                    lineHeight = size * 1.18f,
                    letterSpacing = 0.sp,
                    fontWeight = FontWeight.Bold,
                    color = DarkLook.text,
                    maxLines = if (short) {
                        2
                    } else if (LocalDensity.current.fontScale > 1.4f) {
                        4
                    } else {
                        8
                    },
                    overflow = TextOverflow.Ellipsis
                )
            }
            row.track.artist?.takeIf(String::isNotBlank)?.let {
                Text(
                    it,
                    Modifier.padding(top = 3.dp),
                    style = MaterialTheme.typography.bodyLarge,
                    color = DarkLook.second,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            row.track.album?.takeIf(String::isNotBlank)?.let {
                Text(
                    it,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        rememberMusicHeart(ui.account, row.track.id, catalog)?.let { heart ->
            MusicIconButton(
                if (heart.on) "heart" else "heart-outline",
                if (heart.on) tr("Remove from favorites") else tr("Add to favorites"),
                Modifier.testTag("music:now:favorite"),
                size = 26.dp,
                on = heart.on,
                onClick = heart.toggle
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MusicNowSeek(host: MusicHost, ui: MusicUi, row: MusicRow, running: Boolean) {
    val preferences by koinInject<PlaybackPreferencesStore>().values.collectAsState(null)
    val state = rememberMusicPosition(host, row.entry, running)
    val (position, duration) = state.value
    var seeking by remember(row.entry) { mutableStateOf<Float?>(null) }
    val total = duration?.takeIf { it > 0 }
    val shown = seeking ?: total?.let { (position.toFloat() / it).coerceIn(0f, 1f) } ?: 0f
    val now = total?.let { (shown * it).toLong() } ?: position
    Slider(
        value = shown,
        onValueChange = { seeking = it },
        enabled = total != null,
        onValueChangeFinished = {
            seeking?.let { at -> total?.let { host.seekTo((at * it).toLong()) } }
            seeking = null
        },
        // The slider keeps room for its thumb at both ends; here its line starts and ends with the words.
        modifier = Modifier.layout { measurable, constraints ->
            val room = 16.dp.roundToPx()
            val placed = measurable.measure(
                constraints.copy(minWidth = constraints.maxWidth + room, maxWidth = constraints.maxWidth + room)
            )
            layout(constraints.maxWidth, placed.height) { placed.place(-room / 2, 0) }
        }.height(36.dp).testTag("music:seek").semantics {
            contentDescription = tr("Seek")
            stateDescription = total?.let {
                // For translators: how far into the song: "1:12 of 3:40".
                tr("{position} of {total}", "position" to formatMusicTime(now), "total" to formatMusicTime(it))
            } ?: tr("{time} of unknown", "time" to formatMusicTime(now))
        },
        thumb = {
            Box(
                Modifier.size(if (seeking == null) 16.dp else 22.dp).background(MaterialTheme.colorScheme.tertiary, CircleShape)
            )
        },
        track = { at ->
            val line = MaterialTheme.colorScheme.tertiary
            val rest = DarkLook.track
            Box(
                Modifier.fillMaxWidth().height(4.dp).clip(CircleShape).drawWithContent {
                    drawRect(rest)
                    drawRect(line, size = Size(size.width * at, size.height))
                }
            )
        }
    )
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        val small = MaterialTheme.typography.bodySmall
        val quiet = MaterialTheme.colorScheme.onSurfaceVariant
        Text(formatMusicTime(now), Modifier.widthIn(min = 44.dp).clearAndSetSemantics {}, style = small, color = quiet)
        Text(
            ui.output?.name.orEmpty(),
            Modifier.weight(1f).testTag("music:output"),
            style = small,
            color = quiet,
            textAlign = TextAlign.Center,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Text(
            total?.let(::formatMusicTime).orEmpty(),
            Modifier.widthIn(min = 44.dp).clearAndSetSemantics {},
            style = small,
            color = quiet,
            textAlign = TextAlign.End
        )
    }
    if (preferences?.conversionNotice != false) {
        ui.output?.reason?.let { reason ->
            Text(
                reason,
                Modifier.fillMaxWidth().padding(top = 4.dp).testTag("music:conversion").semantics { liveRegion = LiveRegionMode.Polite },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center
            )
        }
    }
}

@Composable
private fun MusicNowControls(host: MusicHost, ui: MusicUi, short: Boolean) {
    val shuffled = ui.queue?.shuffled == true
    val repeat = ui.queue?.repeat ?: "off"
    Row(
        Modifier.fillMaxWidth().padding(top = if (short) 2.dp else 10.dp, bottom = if (short) 6.dp else 16.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        MusicIconButton(
            "shuffle",
            tr("Shuffle"),
            Modifier.offset(x = (-12).dp).testTag("music:shuffle-mode"),
            on = shuffled,
            state = if (shuffled) tr("On") else tr("Off"),
            onClick = host::toggleShuffle
        )
        MusicIconButton(
            "previous",
            tr("Previous"),
            Modifier.testTag("music:previous"),
            size = 32.dp,
            target = 56.dp,
            onClick = host::previous
        )
        Box(
            Modifier.size(if (short) 60.dp else 76.dp).clip(CircleShape).background(Color.White)
                .clickable(role = androidx.compose.ui.semantics.Role.Button, onClick = host::toggle).testTag("music:toggle"),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                remember(ui.sounding) { musicIcon(if (ui.sounding) "pause" else "play") },
                if (ui.sounding) tr("Pause") else tr("Play"),
                Modifier.size(if (short) 32.dp else 40.dp),
                tint = DarkLook.page
            )
        }
        MusicIconButton(
            "next",
            tr("Next"),
            Modifier.testTag("music:next"),
            size = 32.dp,
            target = 56.dp,
            enabled = host.hasNext(),
            onClick = host::next
        )
        MusicIconButton(
            if (repeat == "one") "repeat-one" else "repeat",
            tr("Repeat"),
            Modifier.offset(x = 12.dp).testTag("music:repeat"),
            on = repeat != "off",
            state = when (repeat) {
                "one" -> tr("This song")
                "all" -> trIn("repeat", "All")
                else -> trIn("repeat", "Off")
            },
            onClick = host::cycleRepeat
        )
    }
}

/** How far the photo steps back behind the words: resting lines stay readable over a white one. */
private const val LYRICS_DIM = 0.8f

/** The player's foot, naming the next song, and the same panel drawn up as the queue. */
@Composable
private fun BoxScope.MusicQueuePanel(
    host: MusicHost,
    ui: MusicUi,
    sheet: MusicPlayerSheet,
    full: Dp,
    short: Boolean,
    lyrics: Boolean,
    onLyrics: () -> Unit,
    onFoot: (Int) -> Unit
) {
    var foot by remember { mutableIntStateOf(0) }
    val top = if (short) 0.06f else 0.22f
    val open by remember { derivedStateOf { sheet.queue > 0f } }
    val raised by remember { derivedStateOf { sheet.queue > 0.5f } }
    val panel = MaterialTheme.colorScheme.surfaceContainer
    Box(
        Modifier.align(Alignment.TopCenter).fillMaxWidth().height(full * (1f - top))
            .offset { IntOffset(0, lerp(full.toPx() - foot, full.toPx() * top, sheet.queue).roundToInt()) }
            .clip(RoundedCornerShape(topStart = TouchLook.panelRadius, topEnd = TouchLook.panelRadius)).background(panel)
    ) {
        if (open) {
            Box(Modifier.fillMaxSize().graphicsLayer { alpha = ((sheet.queue - 0.15f) / 0.5f).coerceIn(0f, 1f) }) {
                MusicQueue(host, ui, sheet)
            }
        }
        if (!raised) {
            val next = ui.upNext.firstOrNull()
            Row(
                Modifier.fillMaxWidth().onSizeChanged {
                    foot = it.height
                    onFoot(it.height)
                }
                    .graphicsLayer { alpha = (1f - sheet.queue * 4).coerceIn(0f, 1f) }
                    .clickable(onClickLabel = tr("Show up next"), onClick = { sheet.showQueue() })
                    .testTag("music:foot")
                    .windowInsetsPadding(WindowInsets.navigationBars.only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal))
                    .heightIn(min = if (short) 48.dp else 64.dp).padding(start = 20.dp, end = 20.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (next == null) {
                    Text(
                        tr("Nothing after this one"),
                        Modifier.weight(1f).padding(top = 12.dp, bottom = 4.dp),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.bodyMedium
                    )
                } else {
                    Text(
                        trIn("the song after this one", "Next"),
                        Modifier.padding(top = 12.dp, bottom = 4.dp),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.bodyMedium
                    )
                    Text(
                        next.track.title,
                        Modifier.weight(1f).padding(start = 10.dp, end = 10.dp, top = 12.dp, bottom = 4.dp),
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                // Both sit a little low, clear of the handle, as the words do.
                MusicIconButton(
                    "lyrics",
                    tr("Lyrics"),
                    Modifier.offset(y = 4.dp).testTag("music:now:lyrics"),
                    on = lyrics,
                    state = if (lyrics) tr("On") else tr("Off"),
                    onClick = onLyrics
                )
                Icon(remember { musicIcon("queue") }, null, Modifier.offset(y = 4.dp).padding(start = 4.dp).size(24.dp))
            }
        }
        Box(
            Modifier.align(Alignment.TopCenter).padding(top = 8.dp).size(36.dp, 4.dp)
                .background(MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f), CircleShape)
        )
    }
}

/** What comes next: tap to jump, pull the handle to move, swipe a row away to remove it. */
@Composable
private fun MusicQueue(host: MusicHost, ui: MusicUi, sheet: MusicPlayerSheet?) {
    val list = rememberLazyListState()
    val scope = rememberCoroutineScope()
    // The order under the finger, until the host has the new one.
    var order by remember(ui.upNext) { mutableStateOf(ui.upNext) }
    var held by remember { mutableStateOf<String?>(null) }
    var lift by remember { mutableFloatStateOf(0f) }
    val base = ui.queue?.let { it.order.indexOf(it.current) + 1 } ?: 0
    val latestBase by rememberUpdatedState(base)
    val pull = remember(sheet) {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (sheet == null || sheet.queue >= 1f || available.y >= 0) return Offset.Zero
                sheet.dragQueue(available.y)
                return Offset(0f, available.y)
            }

            override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
                if (sheet == null || source != NestedScrollSource.UserInput || available.y <= 0) return Offset.Zero
                sheet.dragQueue(available.y)
                return Offset(0f, available.y)
            }

            override suspend fun onPreFling(available: Velocity): Velocity {
                if (sheet == null || sheet.queue >= 1f) return Velocity.Zero
                sheet.settleQueue(available.y)
                return available
            }
        }
    }

    fun drag(entry: String, by: Float) {
        lift += by
        val info = list.layoutInfo
        val mine = info.visibleItemsInfo.firstOrNull { it.key == entry } ?: return
        val middle = mine.offset + lift + mine.size / 2
        val over = info.visibleItemsInfo.firstOrNull { it.key != entry && middle.toInt() in it.offset..it.offset + it.size }
        if (over != null) {
            val from = order.indexOfFirst { it.entry == entry }
            val to = order.indexOfFirst { it.entry == over.key }
            if (from < 0 || to < 0) return
            lift += (mine.offset - over.offset).toFloat()
            // The list keeps its place by its first row's key; that row may be the one that moved.
            if (mine.index == list.firstVisibleItemIndex || over.index == list.firstVisibleItemIndex) {
                list.requestScrollToItem(list.firstVisibleItemIndex, list.firstVisibleItemScrollOffset)
            }
            order = order.toMutableList().apply { add(to, removeAt(from)) }
        }
        val edge = when {
            middle < info.viewportStartOffset + mine.size -> -mine.size / 4f
            middle > info.viewportEndOffset - mine.size -> mine.size / 4f
            else -> 0f
        }
        if (edge != 0f) scope.launch { lift += list.scrollBy(edge) }
    }
    Column(Modifier.fillMaxSize()) {
        Row(
            Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp, top = 16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                tr("Up next"),
                Modifier.weight(1f).semantics { heading() },
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold
            )
            TextButton(
                onClick = host::clearUpcoming,
                enabled = ui.upNext.isNotEmpty(),
                modifier = Modifier.heightIn(min = 48.dp).testTag("music:clear-upcoming").semantics {
                    contentDescription = tr("Clear up next")
                }
            ) { Text(tr("Clear")) }
        }
        if (order.isEmpty()) {
            Text(
                tr("Nothing after this one"),
                Modifier.padding(horizontal = touchMargin(), vertical = 12.dp),
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        val undo = ui.removed?.let { tr("Removed {title}", "title" to it.row.track.title) to host::putBack }
            ?: ui.cleared?.let { clearedWords(it) to host::putBackCleared }
        undo?.let { (what, putBack) ->
            // It stays while the list is open: going on a timer, it slid a song under the finger on its way to Undo.
            DisposableEffect(host) { onDispose { host.forgetRemoved() } }
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp)
                    .background(
                        MaterialTheme.colorScheme.surfaceContainerHighest,
                        androidx.compose.foundation.shape.RoundedCornerShape(TouchLook.panelRadius)
                    )
                    .padding(start = 12.dp).testTag("music:queue:removed").semantics { liveRegion = LiveRegionMode.Polite },
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(what, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                TextButton({ putBack() }, Modifier.heightIn(min = 48.dp).testTag("music:queue:undo")) { Text(tr("Undo")) }
            }
        }
        LazyColumn(
            Modifier.fillMaxSize().nestedScroll(pull).testTag("music:queue"),
            state = list,
            contentPadding = PaddingValues(bottom = 48.dp)
        ) {
            itemsIndexed(order, key = { _, it -> it.entry }) { index, upcoming ->
                val up = held == upcoming.entry
                // Not the saved kind: a song put back came back already swiped away, and removed itself again.
                val threshold = SwipeToDismissBoxDefaults.positionalThreshold
                val dismiss = remember { SwipeToDismissBoxState(SwipeToDismissBoxValue.Settled, threshold) }
                LaunchedEffect(dismiss.currentValue) {
                    if (dismiss.currentValue != SwipeToDismissBoxValue.Settled) host.remove(upcoming.entry)
                }
                SwipeToDismissBox(
                    state = dismiss,
                    modifier = if (up) {
                        Modifier.zIndex(1f).graphicsLayer { translationY = lift }
                    } else {
                        Modifier.animateItem()
                    },
                    gesturesEnabled = held == null,
                    backgroundContent = {
                        Box(
                            Modifier.fillMaxSize().background(
                                MaterialTheme.colorScheme.errorContainer
                            ).padding(horizontal = touchMargin()),
                            contentAlignment = if (dismiss.dismissDirection == SwipeToDismissBoxValue.StartToEnd) {
                                Alignment.CenterStart
                            } else {
                                Alignment.CenterEnd
                            }
                        ) { Text(tr("Remove"), color = MaterialTheme.colorScheme.onErrorContainer) }
                    }
                ) {
                    Row(
                        Modifier.fillMaxWidth()
                            .background(
                                if (up) MaterialTheme.colorScheme.surfaceContainerHighest else MaterialTheme.colorScheme.surfaceContainer
                            )
                            .heightIn(min = 56.dp)
                            .clickable(onClickLabel = tr("Play"), onClick = { host.jump(upcoming.entry) })
                            .testTag("music:queue:${upcoming.entry}")
                            .semantics {
                                fun act(label: String, run: () -> Unit) = CustomAccessibilityAction(label) {
                                    run()
                                    true
                                }
                                customActions = buildList {
                                    if (index > 0) add(act(tr("Move up")) { host.move(upcoming.entry, base + index - 1) })
                                    if (index < order.lastIndex) add(act(tr("Move down")) { host.move(upcoming.entry, base + index + 1) })
                                    add(act(tr("Remove")) { host.remove(upcoming.entry) })
                                }
                            }
                            .padding(start = 20.dp, end = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(Modifier.weight(1f).padding(vertical = 6.dp)) {
                            Text(
                                upcoming.track.title,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                style = MaterialTheme.typography.bodyLarge
                            )
                            upcoming.track.artist?.takeIf(String::isNotBlank)?.let {
                                Text(
                                    it,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                        upcoming.track.durationTicks?.takeIf { it > 0 }?.let {
                            Text(
                                formatMusicTime(it / 10_000),
                                Modifier.padding(horizontal = 8.dp),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Box(
                            Modifier.size(48.dp).testTag("music:queue:handle:${upcoming.entry}").pointerInput(upcoming.entry) {
                                fun drop() {
                                    val at = order.indexOfFirst { it.entry == upcoming.entry }
                                    val was = host.state.value.upNext.indexOfFirst { it.entry == upcoming.entry }
                                    if (at >= 0 && was >= 0 && at != was) host.move(upcoming.entry, latestBase + at)
                                    held = null
                                    lift = 0f
                                }
                                detectDragGestures(
                                    onDragStart = {
                                        lift = 0f
                                        held = upcoming.entry
                                    },
                                    onDragEnd = ::drop,
                                    onDragCancel = ::drop
                                ) { change, amount ->
                                    change.consume()
                                    drag(upcoming.entry, amount.y)
                                }
                            },
                            contentAlignment = Alignment.Center
                        ) {
                            // The row's Move up and Move down speak for the handle, so the icon says nothing itself.
                            Icon(
                                remember {
                                    musicIcon("drag")
                                },
                                null,
                                Modifier.size(22.dp),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        }
    }
}
