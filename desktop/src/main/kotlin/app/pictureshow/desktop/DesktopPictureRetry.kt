/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.desktop

import java.io.IOException
import okhttp3.Interceptor
import okhttp3.Response

private val PAUSES = longArrayOf(400, 1_500)

/** A busy server drops a picture now and then. Without another try its place stays empty until the page is opened again. */
internal val pictureRetry = Interceptor { chain ->
    var failed = 0
    var answer: Response? = null
    while (answer == null) {
        val pause = PAUSES.getOrNull(failed)
        try {
            val now = chain.proceed(chain.request())
            if (pause == null || now.code !in setOf(429, 500, 502, 503, 504)) answer = now else now.close()
        } catch (e: IOException) {
            if (pause == null || chain.call().isCanceled()) throw e
        }
        if (answer == null) {
            try { Thread.sleep(pause ?: 0) } catch (_: InterruptedException) { throw IOException("Stopped") }
            if (chain.call().isCanceled()) throw IOException("Canceled")
            failed++
        }
    }
    answer
}
