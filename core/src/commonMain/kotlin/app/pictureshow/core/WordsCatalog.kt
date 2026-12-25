/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.core

/** One language's gettext file. Empty entries and ones marked "fuzzy" (a translator should look again) are left out. */
internal class WordsCatalog private constructor(private val entries: Map<String, List<String>>, private val rule: PluralRule) {
    fun one(context: String?, text: String): String? = entries[key(context, text)]?.first()

    fun many(one: String, count: Int): String? {
        val forms = entries[key(null, one)] ?: return null
        return forms.getOrNull(rule.form(count))
    }

    companion object {
        private fun key(context: String?, text: String) = if (context == null) text else "$context\u0004$text"

        fun read(file: String): WordsCatalog {
            val entries = HashMap<String, List<String>>()
            var rule = PluralRule.english
            val fields = LinkedHashMap<String, StringBuilder>()
            var fuzzy = false
            var field: StringBuilder? = null

            fun keep() {
                if (fields.isEmpty()) return
                val text = fields["msgid"]?.toString()
                if (text != null) {
                    val forms = fields.filterKeys { it.startsWith("msgstr") }.values.map(StringBuilder::toString)
                    if (text.isEmpty() && fields["msgctxt"] == null) {
                        rule = forms.firstOrNull()?.lines()?.find { it.startsWith("Plural-Forms:") }?.let(PluralRule::read) ?: rule
                    } else if (!fuzzy && forms.isNotEmpty() && forms.all(String::isNotEmpty)) {
                        entries[key(fields["msgctxt"]?.toString(), text)] = forms
                    }
                }
                fields.clear()
                fuzzy = false
                field = null
            }

            file.lineSequence().map(String::trim).forEach { line ->
                when {
                    line.isEmpty() -> {
                        keep()
                        fuzzy = false
                    }

                    line.startsWith("#") -> {
                        // A comment opens the next entry, also where the blank line between them is missing.
                        if ("msgstr" in fields || "msgstr[0]" in fields) keep()
                        if (line.startsWith("#,") && "fuzzy" in line) fuzzy = true
                    }

                    line.startsWith("\"") -> field?.append(unquoted(line))

                    else -> {
                        val name = line.substringBefore(' ')
                        if (name == "msgctxt" || name == "msgid" && "msgid" in fields) keep()
                        field = StringBuilder(unquoted(line.substringAfter(' '))).also { fields[name] = it }
                    }
                }
            }
            keep()
            return WordsCatalog(entries, rule)
        }

        private fun unquoted(text: String): String {
            val inner = text.trim().removeSurrounding("\"")
            if ('\\' !in inner) return inner
            val out = StringBuilder()
            var at = 0
            while (at < inner.length) {
                val letter = inner[at++]
                if (letter != '\\' || at == inner.length) {
                    out.append(letter)
                } else {
                    out.append(
                        when (val escaped = inner[at++]) {
                            'n' -> '\n'
                            't' -> '\t'
                            'r' -> '\r'
                            else -> escaped
                        }
                    )
                }
            }
            return out.toString()
        }
    }
}

/**
 * Which form a number takes, in the words of the file's own Plural-Forms header: a C expression over n. Every value is a
 * number, and true is 1.
 */
internal class PluralRule private constructor(private val forms: Int, private val expression: (Int) -> Int) {
    fun form(count: Int): Int = expression(if (count < 0) -count else count).coerceIn(0, forms - 1)

    companion object {
        val english = PluralRule(2) { if (it == 1) 0 else 1 }

        fun read(header: String): PluralRule? {
            val forms = Regex("nplurals\\s*=\\s*(\\d+)").find(header)?.groupValues?.get(1)?.toIntOrNull()?.takeIf { it > 0 } ?: return null
            val text = header.substringAfter("plural=", "").substringBefore(';')
            return runCatching { PluralRule(forms, Reader(text).whole()) }.getOrNull()
        }

        private val levels = listOf(
            listOf("||"),
            listOf("&&"),
            listOf("==", "!="),
            listOf("<=", ">=", "<", ">"),
            listOf("+", "-"),
            listOf("*", "/", "%")
        )

        private fun apply(operator: String, a: Int, b: Int): Int = when (operator) {
            "==" -> truth(a == b)
            "!=" -> truth(a != b)
            "<=" -> truth(a <= b)
            ">=" -> truth(a >= b)
            "<" -> truth(a < b)
            ">" -> truth(a > b)
            "+" -> a + b
            "-" -> a - b
            "*" -> a * b
            "/" -> if (b == 0) 0 else a / b
            "%" -> if (b == 0) 0 else a % b
            "&&" -> truth(a != 0 && b != 0)
            else -> truth(a != 0 || b != 0)
        }

        private fun truth(value: Boolean) = if (value) 1 else 0
    }

    private class Reader(text: String) {
        private val parts = Regex("\\d+|n|\\|\\||&&|[=!<>]=|[-<>+*/%!?:()]").findAll(text).map(MatchResult::value).toList()
            .also { found -> require(found.joinToString("") == text.filterNot(Char::isWhitespace)) }
        private var at = 0

        fun whole(): (Int) -> Int = choice().also { require(at == parts.size) }

        private fun took(part: String) = (parts.getOrNull(at) == part).also { if (it) at++ }

        private fun choice(): (Int) -> Int {
            val test = joined(0)
            if (!took("?")) return test
            val yes = choice()
            require(took(":"))
            val no = choice()
            return { n -> if (test(n) != 0) yes(n) else no(n) }
        }

        private fun joined(level: Int): (Int) -> Int {
            if (level == levels.size) return single()
            var left = joined(level + 1)
            while (true) {
                val operator = levels[level].find(::took) ?: return left
                val before = left
                val right = joined(level + 1)
                left = { n -> apply(operator, before(n), right(n)) }
            }
        }

        private fun single(): (Int) -> Int {
            if (took("!")) {
                val inner = single()
                return { n -> truth(inner(n) == 0) }
            }
            if (took("(")) return choice().also { require(took(")")) }
            if (took("n")) return { it }
            val number = parts[at++].toInt()
            return { number }
        }
    }
}
