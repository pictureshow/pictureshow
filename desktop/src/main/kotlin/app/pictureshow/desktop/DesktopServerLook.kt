/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.desktop

import app.pictureshow.core.Server
import app.pictureshow.core.ServerReach
import app.pictureshow.core.WhoAnswers
import app.pictureshow.core.serverReach
import java.io.InterruptedIOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Call
import okhttp3.Connection
import okhttp3.ConnectionPool
import okhttp3.EventListener
import okhttp3.OkHttpClient
import okhttp3.Request

// Not shown: core tells the devices apart by it.
internal const val THIS_COMPUTER = "this computer"

/** One small question over a connection of its own: one kept from before can look open long after the server is gone. */
internal object DesktopServerLook {
    private val client: OkHttpClient by lazy {
        OkHttpClient.Builder().connectionPool(ConnectionPool(0, 1, TimeUnit.SECONDS)).connectTimeout(3, TimeUnit.SECONDS)
            .readTimeout(5, TimeUnit.SECONDS).callTimeout(8, TimeUnit.SECONDS).followRedirects(false).build()
    }

    private class Connected : EventListener() {
        @Volatile var connected = false
        override fun connectionAcquired(call: Call, connection: Connection) { connected = true }
    }

    suspend fun look(server: Server): ServerReach = when (withTimeoutOrNull(8_000) { DesktopWhoAnswers.gate.check(server.url, setOf(server.id)) }) {
        // The line is open and nothing comes: slow, not gone.
        null -> ServerReach.Answers
        WhoAnswers.Verdict.Another -> ServerReach.Another
        WhoAnswers.Verdict.Unreachable -> serverReach(false, null, desktopNetworkState() != OfflineNetwork.none)
        WhoAnswers.Verdict.Go -> ping(server)
    }

    private suspend fun ping(server: Server): ServerReach = runInterruptible(Dispatchers.IO) {
        val seen = Connected()
        val answer = runCatching {
            val question = Request.Builder().url(server.url.trimEnd('/') + "/System/Ping").build()
            client.newBuilder().eventListener(seen).build().newCall(question).execute().use { it.code }
        }
        // Still open when the time was up is a slow server; one that takes the connection and drops it is none.
        val open = answer.isSuccess || seen.connected && answer.exceptionOrNull() is InterruptedIOException
        serverReach(open, answer.getOrNull(), desktopNetworkState() != OfflineNetwork.none)
    }
}
