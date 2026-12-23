/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.core

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject

class HomePreferencesTest {
    private val viewer = Account(Server("s", "Cinema", "https://media.example.test/base", "12.0.0"), User("v", "Viewer"), "viewer-token")
    private val identity = ClientIdentity("Test", "device")
    private fun film(id: String, series: String? = null) = MediaItem(id, id, if (series == null) "Movie" else "Episode", seriesId = series)

    @Test fun mergeRetainsResumeOrderDeduplicatesBySeriesAndDoesNotHideResume() {
        val rows = listOf(
            HomeRow("resume", "Resume", listOf(film("a", "s"), film("b"))),
            HomeRow("nextup", "Next", listOf(film("next-s", "s"), film("c", "t"), film("d", "hidden"), film("b"))),
            HomeRow("libraries", "Libraries", listOf(film("root")))
        )
        val preferences = HomePreferences(mergeWatching = true, hiddenSeries = setOf("hidden"))
        val result = customizedHome(rows, preferences)
        assertEquals(listOf("watching", "libraries"), result.map { it.key })
        assertEquals(listOf("a", "b", "c"), result.first().items.map { it.id })
        assertEquals(
            listOf("c", "b"),
            customizedHome(rows, preferences.copy(mergeWatching = false, hiddenSeries = setOf("hidden", "s")))[1].items.map {
                it.id
            }
        )
    }

    @Test fun homeEvidenceLimitsMetadataAndHistoryAndDropsTimedOutReads() = runTest {
        val resumes = (1..16).map { i ->
            film("resume-$i", "first-$i").copy(
                seriesName = "Show $i",
                userData = ItemUserData(lastPlayedDate = "2026-12-01T00:00:00Z")
            )
        }
        val suggestions = (1..16).map { i ->
            film("next-$i", "second-$i").copy(seriesName = "Show $i", parentIndexNumber = 2, indexNumber = 2)
        }
        val queries = mutableListOf<BrowseQuery>()
        val evidence = readHomeWatchingEvidence(
            listOf(HomeRow("resume", "Resume", resumes), HomeRow("nextup", "Next", suggestions)),
            HomePreferences(mergeWatching = true)
        ) { query ->
            queries += query
            if (query.ids.isNotEmpty()) {
                query.ids.map { id ->
                    MediaItem(id, id, "Series", providerIds = mapOf("Tvdb" to id.substringAfter('-')))
                }
            } else {
                kotlinx.coroutines.delay(2_000)
                error("The history query should have timed out")
            }
        }
        assertEquals(24, evidence.series.size)
        assertTrue(evidence.history.isEmpty())
        assertEquals(5, queries.size)
        assertEquals("ProviderIds", queries.first().fields)
        assertTrue(queries.drop(1).all { it.limit == 12 && it.sortBy == "DatePlayed" && it.descending && it.fields == "" })
        assertEquals(850, testScheduler.currentTime)
    }

    @Test fun showDatesAreReadOncePerUnstartedNextEpisodeAndASlowShowIsLeftOut() = runTest {
        // HOME-12: one read per unstarted next episode with a show; a started one carries its own date, a film has no
        // show, and a show that doesn't answer in time is left out rather than holding Continue watching back.
        fun next(id: String, series: String?, position: Long = 0) =
            MediaItem(id, id, "Episode", seriesId = series, userData = ItemUserData(position))
        val queries = mutableListOf<BrowseQuery>()
        val dates = readShowsLastWatched(
            listOf(
                next("a2", "a"),
                next("b5", "b"),
                next("c3", "c", position = 1_000),
                film("film"),
                next("slow2", "slow"),
                next("a2-copy", "a"),
                next("d2", "down")
            )
        ) { query ->
            queries += query
            when (query.parentId) {
                "a" -> listOf(MediaItem("a1", userData = ItemUserData(lastPlayedDate = "2026-12-16T21:00:00Z")))
                "b" -> listOf(MediaItem("b4"))
                "down" -> null
                else -> {
                    kotlinx.coroutines.delay(5_000)
                    error("The slow show should have timed out")
                }
            }
        }
        assertEquals(mapOf("a2" to "2026-12-16T21:00:00Z", "a2-copy" to "2026-12-16T21:00:00Z", "b5" to ""), dates)
        assertEquals(listOf("a", "b", "slow", "down"), queries.map { it.parentId })
        assertTrue(
            queries.all {
                it.includeItemTypes == "Episode" &&
                    it.recursive &&
                    it.sortBy == "DatePlayed" &&
                    it.descending &&
                    it.limit == 1
            }
        )
        assertEquals(1_200, testScheduler.currentTime)
    }

    @Test fun hiddenAndOrderedRowsKeepUnknownNewRowsInOriginalOrderAndNeverInventContents() {
        val rows = listOf("a", "b", "c", "d").map { HomeRow(it, it, listOf(film(it))) } + HomeRow("empty", "Empty", emptyList())
        assertEquals(
            listOf("c", "a", "d"),
            customizedHome(rows, HomePreferences(order = listOf("unknown", "c", "c", "a"), hidden = setOf("b"))).map {
                it.key
            }
        )
        assertTrue(customizedHome(emptyList(), HomePreferences(pins = listOf(HomePin(HomePinKind.COLLECTION, "denied")))).isEmpty())
    }

    @Test fun preferencesRoundTripWithoutLosingUnknownServerFields() {
        val before = Json.parseToJsonElement("""{"Future":{"key":3},"CustomPrefs":{"other":"keep"},"SortOrder":"Descending"}""").jsonObject
        val value = HomePreferences(
            order = listOf("libraries", "resume"),
            hidden = setOf("nextup"),
            mergeWatching = true,
            hiddenSeries = setOf("series"),
            pins = HomePinKind.entries.map { HomePin(it, "value") },
            landing = "library:one",
            libraries = mapOf(
                "one" to LibraryDisplay("DateCreated", true, true)
            )
        )
        val after = homePreferencesDocument(before, value)
        assertEquals(before["Future"], after["Future"])
        assertEquals(before["SortOrder"], after["SortOrder"])
        assertEquals(before["CustomPrefs"]!!.jsonObject["other"], after["CustomPrefs"]!!.jsonObject["other"])
        assertEquals(value, readHomePreferences(after))
        assertNull(readHomePreferences(Json.parseToJsonElement("""{"CustomPrefs":{"pictureshow.home.v1":"broken"}}""").jsonObject))
    }

    @Test fun filterRequestIntersectsAllFacetsAndPreservesPagingSortAndViewerAuthority() = runTest {
        val filters = LibraryFilters("Animation & stories", 2025, "PG-13", true, true, VideoResolution.FULL_HD, "person", "Studio & Co")
        val http = HttpClient(
            MockEngine(
                io.ktor.client.engine.mock.MockEngineConfig().apply {
                    dispatcher = kotlinx.coroutines.test.StandardTestDispatcher(testScheduler)
                    addHandler { request ->
                        assertEquals("/base/Items", request.url.encodedPath)
                        assertEquals("v", request.url.parameters["userId"])
                        assertTrue(request.headers[HttpHeaders.Authorization].orEmpty().contains("viewer-token"))
                        val p = request.url.parameters
                        mapOf(
                            "genres" to "Animation & stories",
                            "years" to "2025",
                            "officialRatings" to "PG-13",
                            "isPlayed" to "false",
                            "isFavorite" to "true", "minWidth" to "1920", "maxWidth" to "3839", "personIds" to "person",
                            "studios" to "Studio & Co",
                            "sortBy" to "DateCreated", "sortOrder" to "Descending", "startIndex" to "60", "parentId" to "library"
                        ).forEach { (k, v) ->
                            assertEquals(v, p[k], k)
                        }
                        respond("""{"Items":[],"TotalRecordCount":0}""", headers = headersOf(HttpHeaders.ContentType, "application/json"))
                    }
                }
            )
        )
        http.use {
            assertIs<ClientResult.Success<ItemPage>>(
                CatalogClient(
                    it,
                    identity
                ).items(viewer, BrowseQuery("library", sortBy = "DateCreated", descending = true, startIndex = 60, filters = filters))
            )
        }
        assertTrue(LibraryFilters().parameters().values.all { it == null })
        assertFalse(LibraryFilters().active)
        assertEquals("719", LibraryFilters(resolution = VideoResolution.SD).parameters()["maxWidth"])
        assertEquals("3840", LibraryFilters(resolution = VideoResolution.UHD).parameters()["minWidth"])
        assertNull(LibraryFilters(resolution = VideoResolution.UHD).parameters()["maxWidth"])
    }

    @Test fun everyPinUsesViewerCatalogQueryWithoutCachedContents() {
        assertEquals("box", HomePin(HomePinKind.COLLECTION, "box").query().parentId)
        assertFalse(HomePin(HomePinKind.PLAYLIST, "list").query().recursive)
        assertEquals("Adventure", HomePin(HomePinKind.GENRE, "Adventure").query().filters.genre)
        assertEquals("Workshop", HomePin(HomePinKind.STUDIO, "Workshop").query().filters.studio)
        assertTrue(HomePin(HomePinKind.FAVORITES).query().filters.favorite)
        assertTrue(HomePin(HomePinKind.GENRE, "Adventure").query().recursive)
    }

    @Test fun facetsPinsSearchAndDisplayPreferencesUseOnlyCurrentViewerEvenOnDenial() = runTest {
        val seen = mutableListOf<String>()
        val http = HttpClient(
            MockEngine(
                io.ktor.client.engine.mock.MockEngineConfig().apply {
                    dispatcher = kotlinx.coroutines.test.StandardTestDispatcher(testScheduler)
                    addHandler { request ->
                        seen += request.url.encodedPath
                        assertEquals("v", request.url.parameters["userId"])
                        assertTrue(request.headers[HttpHeaders.Authorization].orEmpty().contains("viewer-token"))
                        respond("{}", HttpStatusCode.Forbidden, headersOf(HttpHeaders.ContentType, "application/json"))
                    }
                }
            )
        )
        http.use {
            val service = CatalogClient(it, identity)
            assertIs<ClientResult.Failure>(service.facets(viewer, "restricted"))
            listOf("Genres", "Studios", "Persons", "BoxSet", "Playlist").forEach { kind ->
                assertIs<ClientResult.Failure>(service.namedItems(viewer, kind, "restricted", "query", 60))
            }
            assertIs<ClientResult.Failure>(service.displayPreferences(viewer))
            assertIs<ClientResult.Failure>(service.saveDisplayPreferences(viewer, Json.parseToJsonElement("{}").jsonObject))
            assertIs<ClientResult.Failure>(SearchClient(it, identity).search(viewer, "story", SearchKind.PEOPLE))
            assertIs<ClientResult.Failure>(service.item(viewer, "restricted"))
        }
        assertEquals(10, seen.size)
    }

    @Test
    fun deniedParentNeverReachesLeakyMetadataOrLatestEndpoints() = runTest {
        val seen = mutableListOf<String>()
        val http = HttpClient(
            MockEngine(
                io.ktor.client.engine.mock.MockEngineConfig().apply {
                    dispatcher = kotlinx.coroutines.test.StandardTestDispatcher(testScheduler)
                    addHandler { request ->
                        val path = request.url.encodedPath.removePrefix("/base/")
                        seen += path
                        when (path) {
                            "Items/denied" -> respond("{}", HttpStatusCode.NotFound)
                            "Items" -> respond("{}", HttpStatusCode.Unauthorized)
                            else -> respond("""{"Items":[{"Id":"secret","Name":"Forbidden title"}],"Genres":["Forbidden genre"]}""")
                        }
                    }
                }
            )
        )
        http.use {
            val service = CatalogClient(it, identity)
            assertIs<ClientResult.Failure>(service.facets(viewer, "denied"))
            listOf("Genres", "Studios", "Persons").forEach { kind ->
                assertIs<ClientResult.Failure>(service.namedItems(viewer, kind, "denied"))
            }
            assertIs<ClientResult.Failure>(service.latest(viewer, "denied"))
        }
        assertEquals(listOf("Items/denied", "Items/denied", "Items/denied", "Items/denied", "Items"), seen)
    }

    @Test fun localFallbackSurvivesRemoteRecoveryAndRemainsIsolatedByServerAndViewer() = runTest {
        var fail = true
        var remote = homePreferencesDocument(
            Json.parseToJsonElement("""{"CustomPrefs":{"unrelated":"retain"}}""").jsonObject,
            HomePreferences()
        )
        var writes = 0
        val http = HttpClient(
            MockEngine(
                io.ktor.client.engine.mock.MockEngineConfig().apply {
                    dispatcher = kotlinx.coroutines.test.StandardTestDispatcher(testScheduler)
                    addHandler { request ->
                        if (fail) {
                            respond("{}", HttpStatusCode.ServiceUnavailable)
                        } else if (request.method == HttpMethod.Post) {
                            remote = Json.parseToJsonElement(request.body.toByteArray().decodeToString()).jsonObject
                            writes++
                            respond("", HttpStatusCode.NoContent)
                        } else {
                            respond(remote.toString())
                        }
                    }
                }
            )
        )
        val persistence = object : TextPersistence {
            var value: String? = null
            override suspend fun read() = value
            override suspend fun write(value: String) {
                this.value = value
            }
        }
        val accounts = AccountStore(persistence)
        accounts.remember(viewer)
        val other = viewer.copy(user = User("other", "Other"))
        accounts.remember(other)
        http.use {
            val store = HomePreferencesStore(CatalogClient(it, identity), accounts)
            val saved = store.change(viewer) { it.copy(landing = "libraries", mergeWatching = true) }
            assertEquals("libraries", saved.preferences.landing)
            assertTrue(saved.retrySave, "A failed server save must offer Retry")
            assertTrue(viewer.key in accounts.load().pendingHomePreferences)
            assertEquals(HomePreferences(), store.read(other).preferences)
            fail = false
            assertTrue(store.read(viewer).retrySave)
            assertTrue(store.read(viewer).preferences.mergeWatching) // older remote data cannot clobber pending local
            val synced = store.change(viewer) { it }
            assertEquals(1, writes)
            assertFalse(synced.retrySave, "Successful save must remove Retry")
            assertNull(synced.status)
            assertEquals(synced.preferences, readHomePreferences(remote))
            assertEquals("retain", remote["CustomPrefs"]!!.jsonObject["unrelated"]!!.toString().trim('"'))
            assertFalse(viewer.key in accounts.load().pendingHomePreferences)
            accounts.removeAccount(viewer.key)
            assertNull(accounts.load().homePreferences[viewer.key])
        }
    }

    /** The viewer changes a choice and leaves at once, with a server that is slow to answer: the choice stays, here and there. */
    @Test fun aChoiceIsKeptWhenTheScreenGoesBeforeTheServerAnswers() = runTest {
        val slow = kotlinx.coroutines.CompletableDeferred<Unit>()
        // Another device had saved a landing page this one hasn't seen.
        var remote = homePreferencesDocument(JsonObject(emptyMap()), HomePreferences(landing = "libraries"))
        val http = HttpClient(
            MockEngine(
                io.ktor.client.engine.mock.MockEngineConfig().apply {
                    dispatcher = kotlinx.coroutines.test.StandardTestDispatcher(testScheduler)
                    addHandler { request ->
                        slow.await()
                        if (request.method == HttpMethod.Post) {
                            remote = Json.parseToJsonElement(request.body.toByteArray().decodeToString()).jsonObject
                            respond("", HttpStatusCode.NoContent)
                        } else {
                            respond(remote.toString())
                        }
                    }
                }
            )
        )
        val accounts = AccountStore(
            object : TextPersistence {
                var value: String? = null
                override suspend fun read() = value
                override suspend fun write(value: String) {
                    this.value = value
                }
            }
        )
        accounts.remember(viewer)
        http.use {
            val store = HomePreferencesStore(CatalogClient(it, identity), accounts)
            val screen = launch { store.change(viewer) { saved -> saved.copy(nextUp = NextUpRule(30, true)) } }
            runCurrent()
            assertEquals(NextUpRule(30, true), store.saved(viewer).nextUp)
            screen.cancel()
            slow.complete(Unit)
            screen.join()
            assertEquals(HomePreferences(landing = "libraries", nextUp = NextUpRule(30, true)), readHomePreferences(remote))
            assertEquals(readHomePreferences(remote), store.saved(viewer))
            assertFalse(viewer.key in accounts.load().pendingHomePreferences)
        }
    }

    /** HOME-32: an app that doesn't know put-away shows rewrites the layout whole; the shows must not come back by it. */
    @Test
    fun putAwayShowsOutliveALayoutSavedByAnAppThatDoesNotKnowThem() {
        val mine = HomePreferences(landing = "libraries", putAway = mapOf("show" to "2026-12-20T20:00:00Z"))
        val saved = homePreferencesDocument(JsonObject(emptyMap()), mine)
        assertEquals(mine, readHomePreferences(saved))
        val custom = saved.getValue("CustomPrefs").jsonObject
        val older = JsonObject(
            saved + ("CustomPrefs" to JsonObject(custom + ("pictureshow.home.v1" to JsonPrimitive("""{"landing":"home"}"""))))
        )
        assertEquals(mine.copy(landing = "home"), readHomePreferences(older))
        val back = homePreferencesDocument(older, mine.copy(putAway = emptyMap()))
        assertTrue(readHomePreferences(back)!!.putAway.isEmpty())
        val broken = JsonObject(saved + ("CustomPrefs" to JsonObject(custom + ("pictureshow.putAway.v1" to JsonPrimitive("broken")))))
        assertEquals("libraries", readHomePreferences(broken)!!.landing)
    }
}
