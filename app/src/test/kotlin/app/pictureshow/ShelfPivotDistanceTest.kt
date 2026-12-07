/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.lazy.LazyListItemInfo
import androidx.compose.foundation.lazy.LazyListLayoutInfo
import androidx.compose.ui.unit.IntSize
import kotlin.test.Test
import kotlin.test.assertEquals

/** review-f1 #11: a shelf a little taller than the screen still pivots heading first. */
class ShelfPivotDistanceTest {
    private class Item(override val index: Int, override val offset: Int, override val size: Int) : LazyListItemInfo {
        override val key: Any = "row$index"
        override val contentType: Any? = null
    }

    private fun info(vararg items: Item) = object : LazyListLayoutInfo {
        override val visibleItemsInfo: List<LazyListItemInfo> = items.toList()
        override val viewportStartOffset = 0
        override val viewportEndOffset = 500
        override val totalItemsCount = items.size
        override val viewportSize = IntSize(900, 500)
        override val orientation = Orientation.Vertical
        override val reverseLayout = false
        override val beforeContentPadding = 0
        override val afterContentPadding = 0
        override val mainAxisItemSpacing = 0
    }

    @Test fun aShelfThatFitsPivotsToItsTop() {
        assertEquals(300f, shelfPivotDistance(info(Item(0, 0, 300), Item(1, 300, 300)), 340f, 200f, 500f))
    }

    @Test fun aShelfTallerThanTheViewportStillShowsItsHeadingWhenTheCardFits() {
        // A 540 px shelf whose card sits 40..440 inside it: the heading goes to the top and the card still shows whole.
        assertEquals(300f, shelfPivotDistance(info(Item(0, 0, 300), Item(1, 300, 540)), 340f, 400f, 500f))
    }

    @Test fun whenTheHeadingWouldPushTheCardOffTheCardBottomMeetsTheViewport() {
        // Card 120..600 in a 640 px shelf: card bottom (420 + 480 = 900) lands on the viewport's bottom.
        assertEquals(400f, shelfPivotDistance(info(Item(0, 0, 300), Item(1, 300, 640)), 420f, 480f, 500f))
    }

    @Test fun aCardTallerThanTheViewportIsLeftToThePlatform() {
        assertEquals(null, shelfPivotDistance(info(Item(0, 0, 300), Item(1, 300, 700)), 300f, 600f, 500f))
    }
}
