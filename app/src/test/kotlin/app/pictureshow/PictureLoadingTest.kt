package app.pictureshow

import android.app.Application
import android.graphics.Bitmap
import androidx.test.core.app.ApplicationProvider
import coil3.ImageLoader
import coil3.disk.DiskCache
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.concurrent.TimeUnit
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okio.Buffer
import okio.Path.Companion.toOkioPath
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [28], application = Application::class)
class PictureLoadingTest {
    private val context = ApplicationProvider.getApplicationContext<Application>()
    private val jpeg = ByteArrayOutputStream().also { out ->
        val noise = java.util.Random(1)
        val pixels = IntArray(64 * 36) { noise.nextInt() or (255 shl 24) }
        Bitmap.createBitmap(pixels, 64, 36, Bitmap.Config.ARGB_8888).compress(Bitmap.CompressFormat.JPEG, 85, out)
    }.toByteArray()

    /** Six cards ask for one picture, answered with [answers], the last again and again: which were shown, requests, bytes kept. */
    private fun sixCards(name: String, vararg answers: ByteArray): Triple<List<Boolean>, Int, Int?> {
        var asked = 0
        val server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val body = answers[synchronized(server) { asked++ }.coerceAtMost(answers.lastIndex)]
                return MockResponse().setHeader("Content-Type", "image/jpeg").setBody(Buffer().write(body))
                    .setHeadersDelay(50, TimeUnit.MILLISECONDS)
            }
        }
        server.start()
        val disk = DiskCache.Builder().directory(File(context.cacheDir, name).toOkioPath()).maxSizeBytes(1L shl 20).build()
        val loader = ImageLoader.Builder(context).components { addPictureLoading(OkHttpClient()) }.memoryCache(null).diskCache(disk).build()
        val address = server.url("/Items/a/Images/Primary").toString()
        val request = ImageRequest.Builder(context).data(address).build()
        val shown = runBlocking { List(6) { async(Dispatchers.Default) { loader.execute(request) is SuccessResult } }.awaitAll() }
        server.shutdown()
        return Triple(shown, asked, disk.openSnapshot(address)?.use { it.data.toFile().length().toInt() })
    }

    private val all = List(6) { true }
    private fun cut(percent: Int) = jpeg.copyOf(jpeg.size * percent / 100)

    @Test fun onePictureOnSeveralCardsIsAskedForOnce() = assertEquals(Triple(all, 1, jpeg.size), sixCards("once", jpeg))

    @Test fun anEmptyOrCutPictureIsAskedForAgain() {
        assertEquals(Triple(all, 2, jpeg.size), sixCards("empty", ByteArray(0), jpeg))
        assertEquals(Triple(all, 2, jpeg.size), sixCards("cut", cut(60), jpeg))
    }

    @Test fun aPictureThatNeverComesWholeIsNotKept() {
        val answers = (30..95 step 5).map { cut(it) }.toTypedArray()
        assertNull(sixCards("never", *answers).third)
    }

    @Test fun theSameAnswerTwiceIsWhole() {
        val more = jpeg + byteArrayOf(1, 2, 3)
        assertEquals(Triple(all, 2, more.size), sixCards("more", more))
    }
}
