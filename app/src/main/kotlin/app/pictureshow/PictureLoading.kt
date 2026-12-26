@file:OptIn(ExperimentalCoilApi::class)

package app.pictureshow

import android.content.Context
import app.pictureshow.core.isWholePicture
import coil3.ComponentRegistry
import coil3.annotation.ExperimentalCoilApi
import coil3.disk.DiskCache
import coil3.network.CacheStrategy
import coil3.network.DeDupeConcurrentRequestStrategy
import coil3.network.NetworkRequest
import coil3.network.NetworkResponse
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import coil3.request.Options
import java.io.IOException
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Path.Companion.toOkioPath

/** APP-11: one address is asked for once at a time, however many cards show it, and only a whole picture is kept. */
internal fun ComponentRegistry.Builder.addPictureLoading(client: OkHttpClient) {
    val whole = client.newBuilder().addInterceptor(WholePictureInterceptor()).build()
    add(
        OkHttpNetworkFetcherFactory(
            callFactory = { whole },
            cacheStrategy = { WholePicturesOnly },
            concurrentRequestStrategy = { DeDupeConcurrentRequestStrategy() }
        )
    )
}

/** The cache builds until 0.3.0-rc80 wrote can hold unfinished pictures for good, so it is left behind. */
internal fun pictureCache(context: Context): DiskCache {
    context.cacheDir.resolve("coil3_disk_cache").deleteRecursively()
    return DiskCache.Builder().directory(context.cacheDir.resolve("pictures").toOkioPath()).build()
}

private const val UNFINISHED = "X-Pictureshow-Unfinished"

/** Long enough for the server to have finished the file. */
private const val UNFINISHED_PICTURE_WAIT_MS = 700L

private class WholePictureInterceptor : Interceptor {
    /** The answer and all its bytes; null for one that broke off. */
    private fun Interceptor.Chain.ask(): Pair<Response, ByteArray?> {
        val response = proceed(request())
        if (!response.isSuccessful) return response to null
        val bytes = try {
            response.body.bytes()
        } catch (_: IOException) {
            null
        }
        return response to bytes
    }

    override fun intercept(chain: Interceptor.Chain): Response {
        val (first, bytes) = chain.ask()
        if (!first.isSuccessful) return first
        if (bytes != null && isWholePicture(bytes)) return first.with(bytes)
        Thread.sleep(UNFINISHED_PICTURE_WAIT_MS)
        val (second, again) = chain.ask()
        return when {
            !second.isSuccessful -> second
            // Not shown: the picture stays away.
            again == null -> throw IOException("The picture broke off twice")
            isWholePicture(again) || again.isNotEmpty() && bytes.contentEquals(again) -> second.with(again)
            else -> second.with(again).newBuilder().header(UNFINISHED, "1").build()
        }
    }

    private fun Response.with(bytes: ByteArray): Response = newBuilder().body(bytes.toResponseBody(body.contentType())).build()
}

/** Coil's own rule, but for a picture that never came whole: it is drawn and not kept. */
private object WholePicturesOnly : CacheStrategy {
    override suspend fun read(cacheResponse: NetworkResponse, networkRequest: NetworkRequest, options: Options) =
        CacheStrategy.DEFAULT.read(cacheResponse, networkRequest, options)

    override suspend fun write(
        cacheResponse: NetworkResponse?,
        networkRequest: NetworkRequest,
        networkResponse: NetworkResponse,
        options: Options
    ) = if (networkResponse.headers[UNFINISHED] != null) {
        CacheStrategy.WriteResult.DISABLED
    } else {
        CacheStrategy.DEFAULT.write(cacheResponse, networkRequest, networkResponse, options)
    }
}
