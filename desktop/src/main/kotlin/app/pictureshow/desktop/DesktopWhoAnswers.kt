/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.desktop

import app.pictureshow.core.WhoAnswers
import app.pictureshow.core.anotherServerText
import app.pictureshow.core.tr
import java.io.IOException
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.runInterruptible
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.ConnectionPool
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Request

/** The sign-in wasn't sent: its server doesn't answer at this address here. */
internal class NotThatServer(private val another: Boolean) : IOException(if (another) "Another server has this address" else "Nobody known answers at this address") { // Not shown: internal exception.
    val say: String get() = if (another) anotherServerText else tr("Can't reach the server.")
}

/**
 * [WhoAnswers] before every connection of this app that carries a viewer's sign-in. All of them pass [interceptor] (OkHttp) or
 * [pass] (Java's own client); a new way out needs one of the two.
 */
internal object DesktopWhoAnswers {
    private val client by lazy {
        OkHttpClient.Builder().connectionPool(ConnectionPool(0, 1, TimeUnit.SECONDS)).callTimeout(5, TimeUnit.SECONDS)
            .followRedirects(false).followSslRedirects(false).build()
    }
    val gate = WhoAnswers(CoroutineScope(SupervisorJob() + Dispatchers.IO), DesktopNetworkNow::now) { address ->
        runInterruptible {
            client.newCall(Request.Builder().url("$address/System/Info/Public").build()).execute().use { answer ->
                if (!answer.isSuccessful) return@use null
                val text = answer.peekBody(MOST_BYTES).string()
                Json.parseToJsonElement(text).jsonObject["Id"]?.jsonPrimitive?.contentOrNull
            }
        }
    }

    // Used twice in a client: before a connection is made, and again on the finished one, for a network that changed meanwhile. Web
    // sockets only pass the first.
    val interceptor = Interceptor { chain ->
        val request = chain.request()
        if (signed(request.header("Authorization"), request.url.toString())) pass(request.url.toString())
        chain.proceed(request)
    }

    fun signed(authorization: String?, url: String) = authorization != null && TOKEN.containsMatchIn(authorization) || KEY.containsMatchIn(url)

    /** Returns once the sign-in may go to [url]. Not for the window's own thread: it may wait for an answer. */
    fun pass(url: String) {
        if (!url.startsWith("http:", ignoreCase = true) && !url.startsWith("ws:", ignoreCase = true)) return
        val verdict = runBlocking { gate.check(url) }
        if (verdict != WhoAnswers.Verdict.Go) throw NotThatServer(verdict == WhoAnswers.Verdict.Another)
    }

    private const val MOST_BYTES = 65_536L
    private val TOKEN = Regex("Token=\"[^\"]+\"", RegexOption.IGNORE_CASE)
    private val KEY = Regex("[?&](ApiKey|api_key)=[^&]", RegexOption.IGNORE_CASE)
}

/**
 * Which network this computer is on. Java has no word from the system about it, so the addresses are looked at once a second, and a
 * pause in the looking (the computer slept) counts as a change. The address the way out has is read at each request, which is quicker
 * than the next look.
 */
internal object DesktopNetworkNow {
    @Volatile private var changes = 0
    private var last: Any? = null
    private var lookedAt = 0L
    private val started by lazy {
        look()
        Executors.newSingleThreadScheduledExecutor { r -> Thread(r, "desktop-network").apply { isDaemon = true } }
            .scheduleWithFixedDelay({ runCatching { look() } }, 1, 1, TimeUnit.SECONDS)
    }

    fun now(): Any {
        started
        return changes to wayOut()
    }

    @Synchronized private fun look() {
        val now = NetworkInterface.networkInterfaces().filter { it.isUp && !it.isLoopback }.toList()
            .flatMap { nic -> nic.interfaceAddresses.map { it.address }.filter { !it.isLinkLocalAddress && it.address.size == 4 }.map { nic.name to it.hostAddress } }.toSet()
        // The clock on the wall goes on while a computer sleeps.
        val at = System.currentTimeMillis()
        if (last != null && (now != last || at - lookedAt > SLEPT_MS)) changes++
        last = now; lookedAt = at
    }

    /** Nothing is sent for it. */
    private fun wayOut(): String? = runCatching {
        DatagramSocket().use { it.connect(InetSocketAddress(InetAddress.getByAddress(byteArrayOf(9, 9, 9, 9)), 53)); it.localAddress.hostAddress }
    }.getOrNull()

    private const val SLEPT_MS = 10_000L
}
