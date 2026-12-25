/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package app.pictureshow

import android.content.Context
import android.content.SharedPreferences
import android.os.SystemClock
import android.util.Log
import androidx.compose.foundation.layout.size
import androidx.core.content.edit
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.exoplayer.ExoPlaybackException
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.RenderersFactory
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.extractor.DefaultExtractorsFactory
import app.pictureshow.core.Server
import app.pictureshow.core.playback.FirstFrameAction
import app.pictureshow.core.playback.MediaStreamType
import app.pictureshow.core.playback.PlayDecision
import app.pictureshow.core.playback.PlayMethod
import app.pictureshow.core.playback.TranscodeSeek
import java.util.Locale
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

private val syncNativeVideoGenerations = java.util.concurrent.atomic.AtomicLong()

/** The only layer that owns a decoder. Replacing a source releases the old player and its callbacks first. */
internal class Media3PlaybackOutput(
    private val context: Context,
    private val server: Server,
    private val title: String? = null,
    private val upstream: androidx.media3.datasource.DataSource.Factory? = null,
    private val renderersFactory: RenderersFactory? = null,
    private val subtitleDelay: SubtitleDelay = SubtitleDelay(),
    private val sourceWrapper: (
        (androidx.media3.exoplayer.source.MediaSource.Factory) -> androidx.media3.exoplayer.source.MediaSource.Factory
    )? = null
) : PlaybackOutput {
    /** Group transport is intercepted before UI, media keys or controller commands touch the decoder. */
    var syncRequest: ((String, Long?) -> Boolean)? = null
    internal var syncPrimaryAction: ((Player) -> Boolean)? = null

    /** Deliberate viewer pause needs feedback before a scheduled server response changes native output. */
    var onSyncPauseRequested: () -> Unit = {}
    var syncParticipating: () -> Boolean = { false }
    private var applyingSync = false
    fun <T> applySync(action: () -> T): T {
        val before = applyingSync
        applyingSync = true
        return try {
            action()
        } finally {
            applyingSync = before
        }
    }
    internal fun interceptSync(command: String, positionMs: Long?): Boolean {
        val intercepted = !applyingSync && syncRequest?.invoke(command, positionMs) == true
        if (intercepted && command == "pause") onSyncPauseRequested()
        return intercepted
    }

    /** Main-handler sink callbacks belong to the exact decision, generation and native source. */
    internal fun onSourceAudioOutput(decision: PlayDecision, generation: Long, source: ExoPlayer, encoded: Boolean) {
        if (current === decision && nativeGeneration == generation && activePlayer === source) {
            observeSyncAudioOutput(generation, encoded)
            viewingSpeed.audioOutput(encoded, source)
        }
    }

    private var syncPcmOutput: Boolean? = null
    internal fun observeSyncAudioOutput(generation: Long, encoded: Boolean) {
        if (generation == nativeGeneration && activePlayer != null) syncPcmOutput = !encoded
    }
    internal fun supportsSyncRate(player: Player?): Boolean = app.pictureshow.core.sync.syncPcmRateSupported(
        syncPcmOutput,
        renderersFactory == null,
        player?.isCommandAvailable(Player.COMMAND_SET_SPEED_AND_PITCH) == true
    )

    private val viewingSpeed = ViewingPlaybackSpeed()
    val speed = viewingSpeed.state
    internal fun applySyncRate(rate: Float, player: Player) = viewingSpeed.syncRate(rate, player)
    internal fun endSyncRate() = applySync { viewingSpeed.endSyncRate(mutablePlayer.value) }

    /** SET-27: call before the first player is built. */
    fun startSpeed(value: Float) = viewingSpeed.startAt(value)

    fun setSpeed(value: Float) {
        viewingSpeed.select(value, mutablePlayer.value)
        PlaybackDiagnostics.write("speed requested=$value effective=${speed.value.speed} pitch=1.0 positionMs=${position().milliseconds}")
    }
    private val mutablePlayer = MutableStateFlow<Player?>(null)
    val player = mutablePlayer.asStateFlow()

    private val mutableFrameSource = MutableStateFlow<PictureFrameSource?>(null)

    /** The file playing, for the zoom watch to read frames from on a device that must not copy the screen (PLAY-63). */
    val frameSource = mutableFrameSource.asStateFlow()
    var subtitleDiagnostics: SubtitleCueDiagnostics? = null
        private set
    var onReady: (PlayDecision, PlaybackPosition, Long) -> Unit = { _, _, _ -> }

    /** The picture or sound of this stream has really moved; told once for each stream, by either engine. */
    var onMoved: (PlayDecision) -> Unit = {}
    var onBuffering: (Boolean, PlayDecision) -> Unit = { _, _ -> }
    var onProgress: (PlayDecision) -> Unit = {}
    var onFailure: (Boolean, PlayDecision) -> Unit = { _, _ -> }
    var onAudioFailure: (PlayDecision, Boolean) -> Unit = { source, _ -> onFailure(false, source) }

    /** The server's side of the stream broke off while it played, and the player's own retries are used up. */
    /** The last one: the line stood and was cut, instead of nobody answering. */
    var onConnectionLost: (Boolean, PlayDecision, Boolean) -> Unit = { retryable, source, _ -> onFailure(retryable, source) }
    var onEnded: (PlayDecision) -> Unit = {}
    var onStop: () -> Unit = {}
    var onBandwidthEstimate: (Long, Long) -> Unit = { _, _ -> }

    /**
     * PLAY-61: mpv showed no picture. The host reopens the viewing where it is: on mpv with audio decoded
     * ([FirstFrameAction.WithoutPassthrough]), or on the built-in player ([FirstFrameAction.Platform]).
     */
    var onEngineStalled: (FirstFrameAction) -> Unit = {}
    var matchFrameRate: Boolean = false
    var disabledPassthrough: Set<app.pictureshow.core.playback.PassthroughEncoding> = emptySet()

    /** PLAY-35: read by every player this output builds, so a change applies to the audio playing now. */
    val dialogueBoost = DialogueBoostControl()

    /** SET-33 and SET-34: read by every player this output builds. */
    var tuning: app.pictureshow.core.playback.PlaybackTuning = app.pictureshow.core.playback.PlaybackTuning()
        set(value) {
            field = value.normalized()
            dialogueBoost.gainDb = if (field.downmix) field.downmixBoostDb else 0
        }
    private val softwareVideo get() = tuning.decoder == app.pictureshow.core.playback.DecoderChoice.Software
    private val longerBuffer get() = tuning.buffer == app.pictureshow.core.playback.BufferChoice.Longer
    private val fdDiagnostics = PlaybackFdDiagnostics()
    private var activePlayer: ExoPlayer? = null

    /** PLAY-60: the mpv player and its loopback proxy while a decision negotiated for mpv plays. */
    private var mpv: MpvPlayer? = null
    private var mpvProxy: MpvHttpProxy? = null

    /** Playback info: mpv's own report of its decoders, or null under Media3. */
    /** Whether the mpv engine plays now; set before its player is published and cleared after it is withdrawn. */
    internal val usesMpv: Boolean get() = mpv != null
    internal val mpvReport: MpvReport? get() = mpv?.let { MpvReport(it.hwdec, it.videoCodec, it.audioCodec, it.gamma) }
    private var nativeGeneration = 0L

    /** Actual decoder facts, read only on its application thread; wrappers can retain different pause intent. */
    internal fun syncNativeSnapshot(): SyncNativeRendererState? {
        if (!BuildConfig.DEBUG) return null
        val p = activePlayer ?: return null
        return SyncNativeRendererState(
            nativeGeneration,
            p.playbackState,
            p.playWhenReady,
            p.playbackSuppressionReason,
            p.isLoading,
            p.currentPosition,
            p.bufferedPosition,
            p.totalBufferedDuration,
            p.playbackParameters.speed,
            isPlaying = p.isPlaying
        )
    }

    internal fun traceNative(event: String, fields: String = "") {
        if (!BuildConfig.DEBUG) return
        val p = syncNativeSnapshot()
        Log.d(
            "PictureshowSyncNative",
            "trace-native-$event elapsedMs=${SystemClock.elapsedRealtime()} generation=$nativeGeneration " +
                "state=${p?.playbackState ?: 0} pwr=${p?.playWhenReady} suppression=${p?.suppressionReason ?: -1} " +
                "loading=${p?.isLoading} positionMs=${p?.positionMs ?: -1} bufferedPositionMs=${p?.bufferedPositionMs ?: -1} " +
                "bufferedDurationMs=${p?.bufferedDurationMs ?: -1} foreground=${mutableForeground.value} " +
                "pcm=$syncPcmOutput nativeRate=${p?.playbackRate ?: 1f} exposedRate=${mutablePlayer.value?.playbackParameters?.speed ?: 1f} $fields"
        )
    }
    private var loadDiagnostics: PlaybackLoadDiagnostics? = null
    private val loadHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private val loadSummary = object : Runnable {
        override fun run() {
            loadDiagnostics?.summary()
            if (loadDiagnostics != null) loadHandler.postDelayed(this, 10_000)
        }
    }

    private var playedWatch: PlayedWatch? = null

    /** Server indices of the subtitle files that arrived for the stream opened last; filled on its playback thread. */
    private var subtitlesLoaded: Set<Int> = emptySet()

    override fun subtitleLoaded(index: Int): Boolean {
        val stream = current?.mediaSource?.mediaStreams?.firstOrNull { it.index == index } ?: return true
        return !PlaybackMedia.sideloadedSubtitle(stream) || index in (mpv?.loadedSubtitles ?: subtitlesLoaded)
    }

    private var playback: PlaybackReleaseFence.Playback? = null
    private var reopenState: ReopeningPlayer? = null
    private var livePlayer: LivePlaybackPlayer? = null
    val liveWindow get() = livePlayer?.window
    val liveBufferExpired get() = livePlayer?.bufferExpired == true
    fun observeLiveWindow() {
        livePlayer?.observe()
    }
    fun goLive() {
        livePlayer?.goLive()
    }
    override fun canSeek(): Boolean = livePlayer?.canTimeShift ?: (mutablePlayer.value?.isCurrentMediaItemSeekable == true)
    var onSeek: (Long, PlayDecision) -> Boolean = { _, _ -> false }
    private var current: PlayDecision? = null
    private var saved = PlaybackPosition(0, false)
    private val mutableForeground = MutableStateFlow(true)
    val foreground = mutableForeground.asStateFlow()
    private val mutablePauseIntent = MutableStateFlow(false)
    val pauseIntent = mutablePauseIntent.asStateFlow()

    /** Whether the viewer had paused when the app, or another app taking the audio, last stopped this. The player's state can't tell them apart. */
    private var pausedBeforeApp: Boolean? = null

    /**
     * The viewer's own pause, which the app going away, stopping for a failure or a handoff, or losing the audio to another app isn't.
     * An unplugged headset counts as theirs: pulling it is the viewer's act.
     */
    fun viewerPaused(player: Player? = mutablePlayer.value): Boolean =
        pausedBeforeApp ?: (mutablePauseIntent.value || player?.playWhenReady == false)

    var stopGeneration: Long = 0
        private set

    /** Stop belongs to the viewing, including opens that have not published a player yet. */
    fun setForeground(value: Boolean) {
        traceNative("foreground", "requested=$value")
        if (!value && mutableForeground.value) stopGeneration++
        mutableForeground.value = value
        if (!value) pauseForApp()
        val snapshot = position()
        PlaybackDiagnostics.write("lifecycle foreground=$value paused=${snapshot.paused} positionMs=${snapshot.milliseconds}")
    }

    internal fun playIntent(requested: Boolean): Boolean {
        traceNative("play-intent", "requested=$requested accepted=${!requested || mutableForeground.value}")
        if (requested && !mutableForeground.value) return false
        if (requested) {
            mutablePauseIntent.value = false
            pausedBeforeApp = null
        }
        return requested
    }
    private var completedPosition: PlaybackPosition? = null
    private var audio = -1
    private var subtitle = -1
    private var listener: Player.Listener? = null
    private var mediaSession: PlaybackMediaSession.Handle? = null
    private var subtitleServerStartMs = 0L
    private var physicalEnd: PhysicalPlaybackEnd? = null
    private var deferredMkvCues: DeferredMkvCues? = null
    var passthroughEnabled: Boolean = true
    val subtitleDelayMs: Int get() = subtitleDelay.milliseconds
    private val audioDelay = AudioDelay()

    /** SET-25: what a headset's or the notification's skip moves by; set before the player is built. */
    var skipBackMs = 10_000L
    var skipForwardMs = 10_000L

    /** PLAY-35: applies at once to the engine playing now and to every one this output opens later. */
    fun setDialogueBoost(mode: app.pictureshow.core.playback.DialogueBoostMode) {
        dialogueBoost.mode = mode
        mpv?.dialogueBoost(mode, dialogueBoost.gainDb)
    }

    /** PLAY-64: moves while playing, in the engine playing now and every one this output opens later. */
    fun setAudioDelayMs(milliseconds: Int) {
        if (audioDelay.set(milliseconds)) mpv?.audioDelayMs(audioDelay.milliseconds)
    }

    fun setSubtitleDelayMs(milliseconds: Int) {
        if (!subtitleDelay.set(milliseconds)) return
        mpv?.let { engine ->
            engine.subtitleDelayMs(milliseconds)
            return
        }
        // TextRenderer discards old cue history. Re-read at the current point after offset changes.
        // A one-millisecond nudge avoids ExoPlayer optimizing an exactly identical seek away.
        mutablePlayer.value?.let { active ->
            val position = active.currentPosition.coerceAtLeast(0)
            val target = if (active.duration > 0 && position >= active.duration) (position - 1).coerceAtLeast(0) else position + 1
            active.seekTo(target)
        }
    }

    override fun position(): PlaybackPosition {
        val snapshot = completedPosition ?: mutablePlayer.value?.let(::boundedPlaybackPosition) ?: saved
        return if (mutablePauseIntent.value || !mutableForeground.value) snapshot.copy(paused = true) else snapshot
    }

    override fun received(): Long? = mpvProxy?.received ?: loadDiagnostics?.received
    override fun unanswered(): Boolean = mpvProxy == null && loadDiagnostics?.unanswered == true
    override fun opened(): Boolean = mpvProxy != null || mutablePlayer.value?.currentTracks?.isEmpty != true
    override fun taking(): Boolean = mpvProxy == null && mutablePlayer.value?.isLoading == true

    override fun open(decision: PlayDecision, positionMs: Long, audioIndex: Int, subtitleIndex: Int, paused: Boolean) {
        releasePlayer(closeSession = false)
        nativeGeneration = syncNativeVideoGenerations.incrementAndGet()
        traceNative("open", "requestedMs=$positionMs requestedPaused=$paused")
        current = decision
        val captions = SubtitleCueDiagnostics(decision)
        subtitleDiagnostics = captions
        captions.selected(subtitleIndex, paused, positionMs)
        audio = audioIndex
        subtitle = subtitleIndex
        saved = PlaybackPosition(positionMs, paused || mutablePauseIntent.value || !mutableForeground.value)
        completedPosition = null
        playedWatch = PlayedWatch(loadHandler) { onMoved(decision) }
        // Android 6 has no ConcurrentHashMap.newKeySet.
        val arrived: MutableSet<Int> = java.util.Collections.newSetFromMap(java.util.concurrent.ConcurrentHashMap<Int, Boolean>())
        subtitlesLoaded = arrived
        val subtitleArrived = { stream: Int, attempts: Int ->
            arrived += stream
            captions.loaded(stream, attempts)
        }
        if (decision.engine == app.pictureshow.core.playback.PlaybackEngine.Mpv && MpvAvailability.available) {
            openMpv(decision, positionMs, paused)
            return
        }
        val selector = PictureshowTrackSelector(context, decision.method == PlayMethod.Transcode)
        selector.parameters = selector.buildUponParameters()
            .setPreferredAudioLanguage(Locale.getDefault().language)
            .setPreferredTextLanguage(Locale.getDefault().language)
            .setSelectUndeterminedTextLanguage(false)
            .setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, audio < 0)
            // Publish track groups before selecting the exact server index. Otherwise Media3's
            // language default can briefly start an unselected external subtitle request.
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
            .build()
        val serverSeek = TranscodeSeek.required(decision)
        val videoClock = serverSeek && !TranscodeSeek.audioAlreadyEncodes(decision)
        val startMs = if (serverSeek) TranscodeSeek.startPositionMs(decision, positionMs) else 0
        val media = PlaybackMedia.item(server, decision, title, if (serverSeek) startMs else null)
        PlaybackDiagnostics.write(
            decision,
            "open",
            "requestedMs=$positionMs serverMs=$startMs method=${decision.method} serverSeek=$serverSeek " +
                "route=${if (videoClock) {
                    "progressive-video-clock"
                } else if (serverSeek) {
                    "progressive-encoded-audio"
                } else {
                    "native"
                }} " +
                "path=${media.localConfiguration?.uri?.path}"
        )
        lateinit var next: ExoPlayer
        var videoRenderers = emptyList<EndVideoRenderer>()
        val videoTail = VideoTail()
        val playing = java.util.concurrent.atomic.AtomicBoolean(false)
        fun logVideo(reason: String) {
            videoRenderers.forEach {
                PlaybackDiagnostics.write(
                    decision,
                    "video-end",
                    it.endSnapshot.diagnostic(reason) +
                        " extracted=${videoTail.extracted} tailUs=${videoTail.lastSampleUs} durationUs=${videoTail.durationUs}"
                )
            }
        }
        val endSignal = PlaybackEndSignal({ next.takeIf { activePlayer === it } }) { reason ->
            logVideo(reason)
            if (!decision.isLive) captureCompletedPosition(decision)
            PlaybackDiagnostics.write(decision, "end", "reason=$reason positionMs=${position().milliseconds}")
            onEnded(decision)
        }
        val detector = if (!decision.isLive && decision.method != PlayMethod.Transcode) {
            PhysicalPlaybackEnd(
                requireNotNull(media.localConfiguration).uri,
                canEnd = endSignal::canEnd,
                videoTail = videoTail,
                videoSnapshots = {
                    videoRenderers.filter { it.state != androidx.media3.exoplayer.Renderer.STATE_DISABLED }.map { it.endSnapshot }
                },
                isPlaying = { playing.get() },
                canEndVideoStalled = endSignal::canEndPlaying,
                onVideoStalled = { endSignal.ended("video-stalled") },
                diagnostic = { PlaybackDiagnostics.write(decision, "source-end", it) }
            ) { endSignal.ended("av-drained") }
        } else {
            null
        }
        physicalEnd = detector
        val sourceGeneration = nativeGeneration
        val loads = PlaybackLoadDiagnostics(trace = { message ->
            // Transfer callbacks run on a loader thread. Never read Player fields here.
            if (BuildConfig.DEBUG) Log.d("PictureshowSyncNative", "trace-load generation=$sourceGeneration $message")
        })
        loadDiagnostics = loads
        val sourceData = PlaybackMedia.dataSourceFactory(
            server,
            decision,
            upstream ?: PlaybackMedia.httpFactory(server, decision, nativeHlsMedia = false)
        )
        val dataSources = androidx.media3.datasource.DataSource.Factory {
            sourceData.createDataSource().also { it.addTransferListener(loads) }
        }
        val progressive = androidx.media3.common.util.Util.inferContentTypeForUriAndMimeType(
            requireNotNull(media.localConfiguration).uri,
            media.localConfiguration?.mimeType
        ) == C.CONTENT_TYPE_OTHER
        val primaryDataSources = if (progressive) {
            progressiveBandwidthSources(dataSources, loadHandler, { current === decision && activePlayer === next }, { bitrate, bytes ->
                onBandwidthEstimate(bitrate, bytes)
            })
        } else {
            dataSources
        }
        val mkvCues = if (!decision.isLive && decision.method != PlayMethod.Transcode && progressive) {
            DeferredMkvCues(
                mediaUri = requireNotNull(media.localConfiguration).uri,
                cacheKey = "${server.id}:${decision.mediaSourceId}",
                startPositionMs = positionMs,
                dataSourceFactory = sourceData,
                diagnostic = { PlaybackDiagnostics.write(decision, "mkv-cues", it) }
            )
        } else {
            null
        }
        deferredMkvCues = mkvCues
        val baseExtractors = DefaultExtractorsFactory().apply {
            if (mkvCues?.disableStartupCueSeek == true) {
                setMatroskaExtractorFlags(androidx.media3.extractor.mkv.MatroskaExtractor.FLAG_DISABLE_SEEK_FOR_CUES)
            }
        }
        val wrappedExtractors = mkvCues?.wrapExtractors(baseExtractors) ?: baseExtractors
        val extractors = if (videoClock) {
            VideoClockExtractorsFactory { PlaybackDiagnostics.write(decision, "video-clock", it) }
        } else {
            if (detector != null) VideoTailExtractorsFactory(videoTail, wrappedExtractors) else wrappedExtractors
        }
        val sourceFactory = DefaultMediaSourceFactory(context, extractors)
            .setDataSourceFactory(detector?.sourceFactory(primaryDataSources) ?: primaryDataSources)
        val baseRenderers =
            renderersFactory
                ?: PictureshowRenderersFactory(
                    context,
                    subtitleDelay,
                    passthroughEnabled,
                    captions,
                    disabledPassthrough,
                    dialogueBoost,
                    audioDelay,
                    softwareVideo,
                    app.pictureshow.core.playback.Hdr10Base.has(decision.mediaSource)
                ) { encoded ->
                    loadHandler.post {
                        onSourceAudioOutput(decision, sourceGeneration, next, encoded)
                    }
                }
        val renderers = RenderersFactory { handler, video, audio, text, metadata ->
            val created = baseRenderers.createRenderers(handler, video, audio, text, metadata)
            videoRenderers = created.filterIsInstance<EndVideoRenderer>()
            val monitored = VideoEndDiagnostics { logVideo("audio-drained-video-pending") }.wrap(created)
            val final = detector?.wrap(monitored, handler) ?: monitored
            final.map { renderer ->
                if (renderer.trackType == C.TRACK_TYPE_TEXT) {
                    OptionalSubtitleRenderer(renderer) {
                        val av = final.filter {
                            it.trackType in listOf(C.TRACK_TYPE_VIDEO, C.TRACK_TYPE_AUDIO) &&
                                it.state != androidx.media3.exoplayer.Renderer.STATE_DISABLED
                        }
                        av.isNotEmpty() && av.all { it.isEnded }
                    }
                } else {
                    renderer
                }
            }.toTypedArray()
        }
        val playbackThread = PlaybackReleaseFence.playback(context)
        playback = playbackThread
        fdDiagnostics.opened(playbackThread::hasUnfinishedPredecessors)
        next = try {
            ExoPlayer.Builder(context, renderers)
                .setPlaybackLooper(playbackThread.looper)
                .setTrackSelector(selector)
                .setMediaSourceFactory(sourceWrapper?.invoke(sourceFactory) ?: sourceFactory)
                .setLoadControl(createPictureshowLoadControl(longerBuffer))
                .setSeekBackIncrementMs(skipBackMs)
                .setSeekForwardIncrementMs(skipForwardMs)
                .build()
        } catch (failure: Throwable) {
            deferredMkvCues?.cancel()
            deferredMkvCues = null
            playbackThread.abortConstruction()
            playback = null
            throw failure
        }
        next.setVideoChangeFrameRateStrategy(
            if (matchFrameRate) C.VIDEO_CHANGE_FRAME_RATE_STRATEGY_ONLY_IF_SEAMLESS else C.VIDEO_CHANGE_FRAME_RATE_STRATEGY_OFF
        )
        activePlayer = next
        subtitleServerStartMs = if (serverSeek) startMs else 0
        updateSubtitleOffset(subtitleIndex)
        next.setAudioAttributes(AudioAttributes.DEFAULT, true)
        next.setHandleAudioBecomingNoisy(true)
        next.addAnalyticsListener(loads)
        loadHandler.postDelayed(loadSummary, 10_000)
        next.addAnalyticsListener(object : androidx.media3.exoplayer.analytics.AnalyticsListener {
            override fun onBandwidthEstimate(
                eventTime: androidx.media3.exoplayer.analytics.AnalyticsListener.EventTime,
                totalLoadTimeMs: Int,
                totalBytesLoaded: Long,
                bitrateEstimate: Long
            ) {
                if (!progressive && current === decision && totalLoadTimeMs > 0) onBandwidthEstimate(bitrateEstimate, totalBytesLoaded)
            }
            private var firstVideoDecoder = true
            override fun onVideoDecoderInitialized(
                eventTime: androidx.media3.exoplayer.analytics.AnalyticsListener.EventTime,
                decoderName: String,
                initializedTimestampMs: Long,
                initializationDurationMs: Long
            ) {
                if (activePlayer === next && firstVideoDecoder) {
                    firstVideoDecoder = false
                    PlaybackDiagnostics.write(
                        decision,
                        "video-decoder",
                        "name=$decoderName initMs=$initializationDurationMs " +
                            playbackThread.videoInitFields(initializedTimestampMs, initializationDurationMs)
                    )
                }
            }

            override fun onAudioDecoderInitialized(
                eventTime: androidx.media3.exoplayer.analytics.AnalyticsListener.EventTime,
                decoderName: String,
                initializedTimestampMs: Long,
                initializationDurationMs: Long
            ) {
                if (activePlayer ===
                    next
                ) {
                    PlaybackDiagnostics.write(decision, "audio-decoder", "name=$decoderName initMs=$initializationDurationMs")
                }
            }

            override fun onAudioUnderrun(
                eventTime: androidx.media3.exoplayer.analytics.AnalyticsListener.EventTime,
                bufferSize: Int,
                bufferSizeMs: Long,
                elapsedSinceLastFeedMs: Long
            ) {
                if (activePlayer === next) {
                    PlaybackDiagnostics.write(
                        decision,
                        "audio-underrun",
                        "bytes=$bufferSize bufferMs=$bufferSizeMs sinceFeedMs=$elapsedSinceLastFeedMs bufferedMs=${next.totalBufferedDuration}"
                    )
                }
            }
        })
        // Set decoder parameters before the stateful wrappers can snapshot an empty, idle player.
        viewingSpeed.apply(next)
        val gated = ReleaseGatedPlayer(next)
        val managed = ReopeningPlayer(gated, ::playIntent)
        reopenState = managed
        val timeline = if (serverSeek) {
            TranscodeSeekPlayer(managed, positionMs, requireNotNull(decision.mediaSource.runTimeTicks) / 10_000) { target ->
                onSeek(target, decision)
            }
        } else if (decision.isLive) {
            LivePlaybackPlayer(managed).also { livePlayer = it }
        } else {
            managed
        }
        val exposed = SyncTransportPlayer(timeline, ::interceptSync)
        var initialReady = false
        var initialTargetMs = positionMs
        listener = object : Player.Listener {
            override fun onPlaybackParametersChanged(playbackParameters: androidx.media3.common.PlaybackParameters) {
                if (activePlayer === next) {
                    traceNative("parameters", "reportedRate=${playbackParameters.speed}")
                    viewingSpeed.observed(playbackParameters, next.playbackParameters)
                }
            }

            override fun onRenderedFirstFrame() {
                if (BuildConfig.DEBUG && activePlayer === next) {
                    Log.d(
                        "PictureshowPlayback",
                        "first-frame uptimeMs=${SystemClock.elapsedRealtime()} positionMs=${position().milliseconds}"
                    )
                }
            }

            override fun onEvents(player: Player, events: Player.Events) {
                if (activePlayer === next) {
                    traceNative("events", "eventCount=${events.size()}")
                    playing.set(player.isPlaying)
                    playedWatch?.look(player)
                    livePlayer?.observe()
                    onBuffering(player.playbackState == Player.STATE_BUFFERING && player.playWhenReady, decision)
                }
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                if (activePlayer !== next) return
                traceNative("state", "reportedState=$playbackState")
                if (playbackState == Player.STATE_BUFFERING || playbackState == Player.STATE_READY) {
                    PlaybackDiagnostics.write(
                        decision,
                        "buffer-state",
                        "state=$playbackState bufferedMs=${next.totalBufferedDuration} loading=${next.isLoading} positionMs=${position().milliseconds}"
                    )
                }
                if (playbackState == Player.STATE_READY) {
                    val readyPosition = position()
                    val readyTargetMs = initialTargetMs
                    PlaybackDiagnostics.write(
                        decision,
                        "ready",
                        "requestedMs=$readyTargetMs appliedMs=${readyPosition.milliseconds} paused=${readyPosition.paused} foreground=${mutableForeground.value} seekable=${next.isCurrentMediaItemSeekable} durationMs=${exposed.duration}"
                    )
                    if (!initialReady) {
                        initialReady = true
                        mkvCues?.onFirstReady()
                        // Stop the loader immediately, before a zero-reset source can keep playing.
                        // stop() retains playWhenReady so recovery preserves the viewer's pause intent.
                        if (!startPositionApplied(readyTargetMs, readyPosition.milliseconds)) {
                            managed.beginReopen()
                            next.stop()
                        }
                    }
                    onReady(decision, readyPosition, readyTargetMs)
                }
                if (playbackState == Player.STATE_ENDED) endSignal.ended()
            }
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                if (activePlayer === next) {
                    PlaybackDiagnostics.write(
                        decision,
                        "play-state",
                        "playing=$isPlaying paused=${position().paused} foreground=${mutableForeground.value} positionMs=${position().milliseconds}"
                    )
                }
            }
            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                if (activePlayer === next) {
                    traceNative("pwr", "reportedPwr=$playWhenReady reason=$reason")
                    // Another app took the audio for good and the player stopped itself. It was playing, so the viewer hadn't paused.
                    if (reason == Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_FOCUS_LOSS && !playWhenReady) pausedBeforeApp = false
                    onProgress(decision)
                    // Media3 may reach ENDED after a paused seek. Play completes the held item;
                    // the published wrapper prevents the usual Play-at-ENDED rewind.
                    if (playWhenReady && next.playbackState == Player.STATE_ENDED) endSignal.ended()
                }
            }
            override fun onPositionDiscontinuity(oldPosition: Player.PositionInfo, newPosition: Player.PositionInfo, reason: Int) {
                if (activePlayer === next) {
                    traceNative("discontinuity", "oldMs=${oldPosition.positionMs} newMs=${newPosition.positionMs} reason=$reason")
                    if (reason == Player.DISCONTINUITY_REASON_SEEK) {
                        detector?.invalidate()
                        if (!serverSeek) {
                            initialTargetMs = newPosition.positionMs
                            onSeek(newPosition.positionMs, decision)
                        }
                    }
                    onProgress(decision)
                }
            }
            override fun onTracksChanged(tracks: Tracks) {
                if (activePlayer === next) {
                    captions.tracks(decision.mediaSource.mediaStreams, tracks.groups.filter { it.type == C.TRACK_TYPE_TEXT })
                    if (decision.method != PlayMethod.Transcode) selectTrack(MediaStreamType.Audio, audio, false)
                    val selected = decision.mediaSource.mediaStreams.firstOrNull {
                        it.index == subtitle &&
                            it.type == MediaStreamType.Subtitle
                    }
                    if (selected?.deliveryMethod != app.pictureshow.core.playback.SubtitleDeliveryMethod.Encode) {
                        selectTrack(MediaStreamType.Subtitle, subtitle, false)
                    }
                }
            }
            override fun onPlayerError(error: PlaybackException) {
                if (activePlayer !== next) return
                if (decision.isLive && error.errorCode == PlaybackException.ERROR_CODE_BEHIND_LIVE_WINDOW) {
                    livePlayer?.expired()
                    onProgress(decision)
                    return
                }
                if (activePlayer === next) {
                    traceNative("error", "code=${error.errorCode} type=${(error as? ExoPlaybackException)?.type ?: -1}")
                    detector?.invalidate()
                    // Never display/log the exception: upstream source errors include request URLs.
                    val retryable = error is ExoPlaybackException &&
                        error.type in listOf(ExoPlaybackException.TYPE_SOURCE, ExoPlaybackException.TYPE_RENDERER)
                    PlaybackDiagnostics.write(
                        decision,
                        "player-error",
                        "code=${error.errorCode} type=${(error as? ExoPlaybackException)?.type ?: -1} retryable=$retryable positionMs=${position().milliseconds}"
                    )
                    val refusal = generateSequence<Throwable>(error) {
                        it.cause
                    }.filterIsInstance<EncodedAudioOutputRefused>().firstOrNull()
                    val changed = refusal?.let { AudioOutputFailures(context).reject(it.encoding, it.route) } == true
                    val audioError = error.errorCode in setOf(
                        PlaybackException.ERROR_CODE_AUDIO_TRACK_INIT_FAILED,
                        PlaybackException.ERROR_CODE_AUDIO_TRACK_WRITE_FAILED
                    ) ||
                        (
                            error is ExoPlaybackException &&
                                error.type == ExoPlaybackException.TYPE_RENDERER &&
                                error.rendererFormat?.sampleMimeType?.startsWith("audio/") == true
                            )
                    if (audioError) {
                        PlaybackDiagnostics.write(decision, "audio-recovery", "encoding=${refusal?.encoding ?: -1} rejected=$changed")
                        onAudioFailure(decision, changed)
                    } else if (!decision.isLive && serverUnanswered(error)) {
                        onConnectionLost(retryable, decision, lineWasCut(error))
                    } else {
                        onFailure(retryable, decision)
                    }
                }
            }
        }.also(exposed::addListener)
        // Only a whole file the server sends as it is can be read at any offset; a conversion or a live stream can't.
        mutableFrameSource.value = if (progressive && !serverSeek && decision.method == PlayMethod.DirectPlay && !decision.isLive) {
            PictureFrameSource(requireNotNull(media.localConfiguration).uri, sourceData, decision.itemId, decision.mediaSource.id)
        } else {
            null
        }
        mutablePlayer.value = exposed
        if (decision.method == PlayMethod.Transcode &&
            !serverSeek &&
            androidx.media3.common.util.Util.inferContentTypeForUriAndMimeType(
                requireNotNull(media.localConfiguration).uri,
                media.localConfiguration?.mimeType
            ) == C.CONTENT_TYPE_HLS
        ) {
            val segmentData = PlaybackMedia.dataSourceFactory(server, decision, upstream ?: PlaybackMedia.httpFactory(server, decision))
            val segments = androidx.media3.datasource.DataSource.Factory {
                segmentData.createDataSource().also { it.addTransferListener(loads) }
            }
            val hls = HlsPreparationSource.create(media, dataSources, segments, subtitleArrived) { requestedUs, prepareUs ->
                PlaybackDiagnostics.write(decision, "hls-bootstrap", "requestedUs=$requestedUs prepareUs=$prepareUs")
            }
            next.setMediaSource(hls, if (decision.isLive) C.TIME_UNSET else positionMs)
        } else {
            val unclipped = media.buildUpon().setSubtitleConfigurations(emptyList()).build()
            val primary = sourceFactory.createMediaSource(unclipped)
            val merged = IndependentSubtitleSource.merge(primary, media, dataSources, subtitleArrived)
            val source = if (serverSeek && positionMs > startMs) {
                androidx.media3.exoplayer.source.ClippingMediaSource.Builder(merged)
                    .setStartPositionMs(positionMs - startMs).setAllowUnseekableMedia(true).build()
            } else {
                merged
            }
            next.setMediaSource(
                source,
                if (decision.isLive) {
                    C.TIME_UNSET
                } else if (serverSeek) {
                    0
                } else {
                    positionMs
                }
            )
        }
        next.playWhenReady =
            app.pictureshow.core.playback.PlaybackVisibility.playWhenReady(
                !paused && !syncParticipating(),
                true,
                mutableForeground.value,
                mutablePauseIntent.value
            )
        // Publish a prepared replacement: IDLE would advertise no media to external controllers.
        gated.hold()
        playbackThread.prepare {
            if (activePlayer === next) gated.prepareAfterRelease()
        }
        val existingSession = mediaSession
        if (existingSession == null) {
            mediaSession = PlaybackMediaSession.open(context, exposed) { onStop() }
        } else {
            existingSession.replacePlayer(exposed)
        }
        mediaSession?.onPrimaryAction = { current -> syncPrimaryAction?.invoke(current) == true }
    }

    @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
    private fun openMpv(decision: PlayDecision, positionMs: Long, paused: Boolean) {
        val proxy = MpvHttpProxy(server, PlaybackMedia.httpClient(server, decision, nativeHlsMedia = false))
        mpvProxy = proxy
        val url = requireNotNull(proxy.local(decision.url)) { "The stream is not on the server's origin." }
        val subtitles = decision.mediaSource.mediaStreams.filter(PlaybackMedia::sideloadedSubtitle).mapNotNull { stream ->
            val delivery = app.pictureshow.core.playback.PlayDecisions.resolve(server, requireNotNull(stream.deliveryUrl))
            proxy.local(delivery)?.let { stream to it }
        }
        // PLAY-61: after passthrough showed no picture, the rest of this viewing decodes its audio, and later viewings
        // decode the format that stalled, in this run and later ones.
        val spdif = if (passthroughEnabled && decodedAudioFor != decision.itemId) {
            MpvPassthroughStalls.load(context)
            mpvPassthrough(context, disabledPassthrough) - MpvPassthroughStalls.formats
        } else {
            emptyList()
        }
        val source = MpvSource(
            url = url,
            title = title,
            itemId = decision.itemId,
            startMs = if (decision.isLive) 0 else positionMs,
            durationMs = decision.mediaSource.runTimeTicks?.div(10_000),
            streams = decision.mediaSource.mediaStreams,
            externalSubtitles = subtitles,
            transcoding = decision.method == PlayMethod.Transcode,
            spdif = spdif,
            subtitles = mpvSubtitles,
            softwareVideo = softwareVideo,
            longerBuffer = longerBuffer,
            skipBackMs = skipBackMs,
            skipForwardMs = skipForwardMs,
            // A live channel has its own words for ending.
            cut = { !decision.isLive && proxy.cut }
        )
        val next = try {
            MpvPlayer(context, source)
        } catch (failure: IllegalStateException) {
            proxy.close()
            mpvProxy = null
            PlaybackDiagnostics.write(decision, "player-error", "engine=mpv start-failed")
            onFailure(false, decision)
            return
        }
        mpv = next
        next.subtitleDelayMs(subtitleDelay.milliseconds)
        if (audioDelay.milliseconds != 0) next.audioDelayMs(audioDelay.milliseconds)
        if (dialogueBoost.mode != app.pictureshow.core.playback.DialogueBoostMode.Off || dialogueBoost.gainDb > 0) {
            next.dialogueBoost(dialogueBoost.mode, dialogueBoost.gainDb)
        }
        PlaybackDiagnostics.write(
            decision,
            "open",
            "requestedMs=$positionMs method=${decision.method} engine=mpv spdif=${spdif.joinToString(",")}"
        )
        next.onFirstFrameAction = { action ->
            if (mpv === next) {
                val at = position()
                PlaybackDiagnostics.write(
                    decision,
                    "engine-watchdog",
                    "action=$action hwdec=${next.hwdec} codec=${next.videoCodec} positionMs=${at.milliseconds}"
                )
                if (action == FirstFrameAction.WithoutPassthrough) {
                    decodedAudioFor = decision.itemId
                    MpvPassthroughStalls.stalled(next.audioCodec)
                }
                onEngineStalled(action)
            }
        }
        next.selectStream(MediaStreamType.Audio, audio)
        next.selectStream(MediaStreamType.Subtitle, subtitle)
        // SET-27: the speed this viewing started at or was given; mpv opens at 1x by itself.
        if (speed.value.speed != 1f) viewingSpeed.apply(next)
        val managed = ReopeningPlayer(next, ::playIntent)
        reopenState = managed
        val exposed = managed
        var initialReady = false
        listener = object : Player.Listener {
            override fun onEvents(player: Player, events: Player.Events) {
                if (mpv !== next) return
                playedWatch?.look(player)
                onBuffering(player.playbackState == Player.STATE_BUFFERING && player.playWhenReady, decision)
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                if (mpv !== next) return
                if (playbackState == Player.STATE_READY) {
                    val ready = position()
                    if (!initialReady) {
                        initialReady = true
                        PlaybackDiagnostics.write(
                            decision,
                            "ready",
                            "requestedMs=$positionMs appliedMs=${ready.milliseconds} paused=${ready.paused} engine=mpv hwdec=${next.hwdec}"
                        )
                    }
                    onReady(decision, ready, positionMs)
                }
                if (playbackState == Player.STATE_ENDED && exposed.playWhenReady) {
                    if (!decision.isLive) captureCompletedPosition(decision)
                    PlaybackDiagnostics.write(decision, "end", "reason=mpv-eof positionMs=${position().milliseconds}")
                    onEnded(decision)
                }
            }

            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                if (mpv === next) onProgress(decision)
            }

            override fun onPositionDiscontinuity(oldPosition: Player.PositionInfo, newPosition: Player.PositionInfo, reason: Int) {
                if (mpv !== next) return
                if (reason == Player.DISCONTINUITY_REASON_SEEK) onSeek(newPosition.positionMs, decision)
                onProgress(decision)
            }

            override fun onPlayerError(error: PlaybackException) {
                if (mpv !== next) return
                PlaybackDiagnostics.write(
                    decision,
                    "player-error",
                    "engine=mpv code=${error.errorCode} positionMs=${position().milliseconds}"
                )
                val nothingCame = mpvProxy?.let { it.unanswered && it.received == 0L } == true
                if (nothingCame || error.errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED) {
                    onConnectionLost(false, decision, nothingCame && mpvProxy?.lineCut == true)
                } else {
                    onFailure(false, decision)
                }
            }
        }.also(exposed::addListener)
        mutableFrameSource.value = null
        mutablePlayer.value = exposed
        exposed.playWhenReady =
            app.pictureshow.core.playback.PlaybackVisibility.playWhenReady(
                !paused,
                true,
                mutableForeground.value,
                mutablePauseIntent.value
            )
        exposed.prepare()
        val existingSession = mediaSession
        if (existingSession == null) {
            mediaSession = PlaybackMediaSession.open(context, exposed) { onStop() }
        } else {
            existingSession.replacePlayer(exposed)
        }
    }

    /** PLAY-61: the item whose mpv opens decode audio, after passthrough showed no picture. */
    private var decodedAudioFor: String? = null

    /** SET-15's subtitle look, which mpv draws itself (see [mpvSubtitleOptions]). */
    var mpvSubtitles: SubtitleAppearance = SubtitleAppearance()

    /** A change made while watching. Media3's subtitles are drawn by the screen; mpv has to be told. */
    fun setSubtitleAppearance(appearance: SubtitleAppearance) {
        mpvSubtitles = appearance
        mpv?.subtitleAppearance(appearance)
    }

    override fun reselect(type: MediaStreamType, index: Int) {
        if (type == MediaStreamType.Subtitle) {
            val snapshot = position()
            subtitleDiagnostics?.selected(index, snapshot.paused, snapshot.milliseconds)
        }
    }

    override fun select(type: MediaStreamType, index: Int): Boolean = selectTrack(type, index, true)

    private fun selectTrack(type: MediaStreamType, index: Int, choice: Boolean): Boolean {
        mpv?.let { engine ->
            if (!engine.selectStream(type, index)) return false
            if (type == MediaStreamType.Audio) audio = index else subtitle = index
            return true
        }
        val active = activePlayer ?: return false
        val trackType = if (type == MediaStreamType.Audio) C.TRACK_TYPE_AUDIO else C.TRACK_TYPE_TEXT
        val parameters = active.trackSelectionParameters.buildUpon()
        val next = if (index < 0) {
            parameters.setTrackTypeDisabled(trackType, true).clearOverridesOfType(trackType).build()
        } else {
            val stream = current?.mediaSource?.mediaStreams?.firstOrNull { it.type == type && it.index == index } ?: return false
            val chosen = PlaybackTracks.find(
                current?.mediaSource?.mediaStreams.orEmpty(),
                stream,
                active.currentTracks.groups.filter { it.type == trackType }
            ) ?: return false
            if (!chosen.first.isTrackSupported(chosen.second, false)) return false
            parameters.setTrackTypeDisabled(trackType, false)
                .setOverrideForType(TrackSelectionOverride(chosen.first.mediaTrackGroup, chosen.second)).build()
        }
        if (type == MediaStreamType.Audio) {
            audio = index
        } else {
            subtitle = index
            if (choice) subtitleDiagnostics?.selected(index, !active.playWhenReady, position().milliseconds)
            // The playback thread may reset the text renderer as soon as this command is posted.
            // Publish its new clock first, or a full-file -> rebased switch can reset at the old
            // full-file time and discard every newly selected cue as preceding the reset.
            updateSubtitleOffset(index)
        }
        if (next != active.trackSelectionParameters) active.trackSelectionParameters = next
        return true
    }

    private fun updateSubtitleOffset(index: Int) {
        val stream = current?.mediaSource?.mediaStreams?.firstOrNull {
            it.type == MediaStreamType.Subtitle && it.index == index
        }
        subtitleDelay.sourceStartMs = app.pictureshow.core.playback.ExternalSubtitleLoading.sourceOffsetMs(
            stream != null && PlaybackMedia.subtitleUsesFullTimeline(server, stream),
            subtitleServerStartMs
        )
    }

    /** Snapshot before EOS releases the decoder; both the UI and Stop use this same final clock. */
    private fun captureCompletedPosition(decision: PlayDecision) {
        val exposed = mutablePlayer.value ?: activePlayer ?: return
        val raw = exposed.currentPosition
        val duration = exposed.duration
        completedPosition = PlaybackPosition(completedPlaybackPosition(raw, duration), !exposed.playWhenReady)
        PlaybackDiagnostics.write(
            decision,
            "end-position",
            "rawMs=$raw streamDurationMs=$duration serverRuntimeMs=${decision.mediaSource.runTimeTicks?.div(10_000)} " +
                "finalMs=${completedPosition?.milliseconds}"
        )
    }

    override fun pauseForApp() {
        traceNative("pause-for-app")
        val viewer = viewerPaused()
        pause()
        pausedBeforeApp = viewer
    }

    override fun playAgain() {
        playIntent(true)
    }

    override fun pause() {
        traceNative("pause-request")
        pausedBeforeApp = null
        mutablePauseIntent.value = true
        saved = saved.copy(paused = true)
        completedPosition = completedPosition?.copy(paused = true)
        mutablePlayer.value?.pause()
        activePlayer?.pause()
    }

    override fun beginSeek() {
        if (mpv != null) return
        traceNative("begin-seek")
        physicalEnd?.invalidate()
        reopenState?.beginReopen()
        activePlayer?.stop()
    }

    override fun release() = releasePlayer(closeSession = true)

    private fun releasePlayer(closeSession: Boolean) {
        syncPcmOutput = null
        viewingSpeed.endSyncRate(null)
        traceNative("release", "closeSession=$closeSession")
        playedWatch?.stop()
        playedWatch = null
        loadHandler.removeCallbacks(loadSummary)
        loadDiagnostics?.summary(final = true)
        loadDiagnostics = null
        physicalEnd?.invalidate()
        physicalEnd = null
        deferredMkvCues?.cancel()
        deferredMkvCues = null
        mutableFrameSource.value = null
        mpv?.let { engine ->
            val exposed = mutablePlayer.value
            saved = position()
            mutablePlayer.value = null
            subtitlesLoaded = engine.loadedSubtitles
            mpv = null
            listener?.let { exposed?.removeListener(it) }
            listener = null
            reopenState = null
            if (closeSession) {
                mediaSession?.close()
                mediaSession = null
            }
            // Through the wrapper, so it drops its own listener on the engine too.
            exposed?.release() ?: engine.release()
            mpvProxy?.close()
            mpvProxy = null
            return
        }
        val active = activePlayer
        if (active == null) {
            if (closeSession) {
                mediaSession?.close()
                mediaSession = null
            }
            return
        }
        val exposed = mutablePlayer.value
        if (!closeSession) reopenState?.beginReopen()
        saved = position()
        mutablePlayer.value = null
        activePlayer = null
        listener?.let { exposed?.removeListener(it) }
        if (closeSession) {
            mediaSession?.close()
            mediaSession = null
        }
        active.stop()
        requireNotNull(playback).release(active, requireNotNull(current))
        playback = null
        reopenState = null
        livePlayer = null
        listener = null
    }
}

/** The app-thread seek mask is BUFFERING before the playback thread has reset the old renderers. */
internal class PlaybackEndSignal(private val currentPlayer: () -> Player?, private val onEnd: (String) -> Unit) {
    private var sent = false
    fun canEnd(): Boolean {
        val player = currentPlayer() ?: return false
        return !sent &&
            player.playerError == null &&
            player.playWhenReady &&
            (player.playbackState == Player.STATE_READY || player.playbackState == Player.STATE_ENDED)
    }

    // Called on the app thread: pause/suppression masks can precede onEvents publication.
    fun canEndPlaying(): Boolean = canEnd() && currentPlayer()?.isPlaying == true

    fun ended(reason: String = "media3-eos") {
        if (!canEnd()) return
        sent = true
        onEnd(reason)
    }
}

/**
 * PLAY-61: passthrough formats that left mpv without a picture on this device, in mpv's `audio-spdif` names. On the
 * household projector AC-3 passes through but E-AC-3 (a 192 kHz IEC 61937 stream) never starts (OBSERVED), so only the
 * format that stalled is decoded from then on. Kept across app runs, so each new run doesn't wait out the watchdog
 * again, and forgotten when the app's version changes (a new build may carry a fixed mpv).
 */
internal object MpvPassthroughStalls {
    private const val PREFS = "mpv-passthrough-stalls"
    private const val KEY_VERSION = "version"
    private const val KEY_FORMATS = "formats"

    @Volatile var formats: Set<String> = emptySet()
        private set

    @Volatile private var stored: SharedPreferences? = null

    /** Reads the stalls this device remembered, once per run; [version] identifies the app build. */
    @Synchronized
    fun load(context: Context, version: String = "${BuildConfig.VERSION_NAME}+${BuildConfig.VERSION_CODE}") {
        if (stored != null) return
        val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (prefs.getString(KEY_VERSION, null) == version) {
            formats = formats + prefs.getStringSet(KEY_FORMATS, emptySet()).orEmpty()
        }
        prefs.edit {
            putString(KEY_VERSION, version)
            putStringSet(KEY_FORMATS, formats)
        }
        stored = prefs
    }

    /** mpv's `audio-spdif` names that carry an audio track of [codec]; DTS covers DTS-HD, which mpv reports as dts. */
    fun spdifNames(codec: String?): Set<String> = when (codec?.lowercase()) {
        "ac3" -> setOf("ac3")
        "eac3" -> setOf("eac3")
        "dts" -> setOf("dts", "dts-hd")
        "truehd" -> setOf("truehd")
        else -> emptySet()
    }

    /** [codec] is mpv's name for the audio track that stalled. */
    @Synchronized
    fun stalled(codec: String?) {
        formats = formats + spdifNames(codec)
        stored?.edit { putStringSet(KEY_FORMATS, formats) }
    }

    /** Forgets this run's state (tests); what the device stored stays. */
    @Synchronized
    fun clear() {
        formats = emptySet()
        stored = null
    }
}

/** What mpv reports about its own decoding, for Playback info (PLAY-26/60). */
internal data class MpvReport(val hwdec: String?, val videoCodec: String?, val audioCodec: String?, val gamma: String?)

/** Encoded formats mpv may send to the receiver: what the route accepts, minus what the viewer turned off (SET-16). */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
internal fun mpvPassthrough(context: Context, disabled: Set<app.pictureshow.core.playback.PassthroughEncoding>): List<String> {
    @Suppress("DEPRECATION")
    val capabilities = androidx.media3.exoplayer.audio.AudioCapabilities.getCapabilities(context)
    val pairs = listOf(
        app.pictureshow.core.playback.PassthroughEncoding.AC3 to (C.ENCODING_AC3 to "ac3"),
        app.pictureshow.core.playback.PassthroughEncoding.EAC3 to (C.ENCODING_E_AC3 to "eac3"),
        app.pictureshow.core.playback.PassthroughEncoding.DTS to (C.ENCODING_DTS to "dts"),
        app.pictureshow.core.playback.PassthroughEncoding.DTS_HD to (C.ENCODING_DTS_HD to "dts-hd"),
        app.pictureshow.core.playback.PassthroughEncoding.TRUEHD to (C.ENCODING_DOLBY_TRUEHD to "truehd")
    )
    return pairs.filter { (encoding, android) -> encoding !in disabled && capabilities.supportsEncoding(android.first) }
        .map { it.second.second }
}

/** PLAY-66: the read got no answer, which says nothing about the file. */
internal fun serverUnanswered(error: PlaybackException): Boolean {
    val refused = generateSequence<Throwable>(error) { it.cause }
        .filterIsInstance<androidx.media3.datasource.HttpDataSource.InvalidResponseCodeException>().firstOrNull()
    val network = error.errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED ||
        error.errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT
    return app.pictureshow.core.playback.PlaybackReconnect.unanswered(network, refused?.responseCode)
}
