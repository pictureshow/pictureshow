/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package app.pictureshow

import android.content.res.Configuration
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.plus
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Snackbar
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.coerceAtMost
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.common.text.CueGroup
import app.pictureshow.core.Account
import app.pictureshow.core.SegmentMode
import app.pictureshow.core.activeSegment
import app.pictureshow.core.chooseTrickplay
import app.pictureshow.core.creditsStartMs
import app.pictureshow.core.displayRuntimeMillis
import app.pictureshow.core.nextEpisodeCardSeconds
import app.pictureshow.core.playback.ConversionNotice
import app.pictureshow.core.playback.MediaStreamType
import app.pictureshow.core.playback.PictureInPictureState
import app.pictureshow.core.playback.PictureOrientation
import app.pictureshow.core.playback.PlaybackEngineChoice
import app.pictureshow.core.playback.SleepTimer
import app.pictureshow.core.playback.frameDisplayAspect
import app.pictureshow.core.playback.pictureInPictureAllowed
import app.pictureshow.core.playback.pictureOrientation
import app.pictureshow.core.playback.sleepTimerLabel
import app.pictureshow.core.playback.touchPlayerBack
import app.pictureshow.core.trickplayTile
import coil3.compose.AsyncImage
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

internal enum class TouchPlayerSheet(val title: String) {
    Audio("Audio"),
    Subtitles("Subtitles"),
    Chapters("Chapters"),
    Speed("Playback speed"),
    Info("Playback info"),
    Boost("Dialogue boost"),
    Sleep("Sleep timer")
}

/** What the viewer calls this device; PLAY-27 names it in the conversion notice. */
internal fun touchDeviceNoun(smallestWidthDp: Int): String = if (smallestWidthDp >= 600) "this tablet" else "this phone"

/**
 * A phone's player opens landscape and offers the toggle. A large screen follows the device and offers neither: asked to
 * lock, it can hold the player in a band across the display instead of rotating (TOUCH-10).
 */
internal fun touchPlayerLocksOrientation(smallestWidthDp: Int): Boolean = smallestWidthDp < 600

/** Same wording as web's touch line (PLAY-27): the note is the path to Playback info. */
internal const val TOUCH_CONVERSION_NOTICE_ACTION = "Tap this note for details and fixes."

internal class TouchControlsState {
    var visible by mutableStateOf(true)
    var sheet by mutableStateOf<TouchPlayerSheet?>(null)
    var scrubMs by mutableStateOf<Long?>(null)
    var interaction by mutableLongStateOf(0)

    fun interact() {
        interaction++
    }
}

private const val TOUCH_SEEK_STEP_MS = 10_000L

/** One width for the action column, so a card arriving or leaving never moves Cancel or Skip. */
private val TOUCH_ACTIONS_WIDTH = 360.dp

/** The notice, the action column and the panel's content all keep this far from the safe edge. */
private val TOUCH_PLAYER_EDGE = 16.dp

/** The narrowest notice worth keeping beside the action column; a window with less room stacks them. */
private val TOUCH_NOTICE_MIN_BESIDE = 280.dp

/** A bar action's text sits this far inside its target; hanging the target out by it puts the text on the panel's line. */
/** Below this the player's title line has no room for words beside the title: a phone held upright. */
private val TOUCH_PLAYER_NARROW = 480.dp

/** Below this five controls across the middle need closer spacing: 48 dp targets and a 64 dp Play. */
private val TOUCH_PLAYER_TIGHT = 400.dp

/** The largest font scale whose small line still fits between the title line and the scrubber. */
private const val TOUCH_ENDS_AT_FONT = 1.15f
private val TOUCH_BAR_TEXT_INSET = 8.dp

/** How tall a menu of [rows] may be in a window this high: whole when it fits, else ending half-way through a row. */
internal fun touchMenuHeight(rows: Int, window: Dp): Dp {
    val row = 48.dp
    val padding = 16.dp
    // Far enough into the row to cut through its words, not the space above them.
    val cut = 0.55f
    if (row * rows + padding <= window) return Dp.Unspecified
    val whole = ((window - padding) / row - cut).toInt().coerceAtLeast(1)
    return padding + row * (whole + cut)
}

/** The label takes the room of its widest wording, at any font scale, so its neighbours never move when it changes. */
@Composable
internal fun TouchReservedLabel(label: String, reserve: String, alignment: Alignment = Alignment.Center) {
    Box(contentAlignment = alignment) {
        Text(reserve, Modifier.alpha(0f).clearAndSetSemantics {}, maxLines = 1)
        Text(label, maxLines = 1)
    }
}

/** What the player needs to hand off. Only the touch app provides it, so a player without it offers no "Play on". */
internal class TouchPlayerCast(val cast: CastSenderHost, val remote: RemoteControllerHost)

internal val LocalTouchPlayerCast = staticCompositionLocalOf<TouchPlayerCast?> { null }

/** This player during a Cast handoff. */
private class PlayerCastOutput(private val host: PlaybackHostState) : CastLocalOutput {
    override suspend fun pauseAndRead(): CastLocalMoment {
        val paused = host.output.viewerPaused(host.player)
        host.output.pauseForApp()
        withTimeoutOrNull(1_000) { while (host.player?.isPlaying == true) delay(20) }
        return CastLocalMoment(host.output.position().milliseconds, paused)
    }

    override fun release() = host.finish(reason = "cast")

    override fun resume() {
        host.player?.play()
    }
}

@Composable
internal fun TouchPlayerContent(account: Account, host: PlaybackHostState, videoContent: (@Composable () -> Unit)? = null) {
    val ui = remember { TouchControlsState() }
    var moreOpen by remember { mutableStateOf(false) }
    // PLAY-63: this viewing's zoom to a wide picture inside a tall frame.
    val pictureZoom = remember(host.item.id) { PictureZoomState() }
    var qualityOpen by remember { mutableStateOf(false) }
    val offlineQuality = LocalOfflinePlayback.current != null
    val entry = LocalTouchPlayerCast.current
    val castOutput = remember(host) { PlayerCastOutput(host) }
    // Null without a sender, so a player that has none reads nothing from it.
    val castUi = entry?.let { it.cast.state.collectAsState().value }
    val castStatus = castUi?.let(::castStatusLine)
    // A chooser left open, or a pick on its way, is holding this viewing's next step, as a sheet does (CAST-23).
    val choosing = entry?.cast?.holdsNextStep(castOutput) == true
    val atEnd = host.atEnd
    if (entry != null) {
        DisposableEffect(castOutput) { onDispose { entry.cast.localClosed(castOutput) } }
        // position() is now the last moment, so a pick here, or one still starting, would send the TV the end of a finished title.
        LaunchedEffect(atEnd) { if (atEnd) entry.cast.localAdvancing(castOutput) }
        LaunchedEffect(host) { if (entry.cast.consumeStartPaused(host.item.id)) host.output.pause() }
    }
    val accessible = rememberAssistiveServiceInUse()
    // PLAY-34: firing closes what is open; the cover at the end of this player dims it and takes the first touch.
    val sleep = LocalPlayerSleep.current
    val sleepTimer = sleep?.timer ?: SleepTimer()
    val asleep = sleepTimer.asleep
    val sleepNow by rememberSleepTimer(host, sleep) {
        ui.sheet = null
        moreOpen = false
        qualityOpen = false
        ui.scrubMs = null
        ui.visible = false
        if (choosing) entry?.cast?.closeChooser()
    }
    val wake = {
        sleep?.let { it.timer = it.timer.wake() }
        ui.visible = true
        ui.interact()
    }
    // Prepared with the player, as on TV: a sheet that prepared its own would measure its waiting line, then grow.
    val trackMenus = rememberPlayerTrackMenus(
        host.state.decision?.mediaSourceId,
        host.state.decision?.mediaSource?.mediaStreams.orEmpty(),
        LocalOfflinePlayback.current?.undownloaded.orEmpty(),
        remember(host.preferredSubtitleLanguage, host.preferredAudioLanguage) {
            PlayerTrackLanguages.of(host.preferredSubtitleLanguage, host.preferredAudioLanguage)
        }
    )
    val playback = rememberPlayerPlayback(host.player, onPause = {
        // Leaving pauses the player too: the controls stay down while the stop report finishes, or Back looks refused.
        if (!host.exitRequested) ui.visible = true
        ui.interact()
    }, onResume = ui::interact, revealPause = host.sync?.participating != true)
    val pauseIntent by host.output.pauseIntent.collectAsState()
    val foreground by host.output.foreground.collectAsState()
    val speed by host.output.speed.collectAsState()
    val paused = playback.paused || pauseIntent
    val latestPlaying by rememberUpdatedState(!paused && !host.ended)
    // Play from a headset, the notification or the small window plays, so the picture comes back with it.
    LaunchedEffect(asleep) {
        if (!asleep) return@LaunchedEffect
        snapshotFlow { latestPlaying }.first { !it }
        snapshotFlow { latestPlaying }.first { it }
        wake()
    }
    val groupPresentation = host.sync?.state?.collectAsState()?.value
    val primaryAction = if (host.deferredNext !=
        null
    ) {
        "play"
    } else {
        touchPlayerPrimaryAction(host.sync, groupPresentation, playback.showPlayButton)
    }
    val playLabel = stringResource(R.string.sync_play)
    val pauseLabel = stringResource(R.string.sync_pause)
    val primaryState = if (host.sync?.participating == true && host.deferredNext == null && groupPresentation != null) {
        syncPhaseText(groupPresentation)
    } else {
        playbackToggleState(paused, playback.showPlayButton)
    }
    var topCues by remember { mutableStateOf(false) }
    var captionsPresent by remember(host.player) { mutableStateOf(host.player?.currentCues?.cues?.isNotEmpty() == true) }
    DisposableEffect(host.player) {
        val player = host.player
        val listener = object : Player.Listener {
            override fun onCues(cueGroup: CueGroup) {
                captionsPresent = cueGroup.cues.isNotEmpty()
            }
        }
        player?.addListener(listener)
        onDispose { player?.removeListener(listener) }
    }
    SideEffect {
        host.onFinishing = {
            ui.sheet = null
            moreOpen = false
            qualityOpen = false
            ui.scrubMs = null
            // From the moment this player starts to leave, a pick has nothing left to act on (CAST-23).
            entry?.cast?.localLeaving(castOutput)
        }
        host.onAdvancing = { entry?.cast?.localAdvancing(castOutput) }
        host.onSeekShown = {
            ui.visible = true
            ui.interact()
        }
        host.onViewerPauseShown = {
            if (!host.exitRequested) ui.visible = true
            ui.interact()
        }
    }
    val landscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
    val locksOrientation = touchPlayerLocksOrientation(LocalConfiguration.current.smallestScreenWidthDp)
    val resources = LocalResources.current
    val density = LocalDensity.current
    var controlsHeight by remember { mutableIntStateOf(0) }
    var controlsTop by remember { mutableStateOf<Int?>(null) }
    var noticeBounds by remember { mutableStateOf<Rect?>(null) }
    var conversionCardReleased by remember(host) { mutableStateOf(false) }
    var chipBounds by remember { mutableStateOf<Rect?>(null) }
    var transportBounds by remember { mutableStateOf<Rect?>(null) }
    var topActionsBottom by remember { mutableIntStateOf(0) }
    var topActionsMeasured by remember(host) { mutableStateOf(false) }
    var actionsLeft by remember { mutableFloatStateOf(Float.MAX_VALUE) }
    var actionsHeight by remember { mutableIntStateOf(0) }
    var actionsWidth by remember { mutableIntStateOf(0) }
    var actionsBounds by remember { mutableStateOf<Rect?>(null) }
    var playerLeft by remember { mutableIntStateOf(0) }
    // A font change now arrives in place, and a gap held from the old size would be a guess at the new one.
    var heldNoticeGap by remember(density.fontScale) { mutableStateOf(0.dp) }
    var playerTop by remember { mutableStateOf(0) }
    var playerNote by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(playerNote) {
        if (playerNote != null) {
            delay(4_000)
            playerNote = null
        }
    }
    val qualityFixed = "Quality is fixed for this download."
    val downloadLabel = stringResource(
        R.string.player_playing_download,
        touchDeviceNoun(LocalConfiguration.current.smallestScreenWidthDp)
    )
    // TOUCH-15: picture-in-picture follows the player's own state; its window shows only the picture and captions.
    val context = LocalContext.current
    var videoSize by remember(host.player) { mutableStateOf(host.player?.videoSize ?: VideoSize.UNKNOWN) }
    DisposableEffect(host.player) {
        val player = host.player
        val listener = object : Player.Listener {
            override fun onVideoSizeChanged(size: VideoSize) {
                videoSize = size
            }
        }
        player?.addListener(listener)
        onDispose { player?.removeListener(listener) }
    }
    // TOUCH-10: an upright video plays upright, a wide one (or one PLAY-63 zooms to its wide band) in landscape.
    // Media3 1.11 turns a rotated video in the decoder and reports the turned size (unappliedRotationDegrees is always 0),
    // so only the server's stream, read before the first frame, still needs its Rotation applied.
    val frameAspect = frameDisplayAspect(videoSize.width, videoSize.height, videoSize.pixelWidthHeightRatio)
        ?: host.state.decision?.mediaSource?.mediaStreams
            ?.firstOrNull { it.type == MediaStreamType.Video && (it.width ?: 0) > 0 && (it.height ?: 0) > 0 }
            ?.let { frameDisplayAspect(it.width, it.height, rotationDegrees = it.rotation) }
    val pictureShape = pictureOrientation(frameAspect, pictureZoom.band, pictureZoom.zoomed && videoContent == null)
    // The toggle holds until the picture changes shape (a new video, a zoom in or out), which decides again.
    var orientationChoice by remember(pictureShape) { mutableStateOf<PictureOrientation?>(null) }
    var playerBounds by remember { mutableStateOf<Rect?>(null) }
    val pipCanSeek = !host.isLive || (host.liveCanTimeShift && !host.liveBufferExpired)
    val pipRequest = TouchPictureInPictureRequest(
        PictureInPictureState(
            tvInterface = usesTvInterface(context),
            deviceSupports = context.supportsPictureInPicture(),
            hasVideo = host.player != null && videoSize.width > 0,
            error = host.error != null,
            switching = host.switching,
            exiting = host.exitRequested,
            atEnd = atEnd,
            handedOff = castUi?.let(::castIsCasting) == true
        ),
        primary = primaryAction.takeIf { !host.isLive || host.liveCanTimeShift },
        canSeekBack = pipCanSeek,
        canSeekForward = pipCanSeek && liveForwardSeekAllowed(host.isLive, host.liveWindow, host.position, host.liveBufferExpired),
        videoWidth = videoSize.width,
        videoHeight = videoSize.height,
        pixelRatio = videoSize.pixelWidthHeightRatio.toDouble(),
        sourceBounds = playerBounds?.let { touchPictureInPictureSource(it, videoSize) }
    )
    val pip = rememberTouchPictureInPicture(pipRequest, onAction = { action ->
        when (action) {
            "back10" -> host.seek(-TOUCH_SEEK_STEP_MS)
            "forward10" -> host.seek(TOUCH_SEEK_STEP_MS)
            else -> {
                val pending = host.deferredNext
                if (pending != null) host.finish(pending) else host.player?.performTouchPrimaryAction(host.sync)
            }
        }
    }, onClosed = { host.finish(reason = "pip-closed") })
    // In picture-in-picture the window is a small float over another app, which turns the way its viewer wants.
    TouchPlayerOrientation(pictureShape, orientationChoice, active = !pip.active)
    val pipAvailable = pictureInPictureAllowed(pipRequest.state)
    // AUTH-18: the small window counts as in use only while it plays; paused or ended, the away time runs.
    val relock = remember { (context.applicationContext as? PictureshowApplication)?.relockObserver }
    val pipLifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
    val pipPlaying = !paused && !pipRequest.state.atEnd
    LaunchedEffect(pip.active, pipPlaying) {
        relock?.pictureInPicture(pip.active, pipPlaying, pipLifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED))
    }
    var floated by remember { mutableStateOf(false) }
    LaunchedEffect(pip.active) {
        if (pip.active) {
            floated = true
            ui.sheet = null
            moreOpen = false
            qualityOpen = false
            ui.scrubMs = null
            ui.visible = false
        } else if (!host.exitRequested && (floated || !asleep)) {
            // A player that opens after the timer ran out between two episodes stays dark.
            wake()
        }
    }
    val controlsVisible = ui.visible &&
        ui.sheet == null &&
        !qualityOpen &&
        host.error == null &&
        !host.switching &&
        !pip.active &&
        !asleep
    val actionsVisible = ui.sheet == null && !qualityOpen && host.error == null && !host.switching && !asleep
    val latestControlsVisible by rememberUpdatedState(controlsVisible)
    // TOUCH-11 (phone review P-4): an open sheet or menu takes Back first; otherwise Back leaves, controls up or not.
    BackHandler {
        if (asleep) {
            wake()
        } else if (qualityOpen) {
            qualityOpen = false
        } else if (host.switching) {
            host.finish(reason = "back-during-next")
        } else {
            when (touchPlayerBack(ui.sheet != null, moreOpen)) {
                "close-sheet" -> ui.sheet = null
                "close-menu" -> moreOpen = false
                else -> {
                    ui.scrubMs = null
                    host.finish(reason = "back")
                }
            }
        }
        ui.interact()
    }
    ControlsAutoHide(
        ui.visible,
        accessible || paused || ui.sheet != null || moreOpen || qualityOpen || ui.scrubMs != null,
        ui.interaction
    ) {
        ui.visible = false
    }
    LaunchedEffect(accessible) { if (accessible) ui.visible = true }
    // Coming back to a paused player, someone needs to see it's alive and how to go on.
    // Unlocking is a touch: a timer that ran out behind the lock shows a paused player, not a dark one.
    LaunchedEffect(foreground) {
        if (!foreground) return@LaunchedEffect
        sleep?.fireIfDue(host)
        if (sleep?.timer?.asleep == true && !pip.active) wake()
        if (paused && !host.exitRequested) ui.visible = true
    }
    LaunchedEffect(host.error, host.switching) {
        if (host.error != null || host.switching) {
            ui.sheet = null
            moreOpen = false
            qualityOpen = false
            ui.scrubMs = null
        }
    }
    BoxWithConstraints(
        Modifier.fillMaxSize().background(Color.Black).testTag("touch:player").onGloballyPositioned {
            playerTop = it.positionInRoot().y.toInt()
            playerLeft = it.positionInRoot().x.toInt()
            playerBounds = it.boundsInWindow()
        }.then(if (asleep) Modifier.clearAndSetSemantics { hideFromAccessibility() } else Modifier)
    ) {
        val presentationPlayer = remember(host.player) { host.player?.let(::ListenerCleanupPlayer) }
        val frameSource by host.output.frameSource.collectAsState()
        if (videoContent == null) {
            PictureSurface(
                presentationPlayer,
                pictureZoom,
                Modifier.fillMaxSize(),
                zoomable = !host.output.usesMpv && !subtitlesBurnedIn(host.state.decision, host.state.subtitleIndex),
                frameSource = frameSource
            )
            PictureBandLookAhead(
                frameSource,
                host.nextEpisode,
                pictureZoom,
                zoomable = !host.output.usesMpv && !subtitlesBurnedIn(host.state.decision, host.state.subtitleIndex)
            )
        } else {
            videoContent()
        }
        if (controlsVisible) Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = .35f)))
        // Skip and the next card sit at the top, so only the controls panel lifts the captions.
        val overlayTop = controlsTop.takeIf { controlsVisible }
        PlayerSubtitles(
            host.player,
            host.localPreferences.appearance,
            overlayTop?.minus(playerTop),
            host.output.subtitleDiagnostics,
            onTopCues = { topCues = it },
            zoom = pictureZoom.takeIf { videoContent == null }
        )
        // In the picture-in-picture window nothing but the picture and its captions: the window's own actions control it.
        if (pip.active) return@BoxWithConstraints
        val narrow = maxWidth < TOUCH_PLAYER_NARROW
        // The gesture layer is below the buttons and slider. TalkBack gets an explicit show/hide action.
        Box(
            Modifier.fillMaxSize().testTag("touch:gestures").pointerInput(host) {
                detectTapGestures(
                    onTap = {
                        ui.visible = !ui.visible
                        ui.interact()
                    },
                    onDoubleTap = { offset ->
                        val forward = offset.x >= size.width / 2
                        if (!forward || liveForwardSeekAllowed(host.isLive, host.liveWindow, host.position, host.liveBufferExpired)) {
                            host.seek(if (forward) TOUCH_SEEK_STEP_MS else -TOUCH_SEEK_STEP_MS)
                        }
                    }
                )
            }.semantics {
                contentDescription = "Video player"
                onClick(label = if (latestControlsVisible) "Hide controls" else "Show controls") {
                    ui.visible = !ui.visible
                    ui.interact()
                    true
                }
                // PLAY-03's reader actions: a screen reader reaches a seek without first showing the controls.
                customActions = if (!host.isLive || (host.liveCanTimeShift && !host.liveBufferExpired)) {
                    buildList {
                        add(
                            CustomAccessibilityAction("Back 10 seconds") {
                                host.seek(-TOUCH_SEEK_STEP_MS)
                                true
                            }
                        )
                        if (liveForwardSeekAllowed(host.isLive, host.liveWindow, host.position, host.liveBufferExpired)) {
                            add(
                                CustomAccessibilityAction("Forward 10 seconds") {
                                    host.seek(TOUCH_SEEK_STEP_MS)
                                    true
                                }
                            )
                        }
                    }
                } else {
                    emptyList()
                }
            }
        )
        // PLAY-27: top of the frame, clear of subtitles and controls. A tap opens the Playback info it points to.
        val noticeDevice = touchDeviceNoun(LocalConfiguration.current.smallestScreenWidthDp)
        // A wide window holds the notice beside the action column, so Skip keeps its place at the top.
        val layoutDirection = LocalLayoutDirection.current
        val safeSides = WindowInsets.safeDrawing.let {
            with(density) { (it.getLeft(density, layoutDirection) + it.getRight(density, layoutDirection)).toDp() }
        }
        val noticeRoom = maxWidth - safeSides - TOUCH_PLAYER_EDGE * 2 - TOUCH_ACTIONS_WIDTH - 12.dp
        val noticeCap = noticeRoom.takeIf { it >= TOUCH_NOTICE_MIN_BESIDE }
        val conversionNotice = host.state.decision?.takeIf { host.localPreferences.conversionNotice }?.let {
            ConversionNotice.of(it, host.state.subtitleIndex, noticeDevice, host.localPreferences.tuning)
        }
        // A short window at a large font has no room for the notice above the controls, so it waits for them to hide
        // rather than covering them. Measured as the card lays out: its width, the title and the line at this font.
        val noticeMeasurer = rememberTextMeasurer()
        val titleStyle = MaterialTheme.typography.titleMedium
        val lineStyle = LocalTextStyle.current.copy(fontSize = 16.sp)
        val noticeBottom = conversionNotice?.let { notice ->
            val cardWidth = minOf(480.dp, noticeCap ?: (maxWidth - safeSides - TOUCH_PLAYER_EDGE * 2))
            val text = Constraints(maxWidth = with(density) { (cardWidth - 24.dp).roundToPx() }.coerceAtLeast(0))
            val title = noticeMeasurer.measure(notice.title, titleStyle, constraints = text).size.height
            val line = noticeMeasurer.measure(touchConversionNoticeLine(notice), lineStyle, constraints = text).size.height
            val top = WindowInsets.safeDrawing.getTop(density) + with(density) { TOUCH_PLAYER_EDGE.roundToPx() }
            top + title + line + with(density) { 28.dp.roundToPx() }
        }
        // TalkBack keeps the controls up for good, and its user needs the announcement most, so it never waits there.
        val noticeClearsControls = accessible ||
            !controlsVisible ||
            noticeBottom == null ||
            // On a small phone there is room above the panel but not for Play as well, so it waits there too.
            controlsTop?.let { noticeBottom + with(density) { 96.dp.roundToPx() } <= it - playerTop } == true
        EngineFallbackNotice(
            host,
            shown = host.player != null && foreground && !host.state.preparing,
            modifier = Modifier.align(Alignment.TopEnd).windowInsetsPadding(WindowInsets.safeDrawing).padding(TOUCH_PLAYER_EDGE),
            large = false
        )
        ConversionNoticeHost(
            conversionNotice,
            allowed = !topCues &&
                host.player != null &&
                foreground &&
                !host.state.preparing &&
                actionsVisible &&
                noticeClearsControls,
            modifier = Modifier.align(Alignment.TopStart).windowInsetsPadding(WindowInsets.safeDrawing).padding(TOUCH_PLAYER_EDGE),
            memory = host.conversionNotice,
            card = { notice, placement, announce, details ->
                DisposableEffect(Unit) {
                    conversionCardReleased = false
                    onDispose {
                        noticeBounds = null
                        conversionCardReleased = true
                    }
                }
                TouchConversionNoticeCard(
                    notice,
                    placement.then(noticeCap?.let { Modifier.widthIn(max = it) } ?: Modifier)
                        .onGloballyPositioned { noticeBounds = it.boundsInRoot() },
                    announce,
                    details
                )
            }
        ) {
            ui.sheet = TouchPlayerSheet.Info
            ui.interact()
        }

        val adaptiveNotice = host.adaptiveQualityNotice.takeUnless { offlineQuality }
        var announcedQuality by remember(host) { mutableStateOf(adaptiveNotice) }
        var qualityCue by remember(host) { mutableStateOf<String?>(null) }
        val chipExpected = groupPresentation?.let { it.groupId != null || it.phase == "Reconnecting" } == true
        val qualityCueAllowed = foreground &&
            controlsVisible &&
            !host.state.preparing &&
            !topCues &&
            !captionsPresent &&
            noticeBounds == null &&
            (conversionNotice == null || conversionCardReleased) &&
            topActionsMeasured &&
            transportBounds != null &&
            (!chipExpected || chipBounds != null)
        LaunchedEffect(host, adaptiveNotice, qualityCueAllowed) {
            if (adaptiveNotice == null) announcedQuality = null
            if (!qualityCueAllowed || adaptiveNotice != qualityCue) qualityCue = null
        }
        LaunchedEffect(host, qualityCue) {
            if (qualityCue != null) {
                delay(5_000)
                qualityCue = null
            }
        }
        val qualityCandidate = adaptiveNotice?.takeIf { it != announcedQuality || it == qualityCue }
        if (qualityCueAllowed && qualityCandidate != null && controlsTop != null) {
            val safeTop = WindowInsets.safeDrawing.getTop(density)
            val safeLeft = WindowInsets.safeDrawing.getLeft(density, layoutDirection)
            val safeRight = WindowInsets.safeDrawing.getRight(density, layoutDirection)
            val cueTop = maxOf(
                safeTop + with(density) { TOUCH_PLAYER_EDGE.roundToPx() },
                chipBounds?.bottom?.toInt()?.minus(playerTop) ?: 0,
                topActionsBottom - playerTop
            )
            val cueBottom = requireNotNull(controlsTop) - playerTop
            // Measure the native message once. No space means defer; never draw over another role.
            Layout(
                content = {
                    Snackbar(
                        modifier = Modifier.testTag("touch:quality-cue").semantics { liveRegion = LiveRegionMode.Polite }
                            .onGloballyPositioned {
                                if (qualityCandidate != announcedQuality) {
                                    announcedQuality = qualityCandidate
                                    qualityCue = qualityCandidate
                                }
                            }
                    ) { Text(qualityCandidate, Modifier.testTag("touch:quality-cue-text")) }
                },
                modifier = Modifier.fillMaxSize()
            ) { measurables, constraints ->
                val edge = TOUCH_PLAYER_EDGE.roundToPx()
                val width = minOf(480.dp.roundToPx(), (constraints.maxWidth - safeLeft - safeRight - edge * 2).coerceAtLeast(0))
                val message = measurables.single().measure(Constraints.fixedWidth(width))
                val gap = 8.dp.roundToPx()
                val x = safeLeft + (constraints.maxWidth - safeLeft - safeRight - message.width) / 2
                val transport = transportBounds?.translate(-playerLeft.toFloat(), -playerTop.toFloat())
                fun messageBounds(bottom: Int) = Rect(
                    x.toFloat(),
                    (bottom - message.height).toFloat(),
                    (x + message.width).toFloat(),
                    bottom.toFloat()
                )
                val paddedTransport = transport?.let {
                    Rect(it.left - gap, it.top - gap, it.right + gap, it.bottom + gap)
                }
                val panelBottom = cueBottom - gap
                val bottom = if (paddedTransport?.overlaps(messageBounds(panelBottom)) == true) {
                    minOf(panelBottom, kotlin.math.floor(requireNotNull(transport).top - gap).toInt())
                } else {
                    panelBottom
                }
                val fits = bottom - message.height >= cueTop + gap &&
                    paddedTransport != null &&
                    !paddedTransport.overlaps(messageBounds(bottom))
                layout(constraints.maxWidth, constraints.maxHeight) {
                    if (fits && noticeBounds == null && !captionsPresent && (conversionNotice == null || conversionCardReleased)) {
                        message.place(x, bottom - message.height)
                    }
                }
            }
        }

        // Preview is an overlay above the measured controls, never a child of their column.
        // Loading a bitmap during a held gesture must not move the slider under the finger.
        val sourceId = host.state.decision?.mediaSourceId
        val info = chooseTrickplay(host.metadata, sourceId, (resources.displayMetrics.widthPixels / 4).coerceIn(160, 640))
        val preview = ui.scrubMs ?: host.seekPreview
        val tile = preview?.let { target -> info?.let { trickplayTile(it, target) } }
        val chapterName = preview?.let { seekChapterName(host.metadata.chapters, it) }
        val pictured = tile != null && host.tiles != null && sourceId != null
        // Without a picture the clock beside the bar already says the time, so only a chapter's name is worth showing.
        if (controlsVisible && preview != null && (pictured || chapterName != null)) {
            val controlsSize = with(density) { controlsHeight.toDp() }
            val chapterLine = if (chapterName == null) {
                0.dp
            } else {
                with(density) { MaterialTheme.typography.bodySmall.lineHeight.toDp() }
            }
            val imageHeight = (maxHeight - controlsSize - 56.dp - chapterLine).coerceIn(0.dp, 135.dp)
            val pictureFits = pictured && imageHeight > 0.dp
            if (pictureFits || chapterName != null) {
                Surface(
                    // Over the transport while a finger holds the bar, so no button hides the time or the name; under it
                    // after a Back or Forward tap, whose next tap must still land.
                    Modifier.zIndex(if (ui.scrubMs != null) 1f else 0f).align(Alignment.BottomStart)
                        .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
                        .padding(start = 16.dp, bottom = controlsSize + 8.dp)
                        .testTag("touch:thumbnail"),
                    color = MaterialTheme.colorScheme.surface.copy(alpha = 0.96f),
                    shape = RoundedCornerShape(8.dp),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
                ) {
                    if (pictureFits) {
                        // A long name ends with the picture it belongs to.
                        Box(Modifier.padding(4.dp).widthIn(max = maxOf(imageHeight * 16 / 9, 160.dp))) {
                            TrickplayPreview(
                                requireNotNull(host.tiles),
                                requireNotNull(sourceId),
                                requireNotNull(tile),
                                preview,
                                imageHeight,
                                chapterName
                            )
                        }
                    } else if (maxHeight - controlsSize < 48.dp + chapterLine * 2) {
                        // Large type on a short window: the time is beside the bar already, so the name goes alone.
                        Text(
                            chapterName.orEmpty(),
                            Modifier.padding(horizontal = 12.dp, vertical = 4.dp).widthIn(max = 280.dp),
                            style = MaterialTheme.typography.bodySmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    } else {
                        Column(
                            Modifier.padding(horizontal = 12.dp, vertical = 8.dp).widthIn(max = 280.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) { SeekPreviewLabel(preview, chapterName) }
                    }
                }
            }
        }

        if (groupPresentation?.groupId == null && groupPresentation?.phase != "Reconnecting") {
            SideEffect { chipBounds = null }
        }
        SyncPlayerChip(
            host.sync,
            Modifier.align(Alignment.TopStart)
                .windowInsetsPadding(WindowInsets.safeDrawing).padding(16.dp).widthIn(max = 440.dp)
                .onGloballyPositioned { chipBounds = it.boundsInRoot() }
        )

        if (!controlsVisible) SideEffect { transportBounds = null }
        if (controlsVisible) {
            val frame = subtitleVideoFrame(
                constraints.maxWidth,
                constraints.maxHeight,
                host.player?.videoSize ?: androidx.media3.common.VideoSize.UNKNOWN
            )
            // As on TV: an episode with one after it has Next, except in a group, whose host moves it on.
            val next = host.nextEpisode.takeUnless { host.isLive || host.item.type != "Episode" || host.sync?.participating == true }
            val transportGap = if (next != null && maxWidth < TOUCH_PLAYER_TIGHT) 12.dp else 24.dp
            val transportWidth = if (next == null) 208.dp else 64.dp + 48.dp * 4 + transportGap * 4
            val transportOffset = touchTransportPlacement(
                constraints.maxWidth,
                constraints.maxHeight,
                controlsHeight,
                Rect(frame.left.toFloat(), frame.top.toFloat(), frame.right.toFloat(), frame.bottom.toFloat()),
                listOfNotNull(noticeBounds, actionsBounds?.takeIf { actionsHeight > 0 }, chipBounds?.takeIf { chipExpected }).map {
                    it.translate(-playerLeft.toFloat(), -playerTop.toFloat())
                },
                with(density) { transportWidth.roundToPx() },
                with(density) { 64.dp.roundToPx() },
                safeArea = Rect(
                    WindowInsets.safeDrawing.getLeft(density, layoutDirection).toFloat(),
                    WindowInsets.safeDrawing.getTop(density).toFloat(),
                    (constraints.maxWidth - WindowInsets.safeDrawing.getRight(density, layoutDirection)).toFloat(),
                    (constraints.maxHeight - WindowInsets.safeDrawing.getBottom(density)).toFloat()
                ),
                clearance = with(density) { 16.dp.toPx() }
            )
            Row(
                Modifier.align(Alignment.TopCenter).offset { transportOffset }
                    .testTag("touch:transport").onGloballyPositioned { transportBounds = it.boundsInRoot() },
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(transportGap)
            ) {
                // Next stands to the right of the three; an equal space on the left keeps Play in the middle.
                if (next != null) Box(Modifier.size(48.dp))
                val canSeek = !host.isLive || (host.liveCanTimeShift && !host.liveBufferExpired)
                PlayerIconButton(
                    "back10",
                    "Back 10 seconds",
                    Modifier.testTag("touch:back10"),
                    enabled = canSeek,
                    liveSeek = host.isLive,
                    videoSeekBacking = true
                ) {
                    host.seek(-TOUCH_SEEK_STEP_MS)
                }
                FilledIconButton(
                    onClick = {
                        val pending = host.deferredNext
                        if (pending != null) host.finish(pending) else host.player?.performTouchPrimaryAction(host.sync)
                        ui.interact()
                    },
                    enabled = primaryAction != null && (!host.isLive || host.liveCanTimeShift),
                    colors = touchPlayerToggleColors(host.isLive),
                    modifier = Modifier.size(64.dp)
                        .testTag("touch:toggle").semantics {
                            contentDescription = if (primaryAction == "pause") pauseLabel else playLabel
                            stateDescription = primaryState
                        }
                ) {
                    Icon(playerActionIcon(if (primaryAction == "pause") "pause" else "play"), null, Modifier.size(32.dp))
                }
                PlayerIconButton(
                    "forward10",
                    "Forward 10 seconds",
                    Modifier.testTag("touch:forward10"),
                    enabled = canSeek && liveForwardSeekAllowed(host.isLive, host.liveWindow, host.position, host.liveBufferExpired),
                    liveSeek = host.isLive,
                    videoSeekBacking = true
                ) {
                    host.seek(TOUCH_SEEK_STEP_MS)
                }
                if (next != null) {
                    PlayerIconButton(
                        "next",
                        "Next episode",
                        Modifier.testTag("touch:next"),
                        enabled = !host.exitRequested,
                        videoSeekBacking = true
                    ) {
                        host.finish(next)
                    }
                }
            }
        }
        if (controlsVisible) {
            Column(
                // The scrim reaches the screen's edges behind a cutout; only its content keeps to the safe area (TOUCH-10).
                Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                    .onGloballyPositioned {
                        controlsTop = it.positionInRoot().y.toInt()
                        controlsHeight = it.size.height
                    }
                    .testTag("touch:panel").touchPlayerScrim()
                    .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom))
                    .heightIn(max = if (landscape) 260.dp else 430.dp)
                    .verticalScroll(rememberScrollState()).padding(horizontal = TOUCH_PLAYER_EDGE, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                // PLAY-34: on top of the panel, which stands on the screen's foot, so it moves nothing when it comes or goes.
                sleepTimer.caption(sleepNow, movie = host.item.type != "Episode")?.let {
                    Text(
                        it,
                        color = Color.White.copy(alpha = .74f),
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.testTag("touch:sleep-caption")
                    )
                }
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    // P-4: a visible way out, first in the row, leaving through Stop's cleanup and report.
                    IconButton(
                        onClick = { host.finish(reason = "close-button") },
                        colors = IconButtonDefaults.iconButtonColors(contentColor = Color.White),
                        modifier = Modifier.size(48.dp).testTag("touch:close")
                    ) {
                        Icon(touchActionIcon("back"), stringResource(R.string.player_close))
                    }
                    // An episode says which show and which one it is, as on TV (CAT-02b); anything else has the one name.
                    val episode = !host.isLive && host.item.type == "Episode" && !host.item.seriesName.isNullOrBlank()
                    Column(Modifier.weight(1f)) {
                        Text(
                            when {
                                host.isLive -> host.liveProgram?.name ?: host.item.name
                                episode -> host.item.seriesName.orEmpty()
                                else -> app.pictureshow.core.episodeTitle(host.item)
                            },
                            color = Color.White,
                            style = MaterialTheme.typography.titleMedium,
                            maxLines = if (episode) 1 else 2,
                            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                            modifier = Modifier.testTag("touch:title")
                        )
                        if (episode) {
                            Text(
                                listOfNotNull(
                                    app.pictureshow.core.episodeCode(host.item),
                                    app.pictureshow.core.episodeTitle(host.item).takeIf(String::isNotBlank)
                                ).joinToString(" · "),
                                color = Color.White.copy(alpha = .8f),
                                style = MaterialTheme.typography.bodyMedium,
                                maxLines = 1,
                                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                                modifier = Modifier.testTag("touch:subtitle")
                            )
                        }
                    }
                    // P-5: a turned-off Watch together still answers a tap, saying why, and looks dimmed.
                    val syncUnavailable = when {
                        host.isLive -> stringResource(R.string.sync_live_unavailable)
                        offlineQuality -> stringResource(R.string.sync_download_unavailable)
                        else -> null
                    }
                    IconButton(
                        onClick = {
                            if (syncUnavailable == null) host.sync?.show() else playerNote = syncUnavailable
                            ui.interact()
                        },
                        colors = IconButtonDefaults.iconButtonColors(
                            contentColor = if (syncUnavailable == null) Color.White else Color.White.copy(alpha = .45f)
                        ),
                        modifier = Modifier.size(48.dp).testTag("touch:syncplay").semantics {
                            syncUnavailable?.let { stateDescription = it }
                        }
                    ) {
                        Icon(syncIcon("group"), stringResource(R.string.sync_title))
                    }
                    TouchBarButton(
                        {
                            if (offlineQuality) playerNote = qualityFixed else qualityOpen = true
                            ui.interact()
                        },
                        Modifier.widthIn(max = 180.dp).testTag("touch:quality").semantics {
                            contentDescription = if (offlineQuality) downloadLabel else "Quality · ${host.qualityLabel}"
                            stateDescription = if (offlineQuality) qualityFixed else host.qualityLabel
                        },
                        enabled = offlineQuality || (!host.state.preparing && host.state.decision != null),
                        contentPadding = PaddingValues(
                            start = if (host.isLive) 0.dp else TOUCH_BAR_TEXT_INSET,
                            end = 0.dp,
                            top = 8.dp,
                            bottom = 8.dp
                        )
                    ) {
                        // Upright on a phone the words would squeeze the title into a thin column, so it's an icon there. A
                        // download's is always one, dimmed like Watch together: a tap says why.
                        if (narrow || offlineQuality) {
                            val tint = if (offlineQuality) Color.White.copy(alpha = .45f) else Color.White
                            Icon(playerActionIcon("quality"), null, tint = tint)
                        } else {
                            Text(
                                "Quality · ${host.qualityLabel}",
                                maxLines = 1,
                                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
                            )
                        }
                    }
                }
                if (offlineQuality) {
                    Text(
                        downloadLabel,
                        color = Color.White,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.testTag("touch:quality-notice")
                    )
                }
                if (host.isLive) {
                    val time = liveTime()
                    Text(
                        listOfNotNull(
                            host.liveChannel?.name ?: host.item.name,
                            host.liveProgram?.let { time.range(it.startDate, it.endDate) }
                        ).joinToString(" · "),
                        color = Color.White.copy(alpha = .74f),
                        style = MaterialTheme.typography.bodySmall
                    )
                }
                val spoken = rememberAnnouncedPosition(
                    paused,
                    seekRequest = ui.scrubMs ?: host.seekPreview ?: host.state.seekTargetMs,
                    durationMs = host.duration,
                    ended = host.ended,
                    positionMs = host.position
                )
                if (host.isLive) {
                    TouchLivePlayerTimeline(host, ui, paused)
                } else {
                    // Read so the time moves on while paused, when nothing else redraws it.
                    rememberMinute().value
                    val endsAt = host.endsAtEpochMs(speed.speed)?.let { endsAtLabel(it) }
                    // The room over the total time, under the title line, holds one small line, so it takes no row of its own
                    // and moves nothing. Larger type needs the row.
                    val endsAtFits = density.fontScale <= TOUCH_ENDS_AT_FONT
                    val endsAtLine: @Composable (Modifier) -> Unit = { modifier ->
                        endsAt?.let {
                            Text(
                                it,
                                color = Color.White.copy(alpha = .74f),
                                style = MaterialTheme.typography.labelSmall,
                                maxLines = 1,
                                modifier = modifier.testTag("touch:ends-at")
                            )
                        }
                    }
                    if (!endsAtFits) endsAtLine(Modifier.align(Alignment.End))
                    Box {
                        TouchPlayerScrubber(host.position, host.duration, ui.scrubMs, ended = host.ended, spokenMs = spoken, onPreview = {
                            ui.scrubMs = it
                            ui.interact()
                        }, onSeek = {
                            ui.scrubMs?.let(host::seekTo)
                            ui.scrubMs = null
                        })
                        if (endsAtFits) endsAtLine(Modifier.align(Alignment.TopEnd).offset(y = (-14).dp))
                    }
                }
                Row(
                    Modifier.fillMaxWidth().testTag("touch:secondary"),
                    horizontalArrangement = if (host.isLive) Arrangement.SpaceBetween else Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    listOf(TouchPlayerSheet.Audio, TouchPlayerSheet.Subtitles, TouchPlayerSheet.Speed).forEach { sheet ->
                        PlayerIconButton(
                            if (sheet == TouchPlayerSheet.Subtitles) "cc" else sheet.name.lowercase(),
                            sheet.title,
                            Modifier.testTag("touch:open:$sheet"),
                            state = if (sheet ==
                                TouchPlayerSheet.Speed
                            ) {
                                app.pictureshow.core.playback.PlaybackSpeeds.label(speed.speed)
                            } else {
                                null
                            }
                        ) {
                            ui.sheet = sheet
                            ui.interact()
                        }
                    }
                    if (entry != null) {
                        TouchPlayOnMark(castStatus, filled = castUi?.let(::castIsCasting) == true, enabled = !atEnd) {
                            entry.cast.openChooser(
                                CastPlayRequest(
                                    listOf(castPlayItem(account.server, host.item)),
                                    startMs = host.output.position().milliseconds,
                                    mediaSourceId = host.state.decision?.mediaSourceId,
                                    local = castOutput,
                                    onJellyfinPick = {
                                        entry.remote.playNow(listOf(host.item.id), host.output.position().milliseconds * MS_TO_TICKS)
                                        host.finish(reason = "remote")
                                    }
                                )
                            )
                            ui.interact()
                        }
                    }
                    if (locksOrientation) {
                        PlayerIconButton(
                            // A turning phone held the way the screen will go, not the zoom's corner arrows: the zoom
                            // ("Whole frame") is its own control.
                            if (landscape) "rotate-portrait" else "rotate-landscape",
                            stringResource(if (landscape) R.string.player_rotate_portrait else R.string.player_rotate_landscape),
                            Modifier.testTag("touch:orientation")
                        ) {
                            orientationChoice = if (landscape) PictureOrientation.Portrait else PictureOrientation.Landscape
                            ui.interact()
                        }
                    }
                    Box {
                        PlayerIconButton("more", "More playback options", Modifier.testTag("touch:more")) {
                            moreOpen = true
                            ui.interact()
                        }
                        val boostOffered = !host.isLive
                        val sleepOffered = boostOffered && sleep != null && host.sync?.participating != true
                        val zoomOffered = pictureZoom.offered && videoContent == null
                        // Playback info and Stop are always there. A short window cuts a row in half, so it shows there is more.
                        val menuRows = 2 + listOf(
                            host.metadata.chapters.isNotEmpty(),
                            boostOffered,
                            sleepOffered,
                            pipAvailable,
                            zoomOffered,
                            host.engineSwitchable
                        ).count { it }
                        DropdownMenu(
                            expanded = moreOpen,
                            onDismissRequest = { moreOpen = false },
                            modifier = Modifier.heightIn(max = touchMenuHeight(menuRows, this@BoxWithConstraints.maxHeight))
                        ) {
                            listOf(TouchPlayerSheet.Info, TouchPlayerSheet.Chapters).forEach { sheet ->
                                if (sheet != TouchPlayerSheet.Chapters || host.metadata.chapters.isNotEmpty()) {
                                    DropdownMenuItem(
                                        text = { Text(sheet.title) },
                                        modifier = Modifier.testTag("touch:open:$sheet"),
                                        onClick = {
                                            moreOpen = false
                                            ui.sheet = sheet
                                            ui.interact()
                                        }
                                    )
                                }
                            }
                            // The TV's rule (PLAY-34, PLAY-35): neither on live TV, and no timer over a group's shared timeline.
                            if (boostOffered) {
                                val boost = dialogueBoostValue(host.localPreferences.tuning.dialogueBoost, speed.encodedAudio)
                                DropdownMenuItem(
                                    text = { Text("${TouchPlayerSheet.Boost.title} · $boost") },
                                    // Dimmed but readable: the words are why it can't be used.
                                    colors = MenuDefaults.itemColors(
                                        disabledTextColor = MaterialTheme.colorScheme.onSurfaceVariant
                                    ),
                                    enabled = !speed.encodedAudio,
                                    modifier = Modifier.testTag("touch:open:${TouchPlayerSheet.Boost}"),
                                    onClick = {
                                        moreOpen = false
                                        ui.sheet = TouchPlayerSheet.Boost
                                        ui.interact()
                                    }
                                )
                                if (sleepOffered) {
                                    val value = sleepTimeLeft(sleepTimer, sleepNow)
                                        ?: sleepTimerLabel(sleepTimer.choice, movie = host.item.type != "Episode")
                                    DropdownMenuItem(
                                        text = { Text("${TouchPlayerSheet.Sleep.title} · $value") },
                                        modifier = Modifier.testTag("touch:open:${TouchPlayerSheet.Sleep}"),
                                        onClick = {
                                            moreOpen = false
                                            ui.sheet = TouchPlayerSheet.Sleep
                                            ui.interact()
                                        }
                                    )
                                }
                            }
                            if (pipAvailable) {
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.player_pip)) },
                                    modifier = Modifier.testTag("touch:pip"),
                                    onClick = {
                                        moreOpen = false
                                        pip.enterNow()
                                    }
                                )
                            }
                            if (zoomOffered) {
                                DropdownMenuItem(
                                    text = { Text(if (pictureZoom.zoomed) "Whole frame" else "Zoom to picture") },
                                    modifier = Modifier.testTag("touch:picture-zoom"),
                                    onClick = {
                                        moreOpen = false
                                        pictureZoom.toggle()
                                        ui.interact()
                                    }
                                )
                            }
                            if (host.engineSwitchable) {
                                val toMpv = host.shownEngineChoice != PlaybackEngineChoice.Mpv
                                val next = if (toMpv) PlaybackEngineChoice.Mpv else PlaybackEngineChoice.Automatic
                                val label = if (toMpv) R.string.engine_switch_mpv else R.string.engine_switch_automatic
                                DropdownMenuItem(
                                    text = { Text(stringResource(label)) },
                                    modifier = Modifier.testTag("touch:engine"),
                                    onClick = {
                                        moreOpen = false
                                        host.chooseEngine(next)
                                    }
                                )
                            }
                            DropdownMenuItem(
                                text = { Text("Stop") },
                                modifier = Modifier.testTag("touch:stop"),
                                onClick = {
                                    moreOpen = false
                                    host.finish(reason = "stop-button")
                                }
                            )
                        }
                    }
                }
                host.state.reportError?.let { Text("Could not save progress: $it", color = Color.White) }
            }
        }
        if (host.error == null && !host.switching) {
            // Reserve the full action band: a narrow Skip can become the next-episode card without moving its target.
            // A narrow window can't hold the notice and that band side by side, so actions wait below it.
            val noticeGap = noticeBounds?.takeIf {
                noticeCap == null || (it.right > actionsLeft && actionsLeft + actionsWidth > it.left)
            }
                ?.let { with(density) { it.height.toDp() + 12.dp } } ?: 0.dp
            // Whatever is showing keeps its place when the notice ends; the gap closes once the column is empty.
            val belowNotice = if (actionsHeight > 0 && noticeBounds == null) heldNoticeGap else noticeGap
            SideEffect { heldNoticeGap = belowNotice }
            val chipActionGapPx = with(density) { 12.dp.toPx() }
            val chipGap = chipBounds?.takeIf {
                chipExpected &&
                    actionsHeight > 0 &&
                    it.right + chipActionGapPx > actionsLeft &&
                    actionsLeft + actionsWidth + chipActionGapPx > it.left
            }?.let {
                with(density) {
                    (it.bottom - playerTop - WindowInsets.safeDrawing.getTop(this)).toDp() - TOUCH_PLAYER_EDGE + 12.dp
                }.coerceAtLeast(0.dp)
            } ?: 0.dp
            // One anchor in every state: a tap aimed at Cancel lands on Cancel whether or not the controls just appeared.
            Column(
                Modifier.align(Alignment.TopEnd).testTag("touch:actions").windowInsetsPadding(WindowInsets.safeDrawing)
                    .padding(top = maxOf(belowNotice, chipGap))
                    .padding(TOUCH_PLAYER_EDGE)
                    .widthIn(max = TOUCH_ACTIONS_WIDTH.coerceAtMost(this@BoxWithConstraints.maxWidth - TOUCH_PLAYER_EDGE * 2))
                    .onGloballyPositioned {
                        // Not boundsInRoot: an empty column has no bounds, which would read as a left edge of 0.
                        actionsLeft = it.positionInRoot().x
                        actionsHeight = it.size.height
                        actionsWidth = it.size.width
                        topActionsBottom = (it.positionInRoot().y + it.size.height).toInt()
                        topActionsMeasured = true
                        actionsBounds = it.boundsInRoot()
                    },
                horizontalAlignment = Alignment.End,
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                val next = (host.deferredNext ?: host.nextEpisode)?.takeUnless { host.nextCancelled }
                val trigger = host.nextTriggerMs()
                val eligible = host.deferredNext != null || (trigger != null && host.position >= trigger)
                // The More menu drops down over the card's corner and hid its Cancel (ph13-more3): the card steps aside
                // while the menu is open, its countdown already held by `suspended` below, and returns as it was.
                val cardVisible = actionsVisible && !moreOpen
                // With the card up its Play now is the one primary, and Skip travels inside it, quietly.
                val cardUp = next != null && cardVisible && (eligible || host.ended)
                SegmentControl(host.segments, host.position, host.segmentModesForViewing(), host::seekTo, {
                }, showButton = cardVisible && !cardUp, button = { label, action ->
                    // 48 dp drawn, not 40 in a 48 dp target: its top then meets the notice's beside it.
                    Button(onClick = action, Modifier.heightIn(min = 48.dp).testTag("touch:skip")) { Text(label) }
                })
                next?.let {
                    key(host.deferredNext, host.output.stopGeneration) {
                        val suspended =
                            paused ||
                                playback.buffering ||
                                host.state.preparing ||
                                !actionsVisible ||
                                ui.scrubMs != null ||
                                choosing ||
                                moreOpen
                        val creditsCountdown = host.creditsCountdown && creditsStartMs(host.duration, host.segments) != null
                        val autoPlay = host.sync?.participating != true &&
                            !accessible &&
                            foreground &&
                            !pauseIntent &&
                            host.deferredNext == null &&
                            // PLAY-34: End of episode (or a timer that fired on this item) holds the next one.
                            sleepTimer.allowsAutomaticNext(host.item.id) &&
                            host.localPreferences.tuning.canAutomaticallyAdvance(host.ended)
                        val skip = activeSegment(host.segments, host.position, host.localPreferences.segmentModes)
                            ?.takeIf { (host.localPreferences.segmentModes[it.type] ?: SegmentMode.Ask) == SegmentMode.Ask }
                        NextEpisodeControl(
                            account, next, eligible, host.ended, suspended,
                            onFocusRemoved = {}, onPlay = { host.finish(next) }, onCancel = host::cancelNext,
                            remainingMs = if (creditsCountdown) null else (host.duration - host.position).coerceAtLeast(0),
                            autoPlay = autoPlay,
                            visible = cardVisible,
                            countdownSeconds = host.localPreferences.tuning.nextEpisodeCountdownSeconds,
                            stillWatching = host.localPreferences.tuning.stillWatching,
                            stillWatchingPrompt = { keepWatching, stop -> TouchStillWatchingPrompt(next.name, keepWatching, stop) },
                            card = { seconds, play, cancel ->
                                val shown = nextEpisodeCardSeconds(
                                    seconds,
                                    creditsCountdown,
                                    host.duration.takeIf { it > 0 }?.let { (it - host.position).coerceAtLeast(0) } ?: 0,
                                    speed.speed.toDouble(),
                                    autoPlay,
                                    host.ended,
                                    suspended
                                )
                                TouchNextEpisodeCard(
                                    listOfNotNull(app.pictureshow.core.episodeCode(next), app.pictureshow.core.episodeTitle(next))
                                        .joinToString(" · "),
                                    shown ?: 0,
                                    shown != null,
                                    play,
                                    cancel,
                                    announcement = catalogAnnouncement(next),
                                    skipLabel = skip?.let { "Skip ${segmentLabel(it.type)}" },
                                    onSkip = { skip?.let { host.seekTo(it.endMs) } },
                                    picture = app.pictureshow.core.imageUrl(account.server, next, 480, wide = true)
                                )
                            }
                        )
                    }
                }
            }
        }
        val message = when {
            host.switching -> "Starting next episode…"
            host.findingNext && !host.exitRequested -> "Finding next episode…"
            host.error != null -> host.error
            host.state.bufferingSlow -> "Still waiting for playback. You can go back and try again."
            host.state.preparing -> "Preparing playback…"
            else -> null
        }
        if (message != null) {
            Surface(Modifier.align(Alignment.Center).padding(24.dp).widthIn(max = 480.dp), color = MaterialTheme.colorScheme.surface) {
                Column(Modifier.padding(16.dp)) {
                    Text(message)
                    if (host.error != null) host.state.reportError?.let { Text("Could not save progress: $it") }
                    if (host.error != null) Button(onClick = { host.finish(reason = "error-back") }) { Text("Back to details") }
                }
            }
        }
    }
    if (qualityOpen && host.error == null && !host.switching && !offlineQuality) {
        PlayerQualityMenu(host.qualityOverrideMbps, host.automaticQualityContext, host.adaptiveQualityNotice, true, {
            host.setQualityOverride(it)
            ui.interact()
        }, {
            qualityOpen = false
            ui.interact()
        })
    }
    playerNote?.takeIf { !pip.active }?.let { note ->
        TouchPlayerNote(note)
    }
    ui.sheet?.let { sheet ->
        TouchPlayerSheetContent(sheet, host, trackMenus, account, onDismiss = {
            ui.sheet = null
            ui.interact()
        }, onSeek = host::seekTo)
    }
    // The picture-in-picture window just stops on its last picture; there is no touch to wake it with.
    if (asleep && !pip.active) TouchAsleepCover(wake)
}

/** PLAY-34: the timer has fired. Dark enough to sleep by, and the first touch anywhere only brings the controls back. */
@Composable
private fun TouchAsleepCover(onWake: () -> Unit) {
    val wake by rememberUpdatedState(onWake)
    Box(
        Modifier.fillMaxSize().background(Color.Black.copy(alpha = ASLEEP_DIM)).testTag("touch:asleep")
            .pointerInput(Unit) {
                detectTapGestures(
                    onPress = {
                        tryAwaitRelease()
                        wake()
                    }
                )
            }.semantics {
                contentDescription = "Paused by the sleep timer"
                liveRegion = LiveRegionMode.Polite
                role = Role.Button
                onClick(label = "Show controls") {
                    wake()
                    true
                }
            }
    )
}

/**
 * Lines for the options, each a list of indexes. Greedy, except that no option is left alone on the last line when the
 * line above can spare one: only a very large font on a narrow window gets here.
 */
internal fun touchOptionLines(widths: List<Int>, room: Int, gap: Int): List<List<Int>> {
    val lines = mutableListOf<MutableList<Int>>()
    var used = 0
    widths.forEachIndexed { index, width ->
        if (lines.isEmpty() || used + gap + width > room) {
            lines.add(mutableListOf(index))
            used = width
        } else {
            lines.last().add(index)
            used += gap + width
        }
    }
    val last = lines.last()
    val above = lines.getOrNull(lines.size - 2)
    if (last.size == 1 && above != null && above.size > 1 && widths[above.last()] + gap + widths[last[0]] <= room) {
        last.add(0, above.removeAt(above.lastIndex))
    }
    return lines
}

/** The most columns, up to three, that hold every label on one line with some air before the next column's text. */
internal fun touchOptionColumns(textWidths: List<Int>, room: Int, air: Int): Int =
    (3 downTo 2).firstOrNull { columns -> textWidths.all { it <= room / columns - air } } ?: 1

/**
 * The narrow panel's options, in fixed columns so labels don't move with their neighbours' wording. A button keeps its natural
 * width rather than the column's, so its label never wraps; the text starts on the column's edge and the target hangs out by
 * its inset. Measured, so the font scale and each current label count.
 */
@Composable
private fun TouchOptionGrid(options: List<@Composable (Modifier) -> Unit>) {
    Layout(
        content = { options.forEach { it(Modifier) } },
        modifier = Modifier.fillMaxWidth().testTag("touch:option-grid")
    ) { measurables, constraints ->
        val boxes = measurables.map { it.measure(Constraints()) }
        val width = constraints.maxWidth
        val inset = TOUCH_BAR_TEXT_INSET.roundToPx()
        val columns = touchOptionColumns(boxes.map { it.width - inset * 2 }, width, 8.dp.roundToPx())
        val lines = boxes.chunked(columns)
        val lineGap = 4.dp.roundToPx()
        val height = lines.sumOf { line -> line.maxOf { it.height } } + lineGap * (lines.size - 1).coerceAtLeast(0)
        layout(width, height) {
            var y = 0
            lines.forEach { line ->
                val lineHeight = line.maxOf { it.height }
                line.forEachIndexed { column, box ->
                    box.placeRelative(width * column / columns - inset, y + (lineHeight - box.height) / 2)
                }
                y += lineHeight + lineGap
            }
        }
    }
}

/**
 * Play on, a mark beside Stop since both move this viewing away from here. [status] is what a sender is doing elsewhere, the
 * line the browsing bar shows and the player hides, and a reader hears it. Only [filled] draws: the line also speaks for a
 * device that is starting, reconnecting or lost, and a filled mark there would claim the opposite of the truth. Dimmed at the
 * end of a title, which has nothing left to send: its next-episode card is the way on.
 */
@Composable
internal fun TouchPlayOnMark(status: String?, filled: Boolean, enabled: Boolean, onClick: () -> Unit) {
    IconButton(
        onClick,
        Modifier.size(48.dp).testTag("touch:play-on").semantics {
            contentDescription = "Play on"
            status?.let { stateDescription = it }
        },
        enabled = enabled
    ) {
        Icon(touchActionIcon(if (filled) "casting" else "cast"), contentDescription = null, modifier = Modifier.size(24.dp))
    }
}

/**
 * Three groups on one line when all of them fit at their natural size: transport, options, and Stop at the far end, since
 * it exits at once. Otherwise transport and Stop, then the options on a line of their own with their text on Pause's edge,
 * as in the portrait panel. Measured, so the font scale, the title having chapters and the safe insets all count, and a
 * reserved Play/Pause label keeps the transport stable when its state changes.
 */
@Composable
private fun TouchWideControls(
    transport: @Composable () -> Unit,
    options: List<@Composable (Modifier) -> Unit>,
    stop: @Composable () -> Unit
) {
    Layout(
        contents = listOf(transport, { options.forEach { it(Modifier) } }, stop),
        modifier = Modifier.fillMaxWidth().testTag("touch:wide-controls")
    ) { (transportSlot, optionSlots, stopSlot), constraints ->
        val natural = constraints.copy(minWidth = 0, minHeight = 0)
        val transportBox = transportSlot.single().measure(natural)
        val optionBoxes = optionSlots.map { it.measure(natural) }
        val stopBox = stopSlot.single().measure(natural)
        val width = constraints.maxWidth
        val optionGap = 4.dp.roundToPx()
        val groupGap = 16.dp.roundToPx()
        val optionsWidth = optionBoxes.sumOf { it.width } + optionGap * (optionBoxes.size - 1)
        val oneLine = transportBox.width + groupGap + optionsWidth + groupGap + stopBox.width <= width
        val mainHeight = maxOf(transportBox.height, stopBox.height, if (oneLine) optionBoxes.maxOf { it.height } else 0)
        val textInset = 8.dp.roundToPx()
        val lines = if (oneLine) {
            emptyList()
        } else {
            // The options' text, not their target, starts on Pause's edge, so a line has the inset's extra room at each end.
            touchOptionLines(optionBoxes.map { it.width }, width + textInset * 2, optionGap).map { line -> line.map(optionBoxes::get) }
        }
        val lineGap = 4.dp.roundToPx()
        val height = mainHeight + lines.sumOf { line -> lineGap + line.maxOf { it.height } }
        layout(width, height) {
            transportBox.placeRelative(0, (mainHeight - transportBox.height) / 2)
            stopBox.placeRelative(width - stopBox.width, (mainHeight - stopBox.height) / 2)
            if (oneLine) {
                var x = transportBox.width + groupGap
                optionBoxes.forEach {
                    it.placeRelative(x, (mainHeight - it.height) / 2)
                    x += it.width + optionGap
                }
            } else {
                var y = mainHeight
                lines.forEach { line ->
                    y += lineGap
                    val lineHeight = line.maxOf { it.height }
                    var x = -textInset
                    line.forEach {
                        it.placeRelative(x, y + (lineHeight - it.height) / 2)
                        x += it.width + optionGap
                    }
                    y += lineHeight
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TouchPlayerScrubber(
    position: Long,
    duration: Long,
    preview: Long?,
    ended: Boolean = false,
    spokenMs: Long = position,
    onPreview: (Long) -> Unit,
    onSeek: () -> Unit
) {
    val limit = duration.coerceAtLeast(1)
    val shown = preview ?: if (ended) completedPlaybackPosition(position, duration) else playbackEndPosition(position, duration)
    // The clock moves every second; the reader hears it on arrival, pause and seek, as PLAY-06 asks, never per tick.
    val spoken = spokenPlaybackPosition(if (ended) completedPlaybackPosition(position, duration) else preview ?: spokenMs, duration)
    val elapsed = playerTime(shown)
    val total = displayRuntimeMillis(duration)?.let(::playerTime)
    val clockStyle = MaterialTheme.typography.labelMedium
    val measurer = rememberTextMeasurer()
    val clockWidth = with(LocalDensity.current) {
        (
            measurer.measure(elapsed, clockStyle).size.width +
                (total?.let { measurer.measure(it, clockStyle).size.width } ?: 0)
            ).toDp()
    }
    val elapsedClock: @Composable () -> Unit = {
        Text(
            elapsed,
            color = Color.White,
            style = clockStyle,
            modifier = Modifier.testTag("touch:seek-time").clearAndSetSemantics {}
        )
    }
    val totalClock: @Composable () -> Unit = {
        total?.let {
            Text(it, color = Color.White, style = clockStyle, modifier = Modifier.testTag("touch:total-time").clearAndSetSemantics {})
        }
    }
    val sliderInteraction = remember { MutableInteractionSource() }
    val slider: @Composable (Modifier) -> Unit = { modifier ->
        Slider(
            value = shown.coerceIn(0, limit).toFloat(),
            onValueChange = { onPreview(it.toLong().coerceIn(0, limit)) },
            onValueChangeFinished = onSeek,
            valueRange = 0f..limit.toFloat(),
            enabled = duration > 0,
            interactionSource = sliderInteraction,
            thumb = {
                Box(Modifier.height(48.dp), contentAlignment = Alignment.Center) {
                    SliderDefaults.Thumb(
                        interactionSource = sliderInteraction,
                        enabled = duration > 0
                    )
                }
            },
            modifier = modifier.heightIn(min = 48.dp).testTag("touch:scrubber").semantics {
                contentDescription = "Playback position"
                stateDescription = spoken
            }
        )
    }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        // Keep a usable track when large clocks no longer fit beside it; the panel still scrolls.
        if (maxWidth >= clockWidth + 16.dp + 96.dp) {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                elapsedClock()
                slider(Modifier.weight(1f))
                totalClock()
            }
        } else {
            Column {
                slider(Modifier.fillMaxWidth())
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    elapsedClock()
                    totalClock()
                }
            }
        }
    }
}

/**
 * A bar action: tighter than a default text button, so the row fits one line, and still a 48 dp target. A set minimum
 * replaces `TextButton`'s wider one, which centred a short word and took its text off the line it starts from.
 */
@Composable
private fun TouchBarButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    contentPadding: PaddingValues = PaddingValues(horizontal = TOUCH_BAR_TEXT_INSET, vertical = 8.dp),
    content: @Composable () -> Unit
) {
    TextButton(
        onClick,
        modifier.widthIn(min = 48.dp),
        enabled = enabled,
        contentPadding = contentPadding
    ) {
        content()
    }
}

@Composable
internal fun TouchNextEpisodeCard(
    name: String,
    seconds: Long,
    counting: Boolean,
    onPlay: () -> Unit,
    onCancel: () -> Unit,
    announcement: String = name,
    skipLabel: String? = null,
    onSkip: () -> Unit = {},
    picture: String? = null
) {
    Surface(Modifier.fillMaxWidth().testTag("next:card"), color = MaterialTheme.colorScheme.surface, shape = MaterialTheme.shapes.medium) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            if (counting) {
                Text("Next episode · $seconds s left", style = MaterialTheme.typography.labelLarge)
            } else {
                // Nothing is counting; with a reader nothing advances by itself, so the card announces that it arrived.
                Text(
                    "Next episode",
                    style = MaterialTheme.typography.labelLarge,
                    modifier = Modifier.clearAndSetSemantics {
                        heading()
                        liveRegion = LiveRegionMode.Polite
                        contentDescription = "Next episode, $announcement"
                    }
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                if (picture != null) {
                    AsyncImage(
                        picture,
                        contentDescription = null,
                        modifier = Modifier.size(width = 96.dp, height = 54.dp).clip(MaterialTheme.shapes.small)
                            .background(MaterialTheme.colorScheme.surfaceContainerHighest),
                        contentScale = ContentScale.Crop
                    )
                }
                Text(
                    name,
                    Modifier.weight(1f),
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
            // Skip comes last, so it can arrive or leave without moving Play now or Cancel.
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = onPlay,
                    Modifier.testTag("next:play").semantics { contentDescription = "Play now, next episode, $announcement" }
                ) { Text("Play now") }
                TextButton(
                    onClick = onCancel,
                    Modifier.testTag("next:cancel").semantics { contentDescription = "Cancel next episode" }
                ) { Text("Cancel") }
                if (skipLabel != null) {
                    // At the card's end, so its inner margin is the same both sides; Cancel stays where it was.
                    Box(Modifier.weight(1f), contentAlignment = Alignment.CenterEnd) {
                        FilledTonalButton(
                            onClick = onSkip,
                            Modifier.testTag("touch:skip"),
                            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp)
                        ) { Text(skipLabel) }
                    }
                }
            }
        }
    }
}

internal fun touchConversionNoticeLine(notice: ConversionNotice) = "${notice.reason} ${notice.fix} $TOUCH_CONVERSION_NOTICE_ACTION"

/** Never blocks the video: a passing tap anywhere else still reaches the player, and playback continues underneath. */
@Composable
internal fun TouchConversionNoticeCard(
    notice: ConversionNotice,
    modifier: Modifier = Modifier,
    announce: Boolean = true,
    onDetails: () -> Unit
) {
    Surface(
        onClick = onDetails,
        modifier = modifier.widthIn(max = 480.dp).testTag("touch:conversion-notice").semantics(mergeDescendants = true) {
            if (announce) liveRegion = LiveRegionMode.Polite
            onClick(label = "Open Playback info") {
                onDetails()
                true
            }
        },
        color = Color(0xE610131C),
        contentColor = Color.White,
        shape = MaterialTheme.shapes.medium
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(notice.title, style = MaterialTheme.typography.titleMedium)
            Text(touchConversionNoticeLine(notice), fontSize = 16.sp)
        }
    }
}

/** The video's letterboxed rectangle inside the player, in window pixels: where the picture-in-picture window grows from. */
internal fun touchPictureInPictureSource(player: Rect, video: VideoSize): android.graphics.Rect {
    val ratio = if (video.width > 0 && video.height > 0) video.width * video.pixelWidthHeightRatio / video.height else 16f / 9f
    val width = player.width
    val height = player.height
    val fitted = if (width / height > ratio) {
        androidx.compose.ui.geometry.Size(height * ratio, height)
    } else {
        androidx.compose.ui.geometry.Size(width, width / ratio)
    }
    val left = player.left + (width - fitted.width) / 2
    val top = player.top + (height - fitted.height) / 2
    return android.graphics.Rect(
        left.roundToInt(),
        top.roundToInt(),
        (left + fitted.width).roundToInt(),
        (top + fitted.height).roundToInt()
    )
}

/** A short spoken note over the player, for a control that can't act here (P-5). */
@Composable
private fun TouchPlayerNote(text: String) {
    Box(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing).padding(16.dp), contentAlignment = Alignment.TopCenter) {
        Surface(
            Modifier.widthIn(max = 480.dp).testTag("touch:note").semantics { liveRegion = LiveRegionMode.Polite },
            color = MaterialTheme.colorScheme.inverseSurface,
            contentColor = MaterialTheme.colorScheme.inverseOnSurface,
            shape = MaterialTheme.shapes.medium
        ) {
            Text(text, Modifier.padding(horizontal = 16.dp, vertical = 12.dp), style = MaterialTheme.typography.bodyMedium)
        }
    }
}
