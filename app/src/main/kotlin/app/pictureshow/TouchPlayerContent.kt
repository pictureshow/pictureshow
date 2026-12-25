/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package app.pictureshow

import android.content.res.Configuration
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateFloatAsState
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
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.graphics.graphicsLayer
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
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.coerceAtMost
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.common.text.CueGroup
import app.pictureshow.core.Account
import app.pictureshow.core.NextCard
import app.pictureshow.core.SegmentMode
import app.pictureshow.core.activeSegment
import app.pictureshow.core.cast.CastLocalMoment
import app.pictureshow.core.cast.CastLocalOutput
import app.pictureshow.core.cast.CastPlayRequest
import app.pictureshow.core.cast.CastSenderHost
import app.pictureshow.core.cast.MS_TO_TICKS
import app.pictureshow.core.cast.castIsCasting
import app.pictureshow.core.cast.castPlayItem
import app.pictureshow.core.cast.castStatusLine
import app.pictureshow.core.chooseTrickplay
import app.pictureshow.core.creditsStartMs
import app.pictureshow.core.displayRuntimeMillis
import app.pictureshow.core.nextEpisodeCardSeconds
import app.pictureshow.core.nextEpisodeWillAutoAdvance
import app.pictureshow.core.playback.ConversionNotice
import app.pictureshow.core.playback.MediaStreamType
import app.pictureshow.core.playback.PictureInPictureState
import app.pictureshow.core.playback.PictureOrientation
import app.pictureshow.core.playback.SleepTimer
import app.pictureshow.core.playback.frameDisplayAspect
import app.pictureshow.core.playback.pictureInPictureAllowed
import app.pictureshow.core.playback.pictureOrientation
import app.pictureshow.core.playback.sleepTimerLabel
import app.pictureshow.core.playback.touchPlayerBack
import app.pictureshow.core.tr
import app.pictureshow.core.trickplayTile
import app.pictureshow.ui.DarkLook
import app.pictureshow.ui.PlayerLook
import app.pictureshow.ui.TouchLook
import app.pictureshow.ui.look.OutlinedButton
import app.pictureshow.ui.look.Slider
import app.pictureshow.ui.titleStyle
import coil3.compose.AsyncImage
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

/** The player's two sheets, named as on TV, and the pages Options opens. */
internal enum class TouchPlayerSheet {
    Tracks,
    Options,
    Speed,
    Quality,
    Sleep,
    Boost,
    Chapters,
    Info;

    val title: String
        get() = when (this) {
            Tracks -> tr("Audio & subtitles")
            Options -> tr("Options")
            Speed -> tr("Playback speed")
            Quality -> tr("Quality")
            Sleep -> tr("Sleep timer")
            Boost -> tr("Dialogue boost")
            Chapters -> tr("Chapters")
            Info -> tr("Playback info")
        }

    val parent: TouchPlayerSheet? get() = Options.takeUnless { this == Tracks || this == Options }
}

/** A phone is held at arm's length and a tablet stands further away, so its controls, words and preview are bigger. */
internal class TouchPlayerSizes(tablet: Boolean) {
    val edge = if (tablet) 32.dp else TOUCH_PLAYER_EDGE
    val button = if (tablet) 64.dp else 48.dp
    val icon = if (tablet) 32.dp else 24.dp
    val play = if (tablet) 96.dp else 64.dp
    val playIcon = if (tablet) 52.dp else 32.dp
    val skip = if (tablet) 72.dp else 48.dp
    val gap = if (tablet) 40.dp else 24.dp
    val preview = if (tablet) 216.dp else 135.dp
    val panel = if (tablet) 480.dp else 260.dp
}

// Not shown: core tells the devices apart by it.
internal const val TOUCH_PHONE_DEVICE = "this phone"

// Not shown: core tells the devices apart by it.
internal const val TOUCH_TABLET_DEVICE = "this tablet"

/** Which device this is, as [CONVERSION_NOTICE_DEVICE] is for a TV; [forDevice] has the sentence for it. */
internal fun touchDeviceNoun(smallestWidthDp: Int): String = if (smallestWidthDp >= 600) TOUCH_TABLET_DEVICE else TOUCH_PHONE_DEVICE

/**
 * A phone's player opens landscape and offers the toggle. A large screen follows the device and offers neither: asked to
 * lock, it can hold the player in a band across the display instead of rotating (TOUCH-10).
 */
internal fun touchPlayerLocksOrientation(smallestWidthDp: Int): Boolean = smallestWidthDp < 600

/** Same wording as web's touch line (PLAY-27): the note is the path to Playback info. */
internal val TOUCH_CONVERSION_NOTICE_ACTION get() = tr("Tap this note for details and fixes.")

internal class TouchControlsState {
    var visible by mutableStateOf(true)
    var sheet by mutableStateOf<TouchPlayerSheet?>(null)
    var scrubMs by mutableStateOf<Long?>(null)

    /** Where a drag was let go. Its preview goes with the finger, while a Back or Forward tap keeps one up for a moment. */
    var letGoMs by mutableStateOf<Long?>(null)
    var interaction by mutableLongStateOf(0)

    fun interact() {
        interaction++
    }
}

/** One width for the action column, so a card arriving or leaving never moves Cancel or Skip. */
private val TOUCH_ACTIONS_WIDTH = 360.dp

/** The notice, the action column and the panel's content all keep this far from the safe edge. */
private val TOUCH_PLAYER_EDGE = 16.dp

/** The narrowest notice worth keeping beside the action column; a window with less room stacks them. */
private val TOUCH_NOTICE_MIN_BESIDE = 280.dp

/** Below this five controls across the middle need closer spacing: 48 dp targets and a 64 dp Play. */
private val TOUCH_PLAYER_TIGHT = 400.dp

/** The largest font scale whose small line still fits between the title line and the scrubber. */
private const val TOUCH_ENDS_AT_FONT = 1.15f
private val TOUCH_BAR_TEXT_INSET = 8.dp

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
    // PLAY-63: this viewing's zoom to a wide picture inside a tall frame.
    val pictureZoom = remember(host.item.id) { PictureZoomState() }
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
    val playLabel = tr("Play")
    val pauseLabel = tr("Pause")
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
    var trackBounds by remember { mutableStateOf<Rect?>(null) }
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
    val qualityFixed = tr("Quality is fixed for this download.")
    val downloadLabel = if (touchDeviceNoun(LocalConfiguration.current.smallestScreenWidthDp) == TOUCH_TABLET_DEVICE) {
        tr("Playing the download on this tablet")
    } else {
        tr("Playing the download on this phone")
    }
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
            "back10" -> host.seek(-host.skipBackMs)
            "forward10" -> host.seek(host.skipForwardMs)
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
            ui.scrubMs = null
            ui.visible = false
        } else if (!host.exitRequested && (floated || !asleep)) {
            // A player that opens after the timer ran out between two episodes stays dark.
            wake()
        }
    }
    // PLAY-02: with nothing to watch the title's own picture stands here, and no controls.
    var pictureSeen by remember(host) { mutableStateOf(false) }
    val stuck = host.state.reconnecting || host.state.bufferingSlow
    val coming = host.state.preparing || stuck
    LaunchedEffect(host.player != null && !coming && host.error == null) {
        if (host.player != null && !coming && host.error == null) pictureSeen = true
    }
    val waiting = rememberUntilLeft(!host.switching && (host.error != null || coming && (stuck || !pictureSeen)), host.exitRequested)
    val longWait = key(host.attempt) { rememberAfterDelay(waiting && host.error == null, PLAYER_LONG_WAIT_MS) }
    val whyDue = key(host.attempt) { rememberAfterDelay(waiting && host.error == null, PLAYER_USUAL_WAIT_MS) }
    val controlsVisible = ui.visible &&
        !waiting &&
        ui.sheet == null &&
        host.error == null &&
        !host.switching &&
        !pip.active &&
        !asleep
    val actionsVisible = ui.sheet == null && host.error == null && !host.switching && !asleep
    val latestControlsVisible by rememberUpdatedState(controlsVisible)
    // TOUCH-11 (phone review P-4): an open sheet or menu takes Back first; otherwise Back leaves, controls up or not.
    BackHandler {
        if (asleep) {
            wake()
        } else if (host.switching) {
            host.finish(reason = "back-during-next")
        } else {
            when (touchPlayerBack(ui.sheet != null, menuOpen = false)) {
                "close-sheet" -> ui.sheet = null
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
        accessible || paused || ui.sheet != null || ui.scrubMs != null,
        ui.interaction,
        host.localPreferences.tuning.controlsTimeoutMs(CONTROLS_TIMEOUT_MS)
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
            ui.scrubMs = null
        }
    }
    BoxWithConstraints(
        Modifier.fillMaxSize().background(PlayerLook.shade).testTag("touch:player").onGloballyPositioned {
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
        if (controlsVisible) Box(Modifier.fillMaxSize().background(PlayerLook.shade.copy(alpha = .35f)))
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
        val sizes = remember(locksOrientation) { TouchPlayerSizes(tablet = !locksOrientation) }
        val scrubbing = ui.scrubMs != null
        // While a finger holds the bar only the bar and its preview matter.
        val aside by animateFloatAsState(if (scrubbing) 0f else 1f, label = "touch:aside")
        val stepsAside = Modifier.graphicsLayer { alpha = aside }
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
                            host.seek(if (forward) host.skipForwardMs else -host.skipBackMs)
                        }
                    }
                )
            }.semantics {
                contentDescription = tr("Video player")
                onClick(label = if (latestControlsVisible) tr("Hide controls") else tr("Show controls")) {
                    ui.visible = !ui.visible
                    ui.interact()
                    true
                }
                // PLAY-03's reader actions: a screen reader reaches a seek without first showing the controls.
                customActions = if (!host.isLive || (host.liveCanTimeShift && !host.liveBufferExpired)) {
                    buildList {
                        add(
                            CustomAccessibilityAction(skipLabel(forward = false, host.skipBackMs)) {
                                host.seek(-host.skipBackMs)
                                true
                            }
                        )
                        if (liveForwardSeekAllowed(host.isLive, host.liveWindow, host.position, host.liveBufferExpired)) {
                            add(
                                CustomAccessibilityAction(skipLabel(forward = true, host.skipForwardMs)) {
                                    host.seek(host.skipForwardMs)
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
        val lineStyle = MaterialTheme.typography.bodyLarge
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
        val preview = ui.scrubMs ?: host.seekPreview?.takeUnless { it == ui.letGoMs }
        val tile = preview?.let { target -> info?.let { trickplayTile(it, target) } }
        val chapterName = preview?.let { seekChapterName(host.metadata.chapters, it) }
        val pictured = tile != null && host.tiles != null && sourceId != null
        val track = trackBounds?.translate(-playerLeft.toFloat(), -playerTop.toFloat())
        val panelTop = controlsTop?.minus(playerTop)
        // Without a picture the clock beside the bar already says the time, so only a chapter's name is worth showing.
        if (controlsVisible && preview != null && track != null && panelTop != null && (pictured || chapterName != null)) {
            val gap = with(density) { 8.dp.roundToPx() }
            val edge = with(density) { sizes.edge.roundToPx() }
            val safeLeft = WindowInsets.safeDrawing.getLeft(density, layoutDirection) + edge
            val safeRight = constraints.maxWidth - WindowInsets.safeDrawing.getRight(density, layoutDirection) - edge
            val transport = transportBounds?.translate(-playerLeft.toFloat(), -playerTop.toFloat())
            // A drag has the title and buttons out of the way, so the preview stands on the bar. After a Back or Forward tap
            // they stay for the next one, and it keeps clear of them: beside them when that fits, else under them.
            val beside = transport != null &&
                minOf(transport.left - safeLeft, safeRight - transport.right) >= with(density) { (sizes.preview * 16 / 9 + 24.dp).toPx() }
            val floor = if (scrubbing) track.top.toInt() else panelTop - gap
            val ceiling = when {
                scrubbing || beside || transport == null -> WindowInsets.safeDrawing.getTop(density) + gap
                else -> transport.bottom.toInt() + gap
            }
            val words = with(density) {
                MaterialTheme.typography.titleSmall.lineHeight.toPx() +
                    (if (chapterName == null) 0f else MaterialTheme.typography.bodySmall.lineHeight.toPx())
            }
            val imageHeight = with(density) { ((floor - ceiling) - words).toDp() - 14.dp }.coerceIn(0.dp, sizes.preview)
            val pictureFits = pictured && imageHeight >= 48.dp
            if (pictureFits || chapterName != null) {
                val across = (preview.toFloat() / host.duration.coerceAtLeast(1)).coerceIn(0f, 1f)
                val fromLeft = if (layoutDirection == LayoutDirection.Rtl) 1f - across else across
                val thumb = track.left + track.width * fromLeft
                Layout(content = {
                    Surface(
                        Modifier.testTag("touch:thumbnail"),
                        color = MaterialTheme.colorScheme.surface,
                        shape = RoundedCornerShape(TouchLook.pictureRadius)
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
                        } else {
                            Column(
                                Modifier.padding(horizontal = 12.dp, vertical = 4.dp).widthIn(max = 280.dp),
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) { SeekPreviewLabel(preview, chapterName) }
                        }
                    }
                    // Over the panel's shade, which would otherwise darken the time and the chapter's name.
                }, modifier = Modifier.fillMaxSize().zIndex(1f)) { measurables, room ->
                    val box = measurables.single().measure(Constraints(maxWidth = (safeRight - safeLeft).coerceAtLeast(0)))
                    val last = (safeRight - box.width).coerceAtLeast(safeLeft)
                    val over = (thumb - box.width / 2f).roundToInt().coerceIn(safeLeft, last)
                    val covers = transport != null && over < transport.right + gap && over + box.width > transport.left - gap
                    val x = if (!scrubbing && beside && transport != null && covers) {
                        if (thumb < transport.center.x) (transport.left - gap).toInt() - box.width else (transport.right + gap).toInt()
                    } else {
                        over
                    }
                    layout(room.maxWidth, room.maxHeight) { box.place(x.coerceIn(safeLeft, last), floor - box.height) }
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
            // A playlist's or collection's next title counts too, whatever this one is (BROWSE-06).
            val follows = host.item.type == "Episode" || LocalPlayingList.current != null
            val next = host.nextEpisode.takeUnless { host.isLive || !follows || host.sync?.participating == true }
            val transportGap = if (next != null && maxWidth < TOUCH_PLAYER_TIGHT) 12.dp else sizes.gap
            val transportSides = if (next == null) 2 else 4
            val transportWidth = sizes.play + (sizes.skip + transportGap) * transportSides
            val playHeight = with(density) { sizes.play.roundToPx() }
            val safeTop = WindowInsets.safeDrawing.getTop(density)
            val safeArea = Rect(
                WindowInsets.safeDrawing.getLeft(density, layoutDirection).toFloat(),
                safeTop.toFloat(),
                (constraints.maxWidth - WindowInsets.safeDrawing.getRight(density, layoutDirection)).toFloat(),
                (constraints.maxHeight - WindowInsets.safeDrawing.getBottom(density)).toFloat()
            )
            fun place(keptForCaptions: Int) = touchTransportPlacement(
                constraints.maxWidth,
                constraints.maxHeight,
                controlsHeight + keptForCaptions,
                Rect(frame.left.toFloat(), frame.top.toFloat(), frame.right.toFloat(), frame.bottom.toFloat()),
                listOfNotNull(noticeBounds, actionsBounds?.takeIf { actionsHeight > 0 }, chipBounds?.takeIf { chipExpected }).map {
                    it.translate(-playerLeft.toFloat(), -playerTop.toFloat())
                },
                with(density) { transportWidth.roundToPx() },
                playHeight,
                safeArea = safeArea,
                clearance = with(density) { 16.dp.toPx() }
            )
            val middle = place(0)
            val captioned = (host.state.subtitleIndex ?: -1) >= 0 && !subtitlesBurnedIn(host.state.decision, host.state.subtitleIndex)
            val captions = if (!captioned) {
                0
            } else {
                remember(host.localPreferences.appearance, frame.height()) {
                    host.localPreferences.appearance.twoLines(context, frame.height())
                } + with(density) { 16.dp.roundToPx() }
            }
            val kept = captionRoom(middle.y + playHeight, constraints.maxHeight - controlsHeight, captions, playHeight, safeTop)
            val transportOffset = if (kept == 0) middle else place(kept)
            Row(
                Modifier.align(Alignment.TopCenter).offset { transportOffset }.then(stepsAside)
                    .testTag("touch:transport").onGloballyPositioned { transportBounds = it.boundsInRoot() },
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(transportGap)
            ) {
                // Next stands to the right of the three; an equal space on the left keeps Play in the middle.
                if (next != null) Box(Modifier.size(sizes.skip))
                val canSeek = !host.isLive || (host.liveCanTimeShift && !host.liveBufferExpired)
                PlayerIconButton(
                    "back10",
                    skipLabel(forward = false, host.skipBackMs),
                    Modifier.testTag("touch:back10"),
                    enabled = canSeek,
                    liveSeek = host.isLive,
                    videoSeekBacking = true,
                    size = sizes.skip,
                    seconds = (host.skipBackMs / 1_000).toInt()
                ) {
                    host.seek(-host.skipBackMs)
                }
                FilledIconButton(
                    onClick = {
                        val pending = host.deferredNext
                        if (pending != null) host.finish(pending) else host.player?.performTouchPrimaryAction(host.sync)
                        ui.interact()
                    },
                    enabled = primaryAction != null && (!host.isLive || host.liveCanTimeShift),
                    colors = touchPlayerToggleColors(host.isLive),
                    modifier = Modifier.size(sizes.play)
                        .testTag("touch:toggle").semantics {
                            contentDescription = if (primaryAction == "pause") pauseLabel else playLabel
                            stateDescription = primaryState
                        }
                ) {
                    Icon(playerActionIcon(if (primaryAction == "pause") "pause" else "play"), null, Modifier.size(sizes.playIcon))
                }
                PlayerIconButton(
                    "forward10",
                    skipLabel(forward = true, host.skipForwardMs),
                    Modifier.testTag("touch:forward10"),
                    enabled = canSeek && liveForwardSeekAllowed(host.isLive, host.liveWindow, host.position, host.liveBufferExpired),
                    liveSeek = host.isLive,
                    videoSeekBacking = true,
                    size = sizes.skip,
                    seconds = (host.skipForwardMs / 1_000).toInt()
                ) {
                    host.seek(host.skipForwardMs)
                }
                if (next != null) {
                    PlayerIconButton(
                        "next",
                        nextTitleWord(next),
                        Modifier.testTag("touch:next"),
                        enabled = !host.exitRequested,
                        videoSeekBacking = true,
                        size = sizes.skip,
                        iconSize = sizes.icon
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
                    .heightIn(max = if (landscape) sizes.panel else 430.dp)
                    .verticalScroll(rememberScrollState()).padding(horizontal = sizes.edge, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                // PLAY-34: on top of the panel, which stands on the screen's foot, so it moves nothing when it comes or goes.
                sleepTimer.caption(sleepNow, movie = host.item.type != "Episode")?.let {
                    Text(
                        it,
                        color = DarkLook.second,
                        style = if (locksOrientation) MaterialTheme.typography.bodySmall else MaterialTheme.typography.bodyLarge,
                        modifier = stepsAside.testTag("touch:sleep-caption")
                    )
                }
                // Read so the time moves on while paused, when nothing else redraws it.
                rememberMinute().value
                val endsAt = if (host.isLive) null else host.endsAtEpochMs(speed.speed)?.let { endsAtLabel(it) }
                // At the end of the title's line; larger type would leave the title no room, so it takes a row of its own.
                val endsAtFits = density.fontScale <= TOUCH_ENDS_AT_FONT
                val endsAtLine: @Composable (Modifier) -> Unit = { modifier ->
                    endsAt?.let {
                        Text(
                            it,
                            color = DarkLook.second,
                            style = if (locksOrientation) MaterialTheme.typography.bodySmall else MaterialTheme.typography.bodyLarge,
                            maxLines = 1,
                            modifier = modifier.testTag("touch:ends-at")
                        )
                    }
                }
                Row(Modifier.fillMaxWidth().then(stepsAside), verticalAlignment = Alignment.CenterVertically) {
                    // P-4: a visible way out, first in the row, leaving through Stop's cleanup and report.
                    IconButton(
                        onClick = { host.finish(reason = "close-button") },
                        colors = IconButtonDefaults.iconButtonColors(contentColor = DarkLook.text),
                        modifier = Modifier.offset(x = (sizes.icon - sizes.button) / 2).size(sizes.button).testTag("touch:close")
                    ) {
                        Icon(touchActionIcon("back"), tr("Close player"), Modifier.size(sizes.icon))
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
                            color = DarkLook.text,
                            style = if (locksOrientation) MaterialTheme.typography.titleMedium else MaterialTheme.typography.headlineSmall,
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
                                color = DarkLook.second,
                                style = if (locksOrientation) MaterialTheme.typography.bodyMedium else MaterialTheme.typography.titleMedium,
                                maxLines = 1,
                                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                                modifier = Modifier.testTag("touch:subtitle")
                            )
                        }
                    }
                    if (endsAtFits) endsAtLine(Modifier.padding(start = 12.dp))
                    if (entry != null) {
                        TouchPlayOnMark(castStatus, filled = castUi?.let(::castIsCasting) == true, enabled = !atEnd, sizes = sizes) {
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
                }
                if (offlineQuality) {
                    Text(
                        downloadLabel,
                        color = DarkLook.text,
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
                        color = DarkLook.second,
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
                    if (!endsAtFits) endsAtLine(stepsAside.align(Alignment.End))
                    Box {
                        TouchPlayerScrubber(
                            host.position,
                            host.duration,
                            ui.scrubMs,
                            ended = host.ended,
                            spokenMs = spoken,
                            clockStyle = with(MaterialTheme.typography) { if (locksOrientation) labelMedium else titleMedium },
                            onTrack = { trackBounds = it },
                            onPreview = {
                                ui.scrubMs = it
                                ui.interact()
                            },
                            onSeek = {
                                ui.letGoMs = ui.scrubMs
                                ui.scrubMs?.let(host::seekTo)
                                ui.scrubMs = null
                            }
                        )
                    }
                }
                TouchPlayerBar(sizes, stepsAside, onOpen = {
                    ui.sheet = it
                    ui.interact()
                }) {
                    if (locksOrientation) {
                        PlayerIconButton(
                            // A turning phone held the way the screen will go, not the zoom's corner arrows: the zoom
                            // ("Whole frame") is its own control.
                            if (landscape) "rotate-portrait" else "rotate-landscape",
                            if (landscape) tr("Rotate to portrait") else tr("Rotate to landscape"),
                            Modifier.testTag("touch:orientation")
                        ) {
                            orientationChoice = if (landscape) PictureOrientation.Portrait else PictureOrientation.Landscape
                            ui.interact()
                        }
                    }
                }
                host.state.reportError?.let { Text(progressNotSaved(it), color = DarkLook.text) }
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
                val nextCard = host.nextCard()
                val quiet = host.deferredNext == null && !host.ended && nextCard == NextCard.Quiet
                val eligible = host.deferredNext != null || nextCard != NextCard.None
                val cardVisible = actionsVisible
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
                                choosing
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
                                    // Also where only the end of the file moves on: whoever is taken along sees it coming.
                                    sleepTimer.allowsAutomaticNext(host.item.id) &&
                                        nextEpisodeWillAutoAdvance(
                                            host.localPreferences.tuning.nextEpisodeCountdownSeconds,
                                            host.sync?.participating == true,
                                            accessible,
                                            foreground,
                                            pauseIntent,
                                            host.deferredNext != null
                                        ),
                                    host.ended,
                                    suspended
                                )
                                TouchNextEpisodeCard(
                                    listOfNotNull(
                                        nextShowName(next),
                                        app.pictureshow.core.episodeCode(next),
                                        app.pictureshow.core.episodeTitle(next)
                                    )
                                        .joinToString(" · "),
                                    shown ?: 0,
                                    shown != null && !quiet,
                                    play,
                                    cancel,
                                    announcement = catalogAnnouncement(next),
                                    skipLabel = skip?.let { skipSegmentLabel(it.type) },
                                    onSkip = { skip?.let { host.seekTo(it.endMs) } },
                                    picture = app.pictureshow.core.imageUrl(account.server, next, 480, wide = true),
                                    isTitle = nextIsTitle(next),
                                    quiet = quiet
                                )
                            },
                            quiet = quiet,
                            onPutAway = { host.nextPutAway = true }
                        )
                    }
                }
            }
        }
        if (waiting) {
            TouchPlayerWait(
                host,
                account,
                pictureSeen,
                longWait,
                why = if (whyDue && !pictureSeen) openingConversion(host) else null,
                onQuality = { ui.sheet = TouchPlayerSheet.Quality }.takeUnless { offlineQuality }
            )
        }
        // PLAY-02: a wait in the middle of a film says why once it is longer than a moment.
        val midWait = rememberAfterDelay(host.state.preparing && !waiting && !host.exitRequested, PLAYER_PREPARING_INDICATOR_DELAY_MS)
        val message = when {
            host.switching -> startingNextWords(host.nextEpisode)
            host.findingNext && !host.exitRequested -> tr("Finding next episode…")
            host.state.preparing && !waiting && (host.loweringQuality || midWait) -> host.preparingMessage
            else -> null
        }
        if (message != null) {
            Surface(Modifier.align(Alignment.Center).padding(24.dp).widthIn(max = 480.dp), color = MaterialTheme.colorScheme.surface) {
                Column(Modifier.padding(16.dp)) {
                    Text(message)
                }
            }
        }
    }
    ui.sheet?.let { sheet ->
        val offered = !host.isLive
        val watchable = when {
            host.isLive -> tr("Watch together is unavailable for live streams.")
            offlineQuality -> tr("Watch together isn't available for downloads. Stream it from your server to watch together.")
            else -> null
        }
        val device = touchDeviceNoun(LocalConfiguration.current.smallestScreenWidthDp)
        val options = TouchPlayerOptions(
            speed = app.pictureshow.core.playback.PlaybackSpeeds.label(speed.speed),
            quality = host.qualityLabel,
            qualityFixed = qualityFixed.takeIf { offlineQuality },
            qualityReady = !host.state.preparing && host.state.decision != null,
            // The TV's rule (PLAY-34, PLAY-35): neither on live TV, and no timer over a group's shared timeline.
            sleep = if (offered && sleep != null && host.sync?.participating != true) {
                sleepTimeLeft(sleepTimer, sleepNow) ?: sleepTimerLabel(sleepTimer.choice, movie = host.item.type != "Episode")
            } else {
                null
            },
            boost = if (offered) dialogueBoostValue(host.localPreferences.tuning.dialogueBoost, speed.encodedAudio) else null,
            boostReady = !speed.encodedAudio,
            zoomed = pictureZoom.zoomed.takeIf { pictureZoom.offered && videoContent == null },
            onZoom = pictureZoom::toggle,
            onPictureInPicture = if (pipAvailable) ({ pip.enterNow() }) else null,
            converting = conversionReason(host, device),
            watchTogetherUnavailable = watchable,
            onWatchTogether = { host.sync?.show() }
        )
        TouchPlayerSheetContent(sheet, host, trackMenus, account, options, onOpen = { ui.sheet = it }, onDismiss = {
            ui.sheet = null
            ui.interact()
        }, onSeek = host::seekTo)
    }
    // The picture-in-picture window just stops on its last picture; there is no touch to wake it with.
    if (asleep && !pip.active) TouchAsleepCover(wake)
}

/** PLAY-02 on touch: [PlayerWait] with a way out in the corner from the first moment. */
@Composable
private fun TouchPlayerWait(
    host: PlaybackHostState,
    account: Account,
    pictureSeen: Boolean,
    longWait: Boolean,
    why: OpeningConversion?,
    onQuality: (() -> Unit)?
) {
    val error = host.error
    val offers = error != null || longWait || host.state.reconnecting || host.state.bufferingSlow || host.reachWait != null
    val leave = { host.finish(reason = if (error != null) "error-back" else "close-button") }
    PlayerWait(
        host.item,
        account,
        overPicture = pictureSeen && error == null,
        moving = error == null,
        words = listOfNotNull(
            playerWaitWords(host, longWait, converting = why != null),
            if (error != null) playbackReportError(host.state)?.let { progressNotSaved(it) } else null
        ).joinToString("\n").ifEmpty { null },
        spoken = host.preparingMessage,
        nameStyle = titleStyle(),
        wordStyle = MaterialTheme.typography.bodyLarge,
        modifier = Modifier.pointerInput(Unit) { detectTapGestures { } },
        why = why,
        leave = {
            IconButton(
                onClick = leave,
                colors = IconButtonDefaults.iconButtonColors(contentColor = DarkLook.text),
                modifier = Modifier.windowInsetsPadding(WindowInsets.safeDrawing).padding(4.dp).testTag("touch:wait-close")
            ) { Icon(touchActionIcon("back"), tr("Close player"), Modifier.size(24.dp)) }
        },
        buttons = if (offers) {
            {
                if (host.retries || host.startsOver) {
                    Button(onClick = host::tryAgain, modifier = Modifier.testTag("player:try-again")) {
                        Icon(tvIcon("restart"), contentDescription = null, modifier = Modifier.size(20.dp))
                        Text(tr("Try again"), Modifier.padding(start = 8.dp))
                    }
                }
                // What cures a stall most often. A failure asks for the original again, and a download has one file.
                if (onQuality != null && host.startsOver && pictureSeen) {
                    OutlinedButton(onClick = onQuality, modifier = Modifier.testTag("player:wait-quality")) { Text(tr("Quality")) }
                }
                OutlinedButton(onClick = leave, modifier = Modifier.testTag("player:go-back")) { Text(tr("Go back")) }
            }
        } else {
            null
        }
    )
}

/** PLAY-34: the timer has fired. Dark enough to sleep by, and the first touch anywhere only brings the controls back. */
@Composable
private fun TouchAsleepCover(onWake: () -> Unit) {
    val wake by rememberUpdatedState(onWake)
    Box(
        Modifier.fillMaxSize().background(PlayerLook.shade.copy(alpha = ASLEEP_DIM)).testTag("touch:asleep")
            .pointerInput(Unit) {
                detectTapGestures(
                    onPress = {
                        tryAwaitRelease()
                        wake()
                    }
                )
            }.semantics {
                contentDescription = tr("Paused by the sleep timer")
                liveRegion = LiveRegionMode.Polite
                role = Role.Button
                onClick(label = tr("Show controls")) {
                    wake()
                    true
                }
            }
    )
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
 * Play on, at the end of the title line, where a phone's screens keep it. [status] is what a sender is doing elsewhere, the
 * line the browsing bar shows and the player hides, and a reader hears it. Only [filled] draws: the line also speaks for a
 * device that is starting, reconnecting or lost, and a filled mark there would claim the opposite of the truth. Dimmed at the
 * end of a title, which has nothing left to send: its next-episode card is the way on.
 */
@Composable
internal fun TouchPlayOnMark(status: String?, filled: Boolean, enabled: Boolean, sizes: TouchPlayerSizes, onClick: () -> Unit) {
    IconButton(
        onClick,
        Modifier.offset(x = (sizes.button - sizes.icon) / 2).size(sizes.button).testTag("touch:play-on").semantics {
            // For translators: the button that sends the video to another screen, as in "Play on the TV".
            contentDescription = tr("Play on")
            status?.let { stateDescription = it }
        },
        enabled = enabled
    ) {
        Icon(touchActionIcon(if (filled) "casting" else "cast"), contentDescription = null, modifier = Modifier.size(sizes.icon))
    }
}

/**
 * The line under the bar: the two sheets by name, and at the far end what turns the picture. Where a narrow window or large
 * type has no room for both names they are the same two buttons without them.
 */
@Composable
private fun TouchPlayerBar(sizes: TouchPlayerSizes, modifier: Modifier, onOpen: (TouchPlayerSheet) -> Unit, end: @Composable () -> Unit) {
    val style = if (sizes.button > 48.dp) MaterialTheme.typography.titleMedium else MaterialTheme.typography.titleSmall
    val measurer = rememberTextMeasurer()
    val inset = (sizes.button - sizes.icon) / 2
    val sheets = listOf("cc" to TouchPlayerSheet.Tracks, "options" to TouchPlayerSheet.Options)
    BoxWithConstraints(modifier.fillMaxWidth()) {
        val names = with(LocalDensity.current) { sheets.sumOf { measurer.measure(it.second.title, style, maxLines = 1).size.width }.toDp() }
        val named = names + (sizes.icon + inset * 2 + 8.dp) * 2 + 4.dp + sizes.button <= maxWidth
        Row(Modifier.fillMaxWidth().testTag("touch:secondary"), verticalAlignment = Alignment.CenterVertically) {
            sheets.forEachIndexed { index, (icon, sheet) ->
                TextButton(
                    onClick = { onOpen(sheet) },
                    modifier = Modifier.offset(x = -inset).heightIn(min = sizes.button).widthIn(min = sizes.button)
                        .testTag("touch:open:$sheet").semantics { contentDescription = sheet.title },
                    contentPadding = PaddingValues(horizontal = inset),
                    colors = ButtonDefaults.textButtonColors(contentColor = DarkLook.text)
                ) {
                    Icon(playerActionIcon(icon), null, Modifier.size(sizes.icon))
                    if (named) {
                        Text(sheet.title, Modifier.padding(start = 8.dp).clearAndSetSemantics {}, style = style, maxLines = 1)
                    }
                }
                if (index == 0 && named) Spacer(Modifier.width(4.dp))
            }
            Spacer(Modifier.weight(1f))
            Box(Modifier.offset(x = inset)) { end() }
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
    clockStyle: TextStyle = MaterialTheme.typography.labelMedium,
    /** Where the bar's thumb can travel, in the root: the preview follows it. */
    onTrack: (Rect) -> Unit = {},
    onPreview: (Long) -> Unit,
    onSeek: () -> Unit
) {
    val limit = duration.coerceAtLeast(1)
    val shown = preview ?: if (ended) completedPlaybackPosition(position, duration) else playbackEndPosition(position, duration)
    // The clock moves every second; the reader hears it on arrival, pause and seek, as PLAY-06 asks, never per tick.
    val spoken = spokenPlaybackPosition(if (ended) completedPlaybackPosition(position, duration) else preview ?: spokenMs, duration)
    val elapsed = playerTime(shown)
    val total = displayRuntimeMillis(duration)?.let(::playerTime)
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
            color = DarkLook.text,
            style = clockStyle,
            modifier = Modifier.testTag("touch:seek-time").clearAndSetSemantics {}
        )
    }
    val totalClock: @Composable () -> Unit = {
        total?.let {
            Text(it, color = DarkLook.text, style = clockStyle, modifier = Modifier.testTag("touch:total-time").clearAndSetSemantics {})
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
            modifier = modifier.heightIn(min = 48.dp).onGloballyPositioned {
                onTrack(it.boundsInRoot())
            }.testTag("touch:scrubber").semantics {
                contentDescription = tr("Playback position")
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
    picture: String? = null,
    /** The next one is a title of its own, not an episode. */
    isTitle: Boolean = false,
    /** There with the credits: it can be sent away, and comes back with the countdown. */
    quiet: Boolean = false
) {
    val heading = if (isTitle) tr("Next title") else tr("Next episode")
    Surface(Modifier.fillMaxWidth().testTag("next:card"), color = MaterialTheme.colorScheme.surface, shape = MaterialTheme.shapes.medium) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            if (counting) {
                Text("$heading · " + tr("{n} s left", "n" to seconds), style = MaterialTheme.typography.labelLarge)
            } else {
                // Nothing is counting; with a reader nothing advances by itself, so the card announces that it arrived.
                Text(
                    heading,
                    style = MaterialTheme.typography.labelLarge,
                    modifier = Modifier.clearAndSetSemantics {
                        heading()
                        liveRegion = LiveRegionMode.Polite
                        contentDescription = "$heading, $announcement"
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
                    Modifier.testTag("next:play").semantics {
                        val play = if (isTitle) tr("Play now, next title") else tr("Play now, next episode")
                        contentDescription = "$play, $announcement"
                    }
                ) { Text(tr("Play now")) }
                TextButton(
                    onClick = onCancel,
                    Modifier.testTag("next:cancel").semantics {
                        if (!quiet) contentDescription = if (isTitle) tr("Cancel next title") else tr("Cancel next episode")
                    }
                ) { Text(if (quiet) tr("Not now") else tr("Cancel")) }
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
            onClick(label = tr("Open Playback info")) {
                onDetails()
                true
            }
        },
        color = DarkLook.panel,
        contentColor = DarkLook.text,
        shape = MaterialTheme.shapes.medium
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(notice.title, style = MaterialTheme.typography.titleMedium)
            Text(touchConversionNoticeLine(notice), style = MaterialTheme.typography.bodyLarge)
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
