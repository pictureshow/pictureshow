/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.core

import app.pictureshow.core.playback.MediaSourceInfo
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/** HOME-31: what a kept Home holds, and when it is no kept Home at all. */
class KeptHomeTest {
    private val account = Account(Server("s", "Test", "https://example.test", "12"), User("u", "Viewer"), "secret-token")
    private val film = MediaItem(
        "film",
        "Invented & film",
        "Movie",
        overview = "A film.",
        imageTags = mapOf("Primary" to "tag"),
        imageBlurHashes = mapOf("Primary" to mapOf("tag" to "hash")),
        userData = ItemUserData(playbackPositionTicks = 1_000, playedPercentage = 12.5)
    )
    private val watching = HomeRow(
        "watching",
        "Continue watching",
        listOf(film),
        wide = true,
        captions = mapOf("film" to "Next · S1 E2", "gone" to "x"),
        libraryNames = mapOf("film" to "Movies")
    )

    private fun kept(rows: List<HomeRow>, evidence: HomeWatchingEvidence = HomeWatchingEvidence()) =
        keptHome(account, rows, listOf(MediaItem("movies", "Movies")), emptyList(), "libraries", evidence, true)

    @Test fun whatAScreenDrawsComesBackAsItWas() {
        val home = assertNotNull(kept(listOf(watching)))
        val back = decodeKeptHome(assertNotNull(encodeKeptHome(home, account)), account)
        assertEquals(home, back)
        assertEquals(listOf(film), back?.rows?.single()?.items)
        assertEquals(mapOf("film" to "Next · S1 E2"), back?.rows?.single()?.captions)
        assertEquals("libraries", back?.landing)
        assertEquals(true, back?.liveTv)
    }

    @Test fun onlyTheFirstShelvesAndCardsAreKept() {
        val rows = (1..9).map { row -> HomeRow("latest:$row", "Row $row", (1..20).map { MediaItem("$row-$it") }) }
        val home = assertNotNull(kept(listOf(HomeRow("empty", "Empty", emptyList())) + rows))
        assertEquals(6, home.rows.size)
        assertEquals("latest:1", home.rows.first().key)
        assertEquals(12, home.rows.first().items.size)
        assertNull(kept(emptyList()))
    }

    @Test fun noAccessTokenIsEverWritten() {
        val streamed = film.copy(mediaSources = listOf(MediaSourceInfo(id = "m", transcodingUrl = "/videos/x?api_key=secret-token")))
        val rows = listOf(watching.copy(items = listOf(streamed), heroItems = mapOf("film" to streamed)))
        val evidence = HomeWatchingEvidence(listOf(streamed), listOf(streamed))
        val text = assertNotNull(encodeKeptHome(assertNotNull(kept(rows, evidence)), account))
        assertFalse("secret-token" in text)
        val hidden = watching.copy(items = listOf(film.copy(overview = "https://example.test/?api_key=secret-token")))
        assertNull(encodeKeptHome(assertNotNull(kept(listOf(hidden))), account), "Not written at all rather than with a token")
    }

    @Test fun anotherFormatAnotherViewerAndADamagedFileAreIgnored() {
        val text = assertNotNull(encodeKeptHome(assertNotNull(kept(listOf(watching))), account))
        assertNotNull(decodeKeptHome(text, account))
        assertNull(decodeKeptHome(text.replaceFirst("$KEPT_HOME_FORMAT\n", "${KEPT_HOME_FORMAT - 1}\n"), account))
        assertNull(decodeKeptHome(text, account.copy(user = User("other", "Other"))))
        assertNull(decodeKeptHome(text.dropLast(40), account))
        assertNull(decodeKeptHome("", account))
        assertNull(decodeKeptHome("$KEPT_HOME_FORMAT\n{\"rows\":3}", account))
    }

    @Test fun aHomeInAnotherLanguageIsIgnored() {
        val english = assertNotNull(encodeKeptHome(assertNotNull(kept(listOf(watching))), account))
        assertFalse("language" in english, "A Home kept before there were languages reads the same, as English")
        try {
            Words.use(Words.TEST)
            assertNull(decodeKeptHome(english, account))
            val other = assertNotNull(encodeKeptHome(assertNotNull(kept(listOf(watching))), account))
            assertNotNull(decodeKeptHome(other, account))
            Words.use(Words.ENGLISH)
            assertNull(decodeKeptHome(other, account))
            assertNotNull(decodeKeptHome(english, account))
        } finally {
            Words.use(Words.ENGLISH)
        }
    }
}
