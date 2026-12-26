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

    private val lock = Mutex()
    private val open = mutableMapOf<String, Question>()
    private val seen = mutableMapOf<String, Seen>()

    /** Who answered last at each address; [another] compares. */
    private val answered = MutableStateFlow<Map<String, String>>(emptyMap())

    /** Connecting has just shown who answers at [address]. [on]: the network as it was before the server was asked. */
    suspend fun saw(address: String, id: String, on: Any?) {
        val place = plain(address) ?: return
        lock.withLock { seen[place] = Seen(id(id), on) }
        answered.update { it + (place to id(id)) }
    }

    /**
     * Whether a sign-in may go to the server at [address]. [ids] is the id of the server it belongs to, not all that are saved for the
     * address: a friend's server can have the same one as the viewer's own. Several only for a sign-in too new to be saved. Without any
     * the server never told its id, so there is nothing to compare and it isn't asked.
     */
    suspend fun check(address: String, ids: Set<String>): Verdict {
        val place = plain(address) ?: return Verdict.Go
        val wanted = ids.map(::id).filter { it.isNotEmpty() }.toSet()
        if (wanted.isEmpty()) return Verdict.Go
        repeat(MOST_CHANGES) {
            val now = network()
            val question = lock.withLock {
                seen[place]?.takeIf { it.network == now && it.id in wanted }?.let { known ->
                    answered.update { it + (place to known.id) }
                    return Verdict.Go
                }
                open[place]?.takeIf { it.network == now && it.answer.isActive }
                    ?: Question(now, scope.async { answer(place, now) }).also { open[place] = it }
            }
            val said = question.answer.await()
            // What was asked on the network before says nothing about this one.
            if (network() == question.network) {
                answered.update { if (said == null) it - place else it + (place to said) }
                if (said == null) return Verdict.Unreachable
                if (said !in wanted) return Verdict.Another
                return Verdict.Go
            }
        }
        return Verdict.Unreachable
    }

    /** Kept also when whoever asked has given up meanwhile. */
    private suspend fun answer(place: String, now: Any?): String? {
        val said = runCatching { ask(place) }.getOrNull()?.let(::id)?.takeIf { it.isNotEmpty() } ?: return null
        if (network() == now) lock.withLock { seen[place] = Seen(said, now) }
        return said
    }

    /** Whether another server than [id] had [address] when it was last asked: the words for a request that wasn't sent. */
    fun another(address: String, id: String): Boolean = answered.value[plain(address) ?: return false]?.let { it != id(id) } == true

    /** The network as it is now, in words: read it before [check] and compare again when the connection stands. */
    fun on(): String = network().toString()

    private fun id(text: String) = text.trim().lowercase().replace("-", "")

    /** [url] without its query, comparable; null when it isn't a plain http one. */
    fun plain(url: String): String? {
        val origin = serverHeaderOrigin(url)?.takeIf { it.startsWith("http://") } ?: return null
        val rest = url.trim().substringAfter("://").substringBefore('?').substringBefore('#')
        return origin + rest.substring(rest.indexOf('/').takeIf { it >= 0 } ?: rest.length).trimEnd('/')
    }

    private companion object {
        /** A network that changes again and again under the question is none to send a sign-in over. */
        const val MOST_CHANGES = 5
    }
}
