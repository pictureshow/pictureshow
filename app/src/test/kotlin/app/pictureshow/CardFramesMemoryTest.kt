/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.test.junit4.createComposeRule
import app.pictureshow.core.Account
import app.pictureshow.core.ClientIdentity
import app.pictureshow.core.ItemUserData
import app.pictureshow.core.MediaItem
import app.pictureshow.core.Server
import app.pictureshow.core.TrickplayInfo
import app.pictureshow.core.User
import app.pictureshow.core.resumeTrickplayTarget
import io.ktor.client.request.prepareGet
import java.io.ByteArrayOutputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.abs
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okio.Buffer
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Leg 203 Part F3, review finding 4: resume frames hold the cropped tiles, never the decoded sheets. Twelve resumable
 * cards against default Jellyfin trickplay (320 px tiles, 10x10 per sheet = a 3200x1800 sheet, about 23 MB decoded)
 * used to keep about 276 MB; now they keep twelve 320x180 tiles.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30], application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CardFramesMemoryTest {
    @get:Rule
    val compose = createComposeRule()

    private val info = TrickplayInfo(320, 180, 10, 10, 100, 10_000)

    /** Each tile is painted its own colour, so a crop from the wrong place shows. */
    private fun tileColor(column: Int, row: Int): Int = Color.rgb(column * 25, row * 25, 200 - column * 10)

    private fun sheetJpeg(spec: TrickplayInfo = info): ByteArray {
        val sheet = Bitmap.createBitmap(spec.width * spec.tileWidth, spec.height * spec.tileHeight, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(sheet)
        val paint = Paint()
        for (row in 0 until spec.tileHeight) {
            for (column in 0 until spec.tileWidth) {
                paint.color = tileColor(column, row)
                canvas.drawRect(
                    (column * spec.width).toFloat(),
                    (row * spec.height).toFloat(),
                    ((column + 1) * spec.width).toFloat(),
                    ((row + 1) * spec.height).toFloat(),
                    paint
                )
            }
        }
        return ByteArrayOutputStream().use { out ->
            sheet.compress(Bitmap.CompressFormat.JPEG, 90, out)
            out.toByteArray()
        }.also { sheet.recycle() }
    }

    @Test
    fun twelveResumeCardsHoldOnlyTheirTilesAndTheRightOnes() = runBlocking {
        val jpeg = sheetJpeg()
        val requests = AtomicInteger()
        val server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                requests.incrementAndGet()
                return MockResponse().setHeader("Content-Type", "image/jpeg").setBody(Buffer().write(jpeg))
            }
        }
        server.start()
        try {
            val account = Account(Server("srv", "Home", server.url("/").toString().trimEnd('/'), "10.11.0"), User("u1", "Viewer"), "token")
            val frames = CardFrames(createApiHttpClient(), account, settleMillis = 0) { ClientIdentity("Test TV", "dev-1") }
            // Item n resumes at (n * 7 + 3) * 10 s: tile index n*7+3 of sheet 0, spread over columns and rows.
            val items = (0 until 12).map { n ->
                MediaItem(
                    id = "m$n",
                    name = "Film $n",
                    type = "Movie",
                    runTimeTicks = 72_000_000_000L,
                    userData = ItemUserData(playbackPositionTicks = (n * 7 + 3) * 10_000L * 10_000L),
                    trickplay = mapOf("m$n" to mapOf("320" to info))
                )
            }
            items.forEachIndexed { n, item ->
                val frame = assertNotNull(frames.resumeFrame(item), "frame for ${item.id}").asAndroidBitmap()
                assertEquals(info.width, frame.width)
                assertEquals(info.height, frame.height)
                val index = n * 7 + 3
                val expected = tileColor(index % info.tileWidth, index / info.tileWidth)
                val actual = frame.getPixel(info.width / 2, info.height / 2)
                assertTrue(
                    abs(Color.red(actual) - Color.red(expected)) < 12 &&
                        abs(Color.green(actual) - Color.green(expected)) < 12 &&
                        abs(Color.blue(actual) - Color.blue(expected)) < 12,
                    "tile $index of ${item.id}: expected #${Integer.toHexString(expected)}, got #${Integer.toHexString(actual)}"
                )
            }
            val held = frames.heldBytes()
            val tileBytes = info.width * info.height * 4
            println("CardFrames after 12 resumable cards: held=$held bytes (${held / 1024} KiB), requests=${requests.get()}")
            assertTrue(held <= 12 * tileBytes, "held $held bytes, more than 12 tiles of $tileBytes")
            // A whole decoded sheet alone would be 100 tiles' worth.
            assertTrue(held < info.width * info.tileWidth * info.height * info.tileHeight * 4)
            // A card asked again is served from memory, with no new download.
            val before = requests.get()
            assertNotNull(frames.cachedResumeFrame(items.last()))
            assertNotNull(frames.resumeFrame(items.last()))
            assertEquals(before, requests.get())
            frames.close()
        } finally {
            server.shutdown()
        }
    }

    /** F3b finding 5: cancelling scrolled-away cards drops them from the single-slot queue so visible cards aren't starved. */
    @Test
    fun cancelledOffScreenCardsDoNotStarveVisibleCardsInSingleSlotQueue() = runBlocking {
        val jpeg = sheetJpeg()
        val firstStarted = CountDownLatch(1)
        val releaseFirst = CountDownLatch(1)
        val offScreenHits = AtomicInteger()
        val server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.path.orEmpty()
                if (path.contains("/m0/")) {
                    firstStarted.countDown()
                    releaseFirst.await(5, TimeUnit.SECONDS)
                } else if (path.contains("/m1/") || path.contains("/m2/") || path.contains("/m3/") || path.contains("/m4/")) {
                    offScreenHits.incrementAndGet()
                }
                return MockResponse().setHeader("Content-Type", "image/jpeg").setBody(Buffer().write(jpeg))
            }
        }
        server.start()
        try {
            val account = Account(Server("srv", "Home", server.url("/").toString().trimEnd('/'), "10.11.0"), User("u1", "Viewer"), "token")
            val frames = CardFrames(createApiHttpClient(), account, settleMillis = 0) { ClientIdentity("Test TV", "dev-1") }
            val items = (0 until 6).map { n ->
                MediaItem(
                    id = "m$n",
                    name = "Film $n",
                    type = "Movie",
                    runTimeTicks = 72_000_000_000L,
                    userData = ItemUserData(playbackPositionTicks = (n + 1) * 10_000L * 10_000L),
                    trickplay = mapOf("m$n" to mapOf("320" to info))
                )
            }
            val firstJob = launch(Dispatchers.IO) { frames.resumeFrame(items[0]) }
            assertTrue(firstStarted.await(5, TimeUnit.SECONDS), "first download started and holds the slot")

            // Queue four cards behind the first, then cancel them (simulating scrolling past them).
            val offScreenJobs = (1..4).map { idx -> launch(Dispatchers.IO) { frames.resumeFrame(items[idx]) } }
            delay(100)
            offScreenJobs.forEach { it.cancel() }
            offScreenJobs.forEach { it.join() }

            // Now a visible card arrives; release the first download and verify none of the cancelled cards hit the server.
            val visible = async(Dispatchers.IO) { frames.resumeFrame(items[5]) }
            releaseFirst.countDown()
            assertNotNull(visible.await(), "visible card receives its frame")
            firstJob.join()
            assertEquals(0, offScreenHits.get(), "cancelled off-screen cards must not consume the download slot")
            frames.close()
        } finally {
            server.shutdown()
        }
    }

    /** F3b finding 7: non-default trickplay widths (640 px and 1080p) downsample and use RGB_565 so the 4 MB cache holds a full row. */
    @Test
    fun largeTrickplayTilesDownsampleAndFitInCardCacheWithoutThrashing() = runBlocking {
        val wideInfo = TrickplayInfo(640, 360, 4, 4, 16, 10_000)
        val wideJpeg = sheetJpeg(wideInfo)
        val hdInfo = TrickplayInfo(1920, 1080, 1, 1, 1, 10_000)
        val hdJpeg = sheetJpeg(hdInfo)
        val requests = AtomicInteger()
        val server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                requests.incrementAndGet()
                val body = if (request.path.orEmpty().contains("/1920/")) hdJpeg else wideJpeg
                return MockResponse().setHeader("Content-Type", "image/jpeg").setBody(Buffer().write(body))
            }
        }
        server.start()
        try {
            val account = Account(Server("srv", "Home", server.url("/").toString().trimEnd('/'), "10.11.0"), User("u1", "Viewer"), "token")
            val frames = CardFrames(createApiHttpClient(), account, settleMillis = 0) { ClientIdentity("Test TV", "dev-1") }
            val wideItems = (0 until 12).map { n ->
                MediaItem(
                    id = "w$n",
                    name = "Wide $n",
                    type = "Movie",
                    runTimeTicks = 72_000_000_000L,
                    userData = ItemUserData(playbackPositionTicks = (n + 1) * 10_000L * 10_000L),
                    trickplay = mapOf("w$n" to mapOf("640" to wideInfo))
                )
            }
            wideItems.forEach { item ->
                val bmp = assertNotNull(frames.resumeFrame(item)).asAndroidBitmap()
                assertTrue(bmp.width <= 480, "640 px tile should be downsampled, got ${bmp.width}x${bmp.height}")
                assertEquals(Bitmap.Config.RGB_565, bmp.config)
            }
            // All 12 tiles must stay cached simultaneously (before the fix, 640x360 ARGB_8888 fit only 4 tiles).
            val before = requests.get()
            assertNotNull(frames.cachedResumeFrame(wideItems.first()), "first 640 px card must still be cached after 12 cards")
            assertEquals(before, requests.get())

            // Even a 1920x1080 trickplay tile fits cleanly in the 4 MB cache instead of being evicted on insert.
            val hdItem = MediaItem(
                id = "hd1",
                name = "HD",
                type = "Movie",
                runTimeTicks = 72_000_000_000L,
                userData = ItemUserData(playbackPositionTicks = 10_000L * 10_000L),
                trickplay = mapOf("hd1" to mapOf("1920" to hdInfo))
            )
            val hdBmp = assertNotNull(frames.resumeFrame(hdItem)).asAndroidBitmap()
            assertTrue(hdBmp.width <= 480, "1920 px tile should be downsampled, got ${hdBmp.width}x${hdBmp.height}")
            assertNotNull(frames.cachedResumeFrame(hdItem), "1920 px tile must stay cached")
            frames.close()
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun oversizedFixedLengthAndChunkedSheetsAreRejectedBeforeDecode() = runBlocking {
        MockWebServer().use { server ->
            server.start()
            createApiHttpClient().use { http ->
                val url = server.url("/sheet").toString()
                val limit = 192 * 1024
                server.enqueue(MockResponse().setBody(Buffer().write(ByteArray(limit + 1))))
                server.enqueue(MockResponse().setChunkedBody(Buffer().write(ByteArray(limit + 1)), 63))
                server.enqueue(MockResponse().setChunkedBody(Buffer().write(ByteArray(limit) { 42 }), 63))
                repeat(2) {
                    assertNull(http.prepareGet(url).execute { it.boundedTrickplayBytes(limit) })
                }
                val exact = assertNotNull(http.prepareGet(url).execute { it.boundedTrickplayBytes(limit) })
                assertEquals(limit, exact.size)
                assertTrue(exact.chunkCount > 1, "decoder receives the original bounded chunks")
                assertTrue(exact.open().use { it.readBytes() }.contentEquals(ByteArray(limit) { 42 }))
            }
        }
    }

    @Test
    fun cardAndSeekCachesRejectAnOversizedDecodableSheet() = runBlocking<Unit> {
        MockWebServer().use { server ->
            server.start()
            val item = frameItem()
            val target = assertNotNull(resumeTrickplayTarget(item))
            val account = Account(Server("srv", "Home", server.url("/").toString().trimEnd('/'), "10.11.0"), User("u1", "Viewer"), "token")
            val jpeg = sheetJpeg()
            val oversized = jpeg.copyOf(MAX_TRICKPLAY_SHEET_BYTES + 1)
            val identity = ClientIdentity("Test TV", "dev-1")
            repeat(2) {
                server.enqueue(MockResponse().setBody(Buffer().write(oversized)))
                server.enqueue(MockResponse().setBody(Buffer().write(jpeg)))
            }
            createApiHttpClient().use { http ->
                val cards = CardFrames(http, account) { identity }
                val seeks = TrickplayCache(http, account, identity, item.id)
                try {
                    assertNull(cards.resumeFrame(item))
                    assertNotNull(cards.resumeFrame(item))
                    assertNull(seeks.thumbnail(target.sourceId, target.tile))
                    val preview = assertNotNull(seeks.thumbnail(target.sourceId, target.tile))
                    assertEquals(Bitmap.Config.RGB_565, preview.config)
                } finally {
                    cards.close()
                    seeks.close()
                }
            }
        }
    }

    @Test
    fun sameKeyCanReplaceACancellingDeferredAndAnActiveWaiterGetsAMiss() = runBlocking {
        val cancelling = CompletableDeferred<Unit>()
        val finishCancellation = CompletableDeferred<Unit>()
        val identifications = AtomicInteger()
        MockWebServer().use { server ->
            server.start()
            server.enqueue(MockResponse().setBody(Buffer().write(sheetJpeg())))
            val account = Account(Server("srv", "Home", server.url("/").toString().trimEnd('/'), "10.11.0"), User("u1", "Viewer"), "token")
            createApiHttpClient().use { http ->
                val frames = CardFrames(http, account) {
                    if (identifications.incrementAndGet() == 1) {
                        currentCoroutineContext().cancel(CancellationException("download was cancelled"))
                        withContext(NonCancellable) {
                            cancelling.complete(Unit)
                            finishCancellation.await()
                        }
                    }
                    ClientIdentity("Test TV", "dev-1")
                }
                val item = frameItem()
                val first = async { frames.resumeFrame(item) }
                try {
                    withTimeout(5_000) { cancelling.await() }
                    val second = async(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) { frames.resumeFrame(item) }
                    finishCancellation.complete(Unit)
                    assertNull(withTimeout(5_000) { first.await() })
                    assertNotNull(withTimeout(5_000) { second.await() })
                    frames.close()
                    assertNull(frames.resumeFrame(item))
                    assertEquals(1, server.requestCount)
                } finally {
                    finishCancellation.complete(Unit)
                    frames.close()
                }
            }
        }
    }

    @Test
    fun sameCardRequestsANewFrameWhenItsPositionMovesToAnotherTile() {
        val initial = frameItem()
        val item = mutableStateOf(initial)
        val requested = java.util.concurrent.CopyOnWriteArrayList<Long>()
        val bitmap = Bitmap.createBitmap(2, 2, Bitmap.Config.RGB_565).asImageBitmap()
        val frames = object : CardFrameSource {
            override suspend fun resumeFrame(item: MediaItem): ImageBitmap {
                requested.add(item.userData.playbackPositionTicks)
                return bitmap
            }
        }
        compose.setContent {
            CompositionLocalProvider(LocalCardFrames provides frames) {
                Box { ResumeFrameOverlay(item.value) }
            }
        }
        compose.waitUntil { requested.size == 1 }
        val moved = initial.copy(userData = initial.userData.copy(playbackPositionTicks = 30_000 * 10_000L))
        assertTrue(resumeTrickplayTarget(initial)?.tile != resumeTrickplayTarget(moved)?.tile)
        compose.runOnIdle { item.value = moved }
        compose.waitForIdle()
        assertEquals(listOf(initial.userData.playbackPositionTicks, moved.userData.playbackPositionTicks), requested.toList())
    }

    @Test
    fun wholeSheetFallbackOnlyCropsAlignedSampleBoundaries() {
        val odd = TrickplayInfo(640, 361, 2, 2, 4, 10_000)
        assertNull(decodeTrickplayFallback(sheetJpeg(odd), Rect(0, 361, 640, 722), 1280, 722, 2))
        val aligned = odd.copy(height = 360)
        val cropped = assertNotNull(decodeTrickplayFallback(sheetJpeg(aligned), Rect(640, 360, 1280, 720), 1280, 720, 2))
        try {
            assertEquals(320, cropped.width)
            assertEquals(180, cropped.height)
            assertEquals(Bitmap.Config.RGB_565, cropped.config)
            val middle = cropped.getPixel(160, 90)
            val expected = tileColor(1, 1)
            assertTrue(abs(Color.red(middle) - Color.red(expected)) < 10)
            assertTrue(abs(Color.green(middle) - Color.green(expected)) < 10)
        } finally {
            cropped.recycle()
        }
    }

    private fun frameItem() = MediaItem(
        id = "m1",
        name = "Film",
        type = "Movie",
        runTimeTicks = 72_000_000_000L,
        userData = ItemUserData(playbackPositionTicks = 10_000 * 10_000L),
        trickplay = mapOf("m1" to mapOf("320" to info))
    )
}
