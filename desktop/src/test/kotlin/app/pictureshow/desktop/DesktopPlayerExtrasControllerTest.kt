/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.desktop

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.ui.test.*
import androidx.compose.ui.unit.dp
import app.pictureshow.core.*
import app.pictureshow.core.playback.*
import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import java.nio.file.Files
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.*
import kotlin.test.*

/** Stream A through the controller: extras load, skip, speed, timing, rewind, countdown and still-watching. */
class DesktopPlayerExtrasControllerTest {
    private class Engine : DesktopPlaybackEngine {
        @Volatile var position = 0.0; @Volatile var ended = false; var openedAt: Double? = null; var closed = false
        var passthrough = false; @Volatile var error: String? = null; @Volatile var pictured = true; @Volatile var inPlace = true; val switches = java.util.concurrent.atomic.AtomicInteger()
        val speeds = CopyOnWriteArrayList<Float>(); val delays = CopyOnWriteArrayList<Int>(); val seeks = CopyOnWriteArrayList<Double>()
        var prefs: PlaybackPreferences? = null
        override fun attach(window: java.awt.Window) {}
        override fun open(account: Account, decision: PlayDecision, position: Double, audio: Int, subtitle: Int, volume: Int) { clock.open(); openedAt = position; this.position = position }
        private val clock = TestClock(); @Volatile var paused = false; @Volatile var subtitleArrived = true
        override fun snapshot() = EngineSnapshot(if (pictured) clock.at(position, !closed && !paused) else 0.0, 60.0, paused, pictured && !closed, ended = ended, error = error, subtitleArrived = subtitleArrived)
        override fun mute(muted: Boolean) {}
        override fun togglePause() {}
        override fun seek(seconds: Double) { seeks += seconds; position = seconds }
        override fun volume(value: Int) {}
        override fun selectAudio(index: Int) = true.also { switches.incrementAndGet() }
        override fun selectSubtitle(index: Int) = inPlace.also { switches.incrementAndGet() }
        override fun fullscreen(enabled: Boolean) {}
        override fun close() { closed = true }
        override fun preferences(prefs: PlaybackPreferences) { this.prefs = prefs }
        override fun speed(value: Float): Boolean { speeds += value; return true }
        override fun subtitleDelay(ms: Int) { delays += ms }
        override fun passthroughActive() = passthrough
        // PLAY-63: a letterboxed picture (a moving band in black bars) unless [vertical].
        @Volatile var aspect = 720f / 1280f; @Volatile var vertical = false
        val samples = java.util.concurrent.atomic.AtomicInteger(); val zooms = CopyOnWriteArrayList<Pair<PictureBand?, Float>>()
        override fun pictureAspect() = aspect
        override fun picturePlaying() = if (closed) null else System.nanoTime() / 1e9
        override fun pictureSample(width: Int, height: Int): LumaFrame {
            val n = samples.incrementAndGet()
            val top = height * 437 / 1280; val bottom = height * 842 / 1280
            return LumaFrame(width, height, IntArray(width * height) { i ->
                val x = i % width; val y = i / width
                if (!vertical && (y < top || y >= bottom)) 0 else 60 + (x * 7 + y * 13 + n * 29) % 160
            })
        }
        override fun pictureZoom(band: PictureBand?, progress: Float, zoomed: Boolean) { zooms += band to progress }
    }

    private class Fixture : AutoCloseable {
        val requests = CopyOnWriteArrayList<String>()
        /** The answer to a stop waits for this. */
        @Volatile var stopGate = java.util.concurrent.CountDownLatch(0)
        val starts = CopyOnWriteArrayList<String>(); val progress = CopyOnWriteArrayList<String>(); val stops = CopyOnWriteArrayList<String>()
        /** A stop reported as failed moves no place on the server. */
        val placedStops get() = stops.filterNot { "\"Failed\":true" in it }
        val asks = CopyOnWriteArrayList<String>()
        val executor = Executors.newCachedThreadPool()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val url get() = "http://127.0.0.1:${server.address.port}"
        @Volatile var recent = ""
        @Volatile var segments = """{"Items":[]}"""
        private fun episode(id: String, index: Int, extra: String = "") =
            """{"Id":"$id","Name":"Episode $index","Type":"Episode","SeriesId":"show","SeasonId":"season","ParentIndexNumber":1,"IndexNumber":$index,"RunTimeTicks":600000000,"UserData":{}$extra}"""
        private val chapters = ""","Chapters":[{"StartPositionTicks":0,"Name":"Opening"},{"StartPositionTicks":300000000,"Name":"Middle"}]"""
        init {
            server.executor = executor
            server.createContext("/") { e ->
                val path = e.requestURI.path
                val request = e.requestBody.bufferedReader().use { it.readText() }
                requests.add(path)
                if (path.endsWith("/PlaybackInfo")) asks += request
                if (path == "/Sessions/Playing") starts += request else if (path == "/Sessions/Playing/Progress") progress += request else if (path == "/Sessions/Playing/Stopped") { stops += request; stopGate.await(8, java.util.concurrent.TimeUnit.SECONDS) }
                val query = e.requestURI.rawQuery.orEmpty().split("&")
                var status = 200
                val body = when {
                    path == "/System/Info/Public" -> """{"Id":"server","ServerName":"Demo","ProductName":"Jellyfin Server","Version":"12.4.0"}"""
                    path == "/Users/Public" -> "[]"
                    path == "/Users/AuthenticateByName" -> """{"ServerId":"server","User":{"Id":"viewer","Name":"Viewer"},"AccessToken":"test-token"}"""
                    path == "/Users/Me" -> """{"Id":"viewer","Name":"Viewer"}"""
                    path == "/UserViews" -> """{"Items":[],"TotalRecordCount":0}"""
                    path == "/UserItems/Resume" || path == "/Shows/NextUp" -> """{"Items":[],"TotalRecordCount":0}"""
                    path == "/Items" && "sortBy=DatePlayed" in query && recent.isNotEmpty() -> recent
                    path == "/Items" && query.any { it.startsWith("ids=") } -> {
                        val id = query.first { it.startsWith("ids=") }.removePrefix("ids=")
                        """{"Items":[${if (id == "movie") movie else if (id == "cut") cut else episode(id, if (id == "e1") 1 else 2)}],"TotalRecordCount":1}"""
                    }
                    path.endsWith("/Items/movie") -> movie
                    path.endsWith("/Items/cut") -> cut
                    path.endsWith("/Items/e1") -> episode("e1", 1, if ("fields=Chapters%2CTrickplay" in query || "fields=Chapters,Trickplay" in query) chapters else "")
                    path.endsWith("/Items/e2") -> episode("e2", 2)
                    path.startsWith("/MediaSegments/") -> segments
                    path == "/Shows/show/Episodes" -> """{"Items":[${episode("e1", 1)},${episode("e2", 2)}],"TotalRecordCount":2}"""
                    path.endsWith("/PlaybackInfo") -> """{"PlaySessionId":"session","MediaSources":[{"Id":"${Regex("\"MediaSourceId\"\\s*:\\s*\"(\\w+)\"").find(request)?.groupValues?.get(1) ?: "source"}","Container":"mkv","SupportsDirectPlay":true,"RunTimeTicks":600000000,"DefaultAudioStreamIndex":1,"MediaStreams":[{"Type":"Video","Index":0,"Codec":"h264"},{"Type":"Audio","Index":1,"Codec":"aac","Language":"eng"},{"Type":"Subtitle","Index":2,"Codec":"subrip","Language":"eng"${if (Regex("\"SubtitleStreamIndex\"\\s*:\\s*2").containsMatchIn(request)) ",\"DeliveryMethod\":\"External\",\"DeliveryUrl\":\"/Videos/e1/Subtitles/2/Stream.srt\"" else ""}}]}]}"""
                    path.startsWith("/UserPlayedItems/") -> """{"Played":true}"""
                    path.startsWith("/Sessions/") || path.startsWith("/Videos/ActiveEncodings") -> ""
                    path == "/Items" || path == "/Users/viewer/Items" -> """{"Items":[],"TotalRecordCount":0}"""
                    else -> { status = 404; "" }
                }
                e.responseHeaders.set("Content-Type", "application/json")
                if (body.isEmpty()) e.sendResponseHeaders(status, -1) else { val bytes = body.toByteArray(); e.sendResponseHeaders(status, bytes.size.toLong()); e.responseBody.write(bytes) }
                e.close()
            }
            server.start()
        }
        override fun close() { server.stop(0); executor.shutdownNow() }
        companion object { const val movie = """{"Id":"movie","Name":"A picture","Type":"Movie","RunTimeTicks":600000000,"UserData":{"PlaybackPositionTicks":300000000}}"""
            const val cut = """{"Id":"cut","Name":"A picture","Type":"Movie","RunTimeTicks":500000000,"UserData":{"PlaybackPositionTicks":100000000}}""" }
    }

    private val e1 = MediaItem("e1", "Episode 1", "Episode", seriesId = "show")
    private val movie = MediaItem("movie", "A picture", "Movie")
    private val intro = """{"Id":"intro","Type":"Intro","StartTicks":50000000,"EndTicks":200000000}"""
    private val outro = """{"Id":"outro","Type":"Outro","StartTicks":500000000,"EndTicks":580000000}"""

    private suspend fun DesktopController.await(predicate: (DesktopState) -> Boolean): DesktopState = withTimeout(10000) { state.first(predicate) }
    private suspend fun poll(condition: () -> Boolean) = withTimeout(10000) { while (!condition()) delay(20) }
    private suspend fun DesktopController.login(f: Fixture) {
        start(); await { it.route == DesktopRoute.Servers && !it.busy }
        connect(f.url); await { it.route == DesktopRoute.SignIn && !it.busy }
        signIn("Viewer", "correct"); await { it.route == DesktopRoute.Home && !it.busy }
    }
    private suspend fun DesktopController.playback(change: (PlaybackPreferences) -> PlaybackPreferences) {
        val s = state.value.settings
        saveSettings(s.copy(playback = change(s.playback)))
        await { it.route == DesktopRoute.Settings && !it.busy && it.settings.playback == change(s.playback) }
    }
    private fun DesktopController.picks(id: String, choice: PlayChoice) = choices.save(requireNotNull(state.value.account), id, choice)
    private fun DesktopController.saved(id: String) = choices.of(requireNotNull(state.value.account), id)
    private fun directory() = Files.createTempDirectory("pictureshow-desktop-extras-").toFile()

    @Test fun chapterStartAndExplicitTracksOverrideSavedPositionAndDefaults(): Unit = runBlocking {
        Fixture().use { f ->
            val engine = Engine()
            DesktopController(directory(), playbackFactory = { engine }).use { c ->
                c.login(f)
                c.picks("movie", PlayChoice("source", 1, 2, audioPicked = true, subtitlePicked = true)); c.play(movie, startTicks = 125_000_000L)
                val playback = c.await { it.playback?.ready == true }.playback!!
                assertEquals(12.5, engine.openedAt)
                assertEquals(2, playback.subtitleIndex)
                assertEquals(1, playback.audioIndex)
            }
        }
    }

    @Test fun newerEpisodeCarriesSubtitleLanguageAcrossDifferentIndices(): Unit = runBlocking {
        Fixture().use { f ->
            DesktopController(directory(), playbackFactory = { Engine() }).use { c ->
                c.login(f)
                f.recent = """{"Items":[{"Id":"old","Name":"Old","Type":"Episode","UserData":{"LastPlayedDate":"2026-01-01T00:00:00Z"},
                    "MediaSources":[{"DefaultAudioStreamIndex":7,"DefaultSubtitleStreamIndex":9,"MediaStreams":[
                    {"Type":"Audio","Index":7,"Language":"eng"},{"Type":"Subtitle","Index":9,"Language":"eng"}]}]}]}"""
                c.play(e1)
                val p = c.await { it.playback?.ready == true }.playback!!
                assertEquals(2, p.subtitleIndex)
            }
        }
    }

    @Test fun qualityReopenKeepsChosenSubtitleSpeedAndPosition(): Unit = runBlocking {
        Fixture().use { f ->
            val players = CopyOnWriteArrayList<Engine>()
            DesktopController(directory(), playbackFactory = { Engine().also(players::add) }).use { c ->
                c.login(f)
                c.picks("movie", PlayChoice("source", 1, 2, audioPicked = true, subtitlePicked = true)); c.play(movie)
                c.await { it.playback?.ready == true && !it.busy }
                c.setSpeed(1.5f)
                players.first().position = 17.25
                c.await { it.playback?.positionSeconds == 17.25 }
                // The server may take its time over the stop; the viewer reads at once what the film stands still for.
                val answer = java.util.concurrent.CountDownLatch(1); f.stopGate = answer
                c.quality(4)
                c.await { it.playback?.waiting == "Changing the quality…" && !it.playback.ready }
                // Jumps made meanwhile add up, and count once the film is back.
                c.seekBy(10.0); c.seekBy(10.0)
                answer.countDown()
                val p = c.await { it.playback?.ready == true && it.playback.extras.qualityMbps == 4 }.playback!!
                assertEquals(2, p.subtitleIndex)
                assertEquals(37.25, players.last().openedAt!!, 0.6)
                assertTrue(players.last().seeks.isEmpty())
                assertEquals(1.5f, players.last().speeds.last())
            }
        }
    }

    @Test fun chaptersLoadAndChoosingOneSeeksOnce(): Unit = runBlocking {
        Fixture().use { f ->
            val engine = Engine()
            DesktopController(directory(), playbackFactory = { engine }).use { c ->
                c.login(f)
                c.play(e1, fromStart = true)
                val p = c.await { it.playback?.ready == true && it.playback.extras.chapters.size == 2 }.playback!!
                assertEquals(listOf("Opening", "Middle"), p.extras.chapters.map { it.name })
                c.seekChapter(1)
                assertEquals(listOf(30.0), engine.seeks)
                c.seekChapter(7)
                assertEquals(1, engine.seeks.size, "a chapter that isn't there does nothing")
            }
        }
    }

    @Test fun automaticIntroSkipsOnceAndAskWaitsForTheButton(): Unit = runBlocking {
        Fixture().use { f ->
            f.segments = """{"Items":[$intro]}"""
            val engine = Engine()
            DesktopController(directory(), playbackFactory = { engine }).use { c ->
                c.login(f)
                c.playback { it.copy(segmentModes = it.segmentModes + (SegmentType.Intro to SegmentMode.Automatic)) }
                c.play(e1, fromStart = true)
                c.await { it.playback?.ready == true && it.playback.extras.segments.isNotEmpty() }
                engine.position = 6.0
                poll { engine.seeks.isNotEmpty() }
                assertEquals(listOf(20.0), engine.seeks)
                c.await { "intro" in it.playback!!.extras.autoSkipped }
                engine.position = 7.0
                delay(1200)
                assertEquals(listOf(20.0), engine.seeks, "Automatic skips each segment once per viewing")
            }
            val asked = Engine()
            DesktopController(directory(), playbackFactory = { asked }).use { c ->
                c.login(f)
                c.play(e1, fromStart = true)
                c.await { it.playback?.ready == true && it.playback.extras.segments.isNotEmpty() }
                asked.position = 6.0
                c.await { (it.playback?.positionSeconds ?: 0.0) >= 6.0 }
                delay(800)
                assertTrue(asked.seeks.isEmpty(), "Ask never skips by itself")
                c.skipSegment()
                assertEquals(listOf(20.0), asked.seeks)
            }
        }
    }

    @Test fun aPickedVersionStartsAtItsOwnPlace(): Unit = runBlocking {
        Fixture().use { f ->
            val engine = Engine()
            DesktopController(directory(), playbackFactory = { engine }).use { c ->
                c.login(f)
                c.picks("movie", PlayChoice("cut", versionPicked = true)); c.play(movie)
                c.await { it.playback?.ready == true }
                assertEquals(10.0, engine.openedAt)
            }
        }
    }

    @Test fun aVersionWhosePlaceCannotBeReadStartsWhereItsPageSaid(): Unit = runBlocking {
        Fixture().use { f ->
            val engine = Engine()
            DesktopController(directory(), playbackFactory = { engine }).use { c ->
                c.login(f)
                c.picks("movie", PlayChoice("unknown", versionPicked = true)); c.play(movie.copy(userData = ItemUserData(playbackPositionTicks = 200_000_000L)))
                c.await { it.playback?.ready == true }
                assertEquals(20.0, engine.openedAt)
            }
        }
    }

    /** Half an hour in, then away before a picture shows: the server must keep the place, and so must the page. */
    @Test fun leavingBeforeTheFirstPictureKeepsThePlace(): Unit = runBlocking {
        val ways: Map<String, suspend (DesktopController, Engine) -> Unit> = mapOf(
            "Back to the title" to { c, _ -> c.stopPlayback() },
            "Escape" to { c, _ -> c.back() },
            "an error, then Back" to { c, e -> e.error = "The server closed the connection."; c.await { it.error != null }; c.stopPlayback() },
            "another title" to { c, _ -> c.play(e1, fromStart = true) },
            "Next" to { c, _ -> c.nextEpisode() },
            "closing the window" to { c, _ -> c.shutdown() }
        )
        ways.forEach { (way, leave) ->
            Fixture().use { f ->
                val engines = CopyOnWriteArrayList<Engine>()
                DesktopController(directory(), playbackFactory = { Engine().also { it.pictured = false; engines += it } }).use { c ->
                    c.login(f)
                    c.play(movie.copy(userData = ItemUserData(playbackPositionTicks = 300_000_000L)))
                    c.await { it.playback != null && engines.singleOrNull()?.openedAt == 30.0 }
                    delay(1200) // the clock has asked the player where it is, more than once
                    assertEquals(30.0, c.state.value.playback!!.positionSeconds, "$way: the clock stands where the title opens")
                    leave(c, engines.first())
                    poll { engines.first().closed }
                    c.await { !it.busy }
                    val place = c.state.value.detail?.takeIf { it.id == "movie" }?.userData?.playbackPositionTicks
                    assertTrue(place == null || place == 300_000_000L, "$way: the page says $place")
                    assertEquals(emptyList(), f.starts + f.progress + f.placedStops, "$way: nothing played, so no place is reported")
                    assertEquals(if ("error" in way) 1 else 0, f.stops.size, way)
                }
            }
        }
    }

    /** Another subtitle, or one just downloaded, while the title still opens: it opens again where it was going to. */
    @Test fun changingATrackWhileATitleOpensKeepsThePlace(): Unit = runBlocking {
        val ways: Map<String, (DesktopController) -> Unit> = mapOf(
            "another subtitle" to { c -> c.selectSubtitle(2) },
            "a downloaded subtitle" to { c -> c.adoptDownloadedSubtitle(2, 1) }
        )
        ways.forEach { (way, change) ->
            Fixture().use { f ->
                val engines = CopyOnWriteArrayList<Engine>()
                DesktopController(directory(), playbackFactory = { Engine().also { it.pictured = engines.isNotEmpty(); it.inPlace = false; engines += it } }).use { c ->
                    c.login(f)
                    c.play(movie)
                    c.await { it.playback != null && engines.singleOrNull()?.openedAt == 30.0 }
                    delay(1200)
                    change(c)
                    c.await { engines.size == 2 && it.playback?.ready == true }; poll { f.starts.size == 1 }
                    assertEquals(30.0, engines.last().openedAt, way)
                    assertTrue("\"PositionTicks\":300000000" in f.starts.single(), "$way: ${f.starts.single()}")
                    assertEquals(emptyList(), f.stops.toList(), way)
                }
            }
        }
    }

    /** A player that has failed counts from zero again. */
    @Test fun aFilmThatBreaksOffReportsWhereItWas(): Unit = runBlocking {
        Fixture().use { f ->
            val engine = Engine()
            DesktopController(directory(), playbackFactory = { engine }).use { c ->
                c.login(f)
                c.play(movie)
                c.await { it.playback?.ready == true }; poll { f.starts.size == 1 }
                engine.position = 45.0; c.await { it.playback?.positionSeconds == 45.0 }
                engine.pictured = false; engine.error = "The connection was lost."
                c.await { it.error != null }
                c.stopPlayback(); poll { f.stops.size == 1 }
                assertTrue("\"PositionTicks\":450000000" in f.stops.single(), f.stops.single())
                assertEquals(f.stops.toList(), f.placedStops, "the server keeps no place from a stop that failed")
            }
        }
    }

    @Test fun aDownloadedSubtitleIsReportedAloneAndReplacesThePagesOlderPick(): Unit = runBlocking {
        Fixture().use { f ->
            val engines = CopyOnWriteArrayList<Engine>()
            DesktopController(directory(), playbackFactory = { Engine().also { engines += it } }).use { c ->
                c.login(f)
                c.picks("e1", PlayChoice("source", null, -1, subtitlePicked = true)); c.play(e1, fromStart = true)
                c.await { it.playback?.ready == true }; poll { f.starts.size == 1 }
                c.adoptDownloadedSubtitle(2, 1)
                c.await { engines.size == 2 && it.playback?.ready == true && it.playback.subtitleIndex == 2 }; poll { f.starts.size == 2 }
                assertTrue("\"SubtitleStreamIndex\":2" in f.starts.last(), f.starts.last())
                assertFalse("\"AudioStreamIndex\"" in f.starts.last(), "nobody chose the audio: ${f.starts.last()}")
                engines.last().position += 2
                poll { c.saved("e1")?.subtitleIndex == 2 }
                assertEquals(PickedRows("source", null, 2), PlayChoices.picked(c.saved("e1")!!))
                assertNull(c.saved("e2"), "a title without a choice of its own stays without one")
            }
        }
    }

    @Test fun aTrackThatNeverPlayedDoesNotReplaceThePagesPick(): Unit = runBlocking {
        Fixture().use { f ->
            val engine = Engine()
            DesktopController(directory(), playbackFactory = { engine }).use { c ->
                c.login(f)
                c.picks("e1", PlayChoice("source", 1, -1, subtitlePicked = true)); c.play(e1, fromStart = true)
                c.await { it.playback?.ready == true }; poll { f.starts.size == 1 }
                c.selectSubtitle(2); engine.error = "This track can't be played."
                c.await { it.error == "This track can't be played." }
                c.stopPlayback(); c.await { it.playback == null && !it.busy }
                assertEquals(-1, c.saved("e1")?.subtitleIndex)
            }
        }
    }

    /** The film plays on without a subtitle whose file never comes, which looked like a pick that worked. */
    @Test fun aSubtitleThatNeverArrivesIsSaidAndNotRemembered(): Unit = runBlocking {
        Fixture().use { f ->
            val engine = Engine()
            DesktopController(directory(), playbackFactory = { engine }).use { c ->
                c.login(f)
                c.picks("e1", PlayChoice("source", 1, -1, subtitlePicked = true)); c.play(e1, fromStart = true)
                c.await { it.playback?.ready == true }; poll { f.starts.size == 1 }
                engine.subtitleArrived = false; c.selectSubtitle(2)
                val s = c.await { it.playback?.note != null }
                assertNull(s.error, "the film isn't covered")
                engine.position += 5; delay(1200)
                assertEquals(-1, c.saved("e1")?.subtitleIndex)
                engine.subtitleArrived = true
                poll { c.saved("e1")?.subtitleIndex == 2 }
            }
        }
    }

    /** The next time Pictureshow opens, on any way into the title, it plays what was picked, and says which row that was. */
    @Test fun aPickIsKeptForTheTitleAndOnlyThatRowIsReported(): Unit = runBlocking {
        Fixture().use { f ->
            val directory = directory()
            DesktopController(directory, playbackFactory = { Engine() }).use { c ->
                c.login(f)
                c.picks("e1", PlayChoice("source", 1, 2, subtitlePicked = true))
            }
            val engine = Engine()
            DesktopController(directory, playbackFactory = { engine }).use { c ->
                c.start(); c.await { it.route == DesktopRoute.Home && !it.busy }
                c.play(MediaItem("e1", "Episode 1", "Episode", seriesId = "show"), fromStart = true)
                val p = c.await { it.playback?.ready == true }.playback!!; poll { f.starts.size == 1 }
                assertEquals(1 to 2, p.audioIndex to p.subtitleIndex)
                assertTrue("\"SubtitleStreamIndex\":2" in f.starts.single(), f.starts.single())
                assertFalse("\"AudioStreamIndex\"" in f.starts.single(), "nobody chose the audio: ${f.starts.single()}")
            }
        }
    }

    @Test fun theNewestTwoHundredChoicesAreKeptAndTheUsualForgetsOne() {
        val file = java.io.File(directory(), "play-choices.json")
        val viewer = Account(Server("server", "Demo", "http://127.0.0.1", "12"), User("viewer", "Viewer"), "token")
        val choices = DesktopPlayChoices(file)
        repeat(DesktopPlayChoices.LIMIT + 1) { choices.save(viewer, "t$it", PlayChoice("s$it", versionPicked = true)) }
        choices.save(viewer, "t5", null)
        val read = DesktopPlayChoices(file)
        assertNull(read.of(viewer, "t0")); assertNull(read.of(viewer, "t5"))
        assertEquals(PlayChoice("s200", versionPicked = true), read.of(viewer, "t200"))
        assertNull(read.of(viewer.copy(user = User("other", "Other")), "t200"), "another viewer has their own")
    }

    /** Half an hour in, a file that stops short is asked for again as a conversion, then shown as an error, never as watched. */
    @Test fun aFileThatEndsBeforeThePlaceIsNotAFinishedViewing(): Unit = runBlocking {
        Fixture().use { f ->
            val engines = CopyOnWriteArrayList<Engine>()
            DesktopController(directory(), playbackFactory = { Engine().also { it.pictured = false; it.ended = true; engines += it } }).use { c ->
                c.login(f)
                c.play(movie)
                val s = c.await { it.error != null && engines.size == 2 }
                assertEquals(listOf(30.0, 30.0), engines.map { it.openedAt })
                assertNull(s.playback?.end)
                assertTrue("\"EnableDirectPlay\":false" in f.asks.last(), f.asks.last())
                c.stopPlayback(); c.await { it.playback == null && !it.busy }
                assertTrue(f.requests.none { it.startsWith("/UserPlayedItems") }, "${f.requests}")
                assertEquals(emptyList(), f.placedStops)
                assertEquals(300_000_000L, c.state.value.detail?.userData?.playbackPositionTicks)
            }
        }
    }

    /** After a stall it goes on where it was; after a player that couldn't even start, it opens as it would have. */
    @Test fun tryAgainOpensTheTitleWhereItWas(): Unit = runBlocking {
        Fixture().use { f ->
            val engines = CopyOnWriteArrayList<Engine>(); val factories = java.util.concurrent.atomic.AtomicInteger()
            DesktopController(directory(), playbackFactory = { if (factories.getAndIncrement() == 0) throw UnsatisfiedLinkError("no player") else Engine().also { engines += it } }).use { c ->
                c.login(f)
                c.play(movie); c.await { it.error != null && it.playback == null && !it.busy }
                c.retryPlayback(); c.await { it.playback?.ready == true && it.error == null }
                assertEquals(30.0, engines.single().openedAt)
                poll { f.starts.size == 1 }
                engines.first().position = 41.0; c.await { it.playback?.positionSeconds == 41.0 }
                engines.first().error = "The connection was lost."; c.await { it.error != null }
                c.retryPlayback(); c.await { engines.size == 2 && it.playback?.ready == true && it.error == null }
                assertEquals(41.0, engines.last().openedAt)
            }
        }
    }

    /** Opened behind another window, or paused before it began: ready, but nothing of it was seen. */
    @Test fun aFilmThatWasReadyButNeverPlayedKeepsItsPlace(): Unit = runBlocking {
        Fixture().use { f ->
            val engine = Engine().also { it.paused = true }
            DesktopController(directory(), playbackFactory = { engine }).use { c ->
                c.login(f)
                c.play(movie); c.await { it.playback?.ready == true }
                delay(1500)
                assertEquals(emptyList(), f.starts.toList(), "nobody sees it as being watched")
                c.stopPlayback(); c.await { it.playback == null && !it.busy }
                assertEquals(emptyList(), f.stops.toList(), "the server would take the place it was opened at for the viewer's")
                assertEquals(300_000_000L, c.state.value.detail?.userData?.playbackPositionTicks)
            }
        }
    }

    @OptIn(ExperimentalTestApi::class)
    @Test fun clickingTheTrackThatPlaysMakesItTheViewersChoice() = runComposeUiTest {
        Fixture().use { f ->
            val engine = Engine()
            DesktopController(directory(), playbackFactory = { engine }).use { c ->
                runBlocking { c.login(f); c.play(e1, fromStart = true); c.await { it.playback?.ready == true }; poll { f.starts.size == 1 } }
                assertFalse("\"AudioStreamIndex\"" in f.starts.last())
                setContent {
                    val state by c.state.collectAsState()
                    androidx.compose.foundation.layout.Box(androidx.compose.ui.Modifier.fillMaxSize()) {
                        state.playback?.let { TracksSheet(true, it, c, remember { androidx.compose.ui.focus.FocusRequester() }, 1200.dp, {}, {}) }
                    }
                }
                onNodeWithTag("audio:1").performClick()
                waitUntil(timeoutMillis = 8000) { f.progress.any { "\"AudioStreamIndex\":1" in it } }
                assertEquals(0, engine.switches.get(), "the track that plays is not switched to again")
                assertFalse("\"SubtitleStreamIndex\"" in f.progress.last(), "and only that row is the viewer's")
            }
        }
    }

    @Test fun thePageSaysWhatItsVersionWillDo() {
        val nameless = MediaSourceInfo(id = null); val cut = MediaSourceInfo(id = "cut", runTimeTicks = 500_000_000L)
        val film = movie.copy(mediaSources = listOf(nameless, cut), runTimeTicks = 600_000_000L, userData = ItemUserData(playbackPositionTicks = 300_000_000L))
        assertEquals("cut", film.source(null)?.id, "a version without an ID can't be asked for")
        val shown = film.at(cut, ItemUserData(playbackPositionTicks = 100_000_000L))
        assertEquals(100_000_000L, shown.userData.playbackPositionTicks); assertEquals(500_000_000L, shown.runTimeTicks)
        assertEquals(film, film.at(cut, null), "until its place is known the title's stands")
    }

    @Test fun speedAndTimingReachTheEngineAndSurviveTheDownloadedSubtitleReopen(): Unit = runBlocking {
        Fixture().use { f ->
            val engines = CopyOnWriteArrayList<Engine>()
            DesktopController(directory(), playbackFactory = { Engine().also { engines += it } }).use { c ->
                c.login(f)
                c.play(e1, fromStart = true)
                c.await { it.playback?.ready == true }
                c.setSpeed(1.5f)
                c.stepSubtitleDelay(1); c.stepSubtitleDelay(1); c.stepSubtitleDelay(-1); c.stepSubtitleDelay(1)
                val extras = c.state.value.playback!!.extras
                assertEquals(1.5f, extras.speed); assertEquals(200, extras.subtitleDelayMs)
                assertEquals(listOf(1.5f), engines.first().speeds); assertEquals(listOf(100, 200, 100, 200), engines.first().delays)
                engines.first().position = 25.0
                c.await { (it.playback?.positionSeconds ?: 0.0) >= 25.0 }
                c.adoptDownloadedSubtitle(2, 1)
                c.await { engines.size == 2 && it.playback?.ready == true && it.playback.subtitleIndex == 2 }
                assertEquals(25.0, engines.last().openedAt)
                assertEquals(listOf(1.5f), engines.last().speeds, "speed carries into the reopened viewing")
                assertEquals(listOf(200), engines.last().delays, "so does subtitle timing")
                assertEquals(1.5f, c.state.value.playback!!.extras.speed)
                c.stepSubtitleDelay(0)
                assertEquals(0, c.state.value.playback!!.extras.subtitleDelayMs); assertEquals(0, engines.last().delays.last())
            }
        }
    }

    @Test fun pictureZoomOffersTheBandHoldsTheChoiceAndSurvivesAReopen(): Unit = runBlocking {
        Fixture().use { f ->
            val engines = CopyOnWriteArrayList<Engine>()
            DesktopController(directory(), playbackFactory = { Engine().also { engines += it } }).use { c ->
                c.login(f)
                c.play(e1, fromStart = true)
                c.await { it.playback?.ready == true }
                assertFalse(c.state.value.playback!!.zoom.offered, "no control before a band is seen")
                val found = c.await { it.playback?.zoom?.zoomed == true }.playback!!.zoom
                assertTrue(found.offered); assertEquals("Whole frame", found.label)
                val band = assertNotNull(found.band)
                assertEquals(0.5f, (band.top + band.bottom) / 2, 0.03f, "the band is the picture between the bars")
                c.togglePictureZoom()
                val chosen = c.state.value.playback!!.zoom
                assertEquals(false, chosen.chosen); assertFalse(chosen.zoomed); assertEquals("Zoom to picture", chosen.label)
                delay(1500)
                val taken = engines.first().samples.get()
                delay(1200)
                assertEquals(taken, engines.first().samples.get(), "the watch stops once the viewer chose")
                assertFalse(c.state.value.playback!!.zoom.zoomed, "and the choice holds")
                // A reopen of the same picture (a subtitle, a quality change rounding the frame by 1%) keeps band and choice.
                engines.first().position = 10.0
                c.await { (it.playback?.positionSeconds ?: 0.0) >= 10.0 }
                c.adoptDownloadedSubtitle(2, 1)
                c.await { engines.size == 2 }
                engines.last().aspect = 720f / 1280f * 1.01f
                val reopened = c.await { it.playback?.ready == true && it.playback.subtitleIndex == 2 }.playback!!.zoom
                assertEquals(band, reopened.band); assertEquals(false, reopened.chosen); assertTrue(reopened.offered)
                delay(1200)
                assertEquals(0, engines.last().samples.get(), "nothing left to watch for after the choice")
            }
        }
    }

    @Test fun aRealVerticalVideoNeverOffersTheZoom(): Unit = runBlocking {
        Fixture().use { f ->
            val engine = Engine().apply { vertical = true }
            DesktopController(directory(), playbackFactory = { engine }).use { c ->
                c.login(f)
                c.play(e1, fromStart = true)
                c.await { it.playback?.ready == true }
                withTimeout(10_000) { while (engine.samples.get() < 6) delay(100) }
                val zoom = c.state.value.playback!!.zoom
                assertNull(zoom.band); assertFalse(zoom.offered); assertFalse(zoom.zoomed)
            }
        }
    }

    @Test fun speedStaysAtOneWhileEncodedAudioPassesThrough(): Unit = runBlocking {
        Fixture().use { f ->
            val engine = Engine().apply { passthrough = true }
            DesktopController(directory(), playbackFactory = { engine }).use { c ->
                c.login(f)
                c.play(e1, fromStart = true)
                c.await { it.playback?.ready == true }
                c.setSpeed(2f)
                val extras = c.state.value.playback!!.extras
                assertEquals(1f, extras.speed); assertEquals(PlaybackSpeeds.ENCODED_AUDIO, extras.speedMessage)
                assertTrue(engine.speeds.isEmpty(), "the engine is never asked for a rate passthrough can't follow")
            }
        }
    }

    @Test fun resumeIsExactUnlessRewindIsChosenAndSettingsReachTheEngine(): Unit = runBlocking {
        Fixture().use { f ->
            val first = Engine()
            DesktopController(directory(), playbackFactory = { first }).use { c ->
                c.login(f)
                c.play(movie)
                c.await { it.playback?.ready == true }
                assertEquals(30.0, first.openedAt)
                assertFalse(first.prefs!!.passthrough)
            }
            val second = Engine()
            DesktopController(directory(), playbackFactory = { second }).use { c ->
                c.login(f)
                c.playback { it.copy(subtitleSize = SubtitleSize.Large, tuning = it.tuning.copy(rewindSeconds = 10)) }
                c.play(movie)
                c.await { it.playback?.ready == true }
                assertEquals(20.0, second.openedAt)
                assertEquals(SubtitleSize.Large, second.prefs!!.subtitleSize)
            }
        }
    }

    @Test fun countdownComesFromSettingsAndStillWatchingAsksInstead(): Unit = runBlocking {
        Fixture().use { f ->
            val engines = CopyOnWriteArrayList<Engine>()
            DesktopController(directory(), playbackFactory = { Engine().also { engines += it } }).use { c ->
                c.login(f)
                c.playback { it.copy(tuning = it.tuning.copy(nextEpisodeCountdownSeconds = 30)) }
                c.play(e1, fromStart = true)
                c.await { it.playback?.ready == true && it.playback.nextEpisode != null }
                engines.last().ended = true
                val card = c.await { it.playback?.end != null }.playback!!.end!!
                assertEquals(30, card.secondsLeft); assertFalse(card.stillWatching)
            }
            engines.clear()
            DesktopController(directory(), playbackFactory = { Engine().also { engines += it } }).use { c ->
                c.login(f)
                c.playback { it.copy(tuning = it.tuning.copy(stillWatching = StillWatching.TwoEpisodes)) }
                c.viewerInput.automaticallyAdvanced()
                c.play(e1, fromStart = true)
                c.await { it.playback?.ready == true && it.playback.nextEpisode != null }
                engines.last().ended = true
                val card = c.await { it.playback?.end != null }.playback!!.end!!
                assertTrue(card.stillWatching); assertNull(card.secondsLeft, "nothing counts down while the question is up")
                delay(1200)
                assertEquals("e1", c.state.value.playback?.item?.id)
                c.continueWatching()
                c.await { it.playback?.item?.id == "e2" && it.playback.ready }
                assertFalse(c.viewerInput.due(StillWatching.TwoEpisodes), "answering counts as the viewer being there")
            }
        }
    }

    @Test fun creditsCountdownShowsOverTheCreditsAndCancelHoldsIt(): Unit = runBlocking {
        Fixture().use { f ->
            f.segments = """{"Items":[$outro]}"""
            val engine = Engine()
            DesktopController(directory(), playbackFactory = { engine }).use { c ->
                c.login(f)
                c.playback { it.copy(tuning = it.tuning.copy(postCredits = PostCredits.NextEpisode, nextEpisodeCountdownSeconds = 5)) }
                c.play(e1, fromStart = true)
                c.await { it.playback?.ready == true && it.playback.nextEpisode != null && it.playback.extras.segments.isNotEmpty() }
                delay(700)
                assertNull(c.state.value.playback!!.extras.creditsSecondsLeft, "no card before the credits")
                engine.position = 51.0
                val left = c.await { it.playback?.extras?.creditsSecondsLeft != null }.playback!!.extras.creditsSecondsLeft!!
                assertTrue(left in 1..5, "counts from the setting: $left")
                c.cancelCreditsCountdown()
                assertNull(c.state.value.playback!!.extras.creditsSecondsLeft)
                delay(1200)
                assertEquals(NextCard.None, c.state.value.playback!!.extras.nextCard, "Cancel lets the credits play on")
                engine.ended = true
                val end = c.await { it.playback?.end != null }.playback!!
                assertEquals("e1", end.item.id)
                assertNull(end.end!!.secondsLeft, "Cancel holds for the whole viewing: nothing counts down after it either")
            }
        }
    }

    /** PLAY-17 as the settings come: the card stands there with the credits, counts for the last seconds, and the end goes straight to the next episode. */
    @Test fun theLastSecondsShowTheNextEpisodeAndTheEndStartsItAtOnce(): Unit = runBlocking {
        Fixture().use { f ->
            f.segments = """{"Items":[$outro]}"""
            val engines = CopyOnWriteArrayList<Engine>()
            DesktopController(directory(), playbackFactory = { Engine().also { engines += it } }, endCountdownSeconds = 30).use { c ->
                c.login(f)
                c.play(e1, fromStart = true)
                c.await { it.playback?.ready == true && it.playback.nextEpisode != null && it.playback.extras.segments.isNotEmpty() }
                engines.first().position = 49.0
                c.await { (it.playback?.positionSeconds ?: 0.0) >= 49.0 }; delay(700)
                assertEquals(NextCard.None, c.state.value.playback!!.extras.nextCard, "no card while the story still runs")
                engines.first().position = 51.0
                assertNull(c.await { it.playback?.extras?.nextCard == NextCard.Quiet }.playback!!.extras.creditsSecondsLeft)
                c.putNextAway(); delay(1200)
                assertEquals(NextCard.None, c.state.value.playback!!.extras.nextCard, "Not now")
                engines.first().position = 56.0
                val card = c.await { it.playback?.extras?.nextCard == NextCard.Counting }.playback!!.extras
                assertEquals(4, card.creditsSecondsLeft, "the seconds to the end")
                engines.first().ended = true
                c.await { it.playback?.item?.id == "e2" && it.playback.ready }
                assertEquals(1, f.requests.count { it == "/UserPlayedItems/e1" }, "watched once")
                assertEquals(1, f.stops.size, "one stop: ${f.stops}")
            }
        }
    }

    /** PLAY-18. The credits begin at 50 of 60 seconds, too early for the server to call the episode watched by itself. */
    @Test fun nextAtTheCreditsCompletesTheEpisodeAndBeforeThemKeepsItsPlace(): Unit = runBlocking {
        // The last: two episodes in one file, of which the server knows the first one's credits.
        for ((place, completed, middle) in listOf(Triple(20.0, 0, false), Triple(51.0, 1, false), Triple(40.0, 0, true))) Fixture().use { f ->
            f.segments = if (middle) """{"Items":[{"Id":"outro","Type":"Outro","StartTicks":200000000,"EndTicks":280000000}]}""" else """{"Items":[$outro]}"""
            val engines = CopyOnWriteArrayList<Engine>()
            DesktopController(directory(), playbackFactory = { Engine().also { engines += it } }).use { c ->
                c.login(f)
                c.playback { it.copy(tuning = it.tuning.copy(postCredits = if (middle) PostCredits.KeepScenes else PostCredits.NextEpisode, nextEpisodeCountdownSeconds = 0)) }
                c.play(MediaItem("e1", "Episode 1", "Episode", seriesId = "show", seasonId = "season"))
                c.await { it.playback?.ready == true && it.playback?.nextEpisode != null && it.playback?.extras?.segments?.isNotEmpty() == true }
                engines.first().position = place
                c.await { (it.playback?.positionSeconds ?: 0.0) >= place }
                c.nextEpisode()
                c.await { it.playback?.item?.id == "e2" && it.playback?.ready == true }
                assertEquals(completed, f.requests.count { it == "/UserPlayedItems/e1" }, "Next at $place seconds")
                assertTrue("\"PositionTicks\":${(place / 10).toInt()}" in f.stops.single(), "the stop says where it really was: ${f.stops}")
            }
        }
    }

    @Test fun creditsCountdownStartsTheNextEpisodeOnce(): Unit = runBlocking {
        Fixture().use { f ->
            f.segments = """{"Items":[$outro]}"""
            val engines = CopyOnWriteArrayList<Engine>()
            DesktopController(directory(), playbackFactory = { Engine().also { engines += it } }).use { c ->
                c.login(f)
                c.playback { it.copy(tuning = it.tuning.copy(postCredits = PostCredits.NextEpisode, nextEpisodeCountdownSeconds = 5)) }
                c.play(e1, fromStart = true)
                c.await { it.playback?.ready == true && it.playback.nextEpisode != null && it.playback.extras.segments.isNotEmpty() }
                engines.last().position = 51.0
                c.await { it.playback?.item?.id == "e2" && it.playback.ready }
                assertEquals(2, engines.size, "one next episode")
                assertEquals(1, c.viewerInput.automaticAdvances)
            }
        }
    }

    @Test fun serverPreferencesKeepUnknownFieldsAndRevertAFailedSave(): Unit = runBlocking {
        val account = Account(Server("s", "Demo", "http://127.0.0.1:1", "12.4.0"), User("u", "Viewer"), "token")
        val saved = CopyOnWriteArrayList<UserConfiguration>()
        var fail = false
        var server = UserConfiguration(buildJsonObject {
            put("AudioLanguagePreference", "eng"); put("SubtitleMode", "Default"); put("HidePlayedInLatest", true)
        })
        val service = object : UserConfigurationService {
            override suspend fun configuration(account: Account) = ClientResult.Success(server)
            override suspend fun saveConfiguration(account: Account, configuration: UserConfiguration): ClientResult<Unit> {
                saved += configuration
                delay(50)
                return if (fail) ClientResult.Failure(ClientError(ErrorKind.SERVER, "Server error.")) else ClientResult.Success(Unit).also { server = configuration }
            }
        }
        val scope = CoroutineScope(Dispatchers.Default)
        try {
            val prefs = DesktopServerPreferences(service, scope) { account }
            prefs.load(); poll { prefs.state.value.configuration != null }
            prefs.save("SubtitleMode", "Always"); poll { !prefs.state.value.saving }
            assertEquals("Always", prefs.state.value.configuration!!.subtitleMode)
            assertEquals(JsonPrimitive(true), saved.single().fields["HidePlayedInLatest"], "fields Pictureshow doesn't show survive the save")
            prefs.save("RememberAudioSelections", false); poll { !prefs.state.value.saving }
            assertEquals(JsonPrimitive(false), saved.last().fields["RememberAudioSelections"])
            assertEquals("Always", saved.last().subtitleMode)
            assertTrue(saved.last().rememberSubtitleSelections)
            // Two at once here, and one made on another device since the page opened: all three stay.
            server = server.withPreference("DisplayMissingEpisodes", true)
            prefs.save("SubtitleMode", "Smart"); prefs.save("SubtitleLanguagePreference", "deu"); poll { !prefs.state.value.saving }
            assertEquals("Smart", server.subtitleMode)
            assertEquals(JsonPrimitive("deu"), server.fields["SubtitleLanguagePreference"])
            assertEquals(JsonPrimitive(true), server.fields["DisplayMissingEpisodes"])
            assertEquals(server.fields, prefs.state.value.configuration!!.fields)
            fail = true
            prefs.save("RememberSubtitleSelections", false); poll { !prefs.state.value.saving }
            assertTrue(prefs.state.value.configuration!!.rememberSubtitleSelections)
            assertFalse(prefs.state.value.configuration!!.rememberAudioSelections)
            prefs.save("AudioLanguagePreference", "fra"); poll { !prefs.state.value.saving }
            assertEquals("eng", prefs.state.value.configuration!!.audioLanguage, "a failed save shows the server's value again")
            assertNotNull(prefs.state.value.error)
        } finally { scope.cancel() }
    }
}
