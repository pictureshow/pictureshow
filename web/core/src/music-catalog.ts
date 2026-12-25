/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
import type { Item } from "./index";
import { tr } from "./words";

export type MusicSection =
    | "ALBUMS"
    | "ALBUM_ARTISTS"
    | "ARTISTS"
    | "SONGS"
    | "GENRES"
    | "PLAYLISTS"
    | "FAVORITES";

export const MUSIC_SECTION_TITLES: Record<MusicSection, string> = {
    get ALBUMS() {
        return tr("Albums");
    },
    get ALBUM_ARTISTS() {
        // For translators: the artists albums are filed under, unlike "Artists", which also has guests on a song.
        return tr("Album artists");
    },
    get ARTISTS() {
        return tr("Artists");
    },
    get SONGS() {
        return tr("Songs");
    },
    get GENRES() {
        return tr("Genres");
    },
    get PLAYLISTS() {
        return tr("Playlists");
    },
    get FAVORITES() {
        return tr("Favorites");
    },
};

export type ArtistRole = "ALBUM_ARTIST" | "ARTIST";

export type MusicRequest = {
    path: string;
    parameters: Record<string, string>;
};

export type MusicNamedItem = { Id?: string; Name?: string };

export type MusicItem = Item & {
    SortName?: string | null;
    LocationType?: string | null;
    Album?: string | null;
    AlbumId?: string | null;
    AlbumPrimaryImageTag?: string | null;
    AlbumArtist?: string | null;
    AlbumArtists?: MusicNamedItem[];
    ArtistItems?: MusicNamedItem[];
    BackdropImageTags?: string[];
    LockData?: boolean | null;
};

export const MUSIC_PAGE = 60;
const MUSIC_CARD_FIELDS =
    "PrimaryImageAspectRatio,ProductionYear,Genres,ChildCount,RecursiveItemCount,SortName";
const MUSIC_TRACK_REQUEST_FIELDS = `${MUSIC_CARD_FIELDS},ParentId,MediaSources`;
export const TRACK_ORDER = "ParentIndexNumber,IndexNumber,SortName";
export const MUSIC_RANDOM_LIMIT = 200;
export const MUSIC_QUEUE_LIMIT = 2000;
export const MUSIC_ID_BATCH = 100;
export const MUSIC_RECENTLY_PLAYED_SHELF = 20;
export const MUSIC_RECENTLY_PLAYED_READ = 200;

function paged(start: number, limit: number): Record<string, string> {
    return {
        startIndex: String(Math.max(0, start)),
        limit: String(Math.max(1, Math.min(200, limit))),
        enableTotalRecordCount: "true",
    };
}

function sorted(sortBy: string, descending: boolean): Record<string, string> {
    return {
        sortBy,
        sortOrder: descending ? "Descending" : "Ascending",
    };
}

export function musicSectionRequest(
    section: MusicSection,
    library: string,
    sortBy = "SortName",
    descending = false,
    start = 0,
    limit = MUSIC_PAGE,
): MusicRequest {
    const common: Record<string, string> = {
        ...paged(start, limit),
        ...sorted(sortBy, descending),
        fields: MUSIC_CARD_FIELDS,
    };
    const items = (type: string, extra: Record<string, string> = {}): MusicRequest => ({
        path: "Items",
        parameters: {
            ...common,
            parentId: library,
            recursive: "true",
            includeItemTypes: type,
            ...extra,
        },
    });
    switch (section) {
        case "ALBUMS":
            return items("MusicAlbum");
        case "ALBUM_ARTISTS":
            return {
                path: "Artists/AlbumArtists",
                parameters: { ...common, parentId: library },
            };
        case "ARTISTS":
            return {
                path: "Artists",
                parameters: { ...common, parentId: library },
            };
        case "SONGS":
            return items("Audio", { fields: MUSIC_TRACK_REQUEST_FIELDS });
        case "GENRES":
            return {
                path: "Genres",
                parameters: { ...common, parentId: library },
            };
        case "PLAYLISTS":
            return {
                path: "Items",
                parameters: {
                    ...common,
                    recursive: "true",
                    includeItemTypes: "Playlist",
                    mediaTypes: "Audio",
                },
            };
        case "FAVORITES":
            return items("MusicAlbum,Audio", {
                filters: "IsFavorite",
                fields: MUSIC_TRACK_REQUEST_FIELDS,
            });
    }
}

export function musicFavoriteArtistsRequest(
    library: string,
    start = 0,
    limit = MUSIC_PAGE,
): MusicRequest {
    return {
        path: "Artists",
        parameters: {
            ...paged(start, limit),
            ...sorted("SortName", false),
            parentId: library,
            isFavorite: "true",
            fields: MUSIC_CARD_FIELDS,
        },
    };
}

export function musicRecentlyAddedRequest(
    library: string,
    limit = 20,
): MusicRequest {
    return {
        path: "Items",
        parameters: {
            ...paged(0, limit),
            ...sorted("DateCreated", true),
            parentId: library,
            recursive: "true",
            includeItemTypes: "MusicAlbum",
            fields: MUSIC_CARD_FIELDS,
        },
    };
}

export function musicRecentlyPlayedRequest(
    library: string,
    limit = MUSIC_RECENTLY_PLAYED_READ,
): MusicRequest {
    return {
        path: "Items",
        parameters: {
            ...paged(0, limit),
            ...sorted("DatePlayed", true),
            parentId: library,
            recursive: "true",
            includeItemTypes: "MusicAlbum,Audio",
            filters: "IsPlayed",
            fields: MUSIC_TRACK_REQUEST_FIELDS,
        },
    };
}

export function musicRecentlyReleasedRequest(
    library: string,
    limit = 20,
): MusicRequest {
    return {
        path: "Items",
        parameters: {
            ...paged(0, limit),
            ...sorted("PremiereDate", true),
            parentId: library,
            recursive: "true",
            includeItemTypes: "MusicAlbum",
            fields: MUSIC_CARD_FIELDS,
        },
    };
}

export function musicPlayedSongsRequest(
    library: string,
    limit = 100,
): MusicRequest {
    return {
        path: "Items",
        parameters: {
            ...paged(0, limit),
            ...sorted("PlayCount,DatePlayed", true),
            parentId: library,
            recursive: "true",
            includeItemTypes: "Audio",
            filters: "IsPlayed",
            fields: MUSIC_TRACK_REQUEST_FIELDS,
        },
    };
}

export function musicItemsByIdsRequest(ids: string[]): MusicRequest {
    const clean = [...new Set(ids.filter((id) => id.trim().length > 0))].slice(
        0,
        MUSIC_ID_BATCH,
    );
    return {
        path: "Items",
        parameters: {
            ids: clean.join(","),
            limit: String(Math.max(1, Math.min(MUSIC_ID_BATCH, ids.length))),
            fields: MUSIC_CARD_FIELDS,
        },
    };
}

export function musicAlbumTracksRequest(
    album: string,
    start = 0,
    limit = 200,
): MusicRequest {
    return {
        path: "Items",
        parameters: {
            ...paged(start, limit),
            ...sorted(TRACK_ORDER, false),
            parentId: album,
            recursive: "true",
            includeItemTypes: "Audio",
            fields: MUSIC_TRACK_REQUEST_FIELDS,
        },
    };
}

export function musicArtistAlbumsRequest(
    artist: string,
    role: ArtistRole,
    library?: string | null,
    start = 0,
    limit = MUSIC_PAGE,
): MusicRequest {
    const parameters: Record<string, string> = {
        ...paged(start, limit),
        ...sorted("ProductionYear,SortName", true),
        [role === "ALBUM_ARTIST" ? "albumArtistIds" : "contributingArtistIds"]:
            artist,
        recursive: "true",
        includeItemTypes: "MusicAlbum",
        fields: MUSIC_CARD_FIELDS,
    };
    if (library != null) parameters.parentId = library;
    return { path: "Items", parameters };
}

export function musicArtistTracksRequest(
    artist: string,
    role: ArtistRole,
    library?: string | null,
    start = 0,
    limit = 200,
): MusicRequest {
    const parameters: Record<string, string> = {
        ...paged(start, limit),
        ...sorted(`Album,${TRACK_ORDER}`, false),
        [role === "ALBUM_ARTIST" ? "albumArtistIds" : "artistIds"]: artist,
        recursive: "true",
        includeItemTypes: "Audio",
        fields: MUSIC_TRACK_REQUEST_FIELDS,
    };
    if (library != null) parameters.parentId = library;
    return { path: "Items", parameters };
}

export function musicGenreAlbumsRequest(
    genre: string,
    library: string,
    start = 0,
    limit = MUSIC_PAGE,
): MusicRequest {
    return {
        path: "Items",
        parameters: {
            ...paged(start, limit),
            ...sorted("SortName", false),
            parentId: library,
            genreIds: genre,
            recursive: "true",
            includeItemTypes: "MusicAlbum",
            fields: MUSIC_CARD_FIELDS,
        },
    };
}

export function musicGenreTracksRequest(
    genre: string,
    library: string,
    start = 0,
    limit = 200,
): MusicRequest {
    return {
        path: "Items",
        parameters: {
            ...paged(start, limit),
            ...sorted(`Album,${TRACK_ORDER}`, false),
            parentId: library,
            genreIds: genre,
            recursive: "true",
            includeItemTypes: "Audio",
            fields: MUSIC_TRACK_REQUEST_FIELDS,
        },
    };
}

export function musicPlaylistItemsRequest(
    playlist: string,
    start = 0,
    limit = 200,
): MusicRequest {
    return {
        path: `Playlists/${playlist}/Items`,
        parameters: {
            ...paged(start, limit),
            fields: MUSIC_TRACK_REQUEST_FIELDS,
        },
    };
}

export function musicInstantMixRequest(item: string, limit = 100): MusicRequest {
    return {
        path: `Items/${item}/InstantMix`,
        parameters: {
            limit: String(Math.max(1, Math.min(200, limit))),
            fields: MUSIC_TRACK_REQUEST_FIELDS,
        },
    };
}

export function musicRandomSongsRequest(
    library: string,
    limit = MUSIC_RANDOM_LIMIT,
): MusicRequest {
    return {
        path: "Items",
        parameters: {
            ...paged(0, limit),
            parentId: library,
            recursive: "true",
            includeItemTypes: "Audio",
            sortBy: "Random",
            fields: MUSIC_TRACK_REQUEST_FIELDS,
        },
    };
}

export function musicIdBatches(
    ids: string[],
    size = MUSIC_ID_BATCH,
): string[][] {
    const out: string[][] = [];
    for (let i = 0; i < ids.length; i += size) {
        out.push(ids.slice(i, i + size));
    }
    return out;
}

function cmpStr(a: string, b: string): number {
    return a < b ? -1 : a > b ? 1 : 0;
}

export function orderTracks<T extends MusicItem>(tracks: T[]): T[] {
    return [...tracks].sort((a, b) => {
        const discA = a.ParentIndexNumber ?? 1;
        const discB = b.ParentIndexNumber ?? 1;
        if (discA !== discB) return discA - discB;
        const nullA = a.IndexNumber == null ? 1 : 0;
        const nullB = b.IndexNumber == null ? 1 : 0;
        if (nullA !== nullB) return nullA - nullB;
        const idxA = a.IndexNumber ?? 0;
        const idxB = b.IndexNumber ?? 0;
        if (idxA !== idxB) return idxA - idxB;
        const nameCmp = cmpStr(
            (a.SortName ?? a.Name ?? "").toLowerCase(),
            (b.SortName ?? b.Name ?? "").toLowerCase(),
        );
        if (nameCmp !== 0) return nameCmp;
        return cmpStr(a.Id, b.Id);
    });
}

export type MusicDisc = {
    disc: number | null;
    tracks: string[];
};

export function albumDiscs(tracks: MusicItem[]): MusicDisc[] {
    const ordered = orderTracks(tracks);
    if (!ordered.length) return [];
    const discs = new Map<number, string[]>();
    for (const track of ordered) {
        const disc = track.ParentIndexNumber ?? 1;
        const list = discs.get(disc) ?? [];
        list.push(track.Id);
        discs.set(disc, list);
    }
    if (discs.size < 2) {
        return [{ disc: null, tracks: ordered.map((t) => t.Id) }];
    }
    return [...discs.entries()].map(([disc, list]) => ({ disc, tracks: list }));
}

export function trackArtistLine(
    track: MusicItem,
    albumArtist?: string | null,
): string | null {
    const names = (track.ArtistItems ?? [])
        .map((a) => a.Name ?? "")
        .filter((n) => n.trim().length > 0);
    const line = names.length
        ? names.join(", ")
        : (track.AlbumArtist ?? "");
    return line.trim().length > 0 && line !== albumArtist ? line : null;
}

export function trackIsAvailable(track: MusicItem): boolean {
    return track.LocationType !== "Virtual";
}

export function albumArtistLine(album: MusicItem): string {
    const names = (album.AlbumArtists ?? [])
        .map((a) => a.Name ?? "")
        .filter((n) => n.trim().length > 0);
    return names.length ? names.join(", ") : (album.AlbumArtist ?? "");
}

export type MusicPageState = {
    ids: string[];
    offset: number;
    total: number;
    ended: boolean;
};

export function mergeMusicPage(
    state: MusicPageState,
    page: string[],
    total: number,
): MusicPageState {
    const offset = state.offset + page.length;
    return {
        ids: [...new Set([...state.ids, ...page])],
        offset,
        total,
        ended: page.length === 0 || offset >= total,
    };
}

export type MusicListState =
    | "LOADING"
    | "READY"
    | "EMPTY"
    | "INACCESSIBLE"
    | "FAILED"
    | "EXPIRED";

export type MusicErrorInfo = {
    kind: string;
    status?: number | null;
};

export function musicListState(
    loading: boolean,
    items: number,
    error?: MusicErrorInfo | null,
): MusicListState {
    if (items > 0) return "READY";
    if (error?.kind === "EXPIRED") return "EXPIRED";
    if (error?.status === 403 || error?.status === 404) return "INACCESSIBLE";
    if (error != null) return "FAILED";
    if (loading) return "LOADING";
    return "EMPTY";
}

export function playableTracks<T extends MusicItem>(tracks: T[]): T[] {
    return tracks.filter(trackIsAvailable);
}

export function musicRecentlyPlayedShelf(
    played: MusicItem[],
    limit = MUSIC_RECENTLY_PLAYED_SHELF,
): MusicItem[] {
    const seen = new Set<string>();
    const groups = new Map<string, MusicItem[]>();
    for (const item of played) {
        if (seen.has(item.Id)) continue;
        seen.add(item.Id);
        let key: string;
        if (item.Type === "MusicAlbum") {
            key = item.Id;
        } else if (item.Type === "Audio") {
            const alb = item.AlbumId?.trim();
            key = alb ? alb : `song:${item.Id}`;
        } else {
            key = `item:${item.Id}`;
        }
        const list = groups.get(key) ?? [];
        list.push(item);
        groups.set(key, list);
    }
    const out: MusicItem[] = [];
    const cap = Math.max(0, limit);
    for (const group of groups.values()) {
        if (out.length >= cap) break;
        const album = group.find((i) => i.Type === "MusicAlbum");
        if (album) {
            out.push(album);
        } else if (group.length === 1) {
            out.push(group[0]);
        } else {
            const song = group[0];
            const tag = song.AlbumPrimaryImageTag?.trim();
            out.push({
                Id: song.AlbumId!.trim(),
                Name: song.Album?.trim() ? song.Album : song.Name,
                Type: "MusicAlbum",
                ImageTags: tag ? { Primary: tag } : {},
                AlbumArtist: song.AlbumArtist,
                AlbumArtists: song.AlbumArtists,
            });
        }
    }
    return out;
}
