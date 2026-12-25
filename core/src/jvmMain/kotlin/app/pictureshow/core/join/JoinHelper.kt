/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.core.join

import app.pictureshow.core.Account
import app.pictureshow.core.join.JoinExchange.Role
import app.pictureshow.core.join.JoinExchange.Secret
import app.pictureshow.core.join.JoinSession.Outcome
import java.net.InetAddress
import java.util.Locale
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withContext

/**
 * A new device on the home network, as it announces itself: what it is and where. All of that is in the name it is announced under.
 * Asking the system where a name is can't be taken back before Android 14, so a few names that never answer would end all finding;
 * this way nothing has to be asked.
 */
data class JoinFound(val kind: JoinKind, val address: InetAddress, val port: Int) {
    override fun toString() = "JoinFound($kind, REDACTED)"

    companion object {
        private const val VERSION = 1
        private const val MOST_LETTERS = 63
        private const val FIXED = 7
        internal const val LOWEST_PORT = 32_768

        /** The system adds a number to a name that is already there, also when a router only repeats it. */
        private val NAME = Regex("([0-9a-f]+)(?: \\(\\d{1,3}\\)|-\\d{1,3})?")

        /** In hex: version and kind, port, four random bytes, address. */
        fun name(kind: JoinKind, port: Int, random: ByteArray, address: InetAddress): String {
            val start = byteArrayOf(((VERSION shl 4) or kind.ordinal).toByte(), (port shr 8).toByte(), port.toByte())
            return (start + random.copyOf(4) + address.address).joinToString("") { "%02x".format(Locale.ROOT, it) }
        }

        /** Null for whatever isn't such a name or doesn't lead to a device at home. */
        fun parse(name: String): JoinFound? {
            if (name.length > MOST_LETTERS) return null
            val digits = NAME.matchEntire(name)?.groupValues?.get(1) ?: return null
            if (digits.length != 2 * (FIXED + 4) && digits.length != 2 * (FIXED + 16)) return null
            val b = digits.chunked(2) { it.toString().toInt(16) }
            val kind = JoinKind.entries.getOrNull(b[0] and 15) ?: return null
            val port = (b[1] shl 8) or b[2]
            val address = InetAddress.getByAddress(ByteArray(b.size - FIXED) { b[FIXED + it].toByte() })
            // A system hands out ports from there on; below are the ones other things at home listen on.
            if (b[0] shr 4 != VERSION || port < LOWEST_PORT || address.isLinkLocalAddress || !JoinConnection.atHome(address)) return null
            return JoinFound(kind, address, port)
        }
    }
}

/**
 * JOIN-02, a signed-in television or computer: it meets every new device that is announced at home, and shows a code when somebody
 * picks this screen on one that types. One at a time. The app keeps one for as long as it lives: the limits belong to the screen.
 *
 * [busy]: a film, a trailer or music is on, or a dialog is open; nothing comes up then. [person]: who is signed in here right now, null
 * for nobody and while a PIN is asked for. Both are asked under a lock from any thread, so they only read. A code counts for the person
 * it came up for and ends with them; [letIn] gets that account and hands over (see `handOver` in JoinJellyfin.kt). [now] as in [JoinScreen].
 * [asksFirst]: a PIN stands before this account, so no digits come up by themselves, only who is waiting ([Step.Knocking]).
 * [asks]: after the right code the person here is asked ([Step.Question]), and nothing is handed over without the yes. A phone lies about
 * with its page open, and the digits can be read off it. [letIn] is told whether somebody said it.
 */
class JoinHelper internal constructor(
    private val me: JoinDevice,
    private val app: String,
    private val home: JoinHome,
    private val now: () -> Long,
    private val busy: () -> Boolean,
    private val person: () -> Account?,
    private val letIn: suspend (JoinSession, Account, agreed: Boolean) -> Outcome,
    private val asksFirst: (Account) -> Boolean,
    private val asks: Boolean,
    private val allowLoopback: Boolean,
    private val second: Long = 1_000
) {
    constructor(
        me: JoinDevice,
        app: String,
        home: JoinHome,
        now: () -> Long,
        busy: () -> Boolean,
        person: () -> Account?,
        letIn: suspend (JoinSession, Account, agreed: Boolean) -> Outcome,
        asksFirst: (Account) -> Boolean = { false },
        asks: Boolean = false
    ) : this(me, app, home, now, busy, person, letIn, asksFirst, asks, false)

    sealed interface Step {
        data object Quiet : Step

        /** Somebody holds [device] and wants a code. "Add a device" shows it, after the PIN; the other side is told that there is none yet. */
        data class Knocking(val device: JoinDevice) : Step {
            override fun toString() = "Knocking(REDACTED)"
        }

        /** Somebody holds [device] and wants the [code]. */
        data class Showing(val device: JoinDevice, val code: String) : Step {
            override fun toString() = "Showing(REDACTED)"
        }

        /** The code was right: may the one called [name] come in? */
        data class Question(val name: String) : Step {
            override fun toString() = "Question(REDACTED)"
        }

        data class LettingIn(val name: String) : Step {
            override fun toString() = "LettingIn(REDACTED)"
        }

        /** [name] came for [person]. Good news goes by itself; a warning stays until [sendAway]. */
        data class Ended(val name: String, val person: String, val outcome: Outcome) : Step {
            val warns: Boolean get() = outcome == Outcome.SOMETHING_ELSE_MAY_BE_IN || outcome == Outcome.NO_ANSWER

            override fun toString() = "Ended($outcome, REDACTED)"
        }
    }

    /** Whom the card is for, who was signed in here when it came up, and until when its digits count. */
    private class Card(val found: JoinFound, val session: JoinSession, val account: Account, val byItself: Boolean) {
        var until = 0L
        val answer = CompletableDeferred<Boolean>()
    }

    private val steps = MutableStateFlow<Step>(Step.Quiet)
    val step: StateFlow<Step> = steps.asStateFlow()

    private val screen = JoinScreen(Secret.CODE, now)
    private var current: Card? = null

    /** The person the digits on [screen] were made for. */
    private var madeFor = ""
    private var opened = false

    /** When codes came up by themselves today that nobody typed. */
    private var cards = listOf<Long>()

    /** Those a person sent away: where they are, and when it was. */
    private val sentAway = mutableMapOf<InetAddress, Long>()

    /** What nobody has seen for long enough yet, oldest first. It outlives the card, the other device and [run]. */
    private val untold = MutableStateFlow<List<Step.Ended>>(emptyList())
    private var pause = 0

    /** Meets whoever is announced, until it is cancelled: when the app leaves the screen. */
    suspend fun run(found: Flow<Set<JoinFound>>) = coroutineScope {
        launch { tellEverything() }
        JoinMeetings(home, allowLoopback, second, { JoinSession.Way.code(me.kind, it.kind)?.shows == Role.HELPER }, ::visit).run(found)
    }

    /** "Add a device" was opened here: nothing that kept codes from coming up by themselves counts any more. */
    @Synchronized
    fun openedByPerson() {
        opened = true
        sentAway.clear()
        cards = emptyList()
        screen.openedByPerson()
    }

    /** "Add a device" was left: its code ends, unless it was just typed. Nobody is sent away, so a card may come up by itself again. */
    @Synchronized
    fun closedByPerson() {
        opened = false
        if (steps.value is Step.Showing) current?.takeIf { !it.session.proven }?.let(::end)
    }

    /** Back on the card: whoever is waiting doesn't bring it up again by themselves, others still can. On a result: it was read. */
    @Synchronized
    fun sendAway() {
        when (val step = steps.value) {
            is Step.Showing, is Step.Knocking -> current?.let {
                sentAway[it.found.address] = now()
                end(it)
            }
            is Step.Question -> answer(false)
            is Step.LettingIn -> steps.value = Step.Quiet
            is Step.Ended -> read(step)
            Step.Quiet -> Unit
        }
    }

    /** What the person says to [Step.Question]. After a no that device doesn't come back by itself. */
    @Synchronized
    fun answer(yes: Boolean) {
        val asked = steps.value as? Step.Question ?: return
        val card = current ?: return
        if (!yes) sentAway[card.found.address] = now()
        steps.value = if (yes) Step.LettingIn(asked.name) else Step.Quiet
        // Last: from here on it goes in, under that name.
        card.answer.complete(yes)
    }

    /** A film, a trailer or a dialog begins. Nobody is sent away, and what happened is told afterwards. */
    @Synchronized
    fun hide() {
        when (steps.value) {
            // The right code may have been typed this very moment; then it goes on behind the film.
            is Step.Showing, is Step.Knocking -> current?.let { if (it.session.proven) steps.value = Step.Quiet else interrupt(it) }
            is Step.LettingIn, is Step.Ended -> {
                pause = PAUSE
                steps.value = Step.Quiet
            }
            is Step.Question, Step.Quiet -> Unit
        }
    }

    private suspend fun visit(one: JoinFound, connection: JoinConnection) {
        val session = JoinSession(Role.HELPER, me, app, connection)
        val gone = CompletableDeferred<Unit>()
        connection.whenClosed { gone.complete(Unit) }
        try {
            meet(one, session, gone)
        } finally {
            session.close()
            release(session)
        }
    }

    private suspend fun meet(one: JoinFound, session: JoinSession, gone: CompletableDeferred<Unit>) = coroutineScope {
        val watch = launch {
            while (true) {
                delay(second)
                watch(session)
            }
        }
        try {
            val device = session.meet()
            session.answer(JoinSession.Way(Role.HELPER, Secret.CODE))
            session.show(screen) { bringUp(one, session, device) }
            val name = session.joinerName().ifEmpty { device.name }
            val card = proven(session, name)
            if (card != null) {
                val agreed = asks && saysYes(card, gone)
                if (agreed || !asks) letIn(session, card.account, agreed, name) else session.refuse()
            }
        } finally {
            watch.cancel()
        }
    }

    /** False as well when the other device leaves meanwhile. */
    private suspend fun saysYes(card: Card, gone: CompletableDeferred<Unit>): Boolean = select {
        card.answer.onAwait { it }
        gone.onAwait { false }
    }

    private suspend fun letIn(session: JoinSession, account: Account, agreed: Boolean, name: String) {
        var outcome: Outcome? = null
        try {
            // Whoever leaves the page or the app now is still told what became of it, so it goes on to its end.
            withContext(NonCancellable) { outcome = letIn(session, account, agreed) }
        } finally {
            val end = outcome ?: Outcome.NO_ANSWER.takeIf { session.mayBeIn }
            over(session, end?.let { Step.Ended(name, account.user.name, it) })
        }
    }

    @Synchronized
    private fun bringUp(one: JoinFound, session: JoinSession, device: JoinDevice): JoinSecret? {
        var card = current
        if (card != null && card.session !== session) return null
        val account = signedIn()
        if (account == null || busy() || (card != null && card.account.key != account.key) || wasSentAway(one)) {
            card?.let(::end)
            return null
        }
        if (!opened && asksFirst(account)) {
            if (card == null && mayComeByItself()) {
                current = Card(one, session, account, true).also { it.until = now() + JoinScreen.LIFETIME }
                steps.value = Step.Knocking(device)
            }
            return null
        }
        if (steps.value is Step.Knocking) card = null
        if (card == null) {
            // Not the digits somebody else's guest may have read, nor ones about to run out.
            if (madeFor != account.key || screen.left() < JoinScreen.LIFETIME / 2) screen.discard()
            if (!opened && screen.left() == 0L && !mayComeByItself()) return null
        }
        val byItself = card == null && !opened
        val secret = screen.show()
        val code = secret?.digits
        if (code == null) {
            card?.let(::clear)
            return null
        }
        madeFor = account.key
        current = (card ?: Card(one, session, account, byItself)).also { it.until = now() + screen.left() }
        steps.value = Step.Showing(device, code)
        return secret
    }

    /** Whoever asks again and again doesn't keep a card on the screen all evening. */
    private fun mayComeByItself(): Boolean {
        val time = now()
        cards = cards.filter { time - it < DAY }
        if (cards.size >= CARDS_A_DAY || cards.zip(cards.drop(CARDS - 1)).any { (first, last) -> last - first < CARDS_WITHIN }) return false
        cards = cards + time
        return true
    }

    /** For a day: by then somebody else may have the address. */
    private fun wasSentAway(one: JoinFound): Boolean {
        sentAway.values.removeAll { now() - it >= DAY }
        return one.address in sentAway
    }

    private fun signedIn(): Account? = person()?.takeIf { it.signedIn }

    /** Every second for the one with the card: the same person, no film, and a code that still counts. */
    @Synchronized
    private fun watch(session: JoinSession) {
        val card = current?.takeIf { it.session === session } ?: return
        val same = card.account.key == signedIn()?.key
        when {
            steps.value is Step.Question -> if (!same) end(card)
            // The right code is used up at once: from then on the time says nothing.
            session.proven && same -> if (busy()) steps.value = Step.Quiet
            // The other device comes back by itself and gets new digits.
            steps.value is Step.Showing || steps.value is Step.Knocking -> if (!same || now() >= card.until || guardedNow(card)) {
                end(card)
            } else if (busy()) {
                interrupt(card)
            }
            // Once the server was asked, only waiting tells what became of it.
            !same && !session.mayBeIn -> end(card)
            !same || busy() -> steps.value = Step.Quiet
        }
    }

    /** A PIN was turned on while the digits were up. */
    private fun guardedNow(card: Card) = steps.value is Step.Showing && !opened && asksFirst(card.account)

    @Synchronized
    private fun proven(session: JoinSession, name: String): Card? {
        val card = current?.takeIf { it.session === session } ?: return null
        if (card.account.key != signedIn()?.key) {
            end(card)
            return null
        }
        cards = emptyList()
        steps.value = when {
            asks -> Step.Question(name)
            busy() -> Step.Quiet
            else -> Step.LettingIn(name)
        }
        return card
    }

    /** The end of a [session] that was proven. Without a card on the screen, or over a film, it is told later. */
    @Synchronized
    private fun over(session: JoinSession, end: Step.Ended?) {
        val shown = current?.session === session && steps.value is Step.LettingIn
        if (current?.session === session) current = null
        if (end == null || shown) pause = 0
        if (end != null) untold.value += end
        if (shown) steps.value = if (end == null || busy()) Step.Quiet else end
    }

    private suspend fun tellEverything() {
        while (true) {
            val next = untold.first { it.isNotEmpty() }.first()
            var seen = 0
            while (untold.value.any { it === next }) {
                if (tells(next)) seen++
                if (seen > ENDED && !next.warns && !stays(next)) read(next)
                delay(second)
            }
        }
    }

    /** On "Add a device" nothing is in the way of good news: it stays until the next device comes or the page is left. */
    @Synchronized
    private fun stays(end: Step.Ended) = opened && steps.value == end

    /** Whether [end] is on the screen now. */
    @Synchronized
    private fun tells(end: Step.Ended): Boolean {
        val free = !busy() && pause == 0
        if (pause > 0) pause--
        when {
            steps.value == end -> if (!free) steps.value = Step.Quiet
            free && current == null -> steps.value = end
        }
        return steps.value == end
    }

    @Synchronized
    private fun read(end: Step.Ended) {
        untold.value = untold.value.filterNot { it == end }
        if (steps.value == end) steps.value = Step.Quiet
    }

    /** A film took it away: that card doesn't count as one nobody wanted. */
    private fun interrupt(card: Card) {
        if (card.byItself) cards = cards.dropLast(1)
        end(card)
    }

    /** The code is used up with it. */
    private fun end(card: Card) {
        screen.discard()
        card.session.close()
        clear(card)
    }

    private fun clear(card: Card) {
        if (current !== card) return
        current = null
        if (steps.value !is Step.Ended) steps.value = Step.Quiet
    }

    /** The line broke. Within the same few minutes the digits stay the same for whoever comes back. */
    @Synchronized
    private fun release(session: JoinSession) {
        current?.takeIf { it.session === session }?.let(::clear)
    }

    internal companion object {
        /** In seconds. */
        private const val ENDED = 6

        /** So many seconds a film has to say that it is on. */
        private const val PAUSE = 2

        /** So many codes come up by themselves within so long, or in a day; more only after "Add a device" or a right one. */
        const val CARDS = 3
        const val CARDS_A_DAY = 6
        private const val CARDS_WITHIN = 600_000L
        private const val DAY = 86_400_000L
    }
}
