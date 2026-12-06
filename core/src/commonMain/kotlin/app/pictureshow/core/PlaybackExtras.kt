/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.core

import kotlin.math.ceil
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class Chapter(
    @SerialName("StartPositionTicks") val startTicks: Long = 0,
    @SerialName("Name") val name: String = "",
    @SerialName("ImageTag") val imageTag: String? = null
) {
    val startMs: Long get() = startTicks.coerceAtLeast(0) / 10_000
}

@Serializable
data class TrickplayInfo(
    @SerialName("Width") val width: Int = 0,
    @SerialName("Height") val height: Int = 0,
    @SerialName("TileWidth") val tileWidth: Int = 0,
    @SerialName("TileHeight") val tileHeight: Int = 0,
    @SerialName("ThumbnailCount") val thumbnailCount: Int = 0,
    @SerialName("Interval") val interval: Int = 0
)

@Serializable
enum class SegmentType { Unknown, Intro, Outro, Recap, Preview, Commercial }
enum class SegmentMode { Ask, Automatic, Off }

@Serializable
data class MediaSegment(
    @SerialName("Id") val id: String = "",
    @SerialName("Type") val type: SegmentType = SegmentType.Unknown,
    @SerialName("StartTicks") val startTicks: Long = 0,
    @SerialName("EndTicks") val endTicks: Long = 0
) {
    val startMs: Long get() = startTicks.coerceAtLeast(0) / 10_000
    val endMs: Long get() = endTicks.coerceAtLeast(0) / 10_000
}

/**
 * Chapter-derived segments sometimes inherit a DVD subtitle duration overflow. Never skip hours of
 * story because a server label looks valid: intro/recap/preview get a generous 10 minutes, credits
 * and commercial blocks 30 minutes. A segment must also end within a day (long recordings still
 * play normally). These are safety ceilings, not estimates of the video's real runtime.
 */
private fun MediaSegment.isPlausible(): Boolean {
    val maximumMs = when (type) {
        SegmentType.Intro, SegmentType.Recap, SegmentType.Preview -> 10 * 60_000L
        SegmentType.Outro, SegmentType.Commercial -> 30 * 60_000L
        SegmentType.Unknown -> return false
    }
    return startTicks >= 0 && endMs > startMs && endMs <= 24 * 60 * 60_000L && endMs - startMs <= maximumMs
}

/** Segment end is exclusive. Unknown, malformed and implausible server data never cause a seek. */
fun activeSegment(segments: List<MediaSegment>, positionMs: Long, modes: Map<SegmentType, SegmentMode> = emptyMap()): MediaSegment? =
    segments.filter {
        it.isPlausible() &&
            positionMs >= it.startMs &&
            positionMs < it.endMs &&
            modes[it.type] != SegmentMode.Off
    }.minByOrNull { it.startTicks }
fun creditsStartMs(durationMs: Long, segments: List<MediaSegment>): Long? = segments.filter {
    it.type == SegmentType.Outro && it.isPlausible() && it.startMs < durationMs
}.minOfOrNull { it.startMs }

/** From the credits, or for the last 10 seconds when there is no credits segment, so no story is cut. */
fun nextEpisodeTriggerMs(durationMs: Long, segments: List<MediaSegment>): Long? {
    if (durationMs <= 0) return null
    return creditsStartMs(durationMs, segments) ?: (durationMs - 10_000).coerceAtLeast(0)
}

/**
 * The number a next card shows, or null when its countdown is not running (TOUCH-13). A credits count is wall-clock
 * seconds until the physical end comes first; with no credits the card waits for the end. Either way the number is
 * real time at the current speed.
 */
fun nextEpisodeCardSeconds(
    wallSeconds: Long,
    creditsCountdown: Boolean,
    mediaLeftMs: Long,
    speed: Double,
    autoPlay: Boolean,
    ended: Boolean,
    suspended: Boolean
): Long? {
    if (!autoPlay || (suspended && !ended)) return null
    if (mediaLeftMs <= 0 || speed <= 0.0) return wallSeconds
    val toEnd = ceil(mediaLeftMs / speed / 1_000.0).toLong()
    return if (creditsCountdown) minOf(wallSeconds, toEnd) else toEnd
}

data class TrickplayTile(val info: TrickplayInfo, val sheet: Int, val column: Int, val row: Int)
fun trickplayTile(info: TrickplayInfo, positionMs: Long): TrickplayTile? {
    if (info.width !in 1..4096 ||
        info.height !in 1..4096 ||
        info.tileWidth !in 1..100 ||
        info.tileHeight !in 1..100 ||
        info.interval <= 0 ||
        info.thumbnailCount <= 0
    ) {
        return null
    }
    val frame = (positionMs.coerceAtLeast(0) / info.interval).coerceAtMost(info.thumbnailCount.toLong() - 1).toInt()
    val perSheet = info.tileWidth * info.tileHeight
    return TrickplayTile(info, frame / perSheet, frame % perSheet % info.tileWidth, frame % perSheet / info.tileWidth)
}

/** Match the selected media source; a different version's thumbnail timeline can be wrong. */
fun chooseTrickplay(item: MediaItem, mediaSourceId: String?, preferredWidth: Int): TrickplayInfo? {
    val normalizedSource = mediaSourceId?.replace("-", "")
    val widths = when {
        mediaSourceId == null -> item.trickplay.values.singleOrNull()
        item.trickplay[mediaSourceId] != null -> item.trickplay[mediaSourceId]
        else -> item.trickplay.entries.firstOrNull { (key, _) ->
            key.replace("-", "").equals(normalizedSource, ignoreCase = true)
        }?.value
    }
    val valid = widths.orEmpty().values.filter { trickplayTile(it, 0) != null }.sortedBy { it.width }
    return valid.firstOrNull { it.width >= preferredWidth } ?: valid.lastOrNull()
}

/** Active chapter at [positionMs], or null when [chapters] is empty or before the first chapter start. */
fun chapterAt(chapters: List<Chapter>, positionMs: Long): Chapter? {
    val clamped = positionMs.coerceAtLeast(0L)
    return chapters.lastOrNull { it.startMs <= clamped }
}

/**
 * PLAY-17/PLAY-30: whether the next-episode card will automatically start the next episode (either at credits
 * countdown zero or when physical playback ends under KeepScenes). Drives showing the countdown ring and remaining seconds.
 */
fun nextEpisodeWillAutoAdvance(
    countdownSeconds: Int,
    syncParticipating: Boolean,
    accessible: Boolean,
    foreground: Boolean,
    pauseLatched: Boolean,
    deferred: Boolean
): Boolean = countdownSeconds > 0 && !syncParticipating && !accessible && foreground && !pauseLatched && !deferred

/** Remaining fraction in 0..1 for the next-episode countdown ring. */
fun nextEpisodeCountdownProgress(remainingMs: Long, totalMs: Long): Float {
    if (totalMs <= 0L) return 0f
    return (remainingMs.coerceAtLeast(0L).toFloat() / totalMs.toFloat()).coerceIn(0f, 1f)
}
