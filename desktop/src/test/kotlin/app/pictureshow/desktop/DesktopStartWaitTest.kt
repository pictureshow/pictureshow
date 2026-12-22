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
