package app.pictureshow.core.playback

import app.pictureshow.core.Account
import app.pictureshow.core.ApiTimeouts
import app.pictureshow.core.AuthorizationHeader
import app.pictureshow.core.ClientError
import app.pictureshow.core.ClientIdentity
import app.pictureshow.core.ClientResult
import app.pictureshow.core.ErrorKind
import app.pictureshow.core.tr
import io.ktor.client.HttpClient
import io.ktor.client.request.request
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.contentType
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.SerializationException

/** Where playback starts and which streams the user picked; null leaves the choice to the server. */
data class PlaybackRequest(
    val startPosition: Duration = Duration.ZERO,
    val mediaSourceId: String? = null,
    val audioStreamIndex: Int? = null,
    val subtitleStreamIndex: Int? = null,
    val enableDirectPlay: Boolean = true,
    val enableDirectStream: Boolean = true,
    val allowVideoStreamCopy: Boolean = true,
    val allowAudioStreamCopy: Boolean = true,
    /** Audio recovery after this video already played directly; require copy in the stream URL too. */
    val requireVideoStreamCopy: Boolean = false,
    /** A track: its file is opened from the audio route. */
    val audio: Boolean = false,
    /** PLAY-60: whose device profile to send; the decision carries it back. */
    val engine: PlaybackEngine = PlaybackEngine.Media3,
    /** PLAY-68: the player can show an [Hdr10Base] file through a plain HEVC decoder, so it may be offered as it is. */
    val hdr10Base: Boolean = false
)

/** Jellyfin ticks are 100 ns. */
object Ticks {
    const val PER_MILLISECOND: Long = 10_000

    fun of(duration: Duration): Long {
        val seconds = duration.inWholeSeconds
        if (seconds >= Long.MAX_VALUE / 10_000_000) return Long.MAX_VALUE
        if (seconds <= Long.MIN_VALUE / 10_000_000) return Long.MIN_VALUE
        val remainder = duration - seconds.seconds
        return seconds * 10_000_000 + remainder.inWholeNanoseconds / 100
    }

    fun fromMillis(milliseconds: Long): Long = milliseconds * PER_MILLISECOND
}

/** The playback endpoints: PlaybackInfo negotiation and the session reports the server uses for resume and activity. */
class PlaybackClient(private val client: HttpClient, private val identity: ClientIdentity) {
    suspend fun playbackInfo(account: Account, itemId: String, body: PlaybackInfoRequest): ClientResult<PlaybackInfoResponse> = request(
        account,
        "Items/${PlayDecisions.encode(itemId)}/PlaybackInfo",
        PlaybackJson.encodeToString(PlaybackInfoRequest.serializer(), body)
    ) { PlaybackJson.decodeFromString(PlaybackInfoResponse.serializer(), it) }

    /** Sends the device profile, then picks the source, method and URL from the server's answer. */
    suspend fun prepare(
        account: Account,
        itemId: String,
        capabilities: DeviceCapabilities,
        playback: PlaybackRequest = PlaybackRequest()
    ): ClientResult<PlayOutcome> = negotiate(
        account,
        itemId,
        playbackInfoRequest(account, capabilities, playback),
        playback,
        capabilities.takeIf { playback.hdr10Base && !playback.audio && playback.engine == PlaybackEngine.Media3 }
    )

    /**
     * The same negotiation for an output that isn't this device, such as a Cast receiver: [profile] is that output's
     * own, and this device's decoders play no part in it.
     */
    suspend fun prepareFor(
        account: Account,
        itemId: String,
        profile: DeviceProfile,
        maxStreamingBitrate: Int,
        playback: PlaybackRequest = PlaybackRequest()
    ): ClientResult<PlayOutcome> = negotiate(
        account,
        itemId,
        PlaybackInfoRequest(
            userId = account.user.id,
            maxStreamingBitrate = maxStreamingBitrate,
            startTimeTicks = Ticks.of(playback.startPosition),
            audioStreamIndex = playback.audioStreamIndex,
            subtitleStreamIndex = playback.subtitleStreamIndex,
            mediaSourceId = playback.mediaSourceId,
            deviceProfile = profile,
            enableDirectPlay = playback.enableDirectPlay,
            enableDirectStream = playback.enableDirectStream,
            allowVideoStreamCopy = playback.allowVideoStreamCopy,
            allowAudioStreamCopy = playback.allowAudioStreamCopy
        ),
        playback
    )

    private suspend fun negotiate(
        account: Account,
        itemId: String,
        requestBody: PlaybackInfoRequest,
        playback: PlaybackRequest,
        hdr10Base: DeviceCapabilities? = null
    ): ClientResult<PlayOutcome> {
        var body = requestBody.copy(audioStreamIndex = requestBody.audioStreamIndex?.takeIf { it >= 0 })
        var info = playbackInfo(account, itemId, body)
        var boundSourceId = playback.mediaSourceId
        // Jellyfin 12 applies explicit track indices only to a bound MediaSourceId. The first
        // response discovers the server's preferred source; no media URL is opened here, so it
        // cannot start an encoder. Keep the second response's source and play-session identity.
        if (info is ClientResult.Success &&
            info.value.errorCode == null &&
            boundSourceId == null &&
            (playback.audioStreamIndex != null || playback.subtitleStreamIndex != null)
        ) {
            val sources = info.value.mediaSources
            val preferred = sources.firstOrNull {
                it.supportsDirectPlay || it.supportsDirectStream || !it.transcodingUrl.isNullOrBlank()
            } ?: sources.firstOrNull()
            preferred?.id?.takeIf(String::isNotBlank)?.let { sourceId ->
                boundSourceId = sourceId
                body = body.copy(mediaSourceId = sourceId)
                info = playbackInfo(account, itemId, body)
            }
        }
        // A remembered Audio Off must not produce a silent transcode URL. Pin the fallback before opening media.
        if (info is ClientResult.Success && info.value.errorCode == null && body.audioStreamIndex == null) {
            val source = info.value.mediaSources.firstOrNull {
                (boundSourceId == null || it.id == boundSourceId) &&
                    (it.requiresOpening || it.supportsDirectPlay || it.supportsDirectStream || !it.transcodingUrl.isNullOrBlank())
            }
            if (source != null && (source.defaultAudioStreamIndex ?: 0) < 0) {
                val audio = TrackSelection.audioIndex(source.mediaStreams, null, source.defaultAudioStreamIndex)
                if (audio >= 0 && !source.id.isNullOrBlank()) {
                    boundSourceId = source.id
                    body = body.copy(mediaSourceId = source.id, audioStreamIndex = audio)
                    info = playbackInfo(account, itemId, body)
                }
            }
        }
        // PLAY-68. Nothing was opened yet, so asking again starts no encoder. A failed or converting answer changes nothing.
        if (hdr10Base != null && body.enableDirectPlay && info is ClientResult.Success && info.value.errorCode == null) {
            val source = info.value.mediaSources.firstOrNull {
                (boundSourceId == null || it.id == boundSourceId) &&
                    (it.requiresOpening || it.supportsDirectPlay || it.supportsDirectStream || !it.transcodingUrl.isNullOrBlank())
            }
            val video = source?.mediaStreams?.firstOrNull { it.type == MediaStreamType.Video }
            if (source != null &&
                !source.id.isNullOrBlank() &&
                !source.requiresOpening &&
                !Hdr10Base.keep(source) &&
                video != null &&
                Hdr10Base.plays(video, hdr10Base)
            ) {
                val again = playbackInfo(
                    account,
                    itemId,
                    body.copy(mediaSourceId = source.id, deviceProfile = DeviceProfileBuilder.buildForHdr10Base(hdr10Base))
                )
                val opened = (again as? ClientResult.Success)?.value?.takeIf { it.errorCode == null }
                if (opened?.mediaSources?.any { it.id == source.id && Hdr10Base.keep(it) } == true) {
                    boundSourceId = source.id
                    info = again
                }
            }
        }
        return when (val result = info) {
            is ClientResult.Failure -> result
            is ClientResult.Success -> {
                var response = result.value
                var ownedLiveStream: String? = null
                if (response.errorCode == null) {
                    val candidates = response.mediaSources.filter { boundSourceId == null || it.id == boundSourceId }
                    val source = candidates.firstOrNull {
                        it.requiresOpening || it.supportsDirectPlay || it.supportsDirectStream || !it.transcodingUrl.isNullOrBlank()
                    }
                    if (source?.requiresOpening == true && source.liveStreamId.isNullOrBlank()) {
                        val token = source.openToken?.takeIf(String::isNotBlank)
                            ?: return failure(ErrorKind.INVALID_RESPONSE, tr("The server didn't open this channel."))
                        val opened = openLiveStream(
                            account,
                            OpenLiveStreamRequest(
                                openToken = token,
                                itemId = itemId,
                                userId = account.user.id,
                                playSessionId = response.playSessionId,
                                deviceProfile = body.deviceProfile,
                                maxStreamingBitrate = body.maxStreamingBitrate,
                                startTimeTicks = body.startTimeTicks,
                                audioStreamIndex = body.audioStreamIndex,
                                subtitleStreamIndex = body.subtitleStreamIndex,
                                maxAudioChannels = body.maxAudioChannels,
                                enableDirectPlay = body.enableDirectPlay,
                                enableDirectStream = body.enableDirectStream,
                                alwaysBurnInSubtitleWhenTranscoding = body.alwaysBurnInSubtitleWhenTranscoding
                            )
                        )
                        when (opened) {
                            is ClientResult.Failure -> return opened
                            is ClientResult.Success -> {
                                val live = opened.value.mediaSource
                                if (live.liveStreamId.isNullOrBlank()) {
                                    return failure(
                                        ErrorKind.INVALID_RESPONSE,
                                        tr("The server did not return the opened live source identity.")
                                    )
                                }
                                ownedLiveStream = live.liveStreamId?.takeIf { live.requiresClosing && it.isNotBlank() }
                                // The opened source can have a different source id. It is the authoritative answer.
                                response = response.copy(mediaSources = listOf(live))
                                boundSourceId = live.id
                            }
                        }
                    } else if (body.autoOpenLiveStream && source?.requiresClosing == true) {
                        ownedLiveStream = source.liveStreamId
                    }
                }
                // Live streams may only publish their audio list after Open. Reuse that live source;
                // do not open a second tuner or retain its silent transcode URL.
                val live = response.mediaSources.firstOrNull { boundSourceId == null || it.id == boundSourceId }
                if (response.errorCode == null &&
                    live != null &&
                    !live.liveStreamId.isNullOrBlank() &&
                    (live.defaultAudioStreamIndex ?: 0) < 0 &&
                    body.audioStreamIndex == null
                ) {
                    val audio = TrackSelection.audioIndex(live.mediaStreams, null, live.defaultAudioStreamIndex)
                    if (audio >= 0) {
                        body = body.copy(mediaSourceId = live.id, liveStreamId = live.liveStreamId, audioStreamIndex = audio)
                        when (val repaired = playbackInfo(account, itemId, body)) {
                            is ClientResult.Failure -> {
                                ownedLiveStream?.let { closeLiveStream(account, it) }
                                return repaired
                            }
                            is ClientResult.Success -> response = repaired.value
                        }
                    }
                }
                response = response.copy(
                    mediaSources = response.mediaSources.map { source ->
                        if (source.id == boundSourceId && (source.defaultAudioStreamIndex ?: 0) < 0 && body.audioStreamIndex != null) {
                            source.copy(defaultAudioStreamIndex = body.audioStreamIndex)
                        } else {
                            source
                        }
                    }
                )
                val outcome = PlayDecisions.decide(
                    account.server,
                    itemId,
                    response,
                    identity.forAccount(account),
                    account.accessToken,
                    boundSourceId,
                    playback.audio,
                    ownedLiveStream
                ).let { outcome ->
                    if (outcome is PlayOutcome.Play) PlayOutcome.Play(outcome.decision.withEngine(playback.engine)) else outcome
                }.let { outcome ->
                    if (playback.requireVideoStreamCopy && outcome is PlayOutcome.Play) {
                        AudioOnlyRecovery.preserveVideo(outcome.decision, playback.subtitleStreamIndex)
                    } else {
                        outcome
                    }
                }
                if (outcome is PlayOutcome.Unplayable && ownedLiveStream != null) {
                    val cleanup = closeLiveStream(account, ownedLiveStream)
                    if (cleanup is ClientResult.Failure) {
                        return failure(
                            ErrorKind.SERVER,
                            tr(
                                "{problem} The live source could not be closed: {reason}",
                                "problem" to outcome.message,
                                "reason" to cleanup.error.message
                            )
                        )
                    }
                }
                ClientResult.Success(outcome)
            }
        }
    }

    suspend fun openLiveStream(account: Account, body: OpenLiveStreamRequest): ClientResult<OpenLiveStreamResponse> = request(
        account,
        "LiveStreams/Open",
        PlaybackJson.encodeToString(OpenLiveStreamRequest.serializer(), body)
    ) { PlaybackJson.decodeFromString(OpenLiveStreamResponse.serializer(), it) }

    /** A stopped report may already have closed the source; only this endpoint treats 404 as success. */
    suspend fun closeLiveStream(account: Account, liveStreamId: String): ClientResult<Unit> = request(
        account,
        "LiveStreams/Close?liveStreamId=${PlayDecisions.encode(liveStreamId)}",
        null,
        notFoundIsSuccess = true
    ) { }

    suspend fun reportStart(
        account: Account,
        info: PlaybackProgressInfo,
        observe: ((PlaybackHttpOutcome) -> Unit)? = null
    ): ClientResult<Unit> =
        request(account, "Sessions/Playing", PlaybackJson.encodeToString(PlaybackProgressInfo.serializer(), info), observe = observe) { }

    suspend fun reportProgress(
        account: Account,
        info: PlaybackProgressInfo,
        observe: ((PlaybackHttpOutcome) -> Unit)? = null
    ): ClientResult<Unit> = request(
        account,
        "Sessions/Playing/Progress",
        PlaybackJson.encodeToString(PlaybackProgressInfo.serializer(), info),
        observe = observe
    ) {
    }

    suspend fun reportStopped(
        account: Account,
        info: PlaybackStopInfo,
        observe: ((PlaybackHttpOutcome) -> Unit)? = null
    ): ClientResult<Unit> =
        request(account, "Sessions/Playing/Stopped", PlaybackJson.encodeToString(PlaybackStopInfo.serializer(), info), observe = observe) {
        }

    /**
     * Says that a conversion is still wanted, and nothing about the viewer. The server ends one it hasn't heard about for a
     * minute, and a viewing that hasn't played yet sends no progress.
     */
    suspend fun keepEncoding(account: Account, playSessionId: String): ClientResult<Unit> =
        request(account, "Sessions/Playing/Ping?playSessionId=${PlayDecisions.encode(playSessionId)}", null) { }

    /** End only this device's encode for this play session; never stop another viewer's stream. */
    suspend fun stopEncoding(account: Account, playSessionId: String): ClientResult<Unit> = request(
        account,
        "Videos/ActiveEncodings?deviceId=${PlayDecisions.encode(
            identity.forAccount(account).deviceId
        )}&playSessionId=${PlayDecisions.encode(playSessionId)}",
        null,
        HttpMethod.Delete
    ) { }

    private suspend fun <T> request(
        account: Account,
        path: String,
        body: String?,
        method: HttpMethod = HttpMethod.Post,
        observe: ((PlaybackHttpOutcome) -> Unit)? = null,
        notFoundIsSuccess: Boolean = false,
        decode: (String) -> T
    ): ClientResult<T> {
        var status: Int? = null
        var failure: PlaybackReportFailure? = null
        try {
            return withTimeoutOrNull(ApiTimeouts.REQUEST_MILLIS) {
                val response = client.request("${account.server.url.trimEnd('/')}/$path") {
                    this.method = method
                    headers.append(HttpHeaders.Authorization, AuthorizationHeader.build(identity.forAccount(account), account.accessToken))
                    if (body != null) {
                        contentType(ContentType.Application.Json)
                        setBody(body)
                    }
                }
                status = response.status.value
                if (response.status.value !in 200..299) failure = PlaybackReportFailure.Http
                when (response.status.value) {
                    in 200..299 -> ClientResult.Success(decode(response.bodyAsText()))
                    404 -> if (notFoundIsSuccess) {
                        ClientResult.Success(
                            decode("")
                        )
                    } else {
                        failure(ErrorKind.SERVER, tr("The requested media is no longer available ({status}).", "status" to 404), 404)
                    }
                    401 -> failure(ErrorKind.INVALID_CREDENTIALS, tr("The server no longer accepts this sign-in. Sign in again."), 401)
                    // The number travels with it: a proxy's 502 to 504 means the server gave no answer, and the player waits (PLAY-66).
                    else -> failure(
                        ErrorKind.SERVER,
                        tr("The server could not complete the request ({status}).", "status" to response.status.value),
                        response.status.value
                    )
                }
            } ?: run {
                failure = PlaybackReportFailure.Timeout
                failure(ErrorKind.NETWORK, tr("The server took too long to respond. Check your connection and try again."))
            }
        } catch (cancelled: CancellationException) {
            failure = PlaybackReportFailure.Cancelled
            throw cancelled
        } catch (_: SerializationException) {
            failure = PlaybackReportFailure.InvalidResponse
            return failure(ErrorKind.INVALID_RESPONSE, tr("The server returned an unreadable response."))
        } catch (_: IllegalArgumentException) {
            failure = PlaybackReportFailure.InvalidResponse
            return failure(ErrorKind.INVALID_RESPONSE, tr("The server returned an incomplete response."))
        } catch (_: Exception) {
            failure = PlaybackReportFailure.Network
            return failure(ErrorKind.NETWORK, tr("Could not reach the server. Check your connection and try again."))
        } finally {
            observe?.invoke(PlaybackHttpOutcome(status, failure))
        }
    }

    private fun failure(kind: ErrorKind, message: String, status: Int? = null) = ClientResult.Failure(ClientError(kind, message, status))

    companion object {
        fun playbackInfoRequest(account: Account, capabilities: DeviceCapabilities, playback: PlaybackRequest): PlaybackInfoRequest {
            val tuning = capabilities.settings.tuning
            // SET-34 is about video, and never undoes a recovery that needs the picture copied as it is.
            val convertAll = tuning.convert == ConvertVideo.Everything && !playback.audio && !playback.requireVideoStreamCopy
            val originals = tuning.playOriginals || playback.audio
            return PlaybackInfoRequest(
                userId = account.user.id,
                maxStreamingBitrate = capabilities.settings.maxStreamingBitrate,
                startTimeTicks = Ticks.of(playback.startPosition),
                audioStreamIndex = playback.audioStreamIndex,
                subtitleStreamIndex = playback.subtitleStreamIndex,
                mediaSourceId = playback.mediaSourceId,
                deviceProfile = if (playback.engine == PlaybackEngine.Mpv) {
                    DeviceProfileBuilder.buildMpv(capabilities)
                } else {
                    DeviceProfileBuilder.build(capabilities)
                },
                maxAudioChannels = if (capabilities.settings.tuning.downmix) {
                    2
                } else {
                    capabilities.settings.tuning.normalized().maxAudioChannels
                },
                alwaysBurnInSubtitleWhenTranscoding = capabilities.settings.tuning.subtitleBurnIn == SubtitleBurnIn.Always,
                enableDirectPlay = playback.enableDirectPlay && originals && !convertAll,
                enableDirectStream = playback.enableDirectStream && !convertAll,
                allowVideoStreamCopy = playback.allowVideoStreamCopy && !convertAll,
                allowAudioStreamCopy = playback.allowAudioStreamCopy
            )
        }
    }
}

/** Builds the session reports for one playback from its [PlayDecision]. */
class PlaybackReports(private val decision: PlayDecision) {
    fun progress(
        position: Duration,
        isPaused: Boolean,
        audioStreamIndex: Int?,
        subtitleStreamIndex: Int?,
        canSeek: Boolean = true
    ): PlaybackProgressInfo = PlaybackProgressInfo(
        itemId = decision.itemId,
        mediaSourceId = decision.mediaSourceId,
        playSessionId = decision.playSessionId,
        liveStreamId = decision.mediaSource.liveStreamId,
        playMethod = decision.method,
        positionTicks = Ticks.of(position),
        audioStreamIndex = audioStreamIndex,
        subtitleStreamIndex = subtitleStreamIndex,
        isPaused = isPaused,
        canSeek = canSeek
    )

    fun stopped(position: Duration, failed: Boolean = false): PlaybackStopInfo = PlaybackStopInfo(
        itemId = decision.itemId,
        mediaSourceId = decision.mediaSourceId,
        playSessionId = decision.playSessionId,
        liveStreamId = decision.mediaSource.liveStreamId,
        positionTicks = Ticks.of(position),
        failed = failed
    )
}
