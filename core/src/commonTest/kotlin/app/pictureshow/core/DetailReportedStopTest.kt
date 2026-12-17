/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame

/** A page returned to from the player shows the reported stop until the server answers; then the server wins. */
class DetailReportedStopTest {
    private val minute = 600_000_000L
    private val before = ItemUserData(playbackPositionTicks = 12 * minute, isFavorite = true, playCount = 1)

    @Test
    fun showsTheReportedStopPositionBeforeTheServerAnswers() {
        val shown = detailDisplayedUserData(before, ReportedStop(15 * minute + 550_000_000L, ended = false), reportPending = true)
        assertEquals(15 * minute + 550_000_000L, shown.playbackPositionTicks)
        assertEquals(false, shown.played)
        assertEquals(
            before.copy(playbackPositionTicks = 0),
            detailDisplayedUserData(before, ReportedStop(0, ended = false), reportPending = true)
        )
        assertEquals(true, shown.isFavorite)
        val finished = detailDisplayedUserData(before, ReportedStop(0, ended = true), reportPending = true)
        assertEquals(true, finished.played)
        assertEquals(0L, finished.playbackPositionTicks)
    }

    @Test
    fun theServersAnswerWinsOnceTheReportHasLanded() {
        // The server marked a 60 s episode watched under its minimum-resume rule though the player stopped at 0:14.
        val server = ItemUserData(played = true, playCount = 2)
        assertSame(server, detailDisplayedUserData(server, ReportedStop(140_000_000L, ended = false), reportPending = false))
        assertSame(server, detailDisplayedUserData(server, null, reportPending = true))
    }

    @Test
    fun aSeasonShowsWatchedOnceItsLastEpisodeFinishesUntilTheServerAnswers() {
        val season = MediaItem("s1", "Season 1", "Season", userData = ItemUserData(unplayedItemCount = 1))
        val watched = ItemUserData(played = true)
        val episodes = listOf(MediaItem("e1", "One", "Episode", userData = watched), MediaItem("e2", "Two", "Episode", userData = watched))
        assertEquals(true, detailSeasonShownWatched(season, episodes, reportPending = true).userData.played)
        assertSame(season, detailSeasonShownWatched(season, episodes, reportPending = false), "the server's answer wins")
        val oneLeft = episodes + MediaItem("e3", "Three", "Episode")
        assertSame(season, detailSeasonShownWatched(season, oneLeft, reportPending = true))
        val missing = episodes + MediaItem("e3", "Three", "Episode", locationType = "Virtual")
        assertEquals(true, detailSeasonShownWatched(season, missing, reportPending = true).userData.played)
        val series = season.copy(type = "Series")
        assertSame(series, detailSeasonShownWatched(series, episodes, reportPending = true), "a series page lists one season")
    }

    @Test
    fun theStopIsShownAsTheServerWillMostLikelyRecordIt() {
        val film = 20 * minute
        assertEquals(ReportedStop(15 * minute, false), reportedStop(15 * minute, film, naturalEnd = false))
        assertEquals(ReportedStop(0, false), reportedStop(30 * 10_000_000L, film, naturalEnd = false), "under 5 %: no position")
        assertEquals(ReportedStop(0, true), reportedStop(19 * minute, film, naturalEnd = false), "past 90 %: watched")
        // A 60 s episode stopped at 0:14 counts as watched: it is shorter than five minutes.
        assertEquals(ReportedStop(0, true), reportedStop(140_000_000L, 600_000_000L, naturalEnd = false))
        assertEquals(ReportedStop(0, true), reportedStop(5 * minute, film, naturalEnd = true))
        // No runtime: the server assumes a video was played through, even for a stop at 0.
        assertEquals(ReportedStop(0, true), reportedStop(7 * minute, null, naturalEnd = false))
        assertEquals(ReportedStop(0, true), reportedStop(0, null, naturalEnd = false))
        assertEquals(ReportedStop(7 * minute, false), reportedStop(7 * minute, null, naturalEnd = false, video = false))
    }
}
