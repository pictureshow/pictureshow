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
import java.net.ProtocolException
import okhttp3.Call

/** One picture is asked for once, however many cards show it: [UnreadablePictureInterceptor] says what a second request got. */
internal fun ComponentRegistry.Builder.addPictureLoading(calls: Call.Factory, diskCache: () -> DiskCache?) {
    add(OkHttpNetworkFetcherFactory(callFactory = { calls }, concurrentRequestStrategy = { DeDupeConcurrentRequestStrategy() }))
    add(UnreadablePictureInterceptor(diskCache, ::isUnreadablePicture))
}

/** Skia refuses bytes it can't read as an illegal argument; the other two are an empty answer and one that was cut short. */
private fun isUnreadablePicture(error: Throwable): Boolean = error is IllegalArgumentException || error is IllegalStateException || error is ProtocolException
