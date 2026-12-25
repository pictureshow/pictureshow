/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.core

/** A single stable announcement, independent of artwork load, truncation and decorative badges. */
fun catalogAnnouncement(item: MediaItem): String = buildList {
    val episode = item.type == "Episode"
    // CAT-02b: a dated episode (a channel's upload, a daily show) speaks its title without the repeated date prefix and
    // its air date instead of "Season 2010, Episode 122201".
    val dated = episode && episodeCode(item) == null
    add(episodeTitle(item))
    if (episode) {
        item.seriesName?.takeIf(String::isNotBlank)?.let(::add)
        if (dated) {
            airDateLabel(item)?.let(::add)
        } else {
            item.parentIndexNumber?.let { add(tr("Season {n}", "n" to it)) }
            item.indexNumber?.let { add(tr("Episode {n}", "n" to it)) }
        }
    }
    if (!(dated && airDateLabel(item) != null)) item.productionYear?.let { add(it.toString()) }
    versionsLabel(item)?.let(::add)
    if (item.isWatched) {
        add(tr("Watched"))
    } else if (!item.isEmptyContainer && item.userData.playbackPositionTicks > 0) {
        add(resumeLabel(item.userData.playbackPositionTicks))
    }
    if (item.type == "BoxSet") {
        item.childCount?.takeIf { it > 0 }?.let { add(trn(it, "{n} title", "{n} titles")) }
    } else {
        item.userData.unplayedItemCount?.takeUnless { item.isEmptyContainer }?.let { add(trn(it, "{n} unplayed", "{n} unplayed")) }
    }
    if (item.userData.isFavorite) add(trIn("title", "Favorite"))
}.joinToString(", ")
