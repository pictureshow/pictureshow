/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import kotlin.test.assertEquals
import org.junit.Test

class TvMusicControlsTimeTest {
    /** MUS-13: the music player's controls stay as long as the film player's, so a first press lands on Play/Pause. */
    @Test
    fun musicControlsStayAsLongAsTheFilmPlayers() {
        assertEquals(CONTROLS_TIMEOUT_MS, MUSIC_CONTROLS_MILLIS)
        assertEquals(10_000L, MUSIC_CONTROLS_MILLIS)
    }
}
