/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import kotlin.test.Test
import kotlin.test.assertEquals

/** Review of Round 4, finding 12: the audio chip isn't capped at half the row when the subtitle chip is short. */
class DetailFactsWidthsTest {
    @Test fun bothChipsKeepTheirWidthWhenTheyFit() = assertEquals(300 to 80, factsTrackWidths(300, 80, 400))

    @Test fun aShortSubtitleLeavesTheRestToTheAudio() = assertEquals(320 to 80, factsTrackWidths(500, 80, 400))

    @Test fun aShortAudioLeavesTheRestToTheSubtitle() = assertEquals(60 to 340, factsTrackWidths(60, 500, 400))

    @Test fun twoLongChipsSplitTheRow() = assertEquals(200 to 200, factsTrackWidths(500, 450, 400))

    @Test fun oneChipTakesTheWholeRow() = assertEquals(400 to 0, factsTrackWidths(500, 0, 400))

    @Test fun noRoomGivesNothing() = assertEquals(0 to 0, factsTrackWidths(100, 50, -20))
}
