/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.core.join

import app.pictureshow.core.join.JoinExchange.Role
import app.pictureshow.core.join.JoinExchange.Secret
import java.io.IOException
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * JOIN-02 to JOIN-06, a new television or computer on its first page: a code and a QR for whoever is signed in nearby. Several may
 * try; the first right one is let through, and nobody else meanwhile. A television types no code, so beside one a computer does: [typing].
 *
 * [addresses]: this device's own at home, for the QR. [signIn] takes the address and gets a key (see `signIn` in JoinJellyfin.kt).
 * [now] as in [JoinScreen].
 */
class JoinNewDevice internal constructor(
    private val me: JoinDevice,
    private val app: String,
    private val home: JoinHome,
    now: () -> Long,
    private val addresses: () -> List<String>,
    private val signIn: suspend (JoinSession) -> JoinArrival,
    private val allowLoopback: Boolean
) {
    constructor(
        me: JoinDevice,
        app: String,
        home: JoinHome,
        now: () -> Long,
        addresses: () -> List<String>,
        signIn: suspend (JoinSession) -> JoinArrival
    ) : this(me, app, home, now, addresses, signIn, false)

    /** What stands on the screen. No [code] after too many wrong tries. */
    data class Shown(val code: String?, val ticket: String) {
        override fun toString() = "Shown(REDACTED)"
    }

    sealed interface Step {
        data object Waiting : Step

        /** The code was right: the other device is asked, then the server. */
        data object SigningIn : Step

        /** [arrival] is null when the connection broke off. The next code is on the screen already. */
        data class Ended(val arrival: JoinArrival?) : Step
    }

    private val code = JoinScreen(Secret.CODE, now)
    private val qr = JoinScreen(Secret.QR, now)

    /** One is in: from the right code until its sign-in is over, and for good once that worked. See [declined]. */
    private val taken = MutableStateFlow(false)

    /** A computer's other half: the televisions beside it, and the code of the one that is picked. Behind the same door, under the same name. */
    val typing: JoinNewPhone? =
        if (me.kind == JoinKind.COMPUTER) JoinNewPhone(me, app, home, signIn, allowLoopback, taken = taken) else null
    private val showing = MutableStateFlow<Shown?>(null)
    private val steps = MutableStateFlow<Step>(Step.Waiting)

    /** Null until somebody could come in with it, so also away from home and while one is being let in. */
    val shown: StateFlow<Shown?> = showing.asStateFlow()
    val step: StateFlow<Step> = steps.asStateFlow()

    /** The page came up, or a key was pressed on it: a code comes back that too many wrong tries had taken away. */
    fun openedByPerson() = code.openedByPerson()

    /** Only an address came over, and it isn't their server, or they went back from its password: code and QR come back. */
    fun declined() {
        typing?.declined()
        if ((steps.value as? Step.Ended)?.arrival !is JoinArrival.Password) return
        steps.value = Step.Waiting
        taken.value = false
    }

    /** For as long as the page is on screen. [announce] tells the home network the port until it is cancelled. */
    suspend fun run(announce: suspend (Int) -> Unit): Nothing {
        code.discard()
        qr.discard()
        taken.value = false
        steps.value = Step.Waiting
        if (typing == null) waitAgain(announce) else typing.onPage { waitAgain(announce) }
    }

    private suspend fun waitAgain(announce: suspend (Int) -> Unit): Nothing {
        while (true) {
            try {
                wait(announce)
            } catch (_: IOException) {
                // The system took the door away.
            }
            delay(DOOR_AGAIN)
        }
    }

    private suspend fun wait(announce: suspend (Int) -> Unit) {
        val door = JoinDoor(home, allowLoopback)
        try {
            coroutineScope {
                launch { announce(door.port) }
                launch { taken.collect { refresh(door.port) } }
                launch {
                    while (true) {
                        refresh(door.port)
                        delay(REFRESH)
                    }
                }
                while (true) {
                    val connection = door.next()
                    launch { meet(connection, door.port) }
                }
            }
        } finally {
            door.close()
            showing.value = null
        }
    }

    /** The same digits and the same QR until one is used up or too old. */
    private fun refresh(port: Int) {
        val at = addresses()
        val ticket = if (at.isEmpty() || taken.value) null else qr.show()?.let { JoinTicket(me.kind, port, at, it).text }
        showing.value = ticket?.let { Shown(code.show()?.digits, it) }
    }

    private suspend fun meet(connection: JoinConnection, port: Int) {
        val session = JoinSession(Role.JOINER, me, app, connection)
        var proven = false
        var isIn = false
        var stays = false
        try {
            val (device, way) = session.greet()
            if (way.shows != Role.JOINER) {
                // A television never types.
                stays = typing != null && way.by == Secret.CODE
                if (stays) typing?.meet(connection, session, device)
                return
            }
            val screen = if (way.by == Secret.QR) qr else code
            session.show(screen) { if (taken.value) null else screen.show().also { refresh(port) } }
            if (!taken.compareAndSet(expect = false, update = true)) return
            proven = true
            // Whoever read or photographed the other one doesn't come in after this device was let in.
            code.discard()
            qr.discard()
            steps.value = Step.SigningIn
            refresh(port)
            val arrival = signIn(session)
            isIn = arrival.isIn
            steps.value = Step.Ended(arrival)
        } catch (_: IOException) {
            if (proven) steps.value = Step.Ended(null)
        } catch (e: JoinSession.SessionException) {
            if (proven) steps.value = Step.Ended(if (e.failure == JoinSession.Failure.REFUSED) JoinArrival.Refused else null)
        } finally {
            if (!stays) session.close()
            if (proven && !isIn) taken.value = false
            refresh(port)
        }
    }

    private companion object {
        /** So late at most does an old code leave the screen; a wrong or right try changes it at once. */
        const val REFRESH = 5_000L
        const val DOOR_AGAIN = 2_000L
    }
}
