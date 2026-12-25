/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import app.pictureshow.core.Account
import app.pictureshow.core.ImageRef
import app.pictureshow.core.MediaItem
import app.pictureshow.core.Server
import app.pictureshow.core.User
import app.pictureshow.core.heroBackdrop
import app.pictureshow.ui.CollageCache
import kotlin.test.assertEquals
import kotlin.test.assertNull
import org.junit.Test

class LibraryHeroTest {
    private val account = Account(Server("library-hero", "Server", "https://media.example.com", "12"), User("viewer", "Viewer"), "token")
    private val library = MediaItem(
        "films",
        "Films",
        type = "CollectionFolder",
        collectionType = "movies",
        imageTags = mapOf("Primary" to "server-collage")
    )

    // ACCESS-01: the server can build a library's own picture from titles this viewer may not see.
    @Test fun aLibraryShowsItsTilesPictureAndNeverTheServersOwn() {
        assertNull(libraryHero(library, account))
        assertNull(heroBackdrop(library))
        CollageCache.put(account.key, library.id, listOf(ImageRef("film", "Backdrop", "wide")))
        try {
            assertEquals(ImageRef("film", "Backdrop", "wide"), heroBackdrop(libraryHero(library, account)!!))
            CollageCache.put(account.key, library.id, listOf(ImageRef("album", "Primary", "cover")))
            assertNull(libraryHero(library, account))
        } finally {
            CollageCache.forgetAccount(account.key)
        }
    }
}
