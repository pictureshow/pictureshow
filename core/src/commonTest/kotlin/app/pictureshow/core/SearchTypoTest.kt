/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** CAT-37 */
class SearchTypoTest {
    private val titles = listOf(
        "Adventure Time: Distant Lands",
        "Adventure Time",
        "The Adventures of Tintin",
        "Dragons",
        "Spider-Man: Homecoming",
        "Spider-Man",
        "Batman",
        "Pokémon: The First Movie",
        "Bob's Burgers",
        "Her",
        "Up",
        "The Boy and the Heron"
    )

    private fun meant(query: String) = correctedSearch(query, titles)

    @Test
    fun aSlipIsCorrectedInTheTitlesOwnWords() {
        assertEquals("Adventure Time", meant("advnture time"))
        assertEquals("Adventure Time", meant("adventrue tiem"))
        assertEquals("Dragons", meant("dragns"))
        assertEquals("The Boy and the Heron", meant("boy and the herron"))
        assertEquals("Pokémon", meant("pokemno"))
        assertEquals("Bob's Burgers", meant("bobs burgres"))
    }

    @Test
    fun gapsInTheWrongPlaceAndWordsStillBeingTypedAreFound() {
        assertEquals("Spider-Man", meant("spiderman"))
        assertEquals("Batman", meant("bat man"))
        assertEquals("Adventure", meant("advnt"))
        assertEquals("Adventure Time", meant("time adventure"), "The server only finds words in the title's order")
    }

    @Test
    fun nothingCloseStaysNothing() {
        assertNull(meant("oppenheimer"))
        assertNull(meant("hex"), "One letter makes a short word a different word")
        assertNull(meant("dragons"), "Already the title's own words")
        assertNull(meant("!?"))
        assertNull(correctedSearch("dragns", emptyList()))
    }
}
