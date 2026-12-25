/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.core.cast

import app.pictureshow.core.Account
import app.pictureshow.core.ClientResult
import app.pictureshow.core.Server
import app.pictureshow.core.User
import app.pictureshow.core.control.CastSenderVpn
import app.pictureshow.core.control.CastStoredSessions
import app.pictureshow.core.control.CastViewedItem
import app.pictureshow.core.control.CastViewingRecord
import app.pictureshow.core.playback.MediaSourceInfo
import app.pictureshow.core.playback.MediaStream
import app.pictureshow.core.playback.MediaStreamType
import app.pictureshow.core.playback.PlayDecision
import app.pictureshow.core.playback.PlayMethod
import app.pictureshow.core.playback.PlayOutcome
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow

internal val ACCOUNT = Account(Server("server", "Server", "http://server.example/jf", "12.4"), User("me", "Ana"), "secret-token")
internal val ROUTE = CastRoute("provider:route-abcd", "Living room")
internal const val ITEM = "item-1"
internal const val ENTRY = "0:item-1"
internal const val SESSION_TOKEN = "cast-session-token"
internal const val SESSION_DEVICE = "cast-device"
internal const val MEDIA_URL = "http://server.example/jf/Videos/item-1/stream"

internal class FakeLink(private val log: MutableList<String>) : CastLink {
    override val routes = MutableStateFlow(listOf(ROUTE))
    var sink: CastLinkListener? = null
    var request: CastLoadRequest? = null
    var loadResult: Boolean? = true
    var loadLost = false

    /** Null, the answer never comes. */
    var insertResult: Boolean? = true
    val inserted = mutableListOf<String>()
    var discovering = false
    override fun setListener(listener: CastLinkListener?) {
        sink = listener
    }

    override fun startDiscovery() {
        discovering = true
        log += "discover"
    }

    override fun stopDiscovery() {
        discovering = false
        log += "stop-discover"
    }

    var selectable = true
    var selected: String? = null
    override fun select(routeId: String): Boolean {
        log += "select"
        selected = routeId
        return selectable
    }

    var joined: String? = ROUTE.id
    override fun loadLostConnection() = loadLost

    override fun joinedRoute() = joined

    override fun endSession(stopReceiver: Boolean) {
        log += "end:$stopReceiver"
    }

    var launched = true
    override fun launchedReceiver() = launched

    override fun load(request: CastLoadRequest, onResult: (Boolean) -> Unit) {
        this.request = request
        log += "load"
        loadResult?.let(onResult)
    }

    override fun play(onResult: (Boolean) -> Unit) {
        log += "play"
        onResult(true)
    }

    override fun pause(onResult: (Boolean) -> Unit) {
        log += "pause"
        onResult(true)
    }

    override fun seek(positionMs: Long, onResult: (Boolean) -> Unit) {
        log += "seek:$positionMs"
        onResult(true)
    }

    override fun stop(onResult: (Boolean) -> Unit) {
        log += "stop"
        onResult(true)
    }

    override fun setActiveTracks(ids: List<Long>, onResult: (Boolean) -> Unit) {
        log += "tracks:$ids"
        onResult(true)
    }

    override fun setVolume(volume: Double, onResult: (Boolean) -> Unit) {
        log += "volume:$volume"
        onResult(true)
    }
    override fun setMuted(muted: Boolean, onResult: (Boolean) -> Unit) {
        log += "mute:$muted"
        onResult(true)
    }
    override fun queueJump(entry: String, onResult: (Boolean) -> Unit) {
        log += "jump:$entry"
        onResult(true)
    }
    override fun setRepeat(mode: String, onResult: (Boolean) -> Unit) {
        log += "repeat:$mode"
        onResult(true)
    }
    override fun reorder(entries: List<String>, onResult: (Boolean) -> Unit) {
        log += "order:$entries"
        onResult(true)
    }

    override fun remove(entries: List<String>, onResult: (Boolean) -> Unit) {
        log += "remove:$entries"
        onResult(true)
    }
    override fun insert(items: List<CastLoadItem>, before: String?, onResult: (Boolean) -> Unit) {
        log += "insert:${items.size}:$before"
        inserted += items.map { it.customData["entry"].orEmpty() }
        insertResult?.let(onResult)
    }
    override fun requestStatus() {
        log += "status"
    }

    /** Where the SDK's clock says the receiver is by now. */
    var position: Long? = null
    override fun positionMs() = position
}

internal class FakeEnvironment(private val log: MutableList<String>) : CastEnvironment {
    val built = FakeLink(log)
    var linkBuilds = 0
    var servicesState = "ok"
    var vpn = CastSenderVpn()
    override var tvInterface = false
    override val osSupported = true
    var servicesGate: CompletableDeferred<Unit>? = null
    override suspend fun services(): String {
        servicesGate?.await()
        return servicesState
    }
    override fun localNetworkAllowed() = true
    override fun senderVpn() = vpn
    override fun link(): CastLink {
        linkBuilds += 1
        return built
    }

    override var enabled = true
    override var mayBeLive = false
    override var sessions = CastStoredSessions()

    /** Set, a save holds here, the way a slow disk does. */
    var saveGate: CompletableDeferred<Unit>? = null
    override suspend fun saveSessions(value: CastStoredSessions) {
        saveGate?.await()
        log += "persist-sessions"
        sessions = value
    }

    override var viewing: CastViewingRecord? = null
    override suspend fun saveViewing(record: CastViewingRecord) {
        viewing = record
        saveGate?.await()
        log += "persist-viewing"
    }

    override fun clearViewing() {
        viewing = null
    }
}

internal class FakeGateway(private val log: MutableList<String>) : CastMediaGateway {
    var outcome: ClientResult<PlayOutcome>? = null
    var followingItems: List<CastPlayItem> = emptyList()
    val requests = mutableListOf<CastPlayRequest>()
    override suspend fun following(account: Account, item: CastPlayItem) = followingItems
    val reports = mutableListOf<String>()
    val callers = mutableListOf<String>()
    val items = mutableListOf<String>()
    var issue: CastSessionIssue = CastSessionIssue.Issued(ACCOUNT.copy(accessToken = SESSION_TOKEN, deviceId = SESSION_DEVICE))
    var revokes = true
    var restoredLiveSources: List<CastViewedItem> = emptyList()
    override suspend fun restoreLiveSources(session: Account, items: List<CastViewedItem>) {
        restoredLiveSources = items
    }

    override suspend fun sessionDevice(account: Account, route: String) = SESSION_DEVICE

    var provisionGate: CompletableDeferred<Unit>? = null
    override suspend fun provisionSession(account: Account, deviceId: String): CastSessionIssue {
        log += "provision:${account.accessToken}"
        provisionGate?.await()
        return issue
    }

    /** Set, the last report of a viewing holds here, the way a slow server does. */
    var reportGate: CompletableDeferred<Unit>? = null
    override suspend fun revokeSession(session: Account): Boolean {
        log += "revoke:${session.accessToken}"
        return revokes
    }

    override suspend fun prepare(account: Account, itemId: String, request: CastPlayRequest, startMs: Long): ClientResult<PlayOutcome> {
        log += "prepare:$startMs"
        requests += request
        callers += account.accessToken
        return outcome ?: ClientResult.Success(PlayOutcome.Play(decision(itemId)))
    }

    /** The place of whichever version the receiver plays. */
    var place: Long? = null
    override suspend fun placeOf(account: Account, itemId: String, versionId: String, shownMs: Long) = place

    override suspend fun reportStart(account: Account, report: CastReport) {
        callers += account.accessToken
        items += report.itemId
        reports += "start:${report.positionTicks}"
    }

    override suspend fun reportProgress(account: Account, report: CastReport) {
        callers += account.accessToken
        items += report.itemId
        reports += "progress:${report.positionTicks}:${report.paused}"
    }

    override suspend fun reportStopped(account: Account, report: CastReport) {
        reportGate?.await()
        log += "reported-stopped"
        callers += account.accessToken
        items += report.itemId
        reports += "stopped:${report.positionTicks}"
    }

    var encodingGate: CompletableDeferred<Unit>? = null
    override suspend fun stopEncoding(account: Account, playSessionId: String) {
        encodingGate?.await()
        log += "encoding"
        reports += "encoding:$playSessionId"
    }
}

internal fun decision(itemId: String) = PlayDecision(
    itemId,
    MediaSourceInfo(
        id = "source",
        container = "mp4",
        mediaStreams = listOf(
            MediaStream(type = MediaStreamType.Subtitle, index = 3, isTextSubtitleStream = true, displayTitle = "English")
        )
    ),
    PlayMethod.DirectPlay,
    "http://server.example/jf/Videos/$itemId/stream?static=true",
    emptyMap(),
    "play-session"
)

internal class FakeOutput(private val log: MutableList<String>) : CastLocalOutput {
    val position = CompletableDeferred<Long>()
    var paused = false
    var released = 0
    var resumed = 0
    override suspend fun pauseAndRead(): CastLocalMoment {
        log += "pause-local"
        val value = position.await()
        log += "paused-local"
        return CastLocalMoment(value, paused)
    }

    override fun release() {
        released += 1
        log += "release"
    }

    override fun resume() {
        resumed += 1
    }
}

/** A real host, signed in with a fake link, for a screen that needs a pick to go somewhere. */
internal fun signedInCastSender() = CastSenderHost(
    kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Unconfined),
    FakeEnvironment(mutableListOf()),
    FakeGateway(mutableListOf())
) { 0L }.also { it.bind(ACCOUNT) }

internal val CHOOSER_ROUTE = ROUTE

/** A real host, signed in with a fake link, for a screen that needs a pick to go somewhere. It's on the receiver, detached. */
internal fun detachedCastSender(): CastSenderHost = playingOnFakeReceiver().first.also { it.disconnect() }

/** A real host whose Stop went unanswered because the link went with it, so the viewer has to choose. */
internal fun stopUnknownCastSender(playHere: Boolean = true): CastSenderHost {
    val (host, link) = playingOnFakeReceiver()
    if (playHere) host.playHere() else host.stop()
    link.sink!!.onEnded()
    return host
}

internal fun playingOnFakeReceiver(): Pair<CastSenderHost, FakeLink> {
    val environment = FakeEnvironment(mutableListOf())
    val host = CastSenderHost(
        kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Unconfined),
        environment,
        FakeGateway(mutableListOf())
    ) { 0L }.also { it.bind(ACCOUNT) }
    host.openChooser(CastPlayRequest(listOf(CastPlayItem(ITEM, "A film"))))
    host.pick(ROUTE)
    val link = environment.built
    link.sink!!.onConnecting()
    link.sink!!.onConnected("Living room")
    val generation = host.state.value.cast!!.owner.candidate!!.generation
    val nonce = link.request!!.items.first().customData.getValue("nonce")
    link.sink!!.onStatus(
        CastStatus(
            mediaSession = 7,
            playerState = "playing",
            idleReason = null,
            positionMs = 5_000,
            durationMs = 600_000,
            customData = mapOf("generation" to generation.toString(), "nonce" to nonce, "entry" to ENTRY),
            commands = listOf("play", "pause", "seek", "stop")
        )
    )
    return host to link
}

/** A real host with nothing behind it, for screens that only need one to exist. */
internal fun inertCastSender() = CastSenderHost(
    kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Unconfined),
    FakeEnvironment(mutableListOf()),
    FakeGateway(mutableListOf())
) { 0L }
