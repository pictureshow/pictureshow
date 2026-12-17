/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.core

import kotlin.math.min

/** A word of a title: where it sits in the title as written, and its letters folded for comparing. */
private data class TitleWord(val start: Int, val end: Int, val folded: String)

private fun foldLetter(letter: Char): Char = LETTER_FOLD[letter.uppercaseChar()]?.lowercaseChar() ?: letter.lowercaseChar()

/** Apostrophes sit inside a word ("Bob's" is "bobs"); anything else that isn't a letter or digit ends one. */
private fun titleWords(text: String): List<TitleWord> {
    val words = mutableListOf<TitleWord>()
    val folded = StringBuilder()
    var start = -1
    for (index in 0..text.length) {
        val char = text.getOrNull(index)
        when {
            char != null && char.isLetterOrDigit() -> {
                if (start < 0) start = index
                folded.append(foldLetter(char))
            }

            char == '\'' || char == '’' -> Unit

            start >= 0 -> {
                words += TitleWord(start, index, folded.toString())
                folded.clear()
                start = -1
            }
        }
    }
    return words
}

/** Slips a word of this length may hold: none in a short word, where one letter makes a different word. */
private fun slips(length: Int): Int = when {
    length < 4 -> 0
    length < 8 -> 1
    else -> 2
}

/** Letters added, dropped, replaced or swapped with a neighbour to get from [a] to [b], or null past [limit]. */
private fun editDistance(a: String, b: String, limit: Int): Int? {
    if (limit == 0) return if (a == b) 0 else null
    if (kotlin.math.abs(a.length - b.length) > limit) return null
    var beforeLast = IntArray(0)
    var last = IntArray(b.length + 1) { it }
    for (i in 1..a.length) {
        val row = IntArray(b.length + 1)
        row[0] = i
        for (j in 1..b.length) {
            val same = if (a[i - 1] == b[j - 1]) 0 else 1
            row[j] = minOf(last[j] + 1, row[j - 1] + 1, last[j - 1] + same)
            if (i > 1 && j > 1 && a[i - 1] == b[j - 2] && a[i - 2] == b[j - 1]) row[j] = min(row[j], beforeLast[j - 2] + 1)
        }
        beforeLast = last
        last = row
    }
    return last[b.length].takeIf { it <= limit }
}

private data class Correction(val text: String, val cost: Int, val spare: Int, val length: Int)

private fun correction(words: List<String>, title: String): Correction? {
    val parts = titleWords(title)
    if (parts.isEmpty()) return null
    val matches = words.mapIndexed { at, word ->
        val limit = slips(word.length)
        parts.indices.mapNotNull { index ->
            val part = parts[index].folded
            val whole = editDistance(word, part, limit)
            // The last word may still be being typed, so the start of a longer word counts too.
            val begun = if (at == words.lastIndex && word.length >= 4 && part.length > word.length) {
                (word.length - 1..word.length + 1).mapNotNull { editDistance(word, part.take(it), limit) }.minOrNull()
            } else {
                null
            }
            listOfNotNull(whole, begun).minOrNull()?.let { index to it }
        }.minByOrNull { it.second }
    }
    if (matches.all { it != null }) {
        val found = matches.filterNotNull()
        val first = found.minOf { it.first }
        val last = found.maxOf { it.first }
        return Correction(
            title.substring(parts[first].start, parts[last].end),
            found.sumOf { it.second },
            parts.size - (last - first + 1),
            title.length
        )
    }
    // "spiderman" for "Spider-Man", "bat man" for "Batman": the same letters with the gaps elsewhere.
    val joined = words.joinToString("")
    val cost = editDistance(joined, parts.joinToString("") { it.folded }, slips(joined.length)) ?: return null
    return Correction(title.substring(parts.first().start, parts.last().end), cost, 0, title.length)
}

/**
 * CAT-37: what a viewer who found nothing for [query] most likely meant, in the words of one of their own [titles], or
 * null when no title is close. Fewest slips first, then the title with least left over, then the shortest, then list order.
 */
fun correctedSearch(query: String, titles: List<String>): String? {
    val words = titleWords(query).map { it.folded }
    if (words.sumOf { it.length } < 4) return null
    val best = titles.mapNotNull { correction(words, it) }
        .minWithOrNull(compareBy<Correction> { it.cost }.thenBy { it.spare }.thenBy { it.length }) ?: return null
    return best.text.takeUnless { it.equals(normalizeSearch(query), ignoreCase = true) }
}
