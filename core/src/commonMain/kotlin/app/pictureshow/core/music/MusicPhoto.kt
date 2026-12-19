/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.core.music

import app.pictureshow.core.ImageRef
import app.pictureshow.core.MediaItem
import app.pictureshow.core.artworkWithheld

/**
 * MUS-12: whose photo stands behind [item], in the order to try them. An album is its album artist's. A song is its
 * album artist's too, so the page and the player show one picture, and its own artist's when that one has none, which
 * is what a compilation's songs need. Nobody else credited on an album speaks for the whole of it.
 */
fun musicPhotoArtists(item: MediaItem): List<String> = when (item.type) {
    "MusicArtist" -> listOf(item.id)
    "Audio" -> musicPhotoArtists(item.albumArtists.firstOrNull()?.id, item.artistItems.firstOrNull()?.id)
    "MusicAlbum" -> musicPhotoArtists(item.albumArtists.firstOrNull()?.id, null)
    else -> emptyList()
}

/** The same order from what a saved song carries. */
fun musicPhotoArtists(albumArtistId: String?, artistId: String?): List<String> =
    listOfNotNull(albumArtistId, artistId).filter(String::isNotBlank).distinct()

/** MUS-12: an artist's wide photo. Only a backdrop: a Thumb has the name printed on it, and a portrait can't fill a TV. */
fun artistPhoto(artist: MediaItem): ImageRef? {
    if (artist.type != "MusicArtist" || artworkWithheld(artist)) return null
    return artist.backdropImageTags.firstOrNull()?.takeIf(String::isNotBlank)?.let { ImageRef(artist.id, "Backdrop", it) }
}
