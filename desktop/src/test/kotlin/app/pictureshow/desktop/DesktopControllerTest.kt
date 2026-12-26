/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.desktop

import app.pictureshow.core.*
import app.pictureshow.core.playback.*
import com.sun.net.httpserver.HttpServer
import java.io.File
import java.net.InetSocketAddress
import java.nio.file.Files
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import kotlin.test.*

class DesktopControllerTest {
    private class MemoryPersistence(var value: String? = null) : TextPersistence {
        var failure = false
        override suspend fun read(): String? { if (failure) error("read refused"); return value }
        override suspend fun write(value: String) { if (failure) error("write refused"); this.value = value }
    }
    private class Engine : DesktopPlaybackEngine {
        private val clock = TestClock()
        var opened = false; var closed = false; var position = 12.0; var paused = false; var ready = true
        var openedAudio: Int? = null; var openedSubtitle: Int? = null
        var formats = DesktopReceivedFormats()
        /** PLAY-02: how a start that never gets a picture looks. */
        var start: EngineSnapshot? = null
        var failSubtitleSelection = false
        var throwOpen = false; var throwSnapshot = false; var throwClose = false
        @Volatile var ended = false; @Volatile var error: String? = null; var muted = false
        /** PLAY-66: what had loaded ran out, and what the engine was asked to open again. */
        @Volatile var lost = false; val reopened = CopyOnWriteArrayList<List<Any>>()
        override fun reopen(account: Account, decision: PlayDecision, position: Double, audio: Int, subtitle: Int, paused: Boolean) {
            reopened += listOf(position, audio, subtitle, paused); this.position = position; this.paused = paused; lost = false
        }
        override fun attach(window: java.awt.Window) {}
        override fun open(account: Account, decision: PlayDecision, position: Double, audio: Int, subtitle: Int, volume: Int) { clock.open(); opened = true; openedAudio = audio; openedSubtitle = subtitle; this.position = position; if (throwOpen) error("startup failed after media opened") }
        override fun snapshot(): EngineSnapshot { if (throwSnapshot) error("native property unavailable"); start?.let { return it }; val on = opened && !closed && ready; return EngineSnapshot(clock.at(position, on && !paused), 180.0, paused, on, ended = ended, error = error, received = formats, lost = lost) }
        override fun mute(muted: Boolean) { this.muted = muted }
        override fun togglePause() { paused = !paused }
        override fun seek(seconds: Double) { position = seconds }
        override fun volume(value: Int) {}
        override fun selectAudio(index: Int) = true
        override fun selectSubtitle(index: Int) = !failSubtitleSelection
        override fun fullscreen(enabled: Boolean) {}
        override fun close() { closed = true; if (throwClose) error("GPU drain failed") }
    }
    private class Fixture : AutoCloseable {
        val requests = CopyOnWriteArrayList<Pair<String, String>>()
        val activeEncodingQueries = CopyOnWriteArrayList<String>()
        val executor = Executors.newCachedThreadPool()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val url get() = "http://127.0.0.1:${server.address.port}"
        var failLatest = false
        val latestFailures = java.util.concurrent.atomic.AtomicInteger()
        var slowMovie = false
        var unauthorized = false
        var itemUnauthorized = false
        var transcode = false
        @Volatile var defaultSubtitleIndex: Int? = null
        @Volatile var deliverSubtitleOnExplicitRequest = false
        @Volatile var deliverDefaultSubtitleUrl = false
        @Volatile var embedBitmapOnExplicitRequest = false
        @Volatile var subtitleCodec = "subrip"
        @Volatile var holdStart = false
        val startEntered = java.util.concurrent.CountDownLatch(1)
        val startRelease = java.util.concurrent.CountDownLatch(1)
        val reportCompletions = CopyOnWriteArrayList<String>()
        /** Item IDs the server already counts as played (the Stop report did it). */
        val serverPlayed: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()
        /** The server is away: nothing about the title is answered. */
        @Volatile var away = false
        @Volatile var failStop = false; @Volatile var length = 1_800_000_000L; @Volatile var failProgress = false
        private fun episode(id: String, name: String, index: Int) =
            """{"Id":"$id","Name":"$name","Type":"Episode","SeriesId":"show","SeasonId":"season","ParentIndexNumber":1,"IndexNumber":$index,"RunTimeTicks":600000000,"UserData":{"Played":${id in serverPlayed}}}"""
        init {
            server.executor = executor
            server.createContext("/") { e ->
                val path = e.requestURI.path
                val request = e.requestBody.bufferedReader().use { it.readText() }
                requests.add(path to request)
                if (path == "/Videos/ActiveEncodings") activeEncodingQueries.add(e.requestURI.rawQuery.orEmpty())
                var status = 200
                val body = when {
                    itemUnauthorized && path in setOf("/Users/viewer/Items/movie", "/Items/movie") -> { status = 401; "" }
                    path == "/System/Info/Public" -> """{"Id":"server","ServerName":"Demo cinema","ProductName":"Jellyfin Server","Version":"12.4.0"}"""
                    path == "/Users/Public" -> "[]"
                    path == "/QuickConnect/Enabled" -> "true"
                    path == "/QuickConnect/Initiate" -> """{"Code":"123456","Secret":"test-quick-secret"}"""
                    path == "/QuickConnect/Connect" -> """{"Authenticated":true}"""
                    path == "/Users/AuthenticateWithQuickConnect" -> """{"ServerId":"server","User":{"Id":"viewer","Name":"Viewer"},"AccessToken":"test-token"}"""
                    path == "/Users/AuthenticateByName" -> if (request.contains("wrong")) { status = 401; "" } else """{"ServerId":"server","User":{"Id":"viewer","Name":"Viewer"},"AccessToken":"test-token"}"""
                    path == "/Users/Me" -> if (unauthorized) { status = 401; "" } else """{"Id":"viewer","Name":"Viewer"}"""
                    path == "/UserViews" -> """{"Items":[{"Id":"library","Name":"Movies","Type":"CollectionFolder","CollectionType":"movies","IsFolder":true}],"TotalRecordCount":1}"""
                    path == "/UserItems/Resume" || path == "/Shows/NextUp" -> """{"Items":[],"TotalRecordCount":0}"""
                    path == "/Items" && failLatest && e.requestURI.rawQuery.orEmpty().split("&").containsAll(
                        listOf("parentId=library", "sortBy=DateCreated", "sortOrder=Descending")
                    ) -> { latestFailures.incrementAndGet(); status = 500; "" }
                    path == "/Users/viewer/Items/movie" || path == "/Items/movie" -> { if (slowMovie) Thread.sleep(350); if ("movie" in serverPlayed) movie.replace("\"UserData\":{", "\"UserData\":{\"Played\":true,") else movie }
                    path == "/Items" && e.requestURI.rawQuery.orEmpty().split("&").any { it == "ids=e1" || it == "ids=e2" } -> {
                        val id = e.requestURI.rawQuery.orEmpty().split("&").first { it.startsWith("ids=") }.removePrefix("ids=")
                        """{"Items":[${episode(id, if (id == "e1") "Pilot" else "Second", if (id == "e1") 1 else 2)}],"TotalRecordCount":1}"""
                    }
                    path == "/Items/e1" -> episode("e1", "Pilot", 1)
                    path == "/Items/e2" -> episode("e2", "Second", 2)
                    path == "/Shows/show/Episodes" -> """{"Items":[${episode("e1", "Pilot", 1)},${episode("e2", "Second", 2)}],"TotalRecordCount":2}"""
                    path.startsWith("/UserPlayedItems/") -> { serverPlayed += path.substringAfterLast("/"); """{"Played":true,"PlayCount":1}""" }
                    path == "/Sessions/Playing/Stopped" && failStop -> { status = 500; "" }
                    path == "/Sessions/Playing/Progress" && failProgress -> { status = 500; "" }
                    (path.endsWith("/PlaybackInfo") || path == "/System/Ping") && away -> { status = 503; "" }
                    path.endsWith("/PlaybackInfo") && transcode -> playbackInfo(request, transcoding = true)
                    path.endsWith("/PlaybackInfo") -> playbackInfo(request)
                    path == "/Items" || path == "/Users/viewer/Items" -> """{"Items":[$movie],"TotalRecordCount":1}"""
                    path.contains("/FavoriteItems/") -> """{"IsFavorite":true}"""
                    path.contains("/PlayedItems/") -> """{"Played":true}"""
                    path.startsWith("/Sessions/") || path.startsWith("/Videos/ActiveEncodings") -> ""
                    else -> { status = 404; "" }
                }
                if (path == "/Sessions/Playing" && holdStart) { startEntered.countDown(); check(startRelease.await(10, java.util.concurrent.TimeUnit.SECONDS)) }
                // Before the answer: once it is out, the next report can come in on another thread and be noted first.
                if (path.startsWith("/Sessions/Playing")) reportCompletions.add(path)
                e.responseHeaders.set("Content-Type", "application/json")
                if (body.isEmpty()) e.sendResponseHeaders(status, -1) else { val bytes = body.toByteArray(); e.sendResponseHeaders(status, bytes.size.toLong()); e.responseBody.write(bytes) }
                e.close()
            }
            server.start()
        }
        private fun playbackInfo(request: String, transcoding: Boolean = false): String {
            val explicitSubtitle = Regex("\\\"SubtitleStreamIndex\\\"\\s*:\\s*(\\d+)").find(request)?.groupValues?.get(1)?.toIntOrNull()
            val delivery = when {
                deliverSubtitleOnExplicitRequest && explicitSubtitle == 2 -> ",\"DeliveryMethod\":\"External\",\"DeliveryUrl\":\"/Videos/movie/Subtitles/2/Stream.srt\""
                deliverDefaultSubtitleUrl && explicitSubtitle == null && defaultSubtitleIndex == 2 -> ",\"DeliveryMethod\":\"External\",\"DeliveryUrl\":\"/Videos/movie/Subtitles/2/Stream.srt\""
                embedBitmapOnExplicitRequest && explicitSubtitle == 2 && request.contains("\"Format\":\"pgssub\"") -> ",\"DeliveryMethod\":\"Embed\""
                else -> ""
            }
            val defaultSubtitle = defaultSubtitleIndex?.toString() ?: "null"
            val playbackMethod = if (transcoding) "\"TranscodingUrl\":\"/Videos/movie/master.m3u8?VideoCodec=h264&TranscodeReasons=VideoCodecNotSupported\",\"SupportsTranscoding\":true" else "\"SupportsDirectPlay\":true"
            return """{"PlaySessionId":"session","MediaSources":[{"Id":"source","Container":"mkv",$playbackMethod,"RunTimeTicks":$length,"DefaultAudioStreamIndex":1,"DefaultSubtitleStreamIndex":$defaultSubtitle,"MediaStreams":[{"Type":"Video","Index":0,"Codec":"h264"},{"Type":"Audio","Index":1,"Codec":"aac","Language":"eng"},{"Type":"Subtitle","Index":2,"Codec":"$subtitleCodec","Language":"eng"$delivery}]}]}"""
        }
        override fun close() { server.stop(0); executor.shutdownNow() }
        companion object { const val movie = """{"Id":"movie","Name":"The first picture","Type":"Movie","RunTimeTicks":1800000000,"UserData":{"PlaybackPositionTicks":900000000}}""" }
    }
    private suspend fun DesktopController.await(predicate: (DesktopState) -> Boolean): DesktopState = withTimeout(10000) { state.first(predicate) }
    private suspend fun DesktopController.login(f: Fixture) {
        start(); await { it.route == DesktopRoute.Servers && !it.busy }
        connect(f.url); await { it.route == DesktopRoute.SignIn && !it.busy }
        signIn("Viewer", "correct"); await { it.route == DesktopRoute.Home && !it.busy }
    }
    private fun directory() = Files.createTempDirectory("pictureshow-desktop-test-").toFile()

    @Test fun defaultTextSubtitleWithoutUrlRetriesPlaybackInfoBeforeOpening(): Unit = runBlocking {
        Fixture().use { f ->
            f.defaultSubtitleIndex = 2
            f.deliverSubtitleOnExplicitRequest = true
            val engine = Engine()
            DesktopController(directory(), playbackFactory = { engine }).use { c ->
                c.login(f)
                c.play(MediaItem("movie", "The first picture", "Movie"))
                c.await { it.playback?.ready == true }

                val requests = f.requests.filter { it.first.endsWith("/PlaybackInfo") }.map { it.second }
                assertEquals(2, requests.size, "A missing default text delivery URL should trigger one targeted renegotiation")
                assertFalse(requests.first().contains("\"SubtitleStreamIndex\":2"), "First request should use the unqualified default")
                assertTrue(requests.last().contains("\"SubtitleStreamIndex\":2"))
                assertTrue(requests.last().contains("\"MediaSourceId\":\"source\""), "Retry must preserve the selected media source")
                assertTrue(requests.last().contains("\"AudioStreamIndex\":1"), "Retry must preserve the chosen audio")
                assertTrue(requests.last().contains("\"StartTimeTicks\":900000000"), "Retry must preserve resume position")
                assertEquals(1, engine.openedAudio)
                assertEquals(2, engine.openedSubtitle)
                assertEquals(2, c.state.value.playback?.subtitleIndex)
                withTimeout(10000) { while (f.requests.none { it.first == "/Sessions/Playing" }) delay(20) }
                assertEquals(1, f.requests.count { it.first == "/Sessions/Playing" })
                c.stopPlayback(); c.await { it.route == DesktopRoute.Detail && !it.busy }
            }
        }
    }

    @Test fun defaultTextSubtitleStillMissingUrlFailsBeforePublishingPlaybackAndClosesPlayer(): Unit = runBlocking {
        Fixture().use { f ->
            f.defaultSubtitleIndex = 2
            val engine = Engine()
            DesktopController(directory(), playbackFactory = { engine }).use { c ->
                c.login(f)
                c.play(MediaItem("movie", "The first picture", "Movie"))
                c.await { it.route == DesktopRoute.Player && !it.busy && it.error?.contains("safe URL for the selected text subtitle") == true }

                assertEquals(2, f.requests.count { it.first.endsWith("/PlaybackInfo") }, "Renegotiation is bounded to one retry")
                assertTrue(engine.closed, "Prepared player must be closed when delivery cannot be resolved")
                assertFalse(engine.opened, "Do not open playback with a false selected-subtitle state")
                assertNull(c.state.value.playback)
                assertEquals(0, f.requests.count { it.first == "/Sessions/Playing" })
            }
        }
    }

    @Test fun missingDefaultSubtitleUrlStopsRejectedTranscodeBeforeOpeningAndOnlyOnce(): Unit = runBlocking {
        Fixture().use { f ->
            f.transcode = true
            f.defaultSubtitleIndex = 2
            val engine = Engine()
            DesktopController(directory(), playbackFactory = { engine }).use { c ->
                c.login(f)
                c.play(MediaItem("movie", "The first picture", "Movie"))
                c.await { it.route == DesktopRoute.Player && !it.busy && it.error?.contains("safe URL for the selected text subtitle") == true }

                assertEquals(2, f.requests.count { it.first.endsWith("/PlaybackInfo") })
                assertTrue(engine.closed)
                assertFalse(engine.opened)
                assertNull(c.state.value.playback)
                val stops = f.requests.filter { it.first == "/Videos/ActiveEncodings" }
                assertEquals(1, stops.size, "Rejected pre-open negotiation must release its transcoding session once")
                assertTrue(f.activeEncodingQueries.single().contains("playSessionId=session"))
                assertEquals(0, f.requests.count { it.first == "/Sessions/Playing" })
            }
        }
    }

    @Test fun defaultBitmapSubtitleRetriesWithOnlyItsSelectedEmbedProfile(): Unit = runBlocking {
        Fixture().use { f ->
            f.defaultSubtitleIndex = 2
            f.subtitleCodec = "hdmv_pgs_subtitle"
            f.embedBitmapOnExplicitRequest = true
            val engine = Engine()
            DesktopController(directory(), playbackFactory = { engine }).use { c ->
                c.login(f)
                c.play(MediaItem("movie", "The first picture", "Movie"))
                c.await { it.playback?.ready == true }

                val requests = f.requests.filter { it.first.endsWith("/PlaybackInfo") }.map { it.second }
                assertEquals(2, requests.size, "A selected bitmap track should negotiate one codec-specific embedded profile")
                assertTrue(requests.first().contains("\"Format\":\"srt\""))
                assertFalse(requests.first().contains("\"Method\":\"Embed\""), "Text baseline must not advertise bitmap Embed formats")
                assertTrue(requests.last().contains("\"Format\":\"pgssub\""))
                assertTrue(requests.last().contains("\"Method\":\"Embed\""))
                assertFalse(requests.last().contains("\"Format\":\"srt\""), "Bitmap retry must not re-advertise text delivery")
                assertEquals(2, engine.openedSubtitle)
                assertEquals(2, c.state.value.playback?.subtitleIndex)
                c.stopPlayback(); c.await { it.route == DesktopRoute.Detail && !it.busy }
            }
        }
    }

    @Test fun explicitSubtitleOffIsPreservedAndDoesNotRenegotiateTheServerDefault(): Unit = runBlocking {
        Fixture().use { f ->
            f.defaultSubtitleIndex = 2
            f.deliverDefaultSubtitleUrl = true
            val first = Engine().apply { failSubtitleSelection = true }
            val second = Engine()
            var creates = 0
            DesktopController(directory(), playbackFactory = { if (creates++ == 0) first else second }).use { c ->
                c.login(f)
                c.play(MediaItem("movie", "The first picture", "Movie"))
                c.await { it.playback?.ready == true }
                c.selectSubtitle(-1)
                c.await { it.playback?.ready == true && it.playback.subtitleIndex == -1 }

                val requests = f.requests.filter { it.first.endsWith("/PlaybackInfo") }.map { it.second }
                assertEquals(2, requests.size, "Off should cause only the existing selection reprepare")
                assertTrue(requests.last().contains("\"SubtitleStreamIndex\":-1"))
                assertEquals(-1, second.openedSubtitle, "The server default must not replace explicit Off")
                c.stopPlayback(); c.await { it.route == DesktopRoute.Detail && !it.busy }
            }
        }
    }

    @Test fun passwordLoginClearsAuthenticationBackStackAndLoadsRealCoreHome(): Unit = runBlocking {
        Fixture().use { f ->
            val dir = directory()
            DesktopController(dir).use { c ->
                c.login(f)
                assertEquals(listOf("latest:library", "libraries"), c.state.value.homeRows.map { it.key })
                c.back(); c.await { it.route == DesktopRoute.Home && !it.busy }
                assertNotNull(c.state.value.account)
                assertTrue(File(dir, "accounts.json").readText().contains("Viewer"))
            }
        }
    }
    @Test fun rejectedPasswordRemainsRetryable(): Unit = runBlocking {
        Fixture().use { f -> DesktopController(directory()).use { c ->
            c.start(); c.await { !it.busy }; c.connect(f.url); c.await { it.route == DesktopRoute.SignIn && !it.busy }
            c.signIn("Viewer", "wrong"); c.await { it.error != null && !it.busy }
            assertEquals(DesktopRoute.SignIn, c.state.value.route)
            assertEquals(ErrorKind.INVALID_CREDENTIALS, c.state.value.errorKind)
            assertEquals("That username and password didn't work. Check them and try again.", c.state.value.error)
            c.retry()
            assertNull(c.state.value.error, "Credential refusal should be corrected in the fields, not resubmitted by Retry")
            assertEquals(DesktopRoute.SignIn, c.state.value.route)
            c.signIn("Viewer", "correct"); c.await { it.route == DesktopRoute.Home && !it.busy }
        } }
    }
    @Test fun expiredSavedTokenIsNotReportedAsWrongTypedPassword(): Unit = runBlocking {
        Fixture().use { f -> DesktopController(directory()).use { c ->
            c.login(f)
            f.itemUnauthorized = true
            c.detail(MediaItem("movie", "The first picture", "Movie"))
            c.await { it.route == DesktopRoute.SignIn && !it.busy && it.error != null }
            assertNull(c.state.value.account)
            assertEquals(ErrorKind.EXPIRED, c.state.value.errorKind)
            assertEquals("Your session ended. Sign in again.", c.state.value.error)
            assertTrue(c.state.value.homeRows.isEmpty())
            assertNull(c.state.value.detail)
            c.back(); c.await { !it.busy }
            assertNull(c.state.value.account, "Back cannot restore the expired viewer from catalog history")
            assertTrue(c.state.value.homeRows.isEmpty())
            assertFalse(c.state.value.route in setOf(DesktopRoute.Home, DesktopRoute.Library, DesktopRoute.Detail, DesktopRoute.Player))
        } }
    }
    @Test fun selectingNewlyExpiredSavedViewerOpensSignInOnceAndPreservesOtherViewer(): Unit = runBlocking {
        Fixture().use { first -> Fixture().use { second ->
            val store = AccountStore(MemoryPersistence())
            val a = Account(Server("server", "First cinema", first.url, "12.4.0"), User("viewer", "Viewer"), "first-test-token")
            val b = Account(Server("server", "Second cinema", second.url, "12.4.0"), User("other", "Other viewer"), "second-test-token")
            store.remember(b); store.remember(a)
            second.unauthorized = true
            DesktopController(directory(), store = store).use { c ->
                c.start(); c.await { it.route == DesktopRoute.Home && !it.busy }
                c.accounts(); c.await { it.route == DesktopRoute.Accounts && !it.busy }
                c.selectAccount(b.key)
                c.await { it.route == DesktopRoute.SignIn && !it.busy }
                assertEquals(b.server, c.state.value.server)
                assertEquals(ErrorKind.EXPIRED, c.state.value.errorKind)
                assertEquals(a, store.snapshots.value.accounts.first { it.key == a.key })
                assertEquals(a.key, store.snapshots.value.currentKey)
                assertTrue(store.snapshots.value.accounts.first { it.key == b.key }.expired)
            }
        } }
    }
    @Test fun unreadableAccountStoreOffersRetryWithoutOverwritingData(): Unit = runBlocking {
        val memory = MemoryPersistence("do not discard").apply { failure = true }
        DesktopController(directory(), store = AccountStore(memory)).use { c ->
            c.start(); c.await { it.error != null && !it.busy }
            assertEquals(DesktopRoute.Loading, c.state.value.route)
            assertEquals("do not discard", memory.value)
            memory.value = null; memory.failure = false; c.retry(); c.await { it.route == DesktopRoute.Servers && !it.busy }
        }
    }
    @Test fun partialHomeFailureKeepsSuccessfulLibraries(): Unit = runBlocking {
        Fixture().use { f -> f.failLatest = true; DesktopController(directory()).use { c ->
            c.login(f)
            assertEquals(1, f.latestFailures.get(), "The ordinary latest browse request must receive the injected failure")
            assertFalse(f.requests.any { it.first == "/Items/Latest" }, "Do not restore the access-unsafe legacy latest route")
            assertEquals(listOf("libraries"), c.state.value.homeRows.map { it.key })
            assertNotNull(c.state.value.error)
        } }
    }
    @Test fun departedDetailCannotReplaceHomeAfterDelayedReply(): Unit = runBlocking {
        Fixture().use { f -> DesktopController(directory()).use { c ->
            c.login(f); f.slowMovie = true
            c.detail(MediaItem("movie", "Old title", "Movie")); c.home()
            c.await { it.route == DesktopRoute.Home && !it.busy }; delay(500)
            assertEquals(DesktopRoute.Home, c.state.value.route)
        } }
    }
    @Test fun playbackResumesAndReportsThenStopsBeforeReturningToFreshDetail(): Unit = runBlocking {
        Fixture().use { f ->
            val engine = Engine()
            DesktopController(directory(), playbackFactory = { engine }).use { c ->
                c.login(f)
                c.play(MediaItem("movie", "The first picture", "Movie", runTimeTicks = 1_800_000_000, userData = ItemUserData(playbackPositionTicks = 900_000_000)))
                c.await { it.playback?.ready == true }
                withTimeout(10000) { while (f.requests.none { it.first == "/Sessions/Playing" }) delay(20) }
                assertEquals(90.0, engine.position)
                engine.position = 112.0
                c.stopPlayback(); c.await { it.route == DesktopRoute.Detail && !it.busy }
                assertTrue(engine.closed)
                val stops = f.requests.filter { it.first == "/Sessions/Playing/Stopped" }
                assertEquals(1, stops.size)
                assertTrue(stops.single().second.contains("1120000000"))
                assertEquals("The first picture", c.state.value.detail?.name)
            }
        }
    }
    @Test fun delayedStartChoiceAndStopAreSerializedWithoutLateProgress(): Unit = runBlocking {
        Fixture().use { f ->
            f.holdStart = true
            val engine = Engine().apply { ready = false }
            DesktopController(directory(), playbackFactory = { engine }).use { c ->
                c.login(f); c.play(MediaItem("movie", "The first picture", "Movie"))
                c.await { it.route == DesktopRoute.Player && it.playback != null && !it.busy }
                c.selectSubtitle(2); engine.ready = true
                assertTrue(f.startEntered.await(10, java.util.concurrent.TimeUnit.SECONDS))
                c.selectSubtitle(-1); c.playerToggle(); c.stopPlayback()
                delay(150)
                assertEquals(listOf("/Sessions/Playing"), f.requests.filter { it.first.startsWith("/Sessions/Playing") }.map { it.first })
                f.startRelease.countDown()
                c.await { it.route == DesktopRoute.Detail && !it.busy }
                val reports = f.requests.filter { it.first.startsWith("/Sessions/Playing") }
                assertEquals(listOf("/Sessions/Playing", "/Sessions/Playing/Stopped"), reports.map { it.first })
                assertTrue(reports.first().second.contains("\"SubtitleStreamIndex\":2"))
                assertEquals(listOf("/Sessions/Playing", "/Sessions/Playing/Stopped"), f.reportCompletions.toList())
                delay(200)
                assertEquals(2, f.requests.count { it.first.startsWith("/Sessions/Playing") })
            }
        }
    }
    @Test fun progressWaitsForStartAndReadsLatestViewerSelection(): Unit = runBlocking {
        Fixture().use { f ->
            f.holdStart = true
            val engine = Engine()
            DesktopController(directory(), playbackFactory = { engine }).use { c ->
                c.login(f); c.play(MediaItem("movie", "The first picture", "Movie"))
                assertTrue(f.startEntered.await(10, java.util.concurrent.TimeUnit.SECONDS))
                c.selectSubtitle(2)
                delay(100)
                assertFalse(f.requests.any { it.first == "/Sessions/Playing/Progress" })
                f.startRelease.countDown()
                withTimeout(10000) { while (f.requests.none { it.first == "/Sessions/Playing/Progress" }) delay(20) }
                val progress = f.requests.first { it.first == "/Sessions/Playing/Progress" }
                assertTrue(progress.second.contains("\"SubtitleStreamIndex\":2"))
                c.stopPlayback(); c.await { it.route == DesktopRoute.Detail && !it.busy }
                val order = f.reportCompletions.toList()
                assertEquals("/Sessions/Playing", order.first()); assertEquals("/Sessions/Playing/Stopped", order.last())
            }
        }
    }
    @Test fun missingNativeLibraryIsARecoverablePlayerError(): Unit = runBlocking {
        Fixture().use { f -> DesktopController(directory(), playbackFactory = { throw UnsatisfiedLinkError("test native absent") }).use { c ->
            c.login(f); c.play(MediaItem("movie", "The first picture", "Movie"))
            c.await { it.route == DesktopRoute.Player && it.error != null && !it.busy }
            assertNull(c.state.value.playback)
            c.back(); c.await { it.route == DesktopRoute.Detail && !it.busy }
            assertEquals("The first picture", c.state.value.detail?.name)
        } }
    }
    @Test fun nativeCleanupFailuresCannotSkipStopOrEncoderReleaseAndNextPlay(): Unit = runBlocking {
        Fixture().use { f ->
            f.transcode = true
            val first = Engine(); val second = Engine(); var creates = 0
            DesktopController(directory(), playbackFactory = { if (creates++ == 0) first else second }).use { c ->
                c.login(f); c.play(MediaItem("movie", "The first picture", "Movie"))
                withTimeout(10000) { while (f.requests.none { it.first == "/Sessions/Playing" }) delay(20) }
                first.throwSnapshot = true; first.throwClose = true
                c.stopPlayback(); c.await { it.route == DesktopRoute.Detail && !it.busy }
                assertTrue(first.closed)
                assertEquals(1, f.requests.count { it.first == "/Sessions/Playing/Stopped" })
                assertEquals(1, f.requests.count { it.first == "/Videos/ActiveEncodings" })
                c.play(MediaItem("movie", "The first picture", "Movie")); c.await { it.playback?.ready == true }
                assertTrue(second.opened)
            }
        }
    }
    @Test fun partiallyOpenedTranscodeReleasesEncoderAndAllowsNextPlay(): Unit = runBlocking {
        Fixture().use { f ->
            f.transcode = true
            val first = Engine().apply { throwOpen = true }; val second = Engine(); var creates = 0
            DesktopController(directory(), playbackFactory = { if (creates++ == 0) first else second }).use { c ->
                c.login(f); c.play(MediaItem("movie", "The first picture", "Movie"))
                c.await { it.route == DesktopRoute.Player && it.error != null && !it.busy }
                assertTrue(first.closed)
                assertEquals(1, f.requests.count { it.first == "/Videos/ActiveEncodings" })
                assertEquals(0, f.requests.count { it.first == "/Sessions/Playing" })
                c.back(); c.await { it.route == DesktopRoute.Detail && !it.busy }
                c.play(MediaItem("movie", "The first picture", "Movie")); c.await { it.playback?.ready == true }
                assertTrue(second.opened)
            }
        }
    }
    @Test fun navigatingHomeEndsTheViewingBeforeLoadingCatalog(): Unit = runBlocking {
        Fixture().use { f ->
            val engine = Engine()
            DesktopController(directory(), playbackFactory = { engine }).use { c ->
                c.login(f); c.play(MediaItem("movie", "The first picture", "Movie"))
                withTimeout(10000) { while (f.requests.none { it.first == "/Sessions/Playing" }) delay(20) }
                c.home(); c.await { it.route == DesktopRoute.Home && !it.busy }
                assertTrue(engine.closed); assertNull(c.state.value.playback)
                assertEquals(1, f.requests.count { it.first == "/Sessions/Playing/Stopped" })
            }
        }
    }
    @Test fun routeDiagnosticsIncludeBackAndRestoredSearch(): Unit = runBlocking {
        Fixture().use { f ->
            val dir = directory()
            DesktopController(dir).use { c ->
                c.login(f)
                c.search(); c.await { it.route == DesktopRoute.Search && !it.busy }
                c.settings(); c.await { it.route == DesktopRoute.Settings && !it.busy }
                c.search(); c.await { it.route == DesktopRoute.Search && !it.busy }
                c.settings(); c.await { it.route == DesktopRoute.Settings && !it.busy }
                c.back(); c.await { it.route == DesktopRoute.Search && !it.busy }
                assertEquals(2, File(dir, "app.log").readLines().count { it.endsWith("route Settings→Search") })
            }
        }
    }

    @Test fun signingOutKeepsPublicServerButDeletesToken(): Unit = runBlocking {
        Fixture().use { f ->
            val dir = directory()
            DesktopController(dir).use { c ->
                c.login(f); c.signOut(); c.await { it.account == null && !it.busy }
                val persisted = File(dir, "accounts.json").readText()
                assertFalse(persisted.contains("test-token")); assertTrue(persisted.contains("Demo cinema"))
                assertEquals(DesktopRoute.Accounts, c.state.value.route)
                assertEquals(1, c.state.value.accounts.size)
                assertTrue(c.state.value.accounts.single().expired)
                assertEquals("", c.state.value.accounts.single().accessToken)
            }
        }
    }

    @Test fun signOutTargetsKeptCardAndSelectingItSuppliesSavedUsernameOnly(): Unit = runBlocking {
        Fixture().use { f ->
            DesktopController(directory()).use { c ->
                c.login(f)
                val saved = requireNotNull(c.state.value.account)
                c.accounts(); c.await { it.route == DesktopRoute.Accounts && !it.busy }
                c.signOut(); c.await { it.account == null && !it.busy }
                assertEquals("account:${saved.key}", c.state.value.returnFocus)
                c.selectAccount(saved.key); c.await { it.route == DesktopRoute.SignIn && !it.busy }
                assertEquals(saved.user.name, c.state.value.signInUsername)
                assertEquals(saved.server, c.state.value.server)
                assertNull(c.state.value.returnFocus)
                c.addAccountOn(saved.server); c.await { it.route == DesktopRoute.SignIn && !it.busy }
                assertNull(c.state.value.signInUsername, "Another user must start with a blank username")
            }
        }
    }

    @Test fun quickConnectBackAndReopenRetainsAttemptAndAcceptsOnce(): Unit = runBlocking {
        Fixture().use { f -> DesktopController(directory()).use { c ->
            c.start(); c.await { !it.busy }; c.connect(f.url); c.await { it.route == DesktopRoute.SignIn && !it.busy }
            val server = c.state.value.server!!
            val page = launch(Dispatchers.Default) { c.quickCodes(server).collect {} }
            c.await { it.quickCode == "123456" }; page.cancelAndJoin()
            launch(Dispatchers.Default) { c.quickCodes(server).collect {} }; c.await { it.route == DesktopRoute.Home && !it.busy }
            assertEquals(1, f.requests.count { it.first == "/QuickConnect/Initiate" })
            assertEquals(1, f.requests.count { it.first == "/Users/AuthenticateWithQuickConnect" })
            c.back(); c.await { it.route == DesktopRoute.Home && !it.busy }
        } }
    }
    @Test fun mediaRedirectOutsideOriginNeverReceivesCredentials() {
        val unauthorizedRequests = java.util.concurrent.atomic.AtomicInteger()
        val destination = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        destination.createContext("/") { e -> unauthorizedRequests.incrementAndGet(); e.sendResponseHeaders(200, -1); e.close() }
        destination.start()
        val origin = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        origin.createContext("/") { e -> e.responseHeaders.set("Location", "http://127.0.0.1:${destination.address.port}/steal"); e.sendResponseHeaders(302, -1); e.close() }
        origin.start()
        try {
            val base = "http://127.0.0.1:${origin.address.port}"
            val a = Account(Server("s", "Demo", base, "12.4.0"), User("u", "Viewer"), "secret")
            val decision = PlayDecision("movie", MediaSourceInfo(id = "source"), PlayMethod.DirectPlay, "$base/media", mapOf("Authorization" to "private"), "session")
            DesktopMediaProxy(a, decision).use { proxy ->
                val request = java.net.http.HttpRequest.newBuilder(java.net.URI(proxy.url())).build()
                java.net.http.HttpClient.newHttpClient().use { client ->
                    val response = client.send(request, java.net.http.HttpResponse.BodyHandlers.ofString())
                    assertEquals(502, response.statusCode())
                    assertEquals(0, unauthorizedRequests.get())
                }
            }
        } finally { origin.stop(0); destination.stop(0) }
    }
    @Test fun deviceProfileKeepsAvDecoderEnvelopeSeparateFromSubtitleDeliveryCapabilities() {
        val profile = desktopMpvProfile(DesktopSettings(), setOf("h264", "hevc", "aac"))
        assertEquals(setOf("h264", "hevc", "aac"), profile.directPlayProfiles.single().videoCodec!!.split(',').toSet())
        assertFalse(profile.directPlayProfiles.single().videoCodec!!.contains("av1"))
        assertEquals(setOf("h264", "hevc", "aac"), profile.directPlayProfiles.single().audioCodec!!.split(',').toSet())
        val rich = desktopMpvProfile(DesktopSettings(), setOf("h264", "aac", "ffv1", "prores"))
        assertTrue("ffv1" in rich.directPlayProfiles.single().videoCodec!!.split(','))
        assertTrue("prores" in rich.directPlayProfiles.single().videoCodec!!.split(','))
        assertEquals(
            setOf("srt", "subrip", "ass", "ssa", "vtt", "webvtt"),
            profile.subtitleProfiles.filter { it.method == SubtitleDeliveryMethod.External }.mapNotNull { it.format }.toSet()
        )
        assertTrue(profile.subtitleProfiles.none { it.method == SubtitleDeliveryMethod.Embed }, "Baseline text negotiation must not let Jellyfin convert text into bitmap Embed output")
        val pgs = profile.forDesktopSubtitle("hdmv_pgs_subtitle")
        assertEquals(listOf(SubtitleProfile("pgssub", SubtitleDeliveryMethod.Embed)), pgs.subtitleProfiles)
        assertEquals("pgssub", desktopBitmapSubtitleFormat("pgssub"))
        assertEquals("dvdsub", desktopBitmapSubtitleFormat("dvd_subtitle"))
        assertEquals("dvbsub", desktopBitmapSubtitleFormat("dvb_subtitle"))
        assertEquals(listOf(SubtitleProfile("dvdsub", SubtitleDeliveryMethod.Embed)), profile.forDesktopSubtitle("dvd_subtitle").subtitleProfiles)
        assertEquals(listOf(SubtitleProfile("dvbsub", SubtitleDeliveryMethod.Embed)), profile.forDesktopSubtitle("dvb_subtitle").subtitleProfiles)
        assertEquals(profile.subtitleProfiles, profile.forDesktopSubtitle("subrip").subtitleProfiles)
        assertEquals("aac", profile.transcodingProfiles.single().audioCodec)
    }

    @Test fun externalDeliveryMethodMarksSubtitleAsUrlDeliveredWithoutExternalFileFlag() {
        val stream = MediaStream(type = MediaStreamType.Subtitle, deliveryMethod = SubtitleDeliveryMethod.External,
            deliveryUrl = "/Videos/movie/Subtitles/1/Stream.srt")
        assertTrue(stream.isDeliveredExternally())
        assertTrue(MediaStream(type = MediaStreamType.Subtitle, isExternal = true).isDeliveredExternally())
        assertFalse(MediaStream(type = MediaStreamType.Subtitle, deliveryMethod = SubtitleDeliveryMethod.Embed).isDeliveredExternally())
    }

    @Test fun knownTextCodecRequiresExternalDeliveryBeforePlaybackInfoProvidesAUrl() {
        val stream = MediaStream(type = MediaStreamType.Subtitle, index = 3, codec = "SubRip")
        assertFalse(stream.isDeliveredExternally(), "The raw Jellyfin delivery metadata is still absent")
        assertTrue(stream.requiresExternalSubtitleDelivery(), "Desktop text delivery policy is based on the same profile codec allowlist")
        assertNull(nativeSubtitleOrdinal(listOf(stream), 3), "Do not silently select the Matroska copy while requesting URL negotiation")
        assertFalse(MediaStream(type = MediaStreamType.Subtitle, index = 9, codec = "hdmv_pgs_subtitle").requiresExternalSubtitleDelivery())
    }

    @Test fun externalDeliverySkipsSelectionButStillCountsItsPhysicalEmbeddedTrackOrdinal() {
        val streams = listOf(
            MediaStream(type = MediaStreamType.Subtitle, index = 3, codec = "subrip",
                deliveryMethod = SubtitleDeliveryMethod.External, deliveryUrl = "/Videos/movie/Subtitles/3/Stream.srt"),
            MediaStream(type = MediaStreamType.Subtitle, index = 6, codec = "hdmv_pgs_subtitle",
                deliveryMethod = SubtitleDeliveryMethod.Embed)
        )
        assertNull(nativeSubtitleOrdinal(streams, 3), "URL-delivered SRT must wait for sub-add")
        assertEquals(2, nativeSubtitleOrdinal(streams, 6), "SRT remains in Matroska track ordering for the later embedded PGS track")
    }
    @Test fun settingsPersistAndInvalidBitrateCannotCommit() {
        val dir = directory(); val store = DesktopSettingsStore(File(dir, "settings.properties"))
        val settings = DesktopSettings(40, false, false, 42, true, look = DesktopLook(DesktopThemeChoice.Light, false, false, false, true, true),
            libraryOpens = DesktopLibraryOpens.LastUsed, deviceName = "Living room")
        store.write(settings); assertEquals(settings, store.read())
        assertFailsWith<IllegalArgumentException> { store.write(settings.copy(bitrateMbps = 17)) }
        assertEquals(settings, store.read())
    }
    @Test fun failedNativeCleanupStillClosesTheRealLoopbackMediaCapability() {
        val a = Account(Server("s", "Demo", "http://127.0.0.1:8096", "12.4.0"), User("u", "Viewer"), "secret")
        val decision = PlayDecision("movie", MediaSourceInfo(id = "source"), PlayMethod.DirectPlay,
            "http://127.0.0.1:8096/Videos/movie/stream", mapOf("Authorization" to "private"), "session")
        val proxy = DesktopMediaProxy(a, decision)
        val url = proxy.url()
        var restoredWindow = false
        val failures = runDesktopCleanupActions(
            { error("native GPU drain failed") },
            { restoredWindow = true },
            { proxy.close() }
        )
        assertEquals(1, failures.size); assertTrue(restoredWindow)
        java.net.http.HttpClient.newBuilder().connectTimeout(java.time.Duration.ofSeconds(1)).build().use { client ->
            assertFailsWith<java.io.IOException> {
                client.send(java.net.http.HttpRequest.newBuilder(java.net.URI(url)).timeout(java.time.Duration.ofSeconds(1)).build(), java.net.http.HttpResponse.BodyHandlers.discarding())
            }
        }
    }
    @Test fun mediaProxyRejectsExternalReferencesBeforeForwardingAuthorization() {
        val a = Account(Server("s", "Demo", "http://127.0.0.1:8096", "12.4.0"), User("u", "Viewer"), "secret")
        val decision = PlayDecision("movie", MediaSourceInfo(id="source"), PlayMethod.DirectPlay, "http://127.0.0.1:8096/Videos/movie/stream", mapOf("Authorization" to "private"), "session")
        DesktopMediaProxy(a, decision).use { proxy ->
            assertFailsWith<IllegalArgumentException> { proxy.url("https://elsewhere.invalid/segment") }
            assertFailsWith<IllegalArgumentException> { proxy.rewriteManifest("#EXTM3U\n#EXT-X-KEY:METHOD=AES-128,URI=\"https://elsewhere.invalid/key\"", decision.url) }
            val rewritten = proxy.rewriteManifest("#EXTM3U\nsegment.ts\n#EXT-X-MAP:URI=\"init.mp4\"", decision.url)
            assertTrue(rewritten.contains("http://127.0.0.1:")); assertFalse(rewritten.contains("private")); assertFalse(rewritten.contains("secret"))
        }
    }

    @Test fun autoplayStopBackNeverRestoresThePrePlayTitleAndHomeRefreshes(): Unit = runBlocking {
        Fixture().use { f ->
            val engines = CopyOnWriteArrayList<Engine>()
            DesktopController(directory(), playbackFactory = { Engine().also { engines += it } }, endCountdownSeconds = 0).use { c ->
                c.login(f)
                c.detail(e1); c.await { it.route == DesktopRoute.Detail && !it.busy }
                c.play(c.state.value.detail!!)
                c.endWhenReady { engines.first() }
                c.await { it.playback?.item?.id == "e2" && it.playback?.ready == true }
                engines.last().position = 73.0
                c.stopPlayback(); c.await { it.route == DesktopRoute.Detail && !it.busy }
                assertEquals("e2", c.state.value.detail?.id)
                val before = f.count("/UserItems/Resume")
                c.back(); c.await { it.route != DesktopRoute.Detail && !it.busy }
                assertEquals(DesktopRoute.Home, c.state.value.route, "Back consumes the replaced E1 title instead of restoring it")
                assertTrue(f.count("/UserItems/Resume") > before, "Back refreshes Home progress rows")
                c.detail(e1); c.await { it.route == DesktopRoute.Detail && !it.busy }
                assertTrue(c.state.value.detail!!.isWatched)
            }
        }
    }

    @Test fun backToLibraryRefreshesLoadedBadges(): Unit = runBlocking {
        Fixture().use { f ->
            DesktopController(directory()).use { c ->
                c.login(f)
                c.browse(MediaItem("library", "Movies", "CollectionFolder")); c.await { it.route == DesktopRoute.Library && !it.busy }
                c.detail(c.state.value.items.first()); c.await { it.route == DesktopRoute.Detail && !it.busy }
                val before = f.count("/Items")
                c.back(); c.await { it.route == DesktopRoute.Library && !it.busy }
                assertTrue(f.count("/Items") > before, "Back must fetch current card data")
            }
        }
    }

    private val e1 = MediaItem("e1", "Pilot", "Episode", seriesId = "show")
    private suspend fun DesktopController.endWhenReady(engine: () -> Engine) {
        await { s -> s.playback?.let { it.ready && (it.nextEpisode != null || it.item.type == "Movie") } == true }
        engine().ended = true
    }
    /** For conditions outside controller state (server requests): state.first would never re-check them. */
    private suspend fun poll(condition: (Unit) -> Boolean) = withTimeout(10000) { while (!condition(Unit)) delay(20) }
    private fun Fixture.count(path: String) = requests.count { it.first == path }
    private fun Fixture.stops() = requests.filter { it.first == "/Sessions/Playing/Stopped" }.map { it.second }

    // D-4: a GPU drain failure after a genuine end used to send Failed=true, and Jellyfin then skips the whole
    // play-state update, leaving the finished episode unwatched. Cleanup is never a playback failure.
    @Test fun genuineEndWithFailingCloseMarksTheEpisodeWatchedOnceBeforeOpeningTheNext(): Unit = runBlocking {
        Fixture().use { f ->
            val engines = CopyOnWriteArrayList<Engine>()
            val dir = directory()
            DesktopController(dir, playbackFactory = { Engine().also { if (engines.isEmpty()) it.throwClose = true; engines += it } }, endCountdownSeconds = 0).use { c ->
                c.login(f)
                c.play(e1)
                c.endWhenReady { engines.first() }
                c.await { it.playback?.item?.id == "e2" && it.playback?.ready == true }

                assertTrue(engines.first().closed)
                assertEquals(1, f.count("/UserPlayedItems/e1"), "exactly one watched mutation for the finished episode")
                assertEquals(0, f.count("/UserPlayedItems/e2"))
                val stop = f.stops().single()
                assertTrue(stop.contains("\"ItemId\":\"e1\""))
                assertFalse(stop.contains("\"Failed\":true"), "a cleanup failure must not be reported as a failed playback: $stop")
                assertTrue(stop.contains("\"PositionTicks\":1800000000"), "the stop reports the physical end: $stop")
                val order = f.requests.map { it.first }
                assertTrue(order.indexOf("/UserPlayedItems/e1") < order.indexOfLast { it == "/Items/e2/PlaybackInfo" }, "completion precedes the next episode")
                assertNull(c.state.value.error, "the finished episode needs nothing from the viewer")
                val log = File(dir, "app.log").readText()
                assertTrue(log.contains("playback stop item=e1") && log.contains("failed=false ended=true report=ok"), log)
                assertTrue(log.contains("playback mark item=e1 result=marked"), log)
                assertTrue(log.contains("playback cleanup item=e1 failed=close"), log)
            }
        }
    }

    @Test fun stopReportThatAlreadyMarkedPlayedIsNotCountedTwice(): Unit = runBlocking {
        Fixture().use { f ->
            f.serverPlayed += "e1"
            val engines = CopyOnWriteArrayList<Engine>()
            DesktopController(directory(), playbackFactory = { Engine().also { engines += it } }, endCountdownSeconds = 0).use { c ->
                c.login(f)
                c.play(e1)
                c.endWhenReady { engines.first() }
                c.await { it.playback?.item?.id == "e2" && it.playback?.ready == true }
                assertEquals(0, f.count("/UserPlayedItems/e1"))
                assertEquals(1, f.stops().size)
            }
        }
    }

    private suspend fun DesktopController.playing(f: Fixture) {
        login(f); play(MediaItem("movie", "The first picture", "Movie", runTimeTicks = 1_800_000_000))
        await { it.playback?.ready == true }; poll { f.count("/Sessions/Playing") == 1 }
    }
    private fun waits(tries: Int, played: Boolean, live: Boolean): Long? = if (played && !live) 60 else null

    @Test fun aLostConnectionKeepsThePlaceAndTheTracksAndGoesOnByItself(): Unit = runBlocking {
        Fixture().use { f ->
            val engine = Engine()
            DesktopController(directory(), playbackFactory = { engine }, reconnectWaitMs = ::waits).use { c ->
                c.playing(f)
                engine.position = 112.0; engine.paused = true; c.await { it.playback?.paused == true && it.playback!!.positionSeconds == 112.0 }
                c.playerToggle(); c.await { it.playback?.paused == false }; engine.paused = true; engine.position = 112.0
                f.away = true; engine.lost = true
                val away = c.await { it.playback?.waiting?.startsWith("Lost the connection") == true }
                assertNull(away.error); assertEquals(112.0, away.playback!!.positionSeconds, .8)
                // What the viewer does meanwhile counts when it comes back.
                c.seek(60.0); c.selectSubtitle(2); c.playerToggle()
                val asked = f.count("/Items/movie/PlaybackInfo"); poll { f.count("/Items/movie/PlaybackInfo") >= asked + 3 }
                assertTrue(engine.reopened.isEmpty()); assertNull(c.state.value.error)
                f.away = false
                c.await { it.playback?.ready == true && it.playback?.waiting == null }
                assertEquals(listOf<Any>(60.0, 1, 2, true), engine.reopened.single())
                val again = f.requests.last { it.first.endsWith("/PlaybackInfo") }.second
                assertTrue(again.contains("\"EnableDirectPlay\":true"), "a lost connection is no reason to convert: $again")
                assertEquals(1, f.count("/Sessions/Playing"), "one viewing"); assertEquals(0, f.stops().size)
                c.stopPlayback(); c.await { it.route == DesktopRoute.Detail && !it.busy }
                assertTrue(f.stops().single().contains("\"PositionTicks\":600000000"), f.stops().single())
                assertFalse(f.stops().single().contains("\"Failed\":true"))
                assertEquals(0, f.count("/UserPlayedItems/movie"))
            }
        }
    }

    @Test fun whenTheWaitIsOverItSaysSoAndKeepsThePlaceUnwatched(): Unit = runBlocking {
        Fixture().use { f ->
            val engine = Engine()
            DesktopController(directory(), playbackFactory = { engine }, reconnectWaitMs = { tries, _, _ -> if (tries < 3) 20 else null }).use { c ->
                c.playing(f)
                engine.paused = true; engine.position = 175.0; c.await { it.playback!!.positionSeconds == 175.0 }
                f.away = true; engine.lost = true
                assertEquals("Can't reach Demo cinema. Playback continues when it's back.", c.await { it.error != null }.error)
                assertTrue(engine.reopened.isEmpty())
                f.away = false
                c.stopPlayback(); c.await { it.route == DesktopRoute.Detail && !it.busy }
                assertTrue(f.stops().single().contains("\"PositionTicks\":1750000000"), f.stops().single())
                assertFalse(f.stops().single().contains("\"Failed\":true"), "the server keeps no place from a stop that failed")
                assertEquals(0, f.count("/UserPlayedItems/movie"), "five seconds from the end is still not the end")
            }
        }
    }

    /** The player had given up; nobody has to press Try again. */
    @Test fun aServerThatComesBackLaterGoesOnByItself(): Unit = runBlocking {
        Fixture().use { f ->
            val engines = CopyOnWriteArrayList<Engine>()
            DesktopController(directory(), playbackFactory = { Engine().also { engines += it } }, reconnectWaitMs = { _, _, _ -> null }).use { c ->
                c.playing(f)
                engines.last().paused = true; engines.last().position = 112.0; c.await { it.playback!!.positionSeconds == 112.0 }
                f.away = true; engines.last().lost = true
                c.await { it.error?.startsWith("Can't reach") == true }
                f.away = false
                c.await { it.error == null && it.playback?.ready == true && !it.busy }
                assertEquals(112.0, engines.last().position, .8)
            }
        }
    }

    @Test fun goingBackWhileItWaitsKeepsThePlace(): Unit = runBlocking {
        Fixture().use { f ->
            val engine = Engine()
            DesktopController(directory(), playbackFactory = { engine }, reconnectWaitMs = ::waits).use { c ->
                c.playing(f)
                engine.paused = true; engine.position = 112.0; c.await { it.playback!!.positionSeconds == 112.0 }
                f.away = true; engine.lost = true
                c.await { it.playback?.waiting != null }
                // What a player says once its stream is gone.
                engine.position = 0.0
                c.stopPlayback(); c.await { it.route == DesktopRoute.Detail && !it.busy }
                assertTrue(f.stops().single().contains("\"PositionTicks\":1120000000"), f.stops().single())
                assertTrue(engine.reopened.isEmpty())
            }
        }
    }

    @Test fun aFileThatKeepsBreakingWhileTheServerAnswersIsTheFilesFault(): Unit = runBlocking {
        Fixture().use { f ->
            val engine = Engine()
            DesktopController(directory(), playbackFactory = { engine }, reconnectWaitMs = ::waits).use { c ->
                c.playing(f)
                engine.paused = true; engine.position = 40.0; c.await { it.playback!!.positionSeconds == 40.0 }
                repeat(3) { n -> engine.lost = true; poll { engine.reopened.size == n + 1 }; c.await { it.playback?.waiting == null && it.playback?.ready == true } }
                engine.lost = true
                assertEquals("The video stopped loading. Try again, or go back.", c.await { it.error != null }.error)
                assertEquals(3, engine.reopened.size)
            }
        }
    }

    /** PLAY-02: what the server is asked for, one after the other, until it says that it's over. */
    private fun startsThatFail(start: EngineSnapshot): List<Boolean> = runBlocking {
        Fixture().use { f ->
            val engines = CopyOnWriteArrayList<Engine>()
            DesktopController(directory(), playbackFactory = { Engine().also { it.start = start; engines += it } }).use { c ->
                c.login(f); c.play(MediaItem("movie", "The first picture", "Movie", runTimeTicks = 1_800_000_000))
                assertEquals("The video did not start. Try again, or go back.", c.await { it.error != null && !it.busy }.error)
                assertEquals(1, engines.map { it.position to it.openedSubtitle }.distinct().size, "the same place and subtitles each time")
                assertEquals(0, f.count("/Sessions/Playing"))
                f.requests.filter { it.first.endsWith("/movie/PlaybackInfo") }.map { it.second.contains("\"EnableDirectPlay\":false") }
            }
        }
    }

    @Test fun aServerThatSendsNothingIsAskedOnceMoreAndNeverToConvert() =
        assertEquals(listOf(false, false), startsThatFail(EngineSnapshot(gaveUp = true, heard = false, cameBytes = 0)))

    @Test fun aLineThatBreaksTwiceMayBreakOnlyTheOriginal() =
        assertEquals(listOf(false, false, true), startsThatFail(EngineSnapshot(gaveUp = true, heard = false, cameBytes = 0, lineBroke = true)))

    @Test fun aRefusedOriginalIsConvertedOnce() =
        assertEquals(listOf(false, true), startsThatFail(EngineSnapshot(gaveUp = true, heard = false, cameBytes = 0, refused = true)))

    /** SET-34: what the viewer turned off isn't offered to the server, the first time or after a lost connection. */
    @Test fun troubleshootingChoicesReachTheServer(): Unit = runBlocking {
        Fixture().use { f ->
            val engine = Engine()
            DesktopController(directory(), playbackFactory = { engine }, reconnectWaitMs = ::waits).use { c ->
                c.login(f)
                c.keepSettings { it.copy(playback = it.playback.copy(tuning = it.playback.tuning.copy(playOriginals = false))) }
                c.play(MediaItem("movie", "The first picture", "Movie", runTimeTicks = 1_800_000_000)); c.await { it.playback?.ready == true }; poll { f.count("/Sessions/Playing") == 1 }
                fun last() = f.requests.last { it.first.endsWith("/PlaybackInfo") }.second
                assertTrue(last().contains("\"EnableDirectPlay\":false") && last().contains("\"EnableDirectStream\":true"), last())
                engine.lost = true; poll { engine.reopened.size == 1 }
                assertTrue(last().contains("\"EnableDirectPlay\":false") && last().contains("\"EnableDirectStream\":true"), last())
            }
        }
    }
    @Test fun convertingFourKAndAv1IsAskedForInTheProfile() {
        fun profile(change: (PlaybackTuning) -> PlaybackTuning) = desktopMpvProfile(DesktopSettings().let { it.copy(playback = it.playback.copy(tuning = change(it.playback.tuning))) }, setOf("h264", "hevc", "av1", "aac"))
        val plain = profile { it }
        assertTrue(plain.directPlayProfiles.any { "av1" in it.videoCodec.orEmpty() })
        assertTrue(plain.codecProfiles.single().conditions.none { it.property == ProfileConditionValue.Width }); assertEquals("h264", plain.transcodingProfiles.first().videoCodec)
        val both = profile { it.copy(convert = ConvertVideo.FourKAndAv1, convertedFormat = ConvertedFormat.Hevc) }
        assertTrue(both.directPlayProfiles.none { "av1" in it.videoCodec.orEmpty() })
        assertEquals(listOf("1920", "1080"), both.codecProfiles.single().conditions.drop(1).map { it.value }); assertEquals("hevc,h264", both.transcodingProfiles.first().videoCodec)
    }
    @Test fun theUsualSpeedStaysAwayFromLiveTvGroupsAndEncodedSound() {
        val usual = desktopDefaultPlayback().let { it.copy(tuning = it.tuning.copy(defaultSpeed = 1.5f)) }
        assertEquals(1.5f, desktopOpeningSpeed(usual, "aac", PlayMethod.DirectPlay, live = false, grouped = false))
        assertEquals(1f, desktopOpeningSpeed(usual, "aac", PlayMethod.DirectPlay, live = true, grouped = false))
        assertEquals(1f, desktopOpeningSpeed(usual, "aac", PlayMethod.DirectPlay, live = false, grouped = true))
    }

    @Test fun countdownAdvancesCancelHoldsAndPlayNowAdvancesOnce(): Unit = runBlocking {
        Fixture().use { f ->
            val engines = CopyOnWriteArrayList<Engine>()
            DesktopController(directory(), playbackFactory = { Engine().also { engines += it } }, endCountdownSeconds = 2).use { c ->
                c.login(f)
                c.play(e1)
                c.endWhenReady { engines.first() }
                val card = c.await { it.playback?.end != null }.playback!!.end!!
                assertEquals("e2", card.next?.id); assertEquals(2, card.secondsLeft)
                c.await { it.playback?.end?.secondsLeft == 1 }
                c.cancelEndCountdown()
                assertNull(c.state.value.playback?.end?.secondsLeft)
                delay(2500)
                assertEquals("e1", c.state.value.playback?.item?.id, "Cancel keeps the card instead of advancing")
                assertEquals(DesktopRoute.Player, c.state.value.route)
                assertEquals(1, f.count("/UserPlayedItems/e1"), "the end already completed watched state")
                c.nextEpisode()
                c.await { it.playback?.item?.id == "e2" && it.playback?.ready == true }
                assertEquals(1, f.count("/UserPlayedItems/e1"))
                assertEquals(1, f.stops().size, "one Stop for E1; E2 is still playing")
            }
        }
    }

    @Test fun finishedFilmOffersBackToTitleThatFocusesPlay(): Unit = runBlocking {
        Fixture().use { f ->
            val engine = Engine()
            DesktopController(directory(), playbackFactory = { engine }).use { c ->
                c.login(f)
                c.play(MediaItem("movie", "The first picture", "Movie"))
                c.endWhenReady { engine }
                val card = c.await { it.playback?.end != null }.playback!!.end!!
                assertNull(card.next); assertNull(card.secondsLeft)
                poll { f.count("/UserPlayedItems/movie") == 1 }
                c.stopPlayback()
                val back = c.await { it.route == DesktopRoute.Detail && !it.busy }
                assertEquals("play", back.returnFocus)
                c.returnFocusDone(); assertNull(c.state.value.returnFocus)
                assertEquals(1, f.count("/UserPlayedItems/movie"))
            }
        }
    }

    /** PLAY-17: Back to title after the end says Finished and offers Play again from the start; Stop mid-viewing says nothing. */
    @Test fun finishedFilmReturnsWithTheFinishedLineAndPlayAgain(): Unit = runBlocking {
        Fixture().use { f ->
            val engines = CopyOnWriteArrayList<Engine>()
            DesktopController(directory(), playbackFactory = { Engine().also { engines += it } }).use { c ->
                c.login(f)
                val film = MediaItem("movie", "The first picture", "Movie")
                c.play(film)
                c.await { it.playback?.ready == true }
                c.stopPlayback()
                val stopped = c.await { it.route == DesktopRoute.Detail && !it.busy }
                assertNull(stopped.finished, "Stop before the end is not finishing")
                c.play(film)
                c.endWhenReady { engines.last() }
                c.await { it.playback?.end != null }
                c.stopPlayback()
                val back = c.await { it.route == DesktopRoute.Detail && !it.busy }
                assertEquals(DesktopFinished("movie", "Finished. You watched The first picture to the end."), back.finished)
                assertEquals("play", back.returnFocus)
                assertEquals("Play again" to true, desktopDetailPlay(back.detail!!, back.finished))
                // The line belongs to that return: another page clears it.
                c.back(); c.await { it.route != DesktopRoute.Detail && !it.busy }
                assertNull(c.state.value.finished)
                assertFalse(desktopDetailPlay(back.detail!!, c.state.value.finished).second, "Play again ends with that return")
            }
        }
    }

    @Test fun anUpNextCardOrLiveTvNeverCarriesTheFinishedLine() {
        val decision = app.pictureshow.core.playback.PlayDecision(
            "e1", app.pictureshow.core.playback.MediaSourceInfo(id = "e1"), app.pictureshow.core.playback.PlayMethod.DirectPlay, "", emptyMap(), null
        )
        val p = DesktopPlaybackState(item = e1, decision = decision, end = DesktopEndCard(MediaItem("e2", "Next", "Episode")))
        assertNull(desktopFinished(p))
        assertEquals("Finished. You watched Pilot to the end.", desktopFinished(p.copy(end = DesktopEndCard(null)))?.line)
        assertNull(desktopFinished(p.copy(end = null)))
    }

    @Test fun anEpisodeWhoseStopWasLostIsStillMarkedWatched(): Unit = runBlocking {
        Fixture().use { f ->
            f.failStop = true
            val engines = CopyOnWriteArrayList<Engine>()
            DesktopController(directory(), playbackFactory = { Engine().also { engines += it } }, endCountdownSeconds = 0).use { c ->
                c.login(f)
                c.play(e1)
                c.endWhenReady { engines.first() }
                val s = c.await { it.playback?.item?.id == "e2" && it.playback?.ready == true }
                assertNull(s.error, "the next episode isn't covered by it")
                assertNull(s.playback?.note, "and nothing was lost: the mark got through")
                assertEquals(2, f.count("/Sessions/Playing/Stopped"), "tried twice")
                assertEquals(1, f.count("/UserPlayedItems/e1"), "a failed Stop still completes watched state")
            }
        }
    }

    /** The server still has the older place then: starting from it, the next stop would have written over what was watched. */
    @Test fun aPlaceTheServerDidNotTakeIsWhereTheTitleStartsNext(): Unit = runBlocking {
        Fixture().use { f ->
            f.failStop = true; f.length = 6_000_000_000
            val engines = CopyOnWriteArrayList<Engine>()
            DesktopController(directory(), playbackFactory = { Engine().also { engines += it } }).use { c ->
                c.login(f)
                c.play(e1)
                c.await { it.playback?.ready == true && !it.busy }
                engines.first().position = 47.0
                c.await { it.playback?.positionSeconds == 47.0 }
                c.stopPlayback()
                assertEquals(OFFLINE_PROGRESS_KEPT, c.await { it.route == DesktopRoute.Detail && !it.busy }.finished?.line)
                c.play(e1)
                c.await { it.playback?.ready == true && !it.busy }
                assertEquals(47.0, engines.last().position)
            }
        }
    }

    /** A moment without the network used to cover the playing film with an error whose only button was Back. */
    @Test fun aReportThatGetsLostLeavesTheFilmAlone(): Unit = runBlocking {
        Fixture().use { f ->
            f.failProgress = true
            DesktopController(directory(), playbackFactory = { Engine() }).use { c ->
                c.login(f)
                c.play(MediaItem("movie", "The first picture", "Movie"))
                c.await { it.playback?.ready == true }; poll { f.count("/Sessions/Playing") == 1 }
                c.toggleMute()
                poll { f.count("/Sessions/Playing/Progress") >= 1 }; delay(300)
                assertNull(c.state.value.error); assertEquals(DesktopRoute.Player, c.state.value.route)
                f.failProgress = false; c.toggleMute()
                poll { f.count("/Sessions/Playing/Progress") >= 2 }
            }
        }
    }

    @Test fun repeatedSeekKeysBuildOnTheLastTargetAndMuteIsReported(): Unit = runBlocking {
        Fixture().use { f ->
            val engine = Engine()
            DesktopController(directory(), playbackFactory = { engine }).use { c ->
                c.login(f)
                c.play(MediaItem("movie", "The first picture", "Movie"))
                c.await { it.playback?.ready == true }
                poll { f.count("/Sessions/Playing") == 1 }
                val start = engine.position
                c.seekBy(10.0); c.seekBy(10.0); c.seekBy(-10.0)
                assertEquals(start + 10, engine.position)
                c.toggleMute()
                assertTrue(engine.muted); assertEquals(true, c.state.value.playback?.muted)
                poll { f.requests.any { it.first == "/Sessions/Playing/Progress" && it.second.contains("\"IsMuted\":true") } }
                c.changeVolume(5)
                assertFalse(engine.muted, "raising the volume unmutes")
                assertEquals(85, c.state.value.settings.volume)
            }
        }
    }
    @Test fun receivedFormatsFollowEngineSnapshotsInsteadOfNegotiationMetadata(): Unit = runBlocking {
        Fixture().use { f ->
            val engine = Engine().apply { formats = DesktopReceivedFormats(videoCodec = "hevc", hwdec = "no", transfer = "pq", output = HdrOutput.HdrEdR) }
            DesktopController(directory(), playbackFactory = { engine }).use { c ->
                c.login(f); c.play(MediaItem("movie", "Film", "Movie"))
                c.await { it.playback?.received?.videoCodec == "hevc" }
                assertEquals("no", c.state.value.playback?.received?.hwdec)
                engine.formats = engine.formats.copy(hwdec = "videotoolbox", output = HdrOutput.Sdr)
                c.await { it.playback?.received?.hwdec == "videotoolbox" }
                assertEquals(HdrOutput.Sdr, c.state.value.playback?.received?.output)
            }
        }
    }

    @Test fun playbackInfoDefersEndCardAndAutoplayUntilClosed(): Unit = runBlocking {
        Fixture().use { f ->
            val engine = Engine()
            DesktopController(directory(), playbackFactory = { engine }, endCountdownSeconds = 0).use { c ->
                c.login(f); c.play(MediaItem("movie", "Film", "Movie"))
                c.await { it.playback?.ready == true }
                c.playbackInformationOpen(true)
                engine.ended = true
                delay(1200)
                assertNull(c.state.value.playback?.end)
                assertFalse(engine.closed)
                c.playbackInformationOpen(false)
                c.await { it.playback?.end != null }
                poll { engine.closed }
            }
        }
    }

}
