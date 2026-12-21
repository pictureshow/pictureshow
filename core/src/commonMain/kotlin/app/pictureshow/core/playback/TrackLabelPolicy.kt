/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.core.playback

// Exact generated names only: a real title can contain any of these words.
// Sources, matching contract and porting vectors: spec/features/track-labels.md.
private val muxerHandlerNames = setOf(
    "core media audio",
    "core media video",
    "core media text",
    "core media subtitle",
    "core media closed caption",
    "core media metadata",
    "datahandler",
    "picturehandler",
    "videohandler",
    "soundhandler",
    "closedcaptionhandler",
    "subtitlehandler",
    "hinthandler",
    "timecodehandler",
    "gopro met",
    "cam meta",
    "cam dbgi",
    "gpac iso video handler",
    "gpac iso auxiliary video handler",
    "gpac iso picture sequence handler",
    "gpac iso audio handler",
    "gpac iso hint handler",
    "gpac timed metadata handler",
    "gpac mpeg-4 od handler",
    "gpac mpeg-4 ocr handler",
    "gpac mpeg-4 scene description handler",
    "gpac mpeg-4 mpeg-7 handler",
    "gpac mpeg-4 oci handler",
    "gpac mpeg-4 ipmp handler",
    "gpac mpeg-4 mpeg-j handler",
    "gpac streaming text handler",
    "gpac mpeg subtitle handler",
    "gpac dims handler",
    "gpac tmcd handler",
    "gpac isomedia handler"
)
private val lavfIdentifier = Regex("lavf(?:[0-9]+\\.[0-9]+\\.[0-9]+)?")

private fun isMuxerHandlerName(title: String): Boolean {
    val lower = title.lowercase()
    return lower in muxerHandlerNames || lavfIdentifier.matches(lower)
}

private val redundantTitleNoise = Regex(
    "(?i)\\b(?:" +
        // "48.000 kHz", "125 KiBs", "@ 640 Kbps", "24-bit": the file's numbers, not a name for the track.
        "\\d+(?:\\.\\d+)?\\s*(?:k?hz|kbps|kbs|kb/s|kibs|kib/s|mbps|mb/s)|(?:16|24|32)[\\s-]?bit|" +
        "(?:dts|ddp?|aac)\\+?[1257]\\.[01]|dts(?:-hd)?\\s+master\\s+audio|" +
        "dolby\\s+digital\\s+plus|dolby\\s+digital|dolby\\s+atmos|dolby\\s+truehd|dts-hd\\s*ma|dts-hd|" +
        "e-?ac-?3|ac-?3|ddp|dd\\+|dd|dts|truehd|aac|flac|opus|mp3|mp2|pcm|lpcm|vorbis|alac|" +
        "subrip|srt|pgssub|pgs|hdmv_pgs_subtitle|vobsub|dvdsub|dvd_subtitle|mov_text|ass|ssa|webvtt|vtt|" +
        "mono|stereo|surround|7\\.1|5\\.1|2\\.1|2\\.0|1\\.0|[1-8]ch|" +
        "audio|subtitle|subtitles|track" +
        ")\\b"
)

private val titleSeparators = Regex("[\\s\\-·•()\\[\\]{}/,:|+@]+")

private fun stripWord(text: String, word: String): String =
    text.replace(Regex("(?i)(?<![\\p{L}\\p{N}])(?<!\\bnon\\p{Pd})${Regex.escape(word)}(?![\\p{L}\\p{N}])"), " ")

private fun isRedundantTrackTitle(
    title: String,
    language: String,
    rawLanguage: String?,
    format: String,
    stripDefault: Boolean,
    stripForced: Boolean,
    stripSdh: Boolean,
    stripExternal: Boolean
): Boolean {
    var rest = title
    listOfNotNull(language, rawLanguage?.takeIf(String::isNotBlank), format.takeIf(String::isNotBlank)).forEach { token ->
        rest = rest.replace(Regex("(?i)(?<![\\p{L}\\p{N}])${Regex.escape(token)}(?![\\p{L}\\p{N}])"), " ")
    }
    rest = redundantTitleNoise.replace(rest, " ")
    if (stripDefault) rest = stripWord(rest, "default")
    if (stripForced) rest = stripWord(rest, "forced")
    if (stripSdh) rest = stripWord(rest, "sdh")
    if (stripExternal) rest = stripWord(rest, "external")
    return titleSeparators.replace(rest, "").isEmpty()
}

private val numericChannelLayout = Regex("[1-9][0-9]*\\.[0-9]+(?:\\([^()]+\\))?")
private val namedChannelLayouts = setOf("quad", "quad(side)", "hexagonal", "octagonal", "cube", "hexadecagonal", "binaural")

private fun audioChannelLabel(stream: MediaStream): String {
    if (stream.type != MediaStreamType.Audio) return ""
    // PlaybackInfo can rewrite the channel count while leaving the source layout intact.
    val layout = stream.channelLayout?.trim()?.lowercase().orEmpty()
    return when {
        layout == "stereo" || layout == "2.0" -> " stereo"
        layout == "mono" || layout == "1.0" -> " mono"
        layout == "downmix" -> " stereo downmix"
        layout in namedChannelLayouts -> " $layout"
        numericChannelLayout.matches(layout) -> " ${layout.substringBefore('(')}"
        else -> when (stream.channels) {
            1 -> " mono"
            2 -> " stereo"
            6 -> " 5.1"
            8 -> " 7.1"
            null -> ""
            else -> " ${stream.channels} channels"
        }
    }
}

internal data class SubtitleTrackRoles(val forced: Boolean, val hearingImpaired: Boolean, val external: Boolean)

private val negatedSubtitleRoles = Regex("(?i)\\b(?:non|not)[\\s\\p{Pd}]+(?:forced|sdh|external)\\b")

internal fun subtitleTrackRoles(stream: MediaStream, names: (String, String) -> Boolean): SubtitleTrackRoles {
    val title = stream.title?.takeUnless(::isMuxerHandlerName)
        ?.let { negatedSubtitleRoles.replace(it, " ") }.orEmpty()
    val subtitle = stream.type == MediaStreamType.Subtitle
    return SubtitleTrackRoles(
        forced = stream.isForced || (subtitle && title.isNotEmpty() && names(title, "Forced")),
        hearingImpaired = stream.isHearingImpaired || (subtitle && title.isNotEmpty() && names(title, "SDH")),
        external = stream.isExternal || stream.isExternalUrl || (subtitle && title.isNotEmpty() && names(title, "External"))
    )
}

/**
 * A track's language names it; without one the server's title or the codec/channel description carries the label,
 * and [trackNumber] keeps same-looking tracks apart. "Default" appears only when [showDefault] says it
 * distinguishes this track in its list.
 *
 * When a language is present, it always stays the leading segment ("English · AC-3 5.1 · Default") so every row in a
 * chooser shares one title/subtitle shape; server titles that only repeat language, codec, channels or flags are dropped,
 * while genuinely descriptive titles (commentary, audio description) stay in the subtitle.
 */
fun trackLabelPolicy(
    stream: MediaStream,
    trackNumber: Int? = null,
    showDefault: Boolean = true,
    languageName: (String?) -> String?,
    names: (String, String) -> Boolean
): String = buildList {
    val codec = when (val tag = stream.codec?.trim()?.takeIf(String::isNotEmpty)?.lowercase()) {
        "eac3" -> "E-AC-3"
        "ac3" -> "AC-3"
        "truehd" -> "TrueHD"
        "dts" -> "DTS"
        "subrip", "srt" -> "SRT"
        "hdmv_pgs_subtitle", "pgssub", "pgs" -> "PGS"
        "dvd_subtitle", "dvdsub", "vobsub" -> "VobSub"
        "mov_text" -> "mov_text"
        "opus" -> "Opus"
        else -> tag?.uppercase()
    }
    val format = codec?.plus(audioChannelLabel(stream))
    val language = languageName(stream.language)
    val title = stream.title?.takeIf { it.isNotBlank() && !isMuxerHandlerName(it) }
    val roles = subtitleTrackRoles(stream, names)
    val isForced = roles.forced
    val isSdh = roles.hearingImpaired
    val isExternal = roles.external
    val descriptiveTitle = title?.takeIf { candidate ->
        if (language == null) {
            true
        } else {
            !candidate.equals(language, true) &&
                !candidate.equals(format, true) &&
                !isRedundantTrackTitle(
                    candidate,
                    language,
                    stream.language,
                    format.orEmpty(),
                    stripDefault = stream.isDefault,
                    stripForced = isForced,
                    stripSdh = isSdh,
                    stripExternal = isExternal
                )
        }
    }
    if (language != null) add(language)
    if (language == null && title != null) add(title)
    if (format != null && (language != null || title == null || !names(title, format))) add(format)
    if (language != null) descriptiveTitle?.let(::add)
    if (stream.type != MediaStreamType.Subtitle) {
        if (format == null) add("Unknown format" + audioChannelLabel(stream))
        if (language == null && trackNumber != null) add("Track $trackNumber")
    }
    fun badge(word: String, enabled: Boolean) {
        val alreadyNamed = descriptiveTitle?.let { names(it, word) } == true
        if (enabled && !alreadyNamed) add(word)
    }
    badge("Default", showDefault && stream.isDefault)
    badge("Forced", isForced)
    badge("SDH", isSdh)
    badge("External", isExternal)
    if (isEmpty()) add(trackNumber?.let { "Track $it" } ?: "Unknown format")
}.joinToString(" · ")

/**
 * Labels for a whole chooser list. Track numbers distinguish otherwise identical rows, and "Default" is
 * kept only for a list where exactly one track is the default, where it actually distinguishes that track.
 */
fun trackLabelsPolicy(streams: List<MediaStream>, languageName: (String?) -> String?, names: (String, String) -> Boolean): List<String> {
    val defaults = streams.count { it.isDefault }
    val labels = streams.mapIndexed { position, stream ->
        trackLabelPolicy(stream, trackNumber = position + 1, showDefault = defaults == 1 && streams.size > 1, languageName, names)
    }
    // Use menu order, never an invented language/role. Resolve collisions again in case a server title
    // itself contains one of these suffixes. Every appended number is unique within this chooser.
    var distinct = labels
    while (distinct.toSet().size != distinct.size) {
        val duplicates = distinct.groupingBy { it }.eachCount().filterValues { it > 1 }.keys
        distinct = distinct.mapIndexed { position, label -> if (label in duplicates) "$label · Track ${position + 1}" else label }
    }
    return distinct
}

/**
 * PLAY-08/PLAY-32: orders tracks for a chooser. Both types put the viewer's [preferredLanguages] first, in the order
 * given, then the remaining named languages alphabetically, then tracks with no known language last; the original
 * order breaks ties within a language. Callers pass, for subtitles, the preferred subtitle language, then the preferred
 * audio language, then the device language; for audio, the preferred audio language, then the device language. The
 * Off row (subtitles) is added by [trackMenuRowsPolicy] and always comes first.
 */
fun orderTrackStreamsPolicy(
    type: MediaStreamType,
    streams: List<MediaStream>,
    preferredLanguages: List<String>,
    languageName: (String?) -> String?
): List<MediaStream> {
    if ((type != MediaStreamType.Subtitle && type != MediaStreamType.Audio) || streams.size <= 1) return streams
    val preferred = buildList {
        preferredLanguages.forEach { raw ->
            val trimmed = raw.trim()
            if (trimmed.isNotEmpty()) {
                val key = (languageName(trimmed) ?: trimmed).lowercase()
                if (key.isNotEmpty() && key != "und" && key !in this) add(key)
            }
        }
    }
    return streams.withIndex().sortedWith(
        compareBy<IndexedValue<MediaStream>>(
            { indexed ->
                val name = languageName(indexed.value.language)?.lowercase()
                val prefIndex = if (name != null) preferred.indexOf(name) else -1
                when {
                    prefIndex >= 0 -> prefIndex
                    name != null -> preferred.size
                    else -> preferred.size + 1
                }
            },
            { indexed -> languageName(indexed.value.language)?.lowercase() ?: "\uFFFF" },
            { indexed -> indexed.index }
        )
    ).map { it.value }
}

/**
 * PLAY-08: one core entry point for track chooser rows (order + labels + Off row for subtitles).
 * Executed by `spec/vectors/track-lists.json`.
 */
fun trackMenuRowsPolicy(
    type: MediaStreamType,
    streams: List<MediaStream>,
    preferredLanguages: List<String>,
    languageName: (String?) -> String?,
    names: (String, String) -> Boolean
): List<Pair<Int, String>> {
    val ordered = orderTrackStreamsPolicy(type, streams, preferredLanguages, languageName)
    val labels = trackLabelsPolicy(ordered, languageName, names)
    val rows = ordered.mapIndexed { i, stream -> stream.index to labels[i] }
    return if (type == MediaStreamType.Subtitle && rows.isNotEmpty()) listOf(-1 to "Off") + rows else rows
}
