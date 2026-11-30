/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.core.previews

import kotlin.math.ceil

/**
 * SET-24 seek previews (Jellyfin "trickplay") for server admins.
 *
 * Off: no video library makes previews. Keyframes: the server reads only keyframes, so a whole library takes a night or
 * a few; a preview can show the nearest keyframe instead of the exact moment. Exact: every preview is the exact frame.
 */
enum class SeekPreviewMode { Off, Keyframes, Exact }

/** Thumbnails per tile sheet, across and down. */
data class PreviewGrid(val tileWidth: Int, val tileHeight: Int)

/** The server's trickplay options that matter here. [keyframeOnly] is null on servers without that option. */
data class PreviewOptions(val keyframeOnly: Boolean?, val grid: PreviewGrid, val intervalMs: Int)

data class PreviewLibrary(val id: String, val name: String, val collectionType: String?, val enabled: Boolean)

/** One video as the item list reports it: its runtime, file kind and the tile grids of the previews it has. */
data class PreviewItem(val runTimeTicks: Long?, val videoType: String?, val grids: List<PreviewGrid>)

/**
 * [eligible] videos the server can make previews for; [made] of them have one; [exact] of them have one made since
 * exact frames were turned on (only counted in Exact mode, else 0).
 */
data class PreviewProgress(val eligible: Int, val made: Int, val exact: Int)

/** A remembered count, for the pace estimate. */
data class PreviewSnapshot(val epochMs: Long, val done: Int)

object SeekPreviewPolicy {
    /** Jellyfin's default tile grid, and the one an upgrade moves to from it. */
    val JELLYFIN_GRID = PreviewGrid(10, 10)
    val UPGRADE_GRID = PreviewGrid(8, 8)

    private val videoCollections = setOf("movies", "tvshows", "homevideos", "musicvideos", "mixed")
    private val discTypes = setOf("iso", "dvd", "bluray")

    /** Libraries that hold videos; a library without a content type is Jellyfin's "mixed" kind. */
    fun isVideoLibrary(collectionType: String?): Boolean = collectionType.isNullOrBlank() || collectionType.lowercase() in videoCollections

    fun mode(options: PreviewOptions, libraries: List<PreviewLibrary>): SeekPreviewMode = when {
        libraries.none { it.enabled && isVideoLibrary(it.collectionType) } -> SeekPreviewMode.Off
        options.keyframeOnly == true -> SeekPreviewMode.Keyframes
        else -> SeekPreviewMode.Exact
    }

    /**
     * The grid exact previews are made with when upgrading from keyframes. The server's nightly task makes previews
     * for every video that has none at the configured grid, keeps the old ones until the new ones are saved, then
     * removes them. So a different grid is what makes it redo keyframe previews, and the grid an item has afterwards
     * is the durable record that its previews are exact.
     */
    fun upgradeGrid(current: PreviewGrid): PreviewGrid = if (current == JELLYFIN_GRID) UPGRADE_GRID else JELLYFIN_GRID

    /**
     * Options to save for [target]. Keyframes keeps the grid, so turning exact frames off never throws away exact
     * previews already made. Exact from Keyframes moves to the upgrade grid; Exact from Off has nothing to upgrade.
     */
    fun optionsFor(target: SeekPreviewMode, current: PreviewOptions, currentMode: SeekPreviewMode): PreviewOptions = when (target) {
        SeekPreviewMode.Off -> current
        SeekPreviewMode.Keyframes -> if (current.keyframeOnly == null) current else current.copy(keyframeOnly = true)
        SeekPreviewMode.Exact -> when (currentMode) {
            SeekPreviewMode.Exact -> current
            SeekPreviewMode.Keyframes -> current.copy(keyframeOnly = false, grid = upgradeGrid(current.grid))
            SeekPreviewMode.Off -> current.copy(keyframeOnly = if (current.keyframeOnly == null) null else false)
        }
    }

    /** Jellyfin skips disc images and videos shorter than one preview interval. */
    fun eligible(item: PreviewItem, intervalMs: Int): Boolean {
        val ticks = item.runTimeTicks ?: return false
        if (item.videoType?.lowercase() in discTypes) return false
        return ticks > 0 && ticks >= intervalMs.toLong() * 10_000
    }

    fun progress(items: List<PreviewItem>, options: PreviewOptions, mode: SeekPreviewMode): PreviewProgress {
        val eligible = items.filter { eligible(it, options.intervalMs) }
        return PreviewProgress(
            eligible = eligible.size,
            made = eligible.count { it.grids.isNotEmpty() },
            exact = if (mode == SeekPreviewMode.Exact) eligible.count { options.grid in it.grids } else 0
        )
    }

    /** Whole percent, rounded down, so 100 means every one is done. Null when there is nothing to make. */
    fun percent(done: Int, total: Int): Int? = if (total <= 0) null else (done.coerceIn(0, total).toLong() * 100 / total).toInt()

    /** The count the setting reports for [mode]: exact previews while upgrading, otherwise previews made. */
    fun done(progress: PreviewProgress, mode: SeekPreviewMode): Int = if (mode == SeekPreviewMode.Exact) progress.exact else progress.made

    /**
     * The snapshot to keep for the pace estimate: the stored one unless there is none, the mode changed, the count
     * went down (a library was turned off) or it is older than 14 days, when [now] starts a new measurement.
     */
    fun keptSnapshot(stored: PreviewSnapshot?, storedMode: SeekPreviewMode?, mode: SeekPreviewMode, now: PreviewSnapshot): PreviewSnapshot =
        if (stored == null ||
            storedMode != mode ||
            now.done < stored.done ||
            now.epochMs - stored.epochMs > 14 * 86_400_000L
        ) {
            now
        } else {
            stored
        }

    /**
     * Days until [remaining] are done at the pace between [earlier] and [now]. Needs at least 18 hours between them
     * (one night's run) and some progress; null otherwise.
     */
    fun daysLeft(earlier: PreviewSnapshot?, now: PreviewSnapshot, remaining: Int): Int? {
        if (earlier == null || remaining <= 0) return if (remaining <= 0) 0 else null
        val days = (now.epochMs - earlier.epochMs) / 86_400_000.0
        val gained = now.done - earlier.done
        if (days < 0.75 || gained <= 0) return null
        return ceil(remaining / (gained / days)).toInt()
    }
}
