/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package app.pictureshow

import android.content.Context
import android.util.Log
import android.view.accessibility.CaptioningManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.common.C
import androidx.media3.common.Player
import app.pictureshow.core.Account
import app.pictureshow.core.ClientIdentity
import app.pictureshow.core.ClientResult
import app.pictureshow.core.MediaItem
import app.pictureshow.core.MediaSegment
import app.pictureshow.core.PlaybackExtrasClient
import app.pictureshow.core.ServerReach
import app.pictureshow.core.UserConfiguration
import app.pictureshow.core.UserConfigurationClient
import app.pictureshow.core.playback.FRESH_START_TIMEOUT_MS
import app.pictureshow.core.playback.MediaSourceInfo
import app.pictureshow.core.playback.MediaStreamType
import app.pictureshow.core.playback.PlayDecision
import app.pictureshow.core.playback.PlayOutcome
import app.pictureshow.core.playback.PlaybackClient
import app.pictureshow.core.playback.PlaybackNetwork
import app.pictureshow.core.playback.PlaybackReconnect
import app.pictureshow.core.playback.PlaybackRequest
import app.pictureshow.core.playback.PostCredits
import app.pictureshow.core.playback.TrackCarry
import app.pictureshow.core.playbackReachText
import app.pictureshow.core.tr
import io.ktor.client.HttpClient
import java.util.Locale
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.koin.compose.koinInject

/** Main-confined: route events must be newer than the capabilities actually consumed by preparation. */
internal class PlaybackCapabilityChanges(private val onChanged: () -> Unit) {
    private var prepared = 0L
    private var observed = 0L
    private var ready = false
    private var pending = false

    fun negotiating() {
        ready = false
        pending = false
    }
    fun prepared(revision: Long) {
        prepared = revision
    }
    fun observed(revision: Long) {
        observed = maxOf(observed, revision)
        check()
    }
    fun settled(value: Boolean) {
        ready = value
        check()
    }
    private fun check() {
        if (ready && !pending && prepared > 0 && observed > prepared) {
            pending = true
            onChanged()
        }
    }
}

/** Local playback still records the route used to open its output, without changing the local gateway or its reports. */
internal fun capabilityTrackedGateway(
    delegate: PlaybackGateway,
    captureRevision: suspend () -> Long,
    changes: PlaybackCapabilityChanges
): PlaybackGateway = object : PlaybackGateway by delegate {
    override suspend fun prepare(request: PlaybackRequest): ClientResult<PlayOutcome> {
        changes.negotiating()
        changes.prepared(captureRevision())
        return delegate.prepare(request)
    }
}

/** A pending or failed optional lookup is not evidence that this is the last episode. */
/** What the player is waiting for the server with. */
internal enum class ServerWait { Preparing, Lowering, Stalled, Reconnecting, Failed }

/** A wait shorter than this needs no reason. */
private const val USUAL_WAIT_MS = 3_000L

/** From here a server that answers is a slow one. */
private const val LONG_WAIT_MS = 10_000L

internal data class EpisodeLookup(val attempt: Int, val result: ClientResult<MediaItem?>)

/**
 * The one owner of a viewing, whichever presentation shows it. Everything here is playback: the session and its
 * callbacks, seeks, the end of the title and what follows it, watched-state hand-off, background and disposal.
 * A presentation adds buttons, focus and speech, and tells the host only what it must react to through the
 * `on...` hooks. New player behaviour belongs here unless it is about one mode's input or layout.
 */
/**
 * PLAY-62: whether a start looks for a place kept here that the server hasn't taken. Every ordinary Play does, also one on a title the
 * page shows as watched with no place in it: being watched again is only known here then. "Play from start" and an exact position don't.
 */
internal fun looksForKeptPlace(item: MediaItem, origin: PlaybackStartOrigin, startMs: Long): Boolean =
    origin == PlaybackStartOrigin.SavedResume ||
        startMs == 0L &&
        item.userData.played &&
        item.userData.playbackPositionTicks == 0L

/**
 * PLAY-62: where a viewing opened from a page starts. A saved resume reads the item's position from the server now, since
 * another device may have moved it while the page sat open; the route's value (the page's copy) is only the fallback when
 * that read fails or is slow. A stop of this device's own that the server hasn't taken yet is newer than both, and one it
 * has taken is still newer than a page kept from before it. Exact positions, Live TV and this device's own downloads keep the route's value.
 */
internal suspend fun freshStartPositionMs(
    account: Account,
    catalog: CatalogSession,
    item: MediaItem,
    routeStartMs: Long,
    origin: PlaybackStartOrigin,
    localCopy: Boolean,
    timeoutMs: Long = FRESH_START_TIMEOUT_MS,
    /** What the server says about this title now, to the tick. */
    onRead: (app.pictureshow.core.ItemUserData) -> Unit = {}
): Long {
    if (origin != PlaybackStartOrigin.SavedResume || localCopy || item.type == "TvChannel") return routeStartMs
    catalog.unsavedStopMs(item.id)?.let { return it }
    val id = item.id
    val fresh = try {
        kotlinx.coroutines.withTimeoutOrNull(timeoutMs) { catalog.call(account) { this.item(account, id) } }
    } catch (cancelled: kotlinx.coroutines.CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        null
    }
    val freshTicks = ((fresh as? ClientResult.Success)?.value)
        ?.takeIf { it.id.equals(item.id, ignoreCase = true) }
        ?.userData?.also(onRead)?.playbackPositionTicks
    return app.pictureshow.core.pressStartPositionMs(false, catalog.lastStopTicks(id) ?: (routeStartMs * 10_000), freshTicks)
}

internal class PlaybackHostState(
    val item: MediaItem,
    startMs: Long,
    val output: Media3PlaybackOutput,
    private val onNext: (MediaItem) -> Unit,
    private val onExit: () -> Unit,
    /** Null where this device isn't a remote-control target (REM-09: Android TV only). */
    val remote: RemoteTargetHost? = null,
    val startOrigin: PlaybackStartOrigin = PlaybackStartOrigin.SavedResume,
    /** The bytes belong to this device's download, regardless of current network availability. */
    val localCopy: Boolean = false
) {
    /** The route's start until PLAY-62's press-time read replaces it, just before the session starts. */
    var startMs by mutableLongStateOf(startMs)

    /** Final Stopped/DELETE requests must outlive navigation disposal, then this finite scope cancels itself. */
    val reportScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    var sync: SyncPlayHost? = null

    /** PLAY-60: this title's engine pick from the player menu, over Settings' choice until the viewing ends. */
    var engineOverride by mutableStateOf<app.pictureshow.core.playback.PlaybackEngineChoice?>(null)
        private set
    val engineChoice get() = engineOverride ?: localPreferences.tuning.engine
    val mpvAvailable get() = MpvAvailability.available

    /** The player menu's engine pick: reopens this viewing at its position with the new engine. */
    fun chooseEngine(choice: app.pictureshow.core.playback.PlaybackEngineChoice) {
        if (choice == engineChoice && !mpvFailed) return
        // Picking mpv again from the player is the viewer's retry after a fallback.
        mpvFailed = false
        engineOverride = choice
        controller?.routeChanged(byViewer = true)
    }

    /**
     * PLAY-61: mpv showed no picture for this viewing, so the rest of it plays on the built-in player and the player
     * says why ([engineFallbackNotice], once).
     */
    var mpvFailed by mutableStateOf(false)
        private set
    var engineFallbackNotice by mutableStateOf(false)

    /** PLAY-27: the conversion notice appears once per viewing, also across the mini player. */
    val conversionNotice = ConversionNoticeMemory()

    /** The pick the player menu shows: after a fallback this viewing is on the built-in player, so it offers mpv again. */
    val shownEngineChoice get() = if (mpvFailed) app.pictureshow.core.playback.PlaybackEngineChoice.Automatic else engineChoice

    fun engineFailed() {
        if (mpvFailed) return
        mpvFailed = true
        engineFallbackNotice = true
        controller?.routeChanged()
    }

    /** Whether the player offers the per-title switch: mpv loaded and this viewing is one it may play. */
    val engineSwitchable get() = !localCopy &&
        engineContext().copy(choice = app.pictureshow.core.playback.PlaybackEngineChoice.Mpv, mpvFailed = false).mpvEligible &&
        state.decision?.isLive != true

    fun engineContext() = app.pictureshow.core.playback.PlaybackEngineContext(
        choice = engineChoice,
        mpvAvailable = MpvAvailability.available,
        live = item.type == "TvChannel",
        offline = localCopy,
        syncPlay = sync?.participating == true,
        mpvFailed = mpvFailed
    )
    var onSyncEnded: ((PlayDecision) -> Boolean)? = null
    var localPreferences by mutableStateOf(PlaybackPreferences())
    val initialPositionMs get() = app.pictureshow.core.playback.PlaybackStartPosition.of(startMs, startOrigin, localPreferences.tuning)
    var network by mutableStateOf(PlaybackNetwork.Remote)
    private var qualitySelection by mutableStateOf(app.pictureshow.core.playback.PlaybackQualitySelection())
    var estimatedBandwidth: Long?
        get() = qualitySelection.estimatedBandwidth
        set(value) {
            qualitySelection = qualitySelection.copy(estimatedBandwidth = value)
        }
    val qualityOverrideMbps get() = qualitySelection.overrideMbps
    private var qualityGuard = BandwidthQualityGuard()
    private val convertedRate = ConvertedStreamRate()
    private var reducedStreamBitrate by mutableStateOf<Int?>(null)
    val effectiveSettings get() = localPreferences.deviceSettings(network, estimatedBandwidth, qualityOverrideMbps)
    val qualityLabel get() = app.pictureshow.core.playback.PlaybackQualityPresentation.choiceLabel(qualityOverrideMbps)
    private val configuredQualityBitrate get() = localPreferences.deviceSettings(network).maxStreamingBitrate
    val automaticQualityContext get() = app.pictureshow.core.playback.PlaybackQualityPresentation.automaticContext(
        network,
        configuredQualityBitrate
    )
    val adaptiveQualityNotice get() = app.pictureshow.core.playback.PlaybackQualityPresentation.reductionNotice(
        qualityOverrideMbps,
        effectiveSettings.maxStreamingBitrate,
        configuredQualityBitrate,
        reducedStreamBitrate ?: app.pictureshow.core.playback.PlaybackInformation.streamBitrate(state.decision)
    )

    /** From the moment automatic quality asks for a smaller stream until it plays: the picture is gone, so the wait says why. */
    var loweringQuality by mutableStateOf(false)
        private set

    /** What the wait before a picture says. */
    val preparingMessage: String get() = reachWait ?: when {
        state.reconnecting -> PLAYBACK_RECONNECTING
        // Bytes that stop coming look like a slow connection at first; only a server that answers makes it one.
        loweringQuality && reach == ServerReach.Answers -> tr("The connection is slow. Lowering the quality…")
        else -> tr("Preparing playback…")
    }

    /** What a wait says once it is longer than usual. */
    val slowMessage: String get() = reachWait ?: slowPlaybackMessage(state)

    fun prepared() {
        loweringQuality = false
    }

    /** PLAY-66: why nothing comes, looked up while the player waits; null when it doesn't or isn't known yet. */
    var reach by mutableStateOf<ServerReach?>(null)
        private set

    /** This wait has lasted long enough to call a server that answers slow. */
    private var waitedLong by mutableStateOf(false)

    /** A failure for want of the server is still being looked after. */
    private var watching by mutableStateOf(true)
    private var stalled by mutableStateOf(false)

    /** Which device this is, set by the presentation; see [CONVERSION_NOTICE_DEVICE]. */
    var device = CONVERSION_NOTICE_DEVICE
    var serverName: String? = null

    private fun reachText(failed: Boolean, watching: Boolean): String? = reach?.takeIf { it.lost || waitedLong }?.let {
        playbackReachText(it, failed, controller?.hasPlayed == true, watching, device, serverName)
    }

    /** Says that it is the server or the network, as soon as the player knows it. */
    val reachWait get() = reachText(failed = false, watching = !isLive).takeIf { setupError == null && state.error == null }

    private val errorText: String? get() = state.error?.let { own ->
        reachText(failed = true, watching = watching && retries)
            ?: if (state.unreached && reach == ServerReach.Answers) PLAYBACK_SERVER_SLOW else own
    }

    fun buffering(waiting: Boolean) {
        stalled = waiting
    }

    /** What the player waits for the server with, or null when it doesn't. A copy on this device never does. */
    internal val serverWait: ServerWait? get() = when {
        localCopy || setupError != null || exitRequested -> null
        state.error != null -> ServerWait.Failed
        state.reconnecting -> ServerWait.Reconnecting
        loweringQuality -> ServerWait.Lowering
        state.preparing -> ServerWait.Preparing
        stalled -> ServerWait.Stalled
        else -> null
    }

    /**
     * PLAY-66: while [wait] lasts, looks for the server and tells the viewer which of the three it is. One that was gone and
     * is back is asked at once, from the same place.
     */
    internal suspend fun watchServer(wait: ServerWait, look: suspend () -> ServerReach) {
        waitedLong = false
        watching = true
        if (wait == ServerWait.Preparing || wait == ServerWait.Stalled) delay(USUAL_WAIT_MS)
        val since = android.os.SystemClock.elapsedRealtime()
        // Counted from the first drop: a server that comes and goes doesn't start the half hour over each time.
        val first = lookingSince ?: since.also { lookingSince = it }
        var looks = 0
        var missed = 0
        while (true) {
            val before = reach
            val now = look()
            looks++
            missed = if (now.lost) missed + 1 else 0
            val clock = android.os.SystemClock.elapsedRealtime()
            val waited = clock - since
            // One look that failed can be a busy server.
            if (now != ServerReach.Unreachable || missed > 1 || wait == ServerWait.Failed || wait == ServerWait.Reconnecting) {
                // Not shown: a log line.
                if (now != before) PlaybackDiagnostics.write("server-reach item=${item.id} reach=$now wait=$wait")
                reach = now
                if (now.lost) {
                    when (wait) {
                        // What was measured was the connection going, not its speed.
                        ServerWait.Lowering -> {
                            loweringQuality = false
                            resetAutomaticQuality()
                        }
                        ServerWait.Stalled -> if (controller?.hasPlayed == true) controller?.failed(false, reason = CONNECTION_LOST)
                        else -> Unit
                    }
                } else if (before?.lost == true) {
                    sendKeptPlaces()
                    if (wait == ServerWait.Failed && retries) controller?.retry(asLeft = true)
                    if (wait == ServerWait.Reconnecting) controller?.serverBack()
                }
            }
            if (waited >= LONG_WAIT_MS) waitedLong = true
            val next = PlaybackReconnect.lookMs(looks, clock - first, network = now != ServerReach.NoNetwork)
            if (next == null) {
                lookAfresh()
                watching = false
                return
            }
            delay(next)
        }
    }

    private var lookingSince: Long? = null

    /** The next wait gets its whole half hour: playback went on, the viewer asked again, or came back to the app. */
    fun lookAfresh() {
        lookingSince = null
    }

    fun forgetReach() {
        lookAfresh()
        reach = null
        waitedLong = false
    }

    /** PLAY-26: a paused viewer's reads say nothing about the connection; the next sample starts a fresh baseline. */
    fun interruptQualitySamples() {
        qualityGuard.interrupt()
        convertedRate.reset()
    }

    /** Asked once [network] is the new one and automatic quality has started over, so the cap is the new network's own. */
    fun keepsStreamOnNetworkChange(): Boolean = app.pictureshow.core.playback.PlaybackNetworkPolicy.keepsStream(
        original = state.decision?.method.let { it != null && it != app.pictureshow.core.playback.PlayMethod.Transcode },
        streamBitrate = app.pictureshow.core.playback.PlaybackInformation.streamBitrate(state.decision),
        cap = effectiveSettings.maxStreamingBitrate
    ).also {
        // Not shown: a log line.
        if (it) PlaybackDiagnostics.write("network-keep network=${network.name} cap=${effectiveSettings.maxStreamingBitrate}")
    }

    fun resetAutomaticQuality() {
        estimatedBandwidth = null
        reducedStreamBitrate = null
        qualityGuard = BandwidthQualityGuard()
    }
    val creditsCountdown get() = localPreferences.tuning.postCredits == PostCredits.NextEpisode

    /** Keep post-credits scenes by waiting for the actual end, even when an outro marker exists. */
    fun nextTriggerMs(): Long? = playbackNextTriggerMs(duration, segments, creditsCountdown)

    /** PLAY-17: the next card comes with the credits, quietly, and counts from [nextTriggerMs] on. */
    fun nextCard(): app.pictureshow.core.NextCard =
        app.pictureshow.core.nextCard(position, duration, segments, creditsCountdown, nextPutAway)

    /** A deliberate choice belongs to this viewing. Auto starts fresh at the configured network limit. */
    fun setQualityOverride(mbps: Int?) {
        val selected = qualitySelection.choose(mbps)
        val changed = selected != qualitySelection
        qualitySelection = selected
        reducedStreamBitrate = null
        qualityGuard = BandwidthQualityGuard()
        if (changed) controller?.routeChanged(byViewer = true)
    }
    fun bandwidthSample(
        estimate: Long,
        bytes: Long,
        nowMs: Long,
        bufferedPositionMs: Long? = null,
        positionMs: Long = 0,
        speed: Float = 1f
    ) {
        if (!localPreferences.tuning.autoAdjustQuality || qualityOverrideMbps != null || atEnd) return
        if (state.preparing) {
            interruptQualitySamples()
            return
        }
        val streamBitrate = app.pictureshow.core.playback.PlaybackInformation.streamBitrate(state.decision)
            ?: bufferedPositionMs?.let { convertedRate.sample(state.decision, bytes, it, positionMs, nowMs, speed) }
        val lower = qualityGuard.reduction(
            effectiveSettings.maxStreamingBitrate,
            estimate,
            bytes,
            nowMs,
            bufferedPositionMs,
            positionMs,
            speed
        ) { proposed ->
            val proposedCap = localPreferences.tuning.bitrate(localPreferences.bitrateMbps, network, proposed)
            app.pictureshow.core.playback.PlaybackNetworkPolicy.reroutes(proposedCap, proposed, streamBitrate).also {
                if (!it) {
                    PlaybackDiagnostics.write(
                        // Not shown: a log line.
                        "quality-keep estimate=$proposed stream=$streamBitrate cap=$proposedCap network=${network.name}"
                    )
                }
            }
        } ?: return
        reducedStreamBitrate = streamBitrate
        estimatedBandwidth = lower
        loweringQuality = true
        PlaybackDiagnostics.write(
            // Not shown: a log line.
            "quality-adjust cap=${effectiveSettings.maxStreamingBitrate} estimate=$lower stream=$streamBitrate network=${network.name}"
        )
        controller?.routeChanged()
    }
    var subtitleDelayMs by mutableIntStateOf(0)
    private var heldSubtitleDelay: Job? = null

    /**
     * PLAY-11. A press moves the captions at once. Each change makes the player read them again, so while a button is
     * [held] they follow when it's let go, and the picture plays on undisturbed.
     */
    fun adjustSubtitleDelay(milliseconds: Int, held: Boolean = false) {
        subtitleDelayMs = milliseconds
        heldSubtitleDelay?.cancel()
        heldSubtitleDelay = null
        if (held) {
            heldSubtitleDelay = reportScope.launch {
                delay(app.pictureshow.core.playback.SubtitleTiming.HELD_EVERY_MS * 3)
                output.setSubtitleDelayMs(milliseconds)
            }
        } else {
            output.setSubtitleDelayMs(milliseconds)
        }
    }

    /** SET-25: one press of Back or Forward, whichever button, key or tap asks. */
    val skipBackMs: Long get() = localPreferences.tuning.skipBackMs
    val skipForwardMs: Long get() = localPreferences.tuning.skipForwardMs

    var audioDelayMs by mutableIntStateOf(0)

    /** PLAY-64: for this viewing, like the subtitles' delay. It moves without a restart, so a held button needs no wait. */
    fun adjustAudioDelay(milliseconds: Int) {
        audioDelayMs = milliseconds
        output.setAudioDelayMs(milliseconds)
    }
    var probe by mutableStateOf<DeviceCapabilityProbe?>(null)
    var controller by mutableStateOf<PlaybackSession?>(null)
    var setupError by mutableStateOf<String?>(null)
    var position by mutableLongStateOf(startMs)
    var duration by mutableLongStateOf(0)
    val isLive get() = item.type == "TvChannel" || state.decision?.isLive == true
    var liveWindow by mutableStateOf<app.pictureshow.core.playback.ObservedLiveWindow?>(null)
    var liveChannel by mutableStateOf<app.pictureshow.core.livetv.LiveChannel?>(null)
    var liveNowMillis by mutableLongStateOf(System.currentTimeMillis())
    val liveProgram get() = app.pictureshow.core.playback.livePlayerProgram(liveChannel, liveNowMillis)
    var liveBufferExpired by mutableStateOf(false)
    val liveCanTimeShift get() = liveWindow?.canTimeShift == true
    fun goLive() {
        if (!isLive || !output.foreground.value) return
        output.goLive()
        liveBufferExpired = output.liveBufferExpired
        pendingSeek = null
        seekPreview = null
        onSeekShown()
    }
    var metadata by mutableStateOf(item)
    var segments by mutableStateOf(emptyList<MediaSegment>())
    internal var nextLookup by mutableStateOf<EpisodeLookup?>(null)

    /** What the server said, before a local viewing's download rule: asked again at the end, because a season may still be downloading. */
    internal var nextAnswer: ClientResult<MediaItem?>? = null
    var nextRetry by mutableIntStateOf(0)

    /** A title queued from a controller goes first. With no controller this is always null, and nothing below changes. */
    var remoteNext by mutableStateOf<MediaItem?>(null)
    var remoteNextResolving by mutableStateOf(false)
    var extras by mutableStateOf<PlaybackExtrasClient?>(null)
    var tiles by mutableStateOf<TrickplayCache?>(null)
    var preferredSubtitleLanguage by mutableStateOf<String?>(null)
    var preferredAudioLanguage by mutableStateOf<String?>(null)

    /** Keeps a change for the next viewing on this device; set by the effects, which own the store. */
    var keepPreferences: ((PlaybackPreferences) -> PlaybackPreferences) -> Unit = {}

    /** PLAY-35: applies at once to this player and is kept for the next viewing on this device. */
    fun chooseDialogueBoost(mode: app.pictureshow.core.playback.DialogueBoostMode) {
        val change = { it: PlaybackPreferences -> it.copy(tuning = it.tuning.copy(dialogueBoost = mode)) }
        localPreferences = change(localPreferences)
        output.setDialogueBoost(mode)
        // Not shown: a log line.
        PlaybackDiagnostics.write("dialogue-boost mode=$mode encoded=${output.speed.value.encodedAudio}")
        keepPreferences(change)
    }

    /** PLAY-06: when this title ends at [speed], from where it is now; null when live, over or of unknown length. */
    fun endsAtEpochMs(speed: Float): Long? = if (isLive || ended) {
        null
    } else {
        app.pictureshow.core.playback.SeekSteps.endsAtEpochMs(System.currentTimeMillis(), position, duration, speed.toDouble())
    }

    /** PLAY-34: the sleep timer fired; the screen may sleep even at an end where the player still wants to play. */
    var asleep by mutableStateOf(false)
    var nextCancelled by mutableStateOf(false)

    /** The viewer sent the quiet card away; it comes back with the countdown. */
    var nextPutAway by mutableStateOf(false)
    var ended by mutableStateOf(false)
    var switching by mutableStateOf(false)

    /** Stop was committed before backgrounding: the viewing is done, but only a deliberate Next or Play opens this. */
    var deferredNext by mutableStateOf<MediaItem?>(null)
    var advanceReported by mutableStateOf(false)
    var exitRequested by mutableStateOf(false)
    var stateSource by mutableStateOf<androidx.compose.runtime.State<PlaybackState>>(mutableStateOf(PlaybackState()))
    var playerSource by mutableStateOf<androidx.compose.runtime.State<Player?>>(mutableStateOf(null))

    /** Both are scoped to one decoder; [rememberPlaybackHostState] replaces them when the player changes. */
    internal var seekPreviewSource by mutableStateOf<MutableState<Long?>>(mutableStateOf(null))
    internal var pendingSeekSource by mutableStateOf<MutableState<Long?>>(mutableStateOf(null))
    internal var pendingSeekFeedbackSource by mutableStateOf<MutableState<Boolean>>(mutableStateOf(true))
    internal var pendingSeekSyncSource by mutableStateOf<MutableState<Boolean>>(mutableStateOf(false))
    private var pendingSeekSync: Boolean
        get() = pendingSeekSyncSource.value
        set(value) {
            pendingSeekSyncSource.value = value
        }
    private var pendingSeekFeedback: Boolean
        get() = pendingSeekFeedbackSource.value
        set(value) {
            pendingSeekFeedbackSource.value = value
        }
    var seekPreview: Long?
        get() = seekPreviewSource.value
        set(value) {
            seekPreviewSource.value = value
        }

    /** Native HLS replacements can exist before their manifest advertises seeking; keep the intent until then. */
    var pendingSeek: Long?
        get() = pendingSeekSource.value
        set(value) {
            pendingSeekSource.value = value
        }

    /** Panels close before any exit. */
    var onFinishing: () -> Unit = {}

    /** Once the next item is really on its way, not when asking was refused. */
    var onAdvancing: () -> Unit = {}

    /** A seek reveals the controls with its new position. */
    var onSeekShown: () -> Unit = {}

    /** A viewer pause reveals controls; a server barrier or alignment pause does not. */
    var onViewerPauseShown: () -> Unit = {}

    /** Remote viewers use the same request-before-output and feedback path as hardware media keys. */
    fun pauseFromRemote() {
        if (!output.interceptSync("pause", null)) player?.pause()
    }

    /** Before the output learns the activity stopped. */
    var onStopped: () -> Unit = {}
    val state get() = stateSource.value
    val player get() = playerSource.value
    val error get() = setupError ?: errorText

    /** The failure's Try again (PLAY-66); a channel is tuned again from the channels. */
    val retries get() = setupError == null && state.error != null && !isLive && !exitRequested

    fun retry() {
        lookAfresh()
        if (retries) controller?.retry()
    }

    /** A wait the viewer can end by asking again: a slow start, a stalled picture, a server that went away. */
    val startsOver get() = error == null && !isLive && !exitRequested && (state.reconnecting || state.bufferingSlow)

    /** Counts Try again, so the wait after it is a new one. */
    var attempt by mutableIntStateOf(0)
        private set

    fun tryAgain() {
        if (!retries && !startsOver) return
        attempt++
        when {
            retries -> retry()
            state.reconnecting -> controller?.askNow()
            else -> controller?.startOver()
        }
    }
    val nextEpisode get() = remoteNext ?: (nextLookup?.result as? ClientResult.Success)?.value
    val findingNext get() = ended && (nextLookup == null || nextLookup?.result is ClientResult.Failure)

    /** This viewing is over, though the player may wait here for the viewer: with a screen reader on, or after a trip away. */
    val atEnd get() = ended || deferredNext != null

    /** PLAY-17: a film or a series' last episode played to its end; set by the effects, which own the catalog. */
    var onFinishedToEnd: () -> Unit = {}

    fun finish(next: MediaItem? = null, reason: String = "next-episode") {
        if (next == null && reason == "natural-end" && sync?.participating != true && !exitRequested) onFinishedToEnd()
        if (next != null && sync?.transport("next") == true) return
        if (next == null && sync?.participating == true) {
            // SYN-08: closing the player keeps this viewer in its group; only explicit Leave removes it.
            sync?.closeViewing(syncCloseReason(reason))
        }
        onFinishing()
        if (!exitRequested && !switching) {
            PlaybackDiagnostics.write(PlaybackDiagnostics.line(state.decision, "exit-request", "itemId=${item.id} reason=$reason"))
        }
        if (next == null) {
            if (exitRequested) return
            exitRequested = true
            if (advanceReported) onExit() else finishPlayback(controller, onExit)
            return
        }
        if (switching || exitRequested || !output.foreground.value) return
        switching = true
        onAdvancing()
        if (advanceReported) {
            onNext(next)
            return
        }
        val generation = output.stopGeneration
        fun mayAdvance() = !exitRequested && output.foreground.value && output.stopGeneration == generation
        // PLAY-18: Next before the card's window is an ordinary stop at the real position; the server decides played.
        val completes = app.pictureshow.core.nextAdvanceCompletes(
            output.position().milliseconds,
            app.pictureshow.core.nextCompletesFromMs(duration, segments, creditsCountdown),
            atEnd
        )
        // Not shown: a log line.
        PlaybackDiagnostics.write("continuation-advance item=${item.id} reason=$reason completes=$completes")
        controller?.closeForNext(::mayAdvance, completes) {
            advanceReported = true
            if (!exitRequested) {
                if (mayAdvance()) {
                    onNext(next)
                } else {
                    // Stop was already committed before backgrounding. Keep the completed
                    // destination; only a deliberate Next/Play may open its successor.
                    position = output.position().milliseconds
                    deferredNext = next
                    switching = false
                    // Not shown: a log line.
                    PlaybackDiagnostics.write("continuation-deferred positionMs=$position")
                }
            }
        } ?: onExit()
    }

    /** The viewer turned down what comes next, so the end of this title leaves the player. */
    fun cancelNext() {
        // Not shown: a log line.
        PlaybackDiagnostics.write("continuation-cancel item=${item.id}")
        nextCancelled = true
        deferredNext = null
        if (advanceReported) finish(reason = "natural-end")
    }

    /** The offline handoff's exit: this session ends and something other than the usual back navigation follows. */
    fun closeForStream(next: () -> Unit) {
        if (exitRequested) return
        PlaybackDiagnostics.write(PlaybackDiagnostics.line(state.decision, "exit-request", "itemId=${item.id} reason=offline-handoff"))
        exitRequested = true
        if (advanceReported) next() else finishPlayback(controller, next)
    }

    fun applyPendingSeek() {
        val active = player ?: return
        val requested = pendingSeek ?: return
        if (isLive && (liveBufferExpired || liveWindow?.contains(requested) != true)) {
            pendingSeek = null
            return
        }
        if (!active.isCommandAvailable(Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM)) return
        val limit = active.duration.takeIf { it != C.TIME_UNSET && it > 0 } ?: Long.MAX_VALUE
        val target = requested.coerceIn(0, limit)
        // Clear before seekTo: its synchronous callbacks can update available commands.
        val feedback = pendingSeekFeedback
        val bypassSync = pendingSeekSync
        pendingSeekSync = false
        pendingSeek = null
        pendingSeekFeedback = true
        if (bypassSync) output.applySync { active.seekTo(target) } else active.seekTo(target)
        position = target
        seekPreview = app.pictureshow.core.playback.SeekSteps.preview(seekPreview, target, feedback)
    }

    /** A relative step, accumulating against the last intended target (PLAY-07). */
    fun seek(delta: Long) {
        if (isLive && (!liveCanTimeShift || liveBufferExpired)) return
        if (sync?.transport("seek", (position + delta).coerceIn(0, duration.coerceAtLeast(0))) == true) return
        val serverTarget = controller?.stepSeek(delta)
        if (serverTarget != null) {
            position = serverTarget
            seekPreview = serverTarget
        } else {
            val active = player ?: return
            val limit = active.duration.takeIf { it != C.TIME_UNSET && it > 0 } ?: Long.MAX_VALUE
            val target = ((pendingSeek ?: seekPreview ?: active.currentPosition) + delta).coerceIn(0, limit)
            pendingSeek = target
            pendingSeekFeedback = true
            pendingSeekSync = false
            position = target
            seekPreview = target
            applyPendingSeek()
        }
        onSeekShown()
    }

    /** An absolute target: a scrub, a chapter or a controller's seek. */
    fun seekTo(targetMs: Long, revealControls: Boolean = true) {
        if (isLive && (liveBufferExpired || liveWindow?.contains(targetMs) != true)) return
        if (sync?.transport("seek", targetMs) == true) return
        seekToLocal(targetMs, revealControls)
    }

    fun seekToLocal(targetMs: Long, revealControls: Boolean = true, bypassSync: Boolean = false) {
        if (isLive && (liveBufferExpired || liveWindow?.contains(targetMs) != true)) return
        val current = state.decision
        if (current != null &&
            app.pictureshow.core.playback.TranscodeSeek.required(current) &&
            controller?.seek(targetMs, current) == true
        ) {
            position = targetMs
            seekPreview = app.pictureshow.core.playback.SeekSteps.preview(seekPreview, targetMs, revealControls)
        } else {
            pendingSeek = targetMs
            pendingSeekFeedback = revealControls
            pendingSeekSync = bypassSync
            position = targetMs
            seekPreview = app.pictureshow.core.playback.SeekSteps.preview(seekPreview, targetMs, revealControls)
            applyPendingSeek()
        }
        if (revealControls) onSeekShown()
    }
}

/** The host's state, without its effects: a presentation calls [PlaybackHostEffects] where its own effects need it. */
@Composable
internal fun rememberPlaybackHostState(
    account: Account,
    item: MediaItem,
    startMs: Long,
    onNext: (MediaItem) -> Unit,
    onExit: () -> Unit,
    providedOutput: Media3PlaybackOutput? = null,
    remote: RemoteTargetHost? = null
): PlaybackHostState {
    val context = LocalContext.current
    val offline = LocalOfflinePlayback.current
    val output = remember {
        providedOutput ?: offline?.output(context, account.server, item.name)
            ?: Media3PlaybackOutput(context, account.server, item.name)
    }
    val latestNext by rememberUpdatedState(onNext)
    val latestExit by rememberUpdatedState(onExit)
    val startOrigin = LocalPlaybackStartOrigin.current
    val host = remember {
        PlaybackHostState(item, startMs, output, { latestNext(it) }, { latestExit() }, remote, startOrigin, localCopy = offline != null)
    }
    val emptyState = remember { MutableStateFlow(PlaybackState()) }
    host.serverName = account.server.name
    host.stateSource = (host.controller?.state ?: emptyState).collectAsState()
    host.playerSource = output.player.collectAsState()
    val player = host.player
    host.seekPreviewSource = remember(player) { mutableStateOf(null) }
    host.pendingSeekSource = remember(player) { mutableStateOf(null) }
    host.pendingSeekFeedbackSource = remember(player) { mutableStateOf(true) }
    host.pendingSeekSyncSource = remember(player) { mutableStateOf(false) }
    return host
}

/** A presentation with no effects of its own to order around the session's. */
@Composable
internal fun rememberPlaybackHost(
    account: Account,
    item: MediaItem,
    startMs: Long,
    catalog: CatalogSession,
    onNext: (MediaItem) -> Unit,
    onExit: () -> Unit,
    providedOutput: Media3PlaybackOutput? = null,
    remote: RemoteTargetHost? = null
): PlaybackHostState {
    val host = rememberPlaybackHostState(account, item, startMs, onNext, onExit, providedOutput, remote)
    host.device = thisDevice(touch = true)
    val paused by host.output.pauseIntent.collectAsState()
    PlaybackHostEffects(host, account, catalog, paused)
    return host
}

@Composable
private fun RemoteTargetBinding(
    host: PlaybackHostState,
    remote: RemoteTargetHost,
    account: Account,
    catalog: CatalogSession,
    paused: Boolean
) {
    LaunchedEffect(remote.queueRevision, catalog) {
        host.remoteNextResolving = remote.upcoming != null
        host.remoteNext = remote.upcoming?.let { id ->
            (resolvePlaybackEntry(PlaybackEntry(id), account, catalog) as? ResolvedPlaybackEntry.Open)?.item
        }
        host.remoteNextResolving = false
    }
    val remotePlayer = remember { Any() }
    val remoteBridge = remember(host) {
        object : RemotePlayerBridge {
            override fun pause() {
                host.pauseFromRemote()
            }
            override fun unpause() {
                if (host.sync?.transport("play") != true) host.player?.play()
            }
            override fun report() {
                host.controller?.progress()
            }
            override fun seekTo(positionMs: Long) = host.seekTo(positionMs)
            override fun stop() {
                if (host.sync?.transport("stop") != true) host.finish(reason = "remote-stop")
            }
            override fun next(item: String?) {
                if (host.sync?.transport("next") == true) return
                if (item == null) {
                    host.nextEpisode?.let { host.finish(it, reason = "remote-next") }
                    return
                }
                host.reportScope.launch {
                    (resolvePlaybackEntry(PlaybackEntry(item), account, catalog) as? ResolvedPlaybackEntry.Open)?.let {
                        host.finish(it.item, reason = "remote-next")
                    }
                }
            }
            override fun previous(): Boolean = host.sync?.transport("previous") == true
            override fun audio(index: Int) {
                val streams = host.state.decision?.mediaSource?.mediaStreams.orEmpty()
                if (streams.any { it.type == MediaStreamType.Audio && it.index == index }) {
                    host.controller?.select(MediaStreamType.Audio, index)
                }
            }
            override fun subtitle(index: Int) {
                val streams = host.state.decision?.mediaSource?.mediaStreams.orEmpty()
                if (index == -1 || streams.any { it.type == MediaStreamType.Subtitle && it.index == index }) {
                    host.controller?.select(MediaStreamType.Subtitle, index)
                }
            }
        }
    }
    // Once per mount: a title being replaced may still recompose, and must not take the target back from its successor.
    DisposableEffect(remote, remoteBridge) {
        remote.setPlayer(remotePlayer, remoteBridge)
        onDispose { remote.clearPlayer(remotePlayer) }
    }
    with(host) {
        val remoteReady = !exitRequested && !switching && state.decision != null && !state.preparing && player != null && duration > 0
        LaunchedEffect(item.id, remoteReady, paused, duration, position) {
            remote.report(
                remotePlayer,
                app.pictureshow.core.control.RemoteViewing(
                    item = item.id,
                    ready = remoteReady,
                    durationTicks = duration * 10_000,
                    ticks = position * 10_000,
                    paused = paused,
                    canSeek = duration > 0
                )
            )
        }
    }
}

/** Starts and ends the viewing. [paused] is the presentation's view of playback intent, reported to a controller. */
@Composable
internal fun PlaybackHostEffects(host: PlaybackHostState, account: Account, catalog: CatalogSession, paused: Boolean) {
    val context = LocalContext.current
    val view = LocalView.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val http: HttpClient = koinInject()
    val identity: DeviceIdentityStore = koinInject()
    val preferences: PlaybackPreferencesStore = koinInject()
    // Outlives the sheet it is picked in: closing the player right after a choice must not lose it.
    SideEffect { host.keepPreferences = { change -> host.reportScope.launch { preferences.update(change) } } }
    val offline = LocalOfflinePlayback.current
    val list = LocalPlayingList.current
    val handoff = LocalOfflineHandoff.current?.takeIf { it.itemId == host.item.id }
    val output = host.output
    val foreground by output.foreground.collectAsState()
    val pauseIntent by output.pauseIntent.collectAsState()
    SyncPlaybackBinding(host)
    host.remote?.let { RemoteTargetBinding(host, it, account, catalog, paused) }
    DisposableEffect(host) {
        // A remote's or a headset's Next key does what the player's Next button does.
        val next = { host.nextEpisode?.let { host.finish(it, reason = "next-key") } ?: Unit }
        PlaybackMediaSession.onNext = next
        onDispose { if (PlaybackMediaSession.onNext === next) PlaybackMediaSession.onNext = null }
    }
    DisposableEffect(host, catalog) {
        // A new viewing ends any earlier finished line; this one's end sets its own.
        catalog.clearFinished()
        host.onFinishedToEnd = { catalog.playbackFinished(host.item) }
        onDispose { host.onFinishedToEnd = {} }
    }
    if (host.item.type == "TvChannel" && offline == null) {
        LaunchedEffect(host, account, foreground) {
            if (!foreground) return@LaunchedEffect
            val client = app.pictureshow.core.livetv.LiveTvClient(
                http,
                ClientIdentity(deviceDisplayName(context), account.deviceId ?: identity.getOrCreate(), BuildConfig.VERSION_NAME)
            )
            while (true) {
                host.liveChannel = loadPlayerLiveChannel(client, account, host.item.id, System.currentTimeMillis())
                val end = app.pictureshow.core.livetv.liveInstant(host.liveChannel?.currentProgram?.endDate)
                val untilBoundary = end?.minus(System.currentTimeMillis())?.plus(25)?.coerceAtLeast(1_000) ?: 60_000
                delay(minOf(60_000, untilBoundary))
            }
        }
    }

    AndroidFrameRateMatch(host.player, host.localPreferences.tuning.matchFrameRate)
    LaunchedEffect(paused, pauseIntent) {
        if (paused || pauseIntent) host.interruptQualitySamples()
    }
    LaunchedEffect(host.state.preparing) {
        if (!host.state.preparing) host.prepared()
    }
    with(host) {
        DisposableEffect(player) {
            val active = player
            val listener = object : Player.Listener {
                override fun onAvailableCommandsChanged(availableCommands: Player.Commands) = applyPendingSeek()
                override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                    if (!playWhenReady) interruptQualitySamples()
                }
            }
            active?.addListener(listener)
            applyPendingSeek()
            onDispose { active?.removeListener(listener) }
        }
        LaunchedEffect(Unit) {
            // PLAY-62: read the server's position beside the setup below, not before it. A download handed off to
            // streaming keeps its exact position: the viewer was just watching it here.
            // A stop the server hasn't taken is offered to it first, since what it holds until then is older.
            val keptMs = if (!looksForKeptPlace(item, startOrigin, startMs) || localCopy || handoff != null || isLive) {
                null
            } else if (catalog.stopIsOnItsWay(item.id)) {
                catalog.unsavedStopMs(item.id)
            } else {
                keptStartMs(account, item.id).also { if (it == null) catalog.stopSettled(item.id) }
            }
            var onServer = item.userData
            val freshStart = async {
                freshStartPositionMs(account, catalog, item, startMs, startOrigin, localCopy || handoff != null) { onServer = it }
            }
            try {
                val chosenLoad = if (offline == null && handoff == null && !localCopy && item.type in PLAY_CHOICE_TYPES) {
                    async {
                        chosenOpening(
                            account,
                            catalog,
                            item,
                            preferences.choices,
                            startMs,
                            resumes = startOrigin == PlaybackStartOrigin.SavedResume
                        ) { opensWith(context, http, clientIdentity(context, account, identity), account, it, preferences)?.id }
                    }
                } else {
                    null
                }
                localPreferences = preferences.read()
                network = playbackNetwork(context, account.server.url)
                output.passthroughEnabled = localPreferences.passthrough && !localPreferences.tuning.downmix
                output.matchFrameRate = localPreferences.tuning.matchFrameRate
                output.disabledPassthrough = localPreferences.tuning.disabledPassthrough
                output.mpvSubtitles = localPreferences.appearance
                output.skipBackMs = skipBackMs
                output.skipForwardMs = skipForwardMs
                output.tuning = localPreferences.tuning
                // PLAY-35: live TV has no row to see or change it by, so it plays as broadcast.
                output.setDialogueBoost(
                    if (isLive) app.pictureshow.core.playback.DialogueBoostMode.Off else localPreferences.tuning.dialogueBoost
                )
                // SET-27: live TV can't run faster than it's broadcast, and a group keeps one speed.
                if (!isLive && sync?.participating != true) output.startSpeed(localPreferences.tuning.normalized().defaultSpeed)
                val activeProbe = DeviceCapabilityProbe(context, effectiveSettings)
                probe = activeProbe
                val clientIdentity =
                    ClientIdentity(
                        deviceDisplayName(context),
                        account.deviceId?.takeIf(String::isNotBlank) ?: identity.getOrCreate(),
                        BuildConfig.VERSION_NAME
                    )
                val client = PlaybackClient(http, clientIdentity)
                val extrasClient = PlaybackExtrasClient(http, clientIdentity) { message -> Log.i("NextEpisode", message) }
                extras = extrasClient
                tiles = TrickplayCache(http, account, clientIdentity, item.id)
                val captionsEnabled =
                    offline == null && (context.getSystemService(Context.CAPTIONING_SERVICE) as? CaptioningManager)?.isEnabled == true
                val configuration = if (captionsEnabled) {
                    (UserConfigurationClient(http, clientIdentity).configuration(account) as? ClientResult.Success)?.value
                } else {
                    null
                }
                val configurationLoad: Deferred<UserConfiguration?>? = when {
                    configuration != null -> CompletableDeferred(configuration)
                    offline == null -> reportScope.async {
                        (UserConfigurationClient(http, clientIdentity).configuration(account) as? ClientResult.Success)?.value
                    }
                    else -> null
                }
                if (configuration != null) {
                    preferredSubtitleLanguage = configuration.subtitleLanguage.takeIf(String::isNotBlank)
                    preferredAudioLanguage = configuration.audioLanguage.takeIf(String::isNotBlank)
                } else if (configurationLoad != null) {
                    reportScope.launch {
                        val loaded = configurationLoad.await()
                        if (loaded != null) {
                            withContext(Dispatchers.Main.immediate) {
                                preferredSubtitleLanguage = loaded.subtitleLanguage.takeIf(String::isNotBlank)
                                preferredAudioLanguage = loaded.audioLanguage.takeIf(String::isNotBlank)
                            }
                        }
                    }
                }
                val captionLanguage = captionSubtitleLanguage(captionsEnabled, configuration, Locale.getDefault().toLanguageTag())
                // PLAY-31: read the series' latest played episode beside the first PlaybackInfo, not before it.
                val carrySeries = item.seriesId?.takeIf { it.isNotBlank() && item.type == "Episode" && handoff == null }
                val recentEpisodes = if (carrySeries != null && configurationLoad != null) {
                    reportScope.async { extrasClient.recentlyPlayedEpisodes(account, carrySeries) }
                } else {
                    null
                }
                val trackCarry: (suspend (MediaSourceInfo, Int, Int) -> TrackCarry.Choice?)? =
                    if (recentEpisodes == null || configurationLoad == null) {
                        null
                    } else {
                        { target, audio, subtitle ->
                            seriesTrackCarry(item.id, recentEpisodes, configurationLoad, target, audio, subtitle)
                        }
                    }
                val report = Any()
                var chosen: ChosenOpening? = null
                val capabilityChanges = PlaybackCapabilityChanges { controller?.routeChanged() }
                val localOwner = LocalVideoOwnerAdapter(
                    app.pictureshow.core.control.ViewingIdentity(
                        account.server.id,
                        account.user.id,
                        clientIdentity.deviceId,
                        java.util.UUID.randomUUID().toString(),
                        0
                    ),
                    offline?.gateway?.let { local ->
                        capabilityTrackedGateway(local, { activeProbe.capture().revision }, capabilityChanges)
                    } ?: ServerPlaybackGateway(client, account, item.id, {
                        val settings = effectiveSettings
                        capabilityChanges.negotiating()
                        val snapshot = activeProbe.capture()
                        capabilityChanges.prepared(snapshot.revision)
                        snapshot.capabilities.copy(settings = settings)
                    }, captionLanguage, { engineContext() }, PlaybackDiagnostics::write) {
                        catalog.completePlayback(account, item.id, report)
                    }.let { server ->
                        handoff?.gateway?.invoke(server) ?: offlineAwareGateway(context, account, item.id, identity, server)
                    },
                    MetadataPlaybackOutput(output) { playbackMetadata(metadata) },
                    item.id
                ) { reason ->
                    // Not shown: a log line.
                    PlaybackDiagnostics.write("owner-report suppressed reason=$reason")
                }
                fun recorded(positionTicks: Long, naturalEnd: Boolean = false) = app.pictureshow.core.reportedStop(
                    positionTicks.coerceAtLeast(0),
                    item.runTimeTicks,
                    naturalEnd,
                    video = item.type in REPORTED_STOP_VIDEO_TYPES
                )
                val session = PlaybackSession(
                    // A download keeps its own record.
                    if (offline != null) {
                        localOwner.playbackGateway
                    } else {
                        stopKeepingGateway(
                            account,
                            item,
                            localOwner.playbackGateway,
                            ::recorded,
                            { catalog.stopSettled(item.id) },
                            fromDownload = handoff != null,
                            onServer = { onServer }
                        ) { startMs }
                    },
                    localOwner.playbackOutput,
                    reportScope,
                    Locale.getDefault().language,
                    // A download's stop lands in the local outbox, not on the server: the page keeps showing it.
                    onFinished = { landed -> catalog.refresh(item.id, report, acknowledged = landed && offline == null) },
                    onCompletionPending = { stoppedMs, naturalEnd ->
                        catalog.playbackPending(
                            item.id,
                            report,
                            setOfNotNull(item.seriesId, item.seasonId),
                            stoppedMs?.takeIf { item.type != "TvChannel" }?.let { ms ->
                                recorded(ms * 10_000, naturalEnd)
                            }
                        )
                    },
                    onCleanupDone = {
                        localOwner.cleanupDone()
                        reportScope.cancel()
                    },
                    diagnostic = PlaybackDiagnostics::write,
                    allowLiveCompletion = item.type != "TvChannel",
                    trackCarry = trackCarry,
                    // A title with a choice of its own follows what the viewer changes while watching it.
                    onPicked = { now ->
                        chosen?.saved?.let { before ->
                            // The viewing may be closing, and its scope with it.
                            reportScope.launch {
                                withContext(NonCancellable) {
                                    preferences.choices.save(account, item.id, now.copy(versionPicked = before.versionPicked))
                                }
                            }
                        }
                    }
                )
                controller = session
                output.onStop = { if (sync?.transport("stop") != true) finish(reason = "system-stop") }
                output.onSeek = { target, source -> session.seek(target, source) }
                output.onReady = { source, position, target -> session.ready(source, position, target) }
                output.onMoved = { session.moved(it) }
                output.onBuffering = { waiting, source ->
                    host.buffering(waiting)
                    session.buffering(waiting, source)
                }
                output.onProgress = { session.progress(it) }
                output.onFailure = { retry, source -> session.failed(retry, source) }
                output.onConnectionLost = { retry, source, cut ->
                    session.failed(retry, source, if (cut) CONNECTION_CUT else CONNECTION_LOST)
                }
                output.onEngineStalled = { action ->
                    if (action == app.pictureshow.core.playback.FirstFrameAction.Platform) engineFailed() else controller?.routeChanged()
                }
                output.onAudioFailure = { source, local -> session.audioFailed(source, local) }
                output.onEnded = ended@{ source ->
                    if (sync?.participating == true) {
                        if (onSyncEnded?.invoke(source) != false) return@ended
                        finish(reason = "natural-end")
                        return@ended
                    }
                    if (!output.foreground.value || output.pauseIntent.value) return@ended
                    val finalPosition = output.position().milliseconds
                    val finalDuration = output.player.value?.duration?.takeIf { it > 0 } ?: duration
                    if (session.ended(source)) {
                        position = finalPosition
                        duration = finalDuration
                        PlaybackDiagnostics.write(
                            // Not shown: a log line.
                            "continuation item=${item.id} lookup=${when (val result = nextLookup?.result) {
                                null -> "pending"
                                is ClientResult.Failure -> "failed"
                                is ClientResult.Success -> result.value?.id ?: "none"
                            }} cancelled=$nextCancelled"
                        )
                        ended = true
                    }
                }
                output.onBandwidthEstimate = { estimate, bytes ->
                    val active = output.player.value
                    if (active != null && !active.playWhenReady) {
                        interruptQualitySamples()
                    } else {
                        bandwidthSample(
                            estimate,
                            bytes,
                            android.os.SystemClock.elapsedRealtime(),
                            active?.bufferedPosition,
                            active?.currentPosition ?: 0L,
                            active?.playbackParameters?.speed ?: 1f
                        )
                    }
                }
                reportScope.launch {
                    session.state.collect { value ->
                        capabilityChanges.settled(!value.preparing && value.decision != null && value.error == null)
                    }
                }
                activeProbe.observe(notifyInitial = false) { capabilityChanges.observed(it.revision) }
                val routeStartMs = startMs
                chosen = chosenLoad?.await()
                // Play from start stays zero; a resume uses the place of the version that plays, where the server keeps one.
                startMs = keptMs ?: chosen?.startMs ?: freshStart.await()
                if (startMs != routeStartMs) position = startMs
                // Not shown: a log line.
                PlaybackDiagnostics.write("start-request item=${item.id} requestedMs=$startMs routeMs=$routeStartMs")
                session.start(initialPositionMs, handoff?.tracks ?: chosen?.tracks)
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                freshStart.cancel()
                // Not shown: a log line.
                PlaybackDiagnostics.write("failure item=${item.id} reason=setup")
                setupError = tr("Could not start the player. Return to the item and try again.")
            }
        }
        LaunchedEffect(extras) {
            val client = extras ?: return@LaunchedEffect
            (client.item(account, item.id) as? ClientResult.Success)?.value?.let { metadata = it }
        }
        val trickplaySourceId = state.decision?.mediaSourceId
        val trickplayWidthPx = androidx.compose.ui.platform.LocalResources.current.displayMetrics.widthPixels
        val preferredTrickplayWidth = (trickplayWidthPx / 6).coerceIn(160, 640)
        LaunchedEffect(tiles, metadata.trickplay, trickplaySourceId, preferredTrickplayWidth) {
            val cache = tiles ?: return@LaunchedEffect
            val sourceId = trickplaySourceId ?: return@LaunchedEffect
            val info = app.pictureshow.core.chooseTrickplay(metadata, sourceId, preferredTrickplayWidth) ?: return@LaunchedEffect
            app.pictureshow.core.trickplayTile(info, position)?.let { cache.prefetch(sourceId, it) }
        }
        LaunchedEffect(player, metadata) { player?.let { updatePlaybackMetadata(it, metadata) } }
        LaunchedEffect(extras, item.id) {
            val client = extras ?: return@LaunchedEffect
            if (isLive) return@LaunchedEffect
            segments = (client.segments(account, item.id) as? ClientResult.Success)?.value.orEmpty()
        }
        LaunchedEffect(extras, metadata.id, metadata.type, metadata.seriesId, nextRetry, list?.titles) {
            val client = extras ?: return@LaunchedEffect
            if (list != null) {
                // BROWSE-06: in a playlist or collection the next title is the list's, and after its last there is none.
                nextLookup = EpisodeLookup(nextRetry, ClientResult.Success(list.after(item.id)))
                return@LaunchedEffect
            }
            nextLookup = null
            val answer = client.nextEpisode(account, metadata)
            nextAnswer = answer
            nextLookup = EpisodeLookup(nextRetry, offline?.next?.after(answer) ?: answer)
        }
        val upcoming = remote?.upcoming
        LaunchedEffect(ended, nextLookup, nextCancelled, foreground, pauseIntent, remoteNext, upcoming, remoteNextResolving) {
            if (sync?.participating == true || !ended || !foreground || pauseIntent) return@LaunchedEffect
            val lookup = nextLookup
            // The next episode may have finished downloading during this one. A nothing that's still nothing ends the viewing below.
            if ((lookup?.result as? ClientResult.Success)?.value == null && lookup != null) {
                val now = nextAnswer?.let { offline?.next?.after(it) }
                if ((now as? ClientResult.Success)?.value != null) {
                    nextLookup = lookup.copy(result = now)
                    return@LaunchedEffect
                }
            }
            if (nextCancelled) {
                finish(reason = "natural-end")
            } else if (!remoteQueueHoldsEnd(upcoming, remoteNext, remoteNextResolving)) {
                when (val result = lookup?.result) {
                    is ClientResult.Failure -> if (lookup.attempt == 0) nextRetry = 1 else finish(reason = "natural-end")
                    is ClientResult.Success -> if (result.value == null) {
                        // BROWSE-06: more of the list is still being read. What comes in time plays; else the viewer is told.
                        if (list?.unread == true) {
                            list.cutShort = true
                            delay(ENGINE_FALLBACK_NOTICE_MS)
                        }
                        finish(reason = "natural-end")
                    }
                    null -> Unit
                }
            }
        }
        LaunchedEffect(seekPreview) {
            if (seekPreview != null) {
                delay(2_000)
                seekPreview = null
            }
        }
        val serverWait = host.serverWait
        LaunchedEffect(serverWait, foreground) {
            when {
                serverWait == null -> host.forgetReach()
                foreground -> host.watchServer(serverWait) { ServerLook.look(context, account.server) }
                else -> host.lookAfresh()
            }
        }
        LaunchedEffect(player) {
            var networkCheck = 0
            var frozenAtEnd = EndStall()
            while (true) {
                val currentNetwork = if (networkCheck++ % 20 == 0 && controller != null) {
                    reachedNetwork(context, account.server.url)
                } else {
                    null
                }
                // DNS runs on IO. Explicitly return native player/window work to Main, including with
                // Compose continuation interceptors that may resume the surrounding effect on IO.
                withContext(Dispatchers.Main.immediate) {
                    if (currentNetwork != null && network != currentNetwork) {
                        network = currentNetwork
                        resetAutomaticQuality()
                        if (!keepsStreamOnNetworkChange()) controller?.routeChanged()
                    }
                    player?.let {
                        output.observeLiveWindow()
                        liveNowMillis = System.currentTimeMillis()
                        liveWindow = output.liveWindow
                        liveBufferExpired = output.liveBufferExpired
                        position = state.seekTargetMs ?: if (ended) output.position().milliseconds else it.currentPosition.coerceAtLeast(0)
                        duration = it.duration.takeIf { value -> value != C.TIME_UNSET && value > 0 } ?: 0
                        // The last frame held with the clock at the end and no end from the engine (play-through
                        // 2026-12-17, tv66-68: a 1:21 clip sat at -0:00 reading Pause): after 3 s it is the end.
                        val decision = state.decision
                        frozenAtEnd = frozenAtEnd.next(
                            if (ended || isLive || decision == null || state.seekTargetMs != null) null else position,
                            duration,
                            endStallCounts(
                                it.playWhenReady && !output.pauseIntent.value,
                                it.playbackState == Player.STATE_READY,
                                it.bufferedPosition,
                                duration
                            )
                        )
                        if (frozenAtEnd.due && decision != null) {
                            // Not shown: a log line.
                            PlaybackDiagnostics.write(decision, "end", "reason=frozen-at-end positionMs=$position durationMs=$duration")
                            frozenAtEnd = EndStall()
                            output.onEnded(decision)
                        }
                    }
                    view.keepScreenOn = player?.playWhenReady == true && state.error == null && !asleep
                }
                delay(500)
            }
        }
        DisposableEffect(lifecycle, output) {
            val observer = LifecycleEventObserver { _, event ->
                if (event == Lifecycle.Event.ON_STOP) {
                    onStopped()
                    output.setForeground(false)
                } else if (event == Lifecycle.Event.ON_START) {
                    output.setForeground(true)
                }
            }
            output.setForeground(lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED))
            lifecycle.addObserver(observer)
            onDispose { lifecycle.removeObserver(observer) }
        }
        DisposableEffect(Unit) {
            onDispose {
                // Not shown: a log line.
                if (!exitRequested && !switching) PlaybackDiagnostics.write("exit-request item=${item.id} reason=dispose")
                exitRequested = true
                view.keepScreenOn = false
                output.onBandwidthEstimate = { _, _ -> }
                probe?.close()
                tiles?.close()
                if (controller != null) {
                    controller?.close()
                } else {
                    output.release()
                    reportScope.cancel()
                }
            }
        }
    }
}

/** Actual finish() reason strings; unknown internal exits count as an ordinary close. */
internal fun syncCloseReason(reason: String): app.pictureshow.core.sync.SyncCloseReason = when (reason) {
    "stop-button", "remote-stop", "system-stop" -> app.pictureshow.core.sync.SyncCloseReason.STOP_BUTTON
    "natural-end" -> app.pictureshow.core.sync.SyncCloseReason.NATURAL_END
    "error-back" -> app.pictureshow.core.sync.SyncCloseReason.ERROR_BACK
    "cast" -> app.pictureshow.core.sync.SyncCloseReason.EXTERNAL_ROUTE
    else -> app.pictureshow.core.sync.SyncCloseReason.BACK
}

/** Jellyfin's Video items, whose stop the server records by its video rule (`UserDataManager.UpdatePlayState`). */
private val REPORTED_STOP_VIDEO_TYPES = setOf("Movie", "Episode", "Video", "MusicVideo", "Trailer", "Recording")

/**
 * A playing item whose clock sits within [END_STALL_MARGIN_MS] of its duration without moving for [END_STALL_MS] has
 * ended, whether or not the engine said so. [next] takes one sample every tick; a null position (ended, live, seeking,
 * nothing open) or a pause starts the count again.
 */
/**
 * Whether a still clock near the end counts toward [EndStall]: only while the viewer wants it playing and the player
 * either says it is ready or already holds everything to the end. Waiting on the network for the last bytes is
 * buffering, not an end, and never counts (review, 2026-12-17).
 */
internal fun endStallCounts(wantsPlaying: Boolean, ready: Boolean, bufferedMs: Long, durationMs: Long): Boolean =
    wantsPlaying && (ready || (durationMs > 0 && bufferedMs >= durationMs - EndStall.END_STALL_MARGIN_MS))

internal data class EndStall(val positionMs: Long? = null, val stillMs: Long = 0) {
    val due get() = stillMs >= END_STALL_MS

    fun next(positionMs: Long?, durationMs: Long, playing: Boolean, tickMs: Long = 500): EndStall = when {
        positionMs == null || !playing || durationMs <= 0 || positionMs < durationMs - END_STALL_MARGIN_MS -> EndStall()
        positionMs == this.positionMs -> copy(stillMs = stillMs + tickMs)
        else -> EndStall(positionMs, 0)
    }

    companion object {
        const val END_STALL_MS = 3_000L
        const val END_STALL_MARGIN_MS = 500L
    }
}

/**
 * SET-15 from the player. A change shows on the video at once and is kept for this device, as it is from Settings;
 * the video plays (or stays paused) behind it.
 */
@Composable
internal fun PlayerSubtitleAppearance(host: PlaybackHostState, touch: Boolean, onClose: () -> Unit) {
    val store: PlaybackPreferencesStore = koinInject()
    CompositionLocalProvider(LocalSettingsOverVideo provides true) {
        AdvancedPlaybackSettings(SettingsPage.SubtitleLook, host.localPreferences, touch, onLocal = { change ->
            host.localPreferences = change(host.localPreferences)
            host.output.setSubtitleAppearance(host.localPreferences.appearance)
            // Outlives the panel: closing it right after a change must not lose the change.
            host.reportScope.launch { store.update(change) }
        }, onClose = onClose)
    }
}
