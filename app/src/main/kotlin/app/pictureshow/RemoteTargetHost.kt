/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.setValue
import app.pictureshow.core.Account
import app.pictureshow.core.MediaItem
import app.pictureshow.core.control.QueueState
import app.pictureshow.core.control.RemoteEffect
import app.pictureshow.core.control.RemoteInbound
import app.pictureshow.core.control.RemoteQueueEvent
import app.pictureshow.core.control.RemoteQueueState
import app.pictureshow.core.control.RemoteReceiveEvent
import app.pictureshow.core.control.RemoteReceiveState
import app.pictureshow.core.control.RemoteViewing
import app.pictureshow.core.control.parseRemoteMessage
import app.pictureshow.core.control.reduceRemoteQueue
import app.pictureshow.core.control.reduceRemoteReceive
import app.pictureshow.core.control.remoteAdvertisedCommands
import app.pictureshow.core.control.remoteRelayEnforcesRights
import app.pictureshow.core.control.remoteSocketUrl
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener

internal interface RemoteSocket {
    fun send(text: String): Boolean
    fun close()
}

internal interface RemoteSocketEvents {
    fun opened()
    fun message(text: String)
    fun closed()
}

internal fun interface RemoteSocketFactory {
    suspend fun open(url: String, authorization: String, events: RemoteSocketEvents): RemoteSocket
}

/** The token goes in the header: 12.4 refuses it in the query (measured), and URLs end up in logs. */
internal class OkHttpRemoteSocketFactory(
    client: OkHttpClient = OkHttpClient(),
    private val serverHeaders: ServerHeadersLookup = EmptyServerHeadersLookup
) : RemoteSocketFactory {
    // AUTH-21: the custom headers sit on the upgrade request itself (below), and OkHttp copies a request's headers
    // onto any redirect it follows, dropping only Authorization. An upgrade never needs a redirect, so a 3xx (an
    // expired Access token sent to the team's login host, say) fails the socket instead of carrying the secrets on.
    private val client: OkHttpClient = client.newBuilder().followRedirects(false).followSslRedirects(false).build()

    override suspend fun open(url: String, authorization: String, events: RemoteSocketEvents): RemoteSocket {
        val httpUrl = url.replaceFirst("ws", "http", ignoreCase = true)
        val requestBuilder = Request.Builder().url(httpUrl).header("Authorization", authorization)
        // OkHttp skips networkInterceptors on WebSocket upgrades, so origin-scoped custom headers attach here.
        if (app.pictureshow.core.secureServerHeaderOrigin(httpUrl) != null) {
            val headers = withContext(Dispatchers.IO) { serverHeaders.headersFor(httpUrl) }
            headers.forEach(requestBuilder::safeHeader)
        }
        val request = requestBuilder.build()
        val socket = client.newWebSocket(
            request,
            object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) = events.opened()
                override fun onMessage(webSocket: WebSocket, text: String) = events.message(text)
                override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                    webSocket.close(1000, null)
                    events.closed()
                }
                override fun onClosed(webSocket: WebSocket, code: Int, reason: String) = events.closed()
                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) = events.closed()
            }
        )
        return object : RemoteSocket {
            override fun send(text: String) = socket.send(text)
            override fun close() {
                socket.cancel()
            }
        }
    }
}

/**
 * What was queued from a phone comes next, so the end of a title waits for it instead of exiting. A queued title that
 * cannot be opened holds nothing: the title ends as it would have.
 */
internal fun remoteQueueHoldsEnd(upcoming: String?, resolved: MediaItem?, resolving: Boolean): Boolean =
    upcoming != null && (resolved != null || resolving)

/** A mounted player; absent when nothing plays, so stray commands have no local output to act on. */
internal interface RemotePlayerBridge {
    fun pause()
    fun unpause()
    fun report()
    fun seekTo(positionMs: Long)
    fun stop()

    /** Null asks for the player's own next episode, the same one its Next control would open. */
    fun next(item: String?)
    fun audio(index: Int)
    fun subtitle(index: Int)

    /** True when this player keeps its own queue and has taken the items; a video leaves them to the target's queue. */
    fun enqueue(items: List<String>, next: Boolean): Boolean = false

    /** True when this player steps back through its own queue; a video goes back through the target's queue. */
    fun previous(): Boolean = false
}

/** The target's queue lives in memory for this signed-in process; a restart forgets it with the viewing. */
internal class RemoteQueue(private val server: String, private val viewer: String) {
    private var q = RemoteQueueState(QueueState(server, viewer))

    private fun apply(event: RemoteQueueEvent) {
        q = reduceRemoteQueue(q, event)
    }

    val current: String? get() = q.current

    val upcoming: String? get() = q.upNext.firstOrNull()

    fun open(items: List<String>) = apply(RemoteQueueEvent("open", items))

    fun add(watching: String, items: List<String>, next: Boolean) =
        apply(RemoteQueueEvent(if (next) "add-next" else "add-last", items, watching))

    fun previous(): String? {
        apply(RemoteQueueEvent("previous"))
        return current
    }

    fun observed(item: String?) {
        if (item != null) apply(RemoteQueueEvent("observed", item = item))
    }

    fun clear() = apply(RemoteQueueEvent("clear"))
}

/**
 * The one lifecycle-aware receiver: a socket while this activity is started and signed in, one reducer in front of
 * every command, and nothing kept across a restart. All calls and socket events run on [scope]'s single thread.
 */
internal class RemoteTargetHost(
    private val scope: CoroutineScope,
    private val sockets: RemoteSocketFactory,
    private val register: suspend (Account, List<String>) -> Int,
    private val authorization: suspend (Account) -> String,
    private val nowMs: () -> Long,
    private val trace: (String) -> Unit = {},
    /** Whether the viewer is past its profile lock (AUTH-18); a locked viewer is no target and takes no commands. */
    private val admitted: (Account) -> Boolean = { true }
) {
    var syncMessages: (String) -> Unit = {}
    var syncQueueRequest: (RemoteEffect) -> Boolean = { false }
    var syncConnection: (Boolean) -> Unit = {}
    var socketConnected = false
        private set

    /** Server session registration, independently of the transport opening. */
    var syncSocketReady = false
        private set
    private var syncSocket = false
    fun requireSyncSocket(value: Boolean) {
        syncSocket = value
        reconcile()
    }
    fun renewSyncSocket() {
        stop()
        reconcile()
    }
    private val commands = remoteAdvertisedCommands(fixedVolume = true)
    private var account: Account? = null
    private var policy = "same-viewer"
    private var foreground = false
    private var state: RemoteReceiveState? = null
    private var generation = 0L
    private var queue: RemoteQueue? = null

    /** The queue's current title while the player is still on its way to it; what it reports until then is the old one. */
    private var arriving: String? = null
    private var loop: Job? = null
    private var registration: Job? = null
    private var withdrawal: Job? = null
    private var withdrawnFor: String? = null
    private var socket: RemoteSocket? = null
    private var playerToken: Any? = null
    private var player: RemotePlayerBridge? = null
    private var viewing: RemoteViewing? = null
    private var textSink: ((String) -> Unit)? = null
    private val mutableOpens = MutableSharedFlow<RemoteEffect>(extraBufferCapacity = 8)
    private val mutableNavigation = MutableSharedFlow<String>(extraBufferCapacity = 16)

    /** Bumps whenever the queue changes, so a mounted player can look its next title up again. */
    var queueRevision by mutableLongStateOf(0L)
        private set

    private val mutableUserData = MutableSharedFlow<app.pictureshow.core.UserDataChange>(extraBufferCapacity = 16)

    /** PLAY-62: the server's UserDataChanged messages, for the open pages to apply. */
    val userDataChanges = mutableUserData.asSharedFlow()
    val opens = mutableOpens.asSharedFlow()
    val navigation = mutableNavigation.asSharedFlow()
    val upcoming: String? get() = queue?.upcoming

    fun bind(next: Account?, nextPolicy: String) {
        val usable = next?.takeUnless { it.expired }
        val changed = usable?.key != account?.key || usable?.accessToken != account?.accessToken
        account = usable
        val policyChanged = nextPolicy != policy
        if (policyChanged) {
            policy = nextPolicy
            state = state?.let { reduceRemoteReceive(it, RemoteReceiveEvent("policy", policy = policy, advertised = advertised())) }
        }
        if (changed) {
            restart()
            return
        }
        reconcile()
        if (policyChanged) readvertise()
    }

    /**
     * The policy changed while a socket stays open (Watch together keeps it): tell the server now, since capabilities
     * are otherwise posted only when a socket opens. Off posts none, which withdraws the listing.
     */
    private fun readvertise() {
        val target = account ?: return
        if (!socketConnected || !admitted(target)) return
        val prior = registration
        registration = scope.launch {
            prior?.join()
            val status = register(target, advertised())
            if (status !in 200..299) trace("remote capabilities status=$status")
        }
    }

    fun setForeground(value: Boolean) {
        foreground = value
        reconcile()
    }

    /** The profile lock opened or closed: be a target again, or stop being one. */
    fun lockChanged() = reconcile()

    private fun advertised() = if (policy == "off") emptyList() else commands

    private fun restart() {
        stop()
        // Monotonic across accounts, so a title still resolving for the previous viewer can never look current.
        generation = (state?.generation ?: generation) + 1
        state = null
        queue = null
        arriving = null
        queueRevision++
        reconcile()
    }

    private fun stop() {
        loop?.cancel()
        loop = null
        socket?.close()
        socket = null
        socketConnected = false
        syncSocketReady = false
        syncConnection(false)
        state = state?.let { reduceRemoteReceive(it, RemoteReceiveEvent("disconnect")) }
    }

    private fun reconcile() {
        val current = account
        val open = current != null && admitted(current)
        val wanted = foreground && open && (policy != "off" || syncSocket)
        if (!wanted) {
            if (loop != null) stop()
            // Off, or behind its PIN: tell the server too, so no other client lists this device for that viewer.
            if (foreground && current != null && (policy == "off" || !open) && withdrawnFor != current.key) withdraw(current)
            return
        }
        withdrawnFor = null
        if (loop == null) {
            val pending = withdrawal
            loop = scope.launch {
                pending?.join()
                connect(requireNotNull(current))
            }
        }
    }

    /**
     * Closing the socket stops commands and, once the server sees the close, ends the listing (measured on 10.10, 10.11
     * and 12.4). A proxy or a dead network can hide that close, so say so directly: a server that hears this drops the
     * target at once, even with the socket still open (also measured). Waits for a registration already on the wire, so
     * the withdrawal is the last word the server hears.
     */
    private fun withdraw(target: Account) {
        withdrawnFor = target.key
        val prior = registration
        withdrawal = scope.launch {
            prior?.join()
            val status = register(target, emptyList())
            if (status !in 200..299) {
                trace("remote capabilities status=$status")
                // Offline: the next bind or return to the foreground tries again.
                if (withdrawnFor == target.key) withdrawnFor = null
            }
        }
    }

    private suspend fun connect(target: Account) {
        val url = remoteSocketUrl(target.server.url) ?: return
        var failures = 0
        while (scope.isActive) {
            val done = CompletableDeferred<Unit>()
            var live = true
            val before = state
            state = if (before == null) {
                RemoteReceiveState(
                    target.server.id,
                    target.user.id,
                    generation = generation,
                    policy = policy,
                    advertised = advertised(),
                    relayEnforcesRights = remoteRelayEnforcesRights(target.server.version),
                    viewing = viewing
                )
            } else {
                reduceRemoteReceive(before, RemoteReceiveEvent("reconnect"))
            }
            var heartbeat: Job? = null
            var ticker: Job? = null
            lateinit var opened: RemoteSocket
            fun beat(seconds: Int) {
                heartbeat?.cancel()
                heartbeat = scope.launch {
                    while (isActive) {
                        delay(seconds * 400L)
                        opened.send("""{"MessageType":"KeepAlive"}""")
                    }
                }
            }
            val header = authorization(target)
            // Immutable per socket; a queued callback cannot take a later membership's handler.
            val groupReceiver = syncMessages
            val events = object : RemoteSocketEvents {
                override fun opened() {
                    scope.launch {
                        if (!live) return@launch
                        failures = 0
                        socketConnected = true
                        trace("remote socket-open")
                        beat(DEFAULT_KEEPALIVE_SECONDS)
                        ticker = scope.launch {
                            while (isActive) {
                                delay(1_000)
                                reduce(RemoteReceiveEvent("tick", nowMs = nowMs()))
                            }
                        }
                        // Capabilities follow every socket: a new connection has none until told.
                        registration = scope.launch {
                            val status = register(target, advertised())
                            if (status !in 200..299) trace("remote capabilities status=$status")
                        }
                    }
                }
                override fun message(text: String) {
                    scope.launch {
                        if (!live) return@launch
                        groupReceiver(text)
                        app.pictureshow.core.parseUserDataChanged(text)?.let { mutableUserData.tryEmit(it) }
                        val inbound = parseRemoteMessage(text)
                        inbound.keepAliveSeconds?.let { seconds ->
                            beat(seconds)
                            // Jellyfin sends this only after attaching the socket to its session controller.
                            if (!syncSocketReady) {
                                syncSocketReady = true
                                trace("remote socket-session-ready")
                                syncConnection(true)
                            }
                        }
                        receive(inbound)
                    }
                }
                override fun closed() {
                    scope.launch {
                        if (!live) return@launch
                        live = false
                        socketConnected = false
                        syncSocketReady = false
                        syncConnection(false)
                        done.complete(Unit)
                    }
                }
            }
            try {
                opened = sockets.open(url, header, events)
            } catch (_: HeaderRequestBlocked) {
                delay(backoffMs(failures++))
                continue
            }
            socket = opened
            try {
                done.await()
            } finally {
                live = false
                heartbeat?.cancel()
                ticker?.cancel()
            }
            state = state?.let { reduceRemoteReceive(it, RemoteReceiveEvent("disconnect")) }
            trace("remote socket-closed")
            delay(backoffMs(failures++))
        }
    }

    private fun receive(inbound: RemoteInbound) {
        // A command already on the wire when the lock came up is dropped, not saved for later.
        val current = account ?: return
        if (!admitted(current)) {
            trace("remote refused reason=profile-locked")
            return
        }
        reduce(RemoteReceiveEvent("message", inbound, nowMs()))
    }

    private fun reduce(event: RemoteReceiveEvent) {
        val before = state ?: return
        val after = reduceRemoteReceive(before, event)
        state = after
        after.rejection?.let { trace("remote refused reason=$it") }
        after.effects.forEach(::apply)
    }

    private fun apply(effect: RemoteEffect) {
        if (syncQueueRequest(effect)) return
        val bridge = player
        when (effect.op) {
            "open" -> {
                val index = effect.index ?: 0
                queueFor().open(effect.items.drop(index))
                arriving = queue?.current
                queueRevision++
                mutableOpens.tryEmit(effect)
            }

            "queue-next", "queue-add" -> {
                if (bridge?.enqueue(effect.items, effect.op == "queue-next") == true) return
                // The reducer also accepts these during preparation; the title on its way is the current entry then,
                // even while the title being replaced is still reporting.
                val watching = arriving ?: viewing?.item ?: queue?.current ?: return
                queueFor().add(watching, effect.items, effect.op == "queue-next")
                queueRevision++
            }

            "pause" -> bridge?.pause()

            "unpause" -> bridge?.unpause()

            "report" -> bridge?.report()

            "seek" -> bridge?.seekTo(requireNotNull(effect.ticks) / 10_000)

            "stop" -> bridge?.stop()

            "next" -> bridge?.next(queue?.upcoming)

            "previous" -> if (bridge != null && !bridge.previous()) previous(bridge)

            "audio" -> bridge?.audio(requireNotNull(effect.index))

            "subtitle" -> bridge?.subtitle(requireNotNull(effect.index))

            "nav" -> mutableNavigation.tryEmit(requireNotNull(effect.name))

            "text" -> textSink?.invoke(requireNotNull(effect.text))
        }
    }

    /** The usual convention: past three seconds Previous restarts this title; earlier it goes back one. */
    private fun previous(bridge: RemotePlayerBridge) {
        val here = viewing
        val prior = if ((here?.ticks ?: 0) > RESTART_TICKS) null else queue?.previous()
        if (prior == null || prior == here?.item) {
            bridge.seekTo(0)
        } else {
            arriving = prior
            bridge.next(prior)
        }
        queueRevision++
    }

    private fun queueFor(): RemoteQueue {
        val target = requireNotNull(state)
        return queue ?: RemoteQueue(target.server, target.viewer).also { queue = it }
    }

    /** False means the viewer or connection changed while the title resolved: do not open it. */
    fun resolved(generation: Long, ok: Boolean): Boolean {
        val current = state ?: return false
        val after = reduceRemoteReceive(current, RemoteReceiveEvent("resolved", generation = generation, ok = ok))
        state = after
        if (after.rejection == "stale-generation") {
            trace("remote refused reason=stale-generation")
            return false
        }
        if (!ok) {
            arriving = null
            queue?.clear()
            queueRevision++
        }
        return ok
    }

    fun setPlayer(token: Any, bridge: RemotePlayerBridge) {
        playerToken = token
        player = bridge
    }

    fun clearPlayer(token: Any) {
        if (playerToken !== token) return
        playerToken = null
        player = null
        observe(null)
    }

    /**
     * What [from]'s player shows now. Only the mounted player speaks for the target: a title being replaced keeps
     * reporting until it is disposed, and its last word arriving after the new title's first would read as the queue
     * moving on to the old title and then away from it, which ends the queue (rc33, Play while another title plays).
     */
    fun report(from: Any, next: RemoteViewing?) {
        if (from !== playerToken) return
        observe(next)
    }

    private fun observe(next: RemoteViewing?) {
        if (next == viewing) return
        val itemChanged = next?.item != viewing?.item
        viewing = next
        if (itemChanged && next != null) {
            arriving = null
            queue?.observed(next.item)
            queueRevision++
        }
        reduce(RemoteReceiveEvent("viewing", nowMs = nowMs(), viewing = next))
    }

    fun setSearchField(sink: ((String) -> Unit)?) {
        textSink = sink
        val current = state ?: return
        state = reduceRemoteReceive(current, RemoteReceiveEvent("field", field = if (sink != null) "search" else "none"))
    }

    internal companion object {
        const val DEFAULT_KEEPALIVE_SECONDS = 50
        private const val RESTART_TICKS = 30_000_000L

        fun backoffMs(failures: Int): Long = (1_000L shl failures.coerceIn(0, 5)).coerceAtMost(30_000)
    }
}
