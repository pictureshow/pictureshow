/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
import { JUMP_LETTERS } from "../../src/library-browse";
import {
    MUSIC_PAGE,
    TRACK_ORDER,
    musicSectionRequest,
    type MusicRequest,
    type MusicSection,
} from "./music-catalog";
import { tr } from "./words";

export type MusicSort =
    | "TITLE"
    | "ARTIST"
    | "RELEASED"
    | "ADDED"
    | "PLAYED"
    | "MOST_PLAYED";

export const MUSIC_SORT_META: Record<
    MusicSort,
    { title: string; by: string; descending: boolean }
> = {
    TITLE: {
        get title() {
            // For translators: an order for a list, by name.
            return tr("A to Z");
        },
        by: "SortName",
        descending: false,
    },
    ARTIST: {
        get title() {
            // For translators: an order for a list, by the artist's name.
            return tr("Artist");
        },
        by: "AlbumArtist,SortName",
        descending: false,
    },
    RELEASED: {
        get title() {
            // For translators: an order for a list of albums, newest first.
            return tr("Newest release");
        },
        by: "PremiereDate,ProductionYear,SortName",
        descending: true,
    },
    ADDED: {
        get title() {
            return tr("Recently added");
        },
        by: "DateCreated,SortName",
        descending: true,
    },
    PLAYED: {
        get title() {
            return tr("Recently played");
        },
        by: "DatePlayed,SortName",
        descending: true,
    },
    MOST_PLAYED: {
        get title() {
            return tr("Most played");
        },
        by: "PlayCount,SortName",
        descending: true,
    },
};

export function musicSorts(section: MusicSection): MusicSort[] {
    switch (section) {
        case "ALBUMS":
            return ["TITLE", "ARTIST", "RELEASED", "ADDED"];
        case "SONGS":
            return ["TITLE", "ARTIST", "ADDED", "PLAYED", "MOST_PLAYED"];
        case "ARTISTS":
        case "ALBUM_ARTISTS":
        case "PLAYLISTS":
            return ["TITLE", "ADDED"];
        default:
            return ["TITLE"];
    }
}

export type MusicFilter = {
    favorites?: boolean;
    genreId?: string | null;
    genre?: string | null;
    decade?: number | null;
};

export function musicFilterCount(filter: MusicFilter): number {
    return (
        Number(Boolean(filter.favorites)) +
        Number(filter.genreId != null) +
        Number(filter.decade != null)
    );
}

export function musicBrowseRequest(
    section: MusicSection,
    library: string,
    sort: MusicSort = "TITLE",
    filter: MusicFilter = {},
    start = 0,
    limit = MUSIC_PAGE,
): MusicRequest {
    const meta = MUSIC_SORT_META[sort];
    const base = musicSectionRequest(
        section,
        library,
        meta.by,
        meta.descending,
        start,
        limit,
    );
    let order = meta.by;
    if (section === "SONGS") {
        if (sort === "TITLE") order = "Name";
        else if (sort === "ARTIST") order = `AlbumArtist,Album,${TRACK_ORDER}`;
        else order = meta.by.replace("SortName", "Name");
    }
    const parameters: Record<string, string> = {
        ...base.parameters,
        sortBy: order,
    };
    if (filter.favorites) {
        if (base.path === "Items") parameters.filters = "IsFavorite";
        else parameters.isFavorite = "true";
    }
    if (filter.genreId != null) parameters.genreIds = filter.genreId;
    if (filter.decade != null) {
        const years: number[] = [];
        for (let y = filter.decade; y <= filter.decade + 9; y++) years.push(y);
        parameters.years = years.join(",");
    }
    return { path: base.path, parameters };
}

export function musicHasLetters(
    section: MusicSection,
    sort: MusicSort,
): boolean {
    return (
        sort === "TITLE" &&
        (section === "ALBUMS" ||
            section === "ALBUM_ARTISTS" ||
            section === "ARTISTS")
    );
}

export function musicLetterRequest(
    section: MusicSection,
    library: string,
    filter: MusicFilter,
    letter: string,
): MusicRequest {
    const base = musicBrowseRequest(section, library, "TITLE", filter, 0, 1);
    return {
        path: base.path,
        parameters: {
            ...base.parameters,
            nameLessThan: letter.toLowerCase(),
            enableImages: "false",
            enableUserData: "false",
            fields: "SortName",
        },
    };
}

export function musicLetterStarts(
    before: number[],
    total: number,
): Record<string, number> {
    if (before.length !== JUMP_LETTERS.length - 1) {
        throw new Error(
            // Not shown: programmer precondition.
            `Expected ${JUMP_LETTERS.length - 1} counts, got ${before.length}`,
        );
    }
    const starts = [0, ...before];
    const result: Record<string, number> = {};
    JUMP_LETTERS.forEach((letter, at) => {
        const end = at + 1 < starts.length ? starts[at + 1] : total;
        if (starts[at] < end) result[letter] = starts[at];
    });
    return result;
}

export function musicLetterAt(
    starts: Record<string, number>,
    index: number,
): string | null {
    let found: string | null = null;
    for (const [letter, start] of Object.entries(starts)) {
        if (start <= index) found = letter;
    }
    return found;
}
