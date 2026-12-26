/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.core.join

import app.pictureshow.core.Account
import app.pictureshow.core.Server
import app.pictureshow.core.User
import app.pictureshow.core.join.JoinExchange.Role
import app.pictureshow.core.join.JoinHelper.Step
import app.pictureshow.core.join.JoinSession.Answer
import app.pictureshow.core.join.JoinSession.Outcome
import java.net.InetAddress
import java.net.Socket
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout

/** JOIN-02 on a signed-in television: when its code comes up, for whom, and when it stays away. */
class JoinHelperTest {
    private val here = object : JoinHome {
        override fun bind(socket: Socket, to: InetAddress) = Unit

        override fun holds(own: InetAddress) = true

        override fun isBeside(other: InetAddress) = true
    }
    private val server = Server("https://films.example.com", "s", "Home", "12")
    private val sam = Account(server, User("a", "Sam"), "key")
    private val bella = Account(server, User("b", "Bella"), "key")

    @Volatile private var film = false

    @Volatile private var person: Account? = sam

    /** Each time something was handed over: whether somebody had said yes. */
    private val handedOver = java.util.concurrent.CopyOnWriteArrayList<Boolean>()

    /** Whose account a PIN stands before. */
    @Volatile private var guarded: String? = null

    private fun television(password: Boolean = true, asks: Boolean = false, approve: suspend () -> Boolean? = { true }) = JoinHelper(
        me = JoinDevice(JoinKind.TV, "Living room TV"),
        app = "pictureshow",
        home = here,
        now = { 0 },
        busy = { film },
        person = { person },
        letIn = { session, account, agreed ->
            handedOver += agreed
            val urls = listOf("https://films.example.com")
            session.handOver(JoinServer(urls, "s", "Home", account.user.name, account.user.id, false, password)) { approve() }
        },
        asksFirst = { it.key == guarded },
        asks = asks,
        allowLoopback = true,
        second = 50
    )

    private val one = JoinDoor(here, allowLoopback = true)
    private val other = JoinDoor(here, allowLoopback = true)

    /** [found]: what is announced. A second device is at an address of its own. */
    private fun trying(helper: JoinHelper, found: MutableStateFlow<Set<JoinFound>>, work: suspend () -> Unit) = runBlocking {
        val finding = launch { helper.run(found) }
        try {
            withTimeout(60_000) { work() }
        } finally {
            finding.cancel()
            one.close()
            other.close()
        }
    }

    private val first = JoinFound(JoinKind.PHONE, InetAddress.getByName("127.0.0.1"), one.port)
    private val second = JoinFound(JoinKind.PHONE, InetAddress.getByName("::1"), other.port)

    private suspend fun phone(door: JoinDoor): JoinSession =
        JoinSession(Role.JOINER, JoinDevice(JoinKind.PHONE, "iPhone"), "pictureshow", door.next()).also { it.greet() }

    private fun JoinHelper.code() = JoinSecret.typed(assertIs<Step.Showing>(step.value).code)!!

    @Test fun backSendsAwayOnlyWhoeverIsWaiting() {
        val helper = television()
        val found = MutableStateFlow(setOf(first))
        trying(helper, found) {
            assertTrue(phone(one).askForCode())
            helper.sendAway()
            assertEquals(Step.Quiet, helper.step.value)
            assertFalse(phone(one).askForCode(), "Sent away")
            found.value = setOf(first.copy(kind = JoinKind.TABLET))
            assertFalse(phone(one).askForCode(), "Announced anew from the same place")
            found.value += second
            assertTrue(phone(other).askForCode(), "Somebody else")
        }
    }

    @Test fun nobodyKeepsACardUpAndNoneComesOverAFilm() {
        val helper = television()
        film = true
        trying(helper, MutableStateFlow(setOf(first))) {
            repeat(JoinHelper.CARDS) { round ->
                val phone = phone(one)
                if (film) {
                    assertFalse(phone.askForCode(), "A film is on")
                    assertEquals(Step.Quiet, helper.step.value)
                    film = false
                }
                assertTrue(phone.askForCode(), "Card $round")
                val code = helper.code()
                phone.close()
                helper.step.first { it == Step.Quiet }
                // Who comes back within minutes finds the same digits, and that is no new card.
                assertTrue(phone(one).askForCode())
                assertEquals(code, helper.code())
                // Somebody else signing in uses them up.
                person = if (person == sam) bella else sam
                helper.step.first { it == Step.Quiet }
            }
            person = sam
            val phone = phone(one)
            assertFalse(phone.askForCode())
            helper.openedByPerson()
            assertTrue(phone.askForCode())
            assertEquals(Answer.PROVEN, phone.enter(helper.code()))
            // The code is used up now, and a slow phone still gets in.
            delay(400)
            assertTrue(phone.receiveServer("Sam's iPhone").password)
            phone.finish(signedIn = true)
            val news = Step.Ended("Sam's iPhone", "Sam", Outcome.ASKED_FOR_PASSWORD)
            assertEquals(news, helper.step.first { it is Step.Ended })
            delay(600)
            assertEquals(news, helper.step.value, "It stays on Add a device")
            helper.closedByPerson()
            assertEquals(Step.Quiet, helper.step.first { it !is Step.Ended }, "Good news goes by itself")
        }
    }

    @Test fun aCodeEndsWithThePersonItCameUpFor() {
        val helper = television()
        trying(helper, MutableStateFlow(setOf(first))) {
            val early = phone(one)
            person = sam.copy(signedOut = true)
            assertFalse(early.askForCode(), "Nobody is signed in here")
            person = null
            assertFalse(early.askForCode(), "The PIN is asked for")
            person = sam
            early.close()
            val guest = phone(one)
            assertTrue(guest.askForCode())
            val code = helper.code()
            person = bella
            assertFailsWith<JoinSession.SessionException> {
                guest.enter(code)
                guest.receiveServer("Guest")
            }
            val again = phone(one)
            assertTrue(again.askForCode())
            assertNotEquals(code, helper.code())
            assertEquals(Answer.PROVEN, again.enter(helper.code()))
            assertEquals("Bella", again.receiveServer("Guest").user)
        }
    }

    @Test fun behindAPinNoDigitsComeUpByThemselves() {
        val helper = television()
        trying(helper, MutableStateFlow(setOf(first))) {
            assertTrue(phone(one).askForCode())
            guarded = sam.key
            helper.step.first { it == Step.Quiet }
            val phone = phone(one)
            assertFalse(phone.askForCode(), "The phone hears that there is no code yet")
            assertEquals(Step.Knocking(JoinDevice(JoinKind.PHONE, "iPhone")), helper.step.value)
            // "Add a device", once the PIN was right.
            helper.openedByPerson()
            assertTrue(phone.askForCode())
            // Leaving that page takes the digits away, but sends nobody away.
            helper.closedByPerson()
            assertEquals(Step.Quiet, helper.step.value)
            val again = phone(one)
            assertFalse(again.askForCode())
            assertIs<Step.Knocking>(helper.step.value)
            helper.openedByPerson()
            assertTrue(again.askForCode())
            assertEquals(Answer.PROVEN, again.enter(helper.code()))
        }
    }

    @Test fun aPhoneHandsNothingOverWithoutAYes() {
        val helper = television(asks = true)
        val found = MutableStateFlow(setOf(first))
        trying(helper, found) {
            suspend fun typesTheCode(door: JoinDoor): JoinSession = phone(door).also {
                assertTrue(it.askForCode())
                assertEquals(Answer.PROVEN, it.enter(helper.code()))
            }
            val stranger = typesTheCode(one)
            coroutineScope {
                val offer = async { runCatching { stranger.receiveServer("Sam's phone") } }
                assertEquals(Step.Question("Sam's phone"), helper.step.first { it is Step.Question })
                delay(500)
                assertFalse(offer.isCompleted, "It waits for the person")
                helper.answer(false)
                assertIs<JoinSession.SessionException>(offer.await().exceptionOrNull())
            }
            assertEquals(Step.Quiet, helper.step.value)
            assertEquals(emptyList(), handedOver.toList())
            assertFalse(phone(one).askForCode(), "After a no it doesn't come back by itself")
            found.value += second
            val own = typesTheCode(other)
            coroutineScope {
                val offer = async { own.receiveServer("Sam's phone") }
                helper.step.first { it is Step.Question }
                helper.answer(true)
                assertEquals("Sam", offer.await().user)
            }
            assertEquals(listOf(true), handedOver.toList())
        }
    }

    @Test fun aLostAnswerIsToldUntilSomebodyReadsIt() {
        val asked = CompletableDeferred<Unit>()
        val answer = CompletableDeferred<Boolean?>()
        val helper = television(password = false) {
            asked.complete(Unit)
            answer.await()
        }
        val found = MutableStateFlow(setOf(first))
        trying(helper, found) {
            val phone = phone(one)
            assertTrue(phone.askForCode())
            assertEquals(Answer.PROVEN, phone.enter(helper.code()))
            assertFalse(phone.receiveServer("iPhone").password)
            coroutineScope {
                val approved = async { phone.approve("123456") }
                asked.await()
                // It takes back its announcement and a film begins, while the server is being asked.
                found.value = emptySet()
                film = true
                helper.hide()
                answer.complete(null)
                assertNull(approved.await(), "The phone hears that nobody knows")
            }
            phone.close()
            delay(500)
            assertEquals(Step.Quiet, helper.step.value)
            film = false
            val told = Step.Ended("iPhone", "Sam", Outcome.NO_ANSWER)
            assertEquals(told, helper.step.first { it is Step.Ended })
            delay(1_000)
            assertEquals(told, helper.step.value, "Not gone by itself")
            helper.sendAway()
            assertEquals(Step.Quiet, helper.step.value)
        }
    }
}
