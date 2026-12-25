/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.core

import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** spec/words/cases.json: the same answers on every platform. */
class WordsTest {
    private val spec = Json.parseToJsonElement(checkNotNull(javaClass.getResource("/words/cases.json")).readText()).jsonObject

    @AfterTest fun english() = Words.use(Words.ENGLISH)

    @Test fun everyCase() {
        val cases = spec.getValue("cases").jsonArray.map { it.jsonObject }
        assertEquals(cases.size, cases.map { it.text("id") }.toSet().size)
        assertTrue(cases.size > 50)
        val wrong = cases.mapNotNull { case ->
            val expected = case.getValue("expected").let { if (it is JsonNull) null else it.jsonPrimitive.content }
            val answer = answer(case.text("operation"), case.getValue("input").jsonObject)
            if (answer == expected) null else "${case.text("id")}: expected $expected, got $answer"
        }
        assertEquals(emptyList(), wrong)
    }

    private fun answer(operation: String, input: JsonObject): String? {
        input["language"]?.jsonPrimitive?.content?.let { language ->
            Words.use(language, spec.getValue("files").jsonObject[language]?.jsonPrimitive?.content)
        }
        return when (operation) {
            "say" -> {
                val values = input["values"]?.jsonObject.orEmpty().map { it.key to it.value.jsonPrimitive.content }.toTypedArray()
                val context = input["context"]?.jsonPrimitive?.content
                if (context == null) tr(input.text("text"), *values) else trIn(context, input.text("text"), *values)
            }

            "count" -> trn(input.getValue("count").jsonPrimitive.int, input.text("one"), input.text("other"))

            "pick" -> Words.pick(input.words("wanted"), input.words("spoken"))

            else -> error("Unknown operation $operation")
        }
    }

    /** A word at least a third longer than English finds what a long language would cut off. */
    @Test fun theTestLanguageLengthensEveryWord() {
        Words.use(Words.TEST)
        val said = tr("Clears out shows you gave up on. TV, HDR and 5.1").removeSurrounding("⟦", "⟧").split(' ')
        val plain = "Clears out shows you gave up on. TV, HDR and 5.1".split(' ')
        assertEquals(plain.size, said.size)
        plain.zip(said).forEach { (before, after) -> assertTrue(after.length * 3 >= before.length * 4 - 3, "$before became $after") }
    }

    /** Lists and numbers follow the language too, and a count can bring its own way of writing the number. */
    @Test fun listsAndNumbersAreWrittenAsTheLanguageDoes() {
        assertEquals(listOf("", "A", "A and B", "A, B and C"), (0..3).map { listed(listOf("A", "B", "C").take(it)) })
        assertEquals("1,234 shows", trn(1_234, "{n} show", "{n} shows", "n" to counted(1_234)))
        Words.use(
            "de",
            "msgid \"{some} and {last}\"\nmsgstr \"{some} und {last}\"\n"
        )
        assertEquals("A, B und C", listed(listOf("A", "B", "C")))
        assertEquals(listOf("1.234", "7,5", "2,00"), listOf(counted(1_234), decimal(7.5, 2), decimal(2.0, 2, fixed = true)))
    }

    /** A broken rule in a file falls back to counting as English does, and never to nothing. */
    @Test fun aBrokenPluralRuleCountsLikeEnglish() {
        Words.use(
            "xx",
            "msgid \"\"\nmsgstr \"Plural-Forms: nplurals=2; plural=n===;\\n\"\n\n" +
                "msgid \"{n} show\"\nmsgid_plural \"{n} shows\"\nmsgstr[0] \"{n} a\"\nmsgstr[1] \"{n} b\"\n"
        )
        assertEquals(listOf("0 b", "1 a", "2 b"), (0..2).map { trn(it, "{n} show", "{n} shows") })
    }

    private fun JsonObject.text(name: String) = (getValue(name) as JsonPrimitive).content
    private fun JsonObject.words(name: String) = getValue(name).jsonArray.map { it.jsonPrimitive.content }
}
