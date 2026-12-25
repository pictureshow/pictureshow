/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.core

import app.pictureshow.core.playback.MediaSourceInfo
import app.pictureshow.core.playback.MediaStream
import app.pictureshow.core.playback.MediaStreamType

/**
 * The format badges a detail page shows for an item's default version, in a fixed order: resolution, dynamic range,
 * channel layout, spatial audio. Only what the server reported: VideoRangeType for the range, Channels/ChannelLayout for
 * the layout, AudioSpatialFormat (or, from servers before it existed, a Profile naming Atmos or DTS:X) for spatial audio.
 * SDR, stereo and unknown values add nothing; a badge that only says "ordinary" is noise.
 */
fun mediaBadges(source: MediaSourceInfo?): List<String> {
    if (source == null) return emptyList()
    val video = source.mediaStreams.firstOrNull { it.type == MediaStreamType.Video && !it.isExternal }
    val audio = source.mediaStreams.firstOrNull { it.type == MediaStreamType.Audio && it.index == source.defaultAudioStreamIndex }
        ?: source.mediaStreams.firstOrNull { it.type == MediaStreamType.Audio }
    return buildList {
        video?.let { stream ->
            // Scope and cropped 4K masters keep the width and lose height (3840x1600), so either axis counts.
            if ((stream.width ?: 0) >= 3200 || (stream.height ?: 0) >= 2000) add("4K")
            dynamicRangeName(stream.videoRangeType, stream.colorTransfer)?.takeIf { it != "SDR" }?.let(::add)
        }
        audio?.let { stream ->
            channelBadge(stream)?.let(::add)
            spatialBadge(stream)?.let(::add)
        }
    }
}

/** The badges for an item's default (first) version. */
fun mediaBadges(item: MediaItem): List<String> = mediaBadges(item.mediaSources.firstOrNull())

private fun channelBadge(stream: MediaStream): String? {
    val layout = stream.channelLayout?.lowercase().orEmpty()
    return when {
        layout.startsWith("7.1") || stream.channels == 8 -> "7.1"
        layout.startsWith("5.1") || stream.channels == 6 -> "5.1"
        else -> null
    }
}

private fun spatialBadge(stream: MediaStream): String? {
    val format = stream.audioSpatialFormat
    val profile = stream.profile.orEmpty()
    return when {
        format.equals("DolbyAtmos", ignoreCase = true) -> "Atmos"
        format.equals("DTSX", ignoreCase = true) -> "DTS:X"
        // A server that reports the field has decided, "None" included; only an older one falls back to the profile.
        format != null -> null
        // Not shown: how the server names it.
        profile.contains("Dolby Atmos", ignoreCase = true) -> "Atmos"
        profile.contains("DTS:X", ignoreCase = true) -> "DTS:X"
        else -> null
    }
}

/**
 * PLAY-17: on the page a viewing returned to after playing this film or episode to its natural end ([finished]), Play
 * reads "Play again", starts at the beginning, and Play from start isn't offered. A series or season keeps naming the
 * episode it plays; Stop and a SyncPlay group ending never set [finished].
 */
fun detailPlaysAgain(item: MediaItem, finished: Boolean): Boolean = finished && !item.isMissing && item.type !in setOf("Series", "Season")

/**
 * CAT-06b: the TV Detail primary pill. A Season page's header already names the episode it plays, so its pill says
 * only the verb and the time left ("Resume · 7m left", "Play"); a Series page names the episode by its code and name
 * ("Play S1 E1 · Slumber Party Panic") and, once it is in progress, by its code and the time left instead of the name
 * ("Resume S3 E6 · 7m left"), so the pill never ends in a cut-off name. The time is whole minutes rounded up
 * ([detailPillTimeLeft]). A film or an episode's own page says what is left too ("Resume · 1h 53m left"), and where it
 * stopped only when its length is unknown.
 */
/**
 * CAT-05d: the time left on a Detail pill in whole minutes, rounded up so the pill never promises less than is left
 * ("7m left" for 6m 48s, "1h 12m left", "1h left"). Null when nothing is in progress or the runtime is unknown.
 */
fun detailPillTimeLeft(item: MediaItem): String? {
    val position = item.userData.playbackPositionTicks
    if (position <= 0 || item.isMissing) return null
    val ticks = item.runTimeTicks?.takeIf { it in 1..864_000_000_000L } ?: return null
    return timeLeft((ticks - position.coerceAtMost(ticks)) / 10_000)
}

/** The same words for the player's bar: "1h 54m left" ([detailPillTimeLeft]). */
fun timeLeft(milliseconds: Long): String {
    val minutes = ((milliseconds.coerceAtLeast(0) + 59_999L) / 60_000L).coerceAtLeast(1)
    val h = minutes / 60
    val m = minutes % 60
    // For translators: how much of a film or episode is still to play: "1h 53m left".
    return tr("{time} left", "time" to hoursMinutes(h, m))
}

/** "Play", "Resume", and with the [code] of an episode "Play S1 E1", "Resume S1 E1". */
private fun playVerb(resumes: Boolean, code: String? = null): String = when {
    code != null -> if (resumes) tr("Resume {episode}", "episode" to code) else tr("Play {episode}", "episode" to code)
    // For translators: a button that goes on with a film or episode where the viewer stopped.
    resumes -> tr("Resume")
    else -> tr("Play")
}

fun detailPrimaryLabel(item: MediaItem, playItem: MediaItem?, finished: Boolean = false): String {
    val base = detailPlayLabel(item, playItem, finished)
    if (item.isMissing || detailPlaysAgain(item, finished) || playItem == null) return base
    val left = detailPillTimeLeft(playItem)
    if (item.type !in setOf("Series", "Season")) return if (left == null) base else playVerb(resumes = true) + " · " + left
    if (playItem.type != "Episode") return base
    return when (item.type) {
        "Season" -> listOfNotNull(playVerb(playItem.userData.playbackPositionTicks > 0), left).joinToString(" · ")
        // In progress, the time left replaces the episode's name: the name is what a narrow pill would cut.
        "Series" -> if (left == null) base else listOf(playVerb(resumes = true, episodeCode(playItem)), left).joinToString(" · ")
        else -> base
    }
}

/**
 * The primary detail action's words. A series or season names the episode Play will start ("Play S1 E1 · A Quiet
 * Morning", "Resume S1 E2 · Arrivals"), so nobody has to guess; a movie or episode keeps "Play" or "Resume from 12:34".
 */
fun detailPlayLabel(item: MediaItem, playItem: MediaItem?, finished: Boolean = false): String {
    // CAT-21: nothing plays an episode the library doesn't have; the primary says why instead.
    if (item.isMissing) return tr("Not in your library")
    if (detailPlaysAgain(item, finished)) return tr("Play again")
    val position = playItem?.userData?.playbackPositionTicks ?: 0
    if (playItem == null || item.type !in setOf("Series", "Season") || playItem.type != "Episode") {
        return if (position > 0) resumeLabel(position) else playVerb(resumes = false)
    }
    val name = episodeTitle(playItem).takeUnless(::isUntitled)
    // A date-numbered episode (a video channel's) has no code worth reading: "Play · {name}" (CAT-02b).
    return listOfNotNull(playVerb(position > 0, episodeCode(playItem)), name).joinToString(" · ")
}
