/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import app.pictureshow.core.ItemUserData
import app.pictureshow.core.MediaItem
import app.pictureshow.core.heroFacts
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame

/** HOME-21 on Detail after a playback return: "Ends at" counts from the new position, not the published header's. */
class DetailPlaybackReturnEndsAtTest {
    private val minute = 600_000_000L
    private val published = MediaItem(
        "film",
        "A Film",
        "Movie",
        runTimeTicks = 128 * minute,
        userData = ItemUserData(playbackPositionTicks = 28 * minute + 45 * 10_000_000L)
    )

    @Test
    fun endsAtCountsFromTheFreshPositionOfTheSameItem() {
        val now = 1_000_000_000_000L
        val fresh = published.copy(name = "A Film (fresh read)", userData = ItemUserData(playbackPositionTicks = 32 * minute))
        val shown = detailEndsAtItem(published, fresh)
        // The published header keeps its own lines; only the watch state comes from the fresh read.
        assertEquals("A Film", shown.name)
        assertEquals(now + 96 * 60_000L, heroFacts(shown, now).endsAtEpochMillis)
    }

    @Test
    fun anotherItemOrNoFreshReadLeavesThePublishedHeader() {
        assertSame(published, detailEndsAtItem(published, null))
        assertSame(published, detailEndsAtItem(published, published.copy(id = "other", userData = ItemUserData())))
    }
}
