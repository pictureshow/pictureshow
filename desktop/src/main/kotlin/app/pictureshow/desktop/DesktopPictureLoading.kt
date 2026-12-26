/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
@file:OptIn(ExperimentalCoilApi::class)

package app.pictureshow.desktop

import app.pictureshow.ui.UnreadablePictureInterceptor
import coil3.ComponentRegistry
import coil3.annotation.ExperimentalCoilApi
import coil3.disk.DiskCache
import coil3.network.DeDupeConcurrentRequestStrategy
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import java.io.File
import java.net.ProtocolException
import okhttp3.Call
import okio.Path.Companion.toOkioPath

/** One picture is asked for once, however many cards show it: [UnreadablePictureInterceptor] says what a second request got. */
internal fun ComponentRegistry.Builder.addPictureLoading(calls: Call.Factory, diskCache: () -> DiskCache?) {
    add(OkHttpNetworkFetcherFactory(callFactory = { calls }, concurrentRequestStrategy = { DeDupeConcurrentRequestStrategy() }))
    add(UnreadablePictureInterceptor(diskCache, ::isUnreadablePicture))
}

/**
 * Pictures seen before, so that Home has its covers while the server is away. Coil's own place is the system's temporary folder, which
 * Linux empties at each start and the others tidy up, and where other people on this computer can look.
 */
internal fun pictureDiskCache(directory: File): DiskCache = DiskCache.Builder().directory(File(directory, "pictures").toOkioPath()).build()

/** Skia refuses bytes it can't read as an illegal argument; the other two are an empty answer and one that was cut short. */
private fun isUnreadablePicture(error: Throwable): Boolean = error is IllegalArgumentException || error is IllegalStateException || error is ProtocolException
