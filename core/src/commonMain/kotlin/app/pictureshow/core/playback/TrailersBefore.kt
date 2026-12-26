/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.core.playback

import app.pictureshow.core.Account
import app.pictureshow.core.CatalogClient
import app.pictureshow.core.ClientIdentity
import app.pictureshow.core.ClientResult
import app.pictureshow.core.ItemPage
import app.pictureshow.core.MediaItem
import io.ktor.client.HttpClient
import io.ktor.http.encodeURLPathPart

/**
 * PLAY-36: whether trailers may stand before this play. Only a film, and only from its start: whoever resumes it, watches
 * with others, casts it or plays the downloaded copy wants the film.
 */
fun trailersMayPlay(
    film: MediaItem,
    startMs: Long,
    wanted: Boolean,
    grouped: Boolean = false,
    casting: Boolean = false,
    downloaded: Boolean = false
): Boolean = wanted && film.type == "Movie" && startMs <= 0 && !grouped && !casting && !downloaded

/** What the server wants shown before a film: nothing on most, a plugin adds them. No answer is nothing. */
class TrailersClient(http: HttpClient, identity: ClientIdentity) {
    private val catalog = CatalogClient(http, identity)

    suspend fun before(account: Account, film: MediaItem): List<MediaItem> =
        when (val answer = catalog.request<ItemPage>(account, "Items/${film.id.encodeURLPathPart()}/Intros")) {
            is ClientResult.Success -> answer.value.items.filter { it.id != film.id }
            is ClientResult.Failure -> emptyList()
        }
}

/**
 * PLAY-36: when the film stops waiting for a trailer: it hasn't begun within four seconds, or has stood still for eight.
 * One for each trailer; [givesWay] is asked again and again with where the trailer is, or null while it has no picture.
 */
class TrailerPatience(startedAtMs: Long) {
    private var movedAt = startedAtMs
    private var last = 0L
    private var begun = false

    fun givesWay(nowMs: Long, positionMs: Long?, paused: Boolean): Boolean {
        // Forward or back: a trailer the viewer rewinds isn't standing still.
        if (positionMs != null && positionMs != last) {
            last = positionMs
            begun = true
            movedAt = nowMs
        }
        // The viewer's own pause may last as long as it likes.
        if (paused) movedAt = nowMs
        return nowMs - movedAt > if (begun) STANDS_STILL_MS else TO_BEGIN_MS
    }

    private companion object {
        const val TO_BEGIN_MS = 4_000L
        const val STANDS_STILL_MS = 8_000L
    }
}
