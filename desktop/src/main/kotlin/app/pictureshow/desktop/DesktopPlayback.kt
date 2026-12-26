/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
package app.pictureshow.desktop

import app.pictureshow.core.Account
import app.pictureshow.core.playback.*
import app.pictureshow.core.tr
import kotlinx.serialization.json.*
import com.sun.jna.*
import com.sun.net.httpserver.HttpServer
import java.awt.Window
import java.awt.Dimension
import java.awt.event.ComponentAdapter
import java.awt.event.ComponentEvent
import java.io.File
import java.net.InetSocketAddress
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration
import java.util.UUID
import java.util.concurrent.*
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import javax.swing.SwingUtilities

/** Only platform effects sit behind this seam; controller tests use a deterministic fake. */
interface DesktopPlaybackEngine : AutoCloseable {
    fun profile(settings: DesktopSettings): DeviceProfile = desktopMpvProfile(settings)
    fun attach(window: Window)
    fun open(account: Account, decision: PlayDecision, position: Double, audio: Int, subtitle: Int, volume: Int)
    fun snapshot(): EngineSnapshot
    /** PLAY-66: the open title once more from [position], as [decision] now has it, on the player and the picture there already is. */
    fun reopen(account: Account, decision: PlayDecision, position: Double, audio: Int, subtitle: Int, paused: Boolean): Unit = error("This player can't open a title again")
    fun togglePause()
    fun seek(seconds: Double)
    fun volume(value: Int)
    /** PLAY-29's M key. Engines without a mute control ignore it. */
    fun mute(muted: Boolean) {}
    fun informationQuality(mbps: Int?) {}
    /** PLAY-26: what arrived since this was last asked; null when the title doesn't come from the server. */
    fun arrived(): DesktopArrived? = null
    fun fullscreen(enabled: Boolean)
    fun viewport(topRatio: Double, bottomRatio: Double) {}
    fun viewportReceipt(): String? = null
    fun selectedTracks(): DesktopSelectedTracks? = null
    fun selectAudio(index: Int): Boolean = false
    fun selectSubtitle(index: Int): Boolean = false
    /** Shows a subtitle file from this computer. False when the picture has none of its own times to match, or the file is no subtitle. */
    fun subtitleFile(file: File): Boolean = false
    /** Stream A: subtitle look and audio output for the next [open] (SET-02..04, 15, 19). */
    fun preferences(prefs: PlaybackPreferences) {}
    /** Where the sound goes: asked again while a title plays, so a change is heard at once. */
    fun soundOutput(chosen: () -> DesktopSoundOutput?) {}
    /** The subtitle look and the sound's shaping, changed while the title plays. */
    fun restyle(prefs: PlaybackPreferences) = preferences(prefs)
    /** PLAY-25: playback rate. False when the engine can't play at it. */
    fun speed(value: Float): Boolean = false
    /** PLAY-11: positive shows captions later. */
    fun audioDelay(ms: Int) {}
    fun subtitleDelay(ms: Int) {}
    /** PLAY-25: whether encoded audio is going out undecoded right now (speed must stay 1x). */
    fun passthroughActive(): Boolean = false
    /** PLAY-63: the playing picture's display shape (width / height), once the video is known. */
    fun pictureAspect(): Float? = null
    /** SET-20: how many pictures a second are shown, once some have been; interlaced video counts each of its halves. */
    fun frameRate(): Float? = null
    /** PLAY-63: a [width] x [height] grey copy of the decoded picture without subtitles, or null when it can't be copied. */
    fun pictureSample(width: Int, height: Int): app.pictureshow.core.playback.LumaFrame? = null
    /** PLAY-63: the playback position when the picture is playing right now (not paused, buffering or idle), else null. */
    fun picturePlaying(): Double? = null
    /** PLAY-63: show the picture zoomed toward [band] by [progress] (0 the whole frame, 1 the band filling the video area). */
    fun pictureZoom(band: PictureBand?, progress: Float, zoomed: Boolean) {}
    /** Keeps captions above the player's bar while it covers the lowest [ratio] of the window; 0 puts them back. */
    fun subtitleLift(ratio: Double) {}
}
data class DesktopSelectedTracks(
    val audioId: Int?, val subtitleId: Int?, val subtitleText: String, val subtitleVisible: Boolean,
    val nativeVersion: String? = null, val ffmpegVersion: String? = null, val subtitleCodec: String? = null,
    val subtitleStartSeconds: Double? = null, val subtitleEndSeconds: Double? = null,
    val positionSeconds: Double? = null, val initialSubtitleIndex: Int? = null,
    val subtitleExternal: Boolean? = null
)

internal fun MediaStream.isDeliveredExternally(): Boolean =
    isExternal || deliveryMethod == SubtitleDeliveryMethod.External

/** External URL delivery is the desktop's supported path for text formats, including before Jellyfin supplies a URL. */
internal fun MediaStream.requiresExternalSubtitleDelivery(): Boolean =
    type == MediaStreamType.Subtitle &&
        (isDeliveredExternally() || codec?.lowercase() in DESKTOP_EXTERNAL_TEXT_SUBTITLE_FORMATS)

/** Return mpv's embedded subtitle ordinal unless this track follows the desktop's external delivery policy. */
internal fun nativeSubtitleOrdinal(streams: List<MediaStream>, index: Int): Int? {
    val selected = streams.firstOrNull { it.type == MediaStreamType.Subtitle && it.index == index } ?: return null
    if (selected.requiresExternalSubtitleDelivery()) return null
    val embedded = streams.filter { it.type == MediaStreamType.Subtitle && !it.isExternal }
    return embedded.indexOfFirst { it.index == index }.takeIf { it >= 0 }?.plus(1)
}

data class EngineSnapshot(val positionSeconds: Double = 0.0, val durationSeconds: Double = 0.0, val paused: Boolean = false,
    val ready: Boolean = false, val ended: Boolean = false, val error: String? = null, val exitRequested: Boolean = false,
    val liveWindow: app.pictureshow.core.playback.ObservedLiveWindow? = null,
    val received: DesktopReceivedFormats = DesktopReceivedFormats(),
    /** Whether the server has sent any of the title yet; null when this engine can't tell. */
    val heard: Boolean? = null,
    /** False while the file of the chosen subtitle hasn't arrived. The title plays on without it. */
    val subtitleArrived: Boolean = true,
    /** That file is still on its way. */
    val subtitleLoading: Boolean = false,
    /** The player let go of the title without ever opening it. */
    val gaveUp: Boolean = false,
    /** PLAY-66: the server's side of the stream broke off, and all that had been loaded has played. */
    val lost: Boolean = false,
    /** Playing, but waiting for more of the title to arrive. */
    val buffering: Boolean = false,
    /** The newest thing asked of the server for this title failed; what is loaded plays on. */
    val unreachable: Boolean = false,
    /** How far the title has been loaded, on its own clock; null when this player can't tell. */
    val bufferedSeconds: Double? = null,
    /** Bytes of the title since it was opened; null when this engine can't tell. */
    val cameBytes: Long? = null,
    /** The server answered, and refused the title. */
    val refused: Boolean = false,
    /** The newest line for the title stood and broke off by itself, unlike one that nobody took or that stayed silent. */
    val lineBroke: Boolean = false) {
    /** Until a picture shows, and once the player has failed, it counts from zero. That is never where the viewer is. */
    fun place(known: Double): Double = if (ready) positionSeconds else known
}

/** Longer than [DesktopStartWait]'s patience, so the wait ends in words and not in a dropped request. */
private const val SERVER_ANSWER_SECONDS = 60L
private const val GAVE_UP_AFTER_NANOS = 1_000_000_000L
/** Once a file has begun to arrive, its disk is awake: a server that takes this long to answer isn't there. */
private const val AWAKE_ANSWER_SECONDS = 20L
/** A connection that goes away without a word sends nothing more, and says nothing either. */
private const val SILENT_BODY_MS = 10_000L
private const val PRESSES_NANOS = 350_000_000L
private const val LIST_SECONDS = 5L
private const val TICKS_PER_SECOND = 10_000_000

/**
 * Where in the film the stream itself begins. An HLS playlist lists the whole film, converted or not, and the server converts
 * from wherever the player goes; only a plain converted stream begins at the place that was asked for.
 */
internal fun streamOffset(decision: PlayDecision, position: Double): Double {
    return if (decision.method == PlayMethod.Transcode && !listsPieces(decision)) position else 0.0
}
internal fun listsPieces(decision: PlayDecision) = decision.localFile() == null &&
    (decision.mediaSource.transcodingSubProtocol == app.pictureshow.core.playback.MediaStreamProtocol.Hls || decision.url.substringBefore('?').endsWith(".m3u8", ignoreCase = true))

/** What makes a list more than a row of pieces that can each stand first. */
private val BOUND_TOGETHER = listOf("#EXT-X-MAP", "#EXT-X-KEY", "#EXT-X-BYTERANGE", "#EXT-X-DISCONTINUITY")

/** The list of a converted film from the piece that holds [place] on, and where in the film that piece begins. Null: it has to stay whole. */
internal fun piecesFrom(list: String, place: Double): Pair<String, Double>? {
    val lines = list.lines()
    if (lines.none { it.startsWith("#EXT-X-ENDLIST") } || lines.any { line -> BOUND_TOGETHER.any(line::startsWith) }) return null
    val pieces = lines.indices.filter { lines[it].startsWith("#EXTINF:") }
    var begins = 0.0
    var first = 0
    while (first < pieces.lastIndex) {
        val seconds = lines[pieces[first]].removePrefix("#EXTINF:").substringBefore(',').toDoubleOrNull() ?: return null
        if (begins + seconds > place) break
        begins += seconds; first++
    }
    if (pieces.isEmpty()) return null
    return (lines.take(pieces.first()) + lines.drop(pieces[first])).joinToString("\n") to begins
}

/** Whether [error] ended a line that stood. Nobody there, no answer in time and a sign-in that wasn't sent are no line at all. */
internal fun stoodAndBroke(error: Throwable): Boolean {
    val causes = generateSequence(error) { it.cause }.take(8).toList()
    return causes.any { it is java.io.IOException } && causes.none {
        it is java.net.ConnectException || it is java.net.http.HttpTimeoutException || it is java.net.NoRouteToHostException || it is java.net.UnknownHostException ||
            it is java.nio.channels.UnresolvedAddressException || it is javax.net.ssl.SSLHandshakeException || it is NotThatServer || it is NotFollowed
    }
}

/** The server answered with a way the sign-in can't go: an answer all the same. */
// Not shown: internal proxy check.
private class NotFollowed : java.io.IOException("Unsafe media redirect")

/** A per-viewing loopback capability. Every redirect and HLS reference is checked before credentials leave the process. */
internal class DesktopMediaProxy(private val account: Account, private val decision: PlayDecision, private val silentBodyMs: Long = SILENT_BODY_MS) : AutoCloseable {
    private val requests = ConcurrentHashMap<String, String>()
    private val executor = Executors.newCachedThreadPool { r -> Thread(r, "desktop-media-http").apply { isDaemon = true } }
    @Volatile private var client = connect()
    private fun connect() = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NEVER).connectTimeout(Duration.ofSeconds(10)).executor(executor).build()
    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
    private val secret = UUID.randomUUID().toString()
    private val bodies = ConcurrentHashMap.newKeySet<java.io.InputStream>()
    /** The film's own list of pieces with its address, read while the player is still being set up. */
    private val list = java.util.concurrent.FutureTask { runCatching { readList(decision.url, 0) }.getOrNull() }
    @Volatile private var handedList: Pair<String, String>? = null
    /** True from the first byte of the title itself. Subtitle files come from elsewhere on the server and prove nothing about it. */
    @Volatile var heard = false
        private set
    /** The server itself has said no to something asked of the title. A proxy that can't reach it, and a lost line, aren't that. */
    @Volatile var refused = false
        private set
    /** The newest thing asked of the title was refused or broke off on the server's side. The player only sees a stream that ended. */
    @Volatile var cut = false
        private set
    /** [cut] because a line that stood broke off by itself. */
    @Volatile var lineBroke = false
        private set
    private val turns = java.util.concurrent.atomic.AtomicLong()
    /** A conversion comes in pieces, and a player that misses one goes on with the next. After a lost piece no other is handed out. */
    private val inPieces = decision.method == PlayMethod.Transcode && !decision.isLive
    @Volatile private var pieceLost = false
    private val came = java.util.concurrent.atomic.AtomicLong()
    private val waited = java.util.concurrent.atomic.AtomicLong()
    @Volatile var total = 0L
        private set
    /** The title's bytes since the last call, and how long the reads for them took. Time the player spent not asking is in neither. */
    fun arrived() = DesktopArrived(came.getAndSet(0), waited.getAndSet(0))
    /** The bodies being read right now, since when. */
    private val reading = ConcurrentHashMap<java.io.InputStream, Long>()
    private val watch = Executors.newSingleThreadScheduledExecutor { r -> Thread(r, "desktop-media-watch").apply { isDaemon = true } }
    init {
        require(PlayDecisions.isSameOrigin(account.server, decision.url))
        server.executor = executor
        server.createContext("/$secret/") { exchange ->
            try {
                val id = exchange.requestURI.path.substringAfterLast('/')
                handedList?.takeIf { it.first == id }?.let { (_, text) ->
                    val bytes = text.toByteArray(Charsets.UTF_8)
                    exchange.responseHeaders.set("Content-Type", "application/vnd.apple.mpegurl")
                    if (exchange.requestMethod == "HEAD") exchange.sendResponseHeaders(200, -1)
                    else { exchange.sendResponseHeaders(200, bytes.size.toLong()); exchange.responseBody.write(bytes) }
                    return@createContext
                }
                val target = requests[id] ?: run { exchange.sendResponseHeaders(404, -1); return@createContext }
                if (exchange.requestMethod !in listOf("GET", "HEAD")) { exchange.sendResponseHeaders(405, -1); return@createContext }
                val turn = if (exchange.requestMethod == "GET" && ofTitle(target)) synchronized(turns) { turns.incrementAndGet() } else null
                if (turn != null && pieceLost) { exchange.sendResponseHeaders(502, -1); return@createContext }
                // Not shown: HTTP header name.
                val response = fromServer(turn) { fetch(target, exchange.requestMethod, exchange.requestHeaders.getFirst("Range"), 0) }
                // Asking past the last byte is how a player finds the end.
                val film = response.statusCode() in 200..299
                outcome(turn, !film && response.statusCode() != 416)
                if (turn != null && !film && response.statusCode() != 416 && !PlaybackReconnect.unanswered(false, response.statusCode())) refused = true
                val body = response.body(); bodies.add(body)
                try {
                    val type = response.headers().firstValue("Content-Type").orElse("application/octet-stream")
                    listOf("Content-Range", "Accept-Ranges", "Content-Type", "Last-Modified", "ETag").forEach { name -> response.headers().firstValue(name).ifPresent { exchange.responseHeaders.set(name, it) } }
                    val manifest = type.contains("mpegurl", true) || response.uri().path.endsWith(".m3u8", true)
                    if (exchange.requestMethod == "HEAD") exchange.sendResponseHeaders(response.statusCode(), -1)
                    else if (manifest && response.statusCode() in 200..299) {
                        val bytes = fromServer(turn) { body.readNBytes(4 * 1024 * 1024 + 1) }
                        if (bytes.isNotEmpty()) heard(target)
                        // Not shown: internal proxy limit.
                        require(bytes.size <= 4 * 1024 * 1024) { "Manifest too large" }
                        val text = rewriteManifest(bytes.toString(Charsets.UTF_8), response.uri().toString())
                        val result = text.toByteArray(Charsets.UTF_8)
                        exchange.responseHeaders.set("Content-Type", "application/vnd.apple.mpegurl")
                        exchange.sendResponseHeaders(response.statusCode(), result.size.toLong())
                        exchange.responseBody.write(result)
                    } else {
                        val length = response.headers().firstValueAsLong("Content-Length").orElse(0)
                        exchange.sendResponseHeaders(response.statusCode(), if (length == 0L) 0 else length)
                        val buffer = ByteArray(64 * 1024)
                        while (true) {
                            val since = System.nanoTime()
                            val n = fromServer(turn) { arriving(body, buffer) }
                            if (n > 0 && film && ofTitle(target)) { synchronized(came) { total += n }; came.addAndGet(n.toLong()); waited.addAndGet(System.nanoTime() - since) }
                            if (n < 0) break
                            if (film) heard(target)
                            exchange.responseBody.write(buffer, 0, n)
                        }
                    }
                } finally { bodies.remove(body); body.close() }
            } catch (_: Exception) { runCatching { exchange.sendResponseHeaders(502, -1) } }
            finally { exchange.close() }
        }
        server.start()
        if (!decision.isLive && listsPieces(decision)) executor.execute(list) else list.cancel(false)
        watch.scheduleWithFixedDelay(::dropSilent, silentBodyMs / 4, silentBodyMs / 4, TimeUnit.MILLISECONDS)
    }
    private fun arriving(body: java.io.InputStream, buffer: ByteArray): Int {
        reading[body] = System.nanoTime()
        // Not shown: internal stream timeout.
        val n = try { body.read(buffer) } finally { if (reading.remove(body) == null) throw java.net.http.HttpTimeoutException("Nothing arrived") }
        return n
    }
    /** Lets go of what has sent nothing for too long, and of the connection it came over: the player asks again on a new one. */
    private fun dropSilent() {
        val before = System.nanoTime() - silentBodyMs * 1_000_000
        reading.entries.filter { it.value < before }.forEach { (body, since) ->
            if (reading.remove(body, since)) { client = connect(); runCatching { body.close() } }
        }
    }
    fun url(url: String = decision.url): String {
        // Not shown: developer invariant.
        require(PlayDecisions.isSameOrigin(account.server, url)) { "Media URL left the server origin" }
        // Not shown: developer invariant.
        require(requests.size < 100_000) { "Too many media references" }
        val existing = requests.entries.firstOrNull { it.value == url }?.key
        val id = existing ?: UUID.randomUUID().toString().also { requests[it] = url }
        return "http://127.0.0.1:${server.address.port}/$secret/$id"
    }
    private fun readList(url: String, depth: Int): Pair<String, String>? {
        val response = fetch(url, "GET", null, 0)
        val text = response.body().use { it.readNBytes(4 * 1024 * 1024 + 1) }.takeIf { response.statusCode() in 200..299 && it.size <= 4 * 1024 * 1024 }?.toString(Charsets.UTF_8) ?: return null
        val from = response.uri().toString()
        if ("#EXTINF:" in text) return from to text
        // One way to watch it, and nothing beside it: anything more is the player's to choose from.
        val only = text.lines().filter { it.isNotBlank() && !it.startsWith("#") }.singleOrNull()
        return if (depth > 0 || only == null || "#EXT-X-MEDIA:" in text) null else readList(URI(from).resolve(only.trim()).toString(), depth + 1)
    }
    /** Waits for the list, once. A server that takes longer than this gets the film asked for the long way. */
    fun awaitList() { runCatching { list.get(LIST_SECONDS, TimeUnit.SECONDS) } }
    /**
     * An address that plays the film from the piece holding [place], and where that piece begins. The server makes the piece
     * it is asked for first, so a player that has to look at the film's beginning before it goes there waits twice.
     */
    fun from(place: Double): Pair<String, Double>? {
        val (origin, text) = (if (list.isDone) runCatching { list.get() }.getOrNull() else null) ?: return null
        val (pieces, begins) = piecesFrom(text, place) ?: return null
        val id = UUID.randomUUID().toString()
        handedList = id to rewriteManifest(pieces, origin)
        return "http://127.0.0.1:${server.address.port}/$secret/$id" to begins
    }
    private fun ofTitle(url: String) = !url.contains("/Subtitles/", ignoreCase = true)
    private fun heard(url: String) { if (ofTitle(url)) heard = true }
    /** What fails in here failed on the server's side; a player that hangs up fails in the writing. */
    private inline fun <T> fromServer(turn: Long?, block: () -> T): T = try { block() } catch (e: Exception) {
        if (turn != null && e is NotFollowed) refused = true
        outcome(turn, true, stoodAndBroke(e)); throw e
    }
    /** What an older request does after a newer one was made (a seek leaves it behind) says nothing about what plays. */
    private fun outcome(turn: Long?, broke: Boolean, line: Boolean = false) = synchronized(turns) { if (turn == turns.get()) { lineBroke = line; cut = broke; if (broke && inPieces) pieceLost = true } }
    private fun fetch(url: String, method: String, range: String?, redirects: Int): HttpResponse<java.io.InputStream> {
        if (redirects > 8 || !PlayDecisions.isSameOrigin(account.server, url)) throw NotFollowed()
        val request = HttpRequest.newBuilder(URI(url)).timeout(Duration.ofSeconds(if (heard && !inPieces && ofTitle(url)) AWAKE_ANSWER_SECONDS else SERVER_ANSWER_SECONDS)).method(method, HttpRequest.BodyPublishers.noBody())
        request.serverHeaders(url)
        decision.headers.forEach { (name, value) -> request.header(name, value) }
        // Not shown: HTTP header name.
        if (range != null) request.header("Range", range)
        // Not shown: HTTP header name.
        val authorization = decision.headers.entries.firstOrNull { it.key.equals("Authorization", ignoreCase = true) }?.value
        val response = DesktopWhoAnswers.asked(url, authorization) { client.send(request.build(), HttpResponse.BodyHandlers.ofInputStream()) }
        if (response.statusCode() in listOf(301, 302, 303, 307, 308)) {
            response.body().close()
            // Not shown: HTTP header name.
            val next = URI(url).resolve(response.headers().firstValue("Location").orElseThrow { NotFollowed() }).toString()
            return fetch(next, method, range, redirects + 1)
        }
        return response
    }
    internal fun rewriteManifest(text: String, origin: String): String = text.lineSequence().joinToString("\n") { line ->
        fun resolve(ref: String): String = url(URI(origin).resolve(ref).toString())
        when {
            line.isBlank() -> line
            line.startsWith("#") -> Regex("URI=\"([^\"]+)\"").replace(line) { "URI=\"${resolve(it.groupValues[1])}\"" }
            else -> resolve(line.trim())
        }
    }
    override fun close() { watch.shutdownNow(); server.stop(0); bodies.forEach { runCatching { it.close() } }; client.shutdownNow(); executor.shutdownNow() }
}

class NativeDesktopPlayback(private val directory: File) : DesktopPlaybackEngine {
    private var window: Window? = null
    private var mpv: Mpv? = null
    private var proxy: DesktopMediaProxy? = null
    private var layer: NativeLayer? = null
    @Volatile private var surface: Pointer? = null
    private val receiptAccess = DesktopNativeReceiptAccess()
    private var nativeOwner: DesktopNativeOwner<Pointer>? = null
    private val playerRelease = DesktopPlayerRelease { mpv?.close(); mpv = null }
    private val stopped = AtomicBoolean(false)
    private val failure = AtomicReference<String?>(null)
    private val pixels = AtomicReference(Dimension(1280, 800))
    private val viewportMargins = AtomicReference(0.0 to 0.0)
    private val viewportReady = AtomicBoolean(false)
    private val render = Executors.newSingleThreadExecutor { r -> Thread(r, "pictureshow-native-render").apply { isDaemon = true } }
    private var listener: ComponentAdapter? = null
    override fun arrived(): DesktopArrived? = proxy?.arrived()
    private var linux: LinuxPlayerWindow? = null
    private var savedTitle: String? = null
    private val audioSwitch = DesktopAudioSwitch()
    private var reloadingAt: Double? = null
    private var offset = 0.0
    private var sourceDecision: PlayDecision? = null
    private var sourceAccount: Account? = null
    private var initialSubtitleIndex: Int? = null
    @Volatile private var selectedAudioIndex = -1
    @Volatile private var selectedSubtitleIndex = -1
    @Volatile private var informationQualityMbps: Int? = null
    override fun informationQuality(mbps: Int?) { informationQualityMbps = mbps }
    internal fun informationSections(decision: PlayDecision, received: DesktopReceivedFormats): List<PlaybackInfoSection> =
        playbackInfoSections(DesktopPlaybackState(app.pictureshow.core.MediaItem(decision.itemId), decision,
            audioIndex = selectedAudioIndex, subtitleIndex = selectedSubtitleIndex, received = received), informationQualityMbps)
    @Volatile private var pendingExternalSubtitle: String? = null
    @Volatile private var subtitleArrived = true
    /** The viewer's own file, which every stream of this viewing gets again. */
    private var ownSubtitle: File? = null
    /** Counts what was asked of the subtitles, so a file that arrives late knows whether it is still wanted. */
    private var subtitleAsk = 0
    @Volatile private var subtitlesLoading = 0
    private var idleSince: Long? = null
    private var waitingSeek: Double? = null
    private var playedTo = 0.0
    /** The address just handed to the player; until it has taken it, what it says is about the stream before. */
    private var handedOver: String? = null
    override fun profile(settings: DesktopSettings): DeviceProfile {
        // decoder-list is a documented read-only native property; query the loaded bytes,
        // with no media, audio or video surface, before advertising a server profile.
        val probe = Mpv(directory, probe = true)
        try {
            probe.option("vo", "null"); probe.option("ao", "null"); probe.option("terminal", "no")
            probe.initialize()
            // Not shown: logged probe error.
            val text = requireNotNull(probe.get("decoder-list")) { "libmpv did not report its decoders" }
            val codecs = Json.parseToJsonElement(text).jsonArray.map { it.jsonObject.getValue("codec").jsonPrimitive.content }.toSet()
            // Not shown: logged probe error.
            require("h264" in codecs && "aac" in codecs) { "This libmpv build cannot play the H.264/AAC conversion fallback" }
            File(directory, "decoder-envelope.json").writeText(buildJsonObject {
                // Not shown: diagnostics file field.
                put("source", "actual loaded libmpv decoder-list")
                put("codecs", JsonArray(codecs.sorted().map(::JsonPrimitive)))
            }.toString())
            return desktopMpvProfile(settings, codecs)
        } finally { probe.close() }
    }
    override fun attach(window: Window) { this.window = window }
    override fun open(account: Account, decision: PlayDecision, position: Double, audio: Int, subtitle: Int, volume: Int) {
        check(mpv == null)
        sourceDecision = decision; sourceAccount = account; initialSubtitleIndex = subtitle
        selectedAudioIndex = audio; selectedSubtitleIndex = subtitle
        directory.mkdirs()
        val player = Mpv(directory, probe = false); mpv = player
        player.option("vo", "libmpv")
        player.option("loop-file", "no")
        player.option("volume", volume.toString())
        player.option("keep-open", "yes")
        // Discs and recordings come as half pictures: put together only where a frame says it is one. Without it every moving edge has comb lines.
        runCatching { player.option("deinterlace", "auto") }
        player.option("sub-use-margins", "no")
        player.option("sub-pos", "100")
        player.option("sub-margin-y", "24")
        // PLAY-63 samples the decoded frame itself; a VO-rendered copy would carry this player's HDR output shaders.
        runCatching { player.option("screenshot-sw", "yes") }
        // An option this libmpv doesn't know (an older build) is skipped, not fatal: the defaults still play.
        desktopMpvOptions(playbackPreferences).forEach { (name, value) -> runCatching { player.option(name, value) } }
        restyled = desktopMpvOptions(playbackPreferences).filter { whilePlaying(it.first) }.toMap()
        val local = decision.localFile()
        // OFF-05: a download is a file on this computer; it needs no proxy, origin check or headers.
        proxy = if (local != null) null else DesktopMediaProxy(account, decision)
        if (Platform.isLinux()) {
            val hdr = decision.mediaSource.mediaStreams.any { it.type == MediaStreamType.Video && it.videoRangeType !in listOf(null, VideoRangeType.Unknown, VideoRangeType.SDR) }
            if (hdr) { player.option("target-trc", "pq"); player.option("target-prim", "bt.2020"); player.option("target-peak", "10000"); player.option("fbo-format", "rgba16f"); player.option("dither-depth", "10") }
            player.option("video-timing-offset", "0")
            player.initialize()
            linux = LinuxPlayerWindow(player, directory, hdr, window, playerRelease::release) { w, h -> linuxLayout.set(w to h); reapplyPictureZoom() }
            linux!!.start()
        } else {
            // Not shown: logged startup error.
            val w = requireNotNull(window) { "The player needs a desktop window" }
            val bridge = Native.load(System.getenv("SPIKE_LAYER_BRIDGE") ?: System.getProperty("spike.layer.bridge") ?: if (Platform.isMac()) "pictureshow_surface" else "pictureshow_layer", NativeLayer::class.java)
            layer = bridge
            player.option("video-timing-offset", if (Platform.isMac()) "0.050" else "0")
            player.option("target-trc", "linear"); player.option("target-prim", "bt.2020"); player.option("target-peak", "10000")
            player.option("fbo-format", if (Platform.isMac()) "rgba16f" else "rgba16hf"); player.option("dither-depth", "no")
            savedTitle = (w as? java.awt.Frame)?.title
            val view = if (Platform.isMac()) {
                // The native bridge needs a unique title to identify the Compose window, but
                // that lookup token is an implementation detail and must not remain user-visible.
                // Not shown: temporary window lookup token.
                val lookupTitle = "Pictureshow player ${UUID.randomUUID()}"
                try {
                    onEdt { (w as? java.awt.Frame)?.title = lookupTitle }
                    // Not shown: logged startup error.
                    requireNotNull(bridge.ps_find_window(lookupTitle)) { "Player window is not visible" }
                } finally {
                    onEdt { (w as? java.awt.Frame)?.title = savedTitle.orEmpty() }
                }
            } else Native.getWindowPointer(w)
            if (Platform.isMac()) {
                val reference = bridge.ps_edr_reference_white(view)
                check(reference == 100.0 || reference == 203.0)
                val shader = File(directory, "edr-reference.glsl")
                // Not shown: GLSL shader source.
                shader.writeText("//!HOOK OUTPUT\n//!BIND HOOKED\nvec4 hook() { vec4 c = HOOKED_tex(HOOKED_pos); return vec4(c.rgb * (203.0 / $reference), c.a); }\n")
                player.option("glsl-shaders", shader.absolutePath)
            } else {
                val shader = File(directory, "scrgb-reference.glsl")
                // Not shown: GLSL shader source.
                shader.writeText("//!HOOK OUTPUT\n//!BIND HOOKED\nvec4 hook() { vec4 c = HOOKED_tex(HOOKED_pos); return vec4((mat3(1.660491,-0.124550,-0.018151, -0.587641,1.132900,-0.100579, -0.072850,-0.008349,1.118730) * c.rgb) * (203.0 / 80.0), c.a); }\n")
                player.option("glsl-shaders", shader.absolutePath)
            }
            player.initialize()
            val owner = DesktopNativeOwner(
                create = {
                    // Not shown: logged native error.
                    check(!stopped.get()) { "The viewing ended before native initialization" }
                    // Not shown: logged native error.
                    requireNotNull(bridge.ps_create(view, player.handle)) { "Native video surface could not be created" }.also { surface = it }
                },
                frames = { target ->
                    while (!stopped.get()) {
                        val p = pixels.get()
                        // Not shown: logged native error.
                        check(bridge.ps_frame(target, p.width, p.height) >= 0) { "Native video frame failed" }
                        if (Platform.isWindows()) Thread.sleep(1)
                    }
                },
                // Not shown: logged native error.
                finish = { target -> check(bridge.ps_finish(target) >= 0) { "Native GPU drain failed" } },
                destroy = { target -> receiptAccess.close { surface = null; bridge.ps_destroy(target) } },
                player = playerRelease,
                failed = { if (!stopped.get()) failure.set(tr("The video surface stopped. Try again, or go back.")) }
            )
            nativeOwner = owner
            render.submit(owner)
            owner.created.get(40, TimeUnit.SECONDS)
            if (Platform.isMac()) nativeReceipt()?.let { File(directory, "native-surface.json").writeText(it) }
            fun sync() { if (stopped.get()) return; val t = w.graphicsConfiguration.defaultTransform; pixels.set(Dimension((w.width * t.scaleX).toInt(), (w.height * t.scaleY).toInt())); surface?.let(bridge::ps_sync); reapplyPictureZoom() }
            onEdt {
                listener = object : ComponentAdapter() { override fun componentMoved(e: ComponentEvent) = sync(); override fun componentResized(e: ComponentEvent) = sync() }
                w.addComponentListener(listener); sync()
            }
        }
        viewportReady.set(true)
        applyViewport()
        sound?.keep(player)
        proxy?.awaitList()
        load(player, account, decision, position, audio, subtitle)
    }
    override fun reopen(account: Account, decision: PlayDecision, position: Double, audio: Int, subtitle: Int, paused: Boolean) {
        val next = DesktopMediaProxy(account, decision)
        // The server's answer is waited for before the player is held: pause and volume keep working meanwhile.
        next.awaitList()
        reopen(next, account, decision, position, audio, subtitle, paused)
    }
    @Synchronized private fun reopen(next: DesktopMediaProxy, account: Account, decision: PlayDecision, position: Double, audio: Int, subtitle: Int, paused: Boolean) {
        val player = mpv
        if (player == null || stopped.get()) { next.close(); error("The player has closed") }
        audioSwitch.cancel()
        val before = proxy
        proxy = next
        before?.close()
        sourceDecision = decision; sourceAccount = account; initialSubtitleIndex = subtitle
        selectedAudioIndex = audio; selectedSubtitleIndex = subtitle
        reloadingAt = null
        loadAgain(player, account, decision, position)
        player.set("pause", if (paused) "yes" else "no")
    }
    private fun loadAgain(player: Mpv, account: Account, decision: PlayDecision, position: Double) {
        pendingExternalSubtitle = null; subtitleArrived = true; idleSince = null; waitingSeek = null
        playedTo = position
        subtitleAsk++
        load(player, account, decision, position, selectedAudioIndex, selectedSubtitleIndex, again = true)
        ownSubtitle?.let { pendingExternalSubtitle = it.absolutePath }
    }
    private fun load(player: Mpv, account: Account, decision: PlayDecision, position: Double, audio: Int, subtitle: Int, again: Boolean = false) {
        val local = decision.localFile()
        // mpv's stream IDs are per-type ordinals, while Jellyfin's indices span all media types.
        val streams = decision.mediaSource.mediaStreams
        fun ordinal(index: Int, type: MediaStreamType) = streams.filter { it.type == type && !it.isExternal }
            .indexOfFirst { it.index == index }.takeIf { it >= 0 }?.plus(1)
        val localTracks = local?.let { desktopLocalTracks(streams, audio, subtitle) }
        val from = if (position > 0 && local == null) proxy!!.from(position) else null
        offset = from?.second ?: streamOffset(decision, position)
        val address = if (local == null) from?.first ?: proxy!!.url() else null
        val start = if (position > offset) (position - offset).toString() else "none"
        val aid = ordinal(audio, MediaStreamType.Audio)?.toString() ?: "auto"
        val sid = nativeSubtitleOrdinal(streams, subtitle)?.toString() ?: "no"
        if (again) {
            val url = address!!
            handedOver = url
            // Told as the new stream's own: set on the player they would still switch the tracks of the one before.
            player.command("loadfile", url, "replace", "-1", "start=$start,aid=$aid,sid=$sid")
        } else if (localTracks != null) {
            if (localTracks.audioFiles.isNotEmpty()) player.set("audio-files", localTracks.audioFiles.joinToString(File.pathSeparator) { it.absolutePath })
            player.optionIfInitialized("aid", localTracks.aid)
            player.optionIfInitialized("sid", localTracks.sid)
        } else {
            player.optionIfInitialized("aid", aid)
            player.optionIfInitialized("sid", sid)
        }
        if (!again && start != "none") player.set("start", start)
        if (local != null) {
            player.command("loadfile", local.absolutePath)
            pendingExternalSubtitle = localTracks?.subtitleFile?.absolutePath
            return
        }
        if (!again) player.command("loadfile", address!!)
        subtitleClock(player)
        // External subtitle responses receive the same origin checks and headers as media.
        streams.firstOrNull { it.type == MediaStreamType.Subtitle && it.index == subtitle && it.requiresExternalSubtitleDelivery() }?.deliveryUrl?.let { delivery ->
            val file = PlayDecisions.resolve(account.server, delivery)
            require(PlayDecisions.isSameOrigin(account.server, file))
            pendingExternalSubtitle = proxy!!.url(file)
        }
    }
    /** mpv is idle for a moment before it takes a title, and for good after one it couldn't open. */
    private fun idleFor(p: Mpv, ready: Boolean): Long {
        if (ready || p.get("idle-active") != "yes") { idleSince = null; return 0 }
        val now = System.nanoTime()
        return now - (idleSince ?: now.also { idleSince = it })
    }
    @Synchronized override fun snapshot(): EngineSnapshot {
        val p = mpv ?: return EngineSnapshot(error = failure.get() ?: linux?.error(), exitRequested = linux?.exitRequested == true)
        sound?.keep(p)
        waitingSeek?.takeIf(::beforeFirstPiece)?.let { goBefore(p, it) }
        if (handedOver != null && p.get("path") == handedOver) handedOver = null
        val before = handedOver != null
        val position = if (before) null else p.get("time-pos")?.toDoubleOrNull()
        val ready = p.get("vo-configured") == "yes" && position != null
        val jumping = waitingSeek
        if (ready && jumping != null && !beforeFirstPiece(jumping)) jump(p)
        if (ready) reloadingAt = null
        // PLAY-63: a placement not yet on screen, or one made for another shape, stored size or subtitle state (an
        // adaptive stream, a subtitle switched on or off), is placed again.
        if (ready && !zoomWrites.pending && zoomPlacedFor != null && runCatching { zoomInputs(p) }.getOrNull() != zoomPlacedFor) zoomWrites.pending = true
        if (ready && zoomWrites.pending) reapplyPictureZoom()
        if (ready) pendingExternalSubtitle?.let { url ->
            pendingExternalSubtitle = null
            loadSubtitle(p, url)
        }
        val duration = if (before) 0.0 else p.get("duration")?.toDoubleOrNull()?.takeIf { it > 0 }?.plus(offset) ?: 0.0
        // Read before the end is: the player pauses itself there.
        val paused = p.get("pause") == "yes"
        val eof = !before && p.get("eof-reached") == "yes"
        if (ready && !eof && reloadingAt == null) playedTo = position!! + offset
        val brokeOff = eof && sourceDecision?.isLive != true &&
            PlaybackStops.brokeOff(proxy?.cut == true, (playedTo * TICKS_PER_SECOND).toLong(), (duration * TICKS_PER_SECOND).toLong())
        val snapshot = EngineSnapshot(
            positionSeconds = if (brokeOff) playedTo else jumping ?: (reloadingAt ?: position ?: 0.0) + offset,
            durationSeconds = duration,
            paused = paused, ready = ready,
            ended = eof && !brokeOff, error = failure.get() ?: linux?.error(), exitRequested = linux?.exitRequested == true,
            liveWindow = if (sourceDecision?.isLive == true) desktopLiveWindow(p.get("demuxer-cache-state"), p.get("seekable") == "yes") else null,
            received = if (ready) receivedFormats(p::get, currentHdrOutput()) else DesktopReceivedFormats(),
            heard = proxy?.heard ?: true, cameBytes = proxy?.total, refused = proxy?.refused == true, lineBroke = proxy?.lineBroke == true,
            subtitleArrived = subtitleArrived && pendingExternalSubtitle == null,
            subtitleLoading = subtitlesLoading > 0,
            gaveUp = idleFor(p, ready) >= GAVE_UP_AFTER_NANOS,
            lost = brokeOff,
            buffering = ready && !eof && p.get("paused-for-cache") == "yes",
            unreachable = proxy?.cut == true,
            bufferedSeconds = if (before) null else p.get("demuxer-cache-time")?.toDoubleOrNull()?.plus(offset)
        )
        if (ready && !stopped.get()) audioSwitch.poll(System.nanoTime(), p::get) { frozen, options ->
            // A seek queues behind a blocked demux read. Replace the input on the
            // same player and proxy so mpv can abandon that read and reopen at this frame.
            val url = requireNotNull(proxy).url()
            showChosenSubtitle() // requeue external subtitles lost on loadfile
            p.command("loadfile", url, "replace", "-1", "$options,sid=${p.get("sid") ?: "no"}")
            reloadingAt = frozen
        }
        return snapshot
    }
    private fun currentHdrOutput(): HdrOutput {
        linux?.let { return it.hdrOutput() }
        val receipt = runCatching { nativeReceipt() }.getOrNull()
        return nativeHdrOutput(if (Platform.isMac()) "mac" else "windows", receipt)
    }
    private fun nativeReceipt(): String? = receiptAccess.read { surface?.let { layer?.ps_receipt(it) } }
    @Synchronized override fun selectAudio(index: Int): Boolean {
        val d = sourceDecision ?: return false
        if (d.method == PlayMethod.Transcode) return false
        val ordinal = d.mediaSource.mediaStreams.filter { it.type == MediaStreamType.Audio && !it.isExternal }.indexOfFirst { it.index == index }
        if (ordinal < 0) return false
        val player = mpv ?: return false
        if (d.method == PlayMethod.DirectPlay && !d.isLive && proxy != null) {
            audioSwitch.select(ordinal + 1, player::set)
        } else player.set("aid", (ordinal + 1).toString())
        selectedAudioIndex = index
        return true
    }
    @Synchronized override fun subtitleFile(file: File): Boolean {
        val player = mpv?.takeIf { !stopped.get() } ?: return false
        return runCatching { player.command("sub-add", file.absolutePath, "select", file.name) }.isSuccess.also { if (it) { ownSubtitle = file; subtitleClock(player); subtitleAsk++; pendingExternalSubtitle = null; subtitleArrived = true } }
    }
    /** A subtitle file can take as long as the server does. The player's other calls, a pause or a seek, don't wait for it. */
    private fun loadSubtitle(p: Mpv, url: String) {
        val ask = subtitleAsk
        subtitlesLoading++
        Thread {
            val came = runCatching { p.commandBeside("sub-add", url, "cached") }.isSuccess
            synchronized(this) {
                subtitlesLoading--
                if (stopped.get()) return@Thread
                if (ask == subtitleAsk) subtitleArrived = came
                // The player shows what it was given last; something else was chosen in the meantime.
                else if (came && pendingExternalSubtitle == null && subtitlesLoading == 0) runCatching { showChosenSubtitle() }
            }
        }.apply { isDaemon = true; name = "pictureshow-subtitles" }.start()
    }
    private fun showChosenSubtitle() {
        val own = ownSubtitle
        if (own == null) { selectSubtitle(selectedSubtitleIndex); return }
        subtitleAsk++
        mpv?.set("sid", "no")
        pendingExternalSubtitle = own.absolutePath
    }
    @Synchronized override fun selectSubtitle(index: Int): Boolean {
        val d = sourceDecision ?: return false
        if (d.method == PlayMethod.Transcode) return false
        pendingExternalSubtitle = null; subtitleArrived = true; subtitleAsk++; ownSubtitle = null
        if (index == -1) { mpv?.set("sid", "no"); selectedSubtitleIndex = index; return true }
        val stream = d.mediaSource.mediaStreams.firstOrNull { it.type == MediaStreamType.Subtitle && it.index == index } ?: return false
        if (d.localFile() != null) {
            val (sid, file) = desktopLocalSubtitle(d.mediaSource.mediaStreams, index)
            mpv?.set("sid", sid)
            pendingExternalSubtitle = file?.absolutePath
        } else if (stream.requiresExternalSubtitleDelivery()) {
            val account = sourceAccount ?: return false
            val delivery = stream.deliveryUrl ?: return false
            val url = PlayDecisions.resolve(account.server, delivery)
            if (!PlayDecisions.isSameOrigin(account.server, url)) return false
            pendingExternalSubtitle = requireNotNull(proxy).url(url)
            mpv?.set("sid", "no")
        } else {
            val ordinal = d.mediaSource.mediaStreams.filter { it.type == MediaStreamType.Subtitle && !it.isExternal }.indexOfFirst { it.index == index }
            if (ordinal < 0) return false
            mpv?.set("sid", (ordinal + 1).toString())
        }
        selectedSubtitleIndex = index
        return true
    }
    override fun togglePause() {
        if (sourceDecision?.isLive == true && snapshot().liveWindow?.canTimeShift != true) return
        mpv?.command("cycle", "pause")
    }
    @Synchronized override fun seek(seconds: Double) {
        audioSwitch.cancel()
        // A place that never loads is still the place the viewer went to.
        if (sourceDecision?.isLive != true) playedTo = seconds
        var target = seconds
        if (sourceDecision?.isLive == true) {
            val w = snapshot().liveWindow ?: return
            if (!w.canTimeShift) return
            target = seconds.coerceIn(w.offsetMs / 1000.0, (w.offsetMs + (w.goLivePosition() ?: return)) / 1000.0)
        }
        waitingSeek = target
        val player = mpv ?: return
        jumpedAt = System.nanoTime()
        // The title before this one must not take the jump; it waits for the picture.
        if (handedOver == null && !beforeFirstPiece(target)) jump(player)
    }
    private var jumpedAt = 0L
    private fun beforeFirstPiece(target: Double) = target < offset && sourceDecision?.let(::listsPieces) == true
    /** Asks for the film again from an earlier piece. Every new beginning costs the server a conversion, so a row of presses is one. */
    private fun goBefore(p: Mpv, target: Double) {
        val decision = sourceDecision ?: return
        if (System.nanoTime() - jumpedAt < PRESSES_NANOS) return
        loadAgain(p, sourceAccount ?: return, decision, target)
        reloadingAt = target - offset
    }
    /** While a title loads the player takes no jump. The last one asked for is kept, and made as soon as there is a picture. */
    private fun jump(p: Mpv) {
        val target = waitingSeek ?: return
        if (runCatching { p.command("seek", (target - offset).coerceAtLeast(0.0).toString(), "absolute+exact") }.isSuccess) waitingSeek = null
    }
    override fun volume(value: Int) { runCatching { mpv?.set("volume", value.coerceIn(0, 100).toString()) } }
    @Volatile private var playbackPreferences = PlaybackPreferences.decode(passthrough = false)
    override fun preferences(prefs: PlaybackPreferences) { playbackPreferences = prefs }
    @Volatile private var sound: DesktopSoundRoute? = null
    override fun soundOutput(chosen: () -> DesktopSoundOutput?) { sound = DesktopSoundRoute(chosen) }
    private var restyled = emptyMap<String, String>()
    private fun whilePlaying(option: String) = option.startsWith("sub-") || option == "af"
    @Synchronized override fun restyle(prefs: PlaybackPreferences) {
        playbackPreferences = prefs
        val player = mpv ?: return
        if (stopped.get()) return
        val next = desktopMpvOptions(prefs).filter { whilePlaying(it.first) }.toMap()
        // What isn't asked for any more goes back to how this player opens.
        for (name in restyled.keys - next.keys) runCatching {
            player.set(name, if (name == "sub-pos") "100" else player.get("option-info/$name/default-value").orEmpty())
        }
        // Only what changed: setting the sound's chain again would rebuild it in the middle of a sentence.
        next.forEach { (name, value) -> if (restyled[name] != value) runCatching { player.set(name, value) } }
        restyled = next
        if ("sub-pos" !in next) { lifted = 0; subtitleLift(lift) }
    }
    override fun speed(value: Float): Boolean = !stopped.get() && runCatching { mpv?.set("speed", value.toString()) }.isSuccess && mpv != null
    override fun audioDelay(ms: Int) { if (!stopped.get()) runCatching { mpv?.set("audio-delay", (ms / 1000.0).toString()) } }
    @Volatile private var subtitleDelayMs = 0
    override fun subtitleDelay(ms: Int) { subtitleDelayMs = ms; if (!stopped.get()) mpv?.let(::subtitleClock) }
    /** A subtitle file counts from the film's beginning, whatever piece the stream begins with. */
    private fun subtitleClock(p: Mpv) {
        val file = ownSubtitle != null || sourceDecision?.mediaSource?.mediaStreams?.firstOrNull { it.type == MediaStreamType.Subtitle && it.index == selectedSubtitleIndex }?.requiresExternalSubtitleDelivery() == true
        runCatching { p.set("sub-delay", (subtitleDelayMs / 1000.0 - if (file) offset else 0.0).toString()) }
    }
    @Volatile private var lifted = 0
    @Volatile private var lift = 0.0
    /** mpv counts from the top in percent of the window; black under the picture already keeps captions that far up. */
    override fun subtitleLift(ratio: Double) {
        lift = ratio
        // Not shown: stored subtitle position names.
        if (stopped.get() || playbackPreferences.subtitleStyle.normalized().position in setOf("Middle", "Top")) return
        val below = runCatching { mpv?.get("osd-dimensions")?.let { Json.parseToJsonElement(it).jsonObject }?.let { it.getValue("mb").jsonPrimitive.double / it.getValue("h").jsonPrimitive.double } }.getOrNull()?.takeIf { it.isFinite() } ?: 0.0
        val percent = ((ratio - below).coerceIn(0.0, .5) * 100).toInt()
        if (percent == lifted) return
        lifted = percent
        runCatching { mpv?.set("sub-pos", (100 - percent).toString()) }
    }
    override fun passthroughActive(): Boolean = runCatching { mpv?.get("audio-out-params/format")?.startsWith("spdif") == true }.getOrDefault(false)
    override fun mute(muted: Boolean) { if (!stopped.get()) runCatching { mpv?.set("mute", if (muted) "yes" else "no") } }
    override fun viewport(topRatio: Double, bottomRatio: Double) {
        if (!topRatio.isFinite() || !bottomRatio.isFinite() || topRatio < 0 || bottomRatio < 0 || topRatio + bottomRatio >= 1) return
        viewportMargins.set(topRatio to bottomRatio)
        applyViewport()
    }
    override fun selectedTracks(): DesktopSelectedTracks? {
        val player=mpv ?: return null
        return DesktopSelectedTracks(
            player.get("aid")?.toIntOrNull(), player.get("sid")?.toIntOrNull(),
            player.get("sub-text").orEmpty(), player.get("sub-visibility") == "yes",
            player.get("mpv-version"), player.get("ffmpeg-version"), player.get("current-tracks/sub/codec") ?: player.get("sub-codec"),
            player.get("sub-start")?.toDoubleOrNull(), player.get("sub-end")?.toDoubleOrNull(),
            player.get("time-pos")?.toDoubleOrNull(), initialSubtitleIndex,
            player.get("current-tracks/sub/external")?.let { it == "yes" }
        )
    }
    override fun viewportReceipt(): String? {
        if (Platform.isLinux() || stopped.get() || !viewportReady.get()) return null
        val dimensions=mpv?.get("osd-dimensions")?.let { Json.parseToJsonElement(it) } ?: return null
        val (top,bottom)=viewportMargins.get()
        val surface = nativeReceipt()?.let { Json.parseToJsonElement(it).jsonObject }
        return buildJsonObject {
            put("topRatio", top)
            put("bottomRatio", bottom)
            put("dimensions", dimensions)
            for (key in listOf("submittedFrames", "polls", "updateFrames", "lastPresentHRESULT", "occludedPresentCount")) {
                surface?.get(key)?.let { put(key, it) }
            }
            val player = mpv ?: return@buildJsonObject
            player.get("demuxer-cache-state")?.let { raw ->
                val cache = Json.parseToJsonElement(raw).jsonObject
                for (key in listOf("reader-pts", "underrun", "idle", "eof", "cache-duration")) {
                    cache[key]?.let { put(key, it) }
                }
            }
            for (property in listOf("time-pos", "audio-pts", "pause", "paused-for-cache", "eof-reached", "seekable", "seeking", "aid")) {
                player.get(property)?.let { put(property, it) }
            }
        }.toString()
    }
    private fun applyViewport() {
        if (Platform.isLinux() || stopped.get() || !viewportReady.get()) return
        val (top,bottom)=viewportMargins.get()
        mpv?.set("video-margin-ratio-top", top.toString())
        mpv?.set("video-margin-ratio-bottom", bottom.toString())
        reapplyPictureZoom()
    }
    /** PLAY-63's shape inputs: mpv's stored aspect and rotation tag, read fresh. */
    private fun pictureShape(player: Mpv): Pair<Float, Int>? {
        val aspect = player.get("video-params/aspect")?.toFloatOrNull()?.takeIf { it.isFinite() && it > 0f } ?: return null
        return aspect to (player.get("video-params/rotate")?.toIntOrNull() ?: 0)
    }
    override fun pictureAspect(): Float? = if (stopped.get()) null
        else runCatching { mpv?.let(::pictureShape)?.let { (aspect, rotate) -> desktopDisplayAspect(aspect, rotate) } }.getOrNull()
    override fun frameRate(): Float? {
        if (stopped.get()) return null
        val player = mpv ?: return null
        return runCatching {
            filmRate(player.get("container-fps")?.toFloatOrNull(), player.get("estimated-vf-fps")?.toFloatOrNull())
        }.getOrNull()
    }
    override fun pictureSample(width: Int, height: Int): app.pictureshow.core.playback.LumaFrame? {
        if (stopped.get()) return null
        val player = mpv ?: return null
        return runCatching {
            val rotate = player.get("video-params/rotate")?.toIntOrNull() ?: 0
            // mpv's frame copy is the stored frame: copy it at its own shape, then turn it as it is shown.
            val sideways = Math.floorMod(rotate, 180) == 90
            player.screenshotLuma(if (sideways) height else width, if (sideways) width else height)?.let { rotateLuma(it, rotate) }
        }.getOrNull()
    }
    override fun picturePlaying(): Double? {
        if (stopped.get()) return null
        val player = mpv ?: return null
        return runCatching {
            if (player.get("pause") != "no" || player.get("paused-for-cache") == "yes" || player.get("core-idle") == "yes") null
            else player.get("time-pos")?.toDoubleOrNull()
        }.getOrNull()
    }
    // The zoom's property writes run on their own thread, latest first: an mpv call can wait behind a frame copy, and
    // the page's animation must never wait with it.
    private val zoomTarget = AtomicReference(Triple<PictureBand?, Float, Boolean>(null, 0f, false))
    private val zoomQueued = AtomicBoolean(false)
    private val zoomWriter = Executors.newSingleThreadExecutor { r -> Thread(r, "pictureshow-picture-zoom").apply { isDaemon = true } }
    private val linuxLayout = AtomicReference(0 to 0)
    private val zoomWrites = DesktopPictureZoomWriter(
        set = { name, value -> mpv?.set(name, value) ?: error("no player") },
        awaitCrop = { crop -> awaitCropShown(crop) })
    /**
     * Waits (up to a second) until mpv's output carries [crop] ("" for none): its `video-out-params/crop-h` is the
     * crop's height, or the stored height with none. Paused, a crop that hasn't reached the output after 250 ms gets
     * one redraw of the current frame (a zero seek).
     */
    private fun awaitCropShown(crop: String) {
        val player = mpv ?: return
        val expected = if (crop.isEmpty()) player.get("video-params/h") else crop.substringAfter('x').substringBefore('+')
        val start = System.nanoTime()
        var refreshed = false
        while (!stopped.get() && System.nanoTime() - start < 1_000_000_000L) {
            if (player.get("video-out-params/crop-h") == expected) return
            if (!refreshed && System.nanoTime() - start > 250_000_000L && player.get("pause") == "yes") {
                refreshed = true
                runCatching { player.command("seek", "0", "relative+exact") }
            }
            Thread.sleep(1)
        }
    }
    /** What the last complete write was placed for: the picture's shape and stored size, and whether subtitles show. */
    @Volatile private var zoomPlacedFor: List<Any?>? = null
    @Volatile private var zoomFailureLogged = 0L
    override fun pictureZoom(band: PictureBand?, progress: Float, zoomed: Boolean) {
        zoomTarget.set(Triple(band, progress, zoomed))
        // A wanted placement stays pending until it is on screen (a write refused, or mpv had no picture yet); the
        // report loop retries it.
        zoomWrites.pending = true
        reapplyPictureZoom()
    }
    /** The inputs a placement depends on besides the target: shape, rotation, stored size, a subtitle track on. */
    private fun zoomInputs(player: Mpv): List<Any?>? {
        val (aspect, rotate) = pictureShape(player) ?: return null
        val w = player.get("video-params/w")?.toIntOrNull() ?: return null
        val h = player.get("video-params/h")?.toIntOrNull() ?: return null
        val subtitles = player.get("sid").let { it != null && it != "no" && it != "" }
        return listOf(aspect, rotate, w, h, subtitles)
    }
    private fun reapplyPictureZoom() {
        if (stopped.get() || !zoomQueued.compareAndSet(false, true)) return
        runCatching { zoomWriter.execute {
            zoomQueued.set(false)
            if (stopped.get()) return@execute
            val player = mpv ?: return@execute
            val (band, progress, zoomed) = zoomTarget.get()
            val placed = runCatching {
                val inputs = zoomInputs(player) ?: return@runCatching false
                val (aspect, rotate, w, h, subtitles) = inputs
                val shown = desktopDisplayAspect(aspect as Float, rotate as Int)
                val (cw, ch) = if (Platform.isLinux()) {
                    val (lw, lh) = linuxLayout.get()
                    lw.toFloat() to lh.toFloat()
                } else {
                    // The window's own size (set before this runs on a resize); mpv's osd-dimensions lag a frame behind.
                    val size = pixels.get()
                    val (top, bottom) = viewportMargins.get()
                    size.width.toFloat() to size.height * (1f - top.toFloat() - bottom.toFloat())
                }
                if (cw <= 0f || ch <= 0f) return@runCatching false
                // With a subtitle track on, the zoomed picture is one crop (subtitles of every kind stay on it); the
                // smooth zoom and pan only move a picture without subtitles.
                val view = if (subtitles == true) desktopPictureCrop(cw, ch, w as Int, h as Int, rotate, shown, band, zoomed)
                    else desktopPictureView(cw, ch, shown, band, progress)
                if (!zoomWrites.place(view)) return@runCatching false
                zoomPlacedFor = inputs
                true
            }.onFailure { zoomWrites.pending = true }.getOrDefault(false)
            if (!placed) {
                val now = System.nanoTime()
                // Not shown: stderr log.
                if (now - zoomFailureLogged > 10_000_000_000L) { zoomFailureLogged = now; System.err.println("picture zoom placement pending") }
            }
            if (placed && zoomTarget.get() == Triple(band, progress, zoomed)) zoomWrites.pending = false
        } }
    }
    override fun fullscreen(enabled: Boolean) { if (stopped.get()) return; linux?.fullscreen(enabled); surface?.let { layer?.ps_fullscreen(it, if (enabled) 1 else 0) } }
    override fun close() {
        if (!stopped.compareAndSet(false, true)) return
        var linuxReleased = linux == null
        val errors = runDesktopCleanupActions(
            // The player ends only after a subtitle file it is waiting for; without its connection that is at once.
            { if (subtitlesLoading > 0) proxy?.close() },
            { window?.let { w -> onEdt { listener?.let(w::removeComponentListener); listener = null } } },
            { linux?.close(); linux = null; linuxReleased = true },
            {
                val owner = nativeOwner
                if (owner != null) {
                    // One worker owns create -> frames -> finish -> destroy -> player release.
                    // A caller timeout never removes that worker's finally path or frees its mpv.
                    owner.completed.get(35, TimeUnit.SECONDS)
                } else if (linuxReleased) playerRelease.release()
                else error("The Wayland owner is still active; player release remains with that owner")
            },
            { window?.let { w -> onEdt { savedTitle?.let { (w as? java.awt.Frame)?.title = it } } } },
            { render.shutdown() },
            { zoomWriter.shutdown() },
            { proxy?.close(); proxy = null }
        )
        // Not shown: cleanup exception.
        if (errors.isNotEmpty()) throw IllegalStateException("The player could not complete every native cleanup step", errors.first())
    }
    private fun onEdt(block: () -> Unit) { if (SwingUtilities.isEventDispatchThread()) block() else SwingUtilities.invokeAndWait(block) }
}

/** Native receipts borrow mutable bridge storage. Copy under one lock, and drain readers before destruction. */
internal class DesktopNativeReceiptAccess {
    private var closed = false
    @Synchronized fun <T> read(copy: () -> T): T? = if (closed) null else copy()
    @Synchronized fun close(destroy: () -> Unit) {
        if (closed) return
        closed = true
        destroy()
    }
}
/** A handle has one release action even if caller and owning native thread finish together. */
internal class DesktopPlayerRelease(private val releaseHandle: () -> Unit) {
    private val released = AtomicBoolean(false)
    fun release() { if (released.compareAndSet(false, true)) releaseHandle() }
}

/** All native context operations, including deferred teardown, stay on the thread that created it. */
internal class DesktopNativeOwner<T : Any>(
    private val create: () -> T,
    private val frames: (T) -> Unit,
    private val finish: (T) -> Unit,
    private val destroy: (T) -> Unit,
    private val player: DesktopPlayerRelease,
    private val failed: (Throwable) -> Unit = {}
) : Runnable {
    val created = CompletableFuture<T>()
    val completed = CompletableFuture<Unit>()
    private val started = AtomicBoolean(false)
    override fun run() {
        // Not shown: developer invariant.
        check(started.compareAndSet(false, true)) { "A native owner can only run once" }
        var context: T? = null
        var failure: Throwable? = null
        try {
            context = create()
            created.complete(context)
            frames(context)
        } catch (error: Throwable) {
            failure = error
            created.completeExceptionally(error)
            failed(error)
        } finally {
            val target = context
            var contextReleased = target == null
            val cleanup = runDesktopCleanupActions(
                { if (target != null) finish(target) },
                { if (target != null) destroy(target); contextReleased = true },
                { if (contextReleased) player.release() else error("Native context destruction was not confirmed; player retained") }
            )
            val error = failure ?: cleanup.firstOrNull()
            if (error == null) completed.complete(Unit) else completed.completeExceptionally(error)
        }
    }
}

/** Run every resource release; one native failure cannot leave an authenticated HTTP capability alive. */
internal fun runDesktopCleanupActions(vararg actions: () -> Unit): List<Throwable> = buildList {
    actions.forEach { action ->
        try { action() }
        catch (e: Throwable) {
            if (e is VirtualMachineError) throw e
            add(e)
        }
    }
}

private fun Mpv.optionIfInitialized(name: String, value: String) = set(name, value)
