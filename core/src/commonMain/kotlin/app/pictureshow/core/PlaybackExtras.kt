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

/** The most of an item a next card without credits may sit over: a tenth, so an 81 s clip gets 8 s, not 30. */
const val NEXT_CARD_MAX_SHARE_PERCENT = 10

/**
 * When the next card appears. With [earlyNext] (post-credits "Next episode") it comes at the credits, or for the last
 * 10 seconds when there is no credits segment, so no story is cut; without it (KeepScenes) for the last 30 seconds,
 * credits or not. Either lead without credits is capped at [NEXT_CARD_MAX_SHARE_PERCENT] of the item: other Jellyfin
 * TV clients wait for the very end, and on a short clip a fixed lead would take over a third of it.
 */
fun nextEpisodeTriggerMs(durationMs: Long, segments: List<MediaSegment>, earlyNext: Boolean = true): Long? {
    if (durationMs <= 0) return null
    if (earlyNext) creditsStartMs(durationMs, segments)?.let { return it }
    val lead = minOf(if (earlyNext) 10_000L else 30_000L, durationMs * NEXT_CARD_MAX_SHARE_PERCENT / 100)
    return durationMs - lead
}

/** Two episodes in one file have credits in the middle too, and the story goes on after those. */
private fun lastCredits(durationMs: Long, segments: List<MediaSegment>): MediaSegment? =
    segments.filter { it.type == SegmentType.Outro && it.isPlausible() && it.startMs < durationMs }.maxByOrNull { it.startTicks }

/** What the next card does at a moment: not there, there without a countdown, or there as [nextEpisodeTriggerMs] times it. */
enum class NextCard { None, Quiet, Counting }

/**
 * PLAY-17: the next card comes with the credits, without a countdown, wherever the server knows them, so going on needs no
 * waiting and a scene after them isn't lost. It is gone while the story goes on between or after credits, and once the
 * viewer [putAway] it; either way it is back with the countdown.
 */
fun nextCard(
    positionMs: Long,
    durationMs: Long,
    segments: List<MediaSegment>,
    earlyNext: Boolean = true,
    putAway: Boolean = false
): NextCard {
    val counting = nextEpisodeTriggerMs(durationMs, segments, earlyNext) ?: return NextCard.None
    if (positionMs >= counting) return NextCard.Counting
    val credits = lastCredits(durationMs, segments)
    return if (!putAway && credits != null && positionMs >= credits.startMs && positionMs < credits.endMs) NextCard.Quiet else NextCard.None
}

/**
 * PLAY-18: whether moving on to the next item at [positionMs] completes this one: exactly while its card is due, put away or
 * not, or after the physical end ([ended]). In a scene after the credits, or in the second of two episodes in one file, it is
 * an ordinary stop with its place, and the server's own rule decides.
 */
fun nextCompletes(
    positionMs: Long,
    durationMs: Long,
    segments: List<MediaSegment>,
    earlyNext: Boolean = true,
    ended: Boolean = false
): Boolean = ended || nextCard(positionMs, durationMs, segments, earlyNext) != NextCard.None

/**
 * PLAY-18: whether moving on to the next item completes the one being left. Only a move from the next card's window
 * ([triggerMs]) or after the physical end ([ended]) does; a Next pressed earlier is
 * an ordinary stop at the real position, and the server's own resume rules decide whether that counts as played (as the
 * official Jellyfin clients do). A null trigger (no known runtime) completes only at the end.
 */
fun nextAdvanceCompletes(positionMs: Long, triggerMs: Long?, ended: Boolean): Boolean =
    ended || (triggerMs != null && positionMs >= triggerMs)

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

/**
 * The next card's summary line, or null when there is none worth reading. Importers leave ids in overviews
 * ("vid:v0f044gc0000cuf107fog65gu7mvlelg", alone or before the real summary); the card leaves out every id-like word
 * ([isOverviewId]) and the whole line when nothing readable (no letter) is left. Real words with digits stay:
 * "COVID-19", "4K", "S01E02", "2046", "R2-D2", "Blade Runner 2049".
 */
fun nextCardOverview(overview: String?): String? {
    val words = overview?.trim()?.split(Regex("\\s+"))?.filter(String::isNotEmpty) ?: return null
    val kept = words.filterNot(::isOverviewId)
    val text = kept.joinToString(" ").trim { it.isWhitespace() || it in OVERVIEW_EDGE_MARKS }
    return text.takeIf { it.any(Char::isLetter) }
}

private const val OVERVIEW_EDGE_MARKS = "-–—|·•:;,"
private val OVERVIEW_KEYED_ID = Regex("^[A-Za-z][A-Za-z0-9+.-]*:\\S*\\d\\S*$")
private val OVERVIEW_LONG_TOKEN = Regex("^[A-Za-z0-9_-]{16,}$")

/**
 * An id, not a word: a colon-prefixed key with a digit after it ("vid:abc12345", a URL with digits in it), or a token
 * of 16 or more letters, digits, `-` and `_` that mixes letters and digits with digits a quarter or more of it (a hash,
 * a UUID, "v0f044gc0000cuf107fog65gu7mvlelg"). Brackets and trailing punctuation around it don't count.
 */
internal fun isOverviewId(word: String): Boolean {
    val core = word.trim { it in "()[]{}\"'<>,.;!?" }
    if (core.isEmpty()) return false
    if (OVERVIEW_KEYED_ID.matches(core)) return true
    if (!OVERVIEW_LONG_TOKEN.matches(core)) return false
    val digits = core.count(Char::isDigit)
    val letters = core.count(Char::isLetter)
    return letters > 0 && digits > 0 && digits * 4 >= digits + letters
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
