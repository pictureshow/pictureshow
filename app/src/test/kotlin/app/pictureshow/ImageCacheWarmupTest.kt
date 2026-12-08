/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import coil3.disk.DiskCache
import java.lang.reflect.Proxy
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Coil's disk cache reads its whole journal under one lock the first time anything asks it for an entry. On the
 * projector that took about 1.1 s of CPU while every card's image waited on the lock (leg 206, cold.pftrace), so
 * the app opens the cache once at start, off the main thread, before Home asks for art.
 */
class ImageCacheWarmupTest {
    private fun fakeCache(onOpen: (String) -> Unit): DiskCache =
        Proxy.newProxyInstance(DiskCache::class.java.classLoader, arrayOf(DiskCache::class.java)) { _, method, args ->
            when (method.name) {
                "openSnapshot" -> {
                    onOpen(args[0] as String)
                    null
                }
                "toString" -> "fake disk cache"
                "hashCode" -> 0
                "equals" -> false
                else -> throw UnsupportedOperationException(method.name)
            }
        } as DiskCache

    @Test fun warmingOpensTheDiskCacheOnce() {
        val keys = mutableListOf<String>()
        assertTrue(warmImageDiskCache { fakeCache { keys += it } })
        assertEquals(1, keys.size, "One lookup is enough to make the cache read its journal")
        assertTrue(keys.single().isNotBlank())
    }

    @Test fun noDiskCacheIsNotAnError() {
        assertFalse(warmImageDiskCache { null })
    }

    @Test fun aFailingCacheNeverCrashesStartup() {
        assertFalse(warmImageDiskCache { fakeCache { throw java.io.IOException("journal unreadable") } })
        assertFalse(warmImageDiskCache { throw IllegalStateException("no image loader") })
    }
}
