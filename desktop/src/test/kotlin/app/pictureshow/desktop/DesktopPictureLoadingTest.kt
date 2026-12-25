/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.desktop

import coil3.ImageLoader
import coil3.PlatformContext
import coil3.disk.DiskCache
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import com.sun.net.httpserver.HttpServer
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.net.InetSocketAddress
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicInteger
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okio.Path.Companion.toOkioPath

class DesktopPictureLoadingTest {
    /** Jellyfin answers a second request with the file it is still writing. Kept like that, the poster would stay blank. */
    @Test fun aPictureThatCantBeReadIsAskedForOnceMore() {
        val picture = ByteArrayOutputStream().also { ImageIO.write(BufferedImage(20, 30, BufferedImage.TYPE_INT_RGB), "png", it) }.toByteArray()
        for (broken in listOf(ByteArray(0), picture.copyOf(24), ByteArray(picture.size))) {
            val asked = AtomicInteger()
            val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
            server.createContext("/") { call ->
                val body = if (asked.incrementAndGet() == 1) broken else picture
                call.responseHeaders.add("Content-Type", "image/png")
                call.sendResponseHeaders(200, if (body.isEmpty()) -1 else body.size.toLong())
                call.responseBody.use { it.write(body) }
            }
            server.start()
            val cache = DiskCache.Builder().directory(Files.createTempDirectory("pictures").toOkioPath()).build()
            try {
                val loader = ImageLoader.Builder(PlatformContext.INSTANCE).diskCache(cache).components { addPictureLoading(OkHttpClient()) { cache } }.build()
                val result = runBlocking { loader.execute(ImageRequest.Builder(PlatformContext.INSTANCE).data("http://127.0.0.1:${server.address.port}/poster").build()) }
                assertTrue(result is SuccessResult, "${broken.size} bytes first: $result")
                assertEquals(2, asked.get())
            } finally { server.stop(0); cache.shutdown() }
        }
    }
}
