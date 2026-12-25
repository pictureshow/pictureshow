/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.core.join

import app.pictureshow.core.join.JoinExchange.Role
import app.pictureshow.core.join.JoinExchange.Secret
import java.io.IOException
import java.net.InetAddress
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.channels.ReceiveChannel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withTimeoutOrNull

/**
 * JOIN-02 to JOIN-06, a new phone or tablet on its first page: signed-in televisions and computers at home come to it and stand in
 * [helpers]. It types the code of the one that was picked. [signIn] takes the address and gets a key (see `signIn` in JoinJellyfin.kt).
 *
 * A new computer is this for the televisions and [JoinNewDevice] for everybody else; that one has the door then and passes lines on
 * through [meet]. [taken]: one is in on either side, from the right code until its sign-in is over, and for good once that worked. An
 * address without a key holds it until somebody says no to it ([declined]).
 */
class JoinNewPhone internal constructor(
    private val me: JoinDevice,
    private val app: String,
    private val home: JoinHome,
    private val signIn: suspend (JoinSession) -> JoinArrival,
    private val allowLoopback: Boolean,
    private val second: Long = 1_000,
    private val taken: MutableStateFlow<Boolean> = MutableStateFlow(false)
) {
    constructor(me: JoinDevice, app: String, home: JoinHome, signIn: suspend (JoinSession) -> JoinArrival) :
        this(me, app, home, signIn, false)

    /** A signed-in [device] that came here, on one connection. */
    class Helper internal constructor(val device: JoinDevice, internal val session: JoinSession, private val place: InetAddress) {
        internal val gone = CompletableDeferred<Unit>()

        /** The same one again, on a new connection. */
        internal fun isAgain(other: Helper) = this !== other && device == other.device && place == other.place

        /** Two televisions of one model go by the same name. */
        internal fun isTwin(other: Helper) = device == other.device && place != other.place
    }

    sealed interface Step {
        /** Nobody was picked. */
        data object Looking : Step

        /** The other screen is asked for its code. */
        data object Asking : Step

        /** It shows none right now: a film is on, somebody else is first, it wants its PIN, or it went dark. It is asked again and again. */
        data object NoCode : Step

        /** The code can be typed. [wrong]: what became of the last one. [twin]: another device here has the same name. */
        data class Typing(val wrong: JoinSession.Answer?, val twin: Boolean) : Step

        data object Checking : Step

        data object SigningIn : Step

        /** [arrival] is null when the connection broke off after the right code. */
        data class Ended(val arrival: JoinArrival?) : Step

        /** Three wrong ones: probably another screen's. */
        data object TooManyTries : Step
    }

    private val here = MutableStateFlow<List<Helper>>(emptyList())
    private val shown = MutableStateFlow<List<Helper>>(emptyList())
    private val steps = MutableStateFlow<Step>(Step.Looking)
    private var left = 0L

    /** Connected right now. */
    val helpers: StateFlow<List<Helper>> = here.asStateFlow()

    /**
     * What the page shows. The connection breaks off and comes back whenever somebody returns to the page or to the app; a device keeps
     * its place meanwhile, or the card below would slide under the finger.
     */
    val cards: StateFlow<List<Helper>> = shown.asStateFlow()
    val step: StateFlow<Step> = steps.asStateFlow()

    /** For as long as the page is on screen. [announce] tells the home network the port until it is cancelled. */
    suspend fun run(announce: suspend (Int) -> Unit): Nothing {
        taken.value = false
        onPage { waitAgain(announce) }
    }

    /** [cards] keep their places while [page] runs, and nobody is left on them afterwards. */
    internal suspend fun onPage(page: suspend () -> Nothing): Nothing {
        // Away for longer, it may be another place by now.
        if (System.currentTimeMillis() - left > AWAY * second) shown.value = emptyList()
        try {
            coroutineScope {
                launch { keepPlaces() }
                page()
            }
        } finally {
            left = System.currentTimeMillis()
        }
    }

    private suspend fun waitAgain(announce: suspend (Int) -> Unit): Nothing {
        while (true) {
            try {
                wait(announce)
            } catch (_: IOException) {
                // The system took the door away.
            }
            delay(AGAIN * second)
        }
    }

    private suspend fun keepPlaces(): Nothing = here.collectLatest { live ->
        val places = shown.value.map { card -> live.find { it === card } ?: live.find { it.isAgain(card) } ?: card }
        shown.value = (places + live).distinct()
        delay(PATIENCE * second)
        shown.value = shown.value.filter { it in live }
    }

    private suspend fun wait(announce: suspend (Int) -> Unit) {
        val door = JoinDoor(home, allowLoopback)
        try {
            coroutineScope {
                launch { announce(door.port) }
                while (true) {
                    val connection = door.next()
                    launch { arrived(connection) }
                }
            }
        } finally {
            door.close()
            here.value = emptyList()
        }
    }

    private suspend fun arrived(connection: JoinConnection) {
        val session = JoinSession(Role.JOINER, me, app, connection)
        try {
            val (device, way) = session.greet()
            // A phone types; it never shows a code to somebody who comes along.
            if (way == JoinSession.Way(Role.HELPER, Secret.CODE)) meet(connection, session, device) else session.close()
        } catch (_: IOException) {
            session.close()
        } catch (_: JoinSession.SessionException) {
            session.close()
        }
    }

    /** [device] is signed in and shows a code when it's picked. From here on its line belongs to [helpers]. */
    internal fun meet(connection: JoinConnection, session: JoinSession, device: JoinDevice) {
        val helper = Helper(device, session, connection.place)
        here.update { it + helper }
        connection.whenClosed {
            here.update { all -> all - helper }
            helper.gone.complete(Unit)
        }
    }

    /**
     * Joins by way of [picked], with what is typed coming through [typed], until it ended one way or another. A device that went dark
     * before the right code is waited for: nothing was given away yet. Cancelled when the person goes back.
     */
    suspend fun join(picked: Helper, typed: ReceiveChannel<JoinSecret>) {
        declined()
        var line = picked
        try {
            while (true) {
                val end = attempt(line, typed)
                if (end != null) {
                    steps.value = end
                    return
                }
                line.session.close()
                // Mostly it's back in a second or two; only then is there something to do over there.
                steps.value = Step.Asking
                line = withTimeoutOrNull(PATIENCE * second) { nextOf(line) } ?: run {
                    steps.value = Step.NoCode
                    nextOf(line)
                }
            }
        } finally {
            line.session.close()
            if (steps.value !is Step.Ended && steps.value != Step.TooManyTries) steps.value = Step.Looking
        }
    }

    /** Only an address came over, and it isn't their server, or they went back from its password: another device may let this one in. */
    fun declined() {
        if ((steps.value as? Step.Ended)?.arrival !is JoinArrival.Password) return
        steps.value = Step.Looking
        taken.value = false
    }

    private suspend fun nextOf(line: Helper) = here.first { all -> all.any { it.isAgain(line) } }.first { it.isAgain(line) }

    /** How it ended, or null when the other device left before the right code. */
    private suspend fun attempt(line: Helper, typed: ReceiveChannel<JoinSecret>): Step? {
        var proven = false
        var isIn = false
        return try {
            var wrong: JoinSession.Answer? = null
            do {
                wrong = enter(line, wrong, typed) ?: return null
            } while (wrong != JoinSession.Answer.PROVEN)
            // Somebody else was let in this very moment.
            if (!taken.compareAndSet(expect = false, update = true)) return null
            proven = true
            steps.value = Step.SigningIn
            val arrival = signIn(line.session)
            isIn = arrival.isIn
            Step.Ended(arrival)
        } catch (_: IOException) {
            if (proven) Step.Ended(null) else null
        } catch (e: JoinSession.SessionException) {
            when {
                proven -> Step.Ended(if (e.failure == JoinSession.Failure.REFUSED) JoinArrival.Refused else null)
                e.failure == JoinSession.Failure.TOO_MANY_TRIES -> Step.TooManyTries
                else -> null
            }
        } finally {
            if (proven && !isIn) taken.value = false
        }
    }

    private suspend fun enter(line: Helper, wrong: JoinSession.Answer?, typed: ReceiveChannel<JoinSecret>): JoinSession.Answer? {
        if (steps.value == Step.Looking) steps.value = Step.Asking
        while (!line.session.askForCode()) {
            steps.value = Step.NoCode
            delay(AGAIN * second)
        }
        // What was typed for a code that is gone counts for nothing.
        while (typed.tryReceive().isSuccess) Unit
        steps.value = Step.Typing(wrong, here.value.any { it.isTwin(line) })
        val secret = select<JoinSecret?> {
            typed.onReceive { it }
            line.gone.onAwait { null }
        } ?: return null
        steps.value = Step.Checking
        return line.session.enter(secret)
    }

    private companion object {
        const val AGAIN = 2
        const val PATIENCE = 5
        const val AWAY = 120
    }
}
