/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.desktop

import app.pictureshow.core.*
import app.pictureshow.core.playback.*
import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import java.net.URI
import kotlin.test.*

class DesktopStartWaitTest {
    private var at = 0L
    private val wait = DesktopStartWait { at }

    @Test fun aSilentServerIsExplainedAndNotBlamedOnTheFile() {
        assertEquals(DesktopStartWait.Step(), wait.poll(ready = false, heard = false, played = false))
        at = 9_500; assertNull(wait.poll(false, false, false).say)
        at = 31_000
        val step = wait.poll(false, false, false)
        assertNull(step.stop, "thirty silent seconds are a disk waking up, not a file that failed")
        assertTrue(requireNotNull(step.say).startsWith("Waiting for the server"))
        at = 45_000; assertTrue(requireNotNull(wait.poll(false, false, false).stop).startsWith("The server hasn't sent any of this title. Try again"))
    }

    @Test fun theFileGetsItsThirtySecondsFromTheFirstByte() {
        wait.poll(false, false, false)
        at = 40_000; assertEquals(DesktopStartWait.Step(), wait.poll(false, true, false))
        at = 69_000; assertNull(wait.poll(false, true, false).stop)
        at = 70_000; assertTrue(requireNotNull(wait.poll(false, true, false).stop).startsWith("The video did not start"))
    }

    @Test fun aTitleThePlayerCannotOpenIsSaidAtOnce() {
        wait.poll(false, true, false)
        at = 1_000; assertTrue(requireNotNull(wait.poll(false, true, false, gaveUp = true).stop).startsWith("The video did not start"))
    }

    @Test fun aPictureEndsTheWaitAndALaterStallCountsFromItsOwnStart() {
        wait.poll(false, true, false)
        at = 29_000; assertEquals(DesktopStartWait.Step(), wait.poll(true, true, true))
        at = 90_000; assertNull(wait.poll(false, true, true).stop)
        at = 120_000; assertTrue(requireNotNull(wait.poll(false, true, true).stop).startsWith("The video stopped loading"))
    }

    /** To the player a lost connection and the end of a film look the same; only the relay can tell, and only of the title itself. */
    @Test fun aServerThatBreaksOffIsNotTheEndOfTheTitle() {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.executor = java.util.concurrent.Executors.newCachedThreadPool { Thread(it).apply { isDaemon = true } }
        val asked = java.util.concurrent.CountDownLatch(1); val answer = java.util.concurrent.CountDownLatch(1)
        server.createContext("/") { x ->
            when {
                "/slow" in x.requestURI.path -> { asked.countDown(); answer.await(); x.sendResponseHeaders(200, 5); x.responseBody.write("hello".toByteArray()) }
                "/whole" in x.requestURI.path -> { x.sendResponseHeaders(200, 5); x.responseBody.write("hello".toByteArray()) }
                "/past" in x.requestURI.path -> x.sendResponseHeaders(416, -1)
                "/drop" in x.requestURI.path -> Unit
                "/half" in x.requestURI.path -> { x.sendResponseHeaders(200, 5_000_000); x.responseBody.write(ByteArray(200_000)); x.responseBody.flush() }
                else -> x.sendResponseHeaders(503, -1)
            }
            x.close()
        }
        server.start()
        try {
            val base = "http://127.0.0.1:${server.address.port}"
            val account = Account(Server("s", "Demo", base, "12.4.0"), User("u", "Viewer"), "secret")
            val decision = PlayDecision("movie", MediaSourceInfo(id = "source"), PlayMethod.DirectPlay, "$base/whole", emptyMap(), "session")
            DesktopMediaProxy(account, decision).use { proxy ->
                fun ask(path: String) { runCatching { java.net.URI(proxy.url("$base/$path")).toURL().openStream().use { it.readBytes() } } }
                ask("whole"); assertFalse(proxy.cut)
                ask("half"); assertTrue(proxy.cut, "it stopped in the middle")
                ask("whole"); assertFalse(proxy.cut, "it came back")
                ask("past"); assertFalse(proxy.cut, "past the last byte is the end")
                ask("Subtitles/1"); assertFalse(proxy.cut, "a subtitle isn't the film")
                val older = kotlin.concurrent.thread { ask("slow") }
                asked.await()
                ask("gone"); assertTrue(proxy.cut)
                answer.countDown(); older.join()
                assertTrue(proxy.cut, "an answer to what was asked before says nothing about now")
                assertFalse(proxy.lineBroke, "a proxy said that the server is away")
                ask("drop"); assertTrue(proxy.cut && proxy.lineBroke, "taken, and hung up without a word")
                ask("whole"); assertFalse(proxy.lineBroke)
                server.stop(0)
                ask("whole"); assertTrue(proxy.cut); assertFalse(proxy.lineBroke, "nobody is there")
            }
        } finally { server.stop(0) }
    }

    /** PLAY-66: a router that goes away says nothing, and a player that waits on it would wait for good. */
    @Test fun aStreamThatFallsSilentIsLetGoOf() {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val over = java.util.concurrent.CountDownLatch(1)
        server.executor = java.util.concurrent.Executors.newCachedThreadPool { Thread(it).apply { isDaemon = true } }
        server.createContext("/") { x -> x.sendResponseHeaders(200, 5_000_000); x.responseBody.write(ByteArray(100_000)); x.responseBody.flush(); over.await(); x.close() }
        server.start()
        try {
            val base = "http://127.0.0.1:${server.address.port}"
            val decision = PlayDecision("movie", MediaSourceInfo(id = "source"), PlayMethod.DirectPlay, "$base/film", emptyMap(), "session")
            DesktopMediaProxy(Account(Server("s", "Demo", base, "12.4.0"), User("u", "Viewer"), "secret"), decision, silentBodyMs = 400).use { proxy ->
                val began = System.nanoTime()
                val got = runCatching { URI(proxy.url()).toURL().openStream().use { it.readBytes() } }
                assertTrue(got.isFailure || got.getOrThrow().size < 5_000_000)
                assertTrue((System.nanoTime() - began) / 1_000_000 < 5_000); assertTrue(proxy.cut); assertFalse(proxy.lineBroke)
            }
        } finally { over.countDown(); server.stop(0) }
    }

    /** A player that misses one piece of a conversion plays the next one, and the viewer has lost the minute between. */
    @Test fun afterALostPieceNoLaterOneIsPlayed() {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") { x -> if ("/2" in x.requestURI.path) x.sendResponseHeaders(503, -1) else { x.sendResponseHeaders(200, 5); x.responseBody.write("hello".toByteArray()) }; x.close() }
        server.start()
        try {
            val base = "http://127.0.0.1:${server.address.port}"
            val decision = PlayDecision("movie", MediaSourceInfo(id = "source"), PlayMethod.Transcode, "$base/main", emptyMap(), "session")
            DesktopMediaProxy(Account(Server("s", "Demo", base, "12.4.0"), User("u", "Viewer"), "secret"), decision).use { proxy ->
                fun ask(path: String) = runCatching { URI(proxy.url("$base/$path")).toURL().readText() }.getOrNull()
                assertEquals("hello", ask("1")); assertNull(ask("2")); assertNull(ask("3")); assertTrue(proxy.cut)
                assertEquals("hello", ask("Subtitles/1"))
            }
        } finally { server.stop(0) }
    }

    /** A subtitle file sits on another disk and answers at once; only the title's own bytes start its clock. */
    @Test fun onlyTheTitlesOwnBytesCountAsAnAnswer() {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") { it.sendResponseHeaders(200, 5); it.responseBody.write("hello".toByteArray()); it.close() }
        server.start()
        try {
            val base = "http://127.0.0.1:${server.address.port}"
            val account = Account(Server("s", "Demo", base, "12.4.0"), User("u", "Viewer"), "secret")
            val decision = PlayDecision("movie", MediaSourceInfo(id = "source"), PlayMethod.DirectPlay, "$base/Videos/movie/stream", emptyMap(), "session")
            DesktopMediaProxy(account, decision).use { proxy ->
                fun read(url: String) = URI(proxy.url(url)).toURL().readText()
                assertEquals("hello", read("$base/Videos/movie/source/Subtitles/2/0/Stream.srt"))
                assertFalse(proxy.heard)
                assertEquals("hello", read(decision.url), "the first byte still reaches the player")
                assertTrue(proxy.heard)
            }
        } finally { server.stop(0) }
    }
}
