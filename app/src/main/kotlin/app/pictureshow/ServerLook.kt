/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import android.content.Context
import android.net.ConnectivityManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import app.pictureshow.core.Server
import app.pictureshow.core.ServerReach
import app.pictureshow.core.homeReachRetryMillis
import app.pictureshow.core.serverReach
import java.io.InterruptedIOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runInterruptible
import okhttp3.Call
import okhttp3.Connection
import okhttp3.ConnectionPool
import okhttp3.EventListener
import okhttp3.OkHttpClient
import okhttp3.Request

/** One small question over a connection of its own: one kept from before can look open long after the server is gone. */
internal object ServerLook {
    private val client: OkHttpClient by lazy {
        PlaybackMedia.createPlaybackHttpClient().newBuilder()
            .connectionPool(ConnectionPool(0, 1, TimeUnit.SECONDS))
            .connectTimeout(3, TimeUnit.SECONDS)
            .readTimeout(5, TimeUnit.SECONDS)
            .callTimeout(8, TimeUnit.SECONDS)
            .followRedirects(false)
            .build()
    }

    private class Connected : EventListener() {
        @Volatile var connected = false
        override fun connectionAcquired(call: Call, connection: Connection) {
            connected = true
        }
    }

    suspend fun look(context: Context, server: Server): ServerReach = runInterruptible(Dispatchers.IO) {
        val seen = Connected()
        val answer = runCatching {
            val question = Request.Builder().url(server.url.trimEnd('/') + "/System/Ping").build()
            client.newBuilder().eventListener(seen).build().newCall(question).execute().use { it.code }
        }
        // Still open when the time was up is a slow server; one that takes the connection and drops it is none.
        val open = answer.isSuccess || (seen.connected && answer.exceptionOrNull() is InterruptedIOException)
        val connectivity = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        serverReach(open, answer.getOrNull(), connectivity == null || connectivity.activeNetwork != null)
    }
}

/** HOME-09: why the page in front can't be read, while it can't. Null until the first look is in. */
@Composable
internal fun rememberServerReach(unreachable: Boolean, server: Server): ServerReach? {
    val context = LocalContext.current
    val lifecycle by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    val front = lifecycle.isAtLeast(Lifecycle.State.STARTED) && !TvScreensaver.active
    var reach by remember(server) { mutableStateOf<ServerReach?>(null) }
    var returned by remember(server) { mutableStateOf(false) }
    LaunchedEffect(unreachable, front, server) {
        var looks = 0
        while (unreachable && front) {
            val now = ServerLook.look(context, server)
            // Back after being away: Home is about to be read again. It is slow only if that read can't be had either.
            val back = now == ServerReach.Answers && reach?.lost == true && !returned
            returned = back
            if (!back) reach = now
            delay(homeReachRetryMillis(looks++))
        }
    }
    return reach.takeIf { unreachable }
}

/** "this TV", "this phone" or "this tablet", for the middle of a sentence. */
@Composable
internal fun thisDevice(touch: Boolean): String =
    if (touch) touchDeviceNoun(LocalConfiguration.current.smallestScreenWidthDp) else CONVERSION_NOTICE_DEVICE
