/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.desktop

import app.pictureshow.core.cast.CastLink
import app.pictureshow.core.cast.CastLinkListener
import app.pictureshow.core.cast.CastLoadItem
import app.pictureshow.core.cast.CastLoadRequest
import app.pictureshow.core.cast.CastReceiverConfig
import app.pictureshow.core.cast.CastRoute
import app.pictureshow.core.cast.CastStatus
import app.pictureshow.core.cast.repeatsAnEmptyStatus
import java.io.IOException
import java.util.UUID
import java.util.concurrent.Executor
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.ScheduledThreadPoolExecutor
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

/**
 * Google Cast from a computer, for which Google has no library: the same steps Android's makes, in the messages Google documents
 * (developers.google.com/cast/docs/media/messages). Everything here happens on one thread of its own; [main] gets the answers.
 */
internal class DesktopCastLink(
    private val finder: CastFinder,
    private val trust: CastTrust,
    private val main: Executor,
    private val retryMs: List<Long> = listOf(500, 1_000, 2_000, 4_000, 8_000, 15_000, 30_000, 30_000, 60_000, 60_000, 60_000)
) : CastLink {
    private val work = ScheduledThreadPoolExecutor(1) { Thread(it, "cast").apply { isDaemon = true } }.apply { removeOnCancelPolicy = true }
    private val mutableRoutes = MutableStateFlow<List<CastRoute>>(emptyList())
    override val routes: StateFlow<List<CastRoute>> = mutableRoutes.asStateFlow()
    @Volatile private var known = emptyMap<String, CastDevice>()
    @Volatile private var listener: CastLinkListener? = null
    @Volatile private var joined: String? = null
    @Volatile private var launched = false
    @Volatile private var picture: Picture? = null
    private var session: Session? = null
    private var last: CastStatus? = null
    private var asked = 0
    private val waiting = mutableMapOf<Int, Waiting>()
    private val us = "sender-" + UUID.randomUUID()

    private class Waiting(val limit: ScheduledFuture<*>, val answer: (JsonObject?) -> Unit)

    /** What the device plays, and when it said so. */
    private class Picture(val status: JsonObject, val at: Long)

    /** One choice of a device, over all its connections. */
    private inner class Session(val device: CastDevice) {
        var line: CastConnection? = null
        var app: String? = null
        var transport: String? = null
        var up = false
        var tries = 0
        var volume: Double? = null
        var fixed = false
        var muted = false
    }

    init {
        CoroutineScope(Dispatchers.Default).launch {
            finder.devices.collect { found ->
                known = known + found.associateBy { it.id }
                mutableRoutes.value = found.map { CastRoute(it.id, it.name, it.model) }
            }
        }
        work.scheduleWithFixedDelay({ if (session?.up == true) positionMs()?.let { at -> tell { onProgress(at) } } }, 1, 1, TimeUnit.SECONDS)
    }

    private fun tell(what: CastLinkListener.() -> Unit) { listener?.let { heard -> main.execute { heard.what() } } }

    override fun setListener(listener: CastLinkListener?) {
        this.listener = listener
        work.execute { session?.takeIf { it.up }?.let { up -> tell { onConnected(up.device.name) } } }
    }

    override fun startDiscovery() = finder.start()
    override fun stopDiscovery() = finder.stop()
    override fun joinedRoute() = joined
    override fun launchedReceiver() = launched

    override fun select(routeId: String): Boolean {
        val device = known[routeId] ?: return false
        joined = routeId
        work.execute {
            // An older session ends without a word: its end would say nothing about the new one.
            session?.let(::leave)
            connect(Session(device).also { session = it })
        }
        return true
    }

    // Joining

    private fun connect(joining: Session) {
        val line = CastConnection(known[joining.device.id] ?: joining.device, trust)
        joining.line = line
        if (joining.app == null) tell { onConnecting() }
        thread(isDaemon = true, name = "cast-line") {
            val end = try {
                line.open()
                work.execute { if (joining.line === line) arrive(joining) }
                line.listen { message -> work.execute { if (joining.line === line) hear(joining, message) } }
            } catch (e: Exception) { e }
            line.close()
            work.execute { if (joining.line === line) lost(joining, end as Exception) }
        }
    }

    private fun arrive(joining: Session) {
        send(joining, CAST_DEVICE, CONNECTION, CONNECT, from = CAST_US)
        ask(joining, CAST_DEVICE, RECEIVER, "GET_STATUS") { answer ->
            val running = answer?.let(::application)
            val before = joining.app
            when {
                // The line went first and has said so already.
                joining.line == null -> Unit
                // Not shown: internal connection error.
                answer == null -> lost(joining, IOException("No answer"))
                before != null && running?.text("sessionId") != before -> over(joining)
                running != null -> attach(joining, running, started = false)
                else -> ask(joining, CAST_DEVICE, RECEIVER, "LAUNCH", { put("appId", receiverApp) }, LAUNCH_MS) { begun ->
                    val app = begun?.let(::application)
                    // Not shown: internal connection error.
                    if (joining.line == null) Unit else if (app == null) lost(joining, IOException("It didn't start the receiver")) else attach(joining, app, started = true)
                }
            }
        }
    }

    /** Our receiver in a device's status, if it runs. */
    private fun application(status: JsonObject): JsonObject? =
        status.part("status")?.list("applications")?.map { it.jsonObject }?.firstOrNull { it.text("appId") == receiverApp && it.text("transportId") != null }

    private fun attach(joining: Session, app: JsonObject, started: Boolean) {
        // Coming back is told only once it has worked: the tries before it are still the same interruption.
        if (joining.app == null) launched = started else tell { onConnecting() }
        joining.app = app.text("sessionId")
        joining.transport = app.text("transportId")
        joining.up = true
        joining.tries = 0
        send(joining, joining.transport!!, CONNECTION, CONNECT)
        tell { onConnected(joining.device.name) }
        ask(joining, joining.transport!!, MEDIA, "GET_STATUS") { if (it != null) publish() }
    }

    // Leaving

    private fun lost(from: Session, why: Exception) {
        if (session !== from) return
        val started = from.app != null
        val line = from.line
        from.line = null
        from.up = false
        line?.close()
        waiting.values.toList().also { waiting.clear() }.forEach { it.limit.cancel(false); it.answer(null) }
        if (session !== from) return
        // Not shown: stderr log. The reason only: an address or a name has no place in the log.
        System.err.println("Cast connection ended: ${if (why is CastNotGenuine) why.message else why.javaClass.simpleName}")
        if (!started) {
            clear()
            tell { onConnectFailed() }
            return
        }
        val wait = retryMs.getOrNull(from.tries)
        if (why is CastNotGenuine || wait == null) return over(from)
        if (from.tries++ == 0) tell { onSuspended() }
        work.schedule({ if (session === from && from.line == null) connect(from) }, wait, TimeUnit.MILLISECONDS)
    }

    private fun over(from: Session) {
        if (session !== from) return
        leave(from)
        clear()
        tell { onEnded() }
    }

    private fun leave(from: Session) {
        val line = from.line ?: return
        runCatching {
            from.transport?.takeIf { from.up }?.let { line.send(CastMessage(us, it, CONNECTION, CLOSE)) }
            line.send(CastMessage(CAST_US, CAST_DEVICE, CONNECTION, CLOSE))
        }
        from.line = null
        from.up = false
        line.close()
        waiting.values.toList().also { waiting.clear() }.forEach { it.limit.cancel(false); it.answer(null) }
        picture = null
        last = null
    }

    private fun clear() { session = null; joined = null; launched = false; picture = null; last = null }

    override fun endSession(stopReceiver: Boolean) = work.execute {
        val ending = session ?: return@execute
        if (stopReceiver && ending.up) send(ending, CAST_DEVICE, RECEIVER, """{"type":"STOP","requestId":${++asked},"sessionId":${JsonPrimitive(ending.app)}}""", from = CAST_US)
        over(ending)
    }

    // Messages

    private fun send(to: Session, destination: String, namespace: String, text: String, from: String = us): Boolean = try {
        to.line?.send(CastMessage(from, destination, namespace, text)) != null
    } catch (_: CastTooLarge) {
        // Not shown: stderr log.
        System.err.println("Cast message larger than a device takes")
        false
    } catch (_: IOException) {
        // The listening side notices the closed line and tries again.
        to.up = false
        to.line?.close()
        false
    }

    private fun ask(
        to: Session, destination: String, namespace: String, type: String, more: JsonObjectBuilder.() -> Unit = {}, limitMs: Long = ANSWER_MS,
        answer: (JsonObject?) -> Unit
    ) {
        val id = ++asked
        val text = buildJsonObject { put("type", type); put("requestId", id); more() }.toString()
        waiting[id] = Waiting(work.schedule({ waiting.remove(id)?.answer?.invoke(null) }, limitMs, TimeUnit.MILLISECONDS), answer)
        if (!send(to, destination, namespace, text, if (destination == CAST_DEVICE) CAST_US else us)) waiting.remove(id)?.let { it.limit.cancel(false); it.answer(null) }
    }

    private fun hear(from: Session, message: CastMessage) {
        val text = message.text ?: return
        val body = runCatching { Json.parseToJsonElement(text) as? JsonObject }.getOrNull() ?: return
        val type = body.text("type")
        when (message.namespace) {
            CONNECTION -> if (type == "CLOSE" && from.up && message.source == from.transport) return over(from)
            RECEIVER -> if (type == "RECEIVER_STATUS") {
                body.part("status")?.part("volume")?.let { volume ->
                    volume.number("level")?.let { from.volume = it }
                    volume.flag("muted")?.let { from.muted = it }
                    from.fixed = volume.text("controlType") == "fixed"
                }
                if (from.up && application(body)?.text("sessionId") != from.app) return over(from)
            }
            MEDIA -> if (type == "MEDIA_STATUS" && message.source == from.transport) take(body)
            else -> return
        }
        // "Allow this phone?" on a TV: the answer to the start is still to come.
        if (type == "LAUNCH_STATUS") return
        val asked = body["requestId"].primitive()?.intOrNull?.let(waiting::remove)
        if (asked != null) {
            asked.limit.cancel(false)
            asked.answer(body.takeIf { type == "RECEIVER_STATUS" || type == "MEDIA_STATUS" })
        } else if (from.up) publish()
    }

    /** A device repeats only what changed, so the rest stays from before while it is the same viewing. */
    private fun take(body: JsonObject) {
        val said = body.list("status")?.firstOrNull() as? JsonObject
        if (said == null) { picture = null; return }
        val before = picture?.status?.takeIf { it["mediaSessionId"] == said["mediaSessionId"] }
        val merged = LinkedHashMap(before.orEmpty()).apply {
            if (said["idleReason"] == null) remove("idleReason")
            // Another film of the queue: what was said about the one before doesn't describe it.
            if (said["currentItemId"] != null && said["currentItemId"] != before?.get("currentItemId")) { remove("media"); remove("activeTrackIds") }
            putAll(said)
        }
        if (merged["media"] == null) merged.items().firstOrNull { it["itemId"] == merged["currentItemId"] }?.get("media")?.let { merged["media"] = it }
        picture = Picture(JsonObject(merged), System.nanoTime())
    }

    // What it plays

    private fun publish(answer: Boolean = false) {
        val now = session?.takeIf { it.up } ?: return
        val status = picture?.let { status(it, now) } ?: CastStatus()
        if (!answer && repeatsAnEmptyStatus(status, last)) return
        last = status
        tell { onStatus(status) }
    }

    override fun positionMs(): Long? = picture?.let(::place)

    private fun place(at: Picture): Long {
        val said = (at.status.number("currentTime") ?: 0.0) * 1_000
        val since = if (at.status.text("playerState") == "PLAYING") (System.nanoTime() - at.at) / 1e6 * (at.status.number("playbackRate") ?: 1.0) else 0.0
        val end = at.status.part("media")?.takeIf { it.text("streamType") != "LIVE" }?.number("duration")?.takeIf { it > 0 }?.times(1_000)
        return (said + since).let { if (end != null) it.coerceAtMost(end) else it }.toLong().coerceAtLeast(0)
    }

    private fun status(at: Picture, on: Session): CastStatus {
        val status = at.status
        val media = status.part("media")
        val live = media?.text("streamType") == "LIVE"
        val range = status.part("liveSeekableRange")
        val can = status["supportedMediaCommands"].primitive()?.longOrNull ?: 0
        return CastStatus(
            mediaSession = if (media == null) -1 else status["mediaSessionId"].primitive()?.longOrNull?.coerceAtLeast(0) ?: 0,
            playerState = when (val state = status.text("playerState")) {
                "PLAYING", "PAUSED", "BUFFERING", "LOADING", "IDLE" -> state.lowercase()
                else -> "buffering"
            },
            idleReason = status.text("idleReason")?.lowercase()?.takeIf { it in setOf("finished", "cancelled", "interrupted", "error") },
            positionMs = place(at),
            durationMs = media?.number("duration")?.takeIf { it > 0 && !live }?.let { (it * 1_000).toLong() },
            live = live,
            seekableStartMs = range?.number("start")?.let { (it * 1_000).toLong() },
            seekableEndMs = range?.number("end")?.let { (it * 1_000).toLong() },
            contentUrl = media?.text("contentId"),
            title = media?.part("metadata")?.text("title"),
            customData = strings(media?.part("customData") ?: status.part("customData")),
            activeTracks = status.list("activeTrackIds").orEmpty().mapNotNull { it.primitive()?.intOrNull },
            queue = status.items().mapNotNull(::entry),
            volume = on.volume,
            muted = on.muted,
            repeat = when (status.text("repeatMode")) {
                "REPEAT_ALL", "REPEAT_ALL_AND_SHUFFLE" -> "all"
                "REPEAT_SINGLE" -> "one"
                else -> "off"
            },
            commands = buildList {
                if (can and 1 != 0L) { add("pause"); add("play") }
                if (can and 2 != 0L) add("seek")
                add("stop")
                if (can and 4 != 0L && !on.fixed) add("volume")
                if (can and 4_096 != 0L) add("tracks")
            }
        )
    }

    private fun entry(item: JsonObject) = strings(item.part("customData"))["entry"] ?: strings(item.part("media")?.part("customData"))["entry"]

    // What it is told

    private fun media(type: String, onResult: (Boolean) -> Unit, limitMs: Long = ANSWER_MS, more: JsonObjectBuilder.() -> Unit = {}) = work.execute {
        val now = session?.takeIf { it.up }
        val viewing = picture?.status?.get("mediaSessionId")
        if (now == null || viewing == null) return@execute main.execute { onResult(false) }
        ask(now, now.transport!!, MEDIA, type, { put("mediaSessionId", viewing); more() }, limitMs) { finish(it != null, onResult) }
    }

    /** The new state first, then "done", as a viewer sees it. */
    private fun finish(done: Boolean, onResult: (Boolean) -> Unit) {
        if (done) publish()
        main.execute { onResult(done) }
    }

    /** "No" is the device's own: a line that broke says so itself, and must not read as a film the device can't play. */
    override fun load(request: CastLoadRequest, onResult: (Boolean) -> Unit) = work.execute {
        val now = session ?: return@execute finish(false, onResult)
        // The line is on its way back: the load is asked for again then.
        if (!now.up) return@execute
        // The device gets the sign-in with each address.
        if (!mayHave(request.items)) return@execute finish(false, onResult)
        ask(now, now.transport!!, MEDIA, "LOAD", { put("sessionId", now.app); castLoad(request) }, LOAD_MS) { if (it != null || now.up) finish(it != null, onResult) }
    }

    override fun play(onResult: (Boolean) -> Unit) = media("PLAY", onResult)
    override fun pause(onResult: (Boolean) -> Unit) = media("PAUSE", onResult)
    override fun seek(positionMs: Long, onResult: (Boolean) -> Unit) = media("SEEK", onResult) { put("currentTime", positionMs / 1_000.0) }
    override fun stop(onResult: (Boolean) -> Unit) = media("STOP", onResult)
    override fun setActiveTracks(ids: List<Long>, onResult: (Boolean) -> Unit) =
        media("EDIT_TRACKS_INFO", onResult) { putJsonArray("activeTrackIds") { ids.forEach { add(it) } } }

    override fun setRepeat(mode: String, onResult: (Boolean) -> Unit) = media("QUEUE_UPDATE", onResult) { put("repeatMode", castRepeat(mode)) }

    override fun queueJump(entry: String, onResult: (Boolean) -> Unit) = inQueue(listOf(entry), onResult) { ids -> media("QUEUE_UPDATE", onResult) { put("currentItemId", ids.single()) } }

    override fun reorder(entries: List<String>, onResult: (Boolean) -> Unit) = inQueue(entries, onResult) { ids -> media("QUEUE_REORDER", onResult) { put("itemIds", JsonArray(ids)) } }

    override fun remove(entries: List<String>, onResult: (Boolean) -> Unit) = inQueue(entries, onResult) { ids -> media("QUEUE_REMOVE", onResult) { put("itemIds", JsonArray(ids)) } }

    override fun insert(items: List<CastLoadItem>, before: String?, onResult: (Boolean) -> Unit) = inQueue(listOfNotNull(before), onResult) { ids ->
        if (!mayHave(items)) finish(false, onResult) else media("QUEUE_INSERT", onResult) {
            putJsonArray("items") { items.forEach { add(castQueueItem(it)) } }
            ids.firstOrNull()?.let { put("insertBefore", it) }
        }
    }

    private fun mayHave(items: List<CastLoadItem>) = runCatching { items.forEach { DesktopWhoAnswers.pass(it.url, null) } }.isSuccess

    private fun inQueue(entries: List<String>, onResult: (Boolean) -> Unit, then: (List<JsonElement>) -> Unit) = work.execute {
        val queue = picture?.status?.items().orEmpty()
        val ids = entries.map { wanted -> queue.firstOrNull { entry(it) == wanted }?.get("itemId") ?: return@execute main.execute { onResult(false) } }
        then(ids)
    }

    override fun setVolume(volume: Double, onResult: (Boolean) -> Unit) = loudness(onResult, { it.volume = volume.coerceIn(0.0, 1.0) }) { put("level", volume.coerceIn(0.0, 1.0)) }
    override fun setMuted(muted: Boolean, onResult: (Boolean) -> Unit) = loudness(onResult, { it.muted = muted }) { put("muted", muted) }

    /** Shown at once: a volume that jumps back until the device has answered can't be dragged. */
    private fun loudness(onResult: (Boolean) -> Unit, change: (Session) -> Unit, what: JsonObjectBuilder.() -> Unit) = work.execute {
        val now = session?.takeIf { it.up } ?: return@execute main.execute { onResult(false) }
        change(now)
        publish()
        ask(now, CAST_DEVICE, RECEIVER, "SET_VOLUME", { putJsonObject("volume", what) }) { finish(it != null, onResult) }
    }

    override fun requestStatus() = work.execute {
        val now = session?.takeIf { it.up } ?: return@execute
        ask(now, now.transport!!, MEDIA, "GET_STATUS") { if (it != null) publish(answer = true) }
    }

    private companion object {
        const val CONNECTION = "urn:x-cast:com.google.cast.tp.connection"
        const val RECEIVER = "urn:x-cast:com.google.cast.receiver"
        const val MEDIA = "urn:x-cast:com.google.cast.media"
        const val CONNECT = """{"type":"CONNECT","origin":{}}"""
        const val CLOSE = """{"type":"CLOSE"}"""
        const val ANSWER_MS = 10_000L
        const val LAUNCH_MS = 45_000L
        const val LOAD_MS = 60_000L

        /** Google's Default Media Receiver, until our own is registered. */
        val receiverApp = CastReceiverConfig.applicationId ?: "CC1AD845"
    }
}

private fun JsonElement?.primitive() = this as? JsonPrimitive
private fun JsonObject.text(key: String) = this[key].primitive()?.contentOrNull
private fun JsonObject.number(key: String) = this[key].primitive()?.doubleOrNull
private fun JsonObject.flag(key: String) = this[key].primitive()?.booleanOrNull
private fun JsonObject.part(key: String) = this[key] as? JsonObject
private fun JsonObject.list(key: String) = this[key] as? JsonArray
private fun Map<String, JsonElement>.items() = (this["items"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }
private fun strings(from: JsonObject?) = from.orEmpty().mapValues { (_, value) -> value.primitive()?.contentOrNull ?: value.toString() }

private fun castRepeat(mode: String) = when (mode) { "all" -> "REPEAT_ALL"; "one" -> "REPEAT_SINGLE"; else -> "REPEAT_OFF" }

/** One film goes as itself; several, or music, as a queue. The same split as Android's. */
internal fun JsonObjectBuilder.castLoad(request: CastLoadRequest) {
    val first = request.items.getOrNull(request.startIndex)
    val start = if (first?.live == true) null else request.startMs / 1_000.0
    put("autoplay", request.autoplay)
    putJsonArray("activeTrackIds") { first?.activeTracks?.forEach { add(it) } }
    start?.let { put("currentTime", it) }
    if (request.items.size == 1 && request.repeat == "off" && !request.items.single().music) put("media", castMedia(request.items.single()))
    else putJsonObject("queueData") {
        putJsonArray("items") { request.items.forEach { add(castQueueItem(it)) } }
        put("repeatMode", castRepeat(request.repeat))
        put("startIndex", request.startIndex)
        start?.let { put("startTime", it) }
    }
}

private fun castQueueItem(item: CastLoadItem) = buildJsonObject {
    put("media", castMedia(item))
    put("autoplay", true)
    putJsonArray("activeTrackIds") { item.activeTracks.forEach { add(it) } }
    putJsonObject("customData") { item.customData.forEach { (key, value) -> put(key, value) } }
}

private fun castMedia(item: CastLoadItem) = buildJsonObject {
    put("contentId", item.url)
    put("contentType", item.contentType)
    put("streamType", if (item.live) "LIVE" else "BUFFERED")
    item.durationMs?.let { put("duration", it / 1_000.0) }
    putJsonObject("metadata") {
        put("metadataType", if (item.music) 3 else 1)
        put("title", item.title)
        item.artist?.let { put("artist", it) }
        item.album?.let { put("albumName", it) }
        item.imageUrl?.let { image -> putJsonArray("images") { addJsonObject { put("url", image) } } }
    }
    if (item.tracks.isNotEmpty()) putJsonArray("tracks") {
        item.tracks.forEach { track ->
            addJsonObject {
                put("trackId", track.id)
                put("type", "TEXT")
                put("subtype", "SUBTITLES")
                put("trackContentId", track.url)
                put("trackContentType", "text/vtt")
                put("name", track.name)
                track.language?.let { put("language", it) }
            }
        }
    }
    putJsonObject("customData") { item.customData.forEach { (key, value) -> put(key, value) } }
}
