/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import coil3.disk.DiskCache
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * Coil's disk cache reads its whole journal under one lock the first time anything asks it for an entry. On the
 * projector that held the lock about 1.1 s of CPU while every card's image waited, because the first lookup landed
 * right when Home asked for its first art (~2.2 s after process start). Opening the cache once at start, off the main
 * thread, overlaps that read with the ~1.7 s before Home needs the images, so the first row doesn't stall on it.
 */
private const val WARMUP_KEY = "pictureshow-warmup"

/**
 * Looks up one entry so the cache reads its journal now. True when a cache was there and the lookup didn't throw.
 * Never throws: a missing cache or an unreadable journal is a no-op, because this runs during startup.
 */
internal fun warmImageDiskCache(diskCache: () -> DiskCache?): Boolean {
    StartupProbe.mark("img:disk-warm")
    try {
        val cache = diskCache() ?: return false
        // One lookup is enough to make the journal read happen; a null snapshot (a miss) still opened it.
        cache.openSnapshot(WARMUP_KEY)?.close()
        return true
    } catch (_: Exception) {
        return false
    } finally {
        StartupProbe.mark("img:disk-ready")
    }
}

/** Runs [warmImageDiskCache] on [scope] (never on the caller's thread) and returns its Job. */
internal fun startImageDiskCacheWarmup(
    scope: CoroutineScope,
    diskCache: () -> DiskCache?
): Job = scope.launch { warmImageDiskCache(diskCache) }
