/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.traversalIndex
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.LocalContentColor
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import app.pictureshow.core.Account
import app.pictureshow.core.Chapter
import app.pictureshow.core.MediaItem
import app.pictureshow.core.MediaSegment
import app.pictureshow.core.SegmentMode
import app.pictureshow.core.SegmentType
import app.pictureshow.core.activeSegment
import app.pictureshow.core.chapterImageUrl
import app.pictureshow.core.displayRuntimeMillis
import app.pictureshow.core.imageUrl
import app.pictureshow.core.nextEpisodeCountdownProgress
import app.pictureshow.core.playback.SeekSteps
import app.pictureshow.core.runtimeLabel
import app.pictureshow.core.tr
import app.pictureshow.tv.Button
import app.pictureshow.tv.Rest
import app.pictureshow.tv.RowShape
import app.pictureshow.ui.DarkLook
import app.pictureshow.ui.PlayerLook
import app.pictureshow.ui.TvLook
import coil3.compose.AsyncImage
import kotlinx.coroutines.delay

/** The button that jumps past a part of the video. */
internal fun skipSegmentLabel(type: SegmentType): String = when (type) {
    SegmentType.Intro -> tr("Skip intro")
    SegmentType.Outro -> tr("Skip credits")
    SegmentType.Recap -> tr("Skip recap")
    SegmentType.Preview -> tr("Skip preview")
    SegmentType.Commercial -> tr("Skip commercial")
    SegmentType.Unknown -> tr("Skip segment")
}

/** What comes next is a title of its own, not an episode, as [nextTitleWord] says it. */
internal fun nextIsTitle(next: MediaItem?): Boolean = next?.type in setOf("Movie", "Video", "MusicVideo")

/** While the player changes over to [next]. */
internal fun startingNextWords(next: MediaItem?): String =
    if (nextIsTitle(next)) tr("Starting next title…") else tr("Starting next episode…")

@Composable
internal fun SegmentControl(
    segments: List<MediaSegment>,
    positionMs: Long,
    modes: Map<SegmentType, SegmentMode>,
    onSeek: (Long) -> Unit,
    onFocusRemoved: () -> Unit,
    showButton: Boolean = true,
    /** OK on the picture skips too, and the button shows it. */
    okSkips: Boolean = false,
    button: (@Composable (String, () -> Unit) -> Unit)? = null
) {
    val active = activeSegment(segments, positionMs, modes)
    val mode = active?.let { modes[it.type] ?: SegmentMode.Ask }
    val seek by rememberUpdatedState(onSeek)
    val restore by rememberUpdatedState(onFocusRemoved)
    var focused by remember { mutableStateOf(false) }
    val shown = active != null && mode == SegmentMode.Ask && showButton
    // Capture this before apply detaches the focused node and publishes Focused=false.
    val removedWithFocus = !shown && focused
    SideEffect {
        if (removedWithFocus) {
            focused = false
            restore()
        }
    }
    // Do not repeat an automatic seek while the decoder is still moving to the requested position.
    LaunchedEffect(active, mode) {
        if (active != null && mode == SegmentMode.Automatic) seek(active.endMs)
    }
    if (active != null && mode == SegmentMode.Ask && showButton) {
        if (button != null) {
            button(skipSegmentLabel(active.type)) { seek(active.endMs) }
        } else {
            Button(
                onClick = { seek(active.endMs) },
                modifier = Modifier.testTag("skip:${active.type}").semantics { liveRegion = LiveRegionMode.Polite }
                    .onFocusChanged { focused = it.isFocused },
                rest = if (okSkips) Rest.Lit else Rest.OverPicture
            ) { Text(skipSegmentLabel(active.type)) }
        }
    }
}

@Composable
internal fun ChapterPanel(account: Account, itemId: String, chapters: List<Chapter>, positionMs: Long, onSeek: (Long) -> Unit) {
    // Preserve original indexes: the image API uses the chapter's index in the server DTO.
    val current = chapters.indexOfLast { it.startMs <= positionMs }.coerceAtLeast(0)
    val entry = remember { PlayerPanelEntryFocus() }
    val windowFocused = LocalWindowInfo.current.isWindowFocused
    val host = LocalView.current
    val accessible = rememberAssistiveServiceInUse()
    var initialFocusReady by remember(accessible) { mutableStateOf(!accessible) }
    val initialCurrent = remember(accessible) { current }
    // Keep one arrival target while TalkBack acknowledges it; playback may cross a boundary.
    val focusIndex = if (initialFocusReady) current else initialCurrent
    val hasThumbnails = chapters.any { !it.imageTag.isNullOrBlank() }
    val list = rememberLazyListState(initialFirstVisibleItemIndex = current)
    Column(
        Modifier.tvSheetSurface(if (hasThumbnails) TV_CHAPTER_SHEET_WIDTH else TV_SHEET_WIDTH)
            .padding(horizontal = TV_SHEET_EDGE, vertical = TvLook.marginTop).then(with(entry) { Modifier.entry(focusIndex) }),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(
            tr("Chapters"),
            color = DarkLook.text,
            style = MaterialTheme.typography.titleLarge,
            // The window/pane announces Chapters; entry focus chooses the current row.
            modifier = Modifier.padding(start = 12.dp, bottom = 8.dp).clearAndSetSemantics { hideFromAccessibility() }
        )
        LazyColumn(
            state = list,
            modifier = Modifier.semantics {
                isTraversalGroup = true
                traversalIndex = 0f
            },
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            itemsIndexed(chapters) { index, chapter ->
                Button(
                    contentPadding = PaddingValues(horizontal = 12.dp),
                    onClick = { onSeek(chapter.startMs) },
                    modifier = Modifier.fillMaxWidth()
                        .heightIn(min = if (hasThumbnails) TV_CHAPTER_ROW_HEIGHT else TV_SHEET_ROW_HEIGHT)
                        .testTag("chapter:$index").semantics {
                            selected = index == focusIndex
                            traversalIndex =
                                if (index == focusIndex) -1f else 0f
                        }.then(with(entry) { Modifier.row(index) }).then(
                            if (!initialFocusReady && index != initialCurrent) {
                                Modifier.clearAndSetSemantics { hideFromAccessibility() }
                            } else {
                                Modifier
                            }
                        ),
                    rest = Rest.Clear,
                    shape = RowShape
                ) {
                    val name = chapter.name.ifBlank { tr("Chapter {n}", "n" to index + 1) }
                    Row(
                        Modifier.fillMaxSize(),
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (hasThumbnails) {
                            Box(
                                Modifier.width(96.dp).height(54.dp).clip(RoundedCornerShape(TvLook.pictureRadius))
                                    .background(DarkLook.quietButton)
                                    .testTag("chapter:thumb:$index")
                            ) {
                                chapter.imageTag?.takeIf(String::isNotBlank)?.let { tag ->
                                    AsyncImage(
                                        chapterImageUrl(account.server, itemId, index, tag),
                                        contentDescription = null,
                                        modifier = Modifier.fillMaxSize()
                                    )
                                }
                            }
                        }
                        Column(
                            Modifier.weight(1f)
                                .clearAndSetSemantics { contentDescription = "$name · ${playerTime(chapter.startMs)}" }
                        ) {
                            Text(name, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(
                                playerTime(chapter.startMs),
                                style = MaterialTheme.typography.bodySmall,
                                color = LocalContentColor.current.copy(alpha = 0.7f)
                            )
                        }
                        // A place to jump to, not a setting: only where the film is now says so.
                        if (index == current) {
                            // For translators: marks the chapter that is playing.
                            Text(tr("Now"), Modifier.clearAndSetSemantics {}, style = MaterialTheme.typography.labelLarge)
                        }
                    }
                }
            }
        }
    }
    LaunchedEffect(windowFocused, accessible) {
        if (windowFocused) {
            if (!initialFocusReady) {
                awaitInitialPlayerPanelFocus(host)
                initialFocusReady = true
                entry.allowNavigation()
            }
        }
    }
}

@Composable
internal fun NextEpisodeControl(
    account: Account,
    next: MediaItem,
    eligible: Boolean,
    ended: Boolean,
    paused: Boolean,
    onFocusRemoved: () -> Unit,
    onPlay: () -> Unit,
    countdownSeconds: Int = 10,
    onCancel: () -> Unit = {},
    visible: Boolean = true,
    compact: Boolean = false,
    // Time left in this episode when there are no credits to skip: the card shows it and waits for the end.
    remainingMs: Long? = null,
    autoPlay: Boolean = true,
    showCountdown: Boolean = autoPlay,
    countdownWindowMs: Long? = null,
    card: (@Composable (Long, () -> Unit, () -> Unit) -> Unit)? = null,
    /** PLAY-30: when the countdown would start the next episode by itself, ask first if the viewer has been away. */
    stillWatching: app.pictureshow.core.playback.StillWatching = app.pictureshow.core.playback.StillWatching.Off,
    stillWatchingPrompt: (@Composable (() -> Unit, () -> Unit) -> Unit)? = null,
    playbackSpeed: Float = 1f,
    viewerPaused: Boolean = false,
    /** PLAY-17: the card is only there with the credits. Nothing counts, and [onPutAway] sends it off until the countdown. */
    quiet: Boolean = false,
    /** False while Skip credits stands beside it: OK stays what it was there, and the card is one press away. */
    takesFocus: Boolean = true,
    playNow: FocusRequester? = null,
    onPutAway: () -> Unit = {}
) {
    var cancelled by remember(next.id) { mutableStateOf(false) }
    var asking by remember(next.id) { mutableStateOf(false) }
    var played by remember(next.id) { mutableStateOf(false) }
    var remaining by remember(next.id) { mutableIntStateOf(countdownSeconds) }
    var focused by remember { mutableStateOf(false) }
    val play by rememberUpdatedState(onPlay)
    val restore by rememberUpdatedState(onFocusRemoved)
    val untilEnd = remainingMs != null
    LaunchedEffect(eligible) { if (!eligible) remaining = countdownSeconds }
    LaunchedEffect(eligible, quiet, ended, paused, cancelled, untilEnd, autoPlay, asking) {
        if (quiet && !ended) return@LaunchedEffect
        if (!autoPlay || (!eligible && !ended) || cancelled || played || asking) return@LaunchedEffect
        if (!ended && (paused || untilEnd)) return@LaunchedEffect
        while (!ended && remaining > 0) {
            delay(1_000)
            remaining--
        }
        if (!played) {
            if (ViewerInput.stillWatchingDue(stillWatching)) {
                asking = true
            } else {
                played = true
                ViewerInput.automaticallyAdvanced()
                play()
            }
        }
    }
    val keepWatching = {
        if (!played) {
            played = true
            play()
        }
    }
    val stopWatching = {
        val hadFocus = focused
        cancelled = true
        onCancel()
        if (hadFocus) {
            focused = false
            restore()
        }
    }
    if (asking && !cancelled && !played) {
        if (stillWatchingPrompt != null) {
            stillWatchingPrompt(keepWatching, stopWatching)
        } else {
            TvStillWatchingPrompt(next.name, keepWatching, stopWatching, Modifier.onFocusChanged { focused = it.hasFocus })
        }
        return
    }
    val shown = visible && (eligible || ended) && !cancelled && !played
    val removedWithFocus = !shown && focused
    SideEffect {
        if (removedWithFocus) {
            focused = false
            restore()
        }
    }
    if (shown) {
        if (card != null) {
            val seconds = remainingMs?.let { ((it + 999) / 1_000).coerceAtLeast(0) } ?: remaining.toLong()
            card(seconds, {
                if (!played) {
                    played = true
                    play()
                }
            }, {
                if (quiet && !ended) {
                    onPutAway()
                } else {
                    cancelled = true
                    onCancel()
                }
            })
        } else {
            val shape = RoundedCornerShape(TvLook.panelRadius)
            val initialWindowMs = remember(next.id, eligible, quiet) { remainingMs?.coerceAtLeast(1_000L) }
            val seconds = remainingMs?.let { ((it + 999) / 1_000).coerceAtLeast(0) } ?: remaining
            // For translators: seconds left in a small ring, as short as can be.
            val secondsLeft = tr("{n}s", "n" to seconds)
            val totalWindowMs = if (remainingMs != null) {
                maxOf(countdownWindowMs ?: initialWindowMs ?: 10_000L, remainingMs, 1_000L)
            } else {
                countdownSeconds.coerceAtLeast(1) * 1_000L
            }
            val currentRemainingMs = remainingMs ?: (remaining * 1_000L)
            val ringProgress = nextEpisodeCountdownProgress(currentRemainingMs, totalWindowMs)
            val nextRuntimeMs = displayRuntimeMillis(next.runTimeTicks?.div(10_000) ?: 0L)
            val runtimeText = runtimeLabel(next.runTimeTicks).takeIf(String::isNotBlank)
            val clock = liveTime()
            val endsAtText = nextRuntimeMs?.let { runtime ->
                SeekSteps.endsAtEpochMs(System.currentTimeMillis(), 0L, runtime, playbackSpeed.toDouble())?.let { epoch ->
                    tr("Ends at {time}", "time" to clock.clock(epoch))
                }
            }
            val metaLine = listOfNotNull(runtimeText, endsAtText).joinToString(" · ")
            val synopsis = app.pictureshow.core.nextCardOverview(next.overview)
            val nextCode = app.pictureshow.core.episodeCode(next)
            val nextTitle = app.pictureshow.core.episodeTitle(next)
            val nextShow = nextShowName(next)
            val episodeHeading = listOfNotNull(nextShow, nextCode.takeIf { next.indexNumber != null }, nextTitle).joinToString(" · ")
            val cardWidth = if (compact) 520.dp else 568.dp
            val thumbWidth = if (compact) 184.dp else 224.dp
            val thumbHeight = if (compact) 104.dp else 126.dp
            val thumbUrl = imageUrl(account.server, next, 480, wide = true)
            Column(
                Modifier
                    .width(cardWidth)
                    .background(DarkLook.panel, shape)
                    .border(1.dp, DarkLook.quietButton, shape)
                    .padding(16.dp)
                    .testTag("next:card")
                    .onFocusChanged { focused = it.hasFocus }
                    .focusGroup(),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                    verticalAlignment = Alignment.Top
                ) {
                    if (thumbUrl != null || showCountdown) {
                        Box(
                            Modifier
                                .width(thumbWidth)
                                .height(thumbHeight)
                                .clip(RoundedCornerShape(TvLook.pictureRadius))
                                .background(DarkLook.raised)
                                .testTag("next:thumb"),
                            contentAlignment = Alignment.Center
                        ) {
                            thumbUrl?.let { url ->
                                AsyncImage(
                                    url,
                                    contentDescription = null,
                                    modifier = Modifier.fillMaxSize(),
                                    contentScale = ContentScale.Crop
                                )
                            }
                            if (showCountdown) {
                                Box(Modifier.fillMaxSize().background(PlayerLook.shade.copy(alpha = if (viewerPaused) 0.52f else 0.36f)))
                                Box(
                                    Modifier.size(52.dp).testTag("next:countdown-ring").semantics {
                                        contentDescription = if (viewerPaused) tr("Paused") else secondsLeft
                                    },
                                    contentAlignment = Alignment.Center
                                ) {
                                    Canvas(Modifier.fillMaxSize().clearAndSetSemantics {}) {
                                        val stroke = 3.5.dp.toPx()
                                        drawCircle(PlayerLook.shade.copy(alpha = .80f))
                                        drawArc(
                                            color = DarkLook.track,
                                            startAngle = 0f,
                                            sweepAngle = 360f,
                                            useCenter = false,
                                            style = Stroke(width = stroke)
                                        )
                                        drawArc(
                                            color = if (viewerPaused) DarkLook.quiet else DarkLook.amber,
                                            startAngle = -90f,
                                            sweepAngle = 360f * ringProgress,
                                            useCenter = false,
                                            style = Stroke(width = stroke, cap = StrokeCap.Round)
                                        )
                                    }
                                    Text(
                                        if (viewerPaused) "❚❚" else secondsLeft,
                                        color = DarkLook.text,
                                        style = MaterialTheme.typography.labelLarge,
                                        modifier = Modifier.clearAndSetSemantics {}
                                    )
                                }
                            }
                        }
                    }
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            if (showCountdown && viewerPaused) nextTitleWord(next) + " · " + tr("Paused") else nextTitleWord(next),
                            modifier = if (showCountdown) {
                                Modifier.semantics { heading() }
                            } else {
                                Modifier.clearAndSetSemantics {
                                    heading()
                                    liveRegion = LiveRegionMode.Polite
                                    contentDescription = "${nextTitleWord(next)}, ${catalogAnnouncement(next)}"
                                }
                            },
                            color = if (showCountdown && viewerPaused) DarkLook.second else DarkLook.second,
                            style = MaterialTheme.typography.labelLarge
                        )
                        Text(
                            episodeHeading,
                            color = DarkLook.text,
                            style = MaterialTheme.typography.titleMedium,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (synopsis != null) {
                            Text(
                                synopsis,
                                color = DarkLook.second,
                                style = MaterialTheme.typography.bodyMedium,
                                maxLines = if (compact) 2 else 3,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.testTag("next:synopsis")
                            )
                        }
                        if (metaLine.isNotEmpty()) {
                            Text(
                                metaLine,
                                color = DarkLook.second,
                                style = MaterialTheme.typography.labelMedium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(top = 2.dp).testTag("next:meta")
                            )
                        }
                    }
                }
                val playNowFocus = remember(next.id, playNow) { playNow ?: FocusRequester() }
                LaunchedEffect(next.id, compact) {
                    if (!compact && takesFocus) runCatching { playNowFocus.requestFocus() }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    // Only the focused choice is white, as in the rest of the TV player: a white Play now beside a
                    // focused (white) Cancel left focus unreadable (play-through 2026-12-17, tv64-65).
                    Button(
                        onClick = {
                            if (!played) {
                                played = true
                                play()
                            }
                        },
                        modifier = Modifier.focusRequester(playNowFocus).testTag("next:play").semantics {
                            val play = if (nextIsTitle(next)) tr("Play next title") else tr("Play next episode")
                            contentDescription = "$play, ${catalogAnnouncement(next)}"
                        }
                    ) { Text(tr("Play now"), modifier = Modifier.clearAndSetSemantics {}) }
                    Button(
                        onClick = {
                            val hadFocus = focused
                            if (quiet && !ended) {
                                onPutAway()
                            } else {
                                cancelled = true
                                onCancel()
                            }
                            // The caller may remove this whole card, so its SideEffect would not run.
                            if (hadFocus) {
                                focused = false
                                restore()
                            }
                        },
                        modifier = Modifier.testTag("next:cancel"),
                        rest = Rest.Clear
                    ) { Text(if (quiet && !ended) tr("Not now") else tr("Cancel")) }
                }
            }
        }
    }
}
