/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import app.pictureshow.core.Account
import app.pictureshow.core.ClientResult
import app.pictureshow.core.playback.AudioOnlyRecovery
import app.pictureshow.core.playback.DeviceCapabilities
import app.pictureshow.core.playback.MediaSourceInfo
import app.pictureshow.core.playback.MediaStreamType
import app.pictureshow.core.playback.PlayChoice
import app.pictureshow.core.playback.PlayChoices
import app.pictureshow.core.playback.PlayDecision
import app.pictureshow.core.playback.PlayMethod
import app.pictureshow.core.playback.PlayOutcome
import app.pictureshow.core.playback.PlaybackClient
import app.pictureshow.core.playback.PlaybackEngine
import app.pictureshow.core.playback.PlaybackEngineChoice
import app.pictureshow.core.playback.PlaybackEngineContext
import app.pictureshow.core.playback.PlaybackEngineRule
import app.pictureshow.core.playback.PlaybackHttpOutcome
import app.pictureshow.core.playback.PlaybackProgressInfo
import app.pictureshow.core.playback.PlaybackReconnect
import app.pictureshow.core.playback.PlaybackReportFailure
import app.pictureshow.core.playback.PlaybackReports
import app.pictureshow.core.playback.PlaybackRequest
import app.pictureshow.core.playback.PlaybackStopInfo
import app.pictureshow.core.playback.PlaybackStops
import app.pictureshow.core.playback.SeekSteps
import app.pictureshow.core.playback.StartPatience
import app.pictureshow.core.playback.StartTries
import app.pictureshow.core.playback.TranscodeSeek
import app.pictureshow.core.tr
import kotlin.math.abs
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch

/** Narrow ports allow protocol order and real time scheduling to be tested without a decoder or a server. */
internal interface PlaybackGateway {
    suspend fun prepare(request: PlaybackRequest): ClientResult<PlayOutcome>
    suspend fun start(info: PlaybackProgressInfo): ClientResult<Unit>
    suspend fun progress(info: PlaybackProgressInfo): ClientResult<Unit>
    suspend fun stopped(info: PlaybackStopInfo): ClientResult<Unit>

    // Test/offline gateways can retain the simple ports. The server overrides these to report the
    // exact HTTP status and fixed transport outcome from the request that carried this snapshot.
    suspend fun start(info: PlaybackProgressInfo, observe: (PlaybackHttpOutcome) -> Unit): ClientResult<Unit> =
        start(info).also { observe(it.reportOutcome()) }
    suspend fun progress(info: PlaybackProgressInfo, observe: (PlaybackHttpOutcome) -> Unit): ClientResult<Unit> =
        progress(info).also { observe(it.reportOutcome()) }
    suspend fun stopped(info: PlaybackStopInfo, observe: (PlaybackHttpOutcome) -> Unit): ClientResult<Unit> =
        stopped(info).also { observe(it.reportOutcome()) }
    suspend fun closeLiveStream(liveStreamId: String): ClientResult<Unit> = ClientResult.Success(Unit)
    suspend fun stopEncoding(sessionId: String): ClientResult<Unit>

    /** A conversion this viewing still wants, while it hasn't played and so reports no progress that would say so. */
    suspend fun keepEncoding(sessionId: String): ClientResult<Unit> = ClientResult.Success(Unit)
    suspend fun played(): ClientResult<Unit> = ClientResult.Success(Unit)

    /** The viewing ends at [positionTicks], and its last reports follow. [ended] is a playback that ran to its end, asked again when needed. */
    suspend fun leaving(positionTicks: Long, ended: () -> Boolean) = Unit

    /** The viewing stands at [positionTicks] while the server is gone, and nothing is reported. */
    suspend fun standing(positionTicks: Long) = Unit

    /** The decoder stopped partway with data enough: a file offered to it on trust isn't offered again (PLAY-68). */
    fun decoderHung() = Unit

    /** The viewing is over and never played, so there is no stop to report. */
    suspend fun leftUnstarted() = Unit

    /** PLAY-10: the system-caption track that fills a missing subtitle selection in [source]; null when captions are off or none match. */
    fun captionFill(source: MediaSourceInfo): Int? = null
}

private fun ClientResult<Unit>.reportOutcome() = PlaybackHttpOutcome(
    null,
    if (this is ClientResult.Failure) PlaybackReportFailure.Network else null
)

internal class ServerPlaybackGateway(
    private val client: PlaybackClient,
    private val account: Account,
    private val itemId: String,
    private val capabilities: suspend () -> DeviceCapabilities,
    private val captionLanguage: String? = null,
    /** PLAY-60: the viewer's engine choice and what may rule mpv out; read at every preparation. */
    private val engine: () -> PlaybackEngineContext = { PlaybackEngineContext(PlaybackEngineChoice.Automatic, mpvAvailable = false) },
    /** Where the engine choice is logged; the player passes PlaybackDiagnostics, tests nothing. */
    private val diagnostic: (String) -> Unit = {},
    private val markPlayed: suspend () -> ClientResult<Unit>
) : PlaybackGateway {
    @Volatile private var hung = false
    override fun decoderHung() {
        hung = true
    }

    override suspend fun prepare(request: PlaybackRequest): ClientResult<PlayOutcome> {
        val snapshot = capabilities()
        val context = engine().let { it.copy(audio = it.audio || request.audio) }
        val first = PlaybackEngineRule.first(context)
        val prepared = prepare(snapshot, request.copy(engine = first))
        if (first == PlaybackEngine.Mpv) return prepared
        val decision = ((prepared as? ClientResult.Success)?.value as? PlayOutcome.Play)?.decision ?: return prepared
        val retry = context.copy(live = context.live || decision.isLive)
        if (!PlaybackEngineRule.retryWithMpv(retry, decision.method, decision.transcodeReasons)) {
            if (decision.method == PlayMethod.Transcode) {
                diagnostic(
                    PlaybackDiagnostics.line(
                        decision,
                        "engine",
                        "choice=${context.choice} eligible=${retry.mpvEligible} reasons=${decision.transcodeReasons.joinToString(
                            ","
                        )} retry=false"
                    )
                )
            }
            return prepared
        }
        // The first answer opened nothing (no stream URL was requested), so asking again starts no second encoder.
        val mpv = prepare(snapshot, request.copy(engine = PlaybackEngine.Mpv))
        val mpvDecision = ((mpv as? ClientResult.Success)?.value as? PlayOutcome.Play)?.decision ?: return prepared
        val keep = PlaybackEngineRule.keepMpv(mpvDecision.method)
        diagnostic(
            PlaybackDiagnostics.line(
                mpvDecision,
                "engine",
                // Not shown: a log line.
                "choice=${context.choice} retry=true mpvMethod=${mpvDecision.method} keepMpv=$keep"
            )
        )
        return if (keep) mpv else prepared
    }

    private suspend fun prepare(snapshot: DeviceCapabilities, request: PlaybackRequest): ClientResult<PlayOutcome> {
        val prepared = client.prepare(account, itemId, snapshot, request.copy(hdr10Base = !hung))
        // Explicit player choices, including Off, survive seeks, route changes and decoder fallback.
        if (captionLanguage == null || request.subtitleStreamIndex != null) return prepared
        val decision = ((prepared as? ClientResult.Success)?.value as? PlayOutcome.Play)?.decision ?: return prepared
        if (decision.isLive) return prepared
        val index = captionSubtitleIndex(decision.mediaSource, captionLanguage) ?: return prepared
        if (index == decision.mediaSource.defaultSubtitleStreamIndex) return prepared
        val sourceId = decision.mediaSourceId?.takeIf(String::isNotBlank) ?: return prepared
        // Only fill an unusable/missing server selection; a valid track or remembered Off wins.
        // Never open the first URL. A fresh PlaybackInfo with the source and track pinned lets the server
        // negotiate extraction, remuxing or burn-in, just as it does for an explicit track choice.
        return client.prepare(
            account,
            itemId,
            snapshot,
            request.copy(mediaSourceId = sourceId, subtitleStreamIndex = index, hdr10Base = !hung)
        )
    }
    override suspend fun start(info: PlaybackProgressInfo) = client.reportStart(account, info)
    override suspend fun progress(info: PlaybackProgressInfo) = client.reportProgress(account, info)
    override suspend fun stopped(info: PlaybackStopInfo) = client.reportStopped(account, info)
    override suspend fun start(info: PlaybackProgressInfo, observe: (PlaybackHttpOutcome) -> Unit) =
        client.reportStart(account, info, observe)
    override suspend fun progress(info: PlaybackProgressInfo, observe: (PlaybackHttpOutcome) -> Unit) =
        client.reportProgress(account, info, observe)
    override suspend fun stopped(info: PlaybackStopInfo, observe: (PlaybackHttpOutcome) -> Unit) =
        client.reportStopped(account, info, observe)
    override fun captionFill(source: MediaSourceInfo): Int? =
        captionLanguage?.let { captionSubtitleIndex(source.copy(defaultSubtitleStreamIndex = null), it) }
    override suspend fun closeLiveStream(liveStreamId: String) = client.closeLiveStream(account, liveStreamId)
    override suspend fun stopEncoding(sessionId: String) = client.stopEncoding(account, sessionId)
    override suspend fun keepEncoding(sessionId: String) = client.keepEncoding(account, sessionId)
    override suspend fun played() = markPlayed()
}

internal val PLAYBACK_SERVER_UNREACHED get() = tr("Couldn't reach your server. Check your connection and try again.")

/** The same failure when the server turns out to be there. */
internal val PLAYBACK_SERVER_SLOW get() = tr("The server took too long to answer. Try again, or go back.")

/**
 * Why playback couldn't start, in the viewer's terms. A request that never got an answer says the server wasn't reached: blaming the
 * server's stream for a connection that never happened sends people looking in the wrong place (a downloaded title's own page plays its
 * download, so this is for titles that have none, or a deliberate stream).
 */
internal fun playbackStartFailureCopy(error: app.pictureshow.core.ClientError): String =
    if (serverUnreached(error)) PLAYBACK_SERVER_UNREACHED else error.message

private fun serverUnreached(error: app.pictureshow.core.ClientError): Boolean =
    PlaybackReconnect.unanswered(error.kind == app.pictureshow.core.ErrorKind.NETWORK, error.status)

internal data class PlaybackPosition(val milliseconds: Long, val paused: Boolean)

internal fun startPositionApplied(requestedMs: Long, appliedMs: Long): Boolean =
    requestedMs <= 0 || kotlin.math.abs(appliedMs - requestedMs) <= 1_000

internal interface PlaybackOutput {
    fun position(): PlaybackPosition
    fun canSeek(): Boolean = false
    fun open(decision: PlayDecision, positionMs: Long, audioIndex: Int, subtitleIndex: Int, paused: Boolean)

    /** Return false if the chosen server stream cannot be switched in this media source. */
    fun select(type: MediaStreamType, index: Int): Boolean

    /** Record a viewer choice without changing the player or its selected loaders. */
    fun reselect(type: MediaStreamType, index: Int) = Unit
    fun beginSeek() = Unit

    /**
     * False while the subtitle file behind [index] hasn't arrived. Playback goes on without it, so that alone doesn't show it works.
     * Still answers for the last stream after [release].
     */
    fun subtitleLoaded(index: Int): Boolean = true

    /** Bytes of picture or sound that have arrived for this source; null when the output can't tell. */
    fun received(): Long? = null

    /** A request for picture or sound that the server hasn't answered yet: jumping inside a file takes several. */
    fun unanswered(): Boolean = false

    /** The file's tracks and index are read, so what comes now is picture and sound; true when the output can't tell. */
    fun opened(): Boolean = true

    /** It still wants more data than it has; false when the output can't tell. */
    fun taking(): Boolean = false
    fun pause()

    /** The app stopped it for its own reasons, not the viewer: a failure, or leaving. */
    fun pauseForApp() = pause()

    /** What it opens next plays: the stop [pauseForApp] made ends here. */
    fun playAgain() = Unit
    fun release()
}

internal data class PlaybackState(
    val decision: PlayDecision? = null,
    val preparing: Boolean = true,
    val error: String? = null,
    /** [error] is that the server wasn't reached ([PLAYBACK_SERVER_UNREACHED]). */
    val unreached: Boolean = false,
    val reportError: String? = null,
    val bufferingSlow: Boolean = false,
    /** The slow wait is for the server's first byte: nothing of this source has arrived yet. */
    val serverSilent: Boolean = false,
    val audioIndex: Int = -1,
    val subtitleIndex: Int = -1,
    val seekTargetMs: Long? = null,
    /** PLAY-66: it was playing when the server stopped answering, and is being asked for again. */
    val reconnecting: Boolean = false,
    /** Set while a viewing plays a conversion this app asked for because the original didn't play. */
    val converted: ConvertedAfter? = null
)

/** What sent a viewing from the original file to a conversion: no reason of the server's says it. */
internal enum class ConvertedAfter { SlowStart, Failure, SoundFailure }

private const val BUFFER_STEP_MS = 1_000L
private const val SLOW_BUFFER_MS = 10_000L

/** How far playback moves on before a picked track counts as playing. */
private const val PICK_PLAYED_MS = 1_000L

/** PLAY-66, while the server is asked again. */
internal val PLAYBACK_RECONNECTING get() = tr("Lost the connection. Reconnecting…")

/** Not reaching the server is said once, not again for the place that couldn't be saved. */
internal fun playbackReportError(state: PlaybackState): String? = state.reportError.takeUnless { state.error != null && state.unreached }

private fun noPlayableStream(): String = tr("Playback failed. The server could not provide a playable stream.")

/** [PlaybackSession.failed]'s reason when the server's side of the stream broke off partway. */
internal const val CONNECTION_LOST = "connection-lost"

/** The line stood and ended by itself. */
internal const val CONNECTION_CUT = "connection-cut"

/** What a slow wait says; a server that hasn't sent anything yet is a different wait from a stalled one. */
internal fun slowPlaybackMessage(state: PlaybackState): String = if (state.serverSilent) {
    tr("The server hasn't sent any of this title yet")
} else {
    tr("This is taking a while")
}

/**
 * The tracks a session opens with; a null index leaves that one to the server. Only one the viewer chose is reported as
 * theirs (PLAY-20): the others play the same and stay out of the server's memory.
 */
internal data class PlaybackStartTracks(
    val mediaSourceId: String?,
    val audioIndex: Int?,
    val subtitleIndex: Int?,
    val audioChosen: Boolean = audioIndex != null,
    val subtitleChosen: Boolean = subtitleIndex != null
)

/** Used on the player thread: network transitions are serialized; buffering feedback has its own deadline. */
internal class PlaybackSession(
    private val gateway: PlaybackGateway,
    private val output: PlaybackOutput,
    scope: CoroutineScope,
    private val preferredLanguage: String,
    /** The final report has finished; true when the server (or the local outbox) took it. */
    private val onFinished: (Boolean) -> Unit = {},
    /** After the last server cleanup; nothing runs in the scope after this, so its owner may cancel it. */
    private val onCleanupDone: () -> Unit = {},
    /** Published synchronously, before leaving the ended player can expose cached details. */
    /** The final report is armed: where it stopped (ms) and whether it was the natural end. Display hint only. */
    private val onCompletionPending: (Long?, Boolean) -> Unit = { _, _ -> },
    private val diagnostic: (String) -> Unit = {},
    /** A growing recording can finish only on decoder EOS; a channel cannot become watched. */
    private val allowLiveCompletion: Boolean = false,
    /**
     * PLAY-31: the series' latest track choice for the source about to open, given the indices it would open with.
     * Asked once, at the first preparation of a viewing that had no handoff tracks; null carries nothing.
     */
    private val trackCarry: (suspend (MediaSourceInfo, Int, Int) -> app.pictureshow.core.playback.TrackCarry.Choice?)? = null,
    /** The viewer picked a track in the player and it has played: the file and tracks of this viewing now. */
    private val onPicked: (PlayChoice) -> Unit = {}
) {
    private val mutable = MutableStateFlow(PlaybackState())
    val state = mutable.asStateFlow()
    private val commands = Channel<suspend () -> Unit>(Channel.UNLIMITED)
    private var decision: PlayDecision? = null
    private var requested = PlaybackRequest()
    private var ready = false

    /** A stream of this viewing was ready once: from there the player knows whether it is paused. */
    private var wasReady = false

    /** The stream whose clock was last seen to move. */
    private var moving: PlayDecision? = null

    /** Picture or sound of this viewing has moved, and the server heard of it. Until then nothing is reported (PLAY-20). */
    private var started = false

    /** The stream that got as far as playing, known before its queued report runs. */
    private var opened: PlayDecision? = null
    private var reportSequence = 0L

    // These belong to the viewing, not a prepared stream. An index carried through a seek,
    // route change or fallback is still automatic until the viewer chooses that track type.
    private var audioChosenByViewer = false
    private var subtitleChosenByViewer = false
    private var carryPending = false

    /** Where the viewer picked a track that hasn't proved to play yet; a pick that never does is not told to [onPicked]. */
    private var pickedAtMs: Long? = null
    private var audioPickOwed = false

    /** The subtitle, and whether the viewer had picked it, before a subtitle pick that hasn't proved itself yet. */
    private var subtitleBeforePick: Pair<Int, Boolean>? = null

    // Retain the viewing even if replacement negotiation fails after retiring its old stream.
    private var reportingDecision: PlayDecision? = null
    private var fallbackUsed = false

    /** PLAY-02: what follows when a start comes to nothing. The viewer's own choices and a film that plays begin with new ones. */
    private var tries = StartTries()

    /** The request for the original, kept while its conversion is tried: that one may have nothing to give either. */
    private var beforeConversion: PlaybackRequest? = null

    /** PLAY-66: how often this viewing was asked for again since it last played, and how often its stream broke off. */
    private var reconnectTries = 0
    private var streamBreaks = 0
    private var reconnectTimer: Job? = null

    /** The viewer had it paused when the server went quiet, so it comes back paused. */
    private var pausedWhenLost = false
    private var audioRecoveryRequest: PlaybackRequest? = null
    private var audioRecoveryStage = 0
    private var audioRecoveryCopiesVideo = false
    private var closed = false
    private var closing = false
    private var ending = false
    private var endReported = false
    private var nextCompletion: Job? = null
    private var lastPosition = PlaybackPosition(0, false)
    private var ticker: Job? = null
    private var bufferingTimer: Job? = null
    private var bufferingGeneration = 0L
    private var seekTimer: Job? = null
    private var seekSource: PlayDecision? = null
    private var pendingSeek: Long? = null
    private var seeking = false
    private val followUps = mutableListOf<Job>()
    private val closedLiveSources = mutableSetOf<PlayDecision>()
    private val owner = scope

    init {
        scope.launch {
            for (command in commands) command()
        }
    }

    fun start(positionMs: Long, tracks: PlaybackStartTracks? = null) = enqueue {
        if (decision == null && mutable.value.error == null) {
            if (tracks?.audioChosen == true) audioChosenByViewer = true
            if (tracks?.subtitleChosen == true) subtitleChosenByViewer = true
            carryPending = trackCarry != null && tracks?.audioIndex == null && tracks?.subtitleIndex == null
            negotiate(
                PlaybackRequest(
                    startPosition = positionMs.coerceAtLeast(0).milliseconds,
                    mediaSourceId = tracks?.mediaSourceId,
                    audioStreamIndex = tracks?.audioIndex,
                    subtitleStreamIndex = tracks?.subtitleIndex
                ),
                false
            )
        }
    }

    /** Capture readiness before queued reports or another native seek can move the output position. */
    fun ready(
        source: PlayDecision? = decision,
        position: PlaybackPosition = output.position(),
        targetMs: Long = requested.startPosition.inWholeMilliseconds
    ) {
        if (source === decision && startPositionApplied(targetMs, position.milliseconds)) opened = source
        enqueue { opened(source, position, targetMs) }
    }

    private suspend fun opened(source: PlayDecision?, position: PlaybackPosition, targetMs: Long) {
        if (source !== decision || ready || decision == null || mutable.value.error != null) return
        val target = targetMs
        val applied = position.milliseconds
        // An extractor can accept seekTo and then reset an unseekable source to zero. Do not
        // report or continue that viewing at the wrong place. Preserve the exact viewer intent.
        if (!startPositionApplied(target, applied)) {
            // Not shown: a log line.
            trace("start-rejected", "requestedMs=$target appliedMs=$applied reason=start-position-mismatch")
            recoverStart(requireNotNull(source), "start-position-mismatch")
            return
        }
        ready = true
        wasReady = true
        mutable.value = mutable.value.copy(
            preparing = false,
            reconnecting = false,
            bufferingSlow = mutable.value.bufferingSlow && bufferingTimer != null,
            serverSilent = false,
            reportError = null,
            seekTargetMs = mutable.value.seekTargetMs.takeUnless { it == target && pendingSeek == null }
        )
        if (moving === source && !started) reportStart() else reportProgress()
        ticker?.cancel()
        ticker = owner.launch {
            while (true) {
                delay(10_000)
                // A silent server keeps a report waiting for half a minute; the film plays on, so its place is written down meanwhile.
                if (!reporting) {
                    progress()
                } else if (ready && pendingSeek == null && !seeking) {
                    gateway.standing(output.position().milliseconds * 10_000)
                }
            }
        }
    }

    /** The clock of [source] has moved while it played ([app.pictureshow.core.playback.PlayedClock]). */
    fun moved(source: PlayDecision? = decision) = enqueue {
        if (source == null || source !== decision || mutable.value.error != null) return@enqueue
        moving = source
        if (ready) startedAfresh()
        reconnectTries = 0
        streamBreaks = 0
        pausedWhenLost = false
        if (ready && !started) reportStart()
    }

    /** Not ready, or ready with a first frame and a clock that hasn't moved: the viewer still waits for the title to begin. */
    private fun opening(source: PlayDecision?) = !ready || moving !== source

    private fun startedAfresh() {
        tries = StartTries()
        beforeConversion = null
    }

    private suspend fun reportStart() {
        started = true
        reportProgress(start = true)
    }

    /** Called on the player thread. Feedback must not wait behind a suspending session report. */
    fun buffering(waiting: Boolean, source: PlayDecision? = decision) {
        if (closing || source !== decision || decision == null || mutable.value.error != null) return
        if (!waiting) {
            cancelBuffering()
        } else if (bufferingTimer == null) {
            val generation = ++bufferingGeneration
            bufferingTimer = owner.launch {
                // A server whose disks were asleep sends nothing for a while, and then slowly. That says nothing about the
                // file, so an original's start goes by [StartPatience].
                val original = source?.method != PlayMethod.Transcode
                val silent = { opening(source) && original && output.received() == 0L }
                val unanswered = { opening(source) && original && output.unanswered() }
                val patience = StartPatience(source?.mediaSource?.bitrate?.toLong(), tries.stuckSeconds)
                var next = StartPatience.Next.Wait
                var received = output.received()
                var waited = 0L
                var answered = !silent()
                while (next == StartPatience.Next.Wait) {
                    delay(BUFFER_STEP_MS)
                    if (source !== decision || generation != bufferingGeneration || closing) return@launch
                    waited += BUFFER_STEP_MS
                    val first = !answered && !silent()
                    if (first) answered = true
                    val before = received
                    received = output.received()
                    val starting = opening(source) && original
                    if (first) {
                        patience.heard()
                    } else {
                        next = patience.second(
                            answered = answered && !unanswered(),
                            opened = !starting || output.opened(),
                            taking = starting && output.taking(),
                            bytes = received?.minus(before ?: 0)
                        )
                    }
                    if (waited >= SLOW_BUFFER_MS || tries.waited && opening(source)) {
                        mutable.value = mutable.value.copy(bufferingSlow = true, serverSilent = silent() || unanswered())
                    }
                }
                val tried = next == StartPatience.Next.Convert
                val starting = opening(source) && source?.isLive != true
                if (starting && original && !tried) {
                    val sent = output.received() != 0L
                    if (tries.next(StartTries.Stream.Original, StartTries.End.Silent, sent) == StartTries.Next.Again) {
                        enqueue { if (source === decision && opening(source)) askOnceMore(requireNotNull(source)) }
                        return@launch
                    }
                }
                // Once: the conversion's own start waits for the terminal timer.
                if (tried &&
                    opening(source) &&
                    source?.isLive != true &&
                    source?.method != PlayMethod.Transcode &&
                    !fallbackUsed
                ) {
                    enqueue {
                        if (source === decision && opening(source)) recoverStart(requireNotNull(source), "start-timeout")
                    }
                }
                // The original that was gone back to has had its longer time already.
                if (tried && !(starting && original && tries.wentBack)) delay(35_000)
                if (source !== decision || generation != bufferingGeneration || closing) return@launch
                if (opening(source) && !original && goesBack(StartTries.End.Silent)) {
                    enqueue { if (source === decision && opening(source)) backToOriginal(requireNotNull(source)) }
                    return@launch
                }
                capture()
                val reason = if (tried) "buffering-timeout" else "server-silent"
                if (tried && !output.taking()) gateway.decoderHung()
                // Not shown: a log line.
                trace("failure", "reason=$reason positionMs=${lastPosition.milliseconds}")
                // Detach immediately, even while the command consumer awaits a slow report.
                mutable.value = mutable.value.copy(
                    preparing = false,
                    bufferingSlow = false,
                    serverSilent = false,
                    error = when {
                        tried -> tr("Playback is taking too long to resume. Try again, or go back.")
                        answered -> tr("The server stopped sending this title. Try again, or go back.")
                        else -> tr("The server hasn't sent any of this title. Try again, or go back.")
                    },
                    unreached = false
                )
                output.release()
                enqueue { if (source === decision) finishDecision(failed = true) }
            }
        }
    }

    private fun cancelBuffering(over: Boolean = false) {
        bufferingGeneration++
        bufferingTimer?.cancel()
        bufferingTimer = null
        // Between two tries of one start, or into its conversion, nothing changes for the viewer: the words and the ways out stay.
        val stays = !over && (tries.waited || fallbackUsed) && !ready && mutable.value.error == null
        if (!stays) mutable.value = mutable.value.copy(bufferingSlow = false, serverSilent = false)
    }

    fun progress(source: PlayDecision? = decision) = enqueue {
        if (source === decision && ready && pendingSeek == null && !seeking && mutable.value.error == null) {
            if (pickedAtMs?.let { abs(output.position().milliseconds - it) >= PICK_PLAYED_MS } == true) pickPlayed()
            // Opened paused, by a group or behind another app: the conversion has to outlast the wait.
            if (!started && source?.method == PlayMethod.Transcode) source.playSessionId?.let { gateway.keepEncoding(it) }
            reportProgress()
        }
    }

    private fun pickPlayed() {
        val current = decision ?: return
        if (pickedAtMs == null) return
        // A subtitle whose file never comes plays like none at all: not this title's choice, unlike the sound picked with it.
        val before = subtitleBeforePick?.takeUnless { output.subtitleLoaded(mutable.value.subtitleIndex) }
        if (before != null && !audioPickOwed) return
        audioPickOwed = false
        if (before == null) {
            subtitleBeforePick = null
            pickedAtMs = null
        }
        onPicked(
            PlayChoices.of(
                current.mediaSource,
                mutable.value.audioIndex,
                before?.first ?: mutable.value.subtitleIndex,
                audioPicked = audioChosenByViewer,
                subtitlePicked = before?.second ?: subtitleChosenByViewer
            )
        )
    }

    /** Relative remote input belongs to the viewing, even while Compose still holds a retiring player. */
    fun stepSeek(deltaMs: Long): Long? {
        val current = decision ?: seekSource ?: return null
        if (!TranscodeSeek.required(current)) return null
        val target = SeekSteps.target(
            output.position().milliseconds,
            mutable.value.seekTargetMs,
            deltaMs,
            requireNotNull(current.mediaSource.runTimeTicks) / 10_000
        )
        if (!seek(target, current)) return null
        // Not shown: a log line.
        trace("seek-step", "deltaMs=$deltaMs targetMs=$target")
        return target
    }

    /** Coalesce held/rapid remote steps before stopping the old encode and negotiating the final target. */
    fun seek(positionMs: Long, source: PlayDecision? = decision): Boolean {
        if (!closing && decision == null && mutable.value.reconnecting && mutable.value.error == null) {
            // Nothing plays to seek in: what is asked for again starts there.
            val target = positionMs.coerceAtLeast(0)
            requested = requested.copy(startPosition = target.milliseconds)
            lastPosition = lastPosition.copy(milliseconds = target)
            mutable.value = mutable.value.copy(seekTargetMs = target)
            enqueue { if (decision == null) standing() }
            return true
        }
        if (closing ||
            mutable.value.error != null ||
            source == null ||
            (source !== decision && source !== seekSource)
        ) {
            return false
        }
        if (!TranscodeSeek.required(source)) {
            // Native seeks stay local. A new intent during initial preparation supersedes the
            // opening offset, so readiness/recovery must validate and preserve this new target.
            if (opening(source) && source === decision) {
                requested = requested.copy(startPosition = positionMs.coerceAtLeast(0).milliseconds)
                lastPosition = output.position().copy(milliseconds = positionMs.coerceAtLeast(0))
            }
            return false
        }
        pendingSeek = positionMs.coerceIn(0, requireNotNull(source.mediaSource.runTimeTicks) / 10_000)
        seekSource = source
        mutable.value = mutable.value.copy(seekTargetMs = pendingSeek)
        output.beginSeek()
        buffering(true, source)
        if (seeking) return true
        seekTimer?.cancel()
        seekTimer = owner.launch {
            delay(250)
            enqueue {
                seeking = true
                try {
                    val current = decision ?: return@enqueue
                    capture()
                    val paused = lastPosition.paused
                    retireStream(releaseOutput = false)
                    while (pendingSeek != null && !closing && mutable.value.error == null) {
                        val target = requireNotNull(pendingSeek)
                        pendingSeek = null
                        negotiate(
                            requested.copy(
                                startPosition = target.milliseconds,
                                mediaSourceId = current.mediaSourceId,
                                audioStreamIndex = mutable.value.audioIndex,
                                subtitleStreamIndex = mutable.value.subtitleIndex
                            ),
                            paused,
                            openWhen = { pendingSeek == null }
                        )
                    }
                } finally {
                    seeking = false
                    seekSource = null
                    pendingSeek = null
                }
            }
        }
        return true
    }

    fun select(type: MediaStreamType, pickedIndex: Int) = enqueue {
        if (mutable.value.error != null) return@enqueue
        if (type !in listOf(MediaStreamType.Audio, MediaStreamType.Subtitle)) return@enqueue
        val current = decision ?: return@enqueue
        val index = if (type == MediaStreamType.Audio) {
            app.pictureshow.core.playback.TrackSelection.audioIndex(
                current.mediaSource.mediaStreams,
                pickedIndex,
                current.mediaSource.defaultAudioStreamIndex
            )
        } else {
            pickedIndex
        }
        if (type == MediaStreamType.Audio && index < 0) return@enqueue
        if (type == MediaStreamType.Audio) {
            audioChosenByViewer = true
            audioPickOwed = true
        } else {
            if (subtitleBeforePick == null) subtitleBeforePick = mutable.value.subtitleIndex to subtitleChosenByViewer
            subtitleChosenByViewer = true
        }
        capture()
        pickedAtMs = lastPosition.milliseconds
        val activeIndex = if (type == MediaStreamType.Audio) mutable.value.audioIndex else mutable.value.subtitleIndex
        // Compare inside the command queue, after any preceding preparation/selection completed.
        // Keep audio recovery policy and optional subtitle retry state intact for this same track.
        if (app.pictureshow.core.playback.TrackSelection.unchanged(activeIndex, index)) {
            output.reselect(type, index)
            trace(
                "track-reselect",
                "type=${if (type == MediaStreamType.Audio) "audio" else "subtitle"} " +
                    // Not shown: a log line.
                    "stream=${if (index < 0) "off" else index} ready=$ready positionMs=${lastPosition.milliseconds}"
            )
            if (ready) reportProgress()
            return@enqueue
        }
        val nextAudio = if (type == MediaStreamType.Audio) index else mutable.value.audioIndex
        val nextSubtitle = if (type == MediaStreamType.Subtitle) index else mutable.value.subtitleIndex
        val leavingAudioRecovery = type == MediaStreamType.Audio && index != mutable.value.audioIndex && audioRecoveryRequest != null
        val baseline = audioRecoveryRequest
        if (leavingAudioRecovery) {
            requested = requireNotNull(baseline)
            audioRecoveryRequest = null
            audioRecoveryStage = 0
        }
        fun localSubtitle(chosen: Int): Boolean = chosen < 0 ||
            current.mediaSource.mediaStreams.any {
                it.index == chosen && PlaybackMedia.sideloadedSubtitle(it)
            }
        val local = app.pictureshow.core.playback.ExternalSubtitleLoading.canSelectLocally(
            current.method == PlayMethod.Transcode,
            type == MediaStreamType.Subtitle,
            localSubtitle(mutable.value.subtitleIndex),
            localSubtitle(nextSubtitle)
        )
        if (!leavingAudioRecovery && local && output.select(type, index)) {
            mutable.value = mutable.value.copy(audioIndex = nextAudio, subtitleIndex = nextSubtitle)
            requested = requested.copy(audioStreamIndex = nextAudio, subtitleStreamIndex = nextSubtitle)
            if (ready) reportProgress()
        } else {
            // An unsupported in-player audio choice also uses the server. Keep the original
            // policy so the next working track can return to direct playback without an error.
            if (type == MediaStreamType.Audio && !leavingAudioRecovery && audioRecoveryRequest == null) {
                audioRecoveryRequest = requested
                audioRecoveryCopiesVideo = AudioOnlyRecovery.hasDirectVideo(current)
            }
            retireStream(releaseOutput = false)
            negotiate(
                requested.copy(
                    startPosition = lastPosition.milliseconds.milliseconds,
                    mediaSourceId = current.mediaSourceId,
                    audioStreamIndex = nextAudio,
                    subtitleStreamIndex = nextSubtitle,
                    enableDirectPlay = (leavingAudioRecovery || TranscodeSeek.required(current)) && requested.enableDirectPlay,
                    enableDirectStream = (leavingAudioRecovery || TranscodeSeek.required(current)) && requested.enableDirectStream,
                    requireVideoStreamCopy = if (type == MediaStreamType.Audio &&
                        !leavingAudioRecovery
                    ) {
                        audioRecoveryCopiesVideo
                    } else {
                        requested.requireVideoStreamCopy
                    }
                ),
                lastPosition.paused
            )
        }
    }

    /**
     * SUB-DL-04: the server listed a subtitle the viewer just downloaded. Jellyfin renumbers streams when it adds an
     * external file, so both indices come from the refreshed list and the stream is prepared again at this position:
     * the old decision's indices no longer name the same tracks.
     */
    fun adoptDownloadedSubtitle(audioIndex: Int, subtitleIndex: Int) = enqueue {
        if (mutable.value.error != null) return@enqueue
        val current = decision ?: return@enqueue
        subtitleChosenByViewer = true
        // The server renumbered the streams, so the one before has no number to go back to.
        subtitleBeforePick = -1 to false
        capture()
        pickedAtMs = lastPosition.milliseconds
        audioRecoveryRequest = audioRecoveryRequest?.copy(audioStreamIndex = audioIndex, subtitleStreamIndex = subtitleIndex)
        // Not shown: a log line.
        trace("subtitle-download", "stream=$subtitleIndex audio=$audioIndex positionMs=${lastPosition.milliseconds}")
        retireStream(releaseOutput = false)
        negotiate(
            requested.copy(
                startPosition = lastPosition.milliseconds.milliseconds,
                mediaSourceId = current.mediaSourceId,
                audioStreamIndex = audioIndex.takeIf { it >= 0 },
                subtitleStreamIndex = subtitleIndex
            ),
            lastPosition.paused
        )
    }

    /**
     * Every preparation reads the current route (capabilities, network, quality cap) when it starts, so a route change
     * is already served by any preparation that started after it was asked for: a track switch or fallback queued ahead
     * of it. Running it anyway would re-prepare the stream a second time for nothing (leg 144's actor-queue gap).
     */
    fun routeChanged(byViewer: Boolean = false) {
        val askedAfter = preparations.get()
        enqueue {
            if (preparations.get() != askedAfter) {
                // Not shown: a log line.
                trace("route-skip", "a newer preparation already read this route")
                return@enqueue
            }
            if (byViewer) tries = StartTries()
            changeRoute()
        }
    }

    private suspend fun changeRoute() {
        if (mutable.value.error != null) return
        val current = decision ?: return
        capture()
        audioRecoveryRequest?.let { requested = it }
        audioRecoveryRequest = null
        audioRecoveryStage = 0
        retireStream(releaseOutput = false)
        negotiate(
            requested.copy(
                startPosition = lastPosition.milliseconds.milliseconds,
                mediaSourceId = current.mediaSourceId,
                audioStreamIndex = mutable.value.audioIndex,
                subtitleStreamIndex = mutable.value.subtitleIndex
            ),
            lastPosition.paused
        )
    }

    private suspend fun recoverStart(source: PlayDecision, reason: String) {
        val target = requested.startPosition.inWholeMilliseconds
        val paused = output.position().paused
        if (source.method != PlayMethod.Transcode && !fallbackUsed) {
            fallbackUsed = true
            if (reason == "start-timeout") tries.next(StartTries.Stream.Original, StartTries.End.Slow, sent = true)
            beforeConversion = requested
            // Not shown: a log line.
            trace("fallback", "reason=$reason targetMs=$target")
            retireStream(releaseOutput = false)
            converted(ConvertedAfter.SlowStart.takeIf { reason == "start-timeout" } ?: ConvertedAfter.Failure)
            negotiate(
                requested.copy(
                    mediaSourceId = source.mediaSourceId,
                    audioStreamIndex = mutable.value.audioIndex,
                    subtitleStreamIndex = mutable.value.subtitleIndex,
                    enableDirectPlay = false,
                    enableDirectStream = false,
                    allowVideoStreamCopy = false
                ),
                paused
            )
        } else {
            output.pauseForApp()
            // Not shown: a log line.
            trace("failure", "reason=$reason requestedMs=$target")
            mutable.value = mutable.value.copy(
                preparing = false,
                error = noPlayableStream(),
                unreached = false
            )
            finishDecision(failed = true)
        }
    }

    /** The conversion ended with nothing sent: whether the original, which did send, gets one more and longer turn. */
    private fun goesBack(end: StartTries.End) = beforeConversion != null &&
        tries.next(StartTries.Stream.Conversion, end, sent = output.received() != 0L) == StartTries.Next.Original

    private suspend fun askOnceMore(source: PlayDecision) {
        // Not shown: a log line.
        trace("start-again", "targetMs=${requested.startPosition.inWholeMilliseconds}")
        askOriginal(requested, source)
    }

    private suspend fun backToOriginal(source: PlayDecision) {
        // Not shown: a log line.
        trace("start-back", "targetMs=${requested.startPosition.inWholeMilliseconds}")
        askOriginal(requireNotNull(beforeConversion), source)
    }

    /** [request] from the same place, with the version and tracks this viewing has now. */
    private suspend fun askOriginal(request: PlaybackRequest, source: PlayDecision) {
        val paused = output.position().paused
        retireStream(releaseOutput = false)
        negotiate(
            request.copy(
                startPosition = requested.startPosition,
                mediaSourceId = source.mediaSourceId,
                audioStreamIndex = mutable.value.audioIndex,
                subtitleStreamIndex = mutable.value.subtitleIndex
            ),
            paused
        )
    }

    private fun converted(after: ConvertedAfter) {
        mutable.value = mutable.value.copy(converted = after)
    }

    private enum class AudioRecovery { Decode, Server }

    fun failed(canRetryWithTranscode: Boolean, source: PlayDecision? = decision, reason: String = "player-error") =
        handleFailure(canRetryWithTranscode, source, reason, null)

    /** PLAY-66: [reason] ended the stream, not the viewing. Asks for [request] again after a wait; false when it is over. */
    private suspend fun reconnect(request: PlaybackRequest, reason: String): Boolean {
        val source = decision ?: reportingDecision
        val wait = PlaybackReconnect.waitMs(reconnectTries, started, source?.isLive == true)
        if (closing || wait == null) return false
        if (reconnectTries++ == 0) pausedWhenLost = lastPosition.paused
        // Not shown: a log line.
        trace("reconnect", "reason=$reason try=$reconnectTries waitMs=$wait targetMs=${request.startPosition.inWholeMilliseconds}")
        mutable.value = mutable.value.copy(preparing = true, reconnecting = true, error = null, unreached = false)
        if (decision != null) retireStream(releaseOutput = false)
        requested = request
        lastPosition = lastPosition.copy(milliseconds = request.startPosition.inWholeMilliseconds)
        standing()
        reconnectTimer?.cancel()
        reconnectTimer = owner.launch {
            delay(wait)
            askAgain()
        }
        return true
    }

    /** Nobody is told where the title stands, so an app closed now would lose it. */
    private suspend fun standing() {
        if (started) gateway.standing(lastPosition.milliseconds * 10_000)
    }

    /** The server is back before the next try was due. */
    fun serverBack() {
        reconnectTimer?.cancel()
        askAgain()
    }

    /** The viewer doesn't wait for the next try. A press while one is under way adds none, and none uses up the player's own. */
    fun askNow() {
        if (asking) return
        reconnectTimer?.cancel()
        askAgain(byViewer = true)
    }

    /** A try at the lost server is under way. */
    @Volatile private var asking = false

    private fun askAgain(byViewer: Boolean = false) = enqueue {
        if (decision == null && mutable.value.reconnecting && mutable.value.error == null) {
            if (byViewer) reconnectTries = minOf(reconnectTries, 1)
            asking = true
            try {
                negotiate(requested, lastPosition.paused)
            } finally {
                asking = false
            }
        }
    }

    /** Whether picture or sound of this viewing ever moved. */
    val hasPlayed: Boolean get() = started

    /** The error's Try again: the same title, version and tracks from the place it stopped, as the original file first. */
    fun retry(asLeft: Boolean = false) = enqueue {
        if (mutable.value.error == null || decision != null) return@enqueue
        // Going on by itself ([asLeft]) keeps a pause; a viewer who asks wants it to play.
        val paused = asLeft && pausedWhenLost
        pausedWhenLost = false
        trace("retry", "targetMs=${lastPosition.milliseconds}")
        // The failure stopped the player for the app, and a film asked for again stood still until somebody pressed Play.
        if (!paused) output.playAgain()
        reconnectTries = 0
        streamBreaks = 0
        fallbackUsed = false
        // A server that came back by itself doesn't begin another round.
        if (!asLeft) tries = StartTries()
        beforeConversion = null
        audioRecoveryRequest = null
        audioRecoveryStage = 0
        // The server heard that the last one stopped, so this one starts for it too.
        started = false
        opened = null
        moving = null
        wasReady = false
        carryPending = trackCarry != null && requested.audioStreamIndex == null && requested.subtitleStreamIndex == null
        mutable.value = mutable.value.copy(seekTargetMs = null, converted = null, reconnecting = false)
        negotiate(
            requested.copy(
                startPosition = lastPosition.milliseconds.milliseconds,
                enableDirectPlay = true,
                enableDirectStream = true,
                allowVideoStreamCopy = true,
                allowAudioStreamCopy = true,
                requireVideoStreamCopy = false
            ),
            paused
        )
    }

    /**
     * PLAY-02: the viewer doesn't wait any longer for a slow start or a stalled picture: the same request again, now, from
     * the same place. While the server is away there is nothing to start over, and [askNow] is the next try at once.
     */
    fun startOver() = enqueue {
        if (closing || decision == null || mutable.value.error != null || !mutable.value.bufferingSlow) return@enqueue
        capture()
        trace("start-over", "targetMs=${lastPosition.milliseconds}")
        tries = StartTries()
        retireStream(releaseOutput = false)
        negotiate(requested.copy(startPosition = lastPosition.milliseconds.milliseconds), lastPosition.paused)
    }

    fun audioFailed(source: PlayDecision? = decision, retryLocally: Boolean = false) = handleFailure(
        true,
        source,
        if (retryLocally) "audio-output-local" else "audio-output",
        if (retryLocally) AudioRecovery.Decode else AudioRecovery.Server
    )

    private fun handleFailure(canRetryWithTranscode: Boolean, source: PlayDecision?, reason: String, audioRecovery: AudioRecovery?) =
        enqueue {
            if (mutable.value.error != null || source !== decision) return@enqueue
            val current = decision ?: return@enqueue
            capture()
            if (audioRecovery != null) {
                if (audioRecoveryStage < 2 && canRetryWithTranscode) {
                    val baseline = audioRecoveryRequest ?: requested.also {
                        audioRecoveryRequest = it
                        audioRecoveryCopiesVideo = AudioOnlyRecovery.hasDirectVideo(current)
                    }
                    val local = audioRecovery == AudioRecovery.Decode && audioRecoveryStage == 0
                    audioRecoveryStage = if (local) 1 else 2
                    // Not shown: a log line.
                    trace("fallback", "reason=$reason audioOnly=true local=$local targetMs=${lastPosition.milliseconds}")
                    retireStream(releaseOutput = false)
                    if (!local) converted(ConvertedAfter.SoundFailure)
                    negotiate(
                        baseline.copy(
                            startPosition = lastPosition.milliseconds.milliseconds,
                            mediaSourceId = current.mediaSourceId,
                            audioStreamIndex = mutable.value.audioIndex,
                            subtitleStreamIndex = mutable.value.subtitleIndex,
                            enableDirectPlay = local && baseline.enableDirectPlay,
                            enableDirectStream = local && baseline.enableDirectStream,
                            allowAudioStreamCopy = local && baseline.allowAudioStreamCopy,
                            requireVideoStreamCopy = !local && audioRecoveryCopiesVideo
                        ),
                        lastPosition.paused
                    )
                } else {
                    // Not shown: a log line.
                    trace("failure", "reason=$reason audioOnly=true targetMs=${lastPosition.milliseconds}")
                    output.pauseForApp()
                    mutable.value = mutable.value.copy(preparing = false, error = noPlayableStream(), unreached = false)
                    finishDecision(failed = true)
                }
                return@enqueue
            }
            val lost = reason == CONNECTION_LOST || reason == CONNECTION_CUT
            // A line that keeps being cut before any of the film: the conversion may get through where the original doesn't.
            var cutTwice = false
            if (lost && ++streamBreaks <= PlaybackReconnect.STREAM_BREAKS) {
                val same = requested.copy(
                    startPosition = lastPosition.milliseconds.milliseconds,
                    mediaSourceId = current.mediaSourceId,
                    audioStreamIndex = mutable.value.audioIndex,
                    subtitleStreamIndex = mutable.value.subtitleIndex
                )
                if (reconnect(same, reason)) return@enqueue
            }
            if (!started && opening(current) && !current.isLive) {
                val sent = output.received() != 0L
                if (current.method == PlayMethod.Transcode) {
                    if (goesBack(if (lost) StartTries.End.Silent else StartTries.End.Broke)) return@enqueue backToOriginal(current)
                } else if (lost && !sent) {
                    val end = if (reason == CONNECTION_CUT) StartTries.End.Cut else StartTries.End.Silent
                    when (tries.next(StartTries.Stream.Original, end, sent = false)) {
                        StartTries.Next.Again -> return@enqueue askOnceMore(current)
                        StartTries.Next.Convert -> cutTwice = true
                        else -> return@enqueue startLost()
                    }
                }
            }
            val retry = (canRetryWithTranscode || cutTwice) && current.method != PlayMethod.Transcode && !fallbackUsed
            // Not shown: a log line.
            trace(if (retry) "fallback" else "failure", "reason=$reason targetMs=${lastPosition.milliseconds}")
            if (retry) retireStream(releaseOutput = false) else finishDecision(failed = true)
            if (retry) {
                fallbackUsed = true
                converted(if (cutTwice) ConvertedAfter.SlowStart else ConvertedAfter.Failure)
                negotiate(
                    requested.copy(
                        startPosition = lastPosition.milliseconds.milliseconds,
                        mediaSourceId = current.mediaSourceId,
                        audioStreamIndex = mutable.value.audioIndex,
                        subtitleStreamIndex = mutable.value.subtitleIndex,
                        enableDirectPlay = false,
                        enableDirectStream = false,
                        allowVideoStreamCopy = false
                    ),
                    lastPosition.paused
                )
            } else {
                output.pauseForApp()
                val message = if (lost) {
                    tr("The video stopped loading. Try again, or go back.")
                } else {
                    noPlayableStream()
                }
                mutable.value = mutable.value.copy(preparing = false, error = message, unreached = false)
            }
        }

    /** The server gave none of it, twice. */
    private suspend fun startLost() {
        // Not shown: a log line.
        trace("failure", "reason=server-silent targetMs=${lastPosition.milliseconds}")
        finishDecision(failed = true)
        output.pauseForApp()
        mutable.value = mutable.value.copy(
            preparing = false,
            bufferingSlow = false,
            serverSilent = false,
            error = tr("The server hasn't sent any of this title. Try again, or go back."),
            unreached = false
        )
    }

    /** Read-only admission for EOS actions that must retain this viewing, such as shared queue continuation. */
    fun acceptsCompletion(source: PlayDecision): Boolean = !closing && !ending && source === decision && mutable.value.error == null

    /** EOS is authoritative even when the server runtime is wrong. Stop must land before played. */
    fun ended(source: PlayDecision? = decision): Boolean {
        if (source == null || !acceptsCompletion(source)) return false
        if (source.isLive && !allowLiveCompletion) {
            output.pauseForApp()
            mutable.value = mutable.value.copy(
                preparing = false,
                error = tr("The live stream ended. Return to channels and tune again."),
                unreached = false
            )
            enqueue { if (source === decision) finishDecision(failed = true) }
            return false
        }
        if (recoversEarlyEnd(source)) return false
        // What plays to its end has played, however short it was.
        val playedThrough = opened === source
        ending = true
        onCompletionPending(output.position().milliseconds, true)
        capture()
        trace("ended", "positionMs=${lastPosition.milliseconds}")
        output.release()
        ticker?.cancel()
        cancelBuffering()
        // This command survives a close queued by navigation immediately after the decoder's EOS.
        commands.trySend {
            if (source === decision && mutable.value.error == null) {
                if (playedThrough && ready && !started) reportStart()
                val stopped = finishDecision()
                if (stopped) {
                    reportPlayed()
                }
                endReported = true
                onFinished(stopped)
            }
            ending = false
        }
        return true
    }

    /**
     * True when [source] was cut off before it played (PLAY-20). It is asked for again, and is nobody's reason to move on:
     * not this viewing's, and not the group's.
     */
    fun recoversEarlyEnd(source: PlayDecision): Boolean {
        val early = (!source.isLive || allowLiveCompletion) &&
            PlaybackStops.endedEarly(
                opened === source,
                requested.startPosition.inWholeMilliseconds * 10_000,
                source.mediaSource.runTimeTicks
            )
        if (early) enqueue { if (source === decision && mutable.value.error == null) recoverStart(source, "ended-before-start") }
        return early
    }

    /** Snapshot before releasing the actual player. Final network work survives the screen's disposal. */
    fun close(afterFinished: () -> Unit = {}) {
        // Back/Stop also cancels a played request that is still waiting on the network.
        nextCompletion?.cancel()
        closeForNext({ false }, afterFinished = afterFinished)
    }

    /**
     * A deliberate card advance completes only while navigation still intends to open the next item. [complete] false
     * (Next pressed before the card's window, PLAY-18) closes like Back: the real position, no Played.
     */
    fun closeForNext(shouldAdvance: () -> Boolean, complete: Boolean = true, afterFinished: () -> Unit) {
        if (closing) return
        val completing =
            complete &&
                !ending &&
                !endReported &&
                started &&
                (decision?.isLive != true || allowLiveCompletion) &&
                mutable.value.error == null &&
                shouldAdvance()
        closing = true
        // Every final report can change resume/watch state, even Back, system Stop,
        // setup failure and disposal. Arm synchronously before navigation can expose detail.
        // EOS already armed this report and may have finished it before close.
        val finalSeekTarget = pendingSeek
        val finalPosition =
            output.position().let {
                when {
                    finalSeekTarget != null -> it.copy(milliseconds = finalSeekTarget)
                    ready -> it
                    // Asking for a stream again: the old one's clock is no longer where the viewer is.
                    decision == null -> it.copy(milliseconds = lastPosition.milliseconds)
                    else -> it.copy(milliseconds = maxOf(it.milliseconds, lastPosition.milliseconds))
                }
            }
        if (!ending && !endReported) onCompletionPending(finalPosition.milliseconds.takeIf { started }, completing)
        trace("close", "positionMs=${output.position().milliseconds} ending=$ending")
        seekTimer?.cancel()
        reconnectTimer?.cancel()
        pendingSeek = null
        lastPosition = finalPosition
        output.release()
        commands.trySend {
            if (!closed) {
                closed = true
                ticker?.cancel()
                cancelBuffering()
                val stopped = finishDecision(completed = { ending || completing && shouldAdvance() })
                // Back/Stop can cancel a switch while the final Stop request is suspended.
                if (stopped && completing && shouldAdvance()) {
                    val completion = owner.launch { reportPlayed() }
                    nextCompletion = completion
                    completion.join()
                    nextCompletion = null
                }
                if (!endReported) onFinished(stopped)
                afterFinished()
                commands.close()
                followUps.toList().joinAll()
                onCleanupDone()
            }
        }
    }

    private suspend fun reportPlayed() {
        var result = gateway.played()
        if (result is ClientResult.Failure) result = gateway.played()
        if (result is ClientResult.Failure) mutable.value = mutable.value.copy(reportError = result.error.message)
    }

    /** Preparations started so far. Written in the command queue, read where a route change is asked for. */
    private val preparations = java.util.concurrent.atomic.AtomicLong()

    private fun enqueue(block: suspend () -> Unit) {
        if (!closing && !ending) commands.trySend { if (!closed && !closing) block() }
    }

    private fun capture() {
        val actual = output.position()
        lastPosition = if (ready) actual else actual.copy(milliseconds = maxOf(actual.milliseconds, lastPosition.milliseconds))
    }

    private suspend fun negotiate(request: PlaybackRequest, paused: Boolean, openWhen: () -> Boolean = { true }) {
        preparations.incrementAndGet()
        requested = request
        trace(
            "prepare",
            "requestedMs=${request.startPosition.inWholeMilliseconds} directPlay=${request.enableDirectPlay} directStream=${request.enableDirectStream}"
        )
        ready = false
        lastPosition = PlaybackPosition(request.startPosition.inWholeMilliseconds, paused)
        mutable.value = mutable.value.copy(preparing = true, error = null, unreached = false, reportError = null)
        val result = gateway.prepare(request)
        // PLAY-31 is asked once per viewing, at its first answer only; a retry or fallback never carries again.
        val carry = carryPending
        carryPending = false
        when (result) {
            is ClientResult.Failure -> {
                trace("failure", "reason=negotiation-${result.error.kind}")
                val network = result.error.kind == app.pictureshow.core.ErrorKind.NETWORK
                if (PlaybackReconnect.unanswered(network, result.error.status) && reconnect(request, "unanswered")) return
                mutable.value = mutable.value.copy(
                    preparing = false,
                    reconnecting = false,
                    error = playbackStartFailureCopy(result.error),
                    unreached = serverUnreached(result.error)
                )
                finishDecision(failed = !closing)
            }
            is ClientResult.Success -> when (val outcome = result.value) {
                is PlayOutcome.Unplayable -> {
                    trace("failure", "reason=no-playable-source")
                    mutable.value = mutable.value.copy(preparing = false, reconnecting = false, error = outcome.message)
                    finishDecision(failed = !closing)
                }
                is PlayOutcome.Play ->
                    if (carry) {
                        carryOrOpen(outcome.decision, request, paused, openWhen)
                    } else {
                        open(outcome.decision, request, paused, openWhen)
                    }
            }
        }
    }

    private fun openingTracks(next: PlayDecision, request: PlaybackRequest): Pair<Int, Int> {
        val source = next.mediaSource
        val streams = source.mediaStreams
        val audio = request.audioStreamIndex?.takeIf { it >= 0 }
            ?: PlaybackMedia.defaultStream(streams, MediaStreamType.Audio, source.defaultAudioStreamIndex, preferredLanguage)
        val subtitle = request.subtitleStreamIndex
            ?: PlaybackMedia.defaultStream(streams, MediaStreamType.Subtitle, source.defaultSubtitleStreamIndex, preferredLanguage)
        return audio to subtitle
    }

    private suspend fun open(next: PlayDecision, request: PlaybackRequest, paused: Boolean, openWhen: () -> Boolean) {
        decision = next
        reportingDecision = next
        val (audio, subtitle) = openingTracks(next, request)
        mutable.value = mutable.value.copy(
            decision = next,
            audioIndex = audio,
            subtitleIndex = subtitle,
            // Another request may be answered with the original again.
            converted = mutable.value.converted.takeIf { next.method == PlayMethod.Transcode }
        )
        if (closing) {
            // PlaybackInfo may already have created an encode even though the screen is gone.
            finishDecision()
        } else if (!openWhen()) {
            retireStream(releaseOutput = false)
        } else {
            try {
                output.open(
                    next,
                    lastPosition.milliseconds,
                    audio,
                    subtitle,
                    if (wasReady || seeking) output.position().paused else paused
                )
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                failed(true, next)
            }
        }
    }

    /**
     * PLAY-31: when the series' latest choice differs from what this episode would play, ask the server again with
     * the source and the carried indices pinned. The carried answer is asked before the first is let go, so a failed or
     * refused one still plays the episode's own answer. A carried type continues the viewer's own choice, so it reports
     * with viewer provenance (PLAY-20) and the server remembers it for this episode too. Back during the lookup goes
     * through [open]'s closing path like any other answer.
     */
    private suspend fun carryOrOpen(first: PlayDecision, request: PlaybackRequest, paused: Boolean, openWhen: () -> Boolean) {
        val lookup = trackCarry
        val sourceId = first.mediaSourceId?.takeIf(String::isNotBlank)
        if (lookup == null || first.isLive || sourceId == null || closing) return open(first, request, paused, openWhen)
        val (audio, subtitle) = openingTracks(first, request)
        val choice = lookup(first.mediaSource, audio, subtitle)
        diagnostic(
            PlaybackDiagnostics.line(
                first,
                "track-carry",
                "audio=${choice?.audioIndex ?: "keep"} subtitle=${choice?.subtitleIndex?.let { if (it < 0) "off" else "$it" } ?: "keep"}"
            )
        )
        if (choice == null || !choice.changes || closing) return open(first, request, paused, openWhen)
        // The server's rule giving no subtitle is its null, which system captions may fill (PLAY-10).
        val carriedSubtitle = if (choice.subtitleComputed && choice.subtitleIndex == -1) {
            gateway.captionFill(first.mediaSource)?.also {
                diagnostic(PlaybackDiagnostics.line(first, "track-carry", "caption-fill=$it"))
            } ?: -1
        } else {
            choice.subtitleIndex
        }
        val carried = request.copy(
            mediaSourceId = sourceId,
            audioStreamIndex = choice.audioIndex ?: request.audioStreamIndex,
            subtitleStreamIndex = carriedSubtitle ?: request.subtitleStreamIndex
        )
        preparations.incrementAndGet()
        val second = when (val again = gateway.prepare(carried)) {
            is ClientResult.Failure -> {
                diagnostic(PlaybackDiagnostics.line(first, "track-carry-failed", "reason=negotiation-${again.error.kind}"))
                null
            }
            is ClientResult.Success -> when (val outcome = again.value) {
                is PlayOutcome.Play -> outcome.decision
                is PlayOutcome.Unplayable -> {
                    diagnostic(PlaybackDiagnostics.line(first, "track-carry-failed", "reason=no-playable-source"))
                    null
                }
            }
        }
        if (second == null) return open(first, request, paused, openWhen)
        // The first answer never opened; let go of anything the server set up for it.
        if (first.method == PlayMethod.Transcode) first.playSessionId?.let { stopEncoding(it) }
        closeLive(first)
        requested = carried
        if (choice.audioIndex != null) audioChosenByViewer = true
        // A subtitle worked out by the server's rule plays like the target's own default and is not reported as chosen.
        if (choice.subtitleIndex != null && !choice.subtitleComputed) subtitleChosenByViewer = true
        open(second, carried, paused, openWhen)
    }

    private fun trace(event: String, fields: String) {
        diagnostic(PlaybackDiagnostics.line(decision ?: reportingDecision, event, fields))
    }

    /** A start or progress report is on its way. */
    private var reporting = false

    private suspend fun reportProgress(start: Boolean = false): ClientResult<Unit> {
        if (!started) return ClientResult.Success(Unit)
        val info = progressInfo()
        val observe =
            reportDiagnostic(
                if (start) "start" else "progress",
                info.positionTicks,
                info.audioStreamIndex,
                info.subtitleStreamIndex,
                info.isPaused
            )
        reporting = true
        try {
            return if (start) gateway.start(info, observe) else gateway.progress(info, observe)
        } finally {
            reporting = false
        }
    }

    /** Capture the same immutable fields/provenance as the body, before suspending in HTTP. */
    private fun reportDiagnostic(
        kind: String,
        positionTicks: Long,
        audio: Int?,
        subtitle: Int?,
        paused: Boolean? = null
    ): (PlaybackHttpOutcome) -> Unit {
        val current = decision ?: reportingDecision
        val sequence = ++reportSequence
        val fields = "seq=$sequence " + app.pictureshow.core.playback.PlaybackReportFields.describe(
            kind,
            positionTicks,
            audio,
            subtitle,
            audioChosenByViewer,
            subtitleChosenByViewer
        )
        val sent = kotlin.time.TimeSource.Monotonic.markNow()
        return { outcome ->
            diagnostic(
                PlaybackDiagnostics.line(
                    current,
                    "report",
                    // Not shown: a log line.
                    "$fields status=${outcome.status ?: "none"} " +
                        "failure=${outcome.failure?.name?.lowercase() ?: "none"} elapsedMs=${sent.elapsedNow().inWholeMilliseconds} paused=${paused ?: "omitted"}"
                )
            )
        }
    }

    private fun progressInfo(): PlaybackProgressInfo {
        capture()
        return PlaybackReports(requireNotNull(decision)).progress(
            lastPosition.milliseconds.milliseconds,
            lastPosition.paused,
            app.pictureshow.core.playback.TrackSelectionReporting.index(mutable.value.audioIndex, audioChosenByViewer),
            app.pictureshow.core.playback.TrackSelectionReporting.index(mutable.value.subtitleIndex, subtitleChosenByViewer),
            canSeek = if (decision?.isLive == true) output.canSeek() else true
        )
    }

    /** Retire an encode, not a viewing. A new PlaybackInfo gets a new id for scoped delayed cleanup. */
    private suspend fun retireStream(releaseOutput: Boolean = true) {
        cancelBuffering()
        ticker?.cancel()
        val current = decision
        if (releaseOutput) output.release() else output.beginSeek()
        ready = false
        decision = null
        if (current?.method == PlayMethod.Transcode) current.playSessionId?.let { stopEncoding(it) }
        current?.let { closeLive(it) }
    }

    private suspend fun finishDecision(
        failed: Boolean = false,
        releaseOutput: Boolean = true,
        completed: () -> Boolean = {
            ending
        }
    ): Boolean {
        cancelBuffering(over = true)
        ticker?.cancel()
        val current = decision ?: reportingDecision ?: return false
        if (releaseOutput) output.release()
        // Leaving soon after a pick keeps it, as long as it was ready to play.
        if (ready && !failed) pickPlayed()
        pickedAtMs = null
        audioPickOwed = false
        subtitleBeforePick = null
        val reports = PlaybackStops.reports(started, failed, current.isLive)
        val stoppedFailed = PlaybackStops.failed(started, failed, current.isLive, current.mediaSource.runTimeTicks)
        if (reports) {
            gateway.leaving(
                PlaybackReports(current).stopped(lastPosition.milliseconds.milliseconds, stoppedFailed).positionTicks,
                completed
            )
        }
        if (ready) reportProgress()
        val stopped = if (reports) {
            reportStopped(PlaybackReports(current).stopped(lastPosition.milliseconds.milliseconds, stoppedFailed))
        } else {
            trace("stop-unstarted", "positionMs=${lastPosition.milliseconds}")
            gateway.leftUnstarted()
            true
        }
        // Retired encodes already have their two scoped DELETEs scheduled.
        if (decision?.method == PlayMethod.Transcode) current.playSessionId?.let { stopEncoding(it) }
        closeLive(current)
        ready = false
        decision = null
        reportingDecision = null
        return stopped
    }

    private suspend fun closeLive(source: PlayDecision) {
        val liveStreamId = source.ownedLiveStreamId ?: return
        // A later acquisition may legitimately return the same live id. Ownership is per negotiation.
        if (!closedLiveSources.add(source)) return
        val result = gateway.closeLiveStream(liveStreamId)
        if (result is ClientResult.Failure) {
            trace("live-cleanup-failure", "kind=${result.error.kind}")
            mutable.value = mutable.value.copy(
                reportError = tr("Could not close the live source: {reason}", "reason" to result.error.message)
            )
        }
    }

    /**
     * A segment request already on its way when the player let go can start a fresh encode just after this DELETE
     * (seen after a fast-forward give-up: the new job ran until the server reaped it), so a second one follows. It also
     * covers a first DELETE that failed. The play session id is never reused by a later negotiation.
     */
    private suspend fun stopEncoding(sessionId: String) {
        gateway.stopEncoding(sessionId)
        followUps.removeAll { it.isCompleted }
        followUps += owner.launch {
            delay(3_000)
            gateway.stopEncoding(sessionId)
        }
    }

    /**
     * Periodic reports retry on the ticker's own schedule, so a single failure is never shown to the viewer. The
     * final stop report is the one that keeps the viewer's place, so it gets one retry before it is surfaced.
     */
    private suspend fun reportStopped(info: PlaybackStopInfo): Boolean {
        var result = gateway.stopped(info, reportDiagnostic("stop", info.positionTicks, null, null))
        if (result is ClientResult.Failure) result = gateway.stopped(info, reportDiagnostic("stop", info.positionTicks, null, null))
        if (result is ClientResult.Failure) mutable.value = mutable.value.copy(reportError = result.error.message)
        return result is ClientResult.Success
    }
}
