/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package app.pictureshow

import android.content.Context
import android.view.accessibility.CaptioningManager
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.ScrollAxisRange
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.horizontalScrollAxisRange
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.scrollBy
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.semantics.verticalScrollAxisRange
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.Player
import androidx.media3.common.text.CueGroup
import androidx.media3.ui.SubtitleView
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import app.pictureshow.core.Account
import app.pictureshow.core.ClientResult
import app.pictureshow.core.MediaItem
import app.pictureshow.core.NextCard
import app.pictureshow.core.SegmentMode
import app.pictureshow.core.SegmentType
import app.pictureshow.core.activeSegment
import app.pictureshow.core.chooseTrickplay
import app.pictureshow.core.creditsStartMs
import app.pictureshow.core.displayRuntimeMillis
import app.pictureshow.core.episodeCode
import app.pictureshow.core.nextEpisodeWillAutoAdvance
import app.pictureshow.core.playback.ArrowKeys
import app.pictureshow.core.playback.BACK_EXIT_HINT_MS
import app.pictureshow.core.playback.BackPressGate
import app.pictureshow.core.playback.BackPressPath
import app.pictureshow.core.playback.MediaStreamType
import app.pictureshow.core.playback.SleepTimer
import app.pictureshow.core.playback.TvPlayerBackAction
import app.pictureshow.core.playback.tvPlayerBackAction
import app.pictureshow.core.tr
import app.pictureshow.core.trIn
import app.pictureshow.core.trickplayTile
import app.pictureshow.tv.Button
import app.pictureshow.ui.DarkLook
import app.pictureshow.ui.PlayerLook
import app.pictureshow.ui.TvType
import app.pictureshow.ui.look.PanelShape
import kotlinx.coroutines.delay
import kotlinx.serialization.json.Json
import org.koin.compose.koinInject

/** Shared horizontal safe edge for TV player chrome and transient actions. */
internal val TV_PLAYER_SIDE_INSET = 48.dp

/** A restored route is a recovery destination, not a request to replay its original start offset. */
@Composable
internal fun PlayerRestoration(item: MediaItem, onRestore: (MediaItem) -> Unit, content: @Composable ((MediaItem) -> Unit) -> Unit) {
    // The original item already lives in the navigation argument. Save another only after auto-next.
    var recoveryItem by rememberSaveable { mutableStateOf<String?>(null) }
    var opened by rememberSaveable { mutableStateOf(false) }
    val restoring = remember { opened }
    if (restoring) {
        LaunchedEffect(Unit) { onRestore(recoveryItem?.let { Json.decodeFromString<MediaItem>(it) } ?: item) }
    } else {
        LaunchedEffect(Unit) { opened = true }
        content { current -> recoveryItem = current.takeIf { it.id != item.id }?.let { Json.encodeToString(it) } }
    }
}

@Composable
internal fun PlayerScreen(
    account: Account,
    item: MediaItem,
    startMs: Long,
    catalog: CatalogSession,
    onCurrentItem: (MediaItem) -> Unit = {},
    onExit: () -> Unit
) {
    PlayerViewing(account, item, startMs, onCurrentItem) { current, start, onNext ->
        PlayerItemScreen(account, current, start, catalog, onNext = onNext, onExit = onExit)
    }
}

/** One item at a time; the next one starts at its own resume point. Each mode's player shows [content]. */
@Composable
internal fun PlayerViewing(
    account: Account,
    item: MediaItem,
    startMs: Long,
    onCurrentItem: (MediaItem) -> Unit,
    content: @Composable (MediaItem, Long, (MediaItem) -> Unit) -> Unit
) {
    val entryOrigin = LocalPlaybackStartOrigin.current
    var current by remember(account.key, item.id) { mutableStateOf(item) }
    var start by remember(account.key, item.id) { mutableLongStateOf(startMs) }
    val offline = LocalOfflinePlayback.current
    LaunchedEffect(current) { onCurrentItem(current) }
    // PLAY-34: one sleep timer for the whole viewing, so a timed choice keeps counting into the next episode.
    val sleep = remember(account.key, item.id) { PlayerSleepState(playerSleepCarry.take(item.id) ?: SleepTimer()) }
    key(current.id) {
        androidx.compose.runtime.CompositionLocalProvider(
            LocalPlaybackStartOrigin provides if (current.id == item.id) entryOrigin else PlaybackStartOrigin.SavedResume,
            LocalPlayerSleep provides sleep
        ) {
            content(current, start) { next ->
                if (offline != null) {
                    if (offline.next?.advance(next) == true) playerSleepCarry.leave(next.id, sleep.timer)
                } else {
                    start = app.pictureshow.core.resumeStartPositionMs(next.userData.playbackPositionTicks)
                    current = next
                }
            }
        }
    }
}

private class PlayerTrackChooserRequest(
    val type: MediaStreamType,
    val preparation: PlayerTrackMenuPreparation,
    val awaitingFirstSource: Boolean,
    initiallyOpen: Boolean,
    var selectedIndex: Int,
    /** PLAY-32: one sheet with both lists; [type] is the column that takes focus first. */
    val combined: Boolean = false,
    /** The control that opened it, which takes focus back when it closes (PLAY-05). */
    val opener: FocusRequester? = null
) {
    var opened by mutableStateOf(initiallyOpen)
}

@Composable
internal fun PlayerItemScreen(
    account: Account,
    item: MediaItem,
    startMs: Long,
    catalog: CatalogSession,
    onNext: (MediaItem) -> Unit,
    onExit: () -> Unit,
    providedOutput: Media3PlaybackOutput? = null,
    /** A test whose video never delivers a picture starts past the opening screen, as mid-film. */
    opened: Boolean = false
) {
    val resources = LocalResources.current
    val remoteTarget: RemoteTargetHost = koinInject()
    val host = rememberPlaybackHostState(account, item, startMs, onNext, onExit, providedOutput, remoteTarget)
    val view = LocalView.current
    val layoutDirection = LocalLayoutDirection.current
    val windowFocused = LocalWindowInfo.current.isWindowFocused
    val accessibleControls = rememberAssistiveServiceInUse()
    val output = host.output
    val localPreferences by host::localPreferences
    val subtitleDelayMs by host::subtitleDelayMs
    val controller by host::controller
    val state by host::state
    val player by host::player
    val speedState by output.speed.collectAsState()
    var extraPanel by remember { mutableStateOf<TvPlayerSheet?>(null) }
    var openedFromSettings by remember { mutableStateOf(false) }
    var settingsReturnFrom by remember { mutableStateOf<TvPlayerSheet?>(null) }
    // SUB-DL: the Download subtitles panel, opened from the Subtitles chooser.
    var subtitleDownloadOpen by remember { mutableStateOf(false) }
    // PLAY-11: Subtitle delay, its own sheet opened from the Subtitles sheet.
    var subtitleDelayOpen by remember { mutableStateOf(false) }

    // The same card times the sound (PLAY-64).
    var delayingAudio by remember { mutableStateOf(false) }
    var subtitleAppearanceOpen by remember { mutableStateOf(false) }
    val foreground by output.foreground.collectAsState()
    val pauseIntent by output.pauseIntent.collectAsState()
    val setupError by host::setupError
    var controls by remember { mutableStateOf(false) }
    var backExitHint by remember { mutableStateOf(false) }
    // A wait (PLAY-02) has its buttons up: they are all the remote can reach, whatever the controls beneath them do.
    var waitOffered by remember { mutableStateOf(false) }
    var controlsFeedback by remember { mutableStateOf<String?>(null) }
    var focusSpeaksControlsHidden by remember { mutableStateOf(false) }
    val heldSeek = remember { HeldSeekTracker() }
    val backGate = remember { BackPressGate() }
    var controlsHeight by remember { mutableStateOf(240.dp) }
    val density = LocalDensity.current
    var controlsTop by remember { mutableStateOf<Int?>(null) }
    var actionsTop by remember { mutableStateOf<Int?>(null) }
    var playerTop by remember { mutableIntStateOf(0) }
    val offline = LocalOfflinePlayback.current
    val preferredLanguages = remember(host.preferredSubtitleLanguage, host.preferredAudioLanguage) {
        PlayerTrackLanguages.of(host.preferredSubtitleLanguage, host.preferredAudioLanguage)
    }
    val trackMenus = rememberPlayerTrackMenus(
        state.decision?.mediaSourceId,
        state.decision?.mediaSource?.mediaStreams.orEmpty(),
        offline?.undownloaded.orEmpty(),
        preferredLanguages
    )
    var chooserRequest by remember { mutableStateOf<PlayerTrackChooserRequest?>(null) }
    val chooser = chooserRequest?.type
    var interaction by remember { mutableLongStateOf(0) }
    var position by host::position
    val duration by host::duration
    var rootFocused by remember { mutableStateOf(false) }
    var focusControls by remember { mutableStateOf(false) }
    var chapterPanelOpen by remember { mutableStateOf(false) }
    // PLAY-67: the strip under the buttons, and the button Down left for it.
    var stripOpen by remember { mutableStateOf<app.pictureshow.core.PlayerStrip?>(null) }
    var stripTop by remember { mutableStateOf<Int?>(null) }
    var stripFrom by remember { mutableStateOf<FocusRequester?>(null) }
    val chaptersOpen = chapterPanelOpen || stripOpen != null
    var seekOpen by remember { mutableStateOf(false) }
    var restoringSeekFocus by remember { mutableStateOf(false) }
    var pauseFocusPending by remember { mutableStateOf(false) }
    fun bareSurface() = pauseFocusAllowed(
        rootFocused,
        chooserRequest != null ||
            extraPanel != null ||
            subtitleDelayOpen ||
            subtitleAppearanceOpen ||
            subtitleDownloadOpen ||
            chaptersOpen ||
            seekOpen,
        heldSeek.active || host.seekPreview != null,
        restoringSeekFocus
    )
    fun revealPause(requestFocus: Boolean) {
        controls = true
        if (requestFocus && bareSurface()) pauseFocusPending = true
        interaction++
    }
    val playback = rememberPlayerPlayback(player, onPause = {
        revealPause(livePauseRequestsControlFocus(host.isLive, rootFocused) || (!host.isLive && !accessibleControls))
    }, onResume = {
        pauseFocusPending = false
        interaction++
    }, revealPause = host.sync?.participating != true)
    val paused = playback.paused || pauseIntent
    val showPlayButton = playback.showPlayButton
    val rootFocus = remember { FocusRequester() }
    val playFocus = remember { FocusRequester() }
    val errorFocus = remember { FocusRequester() }

    /** This viewing has shown its picture, so a later wait stands over the last of it. */
    var pictureSeen by remember { mutableStateOf(opened) }
    val audioFocus = remember { FocusRequester() }
    val subtitleFocus = remember { FocusRequester() }
    val chaptersFocus = remember { FocusRequester() }
    val pictureFocus = remember { FocusRequester() }
    // PLAY-63: this viewing's zoom to a wide picture inside a tall frame.
    val pictureZoom = remember { PictureZoomState() }
    val speedFocus = remember { FocusRequester() }
    val infoFocus = remember { FocusRequester() }
    val qualityFocus = remember { FocusRequester() }
    val syncFocus = remember { FocusRequester() }
    val stopFocus = remember { FocusRequester() }
    val moreFocus = remember { FocusRequester() }
    val rewindFocus = remember { FocusRequester() }
    val forwardFocus = remember { FocusRequester() }
    val nextFocus = remember { FocusRequester() }
    // PLAY-03 (TV review T-3): a viewer who brings the controls back soon after they hid returns to the action they were on.
    val lastAction = remember { PlayerLastAction<FocusRequester>() }
    val remembersAction: (FocusRequester) -> Modifier = { requester ->
        Modifier.focusRequester(requester).onFocusChanged { if (it.isFocused) lastAction.focused(requester) }
    }
    var preferLastAction by remember { mutableStateOf(false) }
    val barFocus = remember { FocusRequester() }
    var barFocused by remember { mutableStateOf(false) }
    // The control Up left for the seek bar; Down goes back to it.
    var barFrom by remember { mutableStateOf<FocusRequester?>(null) }

    // VOD reaches Speed, Quality, Playback info and Watch together through the settings sheet, so they return there.
    fun extraPanelFocus(sheet: TvPlayerSheet?) = when {
        !host.isLive -> moreFocus
        sheet == TvPlayerSheet.Speed -> speedFocus
        sheet == TvPlayerSheet.Quality -> qualityFocus
        else -> infoFocus
    }
    fun openExtraPanel(sheet: TvPlayerSheet, opener: FocusRequester) {
        // Keep the opener stable for both key and touch activation.
        opener.requestFocus()
        openedFromSettings = false
        settingsReturnFrom = null
        extraPanel = sheet
    }
    val timelineFocus = remember { FocusRequester() }
    var qualityFromWait by remember { mutableStateOf(false) }
    val waitQualityFocus = remember { FocusRequester() }
    val onGoBack = remember { booleanArrayOf(false) }
    // The quality that was set when the wait's list was opened: still set, it was left without choosing.
    var waitQualityFrom by remember { mutableStateOf<List<Int?>?>(null) }
    var returnFocus by remember { mutableStateOf<FocusRequester?>(null) }
    fun dismissExtraPanel(sheet: TvPlayerSheet?, forceClose: Boolean = false) {
        if (!forceClose && openedFromSettings && sheet != null && sheet != TvPlayerSheet.Options) {
            settingsReturnFrom = sheet
            openedFromSettings = false
            extraPanel = TvPlayerSheet.Options
        } else {
            settingsReturnFrom = null
            openedFromSettings = false
            extraPanel = null
            // Opened from a wait: its buttons take the remote again, or the picture has it if the wait is over.
            returnFocus = if (qualityFromWait) rootFocus.takeUnless { controls } else extraPanelFocus(sheet)
            if (qualityFromWait && controls) focusControls = true
            qualityFromWait = false
        }
    }
    val error = host.error
    val metadata by host::metadata
    val segments by host::segments
    val nextLookup by host::nextLookup
    val nextEpisode = host.nextEpisode
    val tiles by host::tiles
    var seekPreview by host::seekPreview
    var actionsFocused by remember { mutableStateOf(false) }
    val nextCancelled by host::nextCancelled
    val ended by host::ended
    val sleep = LocalPlayerSleep.current
    val sleepTimer = sleep?.timer ?: SleepTimer()
    val asleep = sleepTimer.asleep
    val switching by host::switching
    val deferredNext by host::deferredNext
    val groupPresentation = host.sync?.state?.collectAsState()?.value
    val primaryAction = if (deferredNext != null) "play" else touchPlayerPrimaryAction(host.sync, groupPresentation, showPlayButton)
    val primaryEnabled = primaryAction != null && (!host.isLive || host.liveCanTimeShift)
    val groupedPrimary = host.sync?.participating == true && deferredNext == null
    val primaryState = if (groupedPrimary && groupPresentation != null) syncPhaseText(groupPresentation) else null
    val primaryLabel = if (groupedPrimary) {
        if (primaryAction == "pause") tr("Pause") else tr("Play")
    } else {
        null
    }
    val exitRequested by host::exitRequested
    var topCues by remember { mutableStateOf(false) }
    var conversionDetailsRequested by remember { mutableStateOf(false) }
    // PLAY-05/25/26: Speed and Playback info return the screen reader to their opener, not to the first
    // text it finds after the host view's own empty focus event. Until the reader acknowledges the opener
    // (or the bounded wait fails open), that host event is suppressed and only the opener is offered,
    // as the Seek return does for the position control and the detail page does after playback.
    // The return ends early once its opener cannot be shown (controls hidden, an error, the next item),
    // and nothing is hidden for it while a panel is open again.
    // Any sheet over the video, the subtitle delay sheet included: the controls stand aside while one is open.
    val sheetOpen = chooser != null || extraPanel != null || subtitleDelayOpen || subtitleAppearanceOpen || chaptersOpen || seekOpen
    // PLAY-02: with nothing to watch the title's own picture stands here, no controls, and the remote moves nothing unseen.
    val stuck = state.reconnecting || state.bufferingSlow
    val coming = state.preparing || stuck
    val waitingNow = !switching && (error != null || !sheetOpen && coming && (stuck || !pictureSeen))
    // Leaving from it keeps it up until the page beneath is there: no controls, no black in between.
    val waiting = rememberUntilLeft(waitingNow, exitRequested)
    val openerShown = controls && error == null && !switching
    val openerReturnTag = if (
        !accessibleControls ||
        !openerShown ||
        chooser != null ||
        extraPanel != null ||
        subtitleDelayOpen ||
        subtitleAppearanceOpen ||
        chaptersOpen ||
        seekOpen
    ) {
        null
    } else {
        when (returnFocus) {
            speedFocus -> "player:speed"
            infoFocus -> "player:info"
            qualityFocus -> "player:quality"
            moreFocus -> "player:more"
            else -> null
        }
    }
    PlaybackExitFocusEvents(
        openerReturnTag != null || (accessibleControls && restoringSeekFocus),
        suppressClosingPane = accessibleControls,
        descriptionSpokenByFocus = { CONTROLS_HIDDEN_FEEDBACK.takeIf { focusSpeaksControlsHidden } }
    )
    val readerOpenerOnly: (String) -> Modifier = { tag ->
        if (openerReturnTag != null && openerReturnTag != tag) Modifier.clearAndSetSemantics { hideFromAccessibility() } else Modifier
    }

    fun finish(next: MediaItem? = null, reason: String = "next-episode") = host.finish(next, reason)
    fun forwardSeekAllowed() = liveForwardSeekAllowed(host.isLive, host.liveWindow, host.position, host.liveBufferExpired)
    fun seek(delta: Long) {
        if (delta <= 0 || forwardSeekAllowed()) host.seek(delta)
    }
    SideEffect {
        host.onFinishing = {
            extraPanel = null
            openedFromSettings = false
            settingsReturnFrom = null
            chooserRequest = null
            subtitleDelayOpen = false
            subtitleAppearanceOpen = false
        }
        host.onSeekShown = {
            controls = true
            interaction++
        }
        host.onViewerPauseShown = { revealPause(!accessibleControls) }
        host.onStopped = { if (chooserRequest?.opened == false) chooserRequest = null }
    }

    // One remote press seeks once even when it arrives both as a key and as the reader's scroll action.
    val onePressSeek = remember { OnePressSeek() }
    val seekRun = remember { SurfaceSeekRun() }
    fun keySeek(delta: Long) {
        if (!onePressSeek.admit(OnePressSeek.Path.Key, delta)) {
            // Not shown: a log line.
            PlaybackDiagnostics.write("player-seek source=key deltaMs=$delta dropped=paired")
            return
        }
        seekRun.seeked(android.os.SystemClock.uptimeMillis())
        // Not shown: a log line.
        PlaybackDiagnostics.write("player-seek source=key deltaMs=$delta")
        seek(delta)
    }

    // A reader's seek reveals the controls with the position control focused, so the new clock is spoken.
    fun readerSeek(delta: Long, arrow: Boolean = false) {
        if (delta > 0 && !forwardSeekAllowed()) return
        if (arrow && !onePressSeek.admit(OnePressSeek.Path.Reader, delta)) {
            // Not shown: a log line.
            PlaybackDiagnostics.write("player-seek source=reader deltaMs=$delta dropped=paired")
            return
        }
        // Not shown: a log line.
        PlaybackDiagnostics.write("player-seek source=reader deltaMs=$delta")
        seek(delta)
        if (accessibleControls) {
            focusControls = false
            restoringSeekFocus = true
            returnFocus = timelineFocus
        } else {
            focusControls = true
        }
    }

    fun readerShowControls() {
        controls = true
        focusControls = true
        interaction++
    }

    val nextPlayFocus = remember { FocusRequester() }

    fun nextUpShown() = nextEpisode != null && !nextCancelled && !ended && host.nextCard() != NextCard.None

    fun quietNextShown() = nextEpisode != null && !nextCancelled && deferredNext == null && !ended && host.nextCard() == NextCard.Quiet

    fun hideControls(fromBack: Boolean = false) {
        controls = false
        lastAction.hidden(android.os.SystemClock.uptimeMillis())
        if (accessibleControls) {
            controlsFeedback = CONTROLS_HIDDEN_FEEDBACK
        } else if (fromBack && !quietNextShown()) {
            // With the credits' card up the next Back puts that away.
            backExitHint = true
        }
        val focusMoves = !rootFocused
        val focused = rootFocus.requestFocus()
        focusSpeaksControlsHidden = accessibleControls && focusMoves && focused
    }

    /** [keepPlace]: Up and Down come back to the action the viewer was on (PLAY-03); OK always lands on Play/Pause. */
    fun showRemoteControls(keepPlace: Boolean = true) {
        controls = true
        backExitHint = false
        if (rootFocused) {
            focusControls = true
            preferLastAction = keepPlace
        }
    }

    fun openTracks(opener: FocusRequester) {
        chooserRequest = PlayerTrackChooserRequest(
            MediaStreamType.Audio,
            trackMenus,
            state.decision == null,
            trackMenus.menus != null && state.decision != null,
            state.audioIndex,
            combined = true,
            opener = opener
        )
        interaction++
    }

    // Null while someone else decides what plays (a group) or the server is away: then only chapters are left to offer.
    val playingList = LocalPlayingList.current
    val strip = app.pictureshow.core.playerStrip(
        item,
        metadata.chapters,
        alone = offline == null && host.sync?.participating != true,
        inList = playingList != null
    ).takeUnless { host.isLive }

    // Down opens the chapters' pictures; a button beside that would be the same thing twice (PLAY-67).
    val chapterButton = metadata.chapters.isNotEmpty() && strip != app.pictureshow.core.PlayerStrip.Chapters

    fun openStrip(from: FocusRequester?) {
        stripFrom = from
        stripOpen = strip
        seekPreview = null
        interaction++
    }

    fun closeStrip() {
        stripOpen = null
        returnFocus = stripFrom ?: playFocus
        interaction++
    }

    fun handleBack() {
        when {
            switching -> finish(reason = "back-during-next")

            // Its two buttons are all there is, so Back is the second one. Hiding the controls behind it would take their focus.
            error != null -> finish(reason = "error-back")

            // The controls beneath it can't be seen, so there is nothing to hide first.
            waiting -> finish(reason = "back")

            extraPanel != null -> dismissExtraPanel(extraPanel)

            subtitleDelayOpen || subtitleAppearanceOpen -> {
                subtitleDelayOpen = false
                subtitleAppearanceOpen = false
                returnFocus = subtitleFocus
            }

            stripOpen != null -> closeStrip()

            chaptersOpen -> {
                chapterPanelOpen = false
                returnFocus = chaptersFocus
            }

            seekOpen -> {
                seekOpen = false
                restoringSeekFocus = true
                returnFocus = timelineFocus
            }

            chooser != null -> {
                returnFocus = chooserRequest?.opener ?: if (chooser == MediaStreamType.Audio) audioFocus else subtitleFocus
                chooserRequest = null
            }

            // The card that came with the credits goes first; the next Back leaves as ever.
            !controls && quietNextShown() -> host.nextPutAway = true

            else -> when (tvPlayerBackAction(controls)) {
                TvPlayerBackAction.HideControls -> hideControls(fromBack = true)
                TvPlayerBackAction.Exit -> finish(reason = "back")
            }
        }
    }
    BackHandler {
        if (backGate.admit(BackPressPath.System, android.os.SystemClock.uptimeMillis())) handleBack()
    }
    LaunchedEffect(Unit) { rootFocus.requestFocus() }
    PlaybackHostEffects(host, account, catalog, paused)
    LaunchedEffect(pauseFocusPending) {
        if (pauseFocusPending) {
            androidx.compose.runtime.withFrameNanos { }
            if (controls && !waiting && !switching && returnFocus == null && bareSurface()) {
                (if (primaryEnabled) playFocus else audioFocus).requestIfAttached()
            }
            pauseFocusPending = false
        }
    }
    LaunchedEffect(controls, focusControls, sheetOpen, waiting, switching, restoringSeekFocus) {
        if (controls && focusControls && !sheetOpen && !waiting && !switching && !restoringSeekFocus) {
            val restore = lastAction.restorable(android.os.SystemClock.uptimeMillis()).takeIf { preferLastAction }
            preferLastAction = false
            if (restore == null || runCatching { restore.requestFocus() }.isFailure) {
                if (primaryEnabled) playFocus.requestFocus() else audioFocus.requestFocus()
            }
            focusControls = false
        }
    }
    LaunchedEffect(controls) {
        if (controls) {
            backExitHint = false
            controlsFeedback = null
            focusSpeaksControlsHidden = false
        }
    }
    LaunchedEffect(backExitHint) {
        if (backExitHint) {
            delay(BACK_EXIT_HINT_MS)
            backExitHint = false
        }
    }
    // A touch on the conversion notice reveals controls first, so Playback info has a real opener to return to.
    LaunchedEffect(conversionDetailsRequested, controls) {
        if (conversionDetailsRequested && controls) {
            androidx.compose.runtime.withFrameNanos { }
            conversionDetailsRequested = false
            if (!sheetOpen && error == null && !switching) {
                // VOD has no Playback info button since round 4; the gear that leads to it is the opener.
                openExtraPanel(TvPlayerSheet.Info, if (host.isLive) infoFocus else moreFocus)
            }
        }
    }
    // Pending opens have no window to hand off. A ready panel closes through its native scope below.
    LaunchedEffect(chooserRequest, trackMenus, trackMenus.menus, state.decision != null) {
        val request = chooserRequest ?: return@LaunchedEffect
        if (!request.opened) {
            if (request.preparation !== trackMenus) {
                if (request.awaitingFirstSource && state.decision != null) {
                    // A request made during initial loading follows the first real source.
                    chooserRequest = PlayerTrackChooserRequest(
                        request.type,
                        trackMenus,
                        false,
                        false,
                        if (request.type == MediaStreamType.Audio) state.audioIndex else state.subtitleIndex,
                        request.combined,
                        request.opener
                    )
                } else {
                    chooserRequest = null
                    returnFocus = request.opener ?: if (request.type == MediaStreamType.Audio) audioFocus else subtitleFocus
                }
            } else if (trackMenus.menus != null && state.decision != null && error == null && !switching && !exitRequested) {
                request.opened = true
            }
        }
    }
    LaunchedEffect(error) {
        if (error != null) {
            focusControls = false
            restoringSeekFocus = false
            returnFocus = null
            seekOpen = false
            chooserRequest = null
            chapterPanelOpen = false
            stripOpen = null
            extraPanel = null
            openedFromSettings = false
            settingsReturnFrom = null
            subtitleDelayOpen = false
        }
    }
    // PLAY-34: firing closes any sheet and dims the picture; the next key wakes it with the controls up and playback
    // still paused.
    var sleepNow by rememberSleepTimer(host, sleep) {
        extraPanel = null
        openedFromSettings = false
        settingsReturnFrom = null
        chooserRequest = null
        subtitleDelayOpen = false
        chapterPanelOpen = false
        stripOpen = null
        seekOpen = false
        controls = false
    }
    fun wake() {
        val current = sleep ?: return
        current.timer = current.timer.wake()
        controls = true
        focusControls = true
        interaction++
    }
    LaunchedEffect(accessibleControls) {
        if (accessibleControls) {
            controls = true
            focusControls = true
        }
    }
    // PLAY-24: back from the background the player is still paused with its controls up, but focus sits on the
    // hidden surface, so the first OK only moved focus to Play and a second one resumed. Put focus on Play when
    // the viewer returns, so the paused state shows a focused Play and the first OK plays.
    var stoppedWhileShown by remember { mutableStateOf(false) }
    LaunchedEffect(foreground) {
        if (!foreground) {
            stoppedWhileShown = true
        } else if (stoppedWhileShown) {
            stoppedWhileShown = false
            if (paused && rootFocused && !accessibleControls) {
                controls = true
                focusControls = true
                interaction++
            }
        }
    }
    val openerReturnGone = !openerShown && returnFocus in listOf(speedFocus, infoFocus, qualityFocus, moreFocus)
    LaunchedEffect(openerReturnGone) {
        if (openerReturnGone) {
            // Not shown: a log line.
            PlaybackDiagnostics.write("panel-return cancelled controls=$controls error=${error != null} switching=$switching")
            returnFocus = null
        }
    }
    LaunchedEffect(
        returnFocus,
        chooser,
        chaptersOpen,
        seekOpen,
        extraPanel,
        subtitleDelayOpen,
        subtitleAppearanceOpen,
        windowFocused,
        state.preparing
    ) {
        // A wait has the remote on its own buttons; the control the sheet came from is not there.
        if (waiting) returnFocus = null
        val target = returnFocus
        if (target != null &&
            windowFocused &&
            chooser == null &&
            extraPanel == null &&
            !subtitleDelayOpen &&
            !subtitleAppearanceOpen &&
            !chaptersOpen &&
            !seekOpen &&
            (target != qualityFocus || !state.preparing)
        ) {
            androidx.compose.runtime.withFrameNanos { }
            val requested = target.requestFocus()
            // Not shown: a log line.
            PlaybackDiagnostics.write("panel-return requested=$requested")
            val openerTag = if (!accessibleControls) {
                null
            } else {
                when (target) {
                    speedFocus -> "player:speed"
                    infoFocus -> "player:info"
                    qualityFocus -> "player:quality"
                    moreFocus -> "player:more"
                    else -> null
                }
            }
            if (openerTag != null) {
                val started = android.os.SystemClock.uptimeMillis()
                val acknowledged = awaitInitialPlayerPanelFocus(view, openerTag)
                PlaybackDiagnostics.write(
                    // Not shown: a log line.
                    "panel-return target=$openerTag acknowledged=$acknowledged waitMs=${android.os.SystemClock.uptimeMillis() - started}"
                )
            }
            if (restoringSeekFocus && accessibleControls) {
                val started = android.os.SystemClock.uptimeMillis()
                val acknowledged = awaitInitialPlayerPanelFocus(view, "player:position")
                PlaybackDiagnostics.write(
                    // Not shown: a log line.
                    "seek-return requested=$requested acknowledged=$acknowledged waitMs=${android.os.SystemClock.uptimeMillis() - started}"
                )
            }
            restoringSeekFocus = false
            returnFocus = null
        }
    }
    ControlsAutoHide(
        controls,
        accessibleControls || paused || actionsFocused || sheetOpen,
        interaction,
        localPreferences.tuning.controlsTimeoutMs(CONTROLS_TIMEOUT_MS)
    ) {
        controls = false
        lastAction.hidden(android.os.SystemClock.uptimeMillis())
        if (!waitOffered) rootFocus.requestFocus()
    }
    /** OK on the seek bar does what the Play/Pause button does. */
    fun playOrPause() {
        val pending = deferredNext
        if (primaryEnabled) if (pending != null) finish(pending) else host.player?.performTouchPrimaryAction(host.sync)
        interaction++
    }

    PlayerSeekHost((seekOpen || extraPanel != null) && error == null && !switching, player = {
        Box(
            Modifier.fillMaxSize().background(PlayerLook.shade).testTag("player:frame")
                .onGloballyPositioned { playerTop = it.positionInRoot().y.toInt() }
                // PLAY-34: asleep, the first key only wakes (Back included); the dim covers the picture and chrome.
                .onPreviewKeyEvent { event ->
                    if (!asleep) return@onPreviewKeyEvent false
                    if (event.type == KeyEventType.KeyUp) wake()
                    true
                }
                .drawWithContent {
                    drawContent()
                    if (asleep) drawRect(PlayerLook.shade.copy(alpha = ASLEEP_DIM))
                }
                .playerTouchClick {
                    if (asleep) {
                        wake()
                    } else if (!sheetOpen && error == null && !switching) {
                        controls = true
                        interaction++
                    }
                }
                .playerRemoteKeys(
                    enabled = !sheetOpen && !waiting && !switching,
                    rootFocused = rootFocused,
                    seek = ::keySeek,
                    skipBackMs = host.skipBackMs,
                    skipForwardMs = host.skipForwardMs,
                    arrows = localPreferences.tuning.arrows,
                    showControls = { showRemoteControls() },
                    showPlayPause = { showRemoteControls(keepPlace = false) },
                    barFocused = barFocused,
                    arrowsFocusControls = {
                        !accessibleControls && seekRun.arrowsFocusControls(controls, android.os.SystemClock.uptimeMillis())
                    },
                    interact = { interaction++ },
                    back = {
                        if (backGate.admit(BackPressPath.Key, android.os.SystemClock.uptimeMillis())) handleBack()
                    },
                    menu = { if (controls) hideControls() else showRemoteControls() },
                    durationMs = if (host.isLive) 0L else duration,
                    heldSeek = heldSeek,
                    toCard = { nextUpShown() && !controls && nextPlayFocus.requestIfAttached() },
                    skip = activeSegment(segments, position, localPreferences.segmentModes)
                        ?.takeIf { (localPreferences.segmentModes[it.type] ?: SegmentMode.Ask) == SegmentMode.Ask }
                        ?.let { segment ->
                            {
                                // Surface OK skips once without revealing the hidden controls.
                                host.seekTo(segment.endMs, revealControls = false)
                                position = segment.endMs
                                interaction++
                            }
                        }
                )
        ) {
            // The presentation coroutine may be cancelled off-thread by a host/test lifecycle.
            val presentationPlayer = remember(player) { player?.let(::ListenerCleanupPlayer) }
            val frameSource by host.output.frameSource.collectAsState()
            PictureSurface(
                presentationPlayer,
                pictureZoom,
                Modifier.fillMaxSize().clearAndSetSemantics {},
                zoomable = !host.output.usesMpv && !subtitlesBurnedIn(host.state.decision, host.state.subtitleIndex),
                frameSource = frameSource
            )
            PictureBandLookAhead(
                frameSource,
                host.nextEpisode,
                pictureZoom,
                zoomable = !host.output.usesMpv && !subtitlesBurnedIn(host.state.decision, host.state.subtitleIndex)
            )
            val longWait = key(host.attempt) { rememberAfterDelay(waiting && error == null, PLAYER_LONG_WAIT_MS) }
            val whyDue = key(host.attempt) { rememberAfterDelay(waiting && error == null, PLAYER_USUAL_WAIT_MS) }
            val waitOffers = waiting && (error != null || longWait || stuck || host.reachWait != null)
            LaunchedEffect(player != null && !coming && error == null) {
                if (player != null && !coming && error == null) pictureSeen = true
            }
            val controlsVisible =
                controls && !sheetOpen && !waiting && !switching
            val actionsVisible =
                !restoringSeekFocus && !sheetOpen && !waiting && !switching
            // Removal can run after the composition that created the callback; read current state.
            val actionReturnVisible by rememberUpdatedState(actionsVisible)
            val actionReturnControls by rememberUpdatedState(controlsVisible)
            val actionReturnAccessible by rememberUpdatedState(accessibleControls)
            val restoreActionFocus: () -> Unit = {
                if (actionReturnVisible) {
                    val toTimeline = actionReturnControls && actionReturnAccessible
                    if (toTimeline) restoringSeekFocus = true
                    returnFocus = if (toTimeline) timelineFocus else rootFocus
                    PlaybackDiagnostics.write(
                        // Not shown: a log line.
                        "action-return target=${if (toTimeline) "timeline" else "root"} " +
                            // Not shown: a log line.
                            "controls=$actionReturnControls accessible=$actionReturnAccessible"
                    )
                }
            }
            // Behind the subtitles, which sit right above the title line, over the fade.
            if (controlsVisible) {
                Box(
                    Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(controlsHeight).background(
                        // Dark well before the title line, which sits 44 dp down: on a white picture the old
                        // straight fade left the title and "Ends at" grey on light grey.
                        Brush.verticalGradient(
                            0f to Color.Transparent,
                            .12f to PlayerLook.shade.copy(alpha = .72f),
                            .3f to PlayerLook.shade.copy(alpha = .88f),
                            1f to PlayerLook.shade.copy(alpha = .95f)
                        )
                    )
                )
            }
            val overlayTop = listOfNotNull(
                controlsTop.takeIf { controlsVisible },
                actionsTop.takeIf { actionsVisible },
                stripTop.takeIf { stripOpen != null }
            ).minOrNull()
            PlayerSubtitles(
                player,
                localPreferences.appearance,
                overlayTop?.minus(playerTop),
                output.subtitleDiagnostics,
                onTopCues = { topCues = it },
                hidden = waiting || controlsVisible && seekPreview != null && !host.isLive,
                zoom = pictureZoom,
                // The track sheets cover the right of the picture: the line being checked stays beside them (rc66 #10).
                coveredRight = when {
                    chooserRequest?.combined == true -> TV_TRACKS_SHEET_WIDTH
                    chooserRequest != null -> TV_SHEET_WIDTH
                    else -> 0.dp
                }
            )
            // The surface's reader node is a leaf beside the chrome, not its parent: hiding it while the
            // controls show must not take the chrome with it (uiautomator's dump skips every child of a node
            // that is not visible to the user). Keys still bubble to the Box above. It comes after the subtitle view:
            // Compose leaves out a node that a later sibling covers whole, and that view covers the screen. It comes
            // before the notices, which the surface would cover in turn.
            Box(
                Modifier.fillMaxSize().testTag("player:surface")
                    .focusProperties { canFocus = !restoringSeekFocus && !seekOpen && extraPanel == null }.focusRequester(rootFocus)
                    .onFocusChanged {
                        rootFocused = it.isFocused
                        if (!it.isFocused) heldSeek.reset()
                    }
                    .semantics {
                        // Back returns both input and accessibility focus here. Name that transition
                        // on the focused node; a sibling live region can be occluded by the video.
                        // Once controls are visible, their surface is not another screen-reader target.
                        // A delayed Done click can trigger TalkBack's focus recovery after the
                        // timeline was restored. Keep the root hidden without hiding its children.
                        if (!restoringSeekFocus && !controls) contentDescription = controlsFeedback ?: tr("Video player")
                        if (!restoringSeekFocus && !controls) {
                            onClick(label = tr("Show controls")) {
                                controls = true
                                focusControls = true
                                interaction++
                                true
                            }
                            // PLAY-03 with a TV screen reader: TalkBack keeps the D-pad arrows for its own
                            // navigation, and with the controls hidden this surface is its only node, so an arrow
                            // ends at "no next item". There TalkBack scrolls a focused scrollable node in the
                            // arrow's direction, so the arrows keep their meaning: Left/Right skip as set (SET-25) and
                            // land on the position control, or show the controls where that is what they do (SET-26);
                            // Up/Down show the controls. Keys without a reader are unchanged.
                            val canSeekHere = !waiting && (!host.isLive || (host.liveCanTimeShift && !host.liveBufferExpired))
                            if (canSeekHere) horizontalScrollAxisRange = ReaderArrowRange
                            verticalScrollAxisRange = ReaderArrowRange
                            scrollBy { x, y ->
                                // Compose mirrors horizontal scroll amounts in RTL; the remote's Right still means forward.
                                val forward = if (layoutDirection == LayoutDirection.Rtl) x < 0f else x > 0f
                                when {
                                    x != 0f && canSeekHere && localPreferences.tuning.arrows == ArrowKeys.ShowControls ->
                                        readerShowControls()
                                    x != 0f && canSeekHere && (!forward || forwardSeekAllowed()) -> readerSeek(
                                        if (forward) host.skipForwardMs else -host.skipBackMs,
                                        arrow = true
                                    )
                                    y != 0f -> readerShowControls()
                                    else -> return@scrollBy false
                                }
                                true
                            }
                            customActions = if (canSeekHere) {
                                buildList {
                                    add(
                                        CustomAccessibilityAction(skipLabel(forward = false, host.skipBackMs)) {
                                            readerSeek(-host.skipBackMs)
                                            true
                                        }
                                    )
                                    if (forwardSeekAllowed()) {
                                        add(
                                            CustomAccessibilityAction(skipLabel(forward = true, host.skipForwardMs)) {
                                                readerSeek(host.skipForwardMs)
                                                true
                                            }
                                        )
                                    }
                                }
                            } else {
                                emptyList()
                            }
                        } else {
                            hideFromAccessibility()
                        }
                    }
                    .focusable()
            )
            // PLAY-27: top of the frame, away from bottom subtitles and controls; never takes remote focus.
            // It yields while a top-positioned cue (signs, forced translations) is on screen.
            val groupState = host.sync?.state?.collectAsState()?.value
            val groupChip = groupState != null && (groupState.groupId != null || groupState.phase == "Reconnecting")
            // Under the logo and clock while the controls are up, and under the group's chip, however tall its words make it.
            var chipHeight by remember { mutableIntStateOf(0) }
            val chipTop = if (controlsVisible) TV_PLAYER_TOP_CHROME else 28.dp
            val chipSpace = if (groupChip) with(LocalDensity.current) { chipHeight.toDp() } else 0.dp
            val topNoticeInset = chipTop + 8.dp + chipSpace
            var conversionHeight by remember { mutableIntStateOf(0) }
            PlayerConversionNotice(
                state.decision,
                state.subtitleIndex,
                localPreferences,
                memory = host.conversionNotice,
                allowed = !topCues &&
                    player != null &&
                    foreground &&
                    !state.preparing &&
                    error == null &&
                    !switching &&
                    chooser == null &&
                    extraPanel == null &&
                    !subtitleDelayOpen &&
                    !subtitleAppearanceOpen &&
                    !chaptersOpen &&
                    !seekOpen,
                // 48 dp is the TV overscan-safe side margin.
                // PLAY-33: below the top chrome while the controls are up, never under the logo or clock.
                modifier = Modifier.align(Alignment.TopStart)
                    .padding(start = TV_PLAYER_SIDE_INSET, end = TV_PLAYER_SIDE_INSET, top = topNoticeInset, bottom = 36.dp)
                    .onSizeChanged { conversionHeight = it.height }
            ) {
                controls = true
                interaction++
                conversionDetailsRequested = true
            }
            // PLAY-61: mpv gave way to the built-in player; said under the conversion notice's corner, once there's a picture.
            EngineFallbackNotice(
                host,
                shown = player != null && foreground && !state.preparing && error == null && !switching,
                modifier = Modifier.align(Alignment.TopEnd)
                    .padding(start = TV_PLAYER_SIDE_INSET, end = TV_PLAYER_SIDE_INSET, top = topNoticeInset, bottom = 36.dp)
            )
            // Status notices are brief toasts at the top, never a sentence under the controls, and they wait for the
            // conversion notice, which stands in the same line.
            val statusWaits = host.conversionNotice.phase == 1
            Column(
                Modifier.align(Alignment.TopCenter).padding(top = topNoticeInset),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                TvPlayerToast(
                    host.adaptiveQualityNotice.takeUnless {
                        // A wait lies over it and would leave it half read; it is said once the picture is back.
                        state.preparing || waiting || offline != null || error != null || switching || statusWaits
                    },
                    tag = "player:quality-notice",
                    durationMs = 8_000
                )
                TvPlayerToast(
                    state.reportError?.takeIf { error == null && !statusWaits && !waiting }?.let { progressNotSaved(it) },
                    tag = "player:report-error",
                    durationMs = 8_000
                )
            }
            if (switching) PlaybackStatus(startingNextWords(nextEpisode), Modifier.align(Alignment.Center))
            if (ended && (nextLookup == null || nextLookup?.result is ClientResult.Failure) && !exitRequested && !switching) {
                PlaybackStatus(tr("Finding next episode…"), Modifier.align(Alignment.Center))
            }
            val preparingShown = state.preparing && !state.bufferingSlow && setupError == null && !switching
            // Waiting for data after the picture started (a seek, a slow stretch) shows a spinner, never a silent freeze.
            // Hide the buffering spinner while the seek bubble is up and playback is paused (view 18).
            val seekPaused = seekPreview != null && paused
            val rebuffering = playerRebuffering(
                playback.buffering,
                hasPlayer = player != null,
                preparing = state.preparing,
                slow = state.bufferingSlow,
                blocked = error != null || switching || ended || exitRequested || seekPaused
            )
            // A start that stalls gets a spinner after 2 s; a normal start never draws one, because the animation took
            // 1-1.5 s off a CPU-rendered device's start-up (leg 194). A wait for data mid-play gets one after 500 ms.
            val preparingSpinner = rememberAfterDelay(preparingShown, PLAYER_PREPARING_INDICATOR_DELAY_MS)
            val rebufferSpinner = rememberAfterDelay(rebuffering, PLAYER_WAIT_INDICATOR_DELAY_MS)
            if (preparingShown && !waiting) {
                Column(
                    Modifier.align(Alignment.Center),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    if (preparingSpinner) PlayerWaitIndicator()
                    if (preparingSpinner || host.loweringQuality) PlaybackStatus(host.preparingMessage)
                }
            }
            if (rebufferSpinner && !seekPaused && !waiting) PlayerWaitIndicator(Modifier.align(Alignment.Center))
            if (waiting) {
                val why = if (whyDue && !pictureSeen) openingConversion(host) else null
                PlayerWait(
                    if (metadata.id == item.id) metadata else item,
                    account,
                    overPicture = pictureSeen && error == null,
                    // An ordinary start draws nothing that moves: it cost a CPU-drawn device's start 1-1.5 s (leg 194).
                    moving = error == null && (preparingSpinner || waitOffers),
                    words = listOfNotNull(
                        playerWaitWords(host, longWait, converting = why != null),
                        if (error != null) playbackReportError(state)?.let { progressNotSaved(it) } else null
                    ).joinToString("\n").ifEmpty { null },
                    spoken = host.preparingMessage,
                    nameStyle = TvTitle,
                    wordStyle = TvType.body,
                    why = why,
                    buttons = if (waitOffers) {
                        {
                            val again = host.retries || host.startsOver
                            if (again) {
                                Button(
                                    onClick = host::tryAgain,
                                    modifier = Modifier.focusRequester(errorFocus).testTag("player:try-again")
                                ) {
                                    Icon(tvIcon("restart"), contentDescription = null, modifier = Modifier.size(20.dp))
                                    Text(tr("Try again"), Modifier.padding(start = 8.dp))
                                }
                            }
                            // What cures a stall most often. A failure asks for the original again, and a download has one file.
                            if (again && error == null && pictureSeen && offline == null) {
                                Button(
                                    onClick = {
                                        qualityFromWait = true
                                        waitQualityFrom = listOf(host.qualityOverrideMbps)
                                        extraPanel = TvPlayerSheet.Quality
                                    },
                                    modifier = Modifier.focusRequester(waitQualityFocus).testTag("player:wait-quality")
                                ) { Text(tr("Quality")) }
                            }
                            Button(
                                onClick = { finish(reason = if (error != null) "error-back" else "back") },
                                modifier = (if (again) Modifier else Modifier.focusRequester(errorFocus))
                                    .onFocusChanged { onGoBack[0] = it.isFocused }.testTag("player:go-back")
                            ) { Text(tr("Go back")) }
                        }
                    } else {
                        null
                    }
                )
            }
            // A wait that becomes a failure takes its Quality button away, and with it the remote when that stood there.
            LaunchedEffect(error != null, sheetOpen) {
                if (error != null && waitOffers && !sheetOpen && !onGoBack[0]) awaitCatalogFocus(errorFocus)
            }
            // The remote is on the way out of the wait while it offers one, and back on the picture once it is over.
            LaunchedEffect(waitOffers, host.retries || host.startsOver) {
                if (waitOffers) {
                    waitOffered = true
                    // Back from the Quality list the wait offers, the remote is on the button that opened it.
                    val back = waitQualityFrom == listOf(host.qualityOverrideMbps)
                    waitQualityFrom = null
                    if (!back || !awaitCatalogFocus(waitQualityFocus)) awaitCatalogFocus(errorFocus)
                } else if (waitOffered) {
                    waitOffered = false
                    if (controls) {
                        focusControls = true
                    } else if (!sheetOpen) {
                        rootFocus.requestIfAttached()
                    }
                }
            }
            SyncPlayerChip(
                host.sync,
                Modifier.align(Alignment.TopStart)
                    .padding(
                        start = TV_PLAYER_SIDE_INSET,
                        end = TV_PLAYER_SIDE_INSET,
                        top = chipTop
                    )
                    .widthIn(max = 640.dp)
                    .onSizeChanged { chipHeight = it.height },
                tv = true
            )
            // Composed with the control column (also under a panel, hidden) so its nodes keep their ids for the reader.
            if (controlsVisible || (controls && extraPanel != null && error == null && !switching)) {
                TvPlayerTopChrome(
                    item,
                    account,
                    showTitle = !host.isLive,
                    sleepCaption = sleepTimer.caption(sleepNow, item.type != "Episode"),
                    hiddenFromReader = restoringSeekFocus || openerReturnTag != null || extraPanel != null,
                    modifier = Modifier.align(Alignment.TopCenter).then(if (extraPanel != null) Modifier.alpha(0f) else Modifier)
                )
            }
            // Keep opener nodes composed while the sibling modal hides this player tree.
            if (controlsVisible || (controls && extraPanel != null && error == null && !switching)) {
                Column(
                    Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                        .then(if (extraPanel != null) Modifier.alpha(0f).clearAndSetSemantics { hideFromAccessibility() } else Modifier)
                ) {
                    val sourceId = state.decision?.mediaSourceId
                    val info = chooseTrickplay(metadata, sourceId, (resources.displayMetrics.widthPixels / 6).coerceIn(160, 640))
                    val previewTarget = seekPreview
                    if (previewTarget != null && !host.isLive) {
                        val total = displayRuntimeMillis(duration)
                        val previewFraction = if (total != null && total > 0L) {
                            (previewTarget.toFloat() / total).coerceIn(0f, 1f)
                        } else {
                            0.5f
                        }
                        val tile = info?.let { trickplayTile(it, previewTarget) }
                        val activeChapterIndex = seekChapterIndex(metadata.chapters, previewTarget)
                        val activeChapter = metadata.chapters.getOrNull(activeChapterIndex)
                        val chapterName = seekChapterName(metadata.chapters, previewTarget)
                        val chapterThumbUrl = if (tile == null) {
                            activeChapter?.imageTag?.takeIf(String::isNotBlank)?.let { tag ->
                                app.pictureshow.core.chapterImageUrl(account.server, item.id, activeChapterIndex, tag)
                            }
                        } else {
                            null
                        }
                        // Float the seek preview above the measured chrome block so subtitles stay in their
                        // full safe frame above the title/timeline instead of clipping at the top edge.
                        Box(Modifier.fillMaxWidth().padding(start = TV_PLAYER_SIDE_INSET, end = TV_PLAYER_SIDE_INSET, bottom = 10.dp)) {
                            TvSeekPreviewBubble(
                                previewFraction,
                                previewTarget,
                                chapterName,
                                tiles,
                                sourceId,
                                tile,
                                chapterImageUrl = chapterThumbUrl
                            )
                        }
                    }
                    Column(
                        Modifier.fillMaxWidth()
                            .onSizeChanged {
                                controlsHeight = with(density) { it.height.toDp() }
                            }.semantics {
                                isTraversalGroup = true
                                testTagsAsResourceId = true
                            }.padding(start = TV_PLAYER_SIDE_INSET, end = TV_PLAYER_SIDE_INSET, top = 44.dp, bottom = 32.dp)
                            // The title line, the first thing in the chrome a subtitle must not touch.
                            .onGloballyPositioned { controlsTop = it.positionInRoot().y.toInt() },
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        // PLAY-33: the name is at the top (logo or title); the bottom says which episode. A film needs nothing more.
                        if (host.isLive || item.type == "Episode") {
                            val heading = if (host.isLive) {
                                host.liveProgram?.name ?: item.name
                            } else {
                                playerTitleLines(item).second.orEmpty()
                            }
                            Column(
                                Modifier.fillMaxWidth().then(
                                    if (restoringSeekFocus || openerReturnTag != null) {
                                        Modifier.clearAndSetSemantics { hideFromAccessibility() }
                                    } else {
                                        Modifier
                                    }
                                )
                            ) {
                                Text(
                                    heading,
                                    style = if (host.isLive) {
                                        MaterialTheme.typography.headlineSmall
                                    } else {
                                        MaterialTheme.typography.titleMedium
                                    },
                                    color = if (host.isLive) Color.Unspecified else OsdLineText,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                        if (host.isLive) {
                            val program = host.liveProgram
                            val time = liveTime()
                            Text(
                                listOfNotNull(
                                    host.liveChannel?.name ?: item.name,
                                    program?.let { time.range(it.startDate, it.endDate) }
                                ).joinToString(" · "),
                                style = MaterialTheme.typography.bodyMedium
                            )
                        }
                        // Capture for speech when controls open, on pause/resume, and after an explicit seek.
                        // The visual clock keeps moving; it is not a live accessibility announcement.
                        val announcedPosition = key(host.isLive, host.liveCanTimeShift, host.liveWindow?.goLivePosition() != null) {
                            rememberAnnouncedPosition(
                                paused,
                                // The preview follows a held key; the server's target can lag it.
                                seekRequest = seekPreview ?: state.seekTargetMs,
                                durationMs = if (host.isLive) 0 else duration,
                                ended = ended,
                                positionMs = position
                            )
                        }
                        // Read so the time moves on while paused, when nothing else redraws it.
                        rememberMinute().value
                        val left = displayRuntimeMillis(duration)?.takeUnless { ended }
                            ?.let { app.pictureshow.core.timeLeft(it - playbackEndPosition(position, duration)) }
                        val endsAt = host.endsAtEpochMs(speedState.speed)?.let { tr("Ends at {time}", "time" to liveTime().clock(it)) }
                        val timeOver = listOfNotNull(left, endsAt).joinToString(" · ")
                        PlayerTimeline(
                            position,
                            announcedPosition,
                            duration,
                            modifier = Modifier.focusRequester(timelineFocus).then(readerOpenerOnly("player:position")),
                            paused = paused,
                            ended = ended,
                            arrowsSeek =
                            rootFocused && !restoringSeekFocus && (!host.isLive || (host.liveCanTimeShift && !host.liveBufferExpired)),
                            seeking = seekPreview != null,
                            chapters = metadata.chapters,
                            live = host.isLive,
                            liveCanTimeShift = host.liveCanTimeShift,
                            liveExpired = host.liveBufferExpired,
                            liveEdgeAvailable = host.liveWindow?.goLivePosition() != null,
                            liveWindow = host.liveWindow,
                            onGoLive = host::goLive,
                            over = if (host.isLive) null else timeOver,
                            onOpenSeek = {
                                seekOpen = true
                            },
                            barFocused = barFocused,
                            bar = Modifier.focusProperties { canFocus = !restoringSeekFocus }
                                .then(remembersAction(barFocus))
                                .onFocusChanged {
                                    barFocused = it.isFocused
                                    if (!it.isFocused) heldSeek.reset()
                                }
                                .playerSeekBarKeys(
                                    playPause = { playOrPause() },
                                    down = {
                                        (barFrom ?: playFocus).let { to -> if (!to.requestIfAttached()) playFocus.requestIfAttached() }
                                    },
                                    up = { if (!sheetOpen) openTracks(barFocus) }
                                )
                        )
                        if (host.isLive) {
                            // Keep every direct opener composed; native focus scrolls and the passive cue exposes overflow.
                            TvPlayerActions(
                                modifier = Modifier.then(
                                    if (restoringSeekFocus) {
                                        Modifier.focusProperties { canFocus = false }.clearAndSetSemantics { hideFromAccessibility() }
                                    } else {
                                        Modifier
                                    }
                                ),
                                verticalAlignment = if (host.isLive) Alignment.CenterVertically else Alignment.Top
                            ) {
                                PlaybackToggle(
                                    paused,
                                    primaryAction != "pause",
                                    remembersAction(playFocus).then(readerOpenerOnly("player:play"))
                                        .then(
                                            if (host.isLive) {
                                                Modifier.width(liveControlWidth()).heightIn(min = 48.dp).align(Alignment.CenterVertically)
                                            } else {
                                                Modifier
                                            }
                                        ),
                                    ended,
                                    enabled = primaryEnabled,
                                    liveStyle = host.isLive,
                                    primaryState = primaryState,
                                    actionLabel = primaryLabel
                                ) {
                                    val pending = deferredNext
                                    if (pending != null) finish(pending) else host.player?.performTouchPrimaryAction(host.sync)
                                    interaction++
                                }
                                if (host.isLive) {
                                    Box(Modifier.align(Alignment.CenterVertically).wholePlayerActionPaint()) {
                                        PlayerLiveEdgeChip(host.liveWindow, position, host.liveBufferExpired, paused) {
                                            host.goLive()
                                            if (!accessibleControls) playFocus.requestFocus()
                                        }
                                    }
                                }
                                PlayerActionButton(
                                    liveStyle = host.isLive,
                                    icon = if (host.isLive) null else playerActionIcon("audio"),
                                    onClick = {
                                        chooserRequest = PlayerTrackChooserRequest(
                                            MediaStreamType.Audio,
                                            trackMenus,
                                            state.decision == null,
                                            trackMenus.menus != null && state.decision != null,
                                            state.audioIndex
                                        )
                                    },
                                    modifier = remembersAction(audioFocus).then(readerOpenerOnly("player:audio"))
                                ) { Text(tr("Audio"), maxLines = 1, softWrap = false) }
                                PlayerActionButton(
                                    liveStyle = host.isLive,
                                    icon = if (host.isLive) null else playerActionIcon("cc"),
                                    onClick = {
                                        chooserRequest = PlayerTrackChooserRequest(
                                            MediaStreamType.Subtitle,
                                            trackMenus,
                                            state.decision == null,
                                            trackMenus.menus != null && state.decision != null,
                                            state.subtitleIndex
                                        )
                                    },
                                    modifier = remembersAction(subtitleFocus).then(readerOpenerOnly("player:subtitles"))
                                ) {
                                    Text(tr("Subtitles"), maxLines = 1, softWrap = false)
                                }
                                if (chapterButton) {
                                    PlayerActionButton(
                                        liveStyle = host.isLive,
                                        icon = if (host.isLive) null else playerActionIcon("chapters"),
                                        onClick = {
                                            chapterPanelOpen = true
                                            seekPreview = null
                                        },
                                        modifier = remembersAction(chaptersFocus).then(readerOpenerOnly("player:chapters"))
                                    ) {
                                        Text(tr("Chapters"), maxLines = 1, softWrap = false)
                                    }
                                }
                                PlayerActionButton(
                                    liveStyle = host.isLive,
                                    icon = if (host.isLive) null else playerActionIcon("speed"),
                                    onClick = {
                                        openExtraPanel(TvPlayerSheet.Speed, speedFocus)
                                    },
                                    modifier = remembersAction(speedFocus).testTag("player:speed").then(readerOpenerOnly("player:speed"))
                                        .playerTouchClick {
                                            openExtraPanel(TvPlayerSheet.Speed, speedFocus)
                                        }
                                ) {
                                    Text(
                                        tr("Speed") + " · " + app.pictureshow.core.playback.PlaybackSpeeds.label(speedState.speed),
                                        maxLines = 1,
                                        softWrap = false
                                    )
                                }
                                PlayerActionButton(
                                    liveStyle = host.isLive,
                                    icon = if (host.isLive) null else playerActionIcon("info"),
                                    onClick = {
                                        openExtraPanel(TvPlayerSheet.Info, infoFocus)
                                    },
                                    modifier = remembersAction(infoFocus).testTag("player:info").then(readerOpenerOnly("player:info"))
                                        .playerTouchClick { openExtraPanel(TvPlayerSheet.Info, infoFocus) }
                                ) {
                                    Text(tr("Playback info"), maxLines = 1, softWrap = false)
                                }
                                PlayerActionButton(
                                    liveStyle = host.isLive,
                                    icon = if (host.isLive) null else playerActionIcon("syncplay"),
                                    onClick = {
                                        host.sync?.show()
                                    },
                                    modifier = remembersAction(syncFocus).testTag("player:syncplay")
                                ) {
                                    Text(tr("Watch together"), maxLines = 1, softWrap = false)
                                }
                                PlayerActionButton(
                                    liveStyle = host.isLive,
                                    icon = if (host.isLive) null else playerActionIcon("quality"),
                                    onClick = {
                                        openExtraPanel(TvPlayerSheet.Quality, qualityFocus)
                                        interaction++
                                    },
                                    modifier = remembersAction(qualityFocus)
                                        .testTag("player:quality")
                                        .then(readerOpenerOnly("player:quality"))
                                        .playerTouchClick {
                                            if (offline == null &&
                                                !state.preparing &&
                                                state.decision != null
                                            ) {
                                                openExtraPanel(TvPlayerSheet.Quality, qualityFocus)
                                            }
                                        },
                                    enabled = offline == null && !state.preparing && state.decision != null
                                ) {
                                    Text(
                                        tr("Quality") + " · " + if (offline != null) downloadQuality() else host.qualityLabel,
                                        maxLines = 1,
                                        softWrap = false
                                    )
                                }
                                PlayerActionButton(
                                    liveStyle = host.isLive,
                                    icon = if (host.isLive) null else playerActionIcon("stop"),
                                    onClick = { finish(reason = "stop-button") },
                                    modifier = remembersAction(stopFocus).then(readerOpenerOnly("player:stop"))
                                ) {
                                    Text(tr("Stop"), maxLines = 1, softWrap = false)
                                }
                            }
                        } else {
                            val tracksLabel = tr("Audio & subtitles")
                            val chaptersLabel = tr("Chapters")
                            val tracksWorded = tvChromeWorded(listOf(tracksLabel))
                            val endWorded = tvChromeWorded(
                                listOfNotNull(chaptersLabel.takeIf { chapterButton }, TvPlayerSheet.Options.title),
                                icons = if (pictureZoom.offered) 1 else 0
                            )
                            TvVodControlRow(
                                modifier = if (restoringSeekFocus) {
                                    Modifier.focusProperties { canFocus = false }.clearAndSetSemantics { hideFromAccessibility() }
                                } else {
                                    // PLAY-03: Up from any control lands on the seek bar right above, and Down comes back to it.
                                    // A screen reader reaches the position control instead.
                                    Modifier.onPreviewKeyEvent { event ->
                                        if (event.key == Key.DirectionDown && strip != null) {
                                            val fresh = event.type == KeyEventType.KeyDown && event.nativeKeyEvent.repeatCount == 0
                                            if (fresh && !sheetOpen) openStrip(lastAction.current())
                                            return@onPreviewKeyEvent true
                                        }
                                        if (event.key != Key.DirectionUp || accessibleControls) return@onPreviewKeyEvent false
                                        if (event.type == KeyEventType.KeyDown && event.nativeKeyEvent.repeatCount == 0 && !sheetOpen) {
                                            barFrom = lastAction.current()
                                            barFocus.requestIfAttached()
                                        }
                                        true
                                    }
                                },
                                start = {
                                    // PLAY-32: one control for both lists. Subtitle delay and download return here too.
                                    TvChromeButton(
                                        playerActionIcon("cc"),
                                        tracksLabel,
                                        onClick = { openTracks(audioFocus) },
                                        worded = tracksWorded,
                                        modifier = remembersAction(audioFocus).focusRequester(subtitleFocus)
                                            .testTag("player:tracks").then(readerOpenerOnly("player:tracks"))
                                    )
                                },
                                center = {
                                    TvChromeButton(
                                        playerActionIcon("back10"),
                                        skipLabel(forward = false, host.skipBackMs),
                                        onClick = {
                                            seek(-host.skipBackMs)
                                            interaction++
                                        },
                                        modifier = remembersAction(rewindFocus).testTag("player:rewind")
                                            .then(readerOpenerOnly("player:rewind")),
                                        caption = false,
                                        skipSeconds = -(host.skipBackMs / 1_000).toInt()
                                    )
                                    PlaybackToggle(
                                        paused,
                                        primaryAction != "pause",
                                        remembersAction(playFocus).then(readerOpenerOnly("player:play")),
                                        ended,
                                        enabled = primaryEnabled,
                                        primaryState = primaryState,
                                        actionLabel = primaryLabel
                                    ) {
                                        val pending = deferredNext
                                        if (pending != null) finish(pending) else host.player?.performTouchPrimaryAction(host.sync)
                                        interaction++
                                    }
                                    TvChromeButton(
                                        playerActionIcon("forward10"),
                                        skipLabel(forward = true, host.skipForwardMs),
                                        onClick = {
                                            seek(host.skipForwardMs)
                                            interaction++
                                        },
                                        modifier = remembersAction(forwardFocus).testTag("player:forward")
                                            .then(readerOpenerOnly("player:forward")),
                                        caption = false,
                                        skipSeconds = (host.skipForwardMs / 1_000).toInt()
                                    )
                                    val next = nextEpisode
                                    if (next != null && host.sync?.participating != true) {
                                        TvChromeButton(
                                            touchActionIcon("next"),
                                            nextTitleWord(next),
                                            onClick = { finish(next) },
                                            modifier = remembersAction(nextFocus)
                                                .testTag("player:next")
                                                .then(readerOpenerOnly("player:next")),
                                            caption = false
                                        )
                                    }
                                },
                                end = {
                                    // PLAY-63: only on a video where a wide picture inside a tall frame was found.
                                    if (pictureZoom.offered) {
                                        TvChromeButton(
                                            playerActionIcon(if (pictureZoom.zoomed) "portrait" else "fullscreen"),
                                            if (pictureZoom.zoomed) tr("Whole frame") else tr("Zoom to picture"),
                                            onClick = {
                                                pictureZoom.toggle()
                                                interaction++
                                            },
                                            modifier = remembersAction(pictureFocus).testTag("player:picture-zoom")
                                                .then(readerOpenerOnly("player:picture-zoom"))
                                        )
                                    }
                                    if (chapterButton) {
                                        TvChromeButton(
                                            playerActionIcon("chapters"),
                                            chaptersLabel,
                                            worded = endWorded,
                                            onClick = {
                                                chapterPanelOpen = true
                                                seekPreview = null
                                            },
                                            modifier = remembersAction(chaptersFocus).then(readerOpenerOnly("player:chapters"))
                                        )
                                    }
                                    TvChromeButton(
                                        tvIcon("settings"),
                                        TvPlayerSheet.Options.title,
                                        onClick = { openExtraPanel(TvPlayerSheet.Options, moreFocus) },
                                        worded = endWorded,
                                        modifier = remembersAction(moreFocus).testTag("player:more").then(readerOpenerOnly("player:more"))
                                            .playerTouchClick { openExtraPanel(TvPlayerSheet.Options, moreFocus) }
                                    )
                                }
                            )
                            strip?.let {
                                PlayerStripHint(
                                    playerStripName(it, playingList),
                                    Modifier.align(Alignment.CenterHorizontally).then(readerOpenerOnly("player:strip-hint"))
                                ) { openStrip(lastAction.current()) }
                            }
                        }
                    }
                }
            }
            if (backExitHint && !controlsVisible && error == null && !switching && !accessibleControls) {
                // Where the title stood a moment ago, away from the subtitles, and under a notice that is up in that corner.
                val notice = if (statusWaits) with(LocalDensity.current) { conversionHeight.toDp() } + 8.dp else 0.dp
                Box(
                    Modifier
                        .align(Alignment.TopStart)
                        .padding(start = TV_PLAYER_SIDE_INSET, top = maxOf(TV_PLAYER_TOP_CHROME, topNoticeInset + notice))
                        .background(DarkLook.panel, CircleShape)
                        .border(1.dp, DarkLook.quietButton, CircleShape)
                        .padding(horizontal = 20.dp, vertical = 10.dp)
                        .testTag("player:back-hint")
                ) {
                    Text(
                        tr("Press Back again to stop"),
                        color = DarkLook.text,
                        style = MaterialTheme.typography.bodyMedium
                    )
                }
            }
            if (error == null && !switching) {
                Column(
                    Modifier.align(
                        Alignment.BottomEnd
                    ).padding(end = TV_PLAYER_SIDE_INSET, bottom = if (controls) controlsHeight + 16.dp else 36.dp)
                        .onGloballyPositioned { actionsTop = it.positionInRoot().y.toInt().takeIf { _ -> it.size.height > 0 } }
                        .onFocusChanged { actionsFocused = it.hasFocus }.focusGroup(),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    SegmentControl(segments, position, host.segmentModesForViewing(), onSeek = { target ->
                        host.seekTo(target)
                        position = target
                        interaction++
                    }, onFocusRemoved = restoreActionFocus, showButton = actionsVisible && openerReturnTag == null, okSkips = rootFocused)
                    (deferredNext ?: nextEpisode)?.takeUnless { nextCancelled }?.let { next ->
                        key(deferredNext, output.stopGeneration) {
                            val trigger = host.nextTriggerMs()
                            val nextCard = host.nextCard()
                            val quiet = deferredNext == null && !ended && nextCard == NextCard.Quiet
                            NextEpisodeControl(
                                account, next, deferredNext != null || nextCard != NextCard.None, ended,
                                paused || playback.buffering || state.preparing || !actionsVisible,
                                onFocusRemoved = restoreActionFocus, onPlay = { finish(next) },
                                onCancel = host::cancelNext, visible = actionsVisible, compact = controls,
                                countdownSeconds = host.localPreferences.tuning.nextEpisodeCountdownSeconds,
                                stillWatching = host.localPreferences.tuning.stillWatching,
                                remainingMs = if (!host.creditsCountdown || creditsStartMs(duration, segments) == null) {
                                    (duration - position).coerceAtLeast(0)
                                } else {
                                    null
                                },
                                autoPlay = host.sync?.participating != true &&
                                    !accessibleControls &&
                                    foreground &&
                                    !pauseIntent &&
                                    deferredNext == null &&
                                    sleepTimer.allowsAutomaticNext(item.id) &&
                                    host.localPreferences.tuning.canAutomaticallyAdvance(ended),
                                // PLAY-34: End of episode (or a timer that fired on this item) holds the next one.
                                showCountdown = !quiet &&
                                    sleepTimer.allowsAutomaticNext(item.id) &&
                                    nextEpisodeWillAutoAdvance(
                                        host.localPreferences.tuning.nextEpisodeCountdownSeconds,
                                        host.sync?.participating == true,
                                        accessibleControls,
                                        foreground,
                                        pauseIntent,
                                        deferredNext != null
                                    ),
                                countdownWindowMs = trigger?.let { (duration - it).coerceAtLeast(10_000L) },
                                playbackSpeed = speedState.speed,
                                viewerPaused = paused,
                                quiet = quiet,
                                playNow = nextPlayFocus,
                                takesFocus = host.creditsCountdown ||
                                    activeSegment(segments, position, host.segmentModesForViewing())?.let {
                                        it.type == SegmentType.Outro &&
                                            (host.segmentModesForViewing()[it.type] ?: SegmentMode.Ask) == SegmentMode.Ask
                                    } != true,
                                onPutAway = { host.nextPutAway = true }
                            )
                        }
                    }
                }
            }
            stripOpen?.takeIf { error == null && !switching }?.let { open ->
                TvPlayerStrip(
                    open,
                    account,
                    if (metadata.id == item.id) metadata else item,
                    position,
                    catalog,
                    frames = { title, at ->
                        val source = state.decision?.mediaSourceId
                        chooseTrickplay(title, source, STRIP_FRAME_WIDTH)?.let { trickplayTile(it, at) }?.let { tile ->
                            tiles?.thumbnail(source.orEmpty(), tile)
                        }
                    },
                    onEpisode = { episode -> if (episode.id == item.id) closeStrip() else finish(episode, "episode-strip") },
                    list = playingList,
                    onChapter = { target ->
                        host.seekTo(target)
                        position = target
                        closeStrip()
                    },
                    onClose = ::closeStrip,
                    modifier = Modifier.align(Alignment.BottomCenter).onGloballyPositioned {
                        // Subtitles stand above its heading, as they do above the controls' title line.
                        stripTop = it.positionInRoot().y.toInt() + with(density) { STRIP_FADE.roundToPx() }
                    }
                )
            }
            if (chapterPanelOpen && error == null) {
                PlayerPanel(tr("Chapters"), {
                    chapterPanelOpen = false
                    returnFocus = chaptersFocus
                }, scrollable = false) {
                    ChapterPanel(account, item.id, metadata.chapters, position) { target ->
                        select({
                            host.seekTo(target)
                            position = target
                            interaction++
                        }) {
                            chapterPanelOpen = false
                            returnFocus = chaptersFocus
                        }
                    }
                }
            }
            chooserRequest?.takeIf { it.opened && error == null && !switching && !exitRequested }?.let { request ->
                val menus = request.preparation.menus ?: return@let
                val type = request.type
                val currentSource = request.preparation === trackMenus
                fun selectedFor(t: MediaStreamType): Int? = when {
                    !currentSource && t == type -> request.selectedIndex
                    t == MediaStreamType.Audio -> state.audioIndex
                    else -> state.subtitleIndex
                }
                val selected = selectedFor(type)
                SideEffect {
                    if (currentSource) {
                        request.selectedIndex =
                            state.run { if (type == MediaStreamType.Audio) audioIndex else subtitleIndex }
                    }
                }
                val title = when {
                    request.combined -> tr("Audio & subtitles")
                    type == MediaStreamType.Audio -> tr("Audio")
                    else -> tr("Subtitles")
                }
                val currentPreparation by rememberUpdatedState(trackMenus)
                val closeChooser: () -> Unit = {
                    if (chooserRequest === request) {
                        chooserRequest = null
                        returnFocus = request.opener ?: if (type == MediaStreamType.Audio) audioFocus else subtitleFocus
                    }
                }
                val reconnect = offline?.reconnect
                // Saying no closes the panel; the rows don't come back for the moment the window takes to go.
                var offerClosing by remember(request) { mutableStateOf(false) }
                PlayerPanel(title, closeChooser, scrollable = false, onHandoff = {
                    if (reconnect != null && reconnect.state != OfflineReconnectState.Idle) offerClosing = true
                    reconnect?.stay()
                }) {
                    // Retain the captured rows while the existing native-window focus handoff completes.
                    LaunchedEffect(trackMenus) {
                        if (request.preparation !== trackMenus) close(closeChooser)
                    }
                    if (reconnect != null) OfflineReconnectLifetime(reconnect)
                    if (reconnect != null && (reconnect.state != OfflineReconnectState.Idle || offerClosing)) {
                        OfflineReconnectTvContent(reconnect.state, title, onStream = {
                            reconnect.accept(
                                OutputReconnectPlayer(output, { state.audioIndex to state.subtitleIndex }) { next ->
                                    extraPanel = null
                                    chooserRequest = null
                                    host.closeForStream {
                                        sleep?.let { playerSleepCarry.leave(item.id, it.timer) }
                                        next()
                                    }
                                }
                            )
                        }, onClose = { close(closeChooser) })
                        return@PlayerPanel
                    }
                    val offersDownload = offline == null && !host.isLive
                    val openDownload: () -> Unit = {
                        close {
                            closeChooser()
                            subtitleDownloadOpen = true
                        }
                    }

                    // Single lists close on a pick (the Live pills); the combined sheet stays so both can be set,
                    // and Back closes it. Either way the pick applies at once (PLAY-08/22/23, viewer provenance PLAY-20).
                    fun pick(t: MediaStreamType, menu: PlayerTrackMenu, index: Int, keepOpen: Boolean) {
                        // Native callbacks can outlive the composition that supplied their rows.
                        val active = controller?.state?.value
                        val sameSource = request.preparation === currentPreparation &&
                            active?.decision?.mediaSourceId == request.preparation.sourceId &&
                            active?.decision?.mediaSource?.mediaStreams.orEmpty() == request.preparation.mediaStreams
                        val current = chooserRequest === request && sameSource && !exitRequested && !switching
                        if (current && setupError == null && active?.error == null) {
                            if (index in menu.needsConnection && reconnect != null) {
                                reconnect.pick(t, index)
                                return
                            }
                            if (keepOpen) {
                                controller?.select(t, index)
                                interaction++
                            } else {
                                select({
                                    controller?.select(t, index)
                                    interaction++
                                }, closeChooser)
                            }
                        } else {
                            close(closeChooser)
                        }
                    }

                    @Composable
                    fun subtitleFooter(menu: PlayerTrackMenu) {
                        val subtitle = selectedFor(MediaStreamType.Subtitle)
                        val delivery = menu.streams.firstOrNull { it.index == subtitle }?.deliveryMethod
                        TvSubtitleDelayRow(subtitle, delivery, subtitleDelayValue(subtitleDelayMs)) {
                            close {
                                closeChooser()
                                delayingAudio = false
                                subtitleDelayOpen = true
                            }
                        }
                        TvSubtitleAppearanceRow(subtitle, delivery) {
                            close {
                                closeChooser()
                                subtitleAppearanceOpen = true
                            }
                        }
                        if (offersDownload) {
                            TvSheetLinkRow(
                                tr("Download subtitles"),
                                openDownload,
                                Modifier.testTag("player:subtitle-download")
                            )
                        }
                    }
                    if (request.combined) {
                        val audio = menus.audio
                        val subtitles = menus.subtitles
                        if (audio.choices.isEmpty() && subtitles.choices.isEmpty()) {
                            EmptyTrackPanel(
                                subtitles.emptyNotice ?: audio.emptyNotice.orEmpty(),
                                onClose = { close(closeChooser) },
                                action = if (offersDownload) tr("Download subtitles") to openDownload else null
                            )
                            return@PlayerPanel
                        }
                        TvTracksSheet(
                            audio = {
                                if (audio.choices.isEmpty()) {
                                    TvTracksEmptyColumn(tr("Audio"), audio.emptyNotice)
                                } else {
                                    TrackChoices(
                                        audio.choices,
                                        selectedFor(MediaStreamType.Audio),
                                        onSelect = { pick(MediaStreamType.Audio, audio, it, keepOpen = true) },
                                        title = tr("Audio"),
                                        sheet = false,
                                        tracks = true,
                                        rowDescription = { _, label -> tr("Audio") + ", $label" }
                                    ) {
                                        TvSheetLinkRow(tr("Audio delay"), {
                                            close {
                                                closeChooser()
                                                delayingAudio = true
                                                subtitleDelayOpen = true
                                            }
                                        }, Modifier.testTag("player:audio-delay"), value = subtitleDelayValue(host.audioDelayMs))
                                    }
                                }
                            },
                            subtitles = {
                                if (subtitles.choices.isEmpty()) {
                                    TvTracksEmptyColumn(tr("Subtitles"), subtitles.emptyNotice) { subtitleFooter(subtitles) }
                                } else {
                                    TrackChoices(
                                        subtitles.choices,
                                        selectedFor(MediaStreamType.Subtitle),
                                        onSelect = { pick(MediaStreamType.Subtitle, subtitles, it, keepOpen = true) },
                                        title = tr("Subtitles"),
                                        sheet = false,
                                        tracks = true,
                                        claimFocus = audio.choices.isEmpty(),
                                        rowDescription = { _, label -> tr("Subtitles") + ", $label" }
                                    ) { subtitleFooter(subtitles) }
                                }
                            }
                        )
                        return@PlayerPanel
                    }
                    val menu = menus[type]
                    menu.emptyNotice?.let { notice ->
                        EmptyTrackPanel(
                            notice,
                            onClose = { close(closeChooser) },
                            action = if (offersDownload && type == MediaStreamType.Subtitle) {
                                tr("Download subtitles") to openDownload
                            } else {
                                null
                            }
                        )
                        return@PlayerPanel
                    }
                    TrackChoices(
                        menu.choices,
                        selected,
                        onSelect = { pick(type, menu, it, keepOpen = false) },
                        title = title,
                        tracks = true
                    ) {
                        if (type == MediaStreamType.Subtitle) subtitleFooter(menu)
                    }
                }
            }
            if (subtitleDelayOpen && error == null && !switching && !exitRequested) {
                val closeDelay: () -> Unit = {
                    subtitleDelayOpen = false
                    returnFocus = subtitleFocus
                }
                // Where this viewing's subtitles aren't: at the top, unless they are placed up there.
                val atBottom = remember { topCues || localPreferences.subtitleStyle.position == "Top" }
                PlayerPanel(
                    if (delayingAudio) tr("Audio delay") else tr("Subtitle delay"),
                    closeDelay,
                    scrollable = false,
                    alignment = if (atBottom) Alignment.BottomCenter else Alignment.TopCenter
                ) {
                    SubtitleDelayBar(
                        if (delayingAudio) host.audioDelayMs else subtitleDelayMs,
                        onChange = { value, held ->
                            if (delayingAudio) host.adjustAudioDelay(value) else host.adjustSubtitleDelay(value, held)
                            interaction++
                        },
                        onDone = { close(closeDelay) },
                        modifier = Modifier.padding(vertical = 28.dp),
                        audio = delayingAudio
                    )
                }
            }
            if (subtitleAppearanceOpen && error == null && !switching && !exitRequested) {
                PlayerSubtitleAppearance(host, touch = false) {
                    subtitleAppearanceOpen = false
                    returnFocus = subtitleFocus
                }
            }
            if (subtitleDownloadOpen && error == null && !switching && !exitRequested) {
                val closeDownload: () -> Unit = {
                    subtitleDownloadOpen = false
                    returnFocus = subtitleFocus
                }
                val search = rememberRemoteSubtitleSearch(account)
                PlayerPanel(tr("Download subtitles"), closeDownload, scrollable = false) {
                    val decision = state.decision
                    if (search != null && decision != null) {
                        val target = remember(decision.mediaSourceId) {
                            app.pictureshow.core.subtitles.RemoteSubtitleTarget(
                                item.id,
                                item.type,
                                playable = true,
                                mediaSourceId = decision.mediaSourceId,
                                streams = decision.mediaSource?.mediaStreams.orEmpty(),
                                selectedAudio = state.audioIndex
                            )
                        }
                        Column(Modifier.background(DarkLook.panel, PanelShape).padding(32.dp).widthIn(max = 720.dp)) {
                            TvSubtitleDownloadContent(
                                search,
                                target,
                                onAdopted = { adopted ->
                                    controller?.adoptDownloadedSubtitle(adopted.audioIndex, adopted.subtitleIndex)
                                    interaction++
                                },
                                onClose = { close(closeDownload) }
                            )
                        }
                    }
                }
            }
        }
    }, seek = {
        extraPanel?.takeIf { error == null && !switching }?.let { sheet ->
            val title = sheet.title
            val dismiss: () -> Unit = { dismissExtraPanel(sheet) }
            val closeAll: () -> Unit = { dismissExtraPanel(sheet, forceClose = true) }
            if (sheet == TvPlayerSheet.Options) {
                PlayerPanel(title, closeAll, scrollable = false, inActivityWindow = true) {
                    TvPlaybackSettingsSheet(
                        speed = app.pictureshow.core.playback.PlaybackSpeeds.label(speedState.speed),
                        quality = if (offline != null) downloadQuality() else host.qualityLabel,
                        qualityDetail = if (offline != null) tr("Quality is fixed for this download.") else null,
                        qualityEnabled = offline == null && !state.preparing && state.decision != null,
                        watchTogether = tr("Watch together"),
                        onSpeed = {
                            openedFromSettings = true
                            extraPanel = TvPlayerSheet.Speed
                        },
                        onQuality = {
                            openedFromSettings = true
                            extraPanel = TvPlayerSheet.Quality
                            interaction++
                        },
                        onInfo = {
                            openedFromSettings = true
                            extraPanel = TvPlayerSheet.Info
                        },
                        onWatchTogether = {
                            close {
                                closeAll()
                                host.sync?.show()
                            }
                        },
                        onStop = { finish(reason = "stop-button") },
                        returnFrom = settingsReturnFrom,
                        converting = conversionReason(host, CONVERSION_NOTICE_DEVICE),
                        dialogueBoost = dialogueBoostValue(localPreferences.tuning.dialogueBoost, speedState.encodedAudio),
                        dialogueBoostEnabled = !speedState.encodedAudio,
                        onDialogueBoost = {
                            openedFromSettings = true
                            extraPanel = TvPlayerSheet.Boost
                        },
                        sleepTimer = if (host.sync?.participating == true) {
                            null
                        } else {
                            app.pictureshow.core.playback.sleepTimerLabel(sleepTimer.choice, item.type != "Episode")
                        },
                        sleepTimerDetail = sleepTimeLeft(sleepTimer, sleepNow),
                        onSleepTimer = {
                            openedFromSettings = true
                            extraPanel = TvPlayerSheet.Sleep
                        }
                    )
                }
            } else if (sheet == TvPlayerSheet.Boost) {
                PlayerPanel(title, dismiss, scrollable = false, inActivityWindow = true) {
                    val modes = app.pictureshow.core.playback.DialogueBoostMode.entries
                    TrackChoices(
                        modes.map { it.ordinal to dialogueBoostChoice(it) },
                        localPreferences.tuning.dialogueBoost.ordinal,
                        onSelect = { ordinal ->
                            val mode = modes[ordinal]
                            select({
                                host.chooseDialogueBoost(mode)
                                interaction++
                            }, dismiss)
                        },
                        title = title
                    )
                }
            } else if (sheet == TvPlayerSheet.Sleep) {
                PlayerPanel(title, dismiss, scrollable = false, inActivityWindow = true) {
                    val choices = app.pictureshow.core.playback.SleepTimerChoice.entries
                    TrackChoices(
                        choices.map { it.ordinal to app.pictureshow.core.playback.sleepTimerLabel(it, item.type != "Episode") },
                        sleepTimer.choice.ordinal,
                        onSelect = { ordinal ->
                            select({
                                sleep?.let { it.timer = it.timer.choose(choices[ordinal], PlayerSleepState.now()) }
                                sleepNow = PlayerSleepState.now()
                                interaction++
                            }, dismiss)
                        },
                        title = title
                    )
                }
            } else if (sheet == TvPlayerSheet.Quality) {
                PlayerQualityMenu(host.qualityOverrideMbps, host.automaticQualityContext, host.adaptiveQualityNotice, false, {
                    if (!exitRequested && !switching && offline == null) {
                        openedFromSettings = false
                        host.setQualityOverride(it)
                        interaction++
                    }
                }, dismiss)
            } else {
                PlayerPanel(title, dismiss, scrollable = false, inActivityWindow = true) {
                    if (sheet == TvPlayerSheet.Speed) {
                        SpeedChoices(speedState, state.decision?.method == app.pictureshow.core.playback.PlayMethod.Transcode) { value ->
                            select({
                                output.setSpeed(value)
                                interaction++
                            }, dismiss)
                        }
                    } else {
                        PlaybackInformationContent(
                            state.decision,
                            state.audioIndex,
                            state.subtitleIndex,
                            host.effectiveSettings.maxStreamingBitrate / 1_000_000,
                            player,
                            localPreferences.tuning,
                            host.effectiveSettings.maxStreamingBitrate,
                            host.adaptiveQualityNotice,
                            speedState.encodedAudio,
                            state,
                            host.shownEngineChoice.takeIf { host.engineSwitchable },
                            { choice -> select({ host.chooseEngine(choice) }, dismiss) }
                        ) {
                            close(dismiss)
                        }
                    }
                }
            }
        }
        if (seekOpen) {
            PlayerPanel(tr("Seek"), {
                seekOpen = false
                restoringSeekFocus = true
                returnFocus = timelineFocus
            }, onHandoff = { restoringSeekFocus = true }, inActivityWindow = true, announcePane = false) {
                SeekPanel(
                    position,
                    if (host.isLive) host.liveWindow?.durationMs ?: 0 else duration,
                    ::seek,
                    forwardSeekAllowed(),
                    host.skipBackMs,
                    host.skipForwardMs
                ) {
                    close {
                        seekOpen = false
                        restoringSeekFocus = true
                        returnFocus = timelineFocus
                    }
                }
            }
        }
    })
}

/** The player's quiet title: a series name over "S1 E2 · Episode" (CAT-02b code), or a film's name over its year and rating. */
internal fun playerTitleLines(item: MediaItem): Pair<String, String?> {
    val series = item.seriesName?.takeIf { it.isNotBlank() && item.type == "Episode" }
    if (series != null) {
        // The viewer's title, without an importer's file code ("s2025.e021066 - ").
        return series to listOfNotNull(episodeCode(item), app.pictureshow.core.episodeTitle(item).takeIf(String::isNotBlank))
            .joinToString(" · ")
    }
    return item.name to listOfNotNull(
        item.productionYear?.toString(),
        item.officialRating?.trim()?.takeIf(String::isNotEmpty)
    ).joinToString(" · ").ifEmpty { null }
}

internal fun playerTime(milliseconds: Long): String {
    val seconds = milliseconds.coerceAtLeast(0) / 1000
    val hours = seconds / 3600
    return if (hours > 0) {
        "$hours:${(seconds % 3600 / 60).toString().padStart(2, '0')}:${(seconds % 60).toString().padStart(2, '0')}"
    } else {
        "${seconds / 60}:${(seconds % 60).toString().padStart(2, '0')}"
    }
}

@Composable
internal fun PlayerSubtitles(
    player: Player?,
    appearance: SubtitleAppearance,
    overlayTop: Int? = null,
    diagnostics: SubtitleCueDiagnostics? = null,
    onTopCues: (Boolean) -> Unit = {},
    hidden: Boolean = false,
    zoom: PictureZoomState? = null,
    /** How much of the player's right edge a side sheet covers; the cues keep to the rest. */
    coveredRight: androidx.compose.ui.unit.Dp = 0.dp
) {
    val context = LocalContext.current
    val subtitles = remember { SubtitleView(context).apply { isFocusable = false } }
    var videoSize by remember { mutableStateOf(player?.videoSize ?: androidx.media3.common.VideoSize.UNKNOWN) }
    val density = LocalDensity.current
    var cues by remember { mutableStateOf(player?.currentCues ?: CueGroup.EMPTY_TIME_ZERO) }
    val currentOnTopCues by rememberUpdatedState(onTopCues)
    BoxWithConstraints(Modifier.fillMaxSize()) {
        // PLAY-63: zoomed to a band, subtitles keep to the band on screen; most of the frame is off screen.
        val zoomBand = zoom?.band?.takeIf { zoom.zoomed && videoSize.width > 0 && videoSize.height > 0 }
        val bounds = with(density) {
            if (zoomBand == null) {
                subtitleVideoFrame(maxWidth.roundToPx(), maxHeight.roundToPx(), videoSize)
            } else {
                val pixels = videoSize.pixelWidthHeightRatio.takeIf { it.isFinite() && it > 0 } ?: 1f
                pictureZoomSubtitleFrame(maxWidth.roundToPx(), maxHeight.roundToPx(), videoSize.width * pixels / videoSize.height, zoomBand)
            }
        }
        val safe = subtitleSafeFrame(
            bounds,
            overlayTop,
            with(density) { 12.dp.roundToPx() },
            overlayLeft = with(density) { (maxWidth - coveredRight).roundToPx() }.takeIf { coveredRight > 0.dp }
        )
        val width = with(density) { safe.width().toDp() }
        val height = with(density) { safe.height().toDp() }
        val styledCues = remember(cues, appearance) { appearance.cues(cues.cues) }
        val placedCues = remember(styledCues, bounds, safe) {
            subtitleCuesInFrame(styledCues, bounds.width(), bounds.height(), safe.height(), safe.width())
        }
        LaunchedEffect(styledCues) { currentOnTopCues(cuesNearTop(styledCues)) }
        AndroidView(
            factory = { subtitles },
            modifier = Modifier.offset { IntOffset(safe.left, safe.top) }.size(width, height),
            update = {
                it.visibility = if (hidden) android.view.View.INVISIBLE else android.view.View.VISIBLE
                appearance.applyTo(it, context, bounds.height().toFloat() / safe.height().coerceAtLeast(1))
                it.setBottomPaddingFraction(subtitleBottomPadding(bounds, safe))
                showSubtitleCues(
                    it,
                    cues,
                    placedCues,
                    player?.currentPosition ?: 0,
                    diagnostics
                )
            }
        )
        val currentAppearance by rememberUpdatedState(appearance)
        val currentHeightScale by rememberUpdatedState(bounds.height().toFloat() / safe.height().coerceAtLeast(1))
        // CaptioningManager registers settings observers through Binder. Keep that work out of overlay changes.
        DisposableEffect(context, subtitles) {
            val manager = context.getSystemService(Context.CAPTIONING_SERVICE) as? CaptioningManager
            val listener = object : CaptioningManager.CaptioningChangeListener() {
                override fun onEnabledChanged(enabled: Boolean) {
                    currentAppearance.applyTo(subtitles, context, currentHeightScale)
                }
                override fun onFontScaleChanged(fontScale: Float) {
                    currentAppearance.applyTo(subtitles, context, currentHeightScale)
                }
                override fun onUserStyleChanged(userStyle: CaptioningManager.CaptionStyle) {
                    currentAppearance.applyTo(subtitles, context, currentHeightScale)
                }
            }
            manager?.addCaptioningChangeListener(listener)
            onDispose { manager?.removeCaptioningChangeListener(listener) }
        }
    }
    DisposableEffect(player) {
        videoSize = player?.videoSize ?: androidx.media3.common.VideoSize.UNKNOWN
        cues = player?.currentCues ?: CueGroup.EMPTY_TIME_ZERO
        val listener = object : Player.Listener {
            override fun onVideoSizeChanged(size: androidx.media3.common.VideoSize) {
                videoSize = size
            }
            override fun onCues(cueGroup: CueGroup) {
                cues = cueGroup
            }
        }
        player?.addListener(listener)
        onDispose {
            player?.removeListener(listener)
            subtitles.setCues(emptyList())
            currentOnTopCues(false)
        }
    }
}

private val CONTROLS_HIDDEN_FEEDBACK get() = tr("Controls hidden")

// For translators: the noun, where the quality would stand. The video plays from a download on this device.
private fun downloadQuality(): String = trIn("quality", "Download")

/** Both directions always remain available: the surface's "scroll" is a 10 s seek or a reveal, never a position. */
private val ReaderArrowRange = ScrollAxisRange(value = { 1f }, maxValue = { 2f })

/** A short wait (one segment, a quick seek) passes without a flash of spinner. */
internal const val PLAYER_WAIT_INDICATOR_DELAY_MS = 500L

/** Longer than a normal start, so the spinner's animation never competes with the decoder starting up. */
internal const val PLAYER_PREPARING_INDICATOR_DELAY_MS = 2_000L

/** True once [active] has held for [delayMs] without a break; false again as soon as it stops. */
@Composable
internal fun rememberAfterDelay(active: Boolean, delayMs: Long): Boolean {
    // Keyed so a new wait starts unshown in the same composition: a stale "shown" from the previous wait never flashes.
    var shown by remember(active, delayMs) { mutableStateOf(false) }
    LaunchedEffect(active, delayMs) {
        if (active) {
            delay(delayMs)
            shown = true
        }
    }
    return active && shown
}

/**
 * The mid-play wait spinner's condition. No player means the stream is gone (exit or a switch), not a wait for data,
 * and an exit in progress never shows one over the closing screen.
 */
internal fun playerRebuffering(buffering: Boolean, hasPlayer: Boolean, preparing: Boolean, slow: Boolean, blocked: Boolean): Boolean =
    buffering && hasPlayer && !preparing && !slow && !blocked

@Composable
internal fun PlayerWaitIndicator(modifier: Modifier = Modifier) {
    app.pictureshow.ui.look.CircularProgressIndicator(
        modifier = modifier.size(48.dp).semantics { contentDescription = tr("Loading") },
        color = DarkLook.text,
        strokeWidth = 4.dp
    )
}

/** The OSD's title line and end time: near white, so they read over a light picture through the scrim. */
internal val OsdLineText = DarkLook.text

/** [now], held as it was when the viewer [leaving] pressed: what stood on the screen stays until the page beneath is there. */
@Composable
internal fun rememberUntilLeft(now: Boolean, leaving: Boolean): Boolean {
    val last = remember { booleanArrayOf(now) }
    if (!leaving) last[0] = now
    return last[0]
}
