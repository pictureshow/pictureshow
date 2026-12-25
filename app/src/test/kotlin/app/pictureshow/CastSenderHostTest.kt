/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import app.pictureshow.core.Account
import app.pictureshow.core.ClientError
import app.pictureshow.core.ClientResult
import app.pictureshow.core.ErrorKind
import app.pictureshow.core.Server
import app.pictureshow.core.User
import app.pictureshow.core.control.CastSenderVpn
import app.pictureshow.core.control.CastStoredSessions
import app.pictureshow.core.control.CastViewedItem
import app.pictureshow.core.control.CastViewingRecord
import app.pictureshow.core.control.TemporarySession
import app.pictureshow.core.control.TemporaryState
import app.pictureshow.core.playback.MediaSourceInfo
import app.pictureshow.core.playback.MediaStream
import app.pictureshow.core.playback.MediaStreamType
import app.pictureshow.core.playback.PlayChoice
import app.pictureshow.core.playback.PlayDecision
import app.pictureshow.core.playback.PlayMethod
import app.pictureshow.core.playback.PlayOutcome
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

private val ACCOUNT = Account(Server("server", "Server", "http://server.example/jf", "12.4"), User("me", "Ana"), "secret-token")
private val ROUTE = CastRoute("provider:route-abcd", "Living room")
private const val ITEM = "item-1"
private const val ENTRY = "0:item-1"
private const val SESSION_TOKEN = "cast-session-token"
private const val SESSION_DEVICE = "cast-device"
private const val MEDIA_URL = "http://server.example/jf/Videos/item-1/stream"

private class FakeLink(private val log: MutableList<String>) : CastLink {
    override val routes = MutableStateFlow(listOf(ROUTE))
    var sink: CastLinkListener? = null
    var request: CastLoadRequest? = null
    var loadResult: Boolean? = true
    var loadLost = false

    /** Null, the answer never comes. */
    var insertResult: Boolean? = true
    val inserted = mutableListOf<String>()
    override fun loadLostConnection() = loadLost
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

private class FakeEnvironment(private val log: MutableList<String>) : CastEnvironment {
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

private class FakeGateway(private val log: MutableList<String>) : CastMediaGateway {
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

private fun decision(itemId: String) = PlayDecision(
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

private class FakeOutput(private val log: MutableList<String>) : CastLocalOutput {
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

private fun playingOnFakeReceiver(): Pair<CastSenderHost, FakeLink> {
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

@OptIn(ExperimentalCoroutinesApi::class)
class CastSenderHostTest {
    private val log = mutableListOf<String>()
    private val environment = FakeEnvironment(log)
    private val gateway = FakeGateway(log)
    private val link get() = environment.built
    private val output = FakeOutput(log)

    private fun TestScope.host(account: Account? = ACCOUNT) =
        CastSenderHost(backgroundScope, environment, gateway) { currentTime }.also { it.bind(account) }

    private fun request(local: CastLocalOutput? = null, startMs: Long = 5_000, paused: Boolean = false) =
        CastPlayRequest(listOf(CastPlayItem(ITEM, "A film")), startMs = startMs, paused = paused, local = local)

    private fun status(
        state: String,
        positionMs: Long = 5_000,
        generation: Long? = null,
        reason: String? = null,
        session: Long = 7,
        extra: Map<String, String> = emptyMap()
    ) = CastStatus(
        mediaSession = session,
        playerState = state,
        idleReason = reason,
        positionMs = positionMs,
        durationMs = 600_000,
        customData = buildMap {
            generation?.let {
                put("generation", it.toString())
                link.request?.items?.firstOrNull()?.customData?.get("nonce")?.let { nonce -> put("nonce", nonce) }
            }
            put("entry", link.request?.items?.firstOrNull()?.customData?.get("entry") ?: ENTRY)
            putAll(extra)
        },
        commands = listOf("play", "pause", "seek", "stop")
    )

    private fun CastSenderHost.generation() = state.value.cast?.let { it.owner.candidate ?: it.owner.owner }?.generation ?: -1

    /** Up to the point where the receiver has been asked to load. */
    private fun TestScope.handoff(host: CastSenderHost, local: CastLocalOutput? = null, startMs: Long = 5_000, paused: Boolean = false) {
        host.openChooser(request(local, startMs, paused))
        runCurrent()
        host.pick(ROUTE)
        link.sink!!.onConnecting()
        link.sink!!.onConnected("Living room")
        runCurrent()
    }

    private fun TestScope.casting(host: CastSenderHost, paused: Boolean = false) {
        handoff(host, paused = paused)
        link.sink!!.onStatus(status(if (paused) "paused" else "playing", generation = host.generation()))
        runCurrent()
    }

    /** The phone would play its own version, 55 minutes in. The receiver gets another file, and that one has its own place. */
    private fun TestScope.castVersion(host: CastSenderHost, shown: String, place: Long?, startMs: Long = 3_300_000) {
        gateway.place = place
        val choice = PlayChoice(shown, 1, -1, "eng", "off")
        host.openChooser(castTitleRequest(CastPlayItem(ITEM, "A film"), startMs, choice) {})
        runCurrent()
        host.pick(ROUTE)
        link.sink!!.onConnecting()
        link.sink!!.onConnected("Living room")
        runCurrent()
    }

    @Test fun theReceiversVersionStartsAtItsOwnPlace() = runTest {
        val host = host()
        castVersion(host, shown = "uhd", place = 720_000)
        assertEquals(listOf("prepare:3300000", "prepare:720000"), log.filter { it.startsWith("prepare") })
        assertEquals("source", gateway.requests.last().mediaSourceId, "Held to the version whose place it is")
        assertEquals(720_000, link.request!!.startMs)
        link.sink!!.onStatus(status("playing", positionMs = 721_000, generation = host.generation()))
        runCurrent()
        assertEquals("cast", host.state.value.cast!!.owner.owner.kind, "Its own place is the one the handoff waits for")
        assertEquals(listOf("start:7210000000"), gateway.reports)
    }

    @Test fun aHandoffThatFailsGoesBackToThePhonesPlace() = runTest {
        val host = host()
        castVersion(host, shown = "uhd", place = 720_000)
        link.sink!!.onStatus(status("idle", generation = host.generation(), reason = "error"))
        runCurrent()
        assertEquals("failed", host.state.value.cast!!.owner.phase)
        assertEquals(33_000_000_000, host.state.value.cast!!.owner.intent.ticks)
    }

    @Test fun thePlaceStandsForTheSameVersionAndWhenTheOtherCannotBeRead() = runTest {
        for ((shown, place) in listOf("source" to 720_000L, "uhd" to null)) {
            log.clear()
            val host = host()
            castVersion(host, shown, place)
            assertEquals(listOf("prepare:3300000"), log.filter { it.startsWith("prepare") }, shown)
            assertEquals(3_300_000, link.request!!.startMs, shown)
        }
    }

    @Test fun fromTheStartIsFromTheStartWhicheverVersionPlays() = runTest {
        val host = host()
        gateway.place = 720_000
        host.openChooser(castTitleRequest(CastPlayItem(ITEM, "A film"), null, PlayChoice("uhd", 1, -1, "eng", "off")) {})
        runCurrent()
        host.pick(ROUTE)
        link.sink!!.onConnecting()
        link.sink!!.onConnected("Living room")
        runCurrent()
        assertEquals(0, link.request!!.startMs)
    }

    @Test fun deviceVolumeUsesCapabilityClampsAndNeverTouchesTheLocalOutput() = runTest {
        val host = host()
        casting(host)
        host.setVolume(0.7)
        host.setMuted(true)
        assertFalse(log.any { it.startsWith("volume:") || it.startsWith("mute:") })
        assertEquals("receiver-fixed-volume", host.state.value.controls!!.volumeReason)
        link.sink!!.onStatus(
            status("playing", generation = host.generation()).copy(commands = listOf("play", "pause", "stop", "volume"), volume = 0.4)
        )
        host.setVolume(1.7)
        host.setVolume(-0.2)
        host.setVolume(Double.NaN)
        host.setMuted(true)
        assertEquals(listOf("volume:1.0", "volume:0.0", "mute:true"), log.filter { it.startsWith("volume:") || it.startsWith("mute:") })
        host.disconnect()
        log.clear()
        host.setVolume(0.3)
        assertFalse(log.any { it.startsWith("volume:") })
    }

    @Test fun anEpisodeLoadsItsSuccessorWithNoForeignSourceOrTrackIndex() = runTest {
        gateway.followingItems = listOf(CastPlayItem("next", "Next episode"))
        val host = host()
        host.openChooser(CastPlayRequest(listOf(CastPlayItem(ITEM, "Episode")), mediaSourceId = "source-one", audioStreamIndex = 2))
        runCurrent()
        host.pick(ROUTE)
        link.sink!!.onConnected("Living room")
        runCurrent()
        assertEquals(2, link.request!!.items.size)
        assertEquals(listOf("0:item-1", "1:next"), environment.viewing!!.items.map { it.entry })
        assertEquals("source-one", gateway.requests.first().mediaSourceId)
        assertNull(gateway.requests.last().mediaSourceId)
        assertNull(gateway.requests.last().audioStreamIndex)
    }

    @Test fun theNextItemIsReportedOnlyOnceItPlays() = runTest {
        val host = host()
        gateway.followingItems = listOf(CastPlayItem("next", "Next episode"))
        casting(host)
        gateway.reports.clear()
        val next = link.request!!.items[1]
        fun nextStatus(state: String, positionMs: Long) = status(state, positionMs = positionMs, generation = host.generation())
            .copy(mediaSession = 8, customData = next.customData, contentUrl = next.url, queue = listOf("0:item-1", "1:next"))
        link.sink!!.onStatus(nextStatus("loading", 0))
        runCurrent()
        assertEquals(listOf("stopped:50000000", "encoding:play-session"), gateway.reports, "The old one ended; the next hasn't started")
        link.sink!!.onStatus(nextStatus("playing", 25))
        runCurrent()
        link.sink!!.onStatus(nextStatus("paused", 4_000))
        runCurrent()
        assertEquals(listOf("start:250000", "progress:40000000:true"), gateway.reports.drop(2))
    }

    @Test fun stoppingWhileTheNextItemStillLoadsNeverStartsIt() = runTest {
        val host = host()
        gateway.followingItems = listOf(CastPlayItem("next", "Next episode"))
        casting(host)
        gateway.reports.clear()
        val next = link.request!!.items[1]
        link.sink!!.onStatus(
            status("loading", positionMs = 0, generation = host.generation())
                .copy(mediaSession = 8, customData = next.customData, contentUrl = next.url, queue = listOf("0:item-1", "1:next"))
        )
        runCurrent()
        host.stop()
        link.sink!!.onStatus(status("idle", generation = host.generation(), reason = "cancelled", session = 8))
        runCurrent()
        assertTrue(gateway.reports.none { it.startsWith("start") }, gateway.reports.toString())
    }

    @Test fun queueTransitionChangesReportsTitleAndPlayHereIdentityTogether() = runTest {
        gateway.followingItems = listOf(CastPlayItem("next", "Next episode"))
        val host = host()
        casting(host)
        gateway.reports.clear()
        gateway.items.clear()
        val next = link.request!!.items[1]
        link.sink!!.onStatus(
            status(
                "playing",
                positionMs = 25,
                generation = host.generation()
            ).copy(mediaSession = 8, customData = next.customData, contentUrl = next.url, queue = listOf("0:item-1", "1:next"))
        )
        runCurrent()
        assertEquals(listOf(ITEM, "next"), gateway.items)
        assertEquals(listOf("stopped:50000000", "encoding:play-session", "start:250000"), gateway.reports)
        assertEquals("Next episode", host.state.value.title)
        assertEquals("1:next", host.state.value.cast!!.owner.intent.entry)
        val first = link.request!!.items[0]
        link.sink!!.onStatus(
            status("playing", generation = host.generation()).copy(
                mediaSession = 7,
                customData = first.customData,
                contentUrl = first.url,
                queue = listOf("1:next", "0:item-1"),
                repeat = "all"
            )
        )
        assertEquals(listOf("0:item-1", "1:next"), host.state.value.queue.map { it.entry })
        assertEquals("off", host.state.value.repeat)
        host.playHere()
        link.sink!!.onStatus(CastStatus(idleReason = "cancelled"))
        runCurrent()
        assertEquals("next", host.state.value.localStart!!.itemId)
        assertEquals(25, host.state.value.localStart!!.positionMs)
    }

    @Test fun duplicateSongsKeepTheirQueueEntriesAndReceiverOrder() = runTest {
        val host = host()
        host.openChooser(
            CastPlayRequest(
                listOf(
                    CastPlayItem(ITEM, "Song", music = true, entry = "song-a"),
                    CastPlayItem(ITEM, "Song again", music = true, entry = "song-b")
                ),
                startIndex = 1,
                repeat = "all",
                shuffled = true
            )
        )
        runCurrent()
        host.pick(ROUTE)
        link.sink!!.onConnected("Living room")
        runCurrent()
        val loaded = link.request!!
        assertEquals(1, loaded.startIndex)
        assertEquals("all", loaded.repeat)
        assertTrue(loaded.items.all { it.music })
        val second = loaded.items[1]
        link.sink!!.onStatus(
            status(
                "playing",
                positionMs = 0,
                generation = host.generation()
            ).copy(customData = second.customData, contentUrl = second.url, queue = listOf("song-b", "song-a"), repeat = "all")
        )
        runCurrent()
        assertEquals(listOf("song-b", "song-a"), host.state.value.queue.map { it.entry })
        assertEquals("Song again", host.state.value.title)
        log.clear()
        host.next()
        host.setRepeat("one")
        assertTrue("jump:song-a" in log)
        assertTrue("repeat:one" in log)
    }

    @Test fun anUnknownSubtitleCannotBecomeSelectedOrReachTheSdk() = runTest {
        val host = host()
        casting(host)
        log.clear()
        host.setSubtitle(900)
        assertFalse(log.any { it.startsWith("tracks:") })
        assertFalse(host.state.value.controls!!.tracks.any { it.id == 900 && it.selected })
    }

    @Test fun audioReloadKeepsObservedPausePositionAndSelectedSubtitleUntilConfirmed() = runTest {
        val original = decision(ITEM)
        fun audioDecision(index: Int, method: PlayMethod) = PlayDecision(
            ITEM,
            original.mediaSource.copy(
                defaultAudioStreamIndex = index,
                mediaStreams = original.mediaSource.mediaStreams + listOf(
                    MediaStream(type = MediaStreamType.Audio, index = 1, displayTitle = "English"),
                    MediaStream(type = MediaStreamType.Audio, index = 2, displayTitle = "French")
                )
            ),
            method,
            "http://server.example/jf/Videos/item-1/stream?AudioStreamIndex=$index",
            emptyMap(),
            "audio-$index"
        )
        gateway.outcome = ClientResult.Success(PlayOutcome.Play(audioDecision(1, PlayMethod.DirectPlay)))
        val host = host()
        casting(host, paused = true)
        link.sink!!.onStatus(
            status(
                "paused",
                positionMs = 87_000,
                generation = host.generation()
            ).copy(activeTracks = listOf(4), commands = listOf("play", "pause", "seek", "stop", "tracks"))
        )
        gateway.outcome = ClientResult.Success(PlayOutcome.Play(audioDecision(2, PlayMethod.Transcode)))
        host.setAudio(-3)
        runCurrent()
        val reload = link.request!!
        assertEquals(87_000, reload.startMs)
        assertFalse(reload.autoplay)
        assertEquals(listOf(4L), reload.items.single().activeTracks)
        assertEquals(2, gateway.requests.last().audioStreamIndex)
        assertTrue(host.state.value.changingTrack)
        log.clear()
        host.remove(listOf(ENTRY))
        host.move(ENTRY, 0)
        host.append(listOf(CastPlayItem("other", "Other")), false)
        host.setShuffle(true)
        host.setRepeat("all")
        host.jump(ENTRY)
        runCurrent()
        assertFalse(
            log.any {
                it.startsWith("remove:") ||
                    it.startsWith("order:") ||
                    it.startsWith("insert:") ||
                    it.startsWith("jump:") ||
                    it.startsWith("repeat:")
            }
        )
        assertFalse(host.state.value.controls!!.tracks.first { it.id == -3 }.selected)
        link.sink!!.onStatus(
            status(
                "paused",
                87_000,
                host.generation()
            ).copy(
                customData = reload.items.single().customData,
                contentUrl = reload.items.single().url,
                activeTracks = listOf(4),
                commands = listOf("play", "pause", "seek", "stop", "tracks")
            )
        )
        runCurrent()
        assertFalse(host.state.value.changingTrack)
        assertTrue(host.state.value.controls!!.tracks.first { it.id == -3 }.selected)
        assertTrue(host.state.value.controls!!.tracks.first { it.id == 4 }.selected)
    }

    @Test fun stoppingWhileTheReceiverStillLoadsKeepsThePlace() = runTest {
        for (state in listOf("loading", "buffering")) {
            val host = host()
            casting(host)
            link.sink!!.onProgress(30_000)
            gateway.reports.clear()
            link.sink!!.onStatus(status(state, positionMs = 0, generation = host.generation()))
            runCurrent()
            host.stop()
            link.sink!!.onStatus(status("idle", positionMs = 0, generation = host.generation(), reason = "cancelled"))
            runCurrent()
            assertTrue("stopped:300000000" in gateway.reports, "$state: ${gateway.reports}")
            assertTrue(gateway.reports.none { it.endsWith(":0") || ":0:" in it }, "$state: ${gateway.reports}")
        }
    }

    @Test fun disconnectWhileSavingAudioReloadDoesNotIssueALoadOrLeaveControlsLocked() = runTest {
        val original = decision(ITEM)
        fun source(index: Int, method: PlayMethod) = PlayDecision(
            ITEM,
            original.mediaSource.copy(
                defaultAudioStreamIndex = index,
                mediaStreams = listOf(
                    MediaStream(type = MediaStreamType.Audio, index = 1),
                    MediaStream(type = MediaStreamType.Audio, index = 2)
                )
            ),
            method,
            "http://server.example/jf/Videos/item-1/stream?AudioStreamIndex=$index",
            emptyMap(),
            "audio-$index"
        )
        gateway.outcome = ClientResult.Success(PlayOutcome.Play(source(1, PlayMethod.DirectPlay)))
        val host = host()
        casting(host)
        val oldNonce = environment.viewing!!.nonce
        val held = CompletableDeferred<Unit>()
        environment.saveGate = held
        gateway.outcome = ClientResult.Success(PlayOutcome.Play(source(2, PlayMethod.Transcode)))
        log.clear()
        host.setAudio(-3)
        runCurrent()
        assertTrue(host.state.value.changingTrack)
        host.disconnect()
        held.complete(Unit)
        runCurrent()
        assertFalse("load" in log)
        assertFalse(host.state.value.changingTrack)
        assertEquals(oldNonce, environment.viewing!!.nonce)
        assertNull(environment.viewing!!.previous)
    }

    @Test fun aRefusedAudioNegotiationNeverSelectsTheRequestedTrack() = runTest {
        val original = decision(ITEM)
        gateway.outcome = ClientResult.Success(
            PlayOutcome.Play(
                PlayDecision(
                    ITEM,
                    original.mediaSource.copy(
                        defaultAudioStreamIndex = 1,
                        mediaStreams = listOf(
                            MediaStream(type = MediaStreamType.Audio, index = 1),
                            MediaStream(type = MediaStreamType.Audio, index = 2)
                        )
                    ),
                    original.method,
                    original.url,
                    original.headers,
                    original.playSessionId
                )
            )
        )
        val host = host()
        casting(host)
        host.setAudio(-3)
        runCurrent()
        assertFalse(host.state.value.changingTrack)
        assertNotNull(host.state.value.trackError)
        assertFalse(host.state.value.controls!!.tracks.first { it.id == -3 }.selected)
    }

    @Test fun aReceiverPauseAndAnAppPauseBothUpdateDesiredReturnIntent() = runTest {
        val host = host()
        casting(host)
        host.pause()
        assertTrue(host.state.value.cast!!.owner.intent.paused)
        link.sink!!.onStatus(status("paused", generation = host.generation()))
        host.play()
        assertFalse(host.state.value.cast!!.owner.intent.paused)
        link.sink!!.onStatus(status("playing", generation = host.generation()))
        link.sink!!.onStatus(status("paused", generation = host.generation()))
        assertTrue(host.state.value.cast!!.owner.intent.paused)
    }

    @Test fun behindTheProfileLockThePhoneCanPauseTheReceiverButNotStartIt() = runTest {
        var locked = false
        val host = host().also { it.admitted = { !locked } }
        casting(host)
        host.pause()
        link.sink!!.onStatus(status("paused", generation = host.generation()))
        locked = true
        // The notification's Play (CastSessionPlayer) lands here.
        host.play()
        assertTrue(host.state.value.cast!!.owner.intent.paused)
        locked = false
        host.play()
        assertFalse(host.state.value.cast!!.owner.intent.paused)
    }

    @Test fun twoRapidAdvancesCannotReportAnOlderItemAfterTheNewest() = runTest {
        val host = host()
        host.openChooser(CastPlayRequest(listOf(CastPlayItem(ITEM, "One"), CastPlayItem("two", "Two"), CastPlayItem("three", "Three"))))
        runCurrent()
        host.pick(ROUTE)
        link.sink!!.onConnected("Living room")
        runCurrent()
        fun observe(index: Int) {
            val item = link.request!!.items[index]
            link.sink!!.onStatus(
                status("playing", positionMs = 25, generation = host.generation()).copy(customData = item.customData, contentUrl = item.url)
            )
        }
        observe(0)
        runCurrent()
        gateway.items.clear()
        gateway.reports.clear()
        val held = CompletableDeferred<Unit>()
        gateway.encodingGate = held
        observe(1)
        runCurrent()
        observe(2)
        runCurrent()
        assertEquals(listOf(ITEM), gateway.items)
        held.complete(Unit)
        runCurrent()
        assertEquals(listOf(ITEM, "two", "two", "three"), gateway.items)
        assertEquals("three", host.state.value.queue.first { it.entry == host.state.value.cast!!.observed!!.entry }.itemId)
    }

    @Test fun aRejectedAudioLoadKeepsTheConfirmedTrackAndDurableBinding() = runTest {
        val original = decision(ITEM)
        fun source(index: Int, method: PlayMethod) = PlayDecision(
            ITEM,
            original.mediaSource.copy(
                defaultAudioStreamIndex = index,
                mediaStreams = listOf(
                    MediaStream(type = MediaStreamType.Audio, index = 1),
                    MediaStream(type = MediaStreamType.Audio, index = 2)
                )
            ),
            method,
            "http://server.example/jf/Videos/item-1/stream?AudioStreamIndex=$index",
            emptyMap(),
            "audio-$index"
        )
        gateway.outcome = ClientResult.Success(PlayOutcome.Play(source(1, PlayMethod.DirectPlay)))
        val host = host()
        casting(host)
        val originalNonce = environment.viewing!!.nonce
        gateway.outcome = ClientResult.Success(PlayOutcome.Play(source(2, PlayMethod.Transcode)))
        link.loadResult = false
        host.setAudio(-3)
        runCurrent()
        host.onProgress(6_000)
        assertEquals(originalNonce, environment.viewing!!.nonce)
        assertTrue(host.state.value.controls!!.tracks.first { it.id == -2 }.selected)
        assertFalse(host.state.value.controls!!.tracks.first { it.id == -3 }.selected)
        assertFalse(host.state.value.changingTrack)
    }

    @Test fun reloadStopsThePreviousPlaySessionAndNeverTheNewOne() = runTest {
        val original = decision(ITEM)
        fun source(index: Int, method: PlayMethod) = PlayDecision(
            ITEM,
            original.mediaSource.copy(
                defaultAudioStreamIndex = index,
                mediaStreams = listOf(
                    MediaStream(type = MediaStreamType.Audio, index = 1),
                    MediaStream(type = MediaStreamType.Audio, index = 2)
                )
            ),
            method,
            "http://server.example/jf/Videos/item-1/stream?AudioStreamIndex=$index",
            emptyMap(),
            "audio-$index"
        )
        gateway.outcome = ClientResult.Success(PlayOutcome.Play(source(1, PlayMethod.DirectPlay)))
        val host = host()
        casting(host)
        gateway.reports.clear()
        gateway.outcome = ClientResult.Success(PlayOutcome.Play(source(2, PlayMethod.Transcode)))
        host.setAudio(-3)
        runCurrent()
        assertNotNull(environment.viewing!!.previous)
        val loaded = link.request!!.items.single()
        link.sink!!.onStatus(
            status("playing", generation = host.generation()).copy(customData = loaded.customData, contentUrl = loaded.url)
        )
        runCurrent()
        assertTrue("encoding:audio-1" in gateway.reports)
        assertFalse("encoding:audio-2" in gateway.reports)
        assertNull(environment.viewing!!.previous)
    }

    /** Thirty songs cast from the thirteenth on, up to the point where the device plays it. */
    private fun TestScope.castingSongs(host: CastSenderHost) {
        host.openChooser(
            CastPlayRequest((0 until 30).map { CastPlayItem("song-$it", "Song $it", music = true, entry = "s$it") }, startIndex = 12)
        )
        runCurrent()
        host.pick(ROUTE)
        link.sink!!.onConnected("Living room")
        runCurrent()
        songsOn(host, listOf("s12", "s13", "s14"))
    }

    private fun TestScope.songsOn(host: CastSenderHost, queue: List<String>) {
        link.sink!!.onStatus(
            status("playing", generation = host.generation()).copy(contentUrl = link.request!!.items.first().url, queue = queue)
        )
        runCurrent()
    }

    @Test fun aLongListStartsWithAFewSongsAndComesBackWhole() = runTest {
        val host = host()
        castingSongs(host)
        assertEquals(listOf("s12", "s13", "s14"), link.request!!.items.map { it.customData["entry"] })
        // What plays soonest first; the songs from before the start go to their place in front of it.
        assertEquals(
            listOf("insert:10:null", "insert:5:null", "insert:5:s12", "insert:7:s12"),
            log.filter { it.startsWith("insert:") }
        )
        songsOn(host, (0 until 30).map { "s$it" })
        host.playHere()
        link.sink!!.onStatus(status("idle", positionMs = 0, generation = host.generation(), reason = "cancelled"))
        runCurrent()
        assertEquals((0 until 30).map { "s$it" }, host.state.value.localStart!!.items.map { it.entry })
        assertEquals("s12", host.state.value.localStart!!.entry)
    }

    @Test fun songsWaitForAServerThatIsAwayAndNoneIsLost() = runTest {
        val host = host()
        host.openChooser(
            CastPlayRequest((0 until 30).map { CastPlayItem("song-$it", "Song $it", music = true, entry = "s$it") }, startIndex = 12)
        )
        runCurrent()
        host.pick(ROUTE)
        link.sink!!.onConnected("Living room")
        runCurrent()
        gateway.outcome = ClientResult.Failure(ClientError(ErrorKind.NETWORK, "away"))
        songsOn(host, listOf("s12", "s13", "s14"))
        assertEquals(emptyList(), link.inserted)
        gateway.outcome = null
        advanceTimeBy(10_000)
        runCurrent()
        assertEquals((0 until 30).map { "s$it" }.toSet() - setOf("s12", "s13", "s14"), link.inserted.toSet())
        assertEquals(27, link.inserted.size)
        assertFalse(host.state.value.queueError)
    }

    @Test fun songsTheDeviceTookWithoutAnAnswerAreNotSentAgain() = runTest {
        val host = host()
        host.openChooser(
            CastPlayRequest((0 until 8).map { CastPlayItem("song-$it", "Song $it", music = true, entry = "s$it") }, startIndex = 0)
        )
        runCurrent()
        host.pick(ROUTE)
        link.sink!!.onConnected("Living room")
        runCurrent()
        link.insertResult = null
        songsOn(host, listOf("s0", "s1", "s2"))
        songsOn(host, (0 until 8).map { "s$it" })
        advanceTimeBy(60_000)
        runCurrent()
        assertEquals((3 until 8).map { "s$it" }, link.inserted)
        assertFalse(host.state.value.queueError)
    }

    @Test fun queueEditsReachTheReceiverAndDoNotInventObservedOrder() = runTest {
        gateway.followingItems = listOf(CastPlayItem("next", "Next"))
        val host = host()
        casting(host)
        log.clear()
        host.remove(listOf("1:next"))
        host.move("1:next", 0)
        host.append(listOf(CastPlayItem("extra", "Extra", music = true)), next = true)
        runCurrent()
        assertTrue("remove:[1:next]" in log)
        assertTrue("order:[1:next, 0:item-1]" in log)
        assertTrue("insert:1:1:next" in log)
        assertEquals(listOf("0:item-1", "1:next"), host.state.value.queue.map { it.entry })
    }

    private fun liveDecision(): PlayDecision {
        val base = decision(ITEM)
        return PlayDecision(
            base.itemId,
            base.mediaSource.copy(liveStreamId = "owned-live", isInfiniteStream = true),
            base.method,
            base.url,
            base.headers,
            base.playSessionId,
            ownedLiveStreamId = "owned-live"
        )
    }

    @Test fun authoritativeLiveSourceHasNoGuideDurationAndOwnershipStaysPrivate() = runTest {
        gateway.outcome = ClientResult.Success(PlayOutcome.Play(liveDecision()))
        val host = host()
        handoff(host)
        val item = link.request!!.items.single()
        assertTrue(item.live)
        assertNull(item.durationMs)
        assertFalse(item.customData.values.any { it == "owned-live" })
        assertEquals("owned-live", environment.viewing!!.items.single().ownedLiveStreamId)
        assertEquals("owned-live", environment.sessions.liveSources.values.single().single().ownedLiveStreamId)
    }

    @Test fun pendingLiveOwnershipSurvivesRestartUntilRevocationSucceeds() = runTest {
        gateway.outcome = ClientResult.Success(PlayOutcome.Play(liveDecision()))
        val host = host()
        casting(host)
        gateway.revokes = false
        host.stop()
        link.sink!!.onStatus(status("idle", generation = host.generation(), reason = "cancelled"))
        runCurrent()
        assertEquals("pending-revoke", environment.sessions.state.records.single().phase)
        assertEquals("owned-live", environment.sessions.liveSources.values.single().single().ownedLiveStreamId)
        // A new host sees only private storage, and restores ownership before retrying the pending credential.
        val restartedGateway = FakeGateway(log)
        CastSenderHost(backgroundScope, environment, restartedGateway) { currentTime }.bind(ACCOUNT)
        runCurrent()
        assertEquals("owned-live", restartedGateway.restoredLiveSources.single().ownedLiveStreamId)
        assertTrue(environment.sessions.liveSources.isEmpty())
        assertTrue(environment.sessions.secrets.isEmpty())
    }

    @Test fun localPauseIsAcknowledgedBeforePrepareAndLoad() = runTest {
        val host = host()
        handoff(host, output)
        assertEquals(1, log.count { it == "pause-local" })
        assertFalse(log.any { it.startsWith("prepare") || it == "load" }, log.toString())
        output.position.complete(62_000)
        runCurrent()
        val order = log.filter { it == "paused-local" || it.startsWith("prepare") || it == "load" }
        assertEquals(listOf("paused-local", "prepare:62000", "load"), order)
        assertEquals(62_000, link.request!!.startMs)
    }

    @Test fun nothingLoadsUntilTheViewerPicks() = runTest {
        val host = host()
        host.openChooser(request())
        runCurrent()
        link.routes.value = listOf(ROUTE, ROUTE.copy(id = "other"))
        runCurrent()
        assertFalse(log.any { it == "select" || it == "load" || it == "pause-local" }, log.toString())
        assertNull(host.state.value.cast)
    }

    @Test fun localIsReleasedOnlyOnceTheReceiverReportsPlaying() = runTest {
        val host = host()
        handoff(host, output)
        output.position.complete(5_000)
        runCurrent()
        assertEquals(0, output.released, "accepting a LOAD isn't playing")
        link.sink!!.onStatus(status("buffering", generation = host.generation()))
        runCurrent()
        assertEquals(0, output.released)
        link.sink!!.onStatus(status("playing", positionMs = 6_000, generation = host.generation()))
        runCurrent()
        assertEquals(1, output.released)
        assertEquals("cast", host.state.value.cast!!.owner.owner.kind)
        assertEquals(listOf("start:60000000"), gateway.reports)
    }

    @Test fun aStatusFromAnOlderViewingCommitsNothing() = runTest {
        val host = host()
        handoff(host, output)
        output.position.complete(5_000)
        runCurrent()
        link.sink!!.onStatus(status("playing", generation = 1))
        runCurrent()
        assertEquals(0, output.released)
        assertEquals("awaiting-ready", host.state.value.cast!!.owner.phase)
    }

    @Test fun refusedLoadKeepsLocalPausedWithResumeHere() = runTest {
        link.loadResult = false
        val host = host()
        handoff(host, output)
        output.position.complete(5_000)
        runCurrent()
        val cast = host.state.value.cast!!
        assertEquals("failed", cast.owner.phase)
        assertEquals("unsupported-media", cast.recovery)
        assertEquals(0, output.released)
        assertEquals(0, output.resumed, "resuming is the viewer's choice")
        assertTrue("end:true" in log)
        host.resumeHere()
        assertEquals(1, output.resumed)
        assertNull(host.state.value.localStart, "the player is still open")
        assertNull(host.state.value.cast)
    }

    @Test fun aLoadThatFailedWithTheConnectionSaysSo() = runTest {
        link.loadResult = false
        link.loadLost = true
        val host = host()
        handoff(host)
        assertEquals("link-lost", host.state.value.cast!!.recovery)
    }

    @Test fun serverRefusalIsAFailureNotAStall() = runTest {
        gateway.outcome =
            ClientResult.Success(PlayOutcome.Unplayable(app.pictureshow.core.playback.UnplayableReason.NO_COMPATIBLE_SOURCE, "no"))
        val host = host()
        handoff(host)
        assertEquals("unsupported-media", host.state.value.cast!!.recovery)
        assertFalse("load" in log)
    }

    @Test fun receiverThatNeverStartsTimesOutAndStopsWhatItLoaded() = runTest {
        link.loadResult = null
        val host = host()
        handoff(host)
        assertEquals("awaiting-ready", host.state.value.cast!!.owner.phase)
        advanceTimeBy(CAST_LOAD_TIMEOUT_MS + 1)
        runCurrent()
        assertEquals("receiver-timeout", host.state.value.cast!!.recovery)
        assertTrue("stop" in log)
        assertTrue("end:true" in log)
    }

    @Test fun failedHandoffFromADetailScreenOpensAPlayer() = runTest {
        link.loadResult = false
        val host = host()
        handoff(host, startMs = 5_000)
        host.resumeHere()
        assertEquals(CastLocalStart(ITEM, 5_000, false, 1), host.state.value.localStart?.copy(items = emptyList(), entry = null))
        host.localStartHandled(1)
        assertNull(host.state.value.localStart)
    }

    @Test fun closedPlayerMakesResumeOpenANewOne() = runTest {
        link.loadResult = false
        val host = host()
        handoff(host, output)
        output.position.complete(5_000)
        runCurrent()
        host.localClosed(output)
        host.resumeHere()
        assertEquals(0, output.resumed)
        assertNotNull(host.state.value.localStart)
    }

    @Test fun disconnectLeavesTheReceiverAndStopsReporting() = runTest {
        val host = host()
        casting(host)
        gateway.reports.clear()
        log.clear()
        host.disconnect()
        runCurrent()
        assertEquals(listOf("end:false"), log.filter { it == "stop" || it.startsWith("end") })
        assertEquals("disconnected", host.state.value.cast!!.owner.phase)
        assertTrue(environment.mayBeLive, "a viewing may still be running")
        assertEquals(1, gateway.reports.size, "one last report of where the receiver had got to, then silence")
        gateway.reports.clear()
        advanceTimeBy(CAST_REPORT_MS * 3)
        runCurrent()
        assertEquals(emptyList(), gateway.reports)
    }

    @Test fun reattachTakesTheReceiversClockNotAnOldOne() = runTest {
        val host = host()
        casting(host)
        val generation = host.generation()
        host.disconnect()
        advanceTimeBy(60_000)
        link.sink!!.onConnected("Living room")
        assertNull(host.state.value.controls, "no controls until the receiver answers")
        link.sink!!.onStatus(status("paused", positionMs = 90_000, generation = generation))
        runCurrent()
        val cast = host.state.value.cast!!
        assertEquals("active", cast.owner.phase)
        assertEquals(900_000_000, cast.observed!!.ticks)
        assertEquals(true, cast.commands!!.fresh)
    }

    @Test fun reportsGoOutOnlyWhileAttached() = runTest {
        val host = host()
        casting(host)
        gateway.reports.clear()
        advanceTimeBy(CAST_REPORT_MS + 1)
        runCurrent()
        assertEquals(1, gateway.reports.count { it.startsWith("progress") })
        link.sink!!.onSuspended()
        advanceTimeBy(CAST_REPORT_MS * 2)
        runCurrent()
        assertEquals(1, gateway.reports.count { it.startsWith("progress") })
    }

    @Test fun stateChangeReportsAtOnce() = runTest {
        val host = host()
        casting(host)
        gateway.reports.clear()
        link.sink!!.onStatus(status("paused", positionMs = 7_000, generation = host.generation()))
        runCurrent()
        assertEquals(listOf("progress:70000000:true"), gateway.reports)
    }

    @Test fun commandsGoOnlyThroughTheReducer() = runTest {
        val host = host()
        casting(host)
        log.clear()
        host.pause()
        host.seekTo(300_000_000)
        runCurrent()
        assertEquals(listOf("pause", "seek:30000"), log.filter { it == "pause" || it.startsWith("seek") })
        link.sink!!.onSuspended()
        log.clear()
        host.play()
        assertEquals(emptyList(), log.filter { it == "play" })
    }

    @Test fun theScreenMovesWhileTheReceiverPlaysWithNoStatus() = runTest {
        val host = host()
        casting(host)
        link.sink!!.onProgress(61_000)
        assertEquals(610_000_000, host.state.value.cast!!.observed!!.ticks)
    }

    @Test fun periodicReportsCarryTheClockNotTheLastStatus() = runTest {
        val host = host()
        casting(host)
        gateway.reports.clear()
        link.sink!!.onProgress(20_000)
        link.position = 21_000
        advanceTimeBy(CAST_REPORT_MS + 1)
        runCurrent()
        assertEquals(listOf("progress:210000000:false"), gateway.reports)
    }

    @Test fun stopSavesThePositionAtTheMomentOfStop() = runTest {
        val host = host()
        casting(host)
        link.sink!!.onProgress(30_000)
        // The clock has gone on since its last tick, and this reading has to come before the receiver hears anything.
        link.position = 30_400
        host.stop()
        link.position = 0
        link.sink!!.onStatus(status("idle", positionMs = 0, generation = host.generation(), reason = "cancelled"))
        runCurrent()
        assertTrue("stopped:304000000" in gateway.reports, gateway.reports.toString())
    }

    @Test fun stopWithNoClockToAskSavesTheLastTick() = runTest {
        val host = host()
        casting(host)
        link.sink!!.onProgress(30_000)
        host.stop()
        link.sink!!.onStatus(status("idle", positionMs = 0, generation = host.generation(), reason = "cancelled"))
        runCurrent()
        assertTrue("stopped:300000000" in gateway.reports, gateway.reports.toString())
    }

    @Test fun playHereReturnsToThePositionAtTheMomentOfTheTap() = runTest {
        val host = host()
        casting(host)
        link.position = 44_000
        host.playHere()
        link.sink!!.onStatus(status("idle", positionMs = 0, generation = host.generation(), reason = "cancelled"))
        runCurrent()
        assertEquals(44_000, host.state.value.localStart!!.positionMs)
        assertTrue("stopped:440000000" in gateway.reports)
    }

    @Test fun whilePausedThePositionHoldsStillOnEveryRoute() = runTest {
        val host = host()
        casting(host, paused = true)
        link.sink!!.onProgress(99_000)
        link.position = 99_000
        assertEquals(50_000_000, host.state.value.cast!!.observed!!.ticks)
        gateway.reports.clear()
        advanceTimeBy(CAST_REPORT_MS + 1)
        runCurrent()
        assertEquals(listOf("progress:50000000:true"), gateway.reports)
        host.stop()
        link.sink!!.onStatus(status("idle", positionMs = 0, generation = host.generation(), reason = "cancelled"))
        runCurrent()
        assertTrue("stopped:50000000" in gateway.reports)
    }

    @Test fun disconnectLeavesTheServerWithThePositionAtThatMoment() = runTest {
        val host = host()
        casting(host)
        gateway.reports.clear()
        link.position = 70_000
        host.disconnect()
        runCurrent()
        assertEquals(listOf("progress:700000000:false"), gateway.reports)
        assertEquals("disconnected", host.state.value.cast!!.owner.phase)
    }

    @Test fun signingOutSavesThePositionAtThatMoment() = runTest {
        val host = host()
        casting(host)
        link.position = 80_000
        host.bind(null)
        runCurrent()
        assertTrue("stopped:800000000" in gateway.reports, gateway.reports.toString())
    }

    @Test fun signingOutWhileDetachedSavesWhatTheReceiverSaysBeforeRevoking() = runTest {
        val host = host()
        casting(host)
        link.position = 70_000
        host.disconnect()
        runCurrent()
        val generation = link.request!!.items.single().customData.getValue("generation")
        val nonce = link.request!!.items.single().customData.getValue("nonce")
        val url = link.request!!.items.single().url
        gateway.reports.clear()
        log.clear()
        host.bind(null)
        runCurrent()
        assertFalse("revoke:$SESSION_TOKEN" in log, "the last report needs the session")
        assertEquals(emptyList(), gateway.reports)
        link.sink!!.onConnected(null)
        link.sink!!.onStatus(
            status("playing", positionMs = 500_000)
                .copy(customData = mapOf("nonce" to nonce, "generation" to generation, "entry" to ENTRY), contentUrl = url)
        )
        runCurrent()
        assertTrue("stopped:5000000000" in gateway.reports, gateway.reports.toString())
        assertTrue("revoke:$SESSION_TOKEN" in log)
        assertTrue(log.indexOf("reported-stopped") < log.indexOf("revoke:$SESSION_TOKEN"))
    }

    @Test fun changingAccountDuringTheWaitKeepsTheSessionForTheLastReport() = runTest {
        val host = host()
        casting(host)
        link.position = 70_000
        host.disconnect()
        runCurrent()
        val first = link.request!!.items.single()
        gateway.reports.clear()
        log.clear()
        host.bind(null)
        runCurrent()
        host.bind(ACCOUNT.copy(user = User("someone-else", "Bo")))
        runCurrent()
        assertFalse("revoke:$SESSION_TOKEN" in log, "the wait still has a report to make with it")
        link.sink!!.onConnected(null)
        link.sink!!.onStatus(
            status("playing", positionMs = 500_000).copy(
                customData = mapOf(
                    "nonce" to first.customData.getValue("nonce"),
                    "generation" to first.customData.getValue("generation"),
                    "entry" to ENTRY
                ),
                contentUrl = first.url
            )
        )
        runCurrent()
        assertTrue("stopped:5000000000" in gateway.reports, gateway.reports.toString())
        assertEquals(1, log.count { it == "revoke:$SESSION_TOKEN" }, log.toString())
        assertTrue(log.indexOf("reported-stopped") < log.indexOf("revoke:$SESSION_TOKEN"))
    }

    @Test fun aDetachedAnswerPastTheEndIsHeldToTheDuration() = runTest {
        val host = host()
        casting(host)
        host.disconnect()
        runCurrent()
        val first = link.request!!.items.single()
        gateway.reports.clear()
        host.bind(null)
        runCurrent()
        link.sink!!.onConnected(null)
        link.sink!!.onStatus(
            status("playing", positionMs = 900_000).copy(
                durationMs = 600_000,
                customData = mapOf(
                    "nonce" to first.customData.getValue("nonce"),
                    "generation" to first.customData.getValue("generation"),
                    "entry" to ENTRY
                ),
                contentUrl = first.url
            )
        )
        runCurrent()
        assertTrue("stopped:6000000000" in gateway.reports, gateway.reports.toString())
    }

    @Test fun signingOutWhileDetachedWithNoAnswerStillRevokes() = runTest {
        val host = host()
        casting(host)
        link.position = 70_000
        host.disconnect()
        runCurrent()
        gateway.reports.clear()
        log.clear()
        host.bind(null)
        advanceTimeBy(CAST_SEARCH_MS + CAST_RETIRE_MS + 1)
        runCurrent()
        assertTrue("stopped:700000000" in gateway.reports, "the position from Disconnect stands: ${gateway.reports}")
        assertTrue("revoke:$SESSION_TOKEN" in log)
    }

    @Test fun aReceiverEndingAtZeroKeepsTheResumePoint() = runTest {
        val host = host()
        casting(host)
        link.sink!!.onProgress(30_000)
        link.sink!!.onStatus(status("idle", positionMs = 0, generation = host.generation(), reason = "error"))
        runCurrent()
        assertEquals("receiver-error", host.state.value.cast!!.notice)
        assertTrue("stopped:300000000" in gateway.reports, gateway.reports.toString())
    }

    @Test fun replacingAViewingSavesTheOldOnesPosition() = runTest {
        val host = host()
        casting(host)
        link.position = 33_000
        host.openChooser(CastPlayRequest(listOf(CastPlayItem("item-2", "Another"))))
        runCurrent()
        host.pick(ROUTE)
        runCurrent()
        assertTrue("stopped:330000000" in gateway.reports, gateway.reports.toString())
    }

    @Test fun aRelativeSeekStartsFromTheClock() = runTest {
        val host = host()
        casting(host)
        link.sink!!.onProgress(100_000)
        log.clear()
        host.seekBy(300_000_000)
        assertTrue("seek:130000" in log, log.toString())
    }

    @Test fun aTimeoutSaysTheLikelyReasonAndWhatToTry() = runTest {
        val message = castRecoveryMessage("receiver-timeout", "Den")
        assertTrue(message.startsWith("Den didn't start in time."), message)
        assertTrue("may not be able to reach your server" in message, "a guess reads as one: $message")
        assertTrue("an address Den can reach" in message, message)
    }

    @Test fun stopCastingWaitsForTheReceiverThenCleansUp() = runTest {
        val host = host()
        casting(host)
        gateway.reports.clear()
        log.clear()
        host.stop()
        runCurrent()
        assertTrue("stop" in log)
        assertFalse(log.any { it.startsWith("end") })
        assertFalse(gateway.reports.any { it.startsWith("stopped") }, "not yet")
        link.sink!!.onStatus(status("idle", generation = host.generation(), reason = "cancelled"))
        runCurrent()
        assertTrue("end:true" in log)
        assertEquals(listOf("stopped:50000000", "encoding:play-session"), gateway.reports)
        assertNull(host.state.value.cast)
        assertFalse(environment.mayBeLive)
    }

    @Test fun unconfirmedStopNeedsAChoice() = runTest {
        val host = host()
        casting(host)
        host.stop()
        advanceTimeBy(CAST_STOP_TIMEOUT_MS + 1)
        runCurrent()
        val cast = host.state.value.cast!!
        assertEquals("return-uncertain", cast.owner.phase)
        assertEquals("unknown", cast.stop)
        assertEquals(emptyList(), gateway.reports.filter { it.startsWith("stopped") }, "it may still be playing")
        host.resumeHere()
        assertNull(host.state.value.localStart, "not without the explicit choice")
        host.resumeHere(confirmed = true)
        runCurrent()
        assertEquals(ITEM, host.state.value.localStart?.itemId)
        assertTrue(gateway.reports.any { it.startsWith("stopped") })
    }

    @Test fun playHereKeepsThePauseAndThePosition() = runTest {
        val host = host()
        casting(host)
        val generation = host.generation()
        link.sink!!.onStatus(status("paused", positionMs = 120_000, generation = generation))
        runCurrent()
        host.playHere()
        runCurrent()
        assertNull(host.state.value.localStart, "waits for the receiver")
        link.sink!!.onStatus(status("idle", positionMs = 0, generation = generation, reason = "cancelled"))
        runCurrent()
        val start = host.state.value.localStart!!
        assertFalse(host.consumeStartPaused("another item"), "only the player Play here opened")
        assertTrue(host.consumeStartPaused(ITEM), "the new player starts paused")
        assertFalse(host.consumeStartPaused(ITEM), "and only once")
        assertEquals(120_000, start.positionMs)
        assertTrue(start.paused)
        assertTrue(gateway.reports.contains("stopped:1200000000"))
    }

    @Test fun playHereWhilePlayingKeepsPlaying() = runTest {
        val host = host()
        casting(host)
        host.playHere()
        link.sink!!.onStatus(status("idle", generation = host.generation(), reason = "cancelled"))
        runCurrent()
        assertFalse(host.state.value.localStart!!.paused)
        assertFalse(host.consumeStartPaused(ITEM), "a viewing that was playing opens playing")
    }

    @Test fun receiverFinishingTellsTheViewerAndStartsNothing() = runTest {
        val host = host()
        casting(host)
        link.sink!!.onStatus(status("idle", positionMs = 600_000, generation = host.generation(), reason = "finished"))
        runCurrent()
        val cast = host.state.value.cast!!
        assertEquals("receiver-finished", cast.notice)
        assertNull(host.state.value.localStart)
        assertTrue(gateway.reports.any { it == "stopped:6000000000" })
        assertTrue("end:true" in log)
    }

    @Test fun someoneElsesMediaIsLeftAlone() = runTest {
        val host = host()
        casting(host)
        log.clear()
        link.sink!!.onStatus(status("playing", generation = null, session = 30).copy(customData = emptyMap()))
        runCurrent()
        assertEquals("receiver-taken", host.state.value.cast!!.notice)
        assertEquals(listOf("end:false"), log.filter { it == "stop" || it.startsWith("end") })
    }

    @Test fun droppedCustomDataStillMatchesByTheUrlWeLoaded() = runTest {
        val host = host()
        handoff(host)
        val url = link.request!!.items.single().url
        host.state.value.cast!!.let { assertEquals("awaiting-ready", it.owner.phase) }
        link.sink!!.onStatus(status("playing").copy(customData = emptyMap(), contentUrl = url))
        runCurrent()
        assertEquals("active", host.state.value.cast!!.owner.phase)
    }

    @Test fun lostLinkDuringAHandoffFailsItAndWhileCastingKeepsTheOwner() = runTest {
        val host = host()
        handoff(host, output)
        link.sink!!.onEnded()
        assertEquals("link-lost", host.state.value.cast!!.recovery)

        val second = host()
        casting(second)
        link.sink = second
        link.sink!!.onEnded()
        assertEquals("disconnected", second.state.value.cast!!.owner.phase)
        assertEquals("link-lost", second.state.value.cast!!.notice)
    }

    private val stored = CastViewingRecord(
        nonce = "stored-nonce",
        server = "server",
        viewer = "me",
        route = ROUTE.id,
        device = SESSION_DEVICE,
        session = "cast-39",
        generation = 40,
        items = listOf(CastViewedItem(ENTRY, ITEM, "source", "ps", "Transcode", MEDIA_URL)),
        title = "A film",
        deviceName = "Living room"
    )

    private val storedSession = TemporarySession("server", "me", SESSION_DEVICE, "this-sender", 40, "active", "ref")

    /** What a process death leaves behind: the record, the session and nothing in memory. */
    private fun afterProcessDeath() {
        environment.mayBeLive = true
        environment.viewing = stored
        environment.sessions = CastStoredSessions(
            TemporaryState(listOf(storedSession)),
            mapOf("ref" to ACCOUNT.copy(accessToken = SESSION_TOKEN, deviceId = SESSION_DEVICE))
        )
    }

    private fun receiverData(vararg extra: Pair<String, String>) =
        mapOf("nonce" to "stored-nonce", "generation" to "40", "entry" to ENTRY) + extra

    private fun TestScope.reattaching(data: Map<String, String>, url: String? = "$MEDIA_URL?static=true&ApiKey=x"): CastSenderHost {
        afterProcessDeath()
        val host = host()
        host.setForeground(true)
        runCurrent()
        link.sink!!.onConnected("Living room")
        link.sink!!.onStatus(status("playing", positionMs = 30_000).copy(customData = data, contentUrl = url))
        runCurrent()
        return host
    }

    @Test fun afterProcessDeathOnlyOurOwnMediaReattaches() = runTest {
        val host = reattaching(receiverData("item" to "planted", "playSession" to "planted", "source" to "planted"))
        assertEquals(1, environment.linkBuilds)
        val cast = host.state.value.cast!!
        assertEquals("cast", cast.owner.owner.kind)
        assertEquals(40, cast.owner.owner.generation)
        assertEquals("active", cast.owner.phase)
        assertEquals(300_000_000, cast.observed!!.ticks)
        host.stop()
        link.sink!!.onStatus(status("idle", reason = "cancelled").copy(customData = receiverData()))
        runCurrent()
        assertTrue(gateway.reports.contains("encoding:ps"), "cleanup reports what we stored, not what the receiver claims")
        assertEquals(setOf(ITEM), gateway.items.toSet())
        assertEquals(setOf(SESSION_TOKEN), gateway.callers.toSet())
        assertTrue("revoke:$SESSION_TOKEN" in log)
    }

    private fun assertForeign(host: CastSenderHost) {
        assertNull(host.state.value.cast)
        assertFalse(environment.mayBeLive)
        assertEquals(listOf("end:false"), log.filter { it == "stop" || it.startsWith("end") })
        assertEquals(emptyList(), gateway.reports)
    }

    @Test fun craftedCustomDataIsForeignAndNeverReported() = runTest {
        val host = reattaching(
            mapOf(
                "generation" to "40",
                "server" to "server",
                "viewer" to "me",
                "entry" to ENTRY,
                "item" to "planted",
                "playSession" to "planted"
            )
        )
        assertForeign(host)
    }

    @Test fun replayedNonceWithAnotherUrlIsForeign() = runTest {
        assertForeign(reattaching(receiverData(), url = "http://elsewhere.example/planted.mp4"))
    }

    @Test fun replayedNonceWithNoUrlIsForeign() = runTest {
        assertForeign(reattaching(receiverData(), url = null))
    }

    @Test fun replayedNonceOnAnotherRouteIsForeign() = runTest {
        link.joined = "provider:another"
        assertForeign(reattaching(receiverData()))
    }

    @Test fun foreignMediaRevokesTheSessionWeStillHeld() = runTest {
        reattaching(receiverData("nonce" to "someone-elses"))
        assertTrue("revoke:$SESSION_TOKEN" in log)
        assertNull(environment.viewing)
        assertEquals(emptyList(), environment.sessions.state.records)
        assertEquals(emptyMap(), environment.sessions.secrets)
    }

    @Test fun withNoSessionToResumeTheViewingIsStillOfferedAndCanBeEnded() = runTest {
        afterProcessDeath()
        val host = host()
        host.setForeground(true)
        advanceTimeBy(CAST_SEARCH_MS + 1)
        runCurrent()
        val cast = host.state.value.cast!!
        assertEquals("disconnected", cast.owner.phase)
        assertEquals("A film", host.state.value.title)
        assertFalse("revoke:$SESSION_TOKEN" in log, "it may still be playing")
        host.dismiss()
        runCurrent()
        assertTrue("revoke:$SESSION_TOKEN" in log)
    }

    @Test fun theReceiverGetsItsOwnSessionNeverTheViewersToken() = runTest {
        val host = host()
        casting(host)
        host.stop()
        link.sink!!.onStatus(status("idle", generation = host.generation(), reason = "cancelled"))
        runCurrent()
        assertTrue("provision:secret-token" in log, "only approving the session uses the viewer's token")
        assertEquals(setOf(SESSION_TOKEN), gateway.callers.toSet())
        assertFalse("secret-token" in link.request.toString())
        val item = link.request!!.items.single()
        assertFalse("secret-token" in item.url)
        assertFalse(item.tracks.any { "secret-token" in it.url })
    }

    @Test fun onlyWhatAReattachComparesIsOnTheReceiver() = runTest {
        val host = host()
        handoff(host)
        assertEquals(setOf("app", "nonce", "generation", "entry"), link.request!!.items.single().customData.keys)
        val record = environment.viewing!!
        assertEquals(ROUTE.id, record.route)
        assertEquals(SESSION_DEVICE, record.device)
        assertEquals(MEDIA_URL, record.items.single().url)
        assertFalse(SESSION_TOKEN in record.toString())
        assertFalse(host.state.value.toString().contains(SESSION_TOKEN))
    }

    @Test fun stoppingRevokesOnlyAfterTheLastReport() = runTest {
        val host = host()
        casting(host)
        log.clear()
        host.stop()
        link.sink!!.onStatus(status("idle", generation = host.generation(), reason = "cancelled"))
        runCurrent()
        assertTrue(gateway.reports.any { it.startsWith("stopped") })
        assertEquals(listOf("revoke:$SESSION_TOKEN"), log.filter { it.startsWith("revoke") })
        assertEquals(emptyList(), environment.sessions.state.records)
        assertEquals(emptyMap(), environment.sessions.secrets)
        assertNull(environment.viewing)
    }

    @Test fun aFailedLoadRevokes() = runTest {
        val host = host()
        link.loadResult = false
        handoff(host)
        runCurrent()
        assertEquals("unsupported-media", host.state.value.cast!!.recovery)
        assertTrue("revoke:$SESSION_TOKEN" in log)
        assertEquals(emptyList(), environment.sessions.state.records)
    }

    @Test fun aLoadTimeoutRevokes() = runTest {
        val host = host()
        link.loadResult = null
        handoff(host)
        advanceTimeBy(CAST_LOAD_TIMEOUT_MS + 1)
        runCurrent()
        assertTrue("revoke:$SESSION_TOKEN" in log)
    }

    @Test fun disconnectKeepsTheSessionForTheReceiver() = runTest {
        val host = host()
        casting(host)
        host.disconnect()
        runCurrent()
        assertFalse("revoke:$SESSION_TOKEN" in log)
        assertEquals("active", environment.sessions.state.records.single().phase)
    }

    @Test fun anUnconfirmedStopKeepsTheSessionUntilTheViewerChooses() = runTest {
        val host = host()
        casting(host)
        host.stop()
        advanceTimeBy(CAST_STOP_TIMEOUT_MS + 1)
        runCurrent()
        assertFalse("revoke:$SESSION_TOKEN" in log, "it may still be playing")
        host.resumeHere(confirmed = true)
        runCurrent()
        assertTrue("revoke:$SESSION_TOKEN" in log)
    }

    @Test fun quickConnectOffRefusesTheCastAndNeverFallsBackToTheViewersToken() = runTest {
        gateway.issue = CastSessionIssue.QuickConnectOff
        val host = host()
        handoff(host)
        runCurrent()
        assertEquals("quick-connect-off", host.state.value.cast!!.recovery)
        assertFalse("load" in log)
        assertNull(link.request)
        assertEquals(emptyList(), environment.sessions.state.records)
        assertTrue("Quick Connect" in castRecoveryMessage("quick-connect-off", "Living room"))
    }

    @Test fun aFailedSessionNeverFallsBackToTheViewersToken() = runTest {
        gateway.issue = CastSessionIssue.Failed
        val host = host()
        handoff(host)
        runCurrent()
        assertEquals("server-unreachable", host.state.value.cast!!.recovery)
        assertNull(link.request)
    }

    @Test fun signingOutStopsTheReceiverAndRevokes() = runTest {
        val host = host()
        casting(host)
        log.clear()
        gateway.reports.clear()
        host.bind(null)
        runCurrent()
        assertEquals(listOf("stop", "end:true"), log.filter { it == "stop" || it.startsWith("end") })
        assertTrue(gateway.reports.any { it.startsWith("stopped") })
        assertTrue("revoke:$SESSION_TOKEN" in log)
        assertNull(host.state.value.cast)
        assertNull(environment.viewing)
    }

    @Test fun changingAccountStopsTheReceiverAndRevokes() = runTest {
        val host = host()
        casting(host)
        log.clear()
        host.bind(ACCOUNT.copy(user = User("someone-else", "Bo")))
        runCurrent()
        assertTrue("stop" in log)
        assertTrue("revoke:$SESSION_TOKEN" in log)
    }

    @Test fun signingOutWhileDetachedRejoinsToStopOnlyOurOwnMedia() = runTest {
        val host = host()
        casting(host)
        host.disconnect()
        runCurrent()
        val nonce = link.request!!.items.single().customData.getValue("nonce")
        val url = link.request!!.items.single().url
        log.clear()
        host.bind(null)
        runCurrent()
        assertTrue("select" in log, "revoking alone doesn't stop a file the server serves without a token")
        link.sink!!.onConnected(null)
        link.sink!!.onStatus(
            status("playing").copy(customData = mapOf("nonce" to nonce, "generation" to "0", "entry" to ENTRY), contentUrl = url)
        )
        assertFalse("stop" in log, "a claim that doesn't match what we stored isn't stopped")
        assertEquals(listOf("end:false"), log.filter { it.startsWith("end") })
        runCurrent()
        assertTrue("revoke:$SESSION_TOKEN" in log)
    }

    @Test fun aRevocationThatCantReachTheServerStaysPendingAndGoesFirstNextTime() = runTest {
        val host = host()
        casting(host)
        gateway.revokes = false
        host.stop()
        link.sink!!.onStatus(status("idle", generation = host.generation(), reason = "cancelled"))
        runCurrent()
        assertEquals("pending-revoke", environment.sessions.state.records.single().phase)
        assertEquals(1, environment.sessions.secrets.size, "kept until the server has it")
        gateway.revokes = true
        log.clear()
        host.bind(ACCOUNT)
        runCurrent()
        assertEquals(listOf("revoke:$SESSION_TOKEN"), log.filter { it.startsWith("revoke") })
        assertEquals(emptyList(), environment.sessions.state.records)
        assertEquals(emptyMap(), environment.sessions.secrets)
    }

    @Test fun aNewCastCleansUpBeforeAnotherSessionAndRefusesIfItCant() = runTest {
        val host = host()
        casting(host)
        gateway.revokes = false
        host.stop()
        link.sink!!.onStatus(status("idle", generation = host.generation(), reason = "cancelled"))
        runCurrent()
        host.dismiss()
        log.clear()
        handoff(host)
        runCurrent()
        assertFalse(log.any { it.startsWith("provision") }, "the old session is still alive and nothing can replace it yet")
        assertEquals("server-unreachable", host.state.value.cast!!.recovery)
    }

    @Test fun aStatusClaimingOurGenerationWithoutOurNonceIsNotOurs() = runTest {
        val host = host()
        casting(host)
        link.sink!!.onStatus(
            status("playing", session = 30).copy(
                customData = mapOf("generation" to host.generation().toString(), "entry" to ENTRY),
                contentUrl = "http://elsewhere.example/planted.mp4"
            )
        )
        runCurrent()
        assertEquals("receiver-taken", host.state.value.cast!!.notice)
        assertEquals(listOf("end:false"), log.filter { it == "stop" || it.startsWith("end") })
    }

    @Test fun nothingReachesTheLinkBeforeTheChooserOrAReasonToReattach() = runTest {
        val host = host()
        host.setForeground(true)
        host.openChooser(null)
        runCurrent()
        assertEquals(0, environment.linkBuilds)
    }

    @Test fun theTvInterfaceNeverBuildsALink() = runTest {
        environment.tvInterface = true
        environment.mayBeLive = true
        val host = host()
        host.setForeground(true)
        host.openChooser(request())
        host.pick(ROUTE)
        runCurrent()
        assertEquals(0, environment.linkBuilds)
        assertEquals("tv-interface", host.state.value.capability.state)
    }

    @Test fun discoveryRunsOnlyWhileTheChooserIsOpen() = runTest {
        val host = host()
        host.openChooser(request())
        runCurrent()
        assertTrue(link.discovering)
        assertEquals("ready", host.state.value.capability.state)
        host.closeChooser()
        assertFalse(link.discovering)
        assertEquals(emptyList(), host.state.value.routes)
    }

    @Test fun searchEndsInASayableState() = runTest {
        link.routes.value = emptyList()
        val host = host()
        host.openChooser(request())
        runCurrent()
        assertEquals("searching", host.state.value.capability.state)
        advanceTimeBy(CAST_SEARCH_MS + 1)
        runCurrent()
        assertEquals("no-targets", host.state.value.capability.state)
    }

    @Test fun missingPlayServicesIsAStateNotACrashAndSearchesNothing() = runTest {
        environment.servicesState = "missing"
        val host = host()
        host.openChooser(request())
        runCurrent()
        assertEquals("services-missing", host.state.value.capability.state)
        assertEquals(true, host.state.value.capability.jellyfinRemote)
        assertEquals(0, environment.linkBuilds)
    }

    @Test fun aSlowServicesCheckHoldsNothingUpAndAClosedChooserSearchesNothing() = runTest {
        val gate = CompletableDeferred<Unit>()
        environment.servicesGate = gate
        val host = host()
        host.openChooser(request())
        runCurrent()
        assertEquals(true, host.state.value.chooserOpen)
        assertEquals(0, environment.linkBuilds)
        host.closeChooser()
        gate.complete(Unit)
        runCurrent()
        assertEquals(0, environment.linkBuilds)
        host.openChooser(request())
        runCurrent()
        assertTrue(link.discovering)
    }

    @Test fun turnedOffMeansNoSearchAndNoReattachButLeavesTheReceiverPlaying() = runTest {
        val host = host()
        casting(host)
        log.clear()
        host.setEnabled(false)
        runCurrent()
        assertEquals("viewer-disabled", host.state.value.capability.state)
        assertEquals(listOf("end:false"), log.filter { it == "stop" || it.startsWith("end") })
        host.openChooser(request())
        runCurrent()
        assertFalse(link.discovering)
    }

    @Test fun anAddressTheReceiverCanNotReachStopsBeforeAnythingHappens() = runTest {
        val host = host(ACCOUNT.copy(server = ACCOUNT.server.copy(url = "http://127.0.0.1:8096")))
        host.openChooser(request())
        runCurrent()
        host.pick(ROUTE)
        runCurrent()
        assertEquals("loopback", host.state.value.blockedReach?.category)
        assertNull(host.state.value.cast)
        assertFalse("select" in log)
    }

    @Test fun theTokenStaysOutOfEverythingLoggableAndOutOfCustomData() = runTest {
        val host = host()
        handoff(host)
        val item = link.request!!.items.single()
        assertTrue("ApiKey=$SESSION_TOKEN" in item.url, "the receiver can't send a header")
        assertTrue("ApiKey=$SESSION_TOKEN" in item.tracks.single().url)
        assertFalse(SESSION_TOKEN in item.customData.values.joinToString())
        assertFalse(SESSION_TOKEN in item.toString())
        assertFalse(SESSION_TOKEN in item.tracks.single().toString())
        assertFalse(SESSION_TOKEN in CastStatus(contentUrl = item.url).toString())
        assertFalse(SESSION_TOKEN in host.state.value.toString())
        assertFalse(SESSION_TOKEN in environment.sessions.toString(), "an account prints without its token")
    }

    @Test fun queueEntriesStayDistinctWhenTheSameItemRepeats() = runTest {
        val host = host()
        host.openChooser(
            CastPlayRequest(listOf(CastPlayItem(ITEM, "A"), CastPlayItem(ITEM, "A"), CastPlayItem("item-2", "B")), startIndex = 1)
        )
        runCurrent()
        host.pick(ROUTE)
        link.sink!!.onConnected("Living room")
        runCurrent()
        val entries = link.request!!.items.map { it.customData["entry"] }
        assertEquals(listOf("0:item-1", "1:item-1", "2:item-2"), entries)
        assertEquals(1, link.request!!.startIndex)
    }

    @Test fun seamLabelsTellSameNamedDevicesApartWithoutAddresses() {
        val routes = listOf(CastRoute("id-aaaa", "TV"), CastRoute("id-bbbb", "TV"), CastRoute("id-cccc", "Den"))
        assertEquals("TV (aaaa)", castRouteLabel(routes[0], routes))
        assertEquals("Den", castRouteLabel(routes[2], routes))
    }

    private val den = CastRoute("provider:route-den", "Den")

    private fun anotherItem() =
        CastPlayRequest(listOf(CastPlayItem("item-2", "Another film")), startMs = 1_000, paused = false, local = null)

    private fun CastSenderHost.pickFrom(route: CastRoute, playRequest: CastPlayRequest) {
        openChooser(playRequest)
        pick(route)
    }

    private fun answering(host: CastSenderHost) = link.request!!.items.single().customData.getValue("generation").toLong().also {
        assertEquals(host.generation(), it)
    }

    @Test fun playOnTheSameReceiverWithAnotherItemReplacesItOnTheSameLink() = runTest {
        val host = host()
        casting(host)
        val old = host.generation()
        log.clear()
        gateway.reports.clear()
        host.pickFrom(ROUTE, anotherItem())
        runCurrent()
        assertFalse("select" in log, "already joined: the SDK says nothing about selecting a joined route")
        assertFalse(log.any { it.startsWith("end") }, "the session stays up for the next load")
        assertTrue("stop" in log)
        val order = log.filter {
            it == "stop" ||
                it == "reported-stopped" ||
                it.startsWith("revoke") ||
                it == "load" ||
                it.startsWith("provision")
        }
        assertEquals(listOf("stop", "reported-stopped", "revoke:$SESSION_TOKEN", "provision:secret-token", "load"), order)
        assertEquals("Another film", host.state.value.title)
        assertTrue(host.generation() > old)
        answering(host)
        link.sink!!.onStatus(status("playing", generation = old))
        runCurrent()
        assertEquals("awaiting-ready", host.state.value.cast!!.owner.phase, "the old viewing's status commits nothing")
        link.sink!!.onStatus(status("playing", generation = host.generation()))
        runCurrent()
        assertEquals("active", host.state.value.cast!!.owner.phase)
        assertFalse(host.state.value.chooserOpen)
    }

    @Test fun playOnTheSameReceiverWithTheSameItemJustShowsTheControls() = runTest {
        val host = host()
        casting(host)
        val generation = host.generation()
        val before = link.request
        log.clear()
        host.pickFrom(ROUTE, request())
        runCurrent()
        assertFalse(log.any { it == "stop" || it == "load" || it == "select" || it.startsWith("revoke") }, log.toString())
        assertSame(before, link.request)
        assertEquals(generation, host.generation())
        assertFalse(host.state.value.chooserOpen)
        assertEquals("active", host.state.value.cast!!.owner.phase)
    }

    @Test fun playOnAnotherReceiverWaitsForTheOldSessionThenJoinsTheNewOne() = runTest {
        link.routes.value = listOf(ROUTE, den)
        val host = host()
        casting(host)
        log.clear()
        host.pickFrom(den, anotherItem())
        runCurrent()
        assertEquals(listOf("stop", "end:true"), log.filter { it == "stop" || it.startsWith("end") })
        assertFalse("select" in log, "selecting during the old session's end would race its unselect")
        link.sink!!.onEnded()
        assertEquals(den.id, link.selected)
        assertNotEquals("link-lost", host.state.value.cast!!.recovery)
        assertNull(host.state.value.cast!!.owner.owner.takeIf { it.kind == "cast" }, "nothing owned until the new one plays")
        link.sink!!.onConnecting()
        link.sink!!.onConnected("Den")
        runCurrent()
        assertTrue("load" in log)
        assertEquals("Den", host.state.value.deviceName)
    }

    @Test fun movingToAnotherReceiverSelectsAnywayIfTheOldEndNeverArrives() = runTest {
        link.routes.value = listOf(ROUTE, den)
        val host = host()
        casting(host)
        log.clear()
        host.pickFrom(den, anotherItem())
        advanceTimeBy(CAST_SWITCH_MS + 1)
        runCurrent()
        assertEquals(den.id, link.selected)
        assertFalse(link.discovering, "the search ends once the route is selected")
        link.sink!!.onEnded()
        assertNull(host.state.value.cast!!.recovery, "that's the old device's session ending late")
        link.sink!!.onConnecting()
        link.sink!!.onConnected("Den")
        runCurrent()
        assertTrue("load" in log)
    }

    @Test fun playOnADetachedReceiverWithTheSameItemReconnects() = runTest {
        val host = host()
        casting(host)
        host.disconnect()
        runCurrent()
        val before = link.request
        log.clear()
        host.pickFrom(ROUTE, request())
        runCurrent()
        assertTrue("select" in log)
        assertFalse(log.any { it == "stop" || it == "load" || it.startsWith("revoke") }, log.toString())
        assertSame(before, link.request)
        assertEquals("disconnected", host.state.value.cast!!.owner.phase)
    }

    @Test fun playOnADetachedReceiverWithAnotherItemJoinsAndReplaces() = runTest {
        val host = host()
        casting(host)
        host.disconnect()
        runCurrent()
        log.clear()
        val old = host.generation()
        host.pickFrom(ROUTE, anotherItem())
        runCurrent()
        assertTrue("select" in log)
        assertFalse("load" in log, "not before it has joined")
        assertFalse("revoke:$SESSION_TOKEN" in log, "it may still be playing, and the join may fail")
        assertEquals(old, host.generation())
        link.sink!!.onConnecting()
        link.sink!!.onConnected("Living room")
        runCurrent()
        assertFalse("stop" in log, "not before the receiver has said what it's playing")
        link.sink!!.onStatus(status("playing", generation = old))
        runCurrent()
        assertEquals(
            listOf("stop", "reported-stopped", "revoke:$SESSION_TOKEN", "load"),
            log.filter {
                it == "stop" ||
                    it == "reported-stopped" ||
                    it.startsWith("revoke") ||
                    it == "load"
            }
        )
        assertEquals("Another film", host.state.value.title)
    }

    @Test fun aFailedRejoinToReplaceCostsNothing() = runTest {
        val host = host()
        casting(host)
        host.disconnect()
        runCurrent()
        val old = host.generation()
        log.clear()
        host.pickFrom(ROUTE, anotherItem())
        runCurrent()
        link.sink!!.onConnectFailed()
        runCurrent()
        val cast = host.state.value.cast!!
        assertEquals("disconnected", cast.owner.phase)
        assertEquals(old, host.generation())
        assertEquals("connect-failed", cast.notice)
        assertFalse("revoke:$SESSION_TOKEN" in log)
        assertNotNull(environment.viewing, "it's still on record so it can be ended")
        // A later reconnect is just that: the abandoned pick isn't carried out behind the viewer's back.
        host.reconnect()
        runCurrent()
        link.sink!!.onConnected("Living room")
        link.sink!!.onStatus(status("playing", generation = old))
        runCurrent()
        assertFalse("stop" in log)
        assertEquals(old, host.generation())
    }

    // CAST-23: a rejoin to replace waits for the receiver; the player it would stop may have gone by then.
    @Test fun aPlayerThatGoesDuringARejoinTakesItsPickWithIt() = runTest {
        val host = host()
        casting(host)
        host.disconnect()
        runCurrent()
        val old = host.generation()
        val player = FakeOutput(log)
        host.openChooser(CastPlayRequest(listOf(CastPlayItem("another", "Another film")), local = player))
        host.pick(ROUTE)
        runCurrent()
        log.clear()
        host.localClosed(player)
        link.sink!!.onConnected("Living room")
        link.sink!!.onStatus(status("playing", generation = old))
        runCurrent()
        assertFalse("stop" in log, "nothing is replaced for a player that's gone")
        assertEquals(old, host.generation())
    }

    // Finishing comes before disposal by a whole stop report, and a rejoin can answer inside it.
    @Test fun aPlayerStartingToLeaveTakesItsWaitingPickWithIt() = runTest {
        val host = host()
        casting(host)
        host.disconnect()
        runCurrent()
        val old = host.generation()
        val player = FakeOutput(log)
        host.openChooser(CastPlayRequest(listOf(CastPlayItem("another", "Another film")), local = player))
        host.pick(ROUTE)
        runCurrent()
        log.clear()
        host.localLeaving(player)
        link.sink!!.onConnected("Living room")
        link.sink!!.onStatus(status("playing", generation = old))
        runCurrent()
        assertFalse("stop" in log, "the finished episode isn't cast over the next one: $log")
        assertFalse("load" in log, "nor loaded: $log")
        assertEquals(old, host.generation())
    }

    @Test fun aPickWaitingOnARejoinHoldsItsPlayersNextStep() = runTest {
        val host = host()
        casting(host)
        host.disconnect()
        runCurrent()
        val player = FakeOutput(log)
        assertFalse(host.holdsNextStep(player))
        host.openChooser(CastPlayRequest(listOf(CastPlayItem("another", "Another film")), local = player))
        assertTrue(host.holdsNextStep(player), "choosing")
        assertFalse(host.holdsNextStep(FakeOutput(log)), "another player's next step is its own")
        host.pick(ROUTE)
        runCurrent()
        assertFalse(host.state.value.chooserOpen)
        assertTrue(host.holdsNextStep(player), "the chooser has closed, and the viewer's answer is still on its way")
        assertFalse(host.holdsNextStep(FakeOutput(log)))
        host.localLeaving(player)
        assertFalse(host.holdsNextStep(player), "nothing can stay held by a player that's gone")
    }

    // The link can take up to the load timeout to come up, and the player keeps playing all that time.
    @Test fun aPickInFlightHoldsItsPlayersNextStepUntilItResolves() = runTest {
        val host = host()
        val player = FakeOutput(log)
        host.openChooser(request(local = player))
        host.pick(ROUTE)
        runCurrent()
        assertTrue(host.holdsNextStep(player), "still connecting")
        assertFalse(host.holdsNextStep(FakeOutput(log)), "another player's next step is its own")
        link.sink!!.onConnecting()
        link.sink!!.onConnected("Living room")
        runCurrent()
        assertTrue(host.holdsNextStep(player), "pausing")
        player.position.complete(5_000)
        runCurrent()
        assertTrue(host.holdsNextStep(player), "loading")
        link.sink!!.onStatus(status("playing", generation = host.generation()))
        runCurrent()
        assertEquals(1, player.released)
        assertFalse(host.holdsNextStep(player), "it's on the receiver")
    }

    @Test fun aPickThatFailsStopsHoldingItsPlayersNextStep() = runTest {
        val host = host()
        val player = FakeOutput(log)
        host.openChooser(request(local = player))
        host.pick(ROUTE)
        runCurrent()
        host.cancel()
        runCurrent()
        assertFalse(host.holdsNextStep(player))
    }

    @Test fun aPlayerMovingOnDropsThePickInFlight() = runTest {
        val host = host()
        val player = FakeOutput(log)
        host.openChooser(request(local = player))
        host.pick(ROUTE)
        runCurrent()
        link.sink!!.onConnecting()
        host.localAdvancing(player)
        runCurrent()
        assertNull(host.state.value.cast, "no \"Starting on\" or failure over the next episode")
        link.sink!!.onConnected("Living room")
        runCurrent()
        assertFalse("pause-local" in log, "the finished episode's last moment isn't read: $log")
        assertFalse("load" in log, log.toString())
        assertEquals(0, player.released)
        assertFalse(host.holdsNextStep(player))
    }

    @Test fun anotherPlayerMovingOnLeavesThePickInFlight() = runTest {
        val host = host()
        val player = FakeOutput(log)
        host.openChooser(request(local = player))
        host.pick(ROUTE)
        runCurrent()
        host.localAdvancing(FakeOutput(log))
        assertNotNull(host.state.value.cast!!.owner.candidate)
    }

    // Only a pick still starting ends here: one that has already ended has its own way out, and this mustn't take that away.
    @Test fun aPickThatHasEndedIsLeftAloneByThePlayerMovingOn() = runTest {
        val host = host()
        val player = FakeOutput(log)
        host.openChooser(request(local = player))
        host.pick(ROUTE)
        runCurrent()
        host.cancel()
        runCurrent()
        val ended = host.state.value.cast
        assertNotNull(ended, "cancelling leaves the ended viewing for the player to recover from")
        host.localAdvancing(player)
        runCurrent()
        assertEquals(ended, host.state.value.cast)
    }

    // A player that handed off has its release to run; it mustn't undo what it handed to.
    @Test fun aPickThatLandedIsNotUndoneByItsPlayerMovingOn() = runTest {
        val host = host()
        handoff(host, output)
        output.position.complete(5_000)
        runCurrent()
        link.sink!!.onStatus(status("playing", generation = host.generation()))
        runCurrent()
        assertEquals(1, output.released, "it landed")
        val generation = host.generation()
        log.clear()
        host.localAdvancing(output)
        runCurrent()
        assertEquals(generation, host.generation())
        assertEquals("cast", host.state.value.cast!!.owner.owner.kind)
        assertEquals("active", host.state.value.cast!!.owner.phase)
        assertFalse(log.any { it.startsWith("end:") }, log.toString())
    }

    // Selecting a device can join a receiver another phone is using, and stopping that app ends their viewing.
    @Test fun aDroppedPickLeavesAReceiverItOnlyJoined() = runTest {
        val host = host()
        link.launched = false
        handoff(host, output)
        log.clear()
        host.localAdvancing(output)
        runCurrent()
        assertTrue("end:false" in log, log.toString())
        assertFalse("end:true" in log, log.toString())
    }

    @Test fun aDroppedPickClosesTheReceiverItStarted() = runTest {
        val host = host()
        link.launched = true
        handoff(host, output)
        log.clear()
        host.localAdvancing(output)
        runCurrent()
        assertTrue("end:true" in log, "nothing else is on it, and it would sit there idle: $log")
    }

    @Test fun aDroppedPickStopsAReceiverItHadAlreadyLoaded() = runTest {
        val host = host()
        link.launched = false
        link.loadResult = null
        handoff(host, output)
        output.position.complete(5_000)
        runCurrent()
        assertTrue("load" in log, log.toString())
        log.clear()
        host.localAdvancing(output)
        runCurrent()
        assertTrue("end:true" in log, "it was taken over by then: $log")
    }

    @Test fun aPickThatFailsAfterReplacingOurViewingClosesTheReceiver() = runTest {
        val host = host()
        casting(host)
        link.launched = false
        host.disconnect()
        runCurrent()
        val old = host.generation()
        host.pickFrom(ROUTE, anotherItem())
        runCurrent()
        link.sink!!.onConnecting()
        link.sink!!.onConnected("Living room")
        runCurrent()
        log.clear()
        link.sink!!.onStatus(status("playing", generation = old))
        host.cancel()
        runCurrent()
        assertTrue("stop" in log, "our old viewing was stopped: $log")
        assertFalse("load" in log, "the new one never started: $log")
        assertTrue("end:true" in log, "nothing of ours is left on it, and it would sit there idle: $log")
    }

    @Test fun aReplaceThatFailedDoesNotMakeTheNextPicksReceiverOurs() = runTest {
        val host = host()
        casting(host)
        link.launched = false
        host.pickFrom(ROUTE, anotherItem())
        host.cancel()
        runCurrent()
        assertTrue("end:true" in log, log.toString())
        log.clear()
        host.pickFrom(ROUTE, anotherItem())
        link.sink!!.onConnecting()
        runCurrent()
        host.cancel()
        runCurrent()
        assertTrue("end:false" in log, "nothing was sent or replaced this time: $log")
        assertFalse("end:true" in log, log.toString())
    }

    @Test fun aPickThatFailsOnAnotherDeviceLeavesThatReceiverAlone() = runTest {
        link.routes.value = listOf(ROUTE, den)
        val host = host()
        casting(host)
        host.pickFrom(den, anotherItem())
        runCurrent()
        link.sink!!.onEnded()
        link.launched = false
        link.sink!!.onConnecting()
        runCurrent()
        log.clear()
        host.cancel()
        runCurrent()
        assertTrue("end:false" in log, "it replaced nothing on this one, which may be someone else's: $log")
        assertFalse("end:true" in log, log.toString())
    }

    @Test fun aFailedPickLeavesAReceiverItOnlyJoined() = runTest {
        val host = host()
        link.launched = false
        handoff(host, output)
        log.clear()
        host.cancel()
        runCurrent()
        assertTrue("end:false" in log, log.toString())
    }

    @Test fun aDroppedPickSaysWhereItWasGoingUntilToldOnce() = runTest {
        val host = host()
        handoff(host, output)
        host.localAdvancing(output)
        runCurrent()
        assertEquals("Living room", host.state.value.droppedFrom)
        host.droppedHandled()
        assertNull(host.state.value.droppedFrom)
    }

    @Test fun aCancelledPickHasNothingToSayAboutBeingDropped() = runTest {
        val host = host()
        handoff(host, output)
        host.cancel()
        runCurrent()
        assertNull(host.state.value.droppedFrom)
    }

    @Test fun whatIsStoredIsWhatTheSwitchIsGivenWhateverTheServices() = runTest {
        environment.enabled = false
        environment.servicesState = "update-required"
        val host = host()
        assertEquals(false, host.castEnabled.value)
        host.setEnabled(true)
        runCurrent()
        assertEquals(true, host.castEnabled.value)
        assertEquals(true, environment.enabled)
        assertEquals("services-update-required", host.state.value.capability.state, "still needs the update")
        host.setEnabled(false)
        assertEquals(false, host.castEnabled.value)
    }

    @Test fun turningCastOffStopsAReconnectStillSearching() = runTest {
        val host = host()
        casting(host)
        host.disconnect()
        runCurrent()
        link.routes.value = emptyList()
        host.reconnect()
        runCurrent()
        log.clear()
        host.setEnabled(false)
        link.routes.value = listOf(ROUTE)
        advanceTimeBy(CAST_SEARCH_MS + 1)
        runCurrent()
        assertFalse("select" in log, "off keeps this app away from Cast devices: $log")
        assertNull(host.state.value.cast!!.notice?.takeIf { it == "connect-failed" }, "the viewer didn't try and fail")
        assertFalse(link.discovering, log.toString())
    }

    @Test fun turningCastOffDropsAPickWaitingOnARejoin() = runTest {
        val host = host()
        val player = FakeOutput(log)
        waitingOnARejoin(host, player)
        val old = host.generation()
        host.closeChooser()
        host.setEnabled(false)
        runCurrent()
        assertFalse(host.holdsNextStep(player), log.toString())
        log.clear()
        link.sink!!.onConnecting()
        link.sink!!.onConnected("Living room")
        runCurrent()
        link.sink!!.onStatus(status("playing", generation = old))
        runCurrent()
        assertFalse("load" in log, log.toString())
        assertTrue("end:false" in log, "a connect arriving late is let go: $log")
    }

    @Test fun turningCastOffLetsGoOfAReconnectStillConnecting() = runTest {
        val host = host()
        casting(host)
        host.disconnect()
        runCurrent()
        host.reconnect()
        runCurrent()
        link.sink!!.onConnecting()
        runCurrent()
        host.setEnabled(false)
        runCurrent()
        log.clear()
        link.sink!!.onConnected("Living room")
        runCurrent()
        assertTrue("end:false" in log, "off holds even after it found the device: $log")
        assertFalse("status" in log, log.toString())
    }

    @Test fun reconnectDoesNothingWhileGoogleCastIsOff() = runTest {
        val host = host()
        casting(host)
        host.setEnabled(false)
        runCurrent()
        assertEquals("disconnected", host.state.value.cast!!.owner.phase)
        log.clear()
        host.reconnect()
        runCurrent()
        assertFalse("discover" in log || "select" in log, log.toString())
    }

    // Each host's exit is the route's one back-stack pop, so a late release from the old episode would close the new one.
    @Test fun aReceiverStartingAfterThePlayerWentDoesNotReleaseIt() = runTest {
        val host = host()
        val player = FakeOutput(log)
        handoff(host, player)
        host.localClosed(player)
        player.position.complete(5_000)
        runCurrent()
        link.sink!!.onStatus(status("playing", generation = host.generation()))
        runCurrent()
        assertEquals(0, player.released, "whatever is on screen now isn't this player")
    }

    private fun TestScope.waitingOnARejoin(host: CastSenderHost, player: CastLocalOutput): CastPlayRequest {
        casting(host)
        host.disconnect()
        runCurrent()
        host.openChooser(CastPlayRequest(listOf(CastPlayItem("another", "Another film")), local = player))
        host.pick(ROUTE)
        runCurrent()
        assertTrue(host.holdsNextStep(player))
        log.clear()
        val again = CastPlayRequest(listOf(CastPlayItem("another", "Another film")), local = player)
        host.openChooser(again)
        return again
    }

    @Test fun thisDeviceCancelsAPickWaitingOnARejoin() = runTest {
        val host = host()
        val player = FakeOutput(log)
        val again = waitingOnARejoin(host, player)
        val old = host.generation()
        host.chooseThisDevice(again)
        host.closeChooser()
        assertFalse(host.holdsNextStep(player), "nothing holds the countdown out of sight")
        link.sink!!.onConnected("Living room")
        runCurrent()
        link.sink!!.onStatus(status("playing", generation = old))
        runCurrent()
        assertFalse("load" in log, "the viewer's later choice stands: $log")
        assertEquals(old, host.generation())
    }

    // Otherwise the old viewing comes back on the bar while the viewer plays here.
    // The late connect after an end is this fake's ordering. The real SDK is expected to say it ended first, which clears the drop.
    @Test fun thisDeviceDropsTheRejoinOnceItHasSelected() = runTest {
        val host = host()
        val again = waitingOnARejoin(host, FakeOutput(log))
        val notice = host.state.value.cast!!.notice
        host.chooseThisDevice(again)
        runCurrent()
        assertTrue("end:false" in log, "what's playing there is left alone: $log")
        assertFalse("end:true" in log, log.toString())
        log.clear()
        link.sink!!.onConnecting()
        runCurrent()
        assertEquals("lost", host.state.value.cast!!.link, "the bar doesn't say it's connecting again")
        link.sink!!.onConnected("Living room")
        runCurrent()
        assertFalse("status" in log, log.toString())
        assertTrue("end:false" in log, "a connect arriving late goes the same way: $log")
        assertEquals("disconnected", host.state.value.cast!!.owner.phase)
        assertEquals(notice, host.state.value.cast!!.notice)
    }

    @Test fun thisDeviceDropsARejoinStillSearching() = runTest {
        val host = host()
        casting(host)
        host.disconnect()
        runCurrent()
        link.routes.value = emptyList()
        val player = FakeOutput(log)
        host.openChooser(CastPlayRequest(listOf(CastPlayItem("another", "Another film")), local = player))
        link.routes.value = listOf(ROUTE)
        host.pick(ROUTE)
        link.routes.value = emptyList()
        runCurrent()
        val again = CastPlayRequest(listOf(CastPlayItem("another", "Another film")), local = player)
        host.openChooser(again)
        host.chooseThisDevice(again)
        host.closeChooser()
        runCurrent()
        log.clear()
        link.routes.value = listOf(ROUTE)
        runCurrent()
        assertFalse("select" in log, log.toString())
    }

    @Test fun aConnectFailureAfterDroppingTheRejoinSaysNothing() = runTest {
        val host = host()
        val again = waitingOnARejoin(host, FakeOutput(log))
        val notice = host.state.value.cast!!.notice
        host.chooseThisDevice(again)
        link.sink!!.onConnectFailed()
        runCurrent()
        assertEquals(notice, host.state.value.cast!!.notice)
    }

    @Test fun reconnectingLaterWorksAfterDroppingTheRejoin() = runTest {
        val host = host()
        val again = waitingOnARejoin(host, FakeOutput(log))
        host.chooseThisDevice(again)
        host.closeChooser()
        runCurrent()
        log.clear()
        host.reconnect()
        runCurrent()
        link.sink!!.onConnected("Living room")
        runCurrent()
        assertTrue("status" in log, log.toString())
    }

    @Test fun theMarkAndTheLineAgreeWhileChecking() = runTest {
        val host = host()
        casting(host)
        link.sink!!.onSuspended()
        runCurrent()
        link.sink!!.onConnected("Living room")
        runCurrent()
        val ui = host.state.value
        assertEquals("Living room: checking…", castStatusLine(ui))
        assertFalse(castIsCasting(ui), "it isn't known yet")
        link.sink!!.onStatus(status("playing", generation = host.generation()))
        runCurrent()
        assertTrue(castIsCasting(host.state.value))
    }

    // The link takes seconds to come up, and the viewer can pause, or play again, while it does.
    @Test fun theReceiverStartsAsThePlayerWasWhenItStopped() = runTest {
        val host = host()
        handoff(host, output, startMs = 1_000, paused = false)
        output.paused = true
        output.position.complete(62_000)
        runCurrent()
        assertEquals(62_000, link.request!!.startMs)
        assertEquals(false, link.request!!.autoplay, "paused by then")
    }

    @Test fun theReceiverPlaysIfThePlayerWasPlayingWhenItStopped() = runTest {
        val host = host()
        handoff(host, output, paused = true)
        output.position.complete(62_000)
        runCurrent()
        assertEquals(true, link.request!!.autoplay, "playing again by then")
    }

    // The dialog holds the request it composed with, for a frame after the player has gone.
    @Test fun aTapOnAChooserWhosePlayerHasGoneDoesNothing() = runTest {
        val host = host()
        val player = FakeOutput(log)
        var runs = 0
        var attached = 0
        val shown = CastPlayRequest(listOf(CastPlayItem(ITEM, "A film")), local = player, onJellyfinPick = { runs++ })
        host.openChooser(shown)
        host.localLeaving(player)
        assertFalse(host.pickJellyfin(shown) { attached++ })
        assertEquals(0, runs)
        assertEquals(0, attached, "no TV is attached for a pick that didn't happen")
        host.openChooser(shown)
        assertTrue(host.pickJellyfin(shown) { attached++ })
        assertEquals(1, runs)
        assertEquals(1, attached)
        assertTrue(host.pickJellyfin(null) { attached++ }, "a chooser without a request, opened from the Remote screen, still attaches")
        assertEquals(2, attached)
    }

    @Test fun aPlayerGoingClosesOnlyItsOwnChooser() = runTest {
        val host = host()
        val player = FakeOutput(log)
        host.openChooser(request(local = player))
        host.localClosed(FakeOutput(log))
        host.localLeaving(FakeOutput(log))
        assertTrue(host.state.value.chooserOpen, "another player's")
        // A player that goes without finishing, such as the screen being torn down, still closes its own.
        host.localClosed(player)
        assertFalse(host.state.value.chooserOpen)
        assertEquals(null, host.chooserRequest)
    }

    @Test fun aRejoinThatFindsTheViewingOverStartsNothingBehindTheNotice() = runTest {
        val host = host()
        casting(host)
        host.disconnect()
        runCurrent()
        log.clear()
        host.pickFrom(ROUTE, anotherItem())
        runCurrent()
        link.sink!!.onConnected("Living room")
        link.sink!!.onStatus(status("idle", generation = host.generation(), reason = "finished"))
        runCurrent()
        assertFalse("load" in log)
        link.sink!!.onStatus(status("idle", generation = host.generation(), reason = "finished"))
        runCurrent()
        assertFalse("load" in log)
    }

    @Test fun playElsewhereWhileDetachedIsRefusedWithAReason() = runTest {
        link.routes.value = listOf(ROUTE, den)
        val host = host()
        casting(host)
        host.disconnect()
        runCurrent()
        val generation = host.generation()
        log.clear()
        host.pickFrom(den, anotherItem())
        runCurrent()
        assertEquals("detached-elsewhere", host.state.value.pickRefusal)
        assertTrue(host.state.value.chooserOpen)
        assertEquals(generation, host.generation())
        assertFalse(log.any { it == "select" || it == "stop" || it.startsWith("revoke") }, log.toString())
        host.closeChooser()
        assertNull(host.state.value.pickRefusal)
    }

    @Test fun playDuringAHandoffIsRefusedAndKeepsWhatIsOnItsWay() = runTest {
        val host = host()
        host.openChooser(request(output))
        runCurrent()
        host.pick(ROUTE)
        val generation = host.generation()
        host.openChooser(anotherItem())
        host.pick(ROUTE)
        assertEquals("handoff-busy", host.state.value.pickRefusal)
        assertEquals(generation, host.generation())
        link.sink!!.onConnecting()
        link.sink!!.onConnected("Living room")
        output.position.complete(9_000)
        runCurrent()
        assertEquals(9_000, link.request!!.startMs, "the request on its way is the one the viewer first picked")
    }

    @Test fun aColdStartThatForegroundsBeforeTheAccountArrivesStillReattaches() = runTest {
        afterProcessDeath()
        val host = CastSenderHost(backgroundScope, environment, gateway) { currentTime }
        host.setForeground(true)
        assertEquals(0, environment.linkBuilds, "no account yet")
        host.bind(ACCOUNT)
        runCurrent()
        assertEquals(1, environment.linkBuilds)
        link.sink!!.onConnected("Living room")
        link.sink!!.onStatus(
            status("playing", positionMs = 30_000).copy(customData = receiverData(), contentUrl = "$MEDIA_URL?static=true")
        )
        runCurrent()
        assertEquals("active", host.state.value.cast!!.owner.phase)
    }

    @Test fun anAccountArrivingInTheBackgroundReattachesNothing() = runTest {
        afterProcessDeath()
        val host = host()
        runCurrent()
        assertEquals(0, environment.linkBuilds)
        host.setForeground(true)
        runCurrent()
        assertEquals(1, environment.linkBuilds)
    }

    @Test fun aLateEndOfTheOldViewingLeavesTheNewSessionAlone() = runTest {
        val host = host()
        casting(host)
        gateway.reportGate = CompletableDeferred()
        host.stop()
        link.sink!!.onStatus(status("idle", generation = host.generation(), reason = "cancelled"))
        runCurrent()
        host.dismiss()
        log.clear()
        handoff(host)
        assertFalse(log.any { it.startsWith("provision") }, "the old viewing's last report still needs its session")
        gateway.reportGate!!.complete(Unit)
        runCurrent()
        val order = log.filter { it.startsWith("revoke") || it.startsWith("provision") }
        assertEquals(listOf("revoke:$SESSION_TOKEN", "provision:secret-token"), order)
        assertEquals(listOf("active"), environment.sessions.state.records.map { it.phase })
    }

    @Test fun aCancelDuringProvisioningLoadsNothingAndKeepsNoSession() = runTest {
        val gate = CompletableDeferred<Unit>()
        gateway.provisionGate = gate
        val host = host()
        handoff(host)
        assertTrue(log.any { it.startsWith("provision") })
        host.cancel()
        runCurrent()
        gate.complete(Unit)
        runCurrent()
        assertFalse("load" in log, log.toString())
        assertTrue("revoke:$SESSION_TOKEN" in log, log.toString())
        assertEquals(emptyList(), environment.sessions.state.records.filter { it.phase == "active" })
        assertEquals(emptyMap(), environment.sessions.secrets)
    }

    /** Never a second session alongside the first: the next try waits until the abandoned one is issued and ended, then goes on. */
    @Test fun aRetryWaitsForAnOldProvisionThatHangs() = runTest {
        val gate = CompletableDeferred<Unit>()
        gateway.provisionGate = gate
        val host = host()
        handoff(host)
        host.cancel()
        runCurrent()
        host.dismiss()
        runCurrent()
        gateway.provisionGate = null
        handoff(host)
        runCurrent()
        assertEquals(null, host.state.value.cast!!.recovery)
        assertEquals(1, log.count { it.startsWith("provision") })
        assertFalse("load" in log)
        gate.complete(Unit)
        runCurrent()
        assertEquals(2, log.count { it.startsWith("provision") })
        assertTrue("load" in log, log.toString())
        assertEquals(listOf(host.generation()), environment.sessions.state.records.map { it.generation })
        assertEquals(1, environment.sessions.secrets.size, "the abandoned sign-in was ended")
    }

    @Test fun aRetiringRejoinThatNeverConnectsDoesNotTakeTheNextCast() = runTest {
        val host = host()
        casting(host)
        host.disconnect()
        runCurrent()
        host.bind(null)
        runCurrent()
        assertTrue("select" in log)
        link.sink!!.onConnectFailed()
        log.clear()
        advanceTimeBy(CAST_RETIRE_MS + 1)
        runCurrent()
        assertFalse(log.any { it.startsWith("end") }, "there's nothing to leave, and the attempt is over")
        host.bind(ACCOUNT)
        log.clear()
        handoff(host)
        runCurrent()
        assertTrue("load" in log, "this link belongs to the new cast")
        assertFalse("stop" in log)
    }

    @Test fun aRetiringRejoinEndsItselfIfTheReceiverNeverAnswers() = runTest {
        val host = host()
        casting(host)
        host.disconnect()
        runCurrent()
        log.clear()
        host.bind(null)
        runCurrent()
        link.sink!!.onConnected(null)
        advanceTimeBy(CAST_RETIRE_MS + 1)
        runCurrent()
        assertEquals(listOf("end:false"), log.filter { it.startsWith("end") })
        host.bind(ACCOUNT)
        log.clear()
        handoff(host)
        runCurrent()
        assertTrue("load" in log)
    }

    @Test fun aRetiringRejoinThatEndsIsNotHeldOverEither() = runTest {
        val host = host()
        casting(host)
        host.disconnect()
        runCurrent()
        host.bind(null)
        runCurrent()
        link.sink!!.onEnded()
        log.clear()
        advanceTimeBy(CAST_RETIRE_MS + 1)
        runCurrent()
        assertFalse(log.any { it.startsWith("end") }, "it has already gone")
        host.bind(ACCOUNT)
        log.clear()
        handoff(host)
        runCurrent()
        assertTrue("load" in log)
    }

    @Test fun oneEmptyStatusAsksAgainAndASecondEndsIt() = runTest {
        val host = host()
        casting(host)
        log.clear()
        gateway.reports.clear()
        val empty = CastStatus()
        link.sink!!.onStatus(empty)
        runCurrent()
        assertEquals("active", host.state.value.cast!!.owner.phase)
        assertTrue("status" in log, "it asks again")
        assertFalse("stop" in log || "end:true" in log, log.toString())
        assertEquals(emptyList(), gateway.reports.filter { it.startsWith("stopped") })
        link.sink!!.onStatus(empty)
        runCurrent()
        assertEquals("receiver-stopped", host.state.value.cast!!.notice)
        assertTrue(gateway.reports.any { it.startsWith("stopped") })
    }

    @Test fun oneEmptyStatusThenMediaCarriesOn() = runTest {
        val host = host()
        casting(host)
        link.sink!!.onStatus(CastStatus())
        link.sink!!.onStatus(status("playing", positionMs = 7_000, generation = host.generation()))
        runCurrent()
        link.sink!!.onStatus(CastStatus())
        runCurrent()
        assertEquals("active", host.state.value.cast!!.owner.phase, "the count starts again")
    }

    @Test fun aReattachAsksAgainBeforeSayingAnEmptyReceiverHasEnded() = runTest {
        afterProcessDeath()
        val host = host()
        host.setForeground(true)
        runCurrent()
        link.sink!!.onConnected("Living room")
        log.clear()
        link.sink!!.onStatus(CastStatus())
        runCurrent()
        assertTrue("status" in log)
        assertFalse("revoke:$SESSION_TOKEN" in log)
        assertNull(host.state.value.cast)
        link.sink!!.onStatus(CastStatus())
        runCurrent()
        assertTrue("revoke:$SESSION_TOKEN" in log)
    }

    @Test fun aReattachThatNeverHearsAgainOffersTheViewingAndStopsNothing() = runTest {
        afterProcessDeath()
        val host = host()
        host.setForeground(true)
        runCurrent()
        link.sink!!.onConnected("Living room")
        link.sink!!.onStatus(CastStatus())
        advanceTimeBy(CAST_SEARCH_MS + 1)
        runCurrent()
        assertEquals("disconnected", host.state.value.cast!!.owner.phase)
        assertFalse("revoke:$SESSION_TOKEN" in log)
        assertFalse("stop" in log)
    }

    @Test fun aRetiringRejoinAsksAgainBeforeLettingGoOfAnEmptyReceiver() = runTest {
        val host = host()
        casting(host)
        host.disconnect()
        runCurrent()
        val nonce = link.request!!.items.single().customData.getValue("nonce")
        val generation = host.generation().toString()
        val url = link.request!!.items.single().url
        host.bind(null)
        runCurrent()
        link.sink!!.onConnected(null)
        log.clear()
        link.sink!!.onStatus(CastStatus())
        assertFalse(log.any { it.startsWith("end") }, "the SDK may not have synced yet")
        link.sink!!.onStatus(
            status("playing").copy(customData = mapOf("nonce" to nonce, "generation" to generation, "entry" to ENTRY), contentUrl = url)
        )
        assertTrue("stop" in log, "it was ours and still playing")
    }

    @Test fun aRouteThatIsGoneFailsAtOnceAndNotAfterThirtySeconds() = runTest {
        link.selectable = false
        val host = host()
        host.openChooser(request())
        runCurrent()
        val started = currentTime
        host.pick(ROUTE)
        runCurrent()
        assertEquals(started, currentTime)
        assertEquals("route-gone", host.state.value.cast!!.recovery)
    }

    @Test fun theRouteIsSelectedBeforeTheSearchThatFoundItStops() = runTest {
        val host = host()
        host.openChooser(request())
        runCurrent()
        log.clear()
        host.pick(ROUTE)
        assertEquals(listOf("select", "stop-discover"), log.filter { it == "select" || it == "stop-discover" })
    }

    @Test fun signingOutWithCastTurnedOffRevokesWithoutJoiningAnything() = runTest {
        val host = host()
        casting(host)
        host.disconnect()
        runCurrent()
        environment.enabled = false
        log.clear()
        host.bind(null)
        runCurrent()
        assertTrue("revoke:$SESSION_TOKEN" in log)
        assertFalse("select" in log || "discover" in log, log.toString())
        assertNull(environment.viewing)
    }

    @Test fun signingOutWithCastOffAfterAProcessDeathJoinsNothingEither() = runTest {
        afterProcessDeath()
        environment.enabled = false
        val host = host()
        runCurrent()
        log.clear()
        host.bind(null)
        runCurrent()
        assertTrue("revoke:$SESSION_TOKEN" in log)
        assertFalse("select" in log || "discover" in log, log.toString())
        assertEquals(0, environment.linkBuilds)
    }

    @Test fun anOrphanedSessionIsRevokedOnTheNextStart() = runTest {
        environment.sessions = CastStoredSessions(
            TemporaryState(listOf(storedSession.copy(device = "cast-orphan"))),
            mapOf("ref" to ACCOUNT.copy(accessToken = SESSION_TOKEN, deviceId = "cast-orphan"))
        )
        host()
        runCurrent()
        assertTrue("revoke:$SESSION_TOKEN" in log)
        assertEquals(emptyList(), environment.sessions.state.records)
        assertEquals(emptyMap(), environment.sessions.secrets)
    }

    @Test fun theSessionOfALiveViewingIsNoOrphan() = runTest {
        afterProcessDeath()
        val host = host()
        host.setForeground(true)
        runCurrent()
        assertFalse("revoke:$SESSION_TOKEN" in log)
        assertEquals(1, environment.sessions.state.records.size)
    }

    @Test fun nothingLoadsUntilItsRecordIsOnDisk() = runTest {
        val gate = CompletableDeferred<Unit>()
        environment.saveGate = gate
        val host = host()
        handoff(host)
        assertFalse(log.any { it.startsWith("provision") || it == "load" }, log.toString())
        gate.complete(Unit)
        runCurrent()
        val order = log.filter { it == "persist-sessions" || it.startsWith("provision") || it == "persist-viewing" || it == "load" }
        assertEquals("persist-sessions", order.first())
        assertTrue(order.indexOf("persist-viewing") in 0 until order.indexOf("load"), order.toString())
        assertTrue(order.indexOf("persist-sessions") < order.indexOfFirst { it.startsWith("provision") })
    }

    @Test fun aFailedStartStopsItsEncodingBeforeTheSessionGoes() = runTest {
        link.loadResult = null
        val host = host()
        handoff(host)
        log.clear()
        advanceTimeBy(CAST_LOAD_TIMEOUT_MS + 1)
        runCurrent()
        val order = log.filter { it == "encoding" || it.startsWith("revoke") }
        assertEquals(listOf("encoding", "revoke:$SESSION_TOKEN"), order)
    }

    @Test fun aStartThatFailedBeforeAnythingWasSentAsksNothingToStop() = runTest {
        gateway.issue = CastSessionIssue.Failed
        val host = host()
        handoff(host)
        runCurrent()
        assertFalse("encoding" in log)
    }

    @Test fun aConnectThatNeverSucceededIsNotALostConnection() = runTest {
        val host = host()
        host.openChooser(request(output))
        runCurrent()
        host.pick(ROUTE)
        link.sink!!.onConnecting()
        link.sink!!.onConnectFailed()
        runCurrent()
        val cast = host.state.value.cast!!
        assertEquals("connect-failed", cast.recovery)
        assertEquals("failed", cast.owner.phase)
        assertFalse(log.any { it.startsWith("provision") }, log.toString())
        assertEquals("Couldn't connect to Den. Make sure it's on and on this Wi-Fi.", castRecoveryMessage("connect-failed", "Den"))
        assertEquals("Lost the connection to Den.", castRecoveryMessage("link-lost", "Den"))
    }

    @Test fun aReconnectThatCantConnectSaysSoAndKeepsTheViewing() = runTest {
        val host = host()
        casting(host)
        host.disconnect()
        runCurrent()
        host.reconnect()
        runCurrent()
        link.sink!!.onConnectFailed()
        val cast = host.state.value.cast!!
        assertEquals("disconnected", cast.owner.phase)
        assertEquals("connect-failed", cast.notice)
    }

    @Test fun aReconnectToARouteThatIsGoneSaysSoAtOnce() = runTest {
        val host = host()
        casting(host)
        host.disconnect()
        runCurrent()
        link.routes.value = emptyList()
        host.reconnect()
        advanceTimeBy(CAST_SEARCH_MS + 1)
        runCurrent()
        assertEquals("connect-failed", host.state.value.cast!!.notice)
    }

    @Test fun theEndOfAnOlderSessionIsNotTheEndOfTheNewest() {
        val first = Any()
        val second = Any()
        val newest = NewestSession<Any>()
        assertFalse(newest.isSuperseded(first), "nothing has been said yet")
        newest.note(first)
        assertFalse(newest.isSuperseded(first))
        newest.note(second)
        assertTrue(newest.isSuperseded(first))
        assertFalse(newest.isSuperseded(second))
    }

    @Test fun onlyTheSameEmptyStatusAgainIsARepeat() {
        assertTrue(repeatsAnEmptyStatus(CastStatus(), CastStatus()))
        assertFalse(repeatsAnEmptyStatus(CastStatus(), null))
        assertFalse(repeatsAnEmptyStatus(CastStatus(idleReason = "finished"), CastStatus()))
        assertFalse(repeatsAnEmptyStatus(CastStatus(mediaSession = 7), CastStatus(mediaSession = 7)))
    }

    @Test fun everyStateHasPlainWordsAndNoCodes() {
        listOf(
            "os-too-old",
            "browser-unsupported",
            "services-missing",
            "services-update-required",
            "viewer-disabled",
            "permission-denied"
        ).forEach {
            assertNotNull(castCapabilityMessage(it), it)
        }
        listOf("loopback", "link-local", "sender-vpn").forEach { assertTrue(castReachMessage(it).contains("TV")) }
        listOf("detached-elsewhere", "link-not-ready", "handoff-busy", "invalid-target").forEach {
            assertFalse(it in castPickRefusalMessage(it, "Den"))
        }
        assertEquals("Finished playing on Den.", castNoticeMessage("receiver-finished", "Den"))
    }
}

@org.junit.runner.RunWith(org.robolectric.RobolectricTestRunner::class)
@org.robolectric.annotation.Config(sdk = [30], application = android.app.Application::class)
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
@OptIn(ExperimentalCoroutinesApi::class)
class CastSystemSessionTest {
    @Test fun musicUiProjectsReceiverOccurrenceAndItsControlsNeverStartALocalDecoder() = runTest {
        val context = org.robolectric.RuntimeEnvironment.getApplication()
        java.io.File(context.filesDir, "music").deleteRecursively()
        val persistence = object : app.pictureshow.core.TextPersistence {
            var value: String? = null
            override suspend fun read() = value
            override suspend fun write(value: String) {
                this.value = value
            }
        }
        val accounts = app.pictureshow.core.AccountStore(persistence)
        accounts.remember(ACCOUNT)
        val musicGateway = object : MusicGateway {
            override suspend fun negotiate(account: Account, media: String, ceiling: Int, converting: Boolean): ClientResult<PlayOutcome> =
                error("local negotiation")
            override suspend fun start(account: Account, info: app.pictureshow.core.playback.PlaybackProgressInfo) = error("local start")
            override suspend fun progress(account: Account, info: app.pictureshow.core.playback.PlaybackProgressInfo) = Unit
            override suspend fun stopped(account: Account, info: app.pictureshow.core.playback.PlaybackStopInfo) = Unit
            override suspend fun check(account: Account, media: List<String>) = ClientResult.Success(media)
            override suspend fun items(account: Account, media: List<String>) =
                ClientResult.Success(emptyList<app.pictureshow.core.MediaItem>())
        }
        val music = MusicHost(
            context, backgroundScope, accounts,
            MusicStore(context, kotlinx.coroutines.test.StandardTestDispatcher(testScheduler)), musicGateway,
            preferences = { app.pictureshow.core.playback.PlaybackPreferences() }, remoteAttached = { null }, remoteTarget = { null },
            newPlayer = { error("local decoder") }, startService = {}, metered = { false }
        )
        val log = mutableListOf<String>()
        val environment = FakeEnvironment(log)
        val sender = CastSenderHost(backgroundScope, environment, FakeGateway(log)) { currentTime }
        sender.bind(ACCOUNT)
        music.bindCast(sender)
        runCurrent()
        sender.openChooser(
            CastPlayRequest(
                listOf(
                    CastPlayItem(ITEM, "Song", music = true, entry = "a"),
                    CastPlayItem(ITEM, "Song", music = true, entry = "b")
                ),
                startIndex = 1,
                repeat = "all"
            )
        )
        runCurrent()
        sender.pick(ROUTE)
        environment.built.sink!!.onConnected("Room")
        runCurrent()
        val loaded = environment.built.request!!.items[1]
        sender.onStatus(
            CastStatus(
                mediaSession = 7,
                playerState = "playing",
                positionMs = 9_000,
                customData = loaded.customData,
                contentUrl = loaded.url,
                queue = listOf("b", "a"),
                repeat = "all",
                commands = listOf("play", "pause", "seek", "stop")
            )
        )
        runCurrent()
        assertEquals("Room", music.castDestination())
        assertEquals("b", music.state.value.queue!!.current)
        assertEquals("Song", music.state.value.current!!.track.title)
        assertEquals(9_000, music.positionMs())
        log.clear()
        music.pause()
        music.seekTo(12_000)
        music.next()
        music.remove("a")
        music.setRepeat("one")
        runCurrent()
        assertTrue("pause" in log)
        assertTrue("seek:12000" in log)
        assertTrue("jump:a" in log)
        assertTrue("remove:[a]" in log)
        assertTrue("repeat:one" in log)
        music.openCastChooser()
        assertEquals(0, sender.chooserRequest!!.startIndex)
        assertEquals(listOf("b", "a"), sender.chooserRequest!!.items.map { it.entry })
    }

    @Test fun systemPauseSeekVolumeAndStopTakeTheSameHostPath() = runTest {
        val log = mutableListOf<String>()
        val environment = FakeEnvironment(log)
        val host = CastSenderHost(backgroundScope, environment, FakeGateway(log)) { currentTime }
        host.bind(ACCOUNT)
        host.openChooser(
            CastPlayRequest(
                listOf(
                    CastPlayItem(ITEM, "Song", imageUrl = "https://example.test/art.jpg", music = true, artist = "Artist", album = "Album")
                )
            )
        )
        runCurrent()
        host.pick(ROUTE)
        environment.built.sink!!.onConnected("Room")
        runCurrent()
        val loaded = environment.built.request!!.items.single()
        val observed = CastStatus(
            mediaSession = 7,
            playerState = "playing",
            positionMs = 5_000,
            durationMs = 60_000,
            contentUrl = loaded.url,
            customData = loaded.customData,
            commands = listOf("play", "pause", "seek", "stop", "volume"),
            volume = 0.5
        )
        host.onStatus(observed)
        runCurrent()
        val player = CastSessionPlayer(host)
        assertEquals(androidx.media3.common.DeviceInfo.PLAYBACK_TYPE_REMOTE, player.deviceInfo.playbackType)
        assertEquals("Song", player.mediaMetadata.title)
        assertEquals("Artist", player.mediaMetadata.artist)
        assertNotNull(player.mediaMetadata.artworkUri)
        player.pause()
        assertTrue("pause" in log)
        assertTrue(host.state.value.cast!!.owner.intent.paused)
        host.onStatus(observed.copy(playerState = "paused"))
        player.refresh()
        player.seekTo(10_000)
        assertTrue("seek:10000" in log)
        player.setDeviceVolume(70, 0)
        player.setDeviceMuted(true, 0)
        assertTrue("volume:0.7" in log)
        assertTrue("mute:true" in log)
        player.stop()
        assertTrue("stop" in log)
        assertEquals("returning", host.state.value.cast!!.owner.phase)
        player.release()
    }
}
