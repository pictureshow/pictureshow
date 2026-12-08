/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.core

/** How long focus must rest on a title before the hero switches to it, once its art is in. */
const val HERO_SETTLE_MILLIS = 150L

/** The longest a pending hero may wait for its art; after it, the hero switches anyway (HOME-29). */
const val HERO_ART_BUDGET_MILLIS = 600L

/** The art a hero waits for: the backdrop (heroBackdrop) then the logo (heroLogo), nulls left out. */
fun heroArt(item: MediaItem): List<ImageRef> = listOfNotNull(heroBackdrop(item), heroLogo(item))

/**
 * HOME-29: a TV hero changes as one unit. Focus on a new title keeps the old hero shown while the new one's art
 * (backdrop then logo) is fetched, so a name never sits over another film's picture. The state holds the shown
 * item, the pending one with the time focus reached it, and its art refs that have settled (loaded or failed —
 * the UI reports both). The caller passes every wall clock ([nowMillis]); this holds none.
 */
data class HeroSwitch(
    val shown: MediaItem? = null,
    val pending: MediaItem? = null,
    val pendingSinceMillis: Long = 0L,
    val settled: Set<ImageRef> = emptySet(),
    val settleMillis: Long = HERO_SETTLE_MILLIS,
    val budgetMillis: Long = HERO_ART_BUDGET_MILLIS
) {
    /** Focus rests on [item]: the shown id takes the fresher copy and cancels a pending switch, the pending id
     *  keeps its clock and settled art, any other id starts over with nothing settled; then time is applied. */
    fun focus(item: MediaItem, nowMillis: Long): HeroSwitch = when {
        pending == null && shown == null -> copy(shown = item)
        shown != null && item.id == shown.id -> copy(shown = item, pending = null, pendingSinceMillis = 0L, settled = emptySet())
        pending != null && item.id == pending.id -> copy(pending = item).tick(nowMillis)
        else -> copy(pending = item, pendingSinceMillis = nowMillis, settled = emptySet()).tick(nowMillis)
    }

    /** The UI reports [ref] loaded or failed while the pending hero waits for it; other refs change nothing. */
    fun artSettled(ref: ImageRef, nowMillis: Long): HeroSwitch {
        val item = pending ?: return tick(nowMillis)
        if (ref !in heroArt(item)) return tick(nowMillis)
        return copy(settled = settled + ref).tick(nowMillis)
    }

    /** Switches to the pending hero once its art has settled and focus has rested, or once the budget is spent;
     *  with nothing pending, or neither, the state is returned unchanged (equal by [==]). */
    fun tick(nowMillis: Long): HeroSwitch {
        val item = pending ?: return this
        val artIn = heroArt(item).all { it in settled }
        val switched = if (artIn) nowMillis >= pendingSinceMillis + settleMillis else nowMillis >= pendingSinceMillis + budgetMillis
        return if (switched) copy(shown = item, pending = null, pendingSinceMillis = 0L, settled = emptySet()) else this
    }

    /** The pending hero's art still wanted now, backdrop then logo: nothing before focus has rested, nothing when
     *  nothing waits, and the settled refs left out. */
    fun wantedArt(nowMillis: Long): List<ImageRef> {
        val item = pending ?: return emptyList()
        if (nowMillis < pendingSinceMillis + settleMillis) return emptyList()
        return heroArt(item).filterNot { it in settled }
    }

    /** When to call [tick] next: null with nothing pending, else the settle, or the budget once it has passed. */
    fun nextWakeMillis(nowMillis: Long): Long? {
        val since = pendingSinceMillis
        return when {
            pending == null -> null
            nowMillis < since + settleMillis -> since + settleMillis
            else -> since + budgetMillis
        }
    }
}
