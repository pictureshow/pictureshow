/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.core.playback

import app.pictureshow.core.Words
import app.pictureshow.core.locale
import app.pictureshow.core.playback.MediaStream
import app.pictureshow.core.playback.MediaStreamType
import java.util.Locale
import java.util.regex.Pattern

/**
 * The name of a track's language as a label shows it: in the viewer's language, with a capital, since French and Spanish
 * write "allemand". A tag the platform has no name for stays as the server wrote it.
 */
fun trackLanguage(language: String?): String? {
    val trimmed = language?.trim()
    if (trimmed.isNullOrEmpty() || trimmed.equals("und", ignoreCase = true)) return null
    val shownIn = Words.locale
    val name = languageName(trimmed, shownIn) ?: return trimmed
    return Words.given(name.replaceFirstChar { if (it.isLowerCase()) it.titlecase(shownIn) else it.toString() })
}

/** The name of a track's language in [shownIn], as that language writes it inside a sentence. */
fun trackLanguage(language: String?, shownIn: Locale): String? {
    val trimmed = language?.trim()
    if (trimmed.isNullOrEmpty() || trimmed.equals("und", ignoreCase = true)) return null
    return languageName(trimmed, shownIn) ?: trimmed
}

internal actual fun englishTrackLanguage(language: String?): String? = trackLanguage(language, Locale.ENGLISH)

private val twoLetterCodes: Map<String, String> by lazy {
    Locale.getISOLanguages().mapNotNull { code ->
        runCatching { Locale.forLanguageTag(code).isO3Language }.getOrNull()?.takeIf(String::isNotEmpty)?.let { it to code }
    }.toMap()
}

/** The platform knows every language's name in every other; null for a tag it has none for. */
private fun languageName(trimmed: String, shownIn: Locale): String? {
    // Files say "eng"; some platforms know that code's name in English only, and "en" in every language.
    if (shownIn.language != Locale.ENGLISH.language) {
        twoLetterCodes[canonicalIso6392Primary(trimmed)]?.let { code ->
            val name = Locale.forLanguageTag(code).getDisplayLanguage(shownIn)
            if (name.isNotBlank() && !name.equals(code, ignoreCase = true)) return name
        }
    }
    // Try the server's tag first: map ISO 639-2 B and T codes to ISO 639-1 so JDK/ICU never echoes them.
    val tag = iso6392ToPart1(trimmed)
    val display = Locale.forLanguageTag(tag).getDisplayLanguage(shownIn)
    if (display.isNotBlank() && !display.equals(tag.substringBefore('-'), ignoreCase = true)) return display
    val normalized = StreamDefaults.language(trimmed) ?: trimmed
    val normalizedTag = iso6392ToPart1(normalized)
    val normalizedDisplay = Locale.forLanguageTag(normalizedTag).getDisplayLanguage(shownIn)
    if (normalizedDisplay.isNotBlank() && !normalizedDisplay.equals(normalizedTag.substringBefore('-'), ignoreCase = true)) {
        return normalizedDisplay
    }
    return null
}

// Keep native assertions: ICU case folding expands category sets (for example U+0345), and word
// boundaries depend on surrounding text. Compile these fixed sets once, with full-string context.
private val trackPhrasePrefix = Pattern.compile("(?i)(?<![\\p{L}\\p{N}])(?<!\\bnon\\p{Pd})")
private val trackPhraseSuffix = Pattern.compile("(?i)(?![\\p{L}\\p{N}])")

private fun Pattern.matchesAt(value: String, index: Int): Boolean {
    val matcher = matcher(value)
    return matcher.find(index) && matcher.start() == index
}

// Android ICU performs full Unicode folding (ﬁ -> fi, ß -> ss); String.ignoreCase does not.
// Cache only the literal phrase: compiling Unicode boundary sets was the panel's hot path.
// A fresh Matcher keeps shared Patterns thread-safe and gives boundaries in original-string offsets.
private val trackPhrasePatterns = LinkedHashMap<String, Pattern>(32, .75f, true)

private fun trackPhrasePattern(value: String): Pattern = synchronized(trackPhrasePatterns) {
    trackPhrasePatterns[value] ?: Pattern.compile(Pattern.quote(value), Pattern.CASE_INSENSITIVE).also {
        trackPhrasePatterns[value] = it
        if (trackPhrasePatterns.size > 128) {
            val eldest = trackPhrasePatterns.keys.iterator()
            eldest.next()
            eldest.remove()
        }
    }
}

/** Match a complete metadata phrase without compiling Android ICU Unicode sets for every row/badge. */
fun trackMetadataNames(title: String, value: String): Boolean = title.names(value)

private fun String.names(value: String): Boolean {
    val matcher = trackPhrasePattern(value).matcher(this)
    var from = 0
    while (from <= length && matcher.find(from)) {
        val start = matcher.start()
        val end = matcher.end()
        if (trackPhrasePrefix.matchesAt(this, start) && trackPhraseSuffix.matchesAt(this, end)) return true
        // A rejected phrase may overlap a later valid one, as in non-Forced Forced Forced.
        from = start + 1
    }
    return false
}

/** JVM/Android locale and regex adapters for the shared composition policy. */
fun trackLabel(stream: MediaStream, trackNumber: Int? = null, showDefault: Boolean = true): String =
    trackLabelPolicy(stream, trackNumber, showDefault, ::trackLanguage, ::trackMetadataNames)

fun trackLabels(streams: List<MediaStream>): List<String> = trackLabelsPolicy(streams, ::trackLanguage, ::trackMetadataNames)

fun orderTrackStreams(
    type: MediaStreamType,
    streams: List<MediaStream>,
    preferredLanguages: List<String> = emptyList()
): List<MediaStream> = orderTrackStreamsPolicy(type, streams, preferredLanguages, ::trackLanguage)

fun trackMenuRows(
    type: MediaStreamType,
    streams: List<MediaStream>,
    preferredLanguages: List<String> = emptyList()
): List<Pair<Int, String>> = trackMenuRowsPolicy(type, streams, preferredLanguages, ::trackLanguage, ::trackMetadataNames)

/**
 * CAT-05a on JVM/Android: the facts for an item's first version (the one Play opens), with the audio and subtitle the
 * player would open ([openingAudioIndex], [openingSubtitleIndex]; [preferredLanguage] is the device language the player
 * passes, [captionLanguage] the PLAY-10 system-captions language, null when the TV's captions are off).
 */
fun detailMediaFacts(
    item: app.pictureshow.core.MediaItem,
    preferredLanguage: String,
    captionLanguage: String? = null
): app.pictureshow.core.DetailMediaFacts = detailMediaFacts(item.mediaSources.firstOrNull(), preferredLanguage, captionLanguage)

fun detailMediaFacts(
    source: MediaSourceInfo?,
    preferredLanguage: String,
    captionLanguage: String? = null
): app.pictureshow.core.DetailMediaFacts = app.pictureshow.core.detailMediaFactsPolicy(
    source,
    openingAudioIndex(source, preferredLanguage),
    openingSubtitleIndex(source, preferredLanguage, captionLanguage),
    ::trackLanguage,
    ::trackMetadataNames
)

/** CAT-05a for tracks already chosen: the audio and subtitle of [choice], named with their codecs. */
fun detailMediaFacts(source: MediaSourceInfo?, choice: PlayChoice): app.pictureshow.core.DetailMediaFacts =
    app.pictureshow.core.detailMediaFactsPolicy(
        source,
        choice.audioIndex ?: -1,
        choice.subtitleIndex ?: -1,
        ::trackLanguage,
        ::trackMetadataNames
    )

/**
 * The audio track Play opens. A remembered Audio Off (-1) is pinned before any media opens ([PlaybackClient]) to
 * [TrackSelection.audioIndex] (the file's default, else the first track); otherwise [StreamDefaults.choose].
 */
fun openingAudioIndex(source: MediaSourceInfo?, preferredLanguage: String): Int {
    val streams = source?.mediaStreams.orEmpty()
    val server = source?.defaultAudioStreamIndex
    return if (server != null && server < 0) {
        TrackSelection.audioIndex(streams, null, server)
    } else {
        StreamDefaults.choose(streams, MediaStreamType.Audio, server, preferredLanguage)
    }
}

/**
 * The subtitle Play opens: with the TV's captions on ([captionLanguage], PLAY-10) the player fills a missing server
 * choice with [captionSubtitleIndex]; otherwise, and when that finds nothing, the server's choice.
 */
fun openingSubtitleIndex(source: MediaSourceInfo?, preferredLanguage: String, captionLanguage: String?): Int {
    if (source != null && captionLanguage != null) captionSubtitleIndex(source, captionLanguage)?.let { return it }
    return StreamDefaults.choose(
        source?.mediaStreams.orEmpty(),
        MediaStreamType.Subtitle,
        source?.defaultSubtitleStreamIndex,
        preferredLanguage
    )
}
