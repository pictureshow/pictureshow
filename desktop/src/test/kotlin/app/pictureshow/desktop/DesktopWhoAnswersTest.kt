/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.desktop

import app.pictureshow.core.Server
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

    @AfterTest fun stop() { DesktopWhoAnswers.gate.know(emptyList()); machine.stop(0) }

    @Test fun noWayOutCarriesTheSignInToAStranger() {
        DesktopWhoAnswers.gate.know(listOf(Server("home", "Home", address, "10.11.0")))
        val http = OkHttpClient.Builder().addInterceptor(DesktopWhoAnswers.interceptor).build()
        fun signed(path: String) = Request.Builder().url(address + path).header("Authorization", "MediaBrowser Client=\"x\", Token=\"secret\"").build()
        assertFailsWith<IOException> { http.newCall(signed("/Users/Me")).execute() }
        assertFailsWith<IOException> { http.newCall(Request.Builder().url("$address/Items/1/Images/Primary?ApiKey=secret").build()).execute() }
        assertFailsWith<IOException> { HttpRequest.newBuilder(URI("$address/Videos/1/stream")).serverHeaders("$address/Videos/1/stream") }
        val ended = java.util.concurrent.CountDownLatch(1)
        OkHttpRemoteSocketFactory().open(address.replaceFirst("http", "ws") + "/socket", "MediaBrowser Token=\"secret\"", object : RemoteSocketEvents {
            override fun opened() = Unit
            override fun message(text: String) = Unit
            override fun closed() = ended.countDown()
        })
        check(ended.await(10, TimeUnit.SECONDS))
        assertEquals(setOf("/System/Info/Public "), seen.toSet())
        id = "HOME"
        http.newCall(signed("/Users/Me")).execute().close()
        assertEquals(1, seen.count { "secret" in it })
    }
}
