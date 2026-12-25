/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.core.join

import app.pictureshow.core.join.JoinExchange.Role
import app.pictureshow.core.join.JoinExchange.Secret
import app.pictureshow.core.join.JoinSession.Outcome
import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.ReceiveChannel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withContext

/**
 * JOIN-02, a signed-in phone or tablet while its "Add a device" page is open: new televisions and computers at home stand in [found]. It
 * types the code of the one that was picked, or scans its QR, and lets it in after one more question. [letIn] hands over (see `handOver`
 * in JoinJellyfin.kt) and is told that somebody said yes. A new phone types itself; showing it a code is [JoinHelper]'s part, on this
 * page too.
 */
class JoinPhoneHelper internal constructor(
    private val me: JoinDevice,
    private val app: String,
    private val home: JoinHome,
    private val letIn: suspend (JoinSession, agreed: Boolean) -> Outcome,
    private val allowLoopback: Boolean,
    private val second: Long = 1_000
) {
    constructor(me: JoinDevice, app: String, home: JoinHome, letIn: suspend (JoinSession, agreed: Boolean) -> Outcome) :
        this(me, app, home, letIn, false)

    /** A [device] that shows a code and waits, on one connection. */
    class NewDevice internal constructor(val device: JoinDevice, internal val session: JoinSession) {
        internal val gone = CompletableDeferred<Unit>()
    }

    sealed interface Step {
        /** Nobody was picked. */
        data object Looking : Step

        /** Something is asked or checked. */
        data object Working : Step

        /** The code on [device] can be typed. [wrong]: what became of the last one. */
        data class Typing(val device: JoinDevice, val wrong: JoinSession.Answer?) : Step

        /** The code was right: may the one called [name] come in? */
        data class Question(val name: String) : Step {
            override fun toString() = "Question(REDACTED)"
        }

        /** After the yes it goes on to its end, also when nobody looks any more. */
        data class LettingIn(val name: String) : Step {
            override fun toString() = "LettingIn(REDACTED)"
        }

        data class Ended(val name: String, val outcome: Outcome) : Step {
            override fun toString() = "Ended($outcome, REDACTED)"
        }

        data class Failed(val why: Why) : Step
    }

    enum class Why {
        /** [Step.Typing] never came: it shows no code any more. */
        NO_CODE,

        /** Three wrong ones: probably another screen's. */
        TOO_MANY_TRIES,

        /** The QR was used, or is too old. */
        OLD_QR,

        /** Nothing answers at the addresses in the QR. */
        NOT_REACHED,

        /** The code was right, but the server didn't approve the new device. */
        SERVER_SAID_NO,
        BROKE_OFF
    }

    private val here = MutableStateFlow<List<NewDevice>>(emptyList())
    private val steps = MutableStateFlow<Step>(Step.Looking)
    val found: StateFlow<List<NewDevice>> = here.asStateFlow()
    val step: StateFlow<Step> = steps.asStateFlow()

    /** Somebody said yes to the one at its other end. From then on [work] closes it, and nobody else. */
    @Volatile private var goingIn: JoinSession? = null

    /** For as long as the page is on screen. */
    suspend fun run(found: Flow<Set<JoinFound>>) = JoinMeetings(home, allowLoopback, second, {
        JoinSession.Way.code(me.kind, it.kind)?.shows == Role.JOINER
    }) { _, line -> visit(line) }
        .run(found)

    private suspend fun visit(connection: JoinConnection) {
        val session = JoinSession(Role.HELPER, me, app, connection)
        var one: NewDevice? = null
        try {
            val new = NewDevice(session.meet(), session)
            one = new
            connection.whenClosed { new.gone.complete(Unit) }
            here.update { it + new }
            new.gone.await()
        } finally {
            here.update { all -> all.filterNot { it === one } }
            // The page may be left right after the yes, and the new device still needs this line.
            if (goingIn !== session) session.close()
        }
    }

    /** Lets [picked] in with the code that comes through [typed], after a yes through [answers]. Cancelled when the person goes back. */
    suspend fun letIn(picked: NewDevice, typed: ReceiveChannel<JoinSecret>, answers: ReceiveChannel<Boolean>) = work { work ->
        val session = picked.session.also { work.session = it }
        session.answer(JoinSession.Way(Role.JOINER, Secret.CODE))
        var wrong: JoinSession.Answer? = null
        do {
            if (!session.askForCode()) return@work Step.Failed(Why.NO_CODE)
            // What was typed for a code that is gone counts for nothing.
            while (typed.tryReceive().isSuccess) Unit
            steps.value = Step.Typing(picked.device, wrong)
            val secret = select<JoinSecret?> {
                typed.onReceive { it }
                picked.gone.onAwait { null }
            } ?: return@work Step.Failed(Why.BROKE_OFF)
            steps.value = Step.Working
            wrong = session.enter(secret)
        } while (wrong != JoinSession.Answer.PROVEN)
        proven(work, session, picked.device, picked.gone, answers)
    }

    /** Lets in the one whose QR was scanned. */
    suspend fun letIn(ticket: JoinTicket, answers: ReceiveChannel<Boolean>) = work { work ->
        val connection = reach(ticket) ?: return@work Step.Failed(Why.NOT_REACHED)
        val session = JoinSession(Role.HELPER, me, app, connection).also { work.session = it }
        val gone = CompletableDeferred<Unit>()
        connection.whenClosed { gone.complete(Unit) }
        val device = session.meet()
        session.answer(JoinSession.Way(Role.JOINER, Secret.QR))
        val right = try {
            session.askForCode() && session.enter(ticket.secret) == JoinSession.Answer.PROVEN
        } catch (_: JoinSession.SessionException) {
            false
        }
        if (right) proven(work, session, device, gone, answers) else Step.Failed(Why.OLD_QR)
    }

    /**
     * Twice each: a new device's Wi-Fi may be asleep. A link can come from anybody, so only to ports a waiting device can have. Another
     * network at home is fine: there the QR is the one way that works.
     */
    private suspend fun reach(ticket: JoinTicket): JoinConnection? {
        if (ticket.port < JoinFound.LOWEST_PORT) return null
        (ticket.addresses + ticket.addresses).mapNotNull(JoinTicket::literal).forEach { address ->
            try {
                return JoinConnection.open(address, ticket.port, home, allowLoopback)
            } catch (_: IOException) {
                delay(second / 4)
            }
        }
        return null
    }

    private suspend fun proven(
        work: Work,
        session: JoinSession,
        device: JoinDevice,
        gone: CompletableDeferred<Unit>,
        answers: ReceiveChannel<Boolean>
    ): Step {
        val name = session.joinerName().ifEmpty { device.name }
        while (answers.tryReceive().isSuccess) Unit
        steps.value = Step.Question(name)
        val yes = select<Boolean?> {
            answers.onReceive { it }
            gone.onAwait { null }
        } ?: return Step.Failed(Why.BROKE_OFF)
        if (!yes) {
            session.refuse()
            return Step.Looking
        }
        goingIn = session
        steps.value = Step.LettingIn(name)
        // Going back can't stop it any more: the server may have approved already, and then that has to be told (JOIN-06).
        withContext(NonCancellable) { work.end = Step.Ended(name, letIn(session, yes)) }
        return work.end
    }

    /** The line that ends with it, and how it ends. Going back leaves nothing to tell. */
    private class Work {
        var session: JoinSession? = null
        var end: Step = Step.Looking
    }

    /** One at a time. */
    private suspend fun work(steps: suspend (Work) -> Step) {
        val work = Work()
        this.steps.value = Step.Working
        try {
            work.end = steps(work)
        } catch (_: IOException) {
            work.end = Step.Failed(Why.BROKE_OFF)
        } catch (e: JoinSession.SessionException) {
            work.end = Step.Failed(
                when (e.failure) {
                    JoinSession.Failure.TOO_MANY_TRIES -> Why.TOO_MANY_TRIES
                    JoinSession.Failure.REFUSED -> if (work.session?.proven == true) Why.SERVER_SAID_NO else Why.BROKE_OFF
                    else -> Why.BROKE_OFF
                }
            )
        } finally {
            work.session?.close()
            goingIn = null
            this.steps.value = work.end
        }
    }

    /** What happened was read. */
    fun again() {
        steps.update { if (it is Step.Ended || it is Step.Failed) Step.Looking else it }
    }
}
