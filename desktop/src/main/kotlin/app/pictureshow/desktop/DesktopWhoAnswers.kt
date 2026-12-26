/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.desktop

import app.pictureshow.core.AccountSnapshot
import app.pictureshow.core.ClientError
import app.pictureshow.core.ErrorKind
import app.pictureshow.core.JellyfinService
import app.pictureshow.core.PendingQuickConnect
import app.pictureshow.core.QuickConnectState
import app.pictureshow.core.Server
import app.pictureshow.core.ServerReach
import app.pictureshow.core.WhoAnswers
import app.pictureshow.core.anotherServerText
import java.io.IOException
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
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
internal class NotThatServer(another: Boolean) : IOException(if (another) "Another server has this address" else "Nobody known answers at this address") // Not shown: internal exception.

/**
 * [WhoAnswers] before every connection of this app that carries a viewer's sign-in. All of them go through [interceptor] (OkHttp) or
 * [asked] (Java's own client); a new way out needs one of the two.
 */
internal object DesktopWhoAnswers {
    // Java's client repeats a request by itself when its connection turns out dead, the sign-in with it, by then perhaps in another
    // network. [asked] does that instead. The limit counts the first try too, and is read with the first request.
    init { System.setProperty("jdk.httpclient.redirects.retrylimit", "1") }

    private val client by lazy {
        // As long as a request may take: a server that has just woken is slow, not gone.
        OkHttpClient.Builder().connectionPool(ConnectionPool(0, 1, TimeUnit.SECONDS)).connectTimeout(5, TimeUnit.SECONDS)
            .callTimeout(30, TimeUnit.SECONDS).readTimeout(30, TimeUnit.SECONDS).followRedirects(false).followSslRedirects(false).build()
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

    /** The saved accounts, read at each request, so that none can go before they are known here. */
    @Volatile var saved: () -> AccountSnapshot = { AccountSnapshot() }

    /** The server somebody is signing in on right now: a password or a Quick Connect secret has no account yet, so it goes by this one. */
    @Volatile var signingInOn: () -> Server? = { null }

    /** What downloads and casting signed in with for themselves, and the servers connected to since the start. */
    private val own = ConcurrentHashMap<String, Server>()
    private val met = ConcurrentHashMap.newKeySet<Server>()

    fun belongs(token: String, server: Server) { if (token.isNotBlank()) own[token] = server }

    suspend fun connected(server: Server, network: Any) {
        met += server
        gate.saw(server.url, server.id, network)
    }

    // Used twice in a client: before a connection is made, and again on each finished one, for a network that changed meanwhile and for
    // OkHttp's own repeats. Web sockets only pass the first, so they are never repeated.
    val interceptor = Interceptor { chain ->
        val request = chain.request()
        pass(request.url.toString(), request.header("Authorization"), ended = chain.call()::isCanceled)
        chain.proceed(request)
    }

    /**
     * Returns once the sign-in in [authorization] or in [url] may go there. Not for the window's own thread: it may wait for an answer,
     * though no longer than somebody wants it: until [ended], or until what [onCall] was given is called.
     */
    fun pass(url: String, authorization: String?, onCall: (cancel: () -> Unit) -> Unit = {}, ended: () -> Boolean = { false }) {
        val at = gate.plain(url) ?: return
        val token = authorization?.let { TOKEN.find(it)?.groupValues?.get(1) } ?: KEY.find(url)?.groupValues?.get(1)
        if (token == null && !SIGNS_IN.containsMatchIn(url)) return
        val verdict = try {
            runBlocking {
                val waiting = coroutineContext.job
                onCall { waiting.cancel() }
                val watch = launch { while (!ended()) delay(ENDED_LOOK_MS); waiting.cancel() }
                verdict(at, token).also { watch.cancel() }
            }
        // Not shown: internal exception.
        } catch (_: CancellationException) { throw IOException("cancelled") }
        if (verdict != WhoAnswers.Verdict.Go) throw NotThatServer(verdict == WhoAnswers.Verdict.Another)
    }

    /** Asks [server] who it is before the sign-in's own time begins to run, so that one that has just woken gets both. False when nobody answers. */
    suspend fun ahead(server: Server): Boolean = gate.check(server.url, setOf(server.id)) != WhoAnswers.Verdict.Unreachable

    /** Sends with Java's client, which has no place to look at a finished connection. */
    fun <T> asked(url: String, authorization: String?, onCall: (cancel: () -> Unit) -> Unit = {}, send: () -> T): T {
        pass(url, authorization, onCall)
        return try { send() } catch (e: IOException) {
            if (e.message != REPEATED) throw e
            pass(url, authorization, onCall)
            try { send() } catch (again: IOException) { throw if (again.message == REPEATED) again.cause as? IOException ?: again else again }
        }
    }

    private suspend fun verdict(at: String, token: String?): WhoAnswers.Verdict {
        fun Server.here() = gate.plain(url)?.let { at == it || at.startsWith("$it/") } == true
        if (token == null) signingInOn()?.takeIf { it.here() }?.let { return gate.check(it.url, setOf(it.id)) }
        val now = saved()
        val accounts = now.accounts + now.retiredDeviceAccounts
        val owners = if (token == null) emptyList() else accounts.filter { it.accessToken == token }.map { it.server } + listOfNotNull(own[token])
        if (owners.isNotEmpty()) {
            val here = owners.filter { it.here() }.ifEmpty { owners }
            return gate.check(here.first().takeIf { it.here() }?.url ?: at.origin(), here.map { it.id }.toSet())
        }
        // Just signed in and not saved yet: any server known here will do.
        val here = (accounts.map { it.server } + now.rememberedServers + met).filter { it.here() }
        val address = here.maxByOrNull { it.url.length }?.url ?: return WhoAnswers.Verdict.Go
        return gate.check(address, here.filter { gate.plain(it.url) == gate.plain(address) }.map { it.id }.toSet())
    }

    private fun String.origin() = substringBefore("://") + "://" + substringAfter("://").substringBefore('/')

    /** What a page says for a request that failed, when it wasn't sent because of a stranger. */
    fun words(server: Server, error: ClientError): String =
        if (error.kind == ErrorKind.NETWORK && gate.another(server.url, server.id)) anotherServerText else error.message

    /** Why [server] is out of reach, when it is because of a stranger. */
    fun reach(server: Server): ServerReach? = ServerReach.Another.takeIf { gate.another(server.url, server.id) }

    /** [service], whose sign-ins belong to their server from the moment they arrive. */
    fun known(service: JellyfinService): JellyfinService = object : JellyfinService by service {
        override fun quickConnect(server: Server): Flow<QuickConnectState> = quickConnect(server, null) {}
        override fun quickConnect(server: Server, pending: PendingQuickConnect?, onPending: (PendingQuickConnect?) -> Unit): Flow<QuickConnectState> =
            service.quickConnect(server.also { met += it }, pending, onPending).onEach { if (it is QuickConnectState.Authorized) belongs(it.account.accessToken, server) }
    }

    private const val ENDED_LOOK_MS = 100L

    // Not shown: what Java's client says at its limit.
    private const val REPEATED = "Too many retries"
    private const val MOST_BYTES = 65_536L
    private val TOKEN = Regex("Token=\"([^\"]+)\"", RegexOption.IGNORE_CASE)
    private val SIGNS_IN = Regex("/(?:Users/Authenticate(?:ByName|WithQuickConnect)|QuickConnect/(?:Initiate|Connect))(?:[?#]|$)", RegexOption.IGNORE_CASE)
    private val KEY = Regex("[?&](?:ApiKey|api_key)=([^&#]+)", RegexOption.IGNORE_CASE)
}

/**
 * Which network this computer is on. Java has no word from the system about it, so the addresses are looked at once a second, and a
 * pause in the looking (the computer slept) counts as a change. The address the way out has is read at each request, which is quicker
 * than the next look.
 */
internal object DesktopNetworkNow {
    @Volatile private var changes = 0
    private var last: Any? = null
    @Volatile private var lookedAt = 0L
    private val started by lazy {
        runCatching { look() }
        Executors.newSingleThreadScheduledExecutor { r -> Thread(r, "desktop-network").apply { isDaemon = true } }
            .scheduleWithFixedDelay({ runCatching { look() } }, 1, 1, TimeUnit.SECONDS)
    }

    fun now(): Any {
        started
        // The computer slept, and this is the first request after it.
        if (System.currentTimeMillis() - lookedAt > LATE_MS) runCatching { look() }
        return changes to wayOut()
    }

    @Synchronized private fun look() {
        val now = NetworkInterface.networkInterfaces().filter { it.isUp && !it.isLoopback }.toList()
            .flatMap { nic -> nic.interfaceAddresses.mapNotNull { it.address }.filter { !it.isLinkLocalAddress }.map { nic.name to place(it) } }.toSet()
        // The clock on the wall goes on while a computer sleeps.
        val at = System.currentTimeMillis()
        if (last != null && (now != last || at - lookedAt > SLEPT_MS)) changes++
        last = now; lookedAt = at
    }

    /** Of a long address only the network's half: a computer changes the other by itself every day. */
    private fun place(address: InetAddress): String = if (address.address.size == 4) address.hostAddress else address.address.take(8).toString()

    /** Nothing is sent for it. */
    private fun wayOut(): String? = runCatching {
        DatagramSocket().use { it.connect(InetSocketAddress(InetAddress.getByAddress(byteArrayOf(9, 9, 9, 9)), 53)); it.localAddress.hostAddress }
    }.getOrNull()

    private const val SLEPT_MS = 10_000L
    private const val LATE_MS = 2_500L
}
