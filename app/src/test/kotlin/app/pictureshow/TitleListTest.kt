/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import androidx.lifecycle.ViewModelStore
import app.pictureshow.core.Account
import app.pictureshow.core.AccountStore
import app.pictureshow.core.BrowseQuery
import app.pictureshow.core.CatalogService
import app.pictureshow.core.ClientError
import app.pictureshow.core.ClientResult
import app.pictureshow.core.ErrorKind
import app.pictureshow.core.ItemPage
import app.pictureshow.core.ItemUserData
import app.pictureshow.core.MediaItem
import app.pictureshow.core.NextUpRule
import app.pictureshow.core.Server
import app.pictureshow.core.TextPersistence
import app.pictureshow.core.User
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain

/** BROWSE-06, BROWSE-12 and CAT-06b: what a list plays and in which order, and which title a season page's buttons mark. */
@OptIn(ExperimentalCoroutinesApi::class)
class TitleListTest {
    private val dispatcher = StandardTestDispatcher()
    private val store = ViewModelStore()
    private val account = Account(Server("s", "Test", "https://example.test", "12"), User("u", "Viewer"), "fake")
    private val service = CatalogModelsTest.FakeCatalog()
    private val accounts = AccountStore(object : TextPersistence {
        var kept: String? = null
        override suspend fun read(): String? = kept
        override suspend fun write(value: String) {
            kept = value
        }
    })
    private val session = CatalogSession(service, accounts)
    private val playlist = MediaItem("list", "Scary ones", "Playlist", isFolder = true, mediaType = "Video")
    private val collection = MediaItem("set", "Halloween", "BoxSet", isFolder = true)

    private fun film(id: String) = MediaItem(id, "Film $id", "Movie", runTimeTicks = 36_000_000_000)

    @BeforeTest fun setup() = Dispatchers.setMain(dispatcher)

    @AfterTest fun teardown() {
        store.clear()
        Dispatchers.resetMain()
    }

    private fun open(parent: MediaItem): TitleListViewModel {
        service.detail = ClientResult.Success(parent)
        return TitleListViewModel(account, parent, session).also { store.put(parent.id, it) }
    }

    @Test fun aPlaylistIsReadWholeInItsOwnOrderAndPlaysFromTheChosenRow() = runTest(dispatcher) {
        val titles = (1..230).map { film("f$it") }
        service.pageBlock = { query ->
            ClientResult.Success(ItemPage(titles.drop(query.startIndex).take(query.limit), titles.size))
        }
        val vm = open(playlist)
        var played = emptyList<String>()
        vm.play(200, { played = it.map(MediaItem::id) }, {})
        advanceUntilIdle()
        // No sort and not recursive: either of them loses the order its owner gave it.
        assertEquals(listOf("" to false, "" to false), service.queries.map { it.sortBy to it.recursive })
        assertEquals(titles.map { it.id }, vm.state.value.items.map { it.id })
        assertEquals("230 movies · 230h", listFacts(vm.state.value))
        assertEquals((201..230).map { "f$it" }, played)
    }

    @Test fun anotherOrderIsRememberedAndTheOwnOrderForgetsIt() = runTest(dispatcher) {
        accounts.remember(account)
        service.pageBlock = { ClientResult.Success(ItemPage(listOf(film("a")), 1)) }
        val vm = open(playlist)
        advanceUntilIdle()
        vm.sort("PremiereDate", true)
        advanceUntilIdle()
        assertEquals("PremiereDate", session.homePreferences.saved(account).libraries["list:order"]?.sortBy)
        assertEquals("PremiereDate" to true, service.queries.last().let { it.sortBy to it.descending })
        vm.sort("", false)
        advanceUntilIdle()
        assertNull(session.homePreferences.saved(account).libraries["list:order"])
        assertEquals("", service.queries.last().sortBy)
    }

    @Test fun aShowInACollectionPlaysAsItsEpisodesInItsPlace() = runTest(dispatcher) {
        val show = MediaItem("show", "Show", "Series", isFolder = true)
        fun episode(id: String, season: Int, index: Int) =
            MediaItem(id, id, "Episode", seriesId = "show", parentIndexNumber = season, indexNumber = index)
        service.pageBlock = { query ->
            val found = if (query.parentId == "show") {
                listOf(episode("special", 0, 1), episode("e1", 1, 1), episode("e2", 1, 2))
            } else {
                listOf(film("a"), show, film("b"))
            }
            ClientResult.Success(ItemPage(found, found.size))
        }
        val vm = open(collection)
        var played = emptyList<String>()
        vm.play(0, { played = it.map(MediaItem::id) }, {})
        advanceUntilIdle()
        assertEquals(listOf("a", "e1", "e2", "b"), played)
    }

    // A show longer than what is read before playing starts used to end the list inside it.
    @Test fun aListGoesOnPastALongShow() = runTest(dispatcher) {
        val show = MediaItem("show", "Show", "Series", isFolder = true)
        val episodes = listOf(MediaItem("special", "Special", "Episode", seriesId = "show", parentIndexNumber = 0)) +
            (1..750).map { MediaItem("e$it", "Episode $it", "Episode", seriesId = "show", parentIndexNumber = 1, indexNumber = it) }
        service.pageBlock = { query ->
            val all = if (query.parentId == "show") episodes else listOf(film("a"), show, film("b"))
            ClientResult.Success(ItemPage(all.drop(query.startIndex).take(query.limit), all.size))
        }
        val vm = open(collection)
        var list: PlayingList? = null
        vm.play(0, { first ->
            assertEquals(300, first.size, "It starts without waiting for all of it")
            list = PlayingLists.find(PlayingLists.hold(PlayingList(first)))
        }, {})
        advanceUntilIdle()
        assertEquals(listOf("a") + (1..750).map { "e$it" } + "b", list!!.titles.map(MediaItem::id))
        assertEquals("e300", list!!.after("e299")?.id)
        assertEquals("b", list!!.after("e750")?.id)
        assertNull(list!!.after("b"))
    }

    // The last page read before playing starts can end the list and still hold more than the first titles.
    @Test fun aLastShowThatCrossesTheFirstTitlesIsNotCut() = runTest(dispatcher) {
        val show = MediaItem("show", "Show", "Series", isFolder = true)
        val episodes = (1..350).map { MediaItem("e$it", "Episode $it", "Episode", seriesId = "show", parentIndexNumber = 1) }
        service.pageBlock = { query ->
            val all = if (query.parentId == "show") episodes else listOf(film("a"), show)
            ClientResult.Success(ItemPage(all.drop(query.startIndex).take(query.limit), all.size))
        }
        val vm = open(collection)
        var list: PlayingList? = null
        vm.play(0, { list = PlayingLists.find(PlayingLists.hold(PlayingList(it))) }, {})
        advanceUntilIdle()
        assertEquals(listOf("a") + episodes.map(MediaItem::id), list!!.titles.map(MediaItem::id))
    }

    @Test fun aServerAwayForAMomentIsAskedAgainAndOneThatStaysAwayIsSaid() = runTest(dispatcher) {
        val show = MediaItem("show", "Show", "Series", isFolder = true)
        val episodes = (1..500).map { MediaItem("e$it", "Episode $it", "Episode", seriesId = "show", parentIndexNumber = 1) }
        var away = 2
        service.pageBlock = { query ->
            val all = if (query.parentId == "show") episodes else listOf(show, film("b"))
            if (query.startIndex == 400 && away-- > 0) {
                ClientResult.Failure(ClientError(ErrorKind.NETWORK, "Away"))
            } else {
                ClientResult.Success(ItemPage(all.drop(query.startIndex).take(query.limit), all.size))
            }
        }
        val vm = open(collection)
        var list: PlayingList? = null
        val ready: (List<MediaItem>) -> Unit = { list = PlayingLists.find(PlayingLists.hold(PlayingList(it))) }
        vm.play(0, ready, {})
        advanceUntilIdle()
        assertEquals(episodes.map(MediaItem::id) + "b", list!!.titles.map(MediaItem::id))
        assertFalse(list!!.cutShort)
        away = Int.MAX_VALUE
        vm.play(0, ready, {})
        advanceUntilIdle()
        assertEquals(400, list!!.titles.size, "It ends where the reading stopped, and nothing is jumped over")
        assertTrue(list!!.cutShort)
    }

    @Test fun aHalfReadPlaylistReadsTheRestBeforeItPlays() = runTest(dispatcher) {
        val titles = (1..250).map { film("f$it") }
        var away = true
        service.pageBlock = { query ->
            if (query.startIndex > 0 && away) {
                ClientResult.Failure(ClientError(ErrorKind.NETWORK, "Away"))
            } else {
                ClientResult.Success(ItemPage(titles.drop(query.startIndex).take(query.limit), titles.size))
            }
        }
        val vm = open(playlist)
        advanceUntilIdle()
        assertEquals(200, vm.state.value.items.size)
        val said = mutableListOf<String>()
        vm.play(0, { error("half a list may not start") }, { said += it })
        advanceUntilIdle()
        vm.shuffle({ error("half a list may not start") }, { said += it })
        advanceUntilIdle()
        assertEquals(listOf(LIST_START_FAILED, LIST_START_FAILED), said)
        away = false
        var played = emptyList<String>()
        vm.shuffle({ played = it.map(MediaItem::id) }, { said += it })
        advanceUntilIdle()
        assertEquals(titles.map(MediaItem::id).toSet(), played.toSet())
        assertEquals(titles.map(MediaItem::id), vm.state.value.items.map(MediaItem::id), "The page has them all, once")
    }

    @Test fun aShowThatCannotBeReadIsNotReplacedByTheNextTitle() = runTest(dispatcher) {
        val show = MediaItem("show", "Show", "Series", isFolder = true)
        service.pageBlock = { query ->
            if (query.parentId == "show" || query.sortBy == "Random") {
                ClientResult.Failure(ClientError(ErrorKind.NETWORK, "Away"))
            } else {
                ClientResult.Success(ItemPage(listOf(film("a"), show, film("b")), 3))
            }
        }
        val vm = open(collection)
        val said = mutableListOf<String>()
        vm.play(1, { error("nothing else may start") }, { said += it })
        advanceUntilIdle()
        vm.shuffle({ error("nothing to shuffle") }, { said += it })
        advanceUntilIdle()
        assertEquals(listOf(LIST_START_FAILED, LIST_START_FAILED), said)
        var played = emptyList<String>()
        vm.play(0, { played = it.map(MediaItem::id) }, { said += it })
        advanceUntilIdle()
        assertEquals(listOf("a"), played, "Later on, the list ends before what can't be read")
    }

    @Test fun aListThatChangedDoesNotMoveUnderTheViewer() {
        val first = listOf(film("a"), film("b"))
        val list = PlayingList(first)
        list.grow(listOf(film("b"), film("a"), film("c")))
        assertEquals(first, list.titles)
        list.grow(first + film("c"))
        assertEquals("c", list.after("b")?.id)
    }

    @Test fun aCollectionShufflesOnTheServerAndSaysSoWhenNothingPlays() = runTest(dispatcher) {
        service.pageBlock = { query ->
            val found = if (query.sortBy == "Random") emptyList() else listOf(film("a"))
            ClientResult.Success(ItemPage(found, found.size))
        }
        val vm = open(collection)
        advanceUntilIdle()
        var said = 0
        vm.shuffle({ error("nothing to play") }, { said++ })
        advanceUntilIdle()
        assertEquals(1, said)
        assertTrue(service.queries.last().recursive)
        assertNull(vm.state.value.starting)
    }

    @Test fun thePlayerFollowsTheListAndStopsAfterItsLast() {
        val list = PlayingList(listOf(film("a"), film("b"), film("a"), film("c")))
        assertEquals("b", list.after("a")?.id)
        assertEquals("b", list.after("a")?.id, "asked again for the same title")
        assertEquals("a", list.after("b")?.id)
        assertEquals("c", list.after("a")?.id, "a title listed twice goes on from its second place")
        assertNull(list.after("c"))
    }

    @Test fun aTitleChosenInThePlayerMovesTheListThereAlsoBackwards() {
        val list = PlayingList(listOf(film("a"), film("b"), film("a"), film("c")))
        list.after("a")
        list.after("b")
        assertEquals("c", list.after("a")?.id)
        list.choose(1)
        assertEquals("c", list.after("a")?.id, "still on screen until the chosen one starts")
        assertEquals("a", list.after("b")?.id)
        list.choose(0)
        assertEquals("b", list.after("a")?.id, "the first of two is the one that was chosen")
        assertEquals("b", list.after("a")?.id)
    }

    @Test fun onlyTheNewestListAnswersToItsKey() {
        val first = PlayingLists.hold(PlayingList(listOf(film("a"))))
        val second = PlayingLists.hold(PlayingList(listOf(film("b"))))
        assertNull(PlayingLists.find(first))
        assertEquals("b", PlayingLists.find(second)?.titles?.single()?.id)
        assertNull(PlayingLists.find(0), "a title played by itself follows no list")
    }

    @Test fun aSeasonPagesMarkWritesTheEpisodeAndNotTheSeason() = runTest(dispatcher) {
        val season = MediaItem("s2", "Season 2", "Season", seriesId = "show", isFolder = true)
        val one = MediaItem("e1", "One", "Episode", seriesId = "show", seasonId = "s2", indexNumber = 1)
        service.detail = ClientResult.Success(season)
        service.seasonItems = ClientResult.Success(ItemPage(listOf(season)))
        var now = one
        service.episodeBlock = { _, _ -> ClientResult.Success(ItemPage(listOf(now))) }
        service.actionResult = ClientResult.Success(ItemUserData(played = true))
        val vm = CatalogDetailViewModel(account, season, session).also { store.put("detail", it) }
        advanceUntilIdle()
        now = one.copy(userData = ItemUserData(played = true))
        vm.episode(one, watched = true)
        advanceUntilIdle()
        assertEquals(listOf(Triple("played", "e1", true)), service.actions)
        assertTrue(vm.state.value.episodes.single().userData.played)
        vm.episode(vm.state.value.episodes.single(), watched = false)
        advanceUntilIdle()
        vm.played()
        advanceUntilIdle()
        assertEquals(listOf(Triple("favorite", "e1", true), Triple("played", "s2", true)), service.actions.drop(1))
    }

    @Test fun aLibrarysNextUpLeavesOutTheShowsBeingWatched() = runTest(dispatcher) {
        val library = MediaItem("tv", "Shows", "CollectionFolder", collectionType = "tvshows", isFolder = true)
        val started = MediaItem("a3", "A3", "Episode", seriesId = "a", userData = ItemUserData(playbackPositionTicks = 1_000))
        val same = MediaItem("a4", "A4", "Episode", seriesId = "a")
        val other = MediaItem("b1", "B1", "Episode", seriesId = "b")
        val catalog = object : CatalogService by service {
            override suspend fun libraryResume(account: Account, parentId: String) = ClientResult.Success(ItemPage(listOf(started)))
            override suspend fun nextUpRow(account: Account, rule: NextUpRule, parentId: String) =
                ClientResult.Success(ItemPage(listOf(same, other)))

            override suspend fun items(account: Account, query: BrowseQuery) = ClientResult.Success(ItemPage())
        }
        val vm = RecommendedLibraryViewModel(account, library, CatalogSession(catalog, accounts)).also { store.put("rec", it) }
        advanceUntilIdle()
        val rows = vm.state.value.rows.associate { row -> row.key to row.items.map(MediaItem::id) }
        assertEquals(listOf("a3"), rows["rec:resume"])
        assertEquals(listOf("b1"), rows["rec:nextup"])
    }
}
