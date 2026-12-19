/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

/** review-f1 #6: a playlist card's collage reads only what its tiles need. */
class PlaylistCollageRequestTest {
    @Test fun readsTheFirstEntriesWithoutMediaSourcesPeopleOrUserData() {
        val request = playlistCollageRequest("pl-1")
        assertEquals("Playlists/pl-1/Items", request.path)
        assertEquals(PLAYLIST_COLLAGE_READ.toString(), request.parameters["limit"])
        assertEquals("0", request.parameters["startIndex"])
        val fields = request.parameters["fields"].orEmpty()
        assertFalse("MediaSources" in fields, fields)
        assertFalse("People" in fields, fields)
        assertEquals("false", request.parameters["enableUserData"])
    }

    /** Naming fields on a [BrowseQuery] turns images off, which left every library tile on its icon (CAT-20). */
    @Test
    fun aLibrarysReadKeepsItsPictures() {
        val query = libraryArtQuery(MediaItem("lib", "Movies", type = "CollectionFolder", collectionType = "movies"))
        assertEquals(null, query?.fields)
        assertEquals(LIBRARY_ART_READ, query?.limit)
    }
}
