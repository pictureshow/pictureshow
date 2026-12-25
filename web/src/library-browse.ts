/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
// Library browse rules shared with Android core (spec/features/home-browse.md,
// BROWSE-01 to BROWSE-06; cases in spec/vectors/home-browse.json).

import { counted, tr, trIn, trn } from "@pictureshow/core";
import { letterFold } from "../core/src/letter-fold";
import { trackLanguage } from "./player-track-labels";

export type Resolution = "ANY" | "SD" | "HD" | "FULL_HD" | "UHD";
export const RESOLUTIONS: readonly {
    value: Resolution;
    readonly summary: string;
    readonly range?: string;
    minWidth?: number;
    maxWidth?: number;
}[] = [
    {
        value: "ANY",
        get summary() {
            // For translators: any picture resolution.
            return trIn("resolution", "Any");
        },
    },
    {
        value: "SD",
        summary: "SD",
        get range() {
            return tr("up to 719 px wide");
        },
        maxWidth: 719,
    },
    {
        value: "HD",
        summary: "HD",
        get range() {
            return tr("720–1919 px wide");
        },
        minWidth: 720,
        maxWidth: 1919,
    },
    {
        value: "FULL_HD",
        get summary() {
            return tr("Full HD");
        },
        get range() {
            return tr("1920–3839 px wide");
        },
        minWidth: 1920,
        maxWidth: 3839,
    },
    {
        value: "UHD",
        get summary() {
            return tr("4K and above");
        },
        get range() {
            return tr("3840+ px wide");
        },
        minWidth: 3840,
    },
];

/** Different facets intersect; each holds one value; blank means no constraint. */
export type LibraryFilters = {
    genre?: string | null;
    year?: number | null;
    officialRating?: string | null;
    unwatched?: boolean;
    favorite?: boolean;
    resolution?: Resolution;
    personId?: string | null;
    studio?: string | null;
    /** Display only: never a query parameter or a constraint of its own. */
    personName?: string | null;
    inProgress?: boolean;
    watched?: boolean;
    tag?: string | null;
    audio?: FilterLanguage | null;
    subtitles?: FilterLanguage | null;
    hasSubtitles?: boolean;
    hasTrailer?: boolean;
    hasExtras?: boolean;
    status?: "Continuing" | "Ended" | null;
};
/** One language as a viewer knows it, with every code this library's files spell it by. */
export type FilterLanguage = { name: string; codes: string[] };
export type LanguageFacet = { Name?: string; Value?: string };
/** One choice per language, by name. */
export function filterLanguages(facets: LanguageFacet[]): FilterLanguage[] {
    const byName = new Map<string, string[]>();
    for (const { Name = "", Value = "" } of facets) {
        if (!Value.trim()) continue;
        const known = trackLanguage(Value),
            name =
                (known && known !== Value
                    ? known
                    : Name.replace(/ \([^(]*$/, "")) || Value,
            codes = byName.get(name) ?? [];
        if (!codes.includes(Value)) codes.push(Value);
        byName.set(name, codes);
    }
    return [...byName]
        .map(([name, codes]) => ({ name, codes }))
        .sort((a, b) => a.name.localeCompare(b.name));
}
/** A title is one of these at a time, so choosing one lets go of the others. */
export function watchStates(): readonly [string, string][] {
    return [
        ["", tr("Any")],
        // For translators: a filter: titles not watched yet.
        ["unwatched", tr("Unwatched")],
        ["in-progress", tr("In progress")],
        ["watched", tr("Watched")],
    ];
}
export const watchState = (f: LibraryFilters) =>
    f.unwatched
        ? "unwatched"
        : f.inProgress
          ? "in-progress"
          : f.watched
            ? "watched"
            : "";
export const withWatchState = (
    f: LibraryFilters,
    key: string,
    on = true,
): LibraryFilters => ({
    ...f,
    unwatched: on && key === "unwatched",
    inProgress: on && key === "in-progress",
    watched: on && key === "watched",
});
/** What the button will show, before it is pressed. */
export function filterResultLabel(
    matching: number | undefined,
    collectionType: string | null | undefined,
    filtered: boolean,
) {
    if (matching === undefined) return tr("Show results");
    if (!matching) {
        if (collectionType === "movies") return tr("No movies match");
        if (collectionType === "tvshows") return tr("No shows match");
        return tr("No titles match");
    }
    const count = counted(matching);
    if (filtered || matching === 1) {
        if (collectionType === "movies")
            return trn(matching, "Show {count} movie", "Show {count} movies", {
                count,
            });
        if (collectionType === "tvshows")
            return trn(matching, "Show {count} show", "Show {count} shows", {
                count,
            });
        return trn(matching, "Show {count} title", "Show {count} titles", {
            count,
        });
    }
    if (collectionType === "movies")
        return trn(
            matching,
            "Show all {count} movie",
            "Show all {count} movies",
            { count },
        );
    if (collectionType === "tvshows")
        return trn(
            matching,
            "Show all {count} show",
            "Show all {count} shows",
            { count },
        );
    return trn(matching, "Show all {count} title", "Show all {count} titles", {
        count,
    });
}
export type ConstraintKey =
    | "genre"
    | "year"
    | "rating"
    | "unwatched"
    | "favorite"
    | "resolution"
    | "person"
    | "studio"
    | "in-progress"
    | "watched"
    | "tag"
    | "audio"
    | "subtitles"
    | "has-subtitles"
    | "has-trailer"
    | "has-extras"
    | "status";

const nonBlank = (value?: string | null) =>
    value != null && value.trim() !== "" ? value : undefined;
const resolution = (value?: Resolution) =>
    RESOLUTIONS.find((r) => r.value === (value ?? "ANY")) ?? RESOLUTIONS[0];

/**
 * The exact Jellyfin `/Items` parameters; omitted keys carry no constraint. A show has no width of
 * its own, so a shows library asks whether the server holds HD or 4K episodes instead.
 */
export function filterParameters(
    f: LibraryFilters,
    shows = false,
): Record<string, string> {
    const r = resolution(f.resolution),
        out: Record<string, string | undefined> = {
            genres: nonBlank(f.genre),
            years: f.year != null ? String(f.year) : undefined,
            officialRatings: nonBlank(f.officialRating),
            isPlayed: f.watched ? "true" : f.unwatched ? "false" : undefined,
            filters: f.inProgress ? "IsResumable" : undefined,
            isFavorite: f.favorite ? "true" : undefined,
            ...(!shows
                ? {
                      minWidth:
                          r.minWidth != null ? String(r.minWidth) : undefined,
                      maxWidth:
                          r.maxWidth != null ? String(r.maxWidth) : undefined,
                  }
                : r.value === "UHD"
                  ? { is4K: "true" }
                  : r.value !== "ANY"
                    ? { isHd: String(r.value !== "SD") }
                    : {}),
            tags: nonBlank(f.tag),
            audioLanguages: f.audio?.codes.join(","),
            subtitleLanguages: f.subtitles?.codes.join(","),
            hasSubtitles: f.hasSubtitles ? "true" : undefined,
            hasTrailer: f.hasTrailer ? "true" : undefined,
            hasSpecialFeature: f.hasExtras ? "true" : undefined,
            seriesStatus: f.status ?? undefined,
            personIds: nonBlank(f.personId),
            studios: nonBlank(f.studio),
        };
    return Object.fromEntries(
        Object.entries(out).filter(([, v]) => v !== undefined),
    ) as Record<string, string>;
}

/** Each independent constraint counts once, a width range included. */
export function constraintKeys(f: LibraryFilters): ConstraintKey[] {
    const keys: ConstraintKey[] = [];
    if (nonBlank(f.genre)) keys.push("genre");
    if (f.year != null) keys.push("year");
    if (nonBlank(f.officialRating)) keys.push("rating");
    if (f.unwatched) keys.push("unwatched");
    if (f.inProgress) keys.push("in-progress");
    if (f.watched) keys.push("watched");
    if (f.favorite) keys.push("favorite");
    if ((f.resolution ?? "ANY") !== "ANY") keys.push("resolution");
    if (nonBlank(f.personId)) keys.push("person");
    if (nonBlank(f.studio)) keys.push("studio");
    if (nonBlank(f.tag)) keys.push("tag");
    if (f.audio) keys.push("audio");
    if (f.subtitles) keys.push("subtitles");
    if (f.hasSubtitles) keys.push("has-subtitles");
    if (f.hasTrailer) keys.push("has-trailer");
    if (f.hasExtras) keys.push("has-extras");
    if (f.status) keys.push("status");
    return keys;
}

/** Keeps only set values, so a cleared facet leaves nothing behind. */
export function normalizeFilters(f: LibraryFilters): LibraryFilters {
    const out: LibraryFilters = {};
    if (f.genre != null) out.genre = f.genre;
    if (f.year != null) out.year = f.year;
    if (f.officialRating != null) out.officialRating = f.officialRating;
    if (f.unwatched) out.unwatched = true;
    if (f.favorite) out.favorite = true;
    if ((f.resolution ?? "ANY") !== "ANY") out.resolution = f.resolution;
    if (f.personId != null) out.personId = f.personId;
    if (f.studio != null) out.studio = f.studio;
    if (f.personName != null) out.personName = f.personName;
    if (f.inProgress) out.inProgress = true;
    if (f.watched) out.watched = true;
    if (f.tag != null) out.tag = f.tag;
    if (f.audio) out.audio = f.audio;
    if (f.subtitles) out.subtitles = f.subtitles;
    if (f.hasSubtitles) out.hasSubtitles = true;
    if (f.hasTrailer) out.hasTrailer = true;
    if (f.hasExtras) out.hasExtras = true;
    if (f.status) out.status = f.status;
    return out;
}

/** Removing one chip clears that facet only; a person takes its name along. */
export function withoutConstraint(
    f: LibraryFilters,
    key: string,
): LibraryFilters {
    const next = { ...f };
    switch (key) {
        case "genre":
            next.genre = null;
            break;
        case "year":
            next.year = null;
            break;
        case "rating":
            next.officialRating = null;
            break;
        case "unwatched":
            next.unwatched = false;
            break;
        case "favorite":
            next.favorite = false;
            break;
        case "resolution":
            next.resolution = "ANY";
            break;
        case "person":
            next.personId = null;
            next.personName = null;
            break;
        case "studio":
            next.studio = null;
            break;
        case "in-progress":
            next.inProgress = false;
            break;
        case "watched":
            next.watched = false;
            break;
        case "tag":
            next.tag = null;
            break;
        case "audio":
            next.audio = null;
            break;
        case "subtitles":
            next.subtitles = null;
            break;
        case "has-subtitles":
            next.hasSubtitles = false;
            break;
        case "has-trailer":
            next.hasTrailer = false;
            break;
        case "has-extras":
            next.hasExtras = false;
            break;
        case "status":
            next.status = null;
            break;
    }
    return normalizeFilters(next);
}

export const resolutionSummary = (value?: Resolution) =>
    resolution(value).summary;

export function constraintLabel(f: LibraryFilters, key: string): string {
    switch (key) {
        case "genre":
            return f.genre ?? tr("Genre");
        case "year":
            return f.year != null ? String(f.year) : tr("Year");
        case "rating":
            return f.officialRating != null
                ? tr("Rated {rating}", { rating: f.officialRating })
                : tr("Rating");
        case "unwatched":
            // For translators: a filter: titles not watched yet.
            return tr("Unwatched");
        case "favorite":
            return tr("Favorites");
        case "resolution":
            return resolutionSummary(f.resolution);
        case "person":
            return nonBlank(f.personId) && nonBlank(f.personName)
                ? f.personName!
                : tr("Selected person");
        case "studio":
            return f.studio ?? tr("Studio");
        case "in-progress":
            return tr("In progress");
        case "watched":
            return tr("Watched");
        case "tag":
            return f.tag ?? tr("Tag");
        case "audio":
            return tr("{language} audio", { language: f.audio?.name });
        case "subtitles":
            // For translators: {language} is a language's name with a capital: "English subtitles", "Subtitles: English".
            return tr("{language} subtitles", { language: f.subtitles?.name });
        case "has-subtitles":
            return tr("Has subtitles");
        case "has-trailer":
            return tr("Has a trailer");
        case "has-extras":
            return tr("Has extras");
        case "status":
            // For translators: whether a show is over or new episodes still come.
            return f.status === "Ended" ? tr("Ended") : tr("Still running");
    }
    // For translators: the name of a filter on a library.
    return tr("Filter");
}

export function filteredEmptyLabel(collectionType?: string | null) {
    if (collectionType === "movies")
        return tr("No movies match these filters");
    if (collectionType === "tvshows")
        return tr("No shows match these filters");
    if (collectionType === "music")
        return tr("No music matches these filters");
    return tr("No titles match these filters");
}

export const titleCountLabel = (count: number, exact = true) =>
    exact
        ? trn(count, "{n} title", "{n} titles")
        : trn(count, "{n}+ titles", "{n}+ titles");
export const sortDirectionLabel = (descending: boolean) =>
    descending ? tr("Descending") : tr("Ascending");

/**
 * BROWSE-04: Movies, Shows and Collections libraries list their titles by item
 * type through every folder level, so folders never sit among the titles.
 * Other libraries (home videos, mixed, folders) keep the folder view.
 */
export function libraryBrowseScope(collectionType?: string | null): {
    recursive: boolean;
    includeItemTypes?: string;
} {
    const type =
        collectionType === "movies"
            ? "Movie"
            : collectionType === "tvshows"
              ? "Series"
              : collectionType === "boxsets"
                ? "BoxSet"
                : undefined;
    return type
        ? { recursive: true, includeItemTypes: type }
        : { recursive: false };
}

/** BROWSE-05: the letter rail's 27 entries, "#" for anything not A–Z. */
export const JUMP_LETTERS = ["#", ..."ABCDEFGHIJKLMNOPQRSTUVWXYZ"] as const;
/** The rail letter a title files under, from its server sort name. */
export function jumpLetter(sortName: string): string {
    const first = [...sortName.trimStart()][0]?.toUpperCase() ?? "";
    const base = letterFold[first] ?? first;
    return base >= "A" && base <= "Z" && base.length === 1 ? base : "#";
}

/**
 * Where a letter lands in the list as the server sorted it: the first title
 * filed under that letter, or -1 when none is (its rail entry is disabled).
 * Works for either direction because it reads the order it is given.
 */
export function letterJump(
    sortNames: readonly string[],
    letter: string,
): { index: number; available: string[] } {
    const letters = sortNames.map(jumpLetter);
    return {
        index: letters.indexOf(letter),
        available: JUMP_LETTERS.filter((l) => letters.includes(l)),
    };
}

/** BROWSE-06: most titles a Play or Shuffle queue holds. */
export const QUEUE_LIMIT = 300;

/**
 * BROWSE-06: which pages offer Play and Shuffle, and what they queue. A
 * collection (box set) queues its movies, videos and the episodes of any show
 * in it; a Movies library queues its movies under the current filters. Other
 * libraries offer neither yet.
 */
export function collectionPlayScope(
    type: string,
    collectionType?: string | null,
): { includeItemTypes: string; recursive: true; filtered: boolean } | null {
    if (type === "BoxSet")
        return {
            includeItemTypes: "Movie,Episode,Video",
            recursive: true,
            filtered: false,
        };
    if (
        ["CollectionFolder", "UserView"].includes(type) &&
        collectionType === "movies"
    )
        return { includeItemTypes: "Movie", recursive: true, filtered: true };
    if (
        ["CollectionFolder", "UserView"].includes(type) &&
        collectionType === "tvshows"
    )
        return { includeItemTypes: "Episode", recursive: true, filtered: true };
    return null;
}

export const sortLabels: Record<string, string> = {
    get SortName() {
        // For translators: a way to sort a library: by name.
        return tr("Name");
    },
    get DateCreated() {
        return tr("Date added");
    },
    get PremiereDate() {
        return tr("Release date");
    },
    get DatePlayed() {
        return tr("Date played");
    },
    get CommunityRating() {
        return tr("Community rating");
    },
    get CriticRating() {
        return tr("Critic rating");
    },
    get OfficialRating() {
        return tr("Parental rating");
    },
    get Runtime() {
        // For translators: a way to sort a library: by length.
        return tr("Runtime");
    },
    get PlayCount() {
        return tr("Play count");
    },
    get Random() {
        // For translators: a way to sort a library: in no order.
        return tr("Random");
    },
};
export const sortHasDirection = (sort: string) => sort !== "Random";
export const defaultDescending = (sort: string) =>
    [
        "DateCreated",
        "PremiereDate",
        "DatePlayed",
        "CommunityRating",
        "CriticRating",
        "Runtime",
        "PlayCount",
    ].includes(sort);
export const gridPosition = (index: number, total: number) =>
    index < 0 || total <= 0 ? null : `${Math.min(index + 1, total)} / ${total}`;
export const gridSortLabel = (sort: string, descending: boolean) => {
    const name = sortLabels[sort] ?? sortLabels.SortName;
    if (!sortHasDirection(sort)) return name;
    return descending
        ? tr("{sort}, descending", { sort: name })
        : tr("{sort}, ascending", { sort: name });
};
export const showLetterRail = (
    sort: string,
    letters: string[],
    total?: number,
) =>
    sort === "SortName" &&
    letters.length >= 2 &&
    (total == null || total >= 30);
export function sortNamesParameters(
    parentId: string | undefined,
    includeItemTypes: string | undefined,
    recursive: boolean,
    sort: string,
    descending: boolean,
    filters: LibraryFilters,
    shows = false,
) {
    return {
        parentId,
        includeItemTypes,
        recursive,
        sortBy: sort,
        sortOrder: descending ? "Descending" : "Ascending",
        fields: "SortName",
        enableImages: false,
        enableUserData: false,
        limit: 10000,
        ...filterParameters(filters, shows),
    };
}

export function gridMove(
    index: number,
    columns: number,
    count: number,
    down: boolean,
    loadingMore = false,
    failed = false,
): {
    outcome: "above" | "hold" | "stay" | "page-retry" | "card";
    index?: number;
} {
    if (columns < 1 || index < 0 || index >= count) return { outcome: "stay" };
    if (!down)
        return index >= columns
            ? { outcome: "card", index: index - columns }
            : { outcome: "above" };
    if (index + columns < count)
        return { outcome: "card", index: index + columns };
    if (loadingMore) return { outcome: "hold" };
    if (Math.floor((count - 1) / columns) > Math.floor(index / columns))
        return { outcome: "card", index: count - 1 };
    return { outcome: failed ? "page-retry" : "stay" };
}
