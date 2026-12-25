/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.core

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Who answers at a saved address without encryption? In another network another machine can have that address, and it would get
 * the viewer's sign-in with the first request. So before one goes there, the address says which server it is: once per network, for
 * everyone who waits. Over https the certificate has said it already.
 *
 * An id is public: this protects from a stranger's machine that happens to stand there, not from one that copies the id.
 *
 * @param network which network this device is on, read at each request; anything that compares equal while it is the same one.
 * @param ask the id of the server at an address, null when none answers or it says no id. The question carries no sign-in, no name and
 * no device id, and follows no redirect.
 * @param scope where a question runs on when whoever asked first gives up.
 */
class WhoAnswers(
    private val scope: CoroutineScope,
    private val network: () -> Any?,
    private val ask: suspend (address: String) -> String?
) {
    enum class Verdict { Go, Another, Unreachable }

    private class Question(val network: Any?, val answer: Deferred<String?>)

    private class Seen(val id: String, val network: Any?)

    /** Each plain address with the ids saved for it: a server set up anew has another one at the same place. */
    private val known = MutableStateFlow<Map<String, Set<String>>>(emptyMap())
    private val lock = Mutex()
    private val open = mutableMapOf<String, Question>()
    private val seen = mutableMapOf<String, Seen>()

    /** Addresses where another server answered last. */
    private val strangers = MutableStateFlow<Set<String>>(emptySet())

    /** All servers the app has saved. One that never told its id can't be compared, so it isn't asked. */
    fun know(servers: Iterable<Server>) {
        val places = mutableMapOf<String, Set<String>>()
        for (server in servers) {
            val place = plain(server.url) ?: continue
            val id = id(server.id)
            if (id.isNotEmpty()) places[place] = places[place].orEmpty() + id
        }
        known.value = places
    }

    /** Connecting has just shown who answers at [address]. [on]: the network as it was before the server was asked. */
    suspend fun saw(address: String, id: String, on: Any?) {
        val place = plain(address) ?: return
        lock.withLock { seen[place] = Seen(id(id), on) }
    }

    /** Whether a sign-in may go to [url], a whole address or that of a server. */
    suspend fun check(url: String): Verdict {
        val at = plain(url) ?: return Verdict.Go
        // Two servers can share a machine, each under its own path.
        val places = known.value
        val address = places.keys.filter { at == it || at.startsWith("$it/") }.maxByOrNull { it.length } ?: return Verdict.Go
        val ids = places.getValue(address)
        repeat(MOST_CHANGES) {
            val now = network()
            val question = lock.withLock {
                if (seen[address]?.let { it.network == now && it.id in ids } == true) return Verdict.Go
                open[address]?.takeIf { it.network == now && it.answer.isActive }
                    ?: Question(now, scope.async { runCatching { ask(address) }.getOrNull() }).also { open[address] = it }
            }
            val said = question.answer.await()?.let(::id)?.takeIf { it.isNotEmpty() }
            // What was asked on the network before says nothing about this one.
            if (network() == question.network) {
                strangers.update { if (said == null || said in ids) it - address else it + address }
                if (said == null) return Verdict.Unreachable
                if (said !in ids) return Verdict.Another
                lock.withLock { seen[address] = Seen(said, question.network) }
                return Verdict.Go
            }
        }
        return Verdict.Unreachable
    }

    /** Whether another server had the address of [url] when it was last asked: the words for a request that wasn't sent. */
    fun another(url: String): Boolean {
        val at = plain(url) ?: return false
        return strangers.value.any { at == it || at.startsWith("$it/") }
    }

    private fun id(text: String) = text.trim().lowercase().replace("-", "")

    /** The address without its query, comparable; null when it isn't a plain one. */
    private fun plain(url: String): String? {
        val origin = serverHeaderOrigin(url)?.takeIf { it.startsWith("http://") } ?: return null
        val rest = url.trim().substringAfter("://").substringBefore('?').substringBefore('#')
        return origin + rest.substring(rest.indexOf('/').takeIf { it >= 0 } ?: rest.length).trimEnd('/')
    }

    private companion object {
        /** A network that changes again and again under the question is none to send a sign-in over. */
        const val MOST_CHANGES = 5
    }
}
