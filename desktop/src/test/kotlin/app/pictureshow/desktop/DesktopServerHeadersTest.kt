/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.desktop

import app.pictureshow.core.CustomHeader
import app.pictureshow.core.Server
import java.nio.file.Files
import kotlin.test.*

/** A header sent to the wrong address gives a stranger the way in, and nobody would see it happen. */
class DesktopServerHeadersTest {
    private val pass = listOf(CustomHeader("X-Pass", "open sesame"))

    @Test fun headersGoToTheirOwnSecureAddressAndAreKeptOnlyAfterTheSignIn() {
        val directory = Files.createTempDirectory("headers").toFile()
        val headers = DesktopServerHeaders(directory)
        headers.type("jf.example.com", pass)
        assertEquals(pass, headers.headersFor("https://jf.example.com/System/Info"))
        assertEquals(emptyList(), headers.headersFor("http://jf.example.com/System/Info"))
        assertEquals(emptyList(), headers.headersFor("https://jf.example.com.evil.example/"))
        assertEquals(emptyList(), DesktopServerHeaders(directory).headersFor("https://jf.example.com/"), "nothing is kept before the sign-in")
        headers.signedIn("https://jf.example.com")
        val again = DesktopServerHeaders(directory)
        assertEquals(pass, again.headersFor("wss://jf.example.com/socket"))
        assertFalse(directory.walk().filter { it.isFile }.any { "sesame" in it.readText(Charsets.ISO_8859_1) })
        // Without the key nothing goes to that server, rather than a request its proxy would turn away.
        java.io.File(directory, "server-headers.key").writeBytes(ByteArray(32))
        val locked = DesktopServerHeaders(directory)
        assertTrue(locked.lost("https://jf.example.com"))
        assertFailsWith<ServerHeadersLost> { locked.headersFor("https://jf.example.com/") }
        locked.retain(listOf(Server("s", "Other", "https://other.example", "")))
        assertEquals(emptyList(), locked.headersFor("https://jf.example.com/"))
        directory.deleteRecursively()
    }
}
