/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.desktop

import app.pictureshow.core.*
import app.pictureshow.core.playback.*
import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import java.net.URLDecoder
import java.nio.file.Files
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.*
import kotlin.test.*

/** Stream C1 (catalog): title discovery, library browse/filters/rail/queue, Home layout and the photo viewer. */
class DesktopCatalogStreamTest {
    private class Engine : DesktopPlaybackEngine {
        @Volatile var opened = 0; @Volatile var ended = false
        override fun attach(window: java.awt.Window) {}
        override fun open(account: Account, decision: PlayDecision, position: Double, audio: Int, subtitle: Int, volume: Int) { clock.open(); opened++; ended = false }
        private val clock = TestClock()
        override fun snapshot() = EngineSnapshot(clock.at(1.0, opened > 0), 120.0, false, opened > 0, ended = ended)
        override fun mute(muted: Boolean) {}
        override fun togglePause() {}
        override fun seek(seconds: Double) {}
        override fun volume(value: Int) {}
        override fun selectAudio(index: Int) = true
        override fun selectSubtitle(index: Int) = true
        override fun fullscreen(enabled: Boolean) {}
        override fun close() {}
    }

    /** A small Jellyfin: items by id, per-parent children with real filter, sort and paging, and stored display preferences. */
    private class Server : AutoCloseable {
        data class Request(val method: String, val path: String, val query: Map<String, String>, val body: String)
        val requests = CopyOnWriteArrayList<Request>()
        @Volatile var beforeResponse: ((Request) -> Unit)? = null
        val executor = Executors.newCachedThreadPool()
        val http = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val url get() = "http://127.0.0.1:${http.address.port}"
        val items = ConcurrentHashMap<String, JsonObject>()
        val children = ConcurrentHashMap<String, List<String>>()
        val views = CopyOnWriteArrayList<String>()
        @Volatile var displayPreferences: JsonObject = buildJsonObject { put("Id", "usersettings"); put("CustomPrefs", buildJsonObject {}) }
        /** Saves of the above wait for this; [saves] counts the ones that got through. */
        @Volatile var saveGate = CountDownLatch(0)
        val saves = java.util.concurrent.atomic.AtomicInteger()
        @Volatile var configuration: JsonObject = buildJsonObject {}
        val failing: MutableSet<String> = ConcurrentHashMap.newKeySet()
        val special = ConcurrentHashMap<String, String>()
        @Volatile var nextUp: List<String> = emptyList()
        /** Playlists by id: each entry's own id and its title. As on a real server, only their own address says the entries. */
        val entries = ConcurrentHashMap<String, List<Pair<String, String>>>()
        @Volatile var refuseMoves = false
        @Volatile var resume: List<String> = emptyList()

        fun item(id: String, name: String, type: String, vararg extra: Pair<String, JsonElement>) {
            items[id] = buildJsonObject {
                put("Id", id); put("Name", name); put("Type", type); put("SortName", name.lowercase())
                put("IsFolder", type in setOf("CollectionFolder", "BoxSet", "Folder", "Series"))
                put("RunTimeTicks", 600_000_000L)
                extra.forEach { (k, v) -> put(k, v) }
            }
        }
        fun page(ids: List<String>, query: Map<String, String>): String {
            var list = ids.mapNotNull { items[it] }
            query["includeItemTypes"]?.split(",")?.let { types -> list = list.filter { it["Type"]!!.jsonPrimitive.content in types } }
            query["genres"]?.let { g -> list = list.filter { (it["Genres"] as? JsonArray)?.any { v -> v.jsonPrimitive.content == g } == true } }
            query["isPlayed"]?.let { p -> list = list.filter { ((it["UserData"] as? JsonObject)?.get("Played")?.jsonPrimitive?.boolean ?: false).toString() == p } }
            when (query["sortBy"]) {
                "SortName" -> list = list.sortedBy { it["SortName"]!!.jsonPrimitive.content }
                "Random" -> list = list.reversed()
            }
            if (query["sortOrder"] == "Descending") list = list.reversed()
            val total = list.size
            val start = query["startIndex"]?.toInt() ?: 0
            val limit = query["limit"]?.toInt() ?: Int.MAX_VALUE
            list = list.drop(start).take(limit)
            return buildJsonObject { put("Items", JsonArray(list)); put("TotalRecordCount", total); put("StartIndex", start) }.toString()
        }
        private fun ok(ids: List<String>) = page(ids, emptyMap())
        init {
            http.executor = executor
            http.createContext("/") { e ->
                val path = e.requestURI.path
                val query = e.requestURI.rawQuery.orEmpty().split("&").filter { "=" in it }
                    .associate { it.substringBefore("=") to URLDecoder.decode(it.substringAfter("="), "UTF-8") }
                val body = e.requestBody.bufferedReader().use { it.readText() }
                val request = Request(e.requestMethod, path, query, body)
                requests += request
                beforeResponse?.invoke(request)
                var status = 200
                val response = when {
                    path in failing -> { status = 500; "" }
                    path == "/System/Info/Public" -> """{"Id":"server","ServerName":"Demo cinema","ProductName":"Jellyfin Server","Version":"12.4.0"}"""
                    path == "/Users/Public" -> "[]"
                    path == "/QuickConnect/Enabled" -> "false"
                    path == "/Users/AuthenticateByName" -> """{"ServerId":"server","User":{"Id":"viewer","Name":"Viewer"},"AccessToken":"test-token"}"""
                    path == "/Users/Me" -> """{"Id":"viewer","Name":"Viewer"}"""
                    path == "/Users/viewer" -> buildJsonObject { put("Id", "viewer"); put("Configuration", configuration) }.toString()
                    path == "/DisplayPreferences/usersettings" && e.requestMethod == "POST" -> { saveGate.await(15, TimeUnit.SECONDS); displayPreferences = Json.parseToJsonElement(body).jsonObject; saves.incrementAndGet(); "" }
                    path == "/DisplayPreferences/usersettings" -> displayPreferences.toString()
                    path == "/UserViews" -> ok(views)
                    path == "/UserItems/Resume" -> ok(resume)
                    path.startsWith("/UserItems/") && path.endsWith("/UserData") && items.containsKey(path.split("/")[2]) -> {
                        val id = path.split("/")[2]
                        val before = items.getValue(id)
                        val data = JsonObject((before["UserData"] as? JsonObject).orEmpty() + Json.parseToJsonElement(body).jsonObject)
                        items[id] = JsonObject(before + ("UserData" to data))
                        data.toString()
                    }
                    path.startsWith("/UserPlayedItems/") -> buildJsonObject { put("Played", request.method == "POST") }.toString()
                    path == "/Shows/NextUp" -> ok(nextUp)
                    path.startsWith("/Playlists/") && path.endsWith("/Users/viewer") -> """{"UserId":"viewer","CanEdit":true}"""
                    path.startsWith("/Playlists/") -> {
                        val list = path.split("/")[2]
                        val now = entries.getValue(list)
                        fun keep(next: List<Pair<String, String>>) { entries[list] = next; children[list] = next.map { it.second } }
                        when {
                            request.method == "GET" -> {
                                val start = query["startIndex"]?.toInt() ?: 0
                                val rows = now.drop(start).take(query["limit"]?.toInt() ?: 200).map { (entry, id) -> JsonObject(items.getValue(id) + ("PlaylistItemId" to JsonPrimitive(entry))) }
                                buildJsonObject { put("Items", JsonArray(rows)); put("TotalRecordCount", now.size) }.toString()
                            }
                            refuseMoves -> { status = 403; "" }
                            request.method == "DELETE" -> { keep(now.filter { it.first !in query.getValue("entryIds").split(",") }); "" }
                            else -> { val moved = now.first { it.first == path.split("/")[4] }; keep((now - moved).toMutableList().apply { add(path.split("/")[6].toInt(), moved) }); "" }
                        }
                    }
                    path == "/Items/Filters" -> """{"Genres":["Drama","Comedy"],"Years":[2001],"OfficialRatings":["PG"]}"""
                    path.endsWith("/Ancestors") -> "[]"
                    path.endsWith("/LocalTrailers") -> special["trailers:" + path.split("/")[2]] ?: "[]"
                    path.endsWith("/SpecialFeatures") -> special["extras:" + path.split("/")[2]] ?: "[]"
                    path.endsWith("/Similar") -> special["similar:" + path.split("/")[2]] ?: """{"Items":[]}"""
                    path.endsWith("/PlaybackInfo") -> """{"PlaySessionId":"session","MediaSources":[{"Id":"source","Container":"mkv","SupportsDirectPlay":true,"RunTimeTicks":1200000000,"DefaultAudioStreamIndex":1,"MediaStreams":[{"Type":"Video","Index":0,"Codec":"h264"},{"Type":"Audio","Index":1,"Codec":"aac"}]}]}"""
                    path.startsWith("/Sessions/") || path.startsWith("/Videos/") -> ""
                    path == "/Items" && query["ids"] != null -> ok(query.getValue("ids").split(","))
                    path == "/Items" && query["parentId"] != null -> {
                        val parent = query.getValue("parentId")
                        val ids = if (query["recursive"] == "true") descendants(parent) else children[parent].orEmpty()
                        page(ids, query)
                    }
                    path == "/Items" -> page(items.keys.sorted(), query + ("includeItemTypes" to (query["includeItemTypes"] ?: "Movie,Series")))
                    path.startsWith("/Items/") && items.containsKey(path.removePrefix("/Items/")) -> items.getValue(path.removePrefix("/Items/")).toString()
                    else -> { status = 404; "" }
                }
                e.responseHeaders.set("Content-Type", "application/json")
                if (response.isEmpty()) e.sendResponseHeaders(if (status == 200) 204 else status, -1)
                else { val bytes = response.toByteArray(); e.sendResponseHeaders(status, bytes.size.toLong()); e.responseBody.write(bytes) }
                e.close()
            }
            http.start()
        }
        fun descendants(parent: String): List<String> = children[parent].orEmpty().flatMap { listOf(it) + descendants(it) }
        fun itemsQueries(parent: String) = requests.filter { it.path == "/Items" && it.query["parentId"] == parent }
        override fun close() { http.stop(0); executor.shutdownNow() }
    }

    private suspend fun DesktopController.await(predicate: (DesktopState) -> Boolean): DesktopState = withTimeout(10000) { state.first(predicate) }
    private suspend fun DesktopController.login(s: Server) {
        start(); await { it.route == DesktopRoute.Servers && !it.busy }
        connect(s.url); await { it.route == DesktopRoute.SignIn && !it.busy }
        signIn("Viewer", "correct"); await { it.account != null && !it.busy && it.catalog.preferences != null }
    }
    private fun directory() = Files.createTempDirectory("pictureshow-desktop-c1-").toFile()
    private fun moviesLibrary(s: Server) {
        s.item("movies", "Movies", "CollectionFolder", "CollectionType" to JsonPrimitive("movies"))
        s.views += "movies"
        s.item("folder", "A folder", "Folder")
        s.item("m1", "Alpha", "Movie", "Genres" to JsonArray(listOf(JsonPrimitive("Drama"))))
        s.item("m2", "Bravo", "Movie", "Genres" to JsonArray(listOf(JsonPrimitive("Comedy"))))
        s.item("m3", "Charlie", "Movie", "Genres" to JsonArray(listOf(JsonPrimitive("Drama"))), "UserData" to buildJsonObject { put("Played", true) })
        s.children["movies"] = listOf("folder")
        s.children["folder"] = listOf("m1", "m2", "m3")
    }

    // ------------------------------------------------------------ BROWSE-04, 01..03, HOME-06

    @Test fun moviesLibraryListsTitlesNotFoldersAndFiltersReplaceTheResultSet(): Unit = runBlocking {
        Server().use { s ->
            moviesLibrary(s)
            DesktopController(directory(), playbackFactory = { Engine() }).use { c ->
                c.login(s)
                c.browse(s.items.getValue("movies").let { Json.decodeFromJsonElement<MediaItem>(it) })
                val first = c.await { it.route == DesktopRoute.Library && !it.busy && it.items.isNotEmpty() }
                assertEquals(listOf("m1", "m2", "m3"), first.items.map { it.id }, "BROWSE-04: titles under folders, never the folder")
                val query = s.itemsQueries("movies").first { it.query["fields"] != "SortName" && it.query["sortBy"] == "SortName" }.query
                assertEquals("Movie", query["includeItemTypes"]); assertEquals("true", query["recursive"])

                c.setLibraryFilters(LibraryFilters(genre = "Drama"))
                val drama = c.await { !it.busy && it.catalog.filters.genre == "Drama" && it.items.map(MediaItem::id) == listOf("m1", "m3") }
                assertEquals(2, drama.total)
                c.setLibraryFilters(drama.catalog.filters.copy(unwatched = true))
                val combined = c.await { !it.busy && it.catalog.filters.unwatched && it.items.size == 1 }
                assertEquals("m1", combined.items.single().id, "BROWSE-02: genre and unwatched combine")
                val last = s.itemsQueries("movies").last { it.query["fields"] != "SortName" }.query
                assertEquals("Drama", last["genres"]); assertEquals("false", last["isPlayed"]); assertEquals("0", last["startIndex"])
            }
        }
    }

    @Test fun sortAndListViewAreRememberedPerLibraryOnTheServer(): Unit = runBlocking {
        Server().use { s ->
            moviesLibrary(s)
            val movies = Json.decodeFromJsonElement<MediaItem>(s.items.getValue("movies"))
            DesktopController(directory(), playbackFactory = { Engine() }).use { c ->
                c.login(s)
                c.browse(movies, "DateCreated", true)
                c.await { it.route == DesktopRoute.Library && !it.busy && it.sortBy == "DateCreated" }
                c.setLibraryLook(LibraryDisplay(wide = true, size = PosterSize.Large))
                withTimeout(10000) { while (readHomePreferences(s.displayPreferences)?.libraries?.get("movies")?.wide != true) delay(20) }
                c.browse(movies, "PremiereDate", true)
                withTimeout(10000) { while (readHomePreferences(s.displayPreferences)?.libraries?.get("movies")?.sortBy != "PremiereDate") delay(20) }
                assertEquals(LibraryDisplay("PremiereDate", true, wide = true, size = PosterSize.Large), readHomePreferences(s.displayPreferences)?.libraries?.get("movies"), "a new order keeps the look")
                // To another order and straight back, before the first save has returned: the last choice is the one that stays.
                c.await { !it.catalog.saving && it.catalog.preferences?.libraries?.get("movies")?.sortBy == "PremiereDate" }
                val saved = s.saves.get(); s.saveGate = CountDownLatch(1)
                c.browse(movies, "Runtime", true); c.await { it.sortBy == "Runtime" }
                c.browse(movies, "PremiereDate", true); c.await { it.sortBy == "PremiereDate" }
                s.saveGate.countDown()
                withTimeout(10000) { while (s.saves.get() < saved + 2) delay(20) }
                assertEquals("PremiereDate", readHomePreferences(s.displayPreferences)?.libraries?.get("movies")?.sortBy)
                c.browse(movies, "DateCreated", true)
                c.setLibraryLook(c.state.value.catalog.look.copy(list = true))
                withTimeout(10000) { while (readHomePreferences(s.displayPreferences)?.libraries?.get("movies")?.list != true) delay(20) }
            }
            // A fresh app on another device reads the same viewer's choice from the server.
            DesktopController(directory(), playbackFactory = { Engine() }).use { c ->
                c.login(s)
                c.browse(movies)
                val state = c.await { it.route == DesktopRoute.Library && !it.busy && it.items.isNotEmpty() }
                assertEquals("DateCreated", state.sortBy); assertTrue(state.descending); assertTrue(state.catalog.listView)
                assertEquals(PosterSize.Large, state.catalog.posterSize)
            }
        }
    }

    @Test fun letterRailReadsSortNamesAndJumpLoadsThroughTheLettersFirstTitle(): Unit = runBlocking {
        Server().use { s ->
            s.item("movies", "Movies", "CollectionFolder", "CollectionType" to JsonPrimitive("movies")); s.views += "movies"
            val ids = (0 until 150).map { i -> "t$i".also { s.item(it, "${if (i < 140) "A" else "Z"} title ${100 + i}", "Movie") } }
            s.children["movies"] = ids
            DesktopController(directory(), playbackFactory = { Engine() }).use { c ->
                c.login(s)
                c.browse(Json.decodeFromJsonElement<MediaItem>(s.items.getValue("movies")))
                val loaded = c.await { it.route == DesktopRoute.Library && !it.busy && it.catalog.railIds?.size == 150 && it.items.size == 60 }
                val rail = s.itemsQueries("movies").single { it.query["fields"] == "SortName" }.query
                assertEquals("false", rail["enableImages"]); assertEquals("false", rail["enableUserData"]); assertEquals("Movie", rail["includeItemTypes"])
                assertEquals(setOf("A", "Z"), loaded.catalog.railNames.map(::jumpLetter).toSet())
                c.jumpToLetter("Z")
                val jumped = c.await { it.catalog.jumpTarget == "t140" }
                assertTrue(jumped.items.any { it.id == "t140" }, "the grid holds the target before it is focused")
                assertEquals(150, jumped.items.size)
            }
        }
    }

    // ------------------------------------------------------------ BROWSE-06

    @Test fun collectionPlayQueuesPlayableTitlesAdvancesAndStopReturnsToTheCollection(): Unit = runBlocking {
        Server().use { s ->
            s.item("set", "A box set", "BoxSet")
            s.item("q1", "First", "Movie"); s.item("q2", "Second", "Movie"); s.item("qs", "A show", "Series")
            for ((id, season) in listOf("e0" to 0, "e1" to 1, "e2" to 1)) s.item(id, id, "Episode", "ParentIndexNumber" to JsonPrimitive(season), "SeriesId" to JsonPrimitive("qs"))
            s.children["set"] = listOf("q1", "qs", "q2"); s.children["qs"] = listOf("e0", "e1", "e2")
            val engine = Engine()
            DesktopController(directory(), playbackFactory = { engine }).use { c ->
                c.login(s)
                c.open(Json.decodeFromJsonElement<MediaItem>(s.items.getValue("set")))
                c.await { it.route == DesktopRoute.Library && !it.busy && it.items.size == 3 }
                assertNull(s.itemsQueries("set").last().query["sortBy"]?.takeIf(String::isNotBlank), "a collection keeps its own order")
                c.playCollection(shuffle = false)
                for ((now, next) in listOf("q1" to "e1", "e1" to "e2", "e2" to "q2", "q2" to null)) {
                    val playing = c.await { it.playback?.item?.id == now && it.playback?.ready == true && !it.busy }
                    assertEquals(next, playing.playback?.nextEpisode?.id, "a show plays as its episodes in its place, without its specials, and the last title ends it")
                    if (next != null) c.nextEpisode()
                }
                c.stopPlayback()
                val back = c.await { it.route == DesktopRoute.Library && !it.busy }
                assertEquals("set", back.library?.id, "Stop returns to the collection that started the queue")
            }
        }
    }

    @Test fun aPlaylistPlaysOnFromTheRowPressedAndStandsOnTheTitleReached(): Unit = runBlocking {
        Server().use { s ->
            s.item("list", "A playlist", "Playlist")
            for (id in listOf("p1", "p2", "p3")) s.item(id, id, "Movie")
            // The second title stands in it twice, and the list goes on from the one that was pressed.
            s.children["list"] = listOf("p2", "p1", "p2", "p3")
            DesktopController(directory(), playbackFactory = { Engine() }).use { c ->
                c.login(s)
                c.open(Json.decodeFromJsonElement<MediaItem>(s.items.getValue("list")))
                c.await { it.route == DesktopRoute.Library && !it.busy && it.items.map(MediaItem::id) == listOf("p2", "p1", "p2", "p3") }
                c.playTitleList(1)
                assertEquals("p2", c.await { it.playback?.item?.id == "p1" && it.playback?.ready == true && !it.busy }.playback?.nextEpisode?.id)
                c.nextEpisode()
                assertEquals("p3", c.await { it.playback?.item?.id == "p2" && it.playback?.ready == true && !it.busy }.playback?.nextEpisode?.id)
                c.stopPlayback()
                assertEquals(2, c.await { it.route == DesktopRoute.Library && !it.busy }.catalog.listAt)
                c.sortTitleList("SortName", false)
                c.await { !it.busy && it.sortBy == "SortName" && it.items.map(MediaItem::id) == listOf("p1", "p2", "p2", "p3") }
            }
        }
    }

    @Test fun anOwnerMovesAndRemovesTheEntryItselfAndSeesWhatTheServerRefused(): Unit = runBlocking {
        Server().use { s ->
            s.item("list", "A playlist", "Playlist")
            for (id in listOf("p1", "p2", "p3")) s.item(id, id, "Movie")
            s.entries["list"] = listOf("e1" to "p2", "e2" to "p1", "e3" to "p2", "e4" to "p3")
            s.children["list"] = s.entries.getValue("list").map { it.second }
            DesktopController(directory(), playbackFactory = { Engine() }).use { c ->
                c.login(s)
                c.open(Json.decodeFromJsonElement<MediaItem>(s.items.getValue("list")))
                c.await { it.route == DesktopRoute.Library && !it.busy && it.items.size == 4 && it.catalog.listMine }
                suspend fun kept(vararg entry: String) = withTimeout(10000) { while (s.entries.getValue("list").map { it.first } != entry.toList()) delay(20) }
                // The same title stands in it twice: it is the second one that moves, and then the first that goes.
                c.moveInPlaylist(2, 0)
                assertEquals(listOf("p2", "p2", "p1", "p3"), c.state.value.items.map { it.id }, "shown at once")
                kept("e3", "e1", "e2", "e4")
                c.removeFromPlaylist(1)
                kept("e3", "e2", "e4")
                assertEquals(3, c.state.value.total)
                // Two at once arrive in the order they were made.
                c.moveInPlaylist(2, 0); c.moveInPlaylist(2, 0)
                kept("e2", "e4", "e3")
                c.moveInPlaylist(2, 0); c.moveInPlaylist(2, 1)
                kept("e3", "e4", "e2"); c.moveInPlaylist(2, 1)
                kept("e3", "e2", "e4")
                s.refuseMoves = true
                c.moveInPlaylist(0, 2)
                // Counted from a move that was refused, this one would take another title out.
                c.removeFromPlaylist(0)
                val refused = c.await { it.error != null && !it.busy }
                assertEquals(listOf("p2", "p1", "p3"), refused.items.map { it.id }, "back in the server's order")
            }
        }
    }

    @Test fun openPagesFollowWhatTheViewerWatchesOnAnotherDevice(): Unit = runBlocking {
        Server().use { s ->
            moviesLibrary(s)
            DesktopController(directory(), playbackFactory = { Engine() }).use { c ->
                c.login(s)
                fun message(user: String, item: String, ticks: Long) =
                    requireNotNull(parseUserDataChanged("""{"MessageType":"UserDataChanged","Data":{"UserId":"$user","UserDataList":[{"ItemId":"$item","PlaybackPositionTicks":$ticks,"Played":false}]}}"""))
                c.await { it.route == DesktopRoute.Home && !it.busy }
                val reads = s.requests.count { it.path == "/UserItems/Resume" }
                s.resume = listOf("m2")
                c.watchedElsewhere(message("someone-else", "m2", 300_000_000))
                c.watchedElsewhere(message("VIEWER", "M2", 300_000_000))
                c.await { st -> st.homeRows.any { row -> row.key == "watching" && row.items.any { it.id == "m2" } } }
                assertTrue(s.requests.count { it.path == "/UserItems/Resume" } > reads)

                c.browse(Json.decodeFromJsonElement<MediaItem>(s.items.getValue("movies")))
                c.await { it.route == DesktopRoute.Library && !it.busy && it.items.size == 3 }
                c.watchedElsewhere(message("someone-else", "m1", 100_000_000))
                c.watchedElsewhere(message("viewer", "m1", 100_000_000), from = "another server|viewer")
                c.watchedElsewhere(message("viewer", "m3", 200_000_000))
                assertEquals(listOf(0L, 200_000_000L), listOf("m1", "m3").map { id -> c.state.value.items.first { it.id == id }.userData.playbackPositionTicks })
            }
        }
    }

    @Test fun whatIsLikeAShowLeavesOutTheShowItselfInAnotherLibrary() {
        fun show(id: String, name: String, year: Int? = null) = MediaItem(id, name, "Series", productionYear = year)
        val like = likeWatched(listOf(show("twin", "The Harbor "), show("a", "Lighthouse", 2019), show("a4k", "Lighthouse", 2019), show("b", "Lighthouse", 1984)), listOf(show("seen", "The harbor")))
        assertEquals(listOf("a", "b"), like.map { it.id })
    }

    // ------------------------------------------------------------ HOME-31, HOME-32

    private fun watching(s: Server) {
        moviesLibrary(s)
        s.item("half", "Half seen", "Movie", "UserData" to buildJsonObject { put("PlaybackPositionTicks", 300_000_000L); put("PlayCount", 2); put("IsFavorite", true) })
        s.resume = listOf("half")
    }

    @Test fun removingForgetsOnlyThePlaceAndPuttingBackNeverOverwritesANewerOne(): Unit = runBlocking {
        Server().use { s ->
            watching(s)
            DesktopController(directory(), playbackFactory = { Engine() }).use { c ->
                c.login(s)
                val a = c.state.value.account!!
                fun kept() = s.items.getValue("half").getValue("UserData").jsonObject
                fun place() = kept().getValue("PlaybackPositionTicks").jsonPrimitive.long
                // The card can be older than what the server has: what comes back is the server's place.
                val card = c.await { state -> state.homeRows.any { row -> row.items.any { it.id == "half" } } }.homeRows.flatMap { it.items }.first { it.id == "half" }
                    .let { it.copy(userData = it.userData.copy(playbackPositionTicks = 100)) }
                val out = assertIs<ClientResult.Success<MediaItem>>(c.watching.takeOut(a, card)).value
                assertEquals(0L, place()); assertEquals(2, kept().getValue("PlayCount").jsonPrimitive.int); assertTrue(kept().getValue("IsFavorite").jsonPrimitive.boolean)
                assertIs<ClientResult.Success<MediaItem>>(c.watching.putBack(a, out))
                assertEquals(300_000_000L, place())
                c.watching.takeOut(a, card)
                s.items["half"] = JsonObject(s.items.getValue("half") + ("UserData" to buildJsonObject { put("PlaybackPositionTicks", 50_000_000L) }))
                c.watching.putBack(a, out)
                assertEquals(50_000_000L, place(), "started again since, on another device")
                c.watching.takeOut(a, card)
                c.watching.putBack(a.copy(user = a.user.copy(id = "someone else")), out)
                assertEquals(0L, place(), "another viewer here never gets someone else's place")
            }
        }
    }

    @Test fun aStartOpensOnTheLastHomeAndSigningOutForgetsIt(): Unit = runBlocking {
        Server().use { s ->
            watching(s)
            val folder = directory()
            val homes = java.io.File(folder, "home")
            // A file seen in the listing can be the one being swapped in, gone or renamed by the time it is read.
            fun keptTexts() = homes.listFiles().orEmpty().mapNotNull { runCatching { java.nio.file.Files.readString(it.toPath()) }.getOrNull() }
            DesktopController(folder, playbackFactory = { Engine() }).use { c ->
                c.login(s)
                c.await { state -> !state.busy && state.homeRows.any { row -> row.items.any { it.id == "half" } } }
                withTimeout(10000) { while (keptTexts().none { "half" in it }) delay(20) }
                assertTrue(keptTexts().none { "test-token" in it })
            }
            val answer = CountDownLatch(1)
            s.beforeResponse = { if (it.path == "/Users/Me") answer.await(10, TimeUnit.SECONDS) }
            s.resume = emptyList()
            DesktopController(folder, playbackFactory = { Engine() }).use { c ->
                c.start()
                val shown = c.await { it.route == DesktopRoute.Home && it.homeRows.isNotEmpty() }
                assertEquals(1L, answer.count, "shown before the server has answered anything")
                assertTrue(shown.homeRows.any { row -> row.items.any { it.id == "half" } })
                answer.countDown()
                c.await { state -> !state.busy && state.homeRows.isNotEmpty() && state.homeRows.none { row -> row.key == "watching" && row.items.any { it.id == "half" } } }
                c.signOut()
                c.await { it.route == DesktopRoute.Accounts && !it.busy }
                withTimeout(10000) { while (homes.listFiles().orEmpty().isNotEmpty()) delay(20) }
            }
        }
    }

    // ------------------------------------------------------------ CAT-30..32

    @Test fun titlePageShowsTrailersExtrasAndMoreLikeThisAndAFailedReadDropsOnlyItsRow(): Unit = runBlocking {
        Server().use { s ->
            s.item("film", "The film", "Movie", "RemoteTrailers" to JsonArray(listOf(buildJsonObject { put("Url", "https://www.youtube.com/watch?v=abcdefghijk"); put("Name", "Teaser") })))
            s.item("other", "Other film", "Movie")
            s.special["extras:film"] = """[{"Id":"x1","Name":"Making of","Type":"Video","ExtraType":"BehindTheScenes","RunTimeTicks":1200000000}]"""
            s.special["similar:film"] = """{"Items":[{"Id":"film","Name":"The film","Type":"Movie"},{"Id":"other","Name":"Other film","Type":"Movie"}]}"""
            s.failing += "/Items/film/LocalTrailers"
            DesktopController(directory(), playbackFactory = { Engine() }).use { c ->
                c.login(s)
                c.detail(Json.decodeFromJsonElement<MediaItem>(s.items.getValue("film")))
                val state = c.await { it.route == DesktopRoute.Detail && it.catalog.discoveryFor == "film" && it.catalog.trailers.isNotEmpty() && it.catalog.extras.isNotEmpty() && it.catalog.similar.isNotEmpty() }
                assertEquals("YouTube", trailerLine(state.catalog.trailers.single()), "a failed local read still shows the online trailer")
                assertEquals(listOf("other"), state.catalog.similar.map { it.id }, "More like this never lists the title itself")
                assertTrue(extraLine(state.catalog.extras.single()).startsWith(extraLabel("BehindTheScenes")!!))
                var opened: String? = null
                c.openTrailer(state.catalog.trailers.single()) { opened = it; false }
                val refused = c.await { it.catalog.trailerMessage != null }
                assertEquals("https://www.youtube.com/watch?v=abcdefghijk", opened)
                assertTrue(refused.catalog.trailerMessage!!.contains("web browser"))
            }
        }
    }

    @Test fun anExtraPlaysAndStopReturnsToTheTitlePage(): Unit = runBlocking {
        Server().use { s ->
            s.item("film", "The film", "Movie")
            s.item("x1", "Making of", "Video", "ExtraType" to JsonPrimitive("BehindTheScenes"))
            s.special["extras:film"] = """[{"Id":"x1","Name":"Making of","Type":"Video","ExtraType":"BehindTheScenes"}]"""
            DesktopController(directory(), playbackFactory = { Engine() }).use { c ->
                c.login(s)
                c.detail(Json.decodeFromJsonElement<MediaItem>(s.items.getValue("film")))
                val state = c.await { it.catalog.extras.isNotEmpty() && !it.busy }
                c.playExtra(state.catalog.extras.single())
                c.await { it.playback?.item?.id == "x1" && it.playback?.ready == true }
                c.stopPlayback()
                val back = c.await { it.route == DesktopRoute.Detail && !it.busy && it.detail?.id == "film" }
                assertEquals("film", back.detail?.id, "Stop returns to the title, not to the extra's own page")
            }
        }
    }

    // ------------------------------------------------------------ HOME-01..13

    @Test fun coldHomeShowsOnlyTheCompletedPrefixOfTheSavedOrder(): Unit = runBlocking {
        Server().use { s ->
            moviesLibrary(s)
            s.resume = listOf("m1")
            s.displayPreferences = homePreferencesDocument(s.displayPreferences,
                HomePreferences(order = listOf("watching", "latest:movies", "libraries")))
            val releaseLatest = CountDownLatch(1)
            s.beforeResponse = { request ->
                if (request.path == "/Items" && request.query["parentId"] == "movies" && request.query["sortBy"] == "DateCreated") {
                    releaseLatest.await(15, TimeUnit.SECONDS)
                }
            }
            DesktopController(directory(), playbackFactory = { Engine() }).use { c ->
                val signIn = async { c.login(s) }
                try {
                    val partial = c.await { it.catalog.homeSettling && it.homeRows.any { row -> row.key == "watching" } }
                    assertEquals(listOf("watching"), partial.homeRows.map { it.key })
                } finally {
                    releaseLatest.countDown()
                }
                signIn.await()
                assertEquals(listOf("watching", "latest:movies", "libraries"), c.state.value.homeRows.map { it.key })
            }
        }
    }

    @Test fun homeReusesTheShowDateUntilWatchStateChangesOrTheViewerRefreshes(): Unit = runBlocking {
        Server().use { s ->
            s.item("film", "Film", "Movie", "UserData" to buildJsonObject {
                put("PlaybackPositionTicks", 1000); put("LastPlayedDate", "2026-12-03T10:00:00Z")
            })
            s.item("next", "Next episode", "Episode", "SeriesId" to JsonPrimitive("show"))
            s.item("previous", "Previous episode", "Episode", "UserData" to buildJsonObject {
                put("Played", true); put("LastPlayedDate", "2026-12-16T21:00:00Z")
            })
            s.item("older", "Earlier episode", "Episode", "UserData" to buildJsonObject {
                put("Played", true); put("LastPlayedDate", "2026-12-01T10:00:00Z")
            })
            s.children["show"] = listOf("previous")
            s.resume = listOf("film")
            s.nextUp = listOf("next")
            val releaseConfig = CountDownLatch(1)
            s.beforeResponse = { request ->
                if (request.path == "/Users/viewer") releaseConfig.await(15, TimeUnit.SECONDS)
            }
            fun watchingIds(state: DesktopState) = state.homeRows.single { it.key == "watching" }.items.map { it.id }
            val expected = listOf("next", "film")
            DesktopController(directory(), playbackFactory = { Engine() }).use { c ->
                val signIn = async { c.login(s) }
                try {
                    val first = c.await { it.homeRows.any { row -> row.key == "watching" } }
                    assertTrue(first.catalog.homeSettling)
                    assertEquals(expected, watchingIds(first))
                } finally {
                    releaseConfig.countDown()
                }
                signIn.await()
                assertEquals(expected, watchingIds(c.state.value))
                val query = s.itemsQueries("show").single().query
                assertEquals("Episode", query["includeItemTypes"]); assertEquals("true", query["recursive"])
                assertEquals("DatePlayed", query["sortBy"]); assertEquals("Descending", query["sortOrder"])
                assertEquals("1", query["limit"]); assertEquals("true", query["enableUserData"])

                c.home()
                assertEquals(expected, watchingIds(c.await { !it.busy }))
                assertEquals(2, s.requests.count { it.path == "/Shows/NextUp" })
                assertEquals(1, s.itemsQueries("show").size)

                // Unwatching an earlier episode keeps the same Next Up id. Back restores a cached Home.
                c.detail(Json.decodeFromJsonElement<MediaItem>(s.items.getValue("previous")))
                c.await { it.route == DesktopRoute.Detail && !it.busy }
                c.toggleWatched()
                c.await { !it.busy && it.detail?.isWatched == false }
                s.children["show"] = listOf("older")
                c.back()
                assertEquals(listOf("film", "next"), watchingIds(c.await { it.route == DesktopRoute.Home && !it.busy }))
                assertEquals(2, s.itemsQueries("show").size)

                s.children["show"] = listOf("previous")
                c.refreshHome()
                assertEquals(expected, watchingIds(c.await { !it.busy }))
                assertEquals(3, s.itemsQueries("show").size)
            }
        }
    }

    @Test fun anEmptyWatchingRefreshKeepsTheVisibleRowUntilTheViewerLeavesIt(): Unit = runBlocking {
        Server().use { s ->
            moviesLibrary(s)
            s.resume = listOf("m1")
            DesktopController(directory(), playbackFactory = { Engine() }).use { c ->
                c.login(s)
                val accountKey = c.state.value.account!!.key
                c.homeViewport(accountKey, setOf("watching"))
                s.resume = emptyList()
                c.home()
                val held = c.await { !it.busy && it.catalog.pendingWatching != null }
                assertEquals(listOf("m1"), held.homeRows.single { it.key == "watching" }.items.map { it.id })
                assertNull(held.catalog.pendingWatching?.replacement)
                c.homeViewport(accountKey, emptySet())
                assertTrue(c.state.value.homeRows.none { it.key == "watching" })
            }
        }
    }

    @Test fun homeAppliesSavedLayoutPinsSeparateNextUpAndServerExclusions(): Unit = runBlocking {
        Server().use { s ->
            moviesLibrary(s)
            s.item("e1", "Pilot", "Episode", "SeriesId" to JsonPrimitive("show"), "SeriesName" to JsonPrimitive("Show"), "IndexNumber" to JsonPrimitive(1), "ParentIndexNumber" to JsonPrimitive(1))
            s.nextUp = listOf("e1")
            s.item("favs", "unused", "Folder")
            s.configuration = buildJsonObject { put("LatestItemsExcludes", JsonArray(listOf(JsonPrimitive("movies")))) }
            s.displayPreferences = homePreferencesDocument(s.displayPreferences,
                HomePreferences(order = listOf("nextup", "libraries"), mergeWatching = false, pins = listOf(HomePin(HomePinKind.GENRE, "Drama"))))
            DesktopController(directory(), playbackFactory = { Engine() }).use { c ->
                c.login(s)
                val home = c.await { it.route == DesktopRoute.Home && !it.busy && it.homeRows.any { r -> r.key.startsWith("pin:") } }
                assertEquals(listOf("nextup", "libraries", "pin:GENRE:Drama"), home.homeRows.map { it.key }, "saved order first, then the rest")
                assertNull(home.homeRows.firstOrNull { it.key.startsWith("latest:") }, "HOME-08: the server's Latest exclusion holds")

                // HOME-04: removing a series from Next up saves and drops its row.
                c.changeHome { it.copy(hiddenSeries = it.hiddenSeries + "show") }
                c.await { it.catalog.preferences?.hiddenSeries == setOf("show") && !it.catalog.saving && it.homeRows.none { r -> r.key == "nextup" } }
                assertEquals(setOf("show"), readHomePreferences(s.displayPreferences)?.hiddenSeries)
            }
        }
    }

    @Test fun separateNextUpSettingIsTheSavedMergeChoice(): Unit = runBlocking {
        Server().use { s ->
            moviesLibrary(s)
            s.item("e1", "Pilot", "Episode", "SeriesId" to JsonPrimitive("show"), "SeriesName" to JsonPrimitive("Show"), "IndexNumber" to JsonPrimitive(1), "ParentIndexNumber" to JsonPrimitive(1))
            s.nextUp = listOf("e1")
            DesktopController(directory(), playbackFactory = { Engine() }).use { c ->
                c.login(s)
                val merged = c.await { it.homeRows.any { r -> r.key == "watching" } }
                assertEquals("Next · S1 E1", merged.homeRows.first { it.key == "watching" }.captions["e1"])
                c.changeHome { it.copy(mergeWatching = false) }
                c.await { it.homeRows.any { r -> r.key == "nextup" } && it.homeRows.none { r -> r.key == "watching" } }
                assertEquals(false, readHomePreferences(s.displayPreferences)?.mergeWatching)
            }
        }
    }

    @Test fun savedLandingOpensTheLibraryOnceAndHomeStaysReachable(): Unit = runBlocking {
        Server().use { s ->
            moviesLibrary(s)
            s.displayPreferences = homePreferencesDocument(s.displayPreferences, HomePreferences(landing = "library:movies"))
            DesktopController(directory(), playbackFactory = { Engine() }).use { c ->
                c.login(s)
                val landed = c.await { it.route == DesktopRoute.Library && !it.busy && it.items.isNotEmpty() }
                assertEquals("movies", landed.library?.id)
                c.home()
                val home = c.await { it.route == DesktopRoute.Home && !it.busy }
                assertEquals(DesktopRoute.Home, home.route, "the landing applies once per session; Home is never redirected again")
            }
        }
    }

    @Test fun unreachableServerKeepsHomeRowsWithOneLine(): Unit = runBlocking {
        val s = Server()
        moviesLibrary(s)
        DesktopController(directory(), playbackFactory = { Engine() }).use { c ->
            c.login(s)
            val before = c.await { it.route == DesktopRoute.Home && !it.busy && it.homeRows.isNotEmpty() }
            s.close()
            c.home()
            val after = c.await { it.route == DesktopRoute.Home && !it.busy && it.catalog.homeNotice != null }
            assertEquals(before.homeRows.map { it.key }, after.homeRows.map { it.key })
            assertEquals("Can't reach Demo cinema. Showing what was loaded earlier.", after.catalog.homeNotice)
            assertNull(after.error)
        }
    }

    // ------------------------------------------------------------ PHOTO-01/02

    @Test fun photoOpensAmongItsFolderAndStepsStopAtTheEndsUnlessSlideshow(): Unit = runBlocking {
        Server().use { s ->
            s.item("album", "Album", "Folder")
            listOf("p1", "p2", "p3").forEach { s.item(it, it, "Photo", "ParentId" to JsonPrimitive("album"), "ImageTags" to buildJsonObject { put("Primary", "tag") }) }
            s.children["album"] = listOf("p1", "p2", "p3")
            DesktopController(directory(), playbackFactory = { Engine() }).use { c ->
                c.login(s)
                c.open(Json.decodeFromJsonElement<MediaItem>(s.items.getValue("p3")))
                val open = c.await { it.route == DesktopRoute.Photo && it.catalog.photos.size == 3 }
                assertEquals(2, open.catalog.photoIndex)
                assertFalse(c.stepPhoto(forward = true, slideshow = false), "a manual move stops at the last photo")
                assertTrue(c.stepPhoto(forward = true, slideshow = true))
                assertEquals(0, c.state.value.catalog.photoIndex, "a slideshow wraps to the first")
                c.back()
                c.await { it.route != DesktopRoute.Photo }
            }
        }
    }

    /** Pilot 172 D1: a grid's photo arrives without ParentId (Jellyfin omits it from lists), yet opens among all of its album. */
    @Test fun photoFromAListWithoutParentIdStillOpensAmongItsAlbum(): Unit = runBlocking {
        Server().use { s ->
            s.item("album", "Album", "Folder")
            listOf("p1", "p2", "p3").forEach { s.item(it, it, "Photo", "ParentId" to JsonPrimitive("album"), "ImageTags" to buildJsonObject { put("Primary", "tag") }) }
            s.children["album"] = listOf("p1", "p2", "p3")
            DesktopController(directory(), playbackFactory = { Engine() }).use { c ->
                c.login(s)
                val listed = Json.decodeFromJsonElement<MediaItem>(JsonObject(s.items.getValue("p2") - "ParentId"))
                assertNull(listed.parentId)
                c.open(listed)
                val open = c.await { it.route == DesktopRoute.Photo && !it.busy }
                assertEquals(listOf("p1", "p2", "p3"), open.catalog.photos.map { it.id })
                assertEquals(1, open.catalog.photoIndex)
                assertTrue(c.stepPhoto(forward = true, slideshow = false))
            }
        }
    }

    // ------------------------------------------------------------ pure helpers

    @Test fun queueNextAndPhotoPositionLines() {
        val a = MediaItem("a", "A", "Movie"); val b = MediaItem("b", "B", "Movie")
        assertEquals(b, desktopQueueNext(listOf(a, b), a))
        assertNull(desktopQueueNext(listOf(a, b), b))
        assertNull(desktopQueueNext(listOf(a), b))
        assertEquals("3 of 12", photoPosition(2, 12, false, 5))
        assertEquals("3 of 12 · Slideshow, every 5 seconds", photoPosition(2, 12, true, 5))
        assertEquals("vimeo.com", trailerLine(TrailerChoice("r", "T", url = "https://www.vimeo.com/1")))
    }
}
