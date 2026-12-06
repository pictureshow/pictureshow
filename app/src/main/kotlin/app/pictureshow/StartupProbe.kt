/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import android.os.Build
import android.os.Process
import android.os.SystemClock
import android.util.Log

/**
 * Cold-start timeline, silent unless a device turns it on: `adb shell setprop log.tag.PsStartup DEBUG`, then restart
 * the app. Each mark logs its milliseconds since the process started, so a release build on a real TV shows where
 * startup time goes (accounts, route, each Home read, first rows on screen, first focus, poster decodes) without a
 * debug build or a profiler. Off, a mark costs one boolean read.
 */
internal object StartupProbe {
    const val TAG = "PsStartup"
    val enabled: Boolean = runCatching { Log.isLoggable(TAG, Log.DEBUG) }.getOrDefault(false)

    // Read only when the probe is on, so plain JVM tests (Android stubs that throw) never touch it.
    private val origin: Long by lazy {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) Process.getStartUptimeMillis() else SystemClock.uptimeMillis()
    }
    private val once = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()

    fun mark(event: String) {
        if (enabled) Log.d(TAG, "$event +${SystemClock.uptimeMillis() - origin}ms")
    }

    /** Logs [event] the first time only (per process). */
    fun first(event: String) {
        if (enabled && once.add(event)) mark(event)
    }
}

/** With the probe on, every image request logs its start and its end: kind (Primary, Backdrop, Logo...), source and size. */
internal fun probeImageLoader() {
    val count = java.util.concurrent.atomic.AtomicInteger()
    fun kind(request: coil3.request.ImageRequest) =
        Regex("/Images/([A-Za-z]+)").find(request.data.toString())?.groupValues?.get(1) ?: "other"
    coil3.SingletonImageLoader.setSafe { ctx ->
        coil3.ImageLoader.Builder(ctx).eventListener(object : coil3.EventListener() {
            override fun onStart(request: coil3.request.ImageRequest) {
                StartupProbe.mark("img:start ${kind(request)}")
            }

            override fun onSuccess(request: coil3.request.ImageRequest, result: coil3.request.SuccessResult) {
                StartupProbe.mark(
                    "img:ok#${count.incrementAndGet()} ${kind(request)} ${result.dataSource} ${result.image.width}x${result.image.height}"
                )
            }

            override fun onError(request: coil3.request.ImageRequest, result: coil3.request.ErrorResult) {
                StartupProbe.mark("img:error ${kind(request)} ${result.throwable.javaClass.simpleName}")
            }
        }).build()
    }
}
