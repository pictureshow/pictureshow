/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.core.join

import app.pictureshow.core.join.JoinExchange.Role
import app.pictureshow.core.join.JoinExchange.Secret
import app.pictureshow.core.join.JoinNewDevice.Step
import app.pictureshow.core.join.JoinSession.Answer
import java.net.InetAddress
import java.net.Socket
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout

/** JOIN-05 on a new television's first page: who gets through with its code and its QR, and what stands there afterwards. */
class JoinNewDeviceTest {
    private val here = object : JoinHome {
        override fun bind(socket: Socket, to: InetAddress) = Unit

        override fun holds(own: InetAddress) = true

        override fun isBeside(other: InetAddress) = true
    }
    private val server = JoinServer(listOf("https://films.example.com"), "s", "Home", "Sam", "u", false, true)

    private suspend fun helper(port: Int): JoinSession {
        val connection = JoinConnection.open(InetAddress.getLoopbackAddress(), port, here, allowLoopback = true)
        return JoinSession(Role.HELPER, JoinDevice(JoinKind.PHONE, "iPhone"), "pictureshow", connection).also { it.meet() }
    }

    /** The same example stands in JoinSessionTests.swift. */
    @Test fun theNameSaysWhere() {
        val name = "129cbb01020304ac100028"
        val address = InetAddress.getByName("172.16.0.40")
        assertEquals(name, JoinFound.name(JoinKind.TV, 40_123, byteArrayOf(1, 2, 3, 4), address))
        val one = JoinFound(JoinKind.TV, address, 40_123)
        listOf(name, "$name (2)", "$name-2").forEach { assertEquals(one, JoinFound.parse(it), "Also when the system numbers it") }
        // Another version, a port something else listens on, an address outside the home, a loopback one, half a byte too few, something else.
        val others =
            listOf(
                "229cbb01020304ac100028",
                "12005001020304ac100028",
                "129cbb0102030408080808",
                "129cbb010203047f000001",
                name.drop(1),
                "$name (x)",
                "deadbeef"
            )
        others.forEach { assertEquals(null, JoinFound.parse(it), it) }
    }

    @Test fun oneSecretLetsOneInAndNobodyElseMeanwhile() = runBlocking {
        val port = CompletableDeferred<Int>()
        val go = CompletableDeferred<Unit>()
        val tv = JoinNewDevice(
            me = JoinDevice(JoinKind.TV, ""),
            app = "pictureshow",
            home = here,
            now = { 0 },
            addresses = { listOf("172.16.0.40") },
            signIn = { session ->
                session.receiveServer("Bedroom TV")
                go.await()
                session.finish(signedIn = false)
                JoinArrival.NotReached
            },
            allowLoopback = true
        )
        val page = launch {
            tv.run {
                port.complete(it)
                awaitCancellation()
            }
        }
        try {
            withTimeout(60_000) {
                val first = tv.shown.filterNotNull().first()
                val digits = assertNotNull(first.code)
                val phone = helper(port.await())
                phone.answer(JoinSession.Way(Role.JOINER, Secret.CODE))
                phone.askForCode()
                val wrong = if (digits == "111111") "222222" else "111111"
                assertEquals(Answer.WRONG, phone.enter(JoinSecret.typed(wrong)!!))
                assertEquals(first, tv.shown.value, "One slip changes nothing on the screen")
                phone.askForCode()
                assertEquals(Answer.PROVEN, phone.enter(JoinSecret.typed(digits)!!))
                assertEquals("Bedroom TV", phone.joinerName())
                assertEquals(Step.SigningIn, tv.step.value)
                // Somebody else took a picture of the QR a moment ago.
                val picture = assertNotNull(JoinTicket.parse(first.ticket))
                assertFailsWith<JoinSession.SessionException>("Nobody else while one is in") { helper(picture.port) }
                assertEquals(Step.SigningIn, tv.step.value)
                go.complete(Unit)
                phone.handOver(server) { false }
                assertEquals(Step.Ended(JoinArrival.NotReached), tv.step.first { it is Step.Ended })
                phone.close()

                val second = tv.shown.filterNotNull().first { it.code != digits }
                assertNotEquals(first.ticket, second.ticket, "The picture is worth nothing afterwards")
                val ticket = assertNotNull(JoinTicket.parse(second.ticket))
                assertEquals(port.await(), ticket.port)
                val scanner = helper(ticket.port)
                scanner.answer(JoinSession.Way(Role.JOINER, Secret.QR))
                scanner.askForCode()
                assertEquals(Answer.PROVEN, scanner.enter(ticket.secret))
                scanner.joinerName()
                scanner.refuse()
                assertEquals(Step.Ended(JoinArrival.Refused), tv.step.first { it == Step.Ended(JoinArrival.Refused) })
                scanner.close()
                assertNotEquals(second.ticket, tv.shown.filterNotNull().first { it.ticket != second.ticket }.ticket)

                val late = helper(ticket.port)
                late.answer(JoinSession.Way(Role.JOINER, Secret.QR))
                late.askForCode()
                assertFailsWith<JoinSession.SessionException>("The picture of the old QR is worth nothing") { late.enter(ticket.secret) }
                late.close()
            }
        } finally {
            page.cancel()
        }
    }
}
