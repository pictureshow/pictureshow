/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import app.pictureshow.core.Server
import java.net.HttpURLConnection
import java.net.Socket
import java.net.URL
import java.util.concurrent.TimeUnit
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import org.junit.After
import org.junit.Before
import org.junit.Test

/** PLAY-60: mpv reads the server only through this loopback proxy, which must not leak the sign-in to other apps. */
class MpvHttpProxyTest {
    private val upstream = MockWebServer()
    private lateinit var proxy: MpvHttpProxy

    @Before
    fun start() {
        upstream.start()
        val server = Server("s", "Home", upstream.url("/").toString().trimEnd('/'), "10.11.0")
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            chain.proceed(chain.request().newBuilder().header("Authorization", "MediaBrowser Token=\"secret\"").build())
        }.build()
        proxy = MpvHttpProxy(server, client)
    }

    @After
    fun stop() {
        proxy.close()
        upstream.shutdown()
    }

    @Test
    fun forwardsPathQueryAndRangeAndStripsApiKey() {
        upstream.enqueue(MockResponse().setResponseCode(206).setHeader("Content-Range", "bytes 10-13/100").setBody("abcd"))
        val local = requireNotNull(proxy.local(upstream.url("/Videos/1/stream.mkv?Static=true&ApiKey=leak").toString()))
        assertTrue(local.startsWith("http://127.0.0.1:"))
        assertTrue("ApiKey" !in local)
        val connection = URL(local).openConnection() as HttpURLConnection
        connection.setRequestProperty("Range", "bytes=10-13")
        assertEquals(206, connection.responseCode)
        assertEquals("bytes 10-13/100", connection.getHeaderField("Content-Range"))
        assertEquals("abcd", connection.inputStream.readBytes().decodeToString())
        val recorded = upstream.takeRequest()
        assertEquals("/Videos/1/stream.mkv?Static=true", recorded.path)
        assertEquals("bytes=10-13", recorded.getHeader("Range"))
        assertEquals("MediaBrowser Token=\"secret\"", recorded.getHeader("Authorization"))
    }

    /** mpv reads a broken stream as a finished one, so the proxy has to say which it was. */
    @Test
    fun remembersThatTheServersSideBrokeOff() {
        fun read(path: String): Result<ByteArray> = runCatching {
            val connection = URL(requireNotNull(proxy.local(upstream.url(path).toString()))).openConnection() as HttpURLConnection
            (if (connection.responseCode < 400) connection.inputStream else connection.errorStream)?.readBytes() ?: ByteArray(0)
        }
        fun whole() = MockResponse().setBody("film")
        val broken = MockResponse().setBody("x".repeat(200_000)).setSocketPolicy(SocketPolicy.DISCONNECT_DURING_RESPONSE_BODY)
        upstream.enqueue(whole())
        read("/Videos/1/stream")
        assertFalse(proxy.cut)
        upstream.enqueue(broken)
        read("/Videos/1/stream")
        assertTrue(proxy.cut)
        upstream.enqueue(MockResponse())
        (URL(requireNotNull(proxy.local(upstream.url("/Videos/1/stream").toString()))).openConnection() as HttpURLConnection).run {
            requestMethod = "HEAD"
            assertEquals(200, responseCode)
        }
        assertTrue(proxy.cut, "Being there is not sending the film")
        upstream.enqueue(whole())
        read("/Videos/1/stream")
        assertFalse(proxy.cut, "The stream came back")
        upstream.enqueue(MockResponse().setResponseCode(502))
        read("/Videos/1/stream")
        assertTrue(proxy.cut, "A server that is restarting")
        upstream.enqueue(MockResponse().setResponseCode(416))
        read("/Videos/1/stream")
        assertFalse(proxy.cut, "Asked past the last byte")
        upstream.enqueue(MockResponse().setResponseCode(404))
        read("/Videos/1/Subtitles/2/Stream.srt")
        assertFalse(proxy.cut, "A subtitle file says nothing about the film")
        upstream.shutdown()
        read("/Videos/1/stream")
        assertTrue(proxy.cut, "Nobody answers")
    }

    /** A line that stood and ended is asked for again and then converted; nobody there never is (PLAY-02). */
    @Test
    fun aLineThatWasCutIsNotAServerThatIsGone() {
        fun read() = runCatching {
            val local = requireNotNull(proxy.local(upstream.url("/Videos/1/stream").toString()))
            (URL(local).openConnection() as HttpURLConnection).responseCode
        }
        repeat(4) { upstream.enqueue(MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AFTER_REQUEST)) }
        read()
        assertTrue(proxy.unanswered)
        assertTrue(proxy.lineCut)
        assertFalse(lineWasCut(java.net.SocketTimeoutException("timeout")))
        val refused = java.net.ConnectException("refused").apply { initCause(java.io.IOException("errno")) }
        assertFalse(lineWasCut(java.io.IOException(refused)))
        assertFalse(lineWasCut(IllegalStateException()))
    }

    /** mpv only says that nothing loaded; whether the server was silent decides if it is asked again (PLAY-02). */
    @Test
    fun aGatewaysErrorPageAndAPlaylistAreNotFilm() {
        fun read(path: String) = runCatching {
            val connection = URL(requireNotNull(proxy.local(upstream.url(path).toString()))).openConnection() as HttpURLConnection
            (if (connection.responseCode < 400) connection.inputStream else connection.errorStream)?.readBytes()
        }
        upstream.enqueue(MockResponse().setResponseCode(502).setBody("Bad gateway"))
        read("/Videos/1/stream")
        assertTrue(proxy.unanswered)
        assertEquals(0L, proxy.received)
        upstream.enqueue(MockResponse().setResponseCode(404).setBody("Not found"))
        read("/Videos/1/stream")
        assertFalse(proxy.unanswered, "It did answer")
        upstream.enqueue(MockResponse().setBody("#EXTM3U"))
        read("/videos/1/main.m3u8?a=b")
        assertEquals(0L, proxy.received)
        upstream.enqueue(MockResponse().setBody("film"))
        read("/Videos/1/stream")
        assertEquals(4L, proxy.received)
    }

    /** A seek leaves the old request behind; it may break off long after the new one brought the rest of the film. */
    @Test
    fun aRequestLeftBehindSaysNothingAboutWhatPlays() {
        val local = URL(requireNotNull(proxy.local(upstream.url("/Videos/1/stream").toString())))
        upstream.enqueue(
            MockResponse().setBody("x".repeat(200_000)).throttleBody(25_000, 300, TimeUnit.MILLISECONDS)
                .setSocketPolicy(SocketPolicy.DISCONNECT_DURING_RESPONSE_BODY)
        )
        var old: Result<ByteArray>? = null
        val reader = Thread { old = runCatching { local.openStream().readBytes() } }.apply { start() }
        upstream.takeRequest()
        upstream.enqueue(MockResponse().setBody("the rest"))
        assertEquals("the rest", local.openStream().readBytes().decodeToString())
        reader.join()
        // Java's client reports a body that broke off as an error or as a short one.
        assertTrue(requireNotNull(old).getOrDefault(ByteArray(0)).size < 200_000, "The old request broke off")
        assertFalse(proxy.cut)
    }

    @Test
    fun refusesRequestsWithoutTheSecretAndOtherOrigins() {
        val local = requireNotNull(proxy.local(upstream.url("/Videos/1/stream").toString()))
        val port = URL(local).port
        val guessed = URL("http://127.0.0.1:$port/Videos/1/stream").openConnection() as HttpURLConnection
        assertEquals(404, guessed.responseCode)
        assertEquals(0, upstream.requestCount)
        assertNull(proxy.local("https://elsewhere.example/Videos/1/stream"))
    }

    private fun port() = URL(requireNotNull(proxy.local(upstream.url("/Videos/1/stream").toString()))).port

    private fun secretPath() = URL(requireNotNull(proxy.local(upstream.url("/Videos/1/stream").toString()))).path

    /** The first response line, or null when the proxy closed the connection without answering. */
    private fun statusLine(socket: Socket): String? = socket.getInputStream().bufferedReader(Charsets.ISO_8859_1).readLine()

    @Test
    fun aWrongSecretIsRefusedOnItsRequestLineBeforeAnyHeaderArrives() {
        Socket("127.0.0.1", port()).use { socket ->
            socket.soTimeout = 2_000
            // Headers never finish: an answer can only come from checking the request line alone.
            socket.getOutputStream().apply {
                write("GET /Videos/1/stream HTTP/1.1\r\nHost: x\r\n".toByteArray())
                flush()
            }
            assertEquals("HTTP/1.1 404 Not Found", statusLine(socket))
        }
        assertEquals(0, upstream.requestCount)
    }

    @Test
    fun endlessHeadersAreCutOffWithoutReachingTheServer() {
        Socket("127.0.0.1", port()).use { socket ->
            socket.soTimeout = 3_000
            val out = socket.getOutputStream()
            out.write("GET ${secretPath()} HTTP/1.1\r\n".toByteArray())
            val answer = runCatching {
                repeat(10_000) { out.write("X-Filler-$it: ${"a".repeat(64)}\r\n".toByteArray()) }
                out.flush()
                statusLine(socket)
            }.getOrNull()
            assertTrue(answer == null || answer.startsWith("HTTP/1.1 431"), "got $answer")
        }
        assertEquals(0, upstream.requestCount)
    }

    @Test
    fun aClientThatStopsMidHeadersIsDroppedAtTheDeadline() {
        Socket("127.0.0.1", port()).use { socket ->
            socket.soTimeout = 10_000
            socket.getOutputStream().apply {
                write("GET ${secretPath()} HTTP/1.1\r\nRange: bytes=0-\r\n".toByteArray())
                flush()
            }
            val started = System.nanoTime()
            assertNull(statusLine(socket))
            val waitedMs = (System.nanoTime() - started) / 1_000_000
            assertTrue(waitedMs in 3_000..8_000, "dropped after ${waitedMs}ms")
        }
        assertEquals(0, upstream.requestCount)
    }

    @Test
    fun connectionsWithoutTheSecretCannotTakeTheSlotsMpvNeeds() {
        // More silent connections than the proven-connection cap: none of them may block a real request.
        val held = (1..12).map { Socket("127.0.0.1", port()).apply { getOutputStream().write("GET ".toByteArray()) } }
        try {
            upstream.enqueue(MockResponse().setBody("ok"))
            val connection = URL(
                requireNotNull(proxy.local(upstream.url("/Videos/1/stream").toString()))
            ).openConnection() as HttpURLConnection
            connection.readTimeout = 2_000
            assertEquals(200, connection.responseCode)
            assertEquals("ok", connection.inputStream.readBytes().decodeToString())
        } finally {
            held.forEach(Socket::close)
        }
    }

    @Test
    fun aSilentConnectionIsDroppedWithinTheRequestLineDeadline() {
        Socket("127.0.0.1", port()).use { socket ->
            socket.soTimeout = 5_000
            socket.getOutputStream().apply {
                write("GET /".toByteArray())
                flush()
            }
            val started = System.nanoTime()
            assertNull(statusLine(socket))
            assertTrue((System.nanoTime() - started) / 1_000_000 < 2_000)
        }
    }
}
