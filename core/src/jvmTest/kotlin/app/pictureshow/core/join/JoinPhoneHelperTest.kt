/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.core.join

import app.pictureshow.core.Server
import app.pictureshow.core.join.JoinPhoneHelper.Step
import app.pictureshow.core.join.JoinPhoneHelper.Why
import app.pictureshow.core.join.JoinSession.Answer
import app.pictureshow.core.join.JoinSession.Outcome
import java.net.InetAddress
import java.net.Socket
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout

/** JOIN-02 on a signed-in phone: a new television gets in with its code or its QR, and only after a yes. */
class JoinPhoneHelperTest {
    private val here = object : JoinHome {
        override fun bind(socket: Socket, to: InetAddress) = Unit

        override fun holds(own: InetAddress) = true

        override fun isBeside(other: InetAddress) = true
    }

    @Volatile private var approves = true

    /** Runs while the server is asked, after the yes. */
    private var meanwhile: suspend () -> Unit = {}
    private var page: Job? = null

    private class Trying(val phone: JoinPhoneHelper, val tv: JoinNewDevice, val typed: Channel<JoinSecret>, val answers: Channel<Boolean>) {
        suspend fun code() = JoinSecret.typed(assertNotNull(tv.shown.filterNotNull().first { it.code != null }.code))!!

        suspend fun ticket() = assertNotNull(JoinTicket.parse(tv.shown.filterNotNull().first().ticket))
    }

    private fun trying(work: suspend CoroutineScope.(Trying) -> Unit) = runBlocking {
        val tv = JoinNewDevice(
            me = JoinDevice(JoinKind.TV, "Smart TV"),
            app = "pictureshow",
            home = here,
            now = { 0 },
            addresses = { listOf("127.0.0.1") },
            signIn = { session ->
                val offer = session.receiveServer("Den TV")
                if (session.approve("123456") != true) {
                    JoinArrival.Refused
                } else {
                    session.finish(signedIn = true)
                    JoinArrival.Password(Server(offer.urls.first(), offer.id, offer.name, ""), offer.user, emptyList())
                }
            },
            allowLoopback = true
        )
        val phone = JoinPhoneHelper(
            me = JoinDevice(JoinKind.PHONE, "Phone"),
            app = "pictureshow",
            home = here,
            letIn = { it, _ ->
                it.handOver(JoinServer(listOf("https://films.example.com"), "s", "Home", "Sam", "a", false, false)) {
                    meanwhile()
                    approves
                }
            },
            allowLoopback = true,
            second = 50
        )
        val pages = launch {
            tv.run { port ->
                page = launch { phone.run(MutableStateFlow(setOf(JoinFound(JoinKind.TV, InetAddress.getLoopbackAddress(), port)))) }
            }
        }
        try {
            withTimeout(60_000) { work(Trying(phone, tv, Channel(1), Channel(1))) }
        } finally {
            pages.cancel()
        }
    }

    @Test fun typesTheCodeAndIsAskedOnce() = trying { t ->
        val picked = t.phone.found.first { it.isNotEmpty() }.single()
        val work = launch { t.phone.letIn(picked, t.typed, t.answers) }
        assertEquals(Step.Typing(JoinDevice(JoinKind.TV, "Smart TV"), null), t.phone.step.first { it is Step.Typing })
        val right = t.code()
        t.typed.send(JoinSecret.typed("111111")!!.takeIf { it != right } ?: JoinSecret.typed("222222")!!)
        t.phone.step.first { it is Step.Typing && it.wrong == Answer.WRONG }
        t.typed.send(t.code())
        assertEquals(Step.Question("Den TV"), t.phone.step.first { it is Step.Question })
        t.answers.send(true)
        work.join()
        assertEquals(Step.Ended("Den TV", Outcome.SIGNED_IN), t.phone.step.value)
        assertIs<JoinArrival.Password>(assertIs<JoinNewDevice.Step.Ended>(t.tv.step.first { it is JoinNewDevice.Step.Ended }).arrival)
        t.phone.again()
        assertEquals(Step.Looking, t.phone.step.value)
    }

    @Test fun leavingThePageAfterTheYesKeepsNobodyOut() = trying { t ->
        meanwhile = { page!!.cancelAndJoin() }
        val picked = t.phone.found.first { it.isNotEmpty() }.single()
        val work = launch { t.phone.letIn(picked, t.typed, t.answers) }
        t.phone.step.first { it is Step.Typing }
        t.typed.send(t.code())
        t.phone.step.first { it is Step.Question }
        t.answers.send(true)
        work.join()
        assertEquals(Step.Ended("Den TV", Outcome.SIGNED_IN), t.phone.step.value)
    }

    @Test fun scansAndNobodyIsInWithoutAYes() = trying { t ->
        val first = t.ticket()
        val no = launch { t.phone.letIn(first, t.answers) }
        t.phone.step.first { it is Step.Question }
        t.answers.send(false)
        no.join()
        assertEquals(Step.Looking, t.phone.step.value)
        assertEquals(JoinNewDevice.Step.Ended(JoinArrival.Refused), t.tv.step.first { it is JoinNewDevice.Step.Ended })
        // The picture of the used QR is worth nothing.
        t.phone.letIn(first, t.answers)
        assertEquals(Step.Failed(Why.OLD_QR), t.phone.step.value)
        // The server itself can say no as well.
        approves = false
        val refused = launch { t.phone.letIn(t.ticket(), t.answers) }
        t.phone.step.first { it is Step.Question }
        t.answers.send(true)
        refused.join()
        assertEquals(Step.Failed(Why.SERVER_SAID_NO), t.phone.step.value)
    }
}
