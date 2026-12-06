/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.core

import kotlinx.serialization.KSerializer
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.nullable
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.PrimitiveSerialDescriptor
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder

/**
 * CAT-34: text a viewer reads as the server sent it. Metadata providers hand Jellyfin overviews and names with HTML in
 * them ("Marceline&#39;s", "Tom &amp; Jerry", "<i>Ash</i> returns.<br>Part two"), which the server passes on untouched.
 * Named and numeric entities become their characters, `<br>` and `</p>` become a line break, every other tag goes,
 * and runs of blank lines collapse to one. Plain text comes back unchanged. Executed by `detail-family.json`
 * (`server-text`).
 */
fun decodeServerText(text: String): String {
    if ('&' !in text && '<' !in text) return text
    val withBreaks = text.replace(LINE_BREAK_TAG, "\n").replace(TAG, "")
    val decoded = ENTITY.replace(withBreaks) { match ->
        val body = match.groupValues[1]
        val code = when {
            body.startsWith("#x") || body.startsWith("#X") -> body.drop(2).toIntOrNull(16)
            body.startsWith("#") -> body.drop(1).toIntOrNull()
            else -> NAMED_ENTITIES[body]
        }
        if (code == null || code !in 1..0x10FFFF || code in 0xD800..0xDFFF) match.value else codePointString(code)
    }
    return decoded.replace(BLANK_LINES, "\n\n").trim()
}

private fun codePointString(code: Int): String = if (code < 0x10000) {
    code.toChar().toString()
} else {
    val offset = code - 0x10000
    charArrayOf((0xD800 + (offset shr 10)).toChar(), (0xDC00 + (offset and 0x3FF)).toChar()).concatToString()
}

private val LINE_BREAK_TAG = Regex("""<\s*(br\s*/?|/\s*p\s*)>""", RegexOption.IGNORE_CASE)
private val TAG = Regex("""</?[A-Za-z][^<>]*>""")
private val ENTITY = Regex("""&(#[0-9]{1,7}|#[xX][0-9A-Fa-f]{1,6}|[A-Za-z][A-Za-z0-9]{1,31});""")
private val BLANK_LINES = Regex("""[ \t]*\n[ \t]*\n(?:[ \t]*\n)+""")

/** The entities metadata providers actually send; anything else is left as written rather than guessed at. */
private val NAMED_ENTITIES = mapOf(
    "amp" to '&'.code, "lt" to '<'.code, "gt" to '>'.code, "quot" to '"'.code, "apos" to '\''.code,
    "nbsp" to 0xA0, "ndash" to 0x2013, "mdash" to 0x2014, "hellip" to 0x2026, "lsquo" to 0x2018, "rsquo" to 0x2019,
    "ldquo" to 0x201C, "rdquo" to 0x201D, "laquo" to 0xAB, "raquo" to 0xBB, "copy" to 0xA9, "reg" to 0xAE,
    "trade" to 0x2122, "deg" to 0xB0, "middot" to 0xB7, "bull" to 0x2022, "times" to 0xD7, "eacute" to 0xE9,
    "egrave" to 0xE8, "ecirc" to 0xEA, "euml" to 0xEB, "aacute" to 0xE1, "agrave" to 0xE0, "acirc" to 0xE2,
    "auml" to 0xE4, "aring" to 0xE5, "atilde" to 0xE3, "ccedil" to 0xE7, "iacute" to 0xED, "iuml" to 0xEF,
    "ntilde" to 0xF1, "oacute" to 0xF3, "ocirc" to 0xF4, "ouml" to 0xF6, "otilde" to 0xF5, "oslash" to 0xF8,
    "uacute" to 0xFA, "ugrave" to 0xF9, "uuml" to 0xFC, "szlig" to 0xDF, "Eacute" to 0xC9, "Aacute" to 0xC1,
    "Ouml" to 0xD6, "Uuml" to 0xDC, "Auml" to 0xC4, "Ntilde" to 0xD1, "Ccedil" to 0xC7, "iexcl" to 0xA1,
    "iquest" to 0xBF, "euro" to 0x20AC, "pound" to 0xA3, "yen" to 0xA5, "cent" to 0xA2, "frac12" to 0xBD,
    "frac14" to 0xBC, "frac34" to 0xBE, "shy" to 0xAD
)

/**
 * [decodeServerText] where the wire text enters the model, so every screen, platform and cache reads it decoded. A cached
 * item read back through here comes out the same unless its decoded text itself spells an entity, which providers don't.
 */
object ServerTextSerializer : KSerializer<String> {
    override val descriptor: SerialDescriptor = PrimitiveSerialDescriptor("app.pictureshow.core.ServerText", PrimitiveKind.STRING)
    override fun deserialize(decoder: Decoder): String = decodeServerText(decoder.decodeString())
    override fun serialize(encoder: Encoder, value: String) = encoder.encodeString(value)
}

/** [ServerTextSerializer] for a field the server may leave out or send as null. */
object OptionalServerTextSerializer : KSerializer<String?> by ServerTextSerializer.nullable

/** [ServerTextSerializer] for each line of a list (taglines). */
object ServerTextListSerializer : KSerializer<List<String>> by ListSerializer(ServerTextSerializer)
