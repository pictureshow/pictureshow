/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */

export type MusicRequest = {
    path: string;
    parameters: Record<string, string>;
};

const MUSIC_CARD_FIELDS =
    "PrimaryImageAspectRatio,ProductionYear,Genres,ChildCount,RecursiveItemCount,SortName";
const MUSIC_TRACK_REQUEST_FIELDS = `${MUSIC_CARD_FIELDS},ParentId,MediaSources`;
export const MUSIC_RECENTLY_PLAYED_READ = 120;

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
