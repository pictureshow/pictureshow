/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import app.pictureshow.core.Account
import app.pictureshow.core.ItemUserData
import app.pictureshow.core.MediaItem
import app.pictureshow.core.Server
import app.pictureshow.core.User
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** CAT-36: where a season's list opens, and the row that leads from an episode to its show. */
class TouchEpisodeListTest {
    @Test
    fun aLongSeasonOpensJustBeforeTheEpisodeToWatchAndAShortOneWhole() {
        assertEquals(0 until 26, touchEpisodeWindow(26, 20))
        assertEquals(0 until 30, touchEpisodeWindow(30, 29))
        assertEquals(0 until 20, touchEpisodeWindow(31, 0))
        assertEquals(58 until 78, touchEpisodeWindow(120, 60))
        assertEquals(100 until 120, touchEpisodeWindow(120, 119))
        assertEquals(0 until 0, touchEpisodeWindow(0, 0))
    }

    @Test
    fun theEpisodeToWatchIsNextUpThenHalfWatchedThenTheFirstNotWatched() {
        val account = Account(Server("s", "Test", "https://example.test", "12"), User("u", "Viewer"), "fake")
        fun episode(id: String, played: Boolean = false, ticks: Long = 0) =
            MediaItem(id, id, type = "Episode", userData = ItemUserData(played = played, playbackPositionTicks = ticks))
        val season = listOf(episode("a", played = true), episode("b"), episode("c", ticks = 900), episode("d"))
        fun at(nextUp: List<MediaItem>, episodes: List<MediaItem> = season) =
            touchEpisodeToWatch(CatalogDetailState(account, nextUp = nextUp, episodes = episodes))
        assertEquals(3, at(listOf(episode("d"))))
        assertEquals(2, at(listOf(episode("elsewhere"))), "The next episode is in another season")
        assertEquals(1, at(emptyList(), season.filterNot { it.id == "c" }))
        assertEquals(0, at(emptyList(), listOf(episode("a", played = true), episode("b", played = true))), "All watched opens at the start")
    }

    @Test
    fun anEpisodeLeadsToItsShowBeforeAndAfterItsSeasonIsRead() {
        val episode = MediaItem("e2", "The Eyes", type = "Episode", seriesId = "show", seriesName = "Adventure Time", parentIndexNumber = 2)
        val row = requireNotNull(moreFromSeason(episode, emptyList()))
        assertEquals("season" to "More from Season 2", row.key to row.title)
        assertEquals(listOf("show" to "Series"), row.entries.map { it.card.id to it.card.type })
        val read = requireNotNull(moreFromSeason(episode, listOf(MediaItem("e3", "Loyalty to the King", type = "Episode"))))
        assertEquals(listOf("show", "e3"), read.entries.map { it.card.id }, "The episodes join on the right")
        assertEquals("More specials", moreFromSeason(episode.copy(parentIndexNumber = 0), emptyList())?.title)
        assertEquals("More from 2025", moreFromSeason(episode.copy(parentIndexNumber = 2025), emptyList())?.title)
        assertNull(moreFromSeason(episode.copy(seriesId = null), emptyList()))
        assertNull(moreFromSeason(episode.copy(type = "Movie"), emptyList()))
    }
}
