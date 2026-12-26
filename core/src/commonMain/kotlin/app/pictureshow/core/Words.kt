/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.core

import kotlin.concurrent.Volatile

/**
 * What Pictureshow says, in the viewer's language (spec/words/README.md). The English sentence is the key, so a sentence
 * nobody has translated yet shows in English. Text is looked up when it is shown: never keep the answer in a constant.
 */
fun tr(text: String, vararg values: Pair<String, Any?>): String = Words.say(null, text, values)

/** [tr] for a word with more than one job; [context] says which this is, for the translator only. */
fun trIn(context: String, text: String, vararg values: Pair<String, Any?>): String = Words.say(context, text, values)

/** A sentence that changes with a number. {n} is [count]; the language decides how many forms there are. */
fun trn(count: Int, one: String, other: String, vararg values: Pair<String, Any?>): String =
    Words.count(count, one, other, arrayOf("n" to count, *values))

object Words {
    const val ENGLISH = "en"

    /** Made-up languages that mark and lengthen everything translated, so what was missed shows at once. */
    const val TEST = "en-XA"
    const val TEST_RIGHT_TO_LEFT = "ar-XB"

    private class Spoken(val language: String, val catalog: WordsCatalog?)

    @Volatile private var spoken = Spoken(ENGLISH, null)

    val language: String get() = spoken.language
    val isTest: Boolean get() = isTest(language)
    val rightToLeft: Boolean get() = readsRightToLeft(language)

    /** Speaks [language] from now on, out of the text of its file. */
    fun use(language: String, file: String? = null) {
        spoken = Spoken(language, file?.let(WordsCatalog::read))
    }

    fun isTest(language: String) = language == TEST || language == TEST_RIGHT_TO_LEFT

    fun readsRightToLeft(language: String) =
        language.substringBefore('-').lowercase() in setOf("ar", "ckb", "dv", "fa", "he", "ps", "sd", "ug", "ur", "yi")

    /** The first of [wanted] the app speaks, by region, then script, then language, then a neighbour's; null for none. */
    fun pick(wanted: List<String>, spoken: Collection<String>): String? = wanted.firstNotNullOfOrNull { tag ->
        val asked = canonical(tag)
        val steps = generateSequence(asked) { it.substringBeforeLast('-', "").ifEmpty { null } }
        steps.firstNotNullOfOrNull { step -> spoken.find { canonical(it) == step } }
            // Another script is another written language: Traditional never stands in for Simplified.
            ?: spoken.find { !isTest(it) && !asked.startsWith("zh") && it.substringBefore('-').equals(asked.substringBefore('-'), true) }
    }

    private fun canonical(tag: String): String {
        val parts = tag.replace('_', '-').split('-').filter(String::isNotEmpty)
        val language = when (val first = parts.firstOrNull()?.lowercase().orEmpty()) {
            "no" -> "nb"
            "iw" -> "he"
            "in" -> "id"
            else -> first
        }
        val rest = parts.drop(1).map(String::lowercase)
        if (language == "zh" && rest.none { it == "hans" || it == "hant" }) {
            val script = if (rest.any { it == "tw" || it == "hk" || it == "mo" }) "hant" else "hans"
            return (listOf("zh", script) + rest).joinToString("-")
        }
        return (listOf(language) + rest).joinToString("-")
    }

    /** A word the platform translated itself (a language's name, a date), marked in a test language like any other. */
    fun given(text: String): String = if (isTest) lengthened(text) else text

    internal fun say(context: String?, text: String, values: Array<out Pair<String, Any?>>): String {
        val now = spoken
        return fill(now, now.catalog?.one(context, text)?.takeIf { fits(it, values) } ?: text, values)
    }

    internal fun count(count: Int, one: String, other: String, values: Array<out Pair<String, Any?>>): String {
        val now = spoken
        val said = now.catalog?.many(one, count)?.takeIf { fits(it, values) }
        return fill(now, said ?: if (count == 1) one else other, values)
    }

    private val hole = Regex("\\{(\\w+)\\}")

    /** A translation asking for a name the sentence doesn't have would show its braces; English is better. */
    private fun fits(text: String, values: Array<out Pair<String, Any?>>) =
        hole.findAll(text).all { match -> values.any { it.first == match.groupValues[1] } }

    private fun fill(now: Spoken, text: String, values: Array<out Pair<String, Any?>>): String {
        val sentence = if (isTest(now.language)) lengthened(text) else text
        if (values.isEmpty()) return sentence
        val isolate = readsRightToLeft(now.language)
        return hole.replace(sentence) { match ->
            val value = values.find { it.first == match.groupValues[1] } ?: return@replace match.value
            // A name written the other way must not reorder the sentence around it.
            if (isolate && value.second is String) "\u2068${value.second}\u2069" else value.second.toString()
        }
    }

    /** At least a third longer in every word, accented, and in brackets: ⟦Laaánguuáágee⟧. */
    private fun lengthened(text: String): String {
        val backwards = language == TEST_RIGHT_TO_LEFT
        var at = 0
        val out = StringBuilder("⟦")
        (hole.findAll(text).map { it.range } + sequenceOf(text.length until text.length)).forEach { range ->
            out.append(
                word.replace(text.substring(at, range.first)) { match ->
                    val longer = longer(match.value)
                    // Android's own right-to-left test language turns each word around the same way.
                    if (backwards) "\u202E$longer\u202C" else longer
                }
            )
            out.append(text.substring(range.first, minOf(range.last + 1, text.length)))
            at = range.last + 1
        }
        return out.append("⟧").toString()
    }

    private val word = Regex("[\\p{L}\\p{N}'’]+")
    private const val PLAIN = "aeiouyAEIOUY"
    private const val ACCENTED = "áéíóúýÁÉÍÓÚÝ"

    private fun longer(word: String): String {
        val extra = (word.length + 2) / 3
        val grows = word.indexOfFirst { it in PLAIN }.takeIf { it >= 0 } ?: word.lastIndex
        return word.mapIndexed { index, letter ->
            val shown = PLAIN.indexOf(letter).let { if (it < 0) letter else ACCENTED[it] }
            if (index == grows) shown + shown.lowercase().repeat(extra) else shown.toString()
        }.joinToString("")
    }
}
