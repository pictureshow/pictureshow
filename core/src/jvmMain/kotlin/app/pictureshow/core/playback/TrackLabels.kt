/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.core.playback

import app.pictureshow.core.playback.MediaStream
import app.pictureshow.core.playback.MediaStreamType
import java.util.Locale
import java.util.regex.Pattern

// ISO-639-2/T codes that OpenJDK Locale.forLanguageTag echoes instead of mapping to English names.
private val iso6392TerminologyToPart1 = mapOf(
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

fun trackLanguage(language: String?): String? {
    if (language.isNullOrBlank() || language == "und") return null
    // Try the server's tag first: the JDK maps "fr" to "French" but echoes some ISO-639-2 codes ("fra" -> "fra").
    val rawTag = language.replace('_', '-')
    val tag = iso6392TerminologyToPart1[rawTag.lowercase()] ?: rawTag
    val display = Locale.forLanguageTag(tag).getDisplayLanguage(Locale.ENGLISH)
    if (display.isNotBlank() && !display.equals(tag, ignoreCase = true)) return display
    val normalized = StreamDefaults.language(language) ?: language
    val normalizedDisplay = Locale.forLanguageTag(normalized).getDisplayLanguage(Locale.ENGLISH)
    if (normalizedDisplay.isNotBlank() && !normalizedDisplay.equals(normalized, ignoreCase = true)) return normalizedDisplay
    return language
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
