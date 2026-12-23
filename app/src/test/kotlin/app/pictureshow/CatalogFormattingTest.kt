/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import app.pictureshow.core.MediaItem
import java.util.Locale
import kotlin.test.assertEquals
import org.junit.Test

class CatalogFormattingTest {
    @Test
    fun ratingRoundsToExactlyOneDecimalUsingTheRequestedLocale() {
        assertEquals("★ 6.9", communityRatingLabel(6.894, Locale.US))
        assertEquals("★ 6,9", communityRatingLabel(6.894, Locale.GERMANY))
        assertEquals("★ 7.0", communityRatingLabel(7.0, Locale.US))
        assertEquals("★ 7,0", communityRatingLabel(6.99, Locale.FRANCE))
    }

    @Test
    fun itemCountUsesTheSingularForOneItem() {
        // rc66 play-through #15: one wording on TV and touch, "titles" unless the list mixes kinds.
        assertEquals("1 title", itemCountLabel(1))
        assertEquals("0 titles", itemCountLabel(0))
        assertEquals("9 titles", itemCountLabel(9, MediaItem("m", "Movies", type = "CollectionFolder", collectionType = "movies")))
        assertEquals("1,352 titles", itemCountLabel(1352, null, "1,352"))
        assertEquals("9 items", itemCountLabel(9, MediaItem("p", "Photos", type = "CollectionFolder", collectionType = "photos")))
        assertEquals("9 items", itemCountLabel(9, MediaItem("f", "Stuff", type = "Folder")))
        assertEquals(
            "40 genres",
            itemCountLabel(40, MediaItem("m", "Movies", "CollectionFolder"), kind = app.pictureshow.core.LibraryTab.GENRES)
        )
        assertEquals(
            "1 collection",
            itemCountLabel(1, MediaItem("m", "Movies", "CollectionFolder"), kind = app.pictureshow.core.LibraryTab.COLLECTIONS)
        )
        assertEquals("3 playlists", itemCountLabel(3, MediaItem("p", "Playlists", "CollectionFolder", collectionType = "playlists")))
    }
}
