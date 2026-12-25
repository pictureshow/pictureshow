/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.core.join

import app.pictureshow.core.Account
import app.pictureshow.core.Server
import app.pictureshow.core.User
import app.pictureshow.core.join.JoinNewPhone.Step
import app.pictureshow.core.join.JoinSession.Answer
import java.net.InetAddress
import java.net.Socket
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout

/** JOIN-02 on a new phone: it gets in by the television that was picked, whatever that one does meanwhile, and by no other. */
class JoinNewPhoneTest {
    private val here = object : JoinHome {
        override fun bind(socket: Socket, to: InetAddress) = Unit

        override fun holds(own: InetAddress) = true

        override fun isBeside(other: InetAddress) = true
    }
    private val sam = Account(Server("https://films.example.com", "s", "Home", "12"), User("a", "Sam"), "key")

    @Volatile private var film = false

    private fun television(asks: Boolean = false) = JoinHelper(
        me = JoinDevice(JoinKind.TV, "Smart TV"),
        app = "pictureshow",
        home = here,
        now = { 0 },
        busy = { film },
        person = { sam },
        letIn = { session, account, _ ->
            val urls = listOf("https://films.example.com")
            session.handOver(JoinServer(urls, "s", "Home", account.user.name, account.user.id, false, true)) { true }
        },
        asksFirst = { false },
        asks = asks,
        allowLoopback = true,
        second = 50
    )

    private fun JoinHelper.code() = JoinSecret.typed(assertIs<JoinHelper.Step.Showing>(step.value).code)!!

    /** [televisions] by the address they reach the phone at. */
    private fun trying(televisions: Map<String, JoinHelper>, work: suspend CoroutineScope.(JoinNewPhone, Channel<JoinSecret>) -> Unit) =
        runBlocking {
            val phone = JoinNewPhone(
                me = JoinDevice(JoinKind.PHONE, "Phone"),
                app = "pictureshow",
                home = here,
                signIn = { session ->
                    val offer = session.receiveServer("Sam's phone")
                    session.finish(signedIn = true)
                    JoinArrival.Password(sam.server, offer.user, emptyList())
                },
                allowLoopback = true,
                second = 50
            )
            val waiting = launch {
                phone.run { port ->
                    televisions.forEach { (at, tv) ->
                        launch { tv.run(MutableStateFlow(setOf(JoinFound(JoinKind.PHONE, InetAddress.getByName(at), port)))) }
                    }
                }
            }
            try {
                withTimeout(60_000) { work(phone, Channel(1)) }
            } finally {
                waiting.cancel()
            }
        }

    @Test fun getsInAfterAWrongCodeAndAFilm() {
        val tv = television()
        trying(mapOf("127.0.0.1" to tv)) { phone, typed ->
            val picked = phone.helpers.first { it.isNotEmpty() }.single()
            val joining = launch { phone.join(picked, typed) }
            assertEquals(Step.Typing(null, twin = false), phone.step.first { it is Step.Typing })
            val right = tv.code()
            typed.send(JoinSecret.typed("111111")!!.takeIf { it != right } ?: JoinSecret.typed("222222")!!)
            assertEquals(Step.Typing(Answer.WRONG, twin = false), phone.step.first { it is Step.Typing && it.wrong != null })
            film = true
            tv.hide()
            phone.step.first { it == Step.NoCode }
            film = false
            phone.step.first { it is Step.Typing }
            assertTrue(tv.code() != right, "The digits a film took away are gone for good")
            typed.send(tv.code())
            val end = assertIs<Step.Ended>(phone.step.first { it is Step.Ended })
            assertEquals("Sam", assertIs<JoinArrival.Password>(end.arrival).user)
            joining.join()
        }
    }

    @Test fun hearsThatItWasNotLetIn() {
        val other = television(asks = true)
        trying(mapOf("127.0.0.1" to other)) { phone, typed ->
            val joining = launch { phone.join(phone.helpers.first { it.isNotEmpty() }.single(), typed) }
            phone.step.first { it is Step.Typing }
            typed.send(other.code())
            other.step.first { it is JoinHelper.Step.Question }
            other.answer(false)
            assertEquals(Step.Ended(JoinArrival.Refused), phone.step.first { it is Step.Ended })
            joining.join()
        }
    }

    @Test fun staysWithTheTelevisionThatWasPicked() {
        val left = television()
        val right = television()
        trying(mapOf("127.0.0.1" to left, "::1" to right)) { phone, typed ->
            val picked = phone.helpers.first { it.size == 2 }.first()
            val joining = launch { phone.join(picked, typed) }
            assertEquals(Step.Typing(null, twin = true), phone.step.first { it is Step.Typing })
            val (asked, quiet) = if (left.step.value is JoinHelper.Step.Showing) left to right else right to left
            asked.sendAway()
            phone.step.first { it == Step.NoCode }
            delay(1_000)
            assertEquals(Step.NoCode, phone.step.value)
            assertEquals(JoinHelper.Step.Quiet, quiet.step.value, "Nobody picked that one")
            joining.cancel()
            phone.step.first { it == Step.Looking }
        }
    }

    /** The first one only hands over an address, and the person says that it isn't their server. */
    @Test fun aSecondTelevisionLetsItInAfterANo() {
        val left = television()
        val right = television()
        trying(mapOf("127.0.0.1" to left, "::1" to right)) { phone, typed ->
            repeat(2) { turn ->
                val picked = phone.helpers.first { it.size == 2 }[turn]
                val joining = launch { phone.join(picked, typed) }
                phone.step.first { it is Step.Typing }
                typed.send((if (left.step.value is JoinHelper.Step.Showing) left else right).code())
                assertIs<JoinArrival.Password>(assertIs<Step.Ended>(phone.step.first { it is Step.Ended }).arrival)
                joining.join()
            }
        }
    }
}
