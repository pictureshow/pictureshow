/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.core

import app.pictureshow.core.playback.MediaSourceInfo
import app.pictureshow.core.playback.MediaStream
import app.pictureshow.core.playback.MediaStreamType
import app.pictureshow.core.playback.VideoRangeType
import app.pictureshow.core.playback.trackLabelPolicy
import app.pictureshow.core.playback.trackLabelsPolicy

/**
 * CAT-05a: one track summary on Detail. [label] is the player menu's label for that track without its Default badge
 * (spec/features/track-labels.md), so the page and the player never disagree; [others] counts the remaining tracks of
 * the same kind; [text] is what the chip shows ("English · AC-3 5.1 (+2)"). A file with subtitles but none chosen by
 * default is [off], and its [label] says so.
 */
data class TrackSummary(val label: String, val others: Int, val text: String, val off: Boolean = false)

/** CAT-05a: the file facts for the version Play would use: video badges in order, then audio and subtitle summaries. */
data class DetailMediaFacts(
    val badges: List<String>,
    val audio: TrackSummary?,
    val subtitle: TrackSummary?,
    /** What the page's facts line adds about the picture: its resolution, and its range unless that is the ordinary one. */
    val picture: List<String> = emptyList()
) {
    val isEmpty: Boolean get() = badges.isEmpty() && audio == null && subtitle == null
}

/**
 * Resolution class from the coded size. Either axis counts, because scope and cropped masters keep their width and lose
 * height (1920x804 is 1080p, 3840x1600 is 4K). Below 720p reads "SD"; no size, nothing.
 */
fun resolutionClass(width: Int?, height: Int?): String? {
    val w = width ?: 0
    val h = height ?: 0
    return when {
        w <= 0 && h <= 0 -> null
        w >= 6400 || h >= 4000 -> "8K"
        w >= 3200 || h >= 2000 -> "4K"
        w >= 1800 || h >= 1000 -> "1080p"
        w >= 1200 || h >= 700 -> "720p"
        else -> "SD"
    }
}

/** A video codec as viewers and other clients name it; an unknown codec is shown upper-cased, a blank one not at all. */
fun videoCodecName(codec: String?): String? = when (val c = codec?.trim()?.lowercase()) {
    null, "" -> null
    "hevc", "h265", "h.265" -> "HEVC"
    "h264", "avc", "h.264" -> "H.264"
    "av1" -> "AV1"
    "vp9" -> "VP9"
    "vp8" -> "VP8"
    "mpeg2video", "mpeg2" -> "MPEG-2"
    "mpeg4" -> "MPEG-4"
    "vc1" -> "VC-1"
    "msmpeg4v3" -> "DivX"
    else -> c.uppercase()
}

/**
 * The dynamic range from VideoRangeType. Dolby Vision outside Dolby's own rules (`DOVIInvalid`, profile 8.6 among it) is
 * named by the picture under it, which its [transfer] tells; that and unknown values otherwise say nothing.
 */
fun dynamicRangeName(range: VideoRangeType?, transfer: String?): String? = when (range) {
    VideoRangeType.DOVI, VideoRangeType.DOVIWithHDR10, VideoRangeType.DOVIWithHLG, VideoRangeType.DOVIWithSDR,
    VideoRangeType.DOVIWithEL, VideoRangeType.DOVIWithHDR10Plus, VideoRangeType.DOVIWithELHDR10Plus -> "Dolby Vision"
    VideoRangeType.HDR10Plus -> "HDR10+"
    VideoRangeType.HDR10 -> "HDR10"
    VideoRangeType.HLG -> "HLG"
    VideoRangeType.SDR -> "SDR"
    VideoRangeType.DOVIInvalid -> when (transfer?.lowercase()) {
        "smpte2084" -> "HDR10"
        "arib-std-b67" -> "HLG"
        else -> null
    }
    else -> null
}

private fun spatialAudioName(stream: MediaStream): String? {
    val format = stream.audioSpatialFormat
    val profile = stream.profile.orEmpty()
    return when {
        format.equals("DolbyAtmos", ignoreCase = true) -> "Atmos"
        format.equals("DTSX", ignoreCase = true) -> "DTS:X"
        format != null -> null
        // Not shown: how the server names it.
        profile.contains("Dolby Atmos", ignoreCase = true) -> "Atmos"
        profile.contains("DTS:X", ignoreCase = true) -> "DTS:X"
        else -> null
    }
}

private fun summary(label: String, others: Int, off: Boolean = false) =
    TrackSummary(label, others, if (others > 0) label + " (+$others)" else label, off)

/**
 * The Detail chip has one line, so a part of the track label that an earlier part already says goes: a track titled
 * "English AC3 5.1" reads "English AC3 5.1", not "English AC3 5.1 · AC-3 5.1". Compared without case or punctuation,
 * and only as whole words, so "ASS" stays beside "English Classic". The role badges and a "Track n" number always stay:
 * the label policy adds them only when nothing else says them ("Non-Forced" is not "Forced", PLAY-08).
 */
internal fun compactTrackLabel(label: String): String {
    val parts = label.split(" · ")
    val kept = mutableListOf<String>()
    // As the label policy writes them (TrackLabelPolicy.kt).
    val badges = setOf(tr("Forced"), tr("SDH"), tr("External"))
    val (before, after) = tr("Track {n}", "n" to "\n").split("\n")
    fun numbered(part: String) = part.startsWith(before) && part.endsWith(after)
    parts.forEach { part -> if (part in badges || numbered(part) || kept.none { saysWhole(it, part) }) kept += part }
    return kept.joinToString(" · ")
}

/** Whether [part], without case or punctuation, is a run of whole words of [earlier]. */
private fun saysWhole(earlier: String, part: String): Boolean {
    val needle = part.lowercase().filter { it.isLetterOrDigit() }
    if (needle.isEmpty()) return true
    val squeezed = StringBuilder()
    val starts = mutableSetOf<Int>()
    val ends = mutableSetOf<Int>()
    var inWord = false
    earlier.lowercase().forEach { c ->
        if (c.isLetterOrDigit()) {
            if (!inWord) starts += squeezed.length
            squeezed.append(c)
            inWord = true
        } else {
            if (inWord) ends += squeezed.length
            inWord = false
        }
    }
    if (inWord) ends += squeezed.length
    var from = 0
    while (true) {
        val at = squeezed.indexOf(needle, from)
        if (at < 0) return false
        if (at in starts && at + needle.length in ends) return true
        from = at + 1
    }
}

/**
 * A track's label in its own chooser, as the player's menu lists it ([trackLabelsPolicy]: menu order, "Track n" on
 * duplicates), without the Default badge the menu adds when exactly one track is the default.
 */
private fun menuLabel(
    tracks: List<MediaStream>,
    position: Int,
    languageName: (String?) -> String?,
    names: (String, String) -> Boolean
): String {
    val label = trackLabelsPolicy(tracks, languageName, names)[position]
    val badged = tracks[position].isDefault && tracks.count { it.isDefault } == 1 && tracks.size > 1
    if (!badged) return label
    // The badge is found by writing the label both ways, not by its word. What follows it is the number a duplicate gets.
    fun written(default: Boolean) = trackLabelPolicy(tracks[position], position + 1, default, languageName, names)
    return if (label.startsWith(written(true))) written(false) + label.removePrefix(written(true)) else label
}

/**
 * CAT-05a. [audioIndex] and [subtitleIndex] are the streams the player would open (the platform's default-stream policy,
 * `default-stream` vectors); -1 or an index not in the file means none. [languageName] and [names] are the same adapters
 * the player's track labels use.
 */
fun detailMediaFactsPolicy(
    source: MediaSourceInfo?,
    audioIndex: Int,
    subtitleIndex: Int,
    languageName: (String?) -> String?,
    names: (String, String) -> Boolean
): DetailMediaFacts {
    if (source == null) return DetailMediaFacts(emptyList(), null, null)
    val video = source.mediaStreams.firstOrNull { it.type == MediaStreamType.Video && !it.isExternal }
    val audios = source.mediaStreams.filter { it.type == MediaStreamType.Audio }
    val subtitles = source.mediaStreams.filter { it.type == MediaStreamType.Subtitle }
    val audioPosition = audios.indexOfFirst { it.index == audioIndex }
    val audio = audios.getOrNull(audioPosition)
    val badges = buildList {
        video?.let {
            resolutionClass(it.width, it.height)?.let(::add)
            videoCodecName(it.codec)?.let(::add)
            dynamicRangeName(it.videoRangeType, it.colorTransfer)?.let(::add)
        }
        audio?.let(::spatialAudioName)?.let(::add)
    }
    val audioSummary = audio?.let {
        summary(compactTrackLabel(menuLabel(audios, audioPosition, languageName, names)), audios.size - 1)
    }
    val subtitlePosition = subtitles.indexOfFirst { it.index == subtitleIndex }
    val subtitleSummary = when {
        subtitles.isEmpty() -> null
        subtitlePosition < 0 -> summary(trIn("subtitles", "Off"), subtitles.size, off = true)
        else -> summary(compactTrackLabel(menuLabel(subtitles, subtitlePosition, languageName, names)), subtitles.size - 1)
    }
    val picture = video?.let {
        val range = dynamicRangeName(it.videoRangeType, it.colorTransfer)
        listOfNotNull(resolutionClass(it.width, it.height), range.takeIf { range != "SDR" })
    }.orEmpty()
    return DetailMediaFacts(badges, audioSummary, subtitleSummary, picture)
}

/** CAT-05a: what a reader hears for the facts row, one sentence per group. */
fun detailMediaFactsSpoken(facts: DetailMediaFacts): String = buildList {
    if (facts.badges.isNotEmpty()) add(facts.badges.joinToString(", "))
    facts.audio?.let {
        val track = tr("Audio: {track}", "track" to it.label.replace(" · ", ", "))
        add(if (it.others == 0) track else "$track, " + trn(it.others, "{n} more audio track", "{n} more audio tracks"))
    }
    facts.subtitle?.let {
        if (it.off) {
            add(trn(it.others, "Subtitles: off, {n} available", "Subtitles: off, {n} available"))
        } else {
            val track = tr("Subtitles: {track}", "track" to it.label.replace(" · ", ", "))
            add(if (it.others == 0) track else "$track, " + trn(it.others, "{n} more subtitle", "{n} more subtitles"))
        }
    }
}.joinToString(". ")

/**
 * CAT-05a: the credits line. Directors then writers, each in server order with repeats dropped, two names at most and
 * "and n more" after; one person or the same people in both roles read "Written and directed by". Null when neither.
 */
fun detailCreditsLine(people: List<MediaPerson>): String? = detailCreditsChoices(people).firstOrNull()

/**
 * CAT-05a: the credits lines from longest to shortest, for a line that shows the longest one that fits whole and never
 * cuts a name: the full line, then the directors alone ("Directed by …"), then nothing. Empty when neither role is known.
 */
fun detailCreditsChoices(people: List<MediaPerson>): List<String> {
    fun names(type: String) = people.filter { it.type.equals(type, ignoreCase = true) }
        .map { it.name.trim() }.filter { it.isNotEmpty() }.distinct()
    fun list(all: List<String>): String = when {
        all.size <= 2 -> listed(all)
        else -> trn(
            all.size - 2,
            "{first}, {second} and {n} more",
            "{first}, {second} and {n} more",
            "first" to all[0],
            "second" to all[1]
        )
    }
    val directors = names("Director")
    val writers = names("Writer")
    val directed = directors.takeIf { it.isNotEmpty() }?.let { tr("Directed by {names}", "names" to list(it)) }
    val written = writers.takeIf { it.isNotEmpty() }?.let { tr("Written by {names}", "names" to list(it)) }
    val full = when {
        directors.isEmpty() && writers.isEmpty() -> null
        directors.isNotEmpty() && directors.toSet() == writers.toSet() -> tr("Written and directed by {names}", "names" to list(directors))
        else -> listOfNotNull(directed, written).joinToString(" · ")
    }
    return listOfNotNull(full, directed).distinct()
}

/** CAT-05a: the first tagline with text, trimmed; none for series pages that never send one. */
fun detailTagline(item: MediaItem): String? = item.taglines.firstNotNullOfOrNull { it.trim().takeIf(String::isNotEmpty) }

/**
 * CAT-05b: the Resume pill's progress. [fraction] in 0..1 (the card rule, [progress]); [remaining] is the runtime left
 * in the runtime label's words ("42m left"), absent when the runtime is unknown. Null when nothing is in progress.
 */
data class ResumeProgress(val fraction: Float, val remaining: String?)

fun resumeProgress(item: MediaItem): ResumeProgress? {
    val position = item.userData.playbackPositionTicks
    if (position <= 0 || item.isMissing) return null
    val ticks = item.runTimeTicks?.takeIf { it in 1..864_000_000_000L }
    val left = ticks?.let { (it - position.coerceAtMost(it)).coerceAtLeast(0) }
    val remaining = left?.let(::runtimeLabel)?.takeIf(String::isNotBlank)?.let { tr("{time} left", "time" to it) }
    return ResumeProgress(progress(item), remaining)
}
