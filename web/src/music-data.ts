/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
import { ClientError, encode, tr, type Jellyfin } from "@pictureshow/core";
import {
    MUSIC_QUEUE_LIMIT,
    mergeMusicPage,
    musicAlbumTracksRequest,
    musicArtistTracksRequest,
    musicGenreTracksRequest,
    musicIdBatches,
    musicInstantMixRequest,
    musicItemsByIdsRequest,
    musicPlayedSongsRequest,
    musicPlaylistItemsRequest,
    musicRecentlyAddedRequest,
    musicRecentlyPlayedRequest,
    musicRecentlyPlayedShelf,
    musicRecentlyReleasedRequest,
    musicSectionRequest,
    orderTracks,
    playableTracks,
    type ArtistRole,
    type MusicItem,
    type MusicPageState,
    type MusicRequest,
    type MusicSection,
} from "../core/src/music-catalog";
import {
    musicLetterRequest,
    musicLetterStarts,
    type MusicFilter,
} from "../core/src/music-browse";
import { artistPhoto, musicPhotoArtists } from "../core/src/music-photo";
import {
    musicInstantMixSeed,
    musicMostPlayedAlbumIds,
    musicMostPlayedArtistIds,
    type PersonalDiscoveryItem,
} from "../core/src/personal-discovery";
import {
    createPlaylistBody,
    renamePlaylistBody,
    reducePlaylistEdit,
    type PlaylistEditState,
} from "../core/src/music-playlists";
import { JUMP_LETTERS } from "./library-browse";

export type PlaylistTrack = MusicItem & { PlaylistItemId?: string };
type MusicPage = { Items: PlaylistTrack[]; TotalRecordCount: number };

export async function musicPage(
    client: Jellyfin,
    request: MusicRequest,
): Promise<MusicPage> {
    const query = new URLSearchParams(request.parameters);
    const result = await client.catalog<MusicPage>(request.path + "?" + query);
    if (!Array.isArray(result?.Items))
        throw new ClientError(
            "INVALID_RESPONSE",
            tr("Couldn't read the music list."),
        );
    return {
        Items: result.Items,
        TotalRecordCount: result.TotalRecordCount ?? result.Items.length,
    };
}

export async function musicLetters(
    client: Jellyfin,
    section: MusicSection,
    library: string,
    filter: MusicFilter,
    total: number,
) {
    const counts = await Promise.all(
        JUMP_LETTERS.slice(1).map(
            async (letter) =>
                (
                    await musicPage(
                        client,
                        musicLetterRequest(section, library, filter, letter),
                    )
                ).TotalRecordCount,
        ),
    );
    return musicLetterStarts(counts, total);
}

async function tracks(
    client: Jellyfin,
    request: (start: number) => MusicRequest,
) {
    const items: PlaylistTrack[] = [];
    let page: MusicPageState = { ids: [], offset: 0, total: 0, ended: false };
    while (!page.ended && page.offset < MUSIC_QUEUE_LIMIT) {
        const { Items, TotalRecordCount } = await musicPage(
            client,
            request(page.offset),
        );
        page = mergeMusicPage(
            page,
            Items.map((i) => i.Id),
            TotalRecordCount,
        );
        // A song may appear repeatedly. Page by wire offset, keep each entry ID.
        items.push(...Items.slice(0, MUSIC_QUEUE_LIMIT - items.length));
    }
    return items;
}
function playlistTracks(client: Jellyfin, id: string) {
    return tracks(client, (start) =>
        musicPlaylistItemsRequest(encode(id), start),
    );
}

export async function musicTracks(
    client: Jellyfin,
    item: MusicItem,
    library?: string,
    role: ArtistRole = "ARTIST",
): Promise<PlaylistTrack[]> {
    switch (item.Type) {
        case "Audio":
            return [item];
        case "Playlist":
            return playlistTracks(client, item.Id);
        case "MusicAlbum":
            return orderTracks(
                await tracks(client, (start) =>
                    musicAlbumTracksRequest(item.Id, start),
                ),
            );
        case "MusicGenre":
        case "Genre":
            return tracks(client, (start) =>
                musicGenreTracksRequest(item.Id, library ?? "", start),
            );
        case "MusicArtist": {
            const songs = (credit: ArtistRole) =>
                tracks(client, (start) =>
                    musicArtistTracksRequest(item.Id, credit, library, start),
                );
            const found = await songs(role);
            return role === "ALBUM_ARTIST" && !found.length
                ? songs("ARTIST")
                : found;
        }
        default:
            return [];
    }
}

export async function musicMix(client: Jellyfin, id: string) {
    const { Items } = await musicPage(
        client,
        musicInstantMixRequest(encode(id)),
    );
    return playableTracks(Items.filter((i) => i.Type === "Audio"));
}

/** The For you page: what was played, added and released in this library, and a mix made from it. */
export type MusicForYou = {
    played: MusicItem[];
    added: MusicItem[];
    released: MusicItem[];
    artists: MusicItem[];
    albums: MusicItem[];
    mix: MusicItem[];
    mixSeed?: string;
    mixTitle: string;
};
const MOST_PLAYED = 16,
    MIX_TRACKS = 24;

/** One row of the server's answer, as both the music and the personal rules read it. */
type Listed = MusicItem & PersonalDiscoveryItem;
/** Shows the plain shelves as soon as they are read; the counted ones and the mix follow, and then it is [whole]. */
export async function musicForYou(
    client: Jellyfin,
    library: string,
    show: (page: MusicForYou, whole: boolean) => void,
): Promise<void> {
    const items = (request: MusicRequest) =>
            musicPage(client, request).then((p) => p.Items as Listed[]),
        quiet = (request: MusicRequest) => items(request).catch(() => []);
    const songsRead = quiet(musicPlayedSongsRequest(library)),
        favoritesRead = quiet(
            musicSectionRequest("FAVORITES", library, "SortName", false, 0, 20),
        );
    const reads = await Promise.allSettled([
        items(musicRecentlyPlayedRequest(library)),
        items(musicRecentlyAddedRequest(library)),
        items(musicRecentlyReleasedRequest(library)),
    ]);
    const [played, added, released] = reads.map((r) =>
        r.status === "fulfilled" ? r.value : [],
    );
    const page: MusicForYou = {
        played: musicRecentlyPlayedShelf(played),
        added,
        released,
        artists: [],
        albums: [],
        mix: [],
        mixTitle: tr("Instant mix"),
    };
    if (page.played.length || added.length || released.length)
        show(page, false);
    const songs = await songsRead,
        seed = musicInstantMixSeed(songs, await favoritesRead, added);
    const byIds = async (ids: string[]) => {
        if (!ids.length) return [];
        const found = await quiet(musicItemsByIdsRequest(ids));
        return ids.flatMap((id) => found.find((i) => i.Id === id) ?? []);
    };
    const [albums, artists, mix] = await Promise.all([
        byIds(musicMostPlayedAlbumIds(songs, MOST_PLAYED)),
        byIds(musicMostPlayedArtistIds(songs, MOST_PLAYED)),
        seed ? musicMix(client, seed.Id).catch(() => []) : [],
    ]);
    const full = {
        ...page,
        albums,
        artists,
        mix: mix
            .filter((s, i) => mix.findIndex((x) => x.Id === s.Id) === i)
            .slice(0, MIX_TRACKS),
        mixSeed: seed?.Name?.trim() || undefined,
        mixTitle: seed?.Name?.trim()
            ? tr("Instant mix · {title}", { title: seed.Name })
            : tr("Instant mix"),
    };
    const failed = reads.find((r) => r.status === "rejected");
    if (
        failed &&
        ![full.played, added, released, albums, artists, full.mix].some(
            (shelf) => shelf.length,
        )
    )
        throw failed.reason;
    show(full, true);
}

export async function musicPhoto(
    client: Jellyfin,
    item: MusicItem,
): Promise<string | undefined> {
    try {
        let ids = musicPhotoArtists(item);
        if (
            !ids.length &&
            (item.Type === "Audio" || item.Type === "MusicAlbum")
        ) {
            const owner = (
                await musicPage(client, musicItemsByIdsRequest([item.Id]))
            ).Items.find((i) => i.Id === item.Id);
            if (owner) ids = musicPhotoArtists(owner);
        }
        if (!ids.length) return;
        // An image URL alone cannot establish the viewer's access to the artist.
        const { Items } = await musicPage(client, musicItemsByIdsRequest(ids));
        for (const id of ids) {
            const artist = Items.find((i) => i.Id === id);
            const photo = artist && artistPhoto(artist);
            if (photo)
                return (
                    "Items/" +
                    encode(photo.itemId) +
                    "/Images/" +
                    photo.type +
                    "?tag=" +
                    encode(photo.tag) +
                    "&maxWidth=1920&quality=90"
                );
        }
    } catch {
        // Cover art remains available while offline.
    }
}

const viewer = (client: Jellyfin) => encode(client.account!.user.Id);
const playlistPath = (id: string) => "Playlists/" + encode(id);
export async function playlistCanEdit(client: Jellyfin, id: string) {
    try {
        const access = await client.catalog<{ CanEdit?: boolean }>(
            playlistPath(id) + "/Users/" + viewer(client),
        );
        return access.CanEdit === true;
    } catch {
        return false;
    }
}
async function requireEdit(client: Jellyfin, id: string) {
    if (!(await playlistCanEdit(client, id)))
        throw new Error(tr("You can't edit this playlist."));
}
function failure(error: unknown) {
    if (
        !(error instanceof ClientError) ||
        error.status == null ||
        error.status >= 500
    )
        return "ambiguous";
    if ([401, 403, 404].includes(error.status)) return "denied";
    return "failed";
}
function playlistName(name: string) {
    if (!name.trim()) throw new Error(tr("Enter a name for the playlist."));
    return name.trim();
}
export async function createPlaylist(
    client: Jellyfin,
    name: string,
    ids: string[],
) {
    const body = createPlaylistBody(
        playlistName(name),
        client.account!.user.Id,
        ids,
    );
    try {
        const result = await client.request<{ Id: string }>(
            "Playlists?userId=" + viewer(client),
            body,
        );
        if (!result?.Id) throw new Error();
        return result.Id;
    } catch (error) {
        if (failure(error) === "ambiguous")
            throw new Error(
                tr(
                    "Check Playlists before trying again. The server may have saved your playlist.",
                ),
            );
        throw error;
    }
}

export async function renamePlaylist(
    client: Jellyfin,
    id: string,
    name: string,
) {
    const body = renamePlaylistBody(playlistName(name));
    await requireEdit(client, id);
    const query = "?userId=" + viewer(client);
    try {
        await client.request(playlistPath(id) + query, body);
    } catch (error) {
        if (failure(error) !== "ambiguous") throw error;
    }
    const saved = await client
        .request<MusicItem>("Items/" + encode(id) + query)
        .catch(() => undefined);
    if (!saved)
        throw new Error(
            tr(
                "Couldn't confirm the new name. Check the playlist before trying again.",
            ),
        );
    if (saved.Name !== body.Name)
        throw new Error(tr("The server didn't apply that change."));
}

// A silent write may have succeeded. Keep its prior entries until a read
// resolves it, even if the viewer leaves and reopens the playlist.
type Verify = (fresh: PlaylistTrack[], originalSize: number) => boolean;
type Pending = { state: PlaylistEditState; verify: Verify };
const edits = new WeakMap<Jellyfin, Map<string, Pending>>();
function entries(items: PlaylistTrack[]) {
    return items.map((i) => i.PlaylistItemId ?? i.Id);
}
async function edit(
    client: Jellyfin,
    id: string,
    operation: string,
    send: (before: PlaylistTrack[]) => Promise<void>,
    verify: Verify,
) {
    let byId = edits.get(client);
    if (!byId) edits.set(client, (byId = new Map()));
    const previous = byId.get(id);
    let state = reducePlaylistEdit(previous?.state ?? {}, {
        op: "submit",
        edit: operation,
    });
    if (state.effect === "none") throw new Error(state.message!);
    // Claim this list before starting permission and entry reads.
    byId.set(id, { state: { ...state, phase: "reading" }, verify });
    try {
        if (state.effect === "send") {
            await requireEdit(client, id);
            const before = await playlistTracks(client, id);
            state = reducePlaylistEdit(
                { entries: entries(before) },
                { op: "submit", edit: operation },
            );
            try {
                await send(before);
                state = reducePlaylistEdit(state, { op: "sent" });
            } catch (error) {
                state = reducePlaylistEdit(state, { op: failure(error) });
            }
            if (state.effect !== "read-back") throw new Error(state.message!);
        } else if (previous) verify = previous.verify;

        let fresh: PlaylistTrack[];
        try {
            fresh = await playlistTracks(client, id);
        } catch {
            state = reducePlaylistEdit(state, { op: "read-failed" });
            byId.set(id, { state, verify });
            throw new Error(state.message!);
        }

        const result = reducePlaylistEdit(state, {
            op: "read",
            entries: entries(fresh),
        });
        // A failed batch may leave only the first part of a long append.
        if (!verify(fresh, state.entries.length))
            throw new Error(
                tr(
                    "Couldn't confirm the full change. Check the playlist before trying again.",
                ),
            );
        if (previous)
            throw new Error(
                tr(
                    "The previous change saved. Review the playlist before making another change.",
                ),
            );
        if (result.message && state.phase !== "unknown")
            throw new Error(result.message);
        return fresh;
    } finally {
        if (byId.get(id)?.state.phase !== "unknown") byId.delete(id);
    }
}

export function addPlaylist(client: Jellyfin, id: string, ids: string[]) {
    return edit(
        client,
        id,
        "append",
        async () => {
            const batches = musicIdBatches(ids);
            for (const [index, batch] of batches.entries()) {
                try {
                    await client.request(
                        playlistPath(id) +
                            "/Items?userId=" +
                            viewer(client) +
                            "&ids=" +
                            encode(batch.join(",")),
                        undefined,
                        "POST",
                    );
                } catch (error) {
                    if (index > 0)
                        throw new Error(tr("Some tracks may have been added."));
                    throw error;
                }
            }
        },
        (fresh, previousSize) =>
            ids.every(
                (track, index) => fresh[previousSize + index]?.Id === track,
            ),
    );
}
export function movePlaylist(
    client: Jellyfin,
    id: string,
    entryId: string,
    to: number,
) {
    return edit(
        client,
        id,
        "move",
        async (before) => {
            if (
                !entryId ||
                !before.some((i) => i.PlaylistItemId === entryId) ||
                !Number.isInteger(to) ||
                to < 0 ||
                to >= before.length
            )
                throw new ClientError(
                    "INVALID_ENTRY",
                    tr("Invalid playlist entry."),
                    undefined,
                    400,
                );
            await client.request(
                playlistPath(id) +
                    "/Items/" +
                    encode(entryId) +
                    "/Move/" +
                    to +
                    "?userId=" +
                    viewer(client),
                undefined,
                "POST",
            );
        },
        (fresh) => fresh[to]?.PlaylistItemId === entryId,
    );
}
export function removePlaylist(client: Jellyfin, id: string, entryId: string) {
    return edit(
        client,
        id,
        "remove",
        async (before) => {
            if (!entryId || !before.some((i) => i.PlaylistItemId === entryId))
                throw new ClientError(
                    "INVALID_ENTRY",
                    tr("Invalid playlist entry."),
                    undefined,
                    400,
                );
            await client.request(
                playlistPath(id) +
                    "/Items?userId=" +
                    viewer(client) +
                    "&entryIds=" +
                    encode(entryId),
                undefined,
                "DELETE",
            );
        },
        (fresh) => !fresh.some((i) => i.PlaylistItemId === entryId),
    );
}
