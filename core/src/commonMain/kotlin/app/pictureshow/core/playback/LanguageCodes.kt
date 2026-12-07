/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.core.playback

/**
 * ISO 639-2 bibliographic (B) to terminology (T) code equivalence: all 20 pairs defined by ISO 639-2.
 * Jellyfin and media containers mix B and T tags (e.g. `fre`/`fra`, `ger`/`deu`, `chi`/`zho`), which name the
 * exact same language and must match in track carry, preferred-language order and track labels.
 */
internal val iso6392BibliographicToTerminology: Map<String, String> = mapOf(
    "alb" to "sqi",
    "arm" to "hye",
    "baq" to "eus",
    "bur" to "mya",
    "chi" to "zho",
    "cze" to "ces",
    "dut" to "nld",
    "fre" to "fra",
    "geo" to "kat",
    "ger" to "deu",
    "gre" to "ell",
    "ice" to "isl",
    "mac" to "mkd",
    "mao" to "mri",
    "may" to "msa",
    "per" to "fas",
    "rum" to "ron",
    "slo" to "slk",
    "tib" to "bod",
    "wel" to "cym"
)

/**
 * ISO 639-2/T codes that OpenJDK's `Locale.forLanguageTag` echoes instead of resolving to English display names.
 * Paired with [iso6392BibliographicToTerminology], both B and T tags map to one ISO 639-1 tag for display lookup.
 */
internal val iso6392TerminologyToPart1: Map<String, String> = mapOf(
    "bod" to "bo",
    "ces" to "cs",
    "cym" to "cy",
    "deu" to "de",
    "ell" to "el",
    "eus" to "eu",
    "fas" to "fa",
    "fra" to "fr",
    "hye" to "hy",
    "isl" to "is",
    "kat" to "ka",
    "mkd" to "mk",
    "mri" to "mi",
    "msa" to "ms",
    "mya" to "my",
    "nld" to "nl",
    "ron" to "ro",
    "slk" to "sk",
    "sqi" to "sq",
    "zho" to "zh"
)

/** Canonicalises the primary language subtag (case-insensitive) from ISO 639-2/B to ISO 639-2/T. */
internal fun canonicalIso6392Primary(code: String): String =
    iso6392BibliographicToTerminology[code.lowercase()] ?: code.lowercase()

/** Maps any ISO 639-2 B or T code in the 20-pair set to its ISO 639-1 tag; leaves all other tags unchanged. */
internal fun iso6392ToPart1(tag: String): String {
    val normalized = tag.replace('_', '-')
    val primary = normalized.substringBefore('-')
    val part1 = iso6392TerminologyToPart1[canonicalIso6392Primary(primary)] ?: return normalized
    return if ('-' in normalized) "$part1-${normalized.substringAfter('-')}" else part1
}
