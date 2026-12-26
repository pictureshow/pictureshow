package app.pictureshow.core.playback

import app.pictureshow.core.MediaItem
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** PLAY-36: a trailer never delays its film. */
class TrailersBeforeTest {
    private val film = MediaItem("f", "Film", "Movie")

    @Test
    fun onlyAFilmFromItsStartWaitsForTrailers() {
        assertTrue(trailersMayPlay(film, startMs = 0, wanted = true))
        assertFalse(trailersMayPlay(film, startMs = 0, wanted = false))
        assertFalse(trailersMayPlay(film, startMs = 1, wanted = true))
        assertFalse(trailersMayPlay(film, startMs = 0, wanted = true, grouped = true))
        assertFalse(trailersMayPlay(film, startMs = 0, wanted = true, casting = true))
        assertFalse(trailersMayPlay(film, startMs = 0, wanted = true, downloaded = true))
        assertFalse(trailersMayPlay(film.copy(type = "Episode"), startMs = 0, wanted = true))
    }

    @Test
    fun theFilmStopsWaitingWhenATrailerDoesNotBeginOrStandsStill() {
        val silent = TrailerPatience(0)
        assertEquals(listOf(false, false, true), listOf(100L, 4_000L, 4_001L).map { silent.givesWay(it, null, paused = false) })

        val stuck = TrailerPatience(0)
        assertFalse(stuck.givesWay(3_900, 40, paused = false))
        assertFalse(stuck.givesWay(11_900, 40, paused = false))
        assertTrue(stuck.givesWay(11_901, 40, paused = false))

        val rewound = TrailerPatience(0)
        assertFalse(rewound.givesWay(1_000, 60_000, paused = false))
        assertFalse(rewound.givesWay(2_000, 5_000, paused = false))
        assertFalse(rewound.givesWay(10_000, 13_000, paused = false))

        val paused = TrailerPatience(0)
        assertFalse(paused.givesWay(1_000, 500, paused = false))
        assertFalse(paused.givesWay(600_000, 500, paused = true))
        assertFalse(paused.givesWay(607_000, 500, paused = false))
    }
}
