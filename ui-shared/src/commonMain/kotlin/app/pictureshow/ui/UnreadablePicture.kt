package app.pictureshow.ui

import coil3.disk.DiskCache
import coil3.intercept.Interceptor
import coil3.request.ErrorResult
import coil3.request.ImageResult
import kotlinx.coroutines.delay

/**
 * Jellyfin scales a picture the first time a size of it is asked for, and answers whoever asks for the same one meanwhile
 * with the file it is still writing: empty or cut short. Kept as it came, it would fail on this device for good. So a
 * picture that is [unreadable], unlike a server that couldn't be reached or has none, is thrown away and asked for once more.
 */
class UnreadablePictureInterceptor(private val diskCache: () -> DiskCache?, private val unreadable: (Throwable) -> Boolean) : Interceptor {
    override suspend fun intercept(chain: Interceptor.Chain): ImageResult {
        val first = chain.proceed()
        val address = chain.request.data.toString()
        if (first !is ErrorResult || !address.startsWith("http") || !unreadable(first.throwable)) return first
        diskCache()?.remove(chain.request.diskCacheKey ?: address)
        delay(UNREADABLE_PICTURE_WAIT_MS)
        return chain.proceed()
    }
}

/** Long enough for the server to have finished the file. */
private const val UNREADABLE_PICTURE_WAIT_MS = 700L
