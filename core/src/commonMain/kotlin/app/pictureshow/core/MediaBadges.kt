/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.core

import app.pictureshow.core.playback.MediaSourceInfo
import app.pictureshow.core.playback.MediaStream
import app.pictureshow.core.playback.MediaStreamType
import app.pictureshow.core.playback.VideoRangeType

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
            when (stream.videoRangeType) {
                VideoRangeType.DOVI, VideoRangeType.DOVIWithHDR10, VideoRangeType.DOVIWithHLG, VideoRangeType.DOVIWithSDR,
                VideoRangeType.DOVIWithEL, VideoRangeType.DOVIWithHDR10Plus, VideoRangeType.DOVIWithELHDR10Plus -> add("Dolby Vision")
                VideoRangeType.HDR10Plus -> add("HDR10+")
                VideoRangeType.HDR10 -> add("HDR10")
                VideoRangeType.HLG -> add("HLG")
                // DOVIInvalid: the server found unusable Dolby Vision metadata; claiming any range would be a guess.
                else -> Unit
            }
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
 * ([detailPillTimeLeft]). Every other page reads [detailPlayLabel].
 */
/**
 * CAT-05d: the time left on a Detail pill in whole minutes, rounded up so the pill never promises less than is left
 * ("7m left" for 6m 48s, "1h 12m left", "1h left"). Null when nothing is in progress or the runtime is unknown.
 */
fun detailPillTimeLeft(item: MediaItem): String? {
    val position = item.userData.playbackPositionTicks
    if (position <= 0 || item.isMissing) return null
    val ticks = item.runTimeTicks?.takeIf { it in 1..864_000_000_000L } ?: return null
    val left = (ticks - position.coerceAtMost(ticks)).coerceAtLeast(0)
    val minutes = ((left + 599_999_999L) / 600_000_000L).coerceAtLeast(1)
    val h = minutes / 60
    val m = minutes % 60
    val words = when {
        h == 0L -> "${m}m"
        m == 0L -> "${h}h"
        else -> "${h}h ${m}m"
    }
    return "$words left"
}

fun detailPrimaryLabel(item: MediaItem, playItem: MediaItem?, finished: Boolean = false): String {
    val base = detailPlayLabel(item, playItem, finished)
    if (item.isMissing || detailPlaysAgain(item, finished) || playItem?.type != "Episode") return base
    val left = detailPillTimeLeft(playItem)
    return when (item.type) {
        "Season" -> listOfNotNull(if (playItem.userData.playbackPositionTicks > 0) "Resume" else "Play", left).joinToString(" · ")
        // In progress, the time left replaces the episode's name: the name is what a narrow pill would cut.
        "Series" -> if (left == null) base else listOf(base.substringBefore(" · "), left).joinToString(" · ")
        else -> base
    }
}

/**
 * The primary detail action's words. A series or season names the episode Play will start ("Play S1 E1 · A Quiet
 * Morning", "Resume S1 E2 · Arrivals"), so nobody has to guess; a movie or episode keeps "Play" or "Resume from 12:34".
 */
fun detailPlayLabel(item: MediaItem, playItem: MediaItem?, finished: Boolean = false): String {
    // CAT-21: nothing plays an episode the library doesn't have; the primary says why instead.
    if (item.isMissing) return "Not in your library"
    if (detailPlaysAgain(item, finished)) return "Play again"
    val position = playItem?.userData?.playbackPositionTicks ?: 0
    if (playItem == null || item.type !in setOf("Series", "Season") || playItem.type != "Episode") {
        return if (position > 0) resumeLabel(position) else "Play"
    }
    val verb = if (position > 0) "Resume" else "Play"
    val name = episodeTitle(playItem).takeIf { it.isNotBlank() && it != "Untitled" }
    // A date-numbered episode (a video channel's) has no code worth reading: "Play · {name}" (CAT-02b).
    val code = episodeCode(playItem)
    return listOfNotNull(code?.let { "$verb $it" } ?: verb, name).joinToString(" · ")
}
