/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import androidx.lifecycle.ViewModelStore
import app.pictureshow.core.Account
import app.pictureshow.core.AccountStore
import app.pictureshow.core.BrowseQuery
import app.pictureshow.core.CatalogService
import app.pictureshow.core.ClientResult
import app.pictureshow.core.HomePreferences
import app.pictureshow.core.ItemPage
import app.pictureshow.core.ItemUserData
import app.pictureshow.core.MediaItem
import app.pictureshow.core.MediaPerson
import app.pictureshow.core.MovieRecommendation
import app.pictureshow.core.NamedItem
import app.pictureshow.core.Server
import app.pictureshow.core.TextPersistence
import app.pictureshow.core.User
import app.pictureshow.core.homePreferencesDocument
import app.pictureshow.core.music.MusicService
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.json.JsonObject
import org.junit.Rule

/** Part Q tests: optional Home rows (HOME-15), Movies/TV Recommended progressive rows, Search suggestions, Music Recommended. */
@OptIn(ExperimentalCoroutinesApi::class)
class PersonalDiscoveryViewModelTest {
    @get:Rule
    val timeLimit = PerTestTimeLimit(180)

    private val dispatcher = StandardTestDispatcher()
    private val store = ViewModelStore()
    private val account = Account(Server("s", "Test", "https://example.test", "12"), User("u", "Viewer"), "token")

    @BeforeTest fun setup() = Dispatchers.setMain(dispatcher)

    @AfterTest fun teardown() {
        store.clear()
        Dispatchers.resetMain()
    }

    private object NoPersistence : TextPersistence {
        override suspend fun read(): String? = null
        override suspend fun write(value: String) {}
    }

    @Test fun optionalHomeRowsAreOffByDefaultAndMakeNoReadsUntilEnabled() = runTest(dispatcher) {
        var recommendationCalls = 0
        var historyCalls = 0
        var nextUpAllCalls = 0
        val moviesLib = MediaItem("movies", "Movies", "CollectionFolder", collectionType = "movies")
        val film = MediaItem("f1", "Solaris", "Movie")
        val recFilm = MediaItem("f2", "Stalker", "Movie")
        val castPerson = MediaPerson("p1", "Donatas Banionis", "Actor", "Actor", "tag-p1")
        val fake = CatalogModelsTest.FakeCatalog().apply {
            libraryViews = ClientResult.Success(ItemPage(listOf(moviesLib)))
            resumeItems = ClientResult.Success(ItemPage(listOf(film)))
            latestItems = mapOf("movies" to ClientResult.Success(listOf(film)))
        }
        var savedPrefs = HomePreferences()
        val service = object : CatalogService by fake {
            override suspend fun displayPreferences(account: Account) =
                ClientResult.Success(homePreferencesDocument(JsonObject(emptyMap()), savedPrefs))

            override suspend fun movieRecommendations(
                account: Account,
                parentId: String,
                categoryLimit: Int,
                itemLimit: Int
            ): ClientResult<List<MovieRecommendation>> {
                recommendationCalls++
                return ClientResult.Success(
                    listOf(MovieRecommendation(listOf(recFilm), "SimilarToRecentlyPlayed", "Solaris"))
                )
            }

            override suspend fun historyItems(
                account: Account,
                parentId: String,
                includeItemTypes: String,
                filters: String,
                sortBy: String,
                limit: Int
            ): ClientResult<ItemPage> {
                historyCalls++
                return ClientResult.Success(
                    ItemPage(listOf(film.copy(genres = listOf("Sci-Fi"), people = listOf(castPerson))))
                )
            }

            override suspend fun nextUpAll(account: Account, parentId: String, limit: Int): ClientResult<ItemPage> {
                nextUpAllCalls++
                return ClientResult.Success(ItemPage())
            }
        }
        val session = CatalogSession(service, AccountStore(NoPersistence))
        val vm = CatalogHomeViewModel(account, session).also { store.put("home-default", it) }
        advanceUntilIdle()
        assertEquals(listOf("watching", "latest:movies", "libraries"), vm.state.value.rows.map { it.key })
        assertEquals(0, recommendationCalls, "Disabled optional recommendation row must not query the server")
        assertEquals(0, historyCalls, "Disabled optional personal rows must not query history")
        assertEquals(0, nextUpAllCalls, "Disabled continue-series row must not query NextUp")

        // Enabling Because you watched and Cast you watch adds both rows via HOME-14 sources.
        savedPrefs = HomePreferences(optionalRows = setOf(HOME_ROW_BECAUSE_YOU_WATCHED, HOME_ROW_PEOPLE))
        vm.reload()
        advanceUntilIdle()
        val keys = vm.state.value.rows.map { it.key }
        assertTrue(HOME_ROW_BECAUSE_YOU_WATCHED in keys, "Enabled Because you watched row should appear: $keys")
        assertTrue(HOME_ROW_PEOPLE in keys, "Enabled Cast you watch row should appear: $keys")
        assertEquals("Because you watched Solaris", vm.state.value.rows.first { it.key == HOME_ROW_BECAUSE_YOU_WATCHED }.title)
        assertEquals("Person", vm.state.value.rows.first { it.key == HOME_ROW_PEOPLE }.items.first().type)
        assertTrue(recommendationCalls > 0)
        assertTrue(historyCalls > 0)
    }

    @Test fun moviesRecommendedPaintsTopRowWhilePersonalRowsLoadAndShowsCastAndGenres() = runTest(dispatcher) {
        val moviesLib = MediaItem("lib-m", "Movies", "CollectionFolder", collectionType = "movies")
        val resumed = MediaItem("m-res", "2046", "Movie", genres = listOf("Drama"))
        val similar = MediaItem("m-sim", "In the Mood for Love", "Movie")
        val unwatchedDrama = MediaItem("m-unw", "Chungking Express", "Movie", genres = listOf("Drama"))
        val actor = MediaPerson("p-tony", "Tony Leung", "Actor", "Actor", "tag-tony")
        val holdRecs = CompletableDeferred<Unit>()
        val fake = CatalogModelsTest.FakeCatalog()
        val service = object : CatalogService by fake {
            override suspend fun libraryResume(account: Account, parentId: String) = ClientResult.Success(ItemPage(listOf(resumed)))

            override suspend fun movieRecommendations(
                account: Account,
                parentId: String,
                categoryLimit: Int,
                itemLimit: Int
            ): ClientResult<List<MovieRecommendation>> {
                holdRecs.await()
                return ClientResult.Success(emptyList())
            }

            override suspend fun similar(account: Account, id: String) = ClientResult.Success(ItemPage(listOf(similar)))

            override suspend fun itemsWithPeople(account: Account, ids: List<String>) =
                ClientResult.Success(ItemPage(listOf(resumed.copy(people = listOf(actor)))))

            override suspend fun items(account: Account, query: BrowseQuery): ClientResult<ItemPage> =
                if (query.filters.genre == "Drama" && query.filters.unwatched) {
                    ClientResult.Success(ItemPage(listOf(unwatchedDrama)))
                } else {
                    ClientResult.Success(ItemPage(listOf(similar)))
                }
        }
        val session = CatalogSession(service, AccountStore(NoPersistence))
        val vm = RecommendedLibraryViewModel(account, moviesLib, session).also { store.put("rec-m", it) }
        runCurrent()
        assertEquals(listOf("rec:resume"), vm.state.value.rows.map { it.key }, "Top row paints before slower recs answer")
        assertFalse(vm.state.value.loading)

        holdRecs.complete(Unit)
        advanceUntilIdle()
        val titles = vm.state.value.rows.map { it.title }
        assertTrue("Because you watched 2046" in titles, "Fallback Similar row should show: $titles")
        assertTrue("Unwatched in Drama" in titles, "Top genre row should show: $titles")
        assertTrue("Cast you watch" in titles, "People row should show: $titles")
        assertEquals("Person", vm.state.value.rows.first { it.key == "rec:people" }.items.single().type)
    }

    /** review-f1 #5: a refresh while the first load is still arriving keeps streaming rows instead of freezing the page. */
    @Test fun aRefreshDuringTheFirstLoadKeepsShowingRowsAsTheyArrive() = runTest(dispatcher) {
        val moviesLib = MediaItem("lib-m", "Movies", "CollectionFolder", collectionType = "movies")
        val resumed = MediaItem("m-res", "2046", "Movie", genres = listOf("Drama"))
        val added = MediaItem("m-add", "Happy Together", "Movie")
        val holdRecs = CompletableDeferred<Unit>()
        val holdRated = CompletableDeferred<Unit>()
        val fake = CatalogModelsTest.FakeCatalog()
        val service = object : CatalogService by fake {
            override suspend fun libraryResume(account: Account, parentId: String) = ClientResult.Success(ItemPage(listOf(resumed)))

            override suspend fun movieRecommendations(
                account: Account,
                parentId: String,
                categoryLimit: Int,
                itemLimit: Int
            ): ClientResult<List<MovieRecommendation>> {
                holdRecs.await()
                return ClientResult.Success(emptyList())
            }

            override suspend fun items(account: Account, query: BrowseQuery): ClientResult<ItemPage> {
                if (query.sortBy == "CommunityRating") holdRated.await()
                return ClientResult.Success(ItemPage(listOf(added)))
            }
        }
        val session = CatalogSession(service, AccountStore(NoPersistence))
        val vm = RecommendedLibraryViewModel(account, moviesLib, session).also { store.put("rec-refresh", it) }
        runCurrent()
        assertEquals(listOf("rec:resume"), vm.state.value.rows.map { it.key })
        // The page comes back to the front (a resume after the first) while the first load is still arriving.
        vm.resumed()
        vm.resumed()
        holdRecs.complete(Unit)
        runCurrent()
        assertTrue("rec:added" in vm.state.value.rows.map { it.key }, "refresh streams: ${vm.state.value.rows.map { it.key }}")
        holdRated.complete(Unit)
        advanceUntilIdle()
        assertTrue("rec:rated" in vm.state.value.rows.map { it.key })
    }

    @Test fun tvRecommendedShowsContinueThisSeriesAndBecauseYouWatched() = runTest(dispatcher) {
        val tvLib = MediaItem("lib-tv", "TV Shows", "CollectionFolder", collectionType = "tvshows")
        val ep = MediaItem("e1", "Ep 2", "Episode", seriesId = "s-jojo", seriesName = "JoJo")
        val jojo = MediaItem(
            "s-jojo",
            "JoJo",
            "Series",
            genres = listOf("Animation"),
            people = listOf(MediaPerson("p1", "Actor One", "Actor", "Actor", "t1")),
            userData = ItemUserData(playedPercentage = 5.0, unplayedItemCount = 20)
        )
        val simSeries = MediaItem("s-eva", "Evangelion", "Series")
        val fake = CatalogModelsTest.FakeCatalog()
        val service = object : CatalogService by fake {
            override suspend fun libraryNextUp(account: Account, parentId: String) = ClientResult.Success(ItemPage(listOf(ep)))
            override suspend fun nextUpAll(account: Account, parentId: String, limit: Int) = ClientResult.Success(ItemPage(listOf(ep)))
            override suspend fun itemsWithPeople(account: Account, ids: List<String>) = ClientResult.Success(ItemPage(listOf(jojo)))
            override suspend fun similar(account: Account, id: String) = ClientResult.Success(ItemPage(listOf(simSeries)))
            override suspend fun items(account: Account, query: BrowseQuery) = ClientResult.Success(ItemPage(listOf(simSeries)))
        }
        val session = CatalogSession(service, AccountStore(NoPersistence))
        val vm = RecommendedLibraryViewModel(account, tvLib, session).also { store.put("rec-tv", it) }
        advanceUntilIdle()
        val titles = vm.state.value.rows.map { it.title }
        assertTrue("Continue this series" in titles, "TV Recommended should include Continue this series: $titles")
        assertTrue("Because you watched JoJo" in titles, "TV Recommended should include Because you watched: $titles")
        assertTrue("Unwatched in Animation" in titles, "TV Recommended should include top genre picks: $titles")
        assertTrue("Cast you watch" in titles, "TV Recommended should include Cast you watch: $titles")
    }

    @Test fun searchLoadsViewerSuggestionsBeforeTypingWithoutAffectingErrorState() = runTest(dispatcher) {
        val suggested = MediaItem("s1", "Howl's Moving Castle", "Movie")
        val next = MediaItem("n1", "Next Episode", "Episode", seriesId = "ser1", seriesName = "Show")
        val fake = CatalogModelsTest.FakeCatalog().apply {
            nextItems = ClientResult.Success(ItemPage(listOf(next)))
        }
        val service = object : CatalogService by fake {
            override suspend fun suggestions(account: Account, itemTypes: String, limit: Int) =
                ClientResult.Success(ItemPage(listOf(suggested)))
        }
        val accounts = AccountStore(NoPersistence)
        val vm = SearchViewModel(account, CatalogSession(service, accounts), accounts).also { store.put("search", it) }
        advanceUntilIdle()
        assertEquals(listOf("Up next", "Suggested for you"), vm.state.value.suggestions.map { it.title })
        assertFalse(vm.state.value.allFailed)
        assertFalse(vm.state.value.someFailed)
    }

    @Test fun musicRecommendedLoadsMostPlayedArtistsAlbumsRecentlyAddedAndInstantMix() = runTest(dispatcher) {
        val song1 = MediaItem(
            "song-1",
            "Valerie",
            "Audio",
            albumId = "alb-1",
            albumArtists = listOf(NamedItem("art-1", "Linda Ronstadt")),
            userData = ItemUserData(played = true, playCount = 3)
        )
        val album1 = MediaItem("alb-1", "Western Wall", "MusicAlbum", albumArtist = "Linda Ronstadt")
        val artist1 = MediaItem("art-1", "Linda Ronstadt", "MusicArtist")
        val mixTrack = MediaItem("mix-1", "Blue Bayou", "Audio")
        val baseMusic = MusicModelsTest.FakeMusic().apply {
            pages = { req ->
                when {
                    req.parameters["ids"] == "alb-1" -> ClientResult.Success(ItemPage(listOf(album1), 1))
                    req.parameters["ids"] == "art-1" -> ClientResult.Success(ItemPage(listOf(artist1), 1))
                    req.parameters["sortBy"] == "PlayCount,DatePlayed" -> ClientResult.Success(ItemPage(listOf(song1), 1))
                    req.parameters["sortBy"] == "DateCreated" -> ClientResult.Success(ItemPage(listOf(album1), 1))
                    else -> ClientResult.Success(ItemPage())
                }
            }
        }
        val fakeMusic = object : MusicService by baseMusic {
            override suspend fun instantMix(account: Account, item: String): ClientResult<ItemPage> {
                assertEquals("song-1", item)
                return ClientResult.Success(ItemPage(listOf(mixTrack), 1))
            }
        }
        val accounts = AccountStore(NoPersistence)
        val vm = MusicLibraryViewModel(
            account,
            MediaItem("m", "Music", "CollectionFolder", collectionType = "music"),
            fakeMusic,
            accounts
        ).also { store.put("music", it) }
        vm.ensureLandingLoaded()
        advanceUntilIdle()
        val landing = vm.state.value.landing
        assertEquals(listOf("alb-1"), landing.recentlyAdded.map(MediaItem::id))
        assertEquals(listOf("alb-1"), landing.mostPlayedAlbums.map(MediaItem::id))
        assertEquals(listOf("art-1"), landing.mostPlayedArtists.map(MediaItem::id))
        assertEquals(listOf("mix-1"), landing.instantMix.map(MediaItem::id))
        assertEquals("Instant mix · Valerie", landing.instantMixTitle)
    }
}
