/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Judgement r6 item 5: the TV rail scrolls by whole entries, so none is cut in half under the pinned account. */
class RailScrollTest {
    // Ten 88 px entries 8 px apart, with a 28 px group gap before the fourth: tops 0, 96, 192, 324, 420, ...
    private val items: List<IntRange> = buildList {
        var top = 0
        repeat(10) { index ->
            if (index == 3) top += 28 + 8
            add(top until top + 88)
            top += 88 + 8
        }
    }
    private val tops = items.map { it.first }

    @Test fun movingDownPastTheBottomStartsTheStripOnAnEntrysTop() {
        val viewport = 500
        val target = railScrollTarget(items[5], current = 0, viewport = viewport, gap = 8, items = items)
        assertTrue("scroll $target is not an entry top ($tops)", target in tops)
        assertTrue("entry 5 is not whole at scroll $target", items[5].last + 1 + 8 <= target + viewport)
    }

    @Test fun movingUpPastTheTopAlsoShowsTheEntryBeforeIt() {
        assertEquals(items[1].first, railScrollTarget(items[2], current = items[4].first, viewport = 500, gap = 8, items = items))
    }

    @Test fun anEntryAlreadyInViewDoesNotScroll() {
        assertEquals(items[1].first, railScrollTarget(items[2], current = items[1].first, viewport = 500, gap = 8, items = items))
    }

    @Test fun theTailMakesTheFurthestScrollAnEntryTop() {
        val viewport = 500
        val end = items.last().last + 1
        val tail = railTailSpace(items, viewport)
        val furthest = end + tail - viewport
        assertTrue("furthest scroll $furthest is not an entry top ($tops)", furthest in tops)
        assertEquals(0, railTailSpace(items, viewport = end + 10))
    }

    @Test fun aStripSettledBetweenEdgesMovesOnToTheNextEntryTop() {
        // Seen on the emulator: Downloads focused at the bottom, the top entry half under the account.
        val current = items[1].first + 36
        val target = railSettleTarget(items[6], current = current, viewport = 600, gap = 8, items = items)
        assertEquals(items[2].first, target)
        assertTrue("entry 6 is not whole at scroll $target", items[6].last + 1 <= target + 600)
    }

    @Test fun aSettleNeverHidesTheFocusedTopEntry() {
        val current = items[2].first + 20
        assertEquals(items[1].first, railSettleTarget(items[2], current = current, viewport = 500, gap = 8, items = items))
    }

    @Test fun anAlignedStripStaysPut() {
        assertEquals(items[3].first, railSettleTarget(items[5], current = items[3].first, viewport = 500, gap = 8, items = items))
    }
}
