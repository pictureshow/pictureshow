/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.desktop

import app.pictureshow.core.Account
import app.pictureshow.core.AccountSnapshot
import app.pictureshow.core.Server
import app.pictureshow.core.User
import com.sun.net.httpserver.HttpServer
import java.io.IOException
import java.net.InetSocketAddress
import java.net.URI
import java.net.http.HttpRequest
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import okhttp3.OkHttpClient
import okhttp3.Request

/** A stranger's machine at the saved address never sees the sign-in, whichever way it would have gone out. */
class DesktopWhoAnswersTest {
    private val seen = CopyOnWriteArrayList<String>()
    @Volatile private var id = "stranger"
    private val machine = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
        createContext("/") { exchange ->
            seen += exchange.requestURI.toString() + " " + exchange.requestHeaders.getFirst("Authorization").orEmpty()
            val body = """{"Id":"$id"}""".toByteArray()
            exchange.sendResponseHeaders(200, body.size.toLong()); exchange.responseBody.use { it.write(body) }
        }
        start()
    }
    private val address = "http://127.0.0.1:${machine.address.port}"

    @AfterTest fun stop() { DesktopWhoAnswers.saved = { AccountSnapshot() }; DesktopWhoAnswers.signingInOn = { null }; machine.stop(0) }

    @Test fun noWayOutCarriesTheSignInToAStranger() {
        val home = Account(Server("home", "Home", address, "10.11.0"), User("me", "Me"), "secret")
        // A friend's server, saved too, with the same address in the friend's own network.
        val friend = Account(Server("stranger", "Friend", address, "10.11.0"), User("me", "Me"), "friends")
        DesktopWhoAnswers.saved = { AccountSnapshot(accounts = listOf(home, friend)) }
        val http = OkHttpClient.Builder().addInterceptor(DesktopWhoAnswers.interceptor).build()
        fun signed(path: String, token: String = "secret") = Request.Builder().url(address + path).header("Authorization", "MediaBrowser Client=\"x\", Token=\"$token\"").build()
        assertFailsWith<IOException> { http.newCall(signed("/Users/Me")).execute() }
        assertFailsWith<IOException> { http.newCall(Request.Builder().url("$address/Items/1/Images/Primary?ApiKey=secret").build()).execute() }
        assertFailsWith<IOException> { DesktopWhoAnswers.asked("$address/Videos/1/stream", "MediaBrowser Token=\"secret\"") { error("sent") } }
        val ended = java.util.concurrent.CountDownLatch(1)
        OkHttpRemoteSocketFactory().open(address.replaceFirst("http", "ws") + "/socket", "MediaBrowser Token=\"secret\"", object : RemoteSocketEvents {
            override fun opened() = Unit
            override fun message(text: String) = Unit
            override fun closed() = ended.countDown()
        })
        check(ended.await(10, TimeUnit.SECONDS))
        assertEquals(setOf("/System/Info/Public "), seen.toSet())
        http.newCall(signed("/Users/Me", "friends")).execute().close()
        assertEquals(1, seen.count { "friends" in it })
        assertFailsWith<IOException> { http.newCall(signed("/Users/Me")).execute() }
        id = "HOME"
        http.newCall(signed("/Users/Me")).execute().close()
        assertEquals(1, seen.count { "secret" in it })
    }

    /** Signing in on a saved server has no account to go by yet: the password goes by that server. */
    @Test fun noPasswordGoesToAStranger(): Unit = kotlinx.coroutines.runBlocking {
        val home = Server("home", "Home", address, "10.11.0")
        DesktopController(java.nio.file.Files.createTempDirectory("pictureshow-desktop-who-").toFile()).use { c ->
            // Somebody else's server with this address is known here as well; it isn't the one chosen.
            DesktopWhoAnswers.saved = { AccountSnapshot(accounts = listOf(Account(Server("stranger", "Friend", address, "10.11.0"), User("me", "Me"), "friends"))) }
            suspend fun shown(what: (DesktopState) -> Boolean) = kotlinx.coroutines.withTimeout(20_000) { while (!what(c.state.value)) kotlinx.coroutines.delay(20); c.state.value }
            c.addAccountOn(home); shown { it.route == DesktopRoute.SignIn && !it.busy }
            c.signIn("me", "password"); assertEquals(app.pictureshow.core.anotherServerText, shown { !it.busy && it.strangerAt != null }.error)
            assertEquals(0, seen.count { "Authenticate" in it })
            id = "home"
            c.signIn("me", "password"); shown { !it.busy && it.error != null }
            assertEquals(1, seen.count { "AuthenticateByName" in it })
        }
    }

    /** Pause, Delete and leaving a page end a wait for a server that takes the question and says nothing. */
    @Test fun nobodyWaitsForAnAnswerThatIsNoLongerWanted() {
        java.net.ServerSocket(0, 50, java.net.InetAddress.getByName("127.0.0.1")).use { silent ->
            val url = "http://127.0.0.1:${silent.localPort}"
            DesktopWhoAnswers.saved = { AccountSnapshot(accounts = listOf(Account(Server("home", "Home", url, "10.11.0"), User("me", "Me"), "secret"))) }
            fun ends(what: (cancelled: java.util.concurrent.CountDownLatch) -> Unit) {
                val done = java.util.concurrent.CountDownLatch(1)
                kotlin.concurrent.thread(isDaemon = true) { runCatching { what(done) }.onFailure { if (it is IOException) done.countDown() } }
                check(done.await(10, TimeUnit.SECONDS)) { "still waiting" }
            }
            ends { DesktopWhoAnswers.asked("$url/x", "Token=\"secret\"", onCall = { cancel -> kotlin.concurrent.thread { Thread.sleep(300); cancel() } }) { error("sent") } }
            ends {
                val call = OkHttpClient.Builder().addInterceptor(DesktopWhoAnswers.interceptor).build()
                    .newCall(Request.Builder().url("$url/x").header("Authorization", "Token=\"secret\"").build())
                kotlin.concurrent.thread { Thread.sleep(300); call.cancel() }
                call.execute()
            }
        }
    }

    /** Java's client would repeat it by itself, perhaps in another network and without a question. */
    @Test fun aRequestOnADeadConnectionIsRepeatedOnlyByUs() {
        val asked = java.util.concurrent.atomic.AtomicInteger()
        java.net.ServerSocket(0, 50, java.net.InetAddress.getByName("127.0.0.1")).use { server ->
            kotlin.concurrent.thread(isDaemon = true) {
                runCatching {
                    while (true) server.accept().let { line ->
                        kotlin.concurrent.thread(isDaemon = true) {
                            runCatching {
                                val bytes = ByteArray(8192)
                                while (line.getInputStream().read(bytes) > 0) {
                                    // The first request is answered and its connection kept; the second finds it dead.
                                    if (asked.incrementAndGet() == 2) { Thread.sleep(200); line.close() }
                                    else line.getOutputStream().write("HTTP/1.1 200 OK\r\nContent-Length: 2\r\n\r\nok".toByteArray())
                                }
                            }
                        }
                    }
                }
            }
            val url = "http://127.0.0.1:${server.localPort}/x"
            val client = java.net.http.HttpClient.newHttpClient()
            var sent = 0
            repeat(2) {
                DesktopWhoAnswers.asked(url, null) { sent++; client.send(HttpRequest.newBuilder(URI(url)).build(), java.net.http.HttpResponse.BodyHandlers.ofString()) }
            }
            assertEquals(3, asked.get())
            assertEquals(3, sent, "every request that went out was one of ours")
        }
    }
}
