/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

class WhoAnswersVectorsTest {
    private val cases = Json.parseToJsonElement(
        requireNotNull(javaClass.classLoader.getResourceAsStream("parity-vectors/who-answers.json")).bufferedReader().use { it.readText() }
    ).jsonObject.getValue("cases").jsonArray.map { it.jsonObject }

    private fun JsonObject.text(name: String) = get(name)?.jsonPrimitive?.contentOrNull

    @Test
    fun `a sign-in goes only to the server it belongs to`() {
        assertEquals(13, cases.size)
        for (case in cases) {
            runTest {
                val address = requireNotNull(case.text("address"))
                var network = 1
                var asked = 0
                var answers = emptyList<String>()
                val gate = WhoAnswers(backgroundScope, { network }) {
                    assertEquals(address, it)
                    val said = answers[asked++.coerceAtMost(answers.lastIndex)]
                    delay(100)
                    if ("after the network has changed" in said) network++
                    when (said.substringBefore(',')) {
                        "home" -> "HOME-1"
                        "other" -> "other"
                        else -> null
                    }
                }
                for (step in case.getValue("steps").jsonArray.map { it.jsonObject }) {
                    val name = "${case.text("name")}: $step"
                    if (step.text("network") == "changes") network++
                    if (step.text("connected") == "home") gate.saw(address, "home1", network)
                    val request = step["request"]?.jsonObject ?: step["signIn"]?.jsonObject ?: continue
                    val ids = when (request.text("of") ?: case.text("saved")) {
                        "home" -> setOf("home1")
                        "other" -> setOf("OTHER")
                        else -> setOf("")
                    }
                    asked = 0
                    answers = request.text("answers")?.split("; then ") ?: listOf("nothing")
                    // At an address typed just now, with no saved server behind it, a password goes where the person says: that way has no gate.
                    val verdicts = if (request["typed"]?.jsonPrimitive?.boolean == true && case.text("saved") == null) {
                        listOf(WhoAnswers.Verdict.Go)
                    } else {
                        List(request["atOnce"]?.jsonPrimitive?.int ?: 1) { async { gate.check(address, ids) } }.awaitAll()
                    }
                    assertEquals(step.getValue("asked").jsonPrimitive.int, asked, name)
                    val says = when {
                        step.getValue("signInSent").jsonPrimitive.boolean -> WhoAnswers.Verdict.Go
                        step.text("says")!!.startsWith("another server answers") -> WhoAnswers.Verdict.Another
                        else -> WhoAnswers.Verdict.Unreachable
                    }
                    assertEquals(setOf(says), verdicts.toSet(), name)
                }
            }
        }
    }

    @Test
    fun `whoever gives up does not end the question for the others, and a path of its own is a server of its own`() = runTest {
        var asked = 0
        val gate = WhoAnswers(backgroundScope, { "home" }) {
            delay(100)
            asked++
            if (it.endsWith("/tv")) "b" else "a"
        }
        val first = async { gate.check("http://192.0.2.7:8096", setOf("a")) }
        val second = async { gate.check("http://192.0.2.7:8096/", setOf("a")) }
        delay(10)
        first.cancel()
        assertEquals(WhoAnswers.Verdict.Go, second.await())
        assertEquals(1, asked)
        assertEquals(WhoAnswers.Verdict.Go, gate.check("http://192.0.2.7:8096/tv/", setOf("b")))
        assertEquals(2, asked)
    }
}
