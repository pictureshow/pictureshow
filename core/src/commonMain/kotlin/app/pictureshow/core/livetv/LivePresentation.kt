/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.core.livetv

import app.pictureshow.core.MediaItem
import app.pictureshow.core.episodeLabel
import app.pictureshow.core.runtimeLabel
import app.pictureshow.core.tr

/** Time placement is shared; native clients choose their own pixel sizes and components. */
data class LiveGuideCell(val program: LiveProgram, val startFraction: Float, val widthFraction: Float, val lane: Int)

/** Empty time stays empty; overlapping broadcasts occupy separate lanes. */
fun liveGuideCells(programs: List<LiveProgram>, start: Long, end: Long): List<LiveGuideCell> {
    require(end > start)
    val lanes = mutableListOf<Long>()
    return programs.distinctBy { it.id }.sortedBy { liveInstant(it.startDate) }.mapNotNull { program ->
        val from = liveInstant(program.startDate)?.coerceAtLeast(start) ?: return@mapNotNull null
        val to = liveInstant(program.endDate)?.coerceAtMost(end) ?: return@mapNotNull null
        if (to <= from) return@mapNotNull null
        var lane = lanes.indexOfFirst { it <= from }
        if (lane < 0) {
            lane = lanes.size
            lanes.add(to)
        } else {
            lanes[lane] = to
        }
        LiveGuideCell(program, (from - start).toFloat() / (end - start), (to - from).toFloat() / (end - start), lane)
    }
}
fun liveGuideInitialFocus(cells: List<LiveGuideCell>, now: Long): String? = cells.firstOrNull { canTune(it.program, now) }?.program?.id
    ?: cells.firstOrNull { liveInstant(it.program.startDate)?.let { start -> start > now } == true }?.program?.id
    ?: cells.lastOrNull()?.program?.id

/** The groups of the schedule list, by name; [liveScheduleGroupLabel] says one to the viewer. */
object LiveScheduleGroups {
    // Not shown: names for the code.
    const val OTHER = "Other schedules"

    // Not shown: names for the code.
    const val PAST = "Past"

    // Not shown: names for the code.
    const val UPCOMING = "Upcoming"

    // Not shown: names for the code.
    const val NOW = "Recording now"

    // Not shown: names for the code.
    const val SERIES = "Series rules"
}

/** What the viewer reads above a group of the schedule list. */
fun liveScheduleGroupLabel(group: String): String = when (group) {
    LiveScheduleGroups.NOW -> tr("Recording now")
    // For translators: a heading above TV recordings that haven't started.
    LiveScheduleGroups.UPCOMING -> tr("Upcoming")
    // For translators: a heading above rules that record every episode of a series.
    LiveScheduleGroups.SERIES -> tr("Series rules")
    LiveScheduleGroups.OTHER -> tr("Other schedules")
    // For translators: a heading above TV recordings that are over.
    LiveScheduleGroups.PAST -> tr("Past")
    else -> group
}

/** One of [LiveScheduleGroups]. Invalid intervals or a failed/cancelled current timer never claim a recording is in progress. */
fun liveScheduleGroup(schedule: LiveSchedule, now: Long): String {
    val start = liveInstant(schedule.startDate)
    val end = liveInstant(schedule.endDate)
    return when {
        start == null || end == null || end <= start -> LiveScheduleGroups.OTHER
        end <= now -> LiveScheduleGroups.PAST
        start > now -> LiveScheduleGroups.UPCOMING
        schedule.status in listOf("New", "InProgress") -> LiveScheduleGroups.NOW
        else -> LiveScheduleGroups.OTHER
    }
}

data class LiveGuideTextWindow(val inset: Float, val width: Float)

/** Keep text in the visible interval without moving its time-placed programme cell. */
fun liveGuideTextWindow(cellX: Float, cellWidth: Float, viewportStart: Float, viewportWidth: Float): LiveGuideTextWindow {
    val width = cellWidth.coerceAtLeast(0f)
    val left = maxOf(cellX, viewportStart)
    val right = minOf(cellX + width, viewportStart + viewportWidth.coerceAtLeast(0f))
    return LiveGuideTextWindow((viewportStart - cellX).coerceIn(0f, width), (right - left).coerceAtLeast(0f))
}

/** Recording identity and provider-reported growth are shared; clients supply native date/clock formatting. */
fun liveRecordingTitle(item: MediaItem): String =
    item.episodeTitle?.takeIf(String::isNotBlank) ?: item.name.takeIf { it.isNotBlank() && it != item.seriesName }
        ?: recordingEpisode(item)
        // For translators: stands where a TV recording's own name would.
        ?: tr("Recording")

fun recordingStillRuns(item: MediaItem): Boolean = item.isInProgress || item.recordingStatus == "InProgress"

/**
 * Play may ask "From the beginning" or "Watch live" for a recording that still runs; [LiveTvClient.recordingChannel] says
 * whether there is a channel to watch. With a place in it, it resumes there and doesn't ask.
 */
fun recordingAsksWhere(item: MediaItem): Boolean =
    recordingStillRuns(item) && !item.timerId.isNullOrBlank() && item.userData.playbackPositionTicks <= 0

fun liveRecordingMetadata(item: MediaItem, day: (Long) -> String, clock: (Long) -> String): String {
    val start = liveInstant(item.recordingStartDate)
    val end = liveInstant(item.recordingEndDate)
    val growing = recordingStillRuns(item)
    return listOfNotNull(
        recordingEpisode(item)?.takeUnless { it == liveRecordingTitle(item) },
        if (growing && start != null && end != null && end > start) {
            tr("Ends {time}", "time" to clock(end))
        } else {
            start?.let { "${day(it)} · ${clock(it)}" }
        },
        runtimeLabel(item.runTimeTicks).takeIf(String::isNotBlank)
    ).joinToString(" · ")
}

/** A reported zero is authoritative; elapsed guide time never invents recording progress. */
fun liveRecordingProgress(item: MediaItem): Float? {
    if (!recordingStillRuns(item)) return null
    return item.recordingCompletionPercentage?.takeIf { it.isFinite() && it in 0.0..100.0 }?.let { (it / 100).toFloat() }
}

private fun recordingEpisode(item: MediaItem): String? =
    if (item.indexNumber != null || item.parentIndexNumber != null) episodeLabel(item) else null
