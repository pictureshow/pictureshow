/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
import type { ArtRef } from "./catalog-presentation";
import type { MusicItem } from "./music-catalog";
import { artworkWithheld } from "./parity";

export function musicPhotoArtistsFromIds(
    albumArtistId?: string | null,
    artistId?: string | null,
): string[] {
    const ids: string[] = [];
    for (const candidate of [albumArtistId, artistId]) {
        if (candidate && candidate.trim().length > 0 && !ids.includes(candidate)) {
            ids.push(candidate);
        }
    }
    return ids;
}

export function musicPhotoArtists(item: MusicItem): string[] {
    switch (item.Type) {
        case "MusicArtist":
            return [item.Id];
        case "Audio":
            return musicPhotoArtistsFromIds(
                item.AlbumArtists?.[0]?.Id,
                item.ArtistItems?.[0]?.Id,
            );
        case "MusicAlbum":
            return musicPhotoArtistsFromIds(item.AlbumArtists?.[0]?.Id, null);
        default:
            return [];
    }
}

export function artistPhoto(artist: MusicItem): ArtRef | null {
    if (artist.Type !== "MusicArtist" || artworkWithheld(artist)) return null;
    const tag = artist.BackdropImageTags?.[0];
    return tag && tag.trim().length > 0
        ? { itemId: artist.Id, type: "Backdrop", tag }
        : null;
}
