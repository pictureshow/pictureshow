/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import androidx.media3.datasource.DataSourceException
import app.pictureshow.core.Server
import app.pictureshow.core.playback.PlayDecisions
import java.io.BufferedInputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URI
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.Semaphore
import java.util.concurrent.SynchronousQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * PLAY-60: mpv's FFmpeg is built without TLS and never sees the viewer's token. It reads `http://127.0.0.1:<port>/<secret>/...`
 * from this proxy, which forwards the path and query to the server's origin through [client] (the same scoped
 * OkHttp client Media3 uses: TLS, the decision's headers on the server's origin only, ApiKey stripping). The random
 * path secret keeps other apps on the device from borrowing the viewer's sign-in through the open port.
 *
 * The socket binds to 127.0.0.1 only, so nothing off the device can connect. Another app on the device can, so a
 * connection has [REQUEST_LINE_DEADLINE_MS] to prove the secret on its request line before anything else is read, the
 * headers that follow are capped in count, bytes and time, and at most [MAX_WORKERS] proven connections are served at
 * once (mpv opens one or two), so connections without the secret can't take the slots mpv needs.
 */
internal class MpvHttpProxy(private val server: Server, private val client: OkHttpClient) {
    private val socket = ServerSocket(0, BACKLOG, InetAddress.getByName("127.0.0.1"))
    private val secret = ByteArray(SECRET_BYTES).also(SecureRandom()::nextBytes).joinToString("") { "%02x".format(it) }
    private val authorizedSlots = Semaphore(MAX_WORKERS)
    private val workers = ThreadPoolExecutor(0, MAX_WORKERS + MAX_UNPROVEN, 30, TimeUnit.SECONDS, SynchronousQueue()) { runnable ->
        Thread(runnable, "mpv-proxy").apply { isDaemon = true }
    }
    private val closed = AtomicBoolean(false)
    private val origin = URI(server.url.trimEnd('/'))

    init {
        Thread({
            while (!closed.get()) {
                val connection = try {
                    socket.accept()
                } catch (_: IOException) {
                    break
                }
                try {
                    workers.execute { serve(connection) }
                } catch (_: RejectedExecutionException) {
                    runCatching { connection.close() }
                }
            }
        }, "mpv-proxy-accept").apply { isDaemon = true }.start()
    }

    private val arrived = java.util.concurrent.atomic.AtomicLong()

    /** Bytes of picture and sound the server has sent for this title. */
    val received: Long get() = arrived.get()

    /**
     * The newest request for picture or sound was refused or broke off on the server's side. mpv only sees a stream that ended,
     * so without this a lost connection reads as the end of the film (PLAY-20).
     */
    @Volatile
    var cut = false
        private set

    /** The last request for picture or sound got no answer, or a gateway said that the server gave none. mpv only says that nothing loaded. */
    @Volatile var unanswered = false
        private set

    /** That request's line stood, and ended by itself. */
    @Volatile var lineCut = false
        private set

    private val turns = java.util.concurrent.atomic.AtomicLong()

    /** What an older request does after a newer one was made (a seek leaves it behind) says nothing about what plays. */
    private fun outcome(turn: Long, broke: Boolean) = synchronized(turns) {
        if (turn == turns.get()) cut = broke
    }

    /** The loopback URL for a server URL, or null when [url] isn't on the server's origin (never proxied). */
    fun local(url: String): String? {
        val clean = app.pictureshow.core.playback.Redaction.stripApiKey(url)
        if (!PlayDecisions.isSameOrigin(server, clean)) return null
        val uri = URI(clean)
        val query = uri.rawQuery?.let { "?$it" }.orEmpty()
        return "http://127.0.0.1:${socket.localPort}/$secret${uri.rawPath.orEmpty()}$query"
    }

    fun close() {
        if (!closed.compareAndSet(false, true)) return
        runCatching { socket.close() }
        workers.shutdownNow()
    }

    private fun serve(connection: Socket) = connection.use { socket ->
        val input = BufferedInputStream(socket.getInputStream())
        val output = socket.getOutputStream()
        val lineDeadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(REQUEST_LINE_DEADLINE_MS)
        val requestLine = readLine(socket, input, lineDeadline, MAX_LINE) ?: return
        val parts = requestLine.split(' ')
        val method = parts.getOrNull(0).orEmpty()
        val target = parts.getOrNull(1).orEmpty()
        if ((method != "GET" && method != "HEAD") || !authorized(target)) {
            status(output, 404, "Not Found")
            return
        }
        if (!authorizedSlots.tryAcquire()) {
            status(output, 503, "Service Unavailable")
            return
        }
        try {
            forward(socket, input, output, method, target)
        } finally {
            authorizedSlots.release()
        }
    }

    private fun forward(socket: Socket, input: InputStream, output: OutputStream, method: String, target: String) {
        val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(HEADER_DEADLINE_MS)
        val kept = mutableListOf<Pair<String, String>>()
        var headerBytes = 0
        var count = 0
        while (true) {
            val line = readLine(socket, input, deadline, MAX_HEADER_BYTES - headerBytes) ?: return
            if (line.isEmpty()) break
            headerBytes += line.length + 2
            if (++count > MAX_HEADERS) {
                status(output, 431, "Request Header Fields Too Large")
                return
            }
            val name = line.substringBefore(':').trim()
            if (name.equals("Range", true) || name.equals("If-Range", true)) kept += name to line.substringAfter(':').trim()
        }
        socket.soTimeout = READ_TIMEOUT_MS
        val prefix = "/$secret"
        val upstream = "${origin.scheme}://${origin.rawAuthority}${target.removePrefix(prefix)}"
        val request = Request.Builder().url(upstream).apply {
            if (method == "HEAD") head()
            kept.forEach { (name, value) -> header(name, value) }
        }.build()
        val media = method == "GET" && !target.contains("/Subtitles/", ignoreCase = true)
        val film = media && !playlist(target.substringBefore('?'))
        val turn = if (media) synchronized(turns) { turns.incrementAndGet() } else NOT_MEDIA
        val call = client.newCall(request)
        try {
            fromServer(turn) { call.execute() }.use { response ->
                // Asking past the last byte is how a player finds the end.
                if (!response.isSuccessful) outcome(turn, response.code != RANGE_PAST_END)
                if (media) {
                    lineCut = false
                    unanswered = response.code in 502..504
                }
                val head = StringBuilder("HTTP/1.1 ${response.code} ${response.message.ifBlank { "OK" }}\r\n")
                for (name in FORWARDED) response.header(name)?.let { head.append("$name: $it\r\n") }
                head.append("Connection: close\r\n\r\n")
                output.write(head.toString().toByteArray(Charsets.ISO_8859_1))
                if (method != "HEAD") {
                    val body = response.body.byteStream()
                    val buffer = ByteArray(BUFFER_BYTES)
                    while (true) {
                        val read = fromServer(turn) { body.read(buffer) }
                        if (read < 0) break
                        if (film && response.isSuccessful) arrived.addAndGet(read.toLong())
                        if (cut && response.isSuccessful) outcome(turn, false)
                        output.write(buffer, 0, read)
                    }
                }
                output.flush()
            }
        } catch (_: IOException) {
            // mpv closed the connection (a seek or stop) or the server failed; mpv sees the short read and retries.
            call.cancel()
        }
    }

    /** What fails in [block] failed on the server's side; mpv hanging up fails in the writing. */
    private inline fun <T> fromServer(turn: Long, block: () -> T): T = try {
        block()
    } catch (failure: IOException) {
        outcome(turn, true)
        if (turn != NOT_MEDIA) {
            lineCut = lineWasCut(failure)
            unanswered = true
        }
        throw failure
    }

    private fun status(output: OutputStream, code: Int, text: String) {
        output.write("HTTP/1.1 $code $text\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray(Charsets.ISO_8859_1))
        output.flush()
    }

    /** Whether [target] starts with `/<secret>/`, compared in constant time. */
    private fun authorized(target: String): Boolean {
        val expected = "/$secret/".toByteArray(Charsets.ISO_8859_1)
        val given = target.take(expected.size).toByteArray(Charsets.ISO_8859_1)
        return MessageDigest.isEqual(expected, given)
    }

    /** One CRLF line of at most [limit] bytes, or null at end of stream, past the limit or past [deadline]. */
    private fun readLine(socket: Socket, input: InputStream, deadline: Long, limit: Int): String? {
        val line = StringBuilder()
        while (true) {
            val left = TimeUnit.NANOSECONDS.toMillis(deadline - System.nanoTime())
            if (left <= 0) return null
            socket.soTimeout = left.toInt().coerceAtLeast(1)
            val byte = try {
                input.read()
            } catch (_: java.net.SocketTimeoutException) {
                return null
            }
            if (byte < 0) return if (line.isEmpty()) null else line.toString()
            if (byte == '\n'.code) return line.toString().trimEnd('\r')
            if (line.length >= limit) return null
            line.append(byte.toChar())
        }
    }

    private companion object {
        const val BACKLOG = 16
        const val SECRET_BYTES = 16
        const val READ_TIMEOUT_MS = 30_000
        const val BUFFER_BYTES = 64 * 1024
        const val MAX_LINE = 16 * 1024
        const val MAX_HEADERS = 32
        const val MAX_HEADER_BYTES = 8 * 1024
        const val HEADER_DEADLINE_MS = 5_000L
        const val MAX_WORKERS = 8
        const val RANGE_PAST_END = 416
        const val NOT_MEDIA = -1L
        const val MAX_UNPROVEN = 32
        const val REQUEST_LINE_DEADLINE_MS = 500L
        val FORWARDED = listOf("Content-Type", "Content-Length", "Content-Range", "Accept-Ranges", "Last-Modified", "ETag")
    }
}

/**
 * PLAY-02: whether the line stood and broke, not nobody there and not a wait that ran out. Only asked where no answer came, so
 * the first real cause decides; Media3's own wrapper says nothing.
 */
internal fun lineWasCut(failure: Throwable): Boolean {
    val causes = generateSequence(failure) { it.cause }.filter { it is IOException && it !is DataSourceException }.toList()
    val nobody = causes.any { cause ->
        when (cause) {
            is java.net.ConnectException, is java.net.NoRouteToHostException, is java.net.UnknownHostException -> true
            is java.io.InterruptedIOException, is javax.net.ssl.SSLHandshakeException -> true
            is javax.net.ssl.SSLPeerUnverifiedException -> true
            else -> false
        }
    }
    return causes.isNotEmpty() && !nobody
}
