/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
import type { Item } from "./index";
import { letterFold } from "./letter-fold";
import { tr, trIn } from "./words";
export const searchKinds = [
    {
        kind: "MOVIES",
        type: "Movie",
        get title() {
            return tr("Movies");
        },
    },
    {
        kind: "SHOWS",
        type: "Series",
        get title() {
            // For translators: series on television, a heading over them.
            return tr("Shows");
        },
    },
    {
        kind: "EPISODES",
        type: "Episode",
        get title() {
            return tr("Episodes");
        },
    },
    {
        kind: "PEOPLE",
        type: "Person",
        get title() {
            return tr("People");
        },
    },
    {
        kind: "COLLECTIONS",
        type: "BoxSet",
        get title() {
            return tr("Collections");
        },
    },
    {
        kind: "PLAYLISTS",
        type: "Playlist",
        get title() {
            return tr("Playlists");
        },
    },
    {
        kind: "ALBUMS",
        type: "MusicAlbum",
        get title() {
            return tr("Albums");
        },
    },
    {
        kind: "ARTISTS",
        type: "MusicArtist",
        get title() {
            return tr("Artists");
        },
    },
    {
        kind: "SONGS",
        type: "Audio",
        get title() {
            return tr("Songs");
        },
    },
];
export const normalizeSearch = (value: string) =>
    value.trim().slice(0, 200).trimEnd();
export const voiceQuery = (values: string[]) =>
    values.map((v) => normalizeSearch(v.replace(/\s+/g, " "))).find(Boolean) ??
    null;
export function searchRequest(kind: string, term: string) {
    const type = searchKinds.find((k) => k.kind === kind)?.type;
    const q: Record<string, string> = {
        searchTerm: normalizeSearch(term),
        limit: "24",
    };
    if (kind === "PEOPLE") return { path: "Persons", query: q };
    q.enableTotalRecordCount = "true";
    q.fields =
        "PrimaryImageAspectRatio,ProductionYear,Overview,Genres,ChildCount,RecursiveItemCount,MediaSourceCount";
    if (kind === "ARTISTS") return { path: "Artists", query: q };
    q.recursive = "true";
    if (type) q.includeItemTypes = type;
    if (kind === "COLLECTIONS") q.fields += ",Settings";
    if (kind === "SONGS") q.fields += ",SortName,ParentId";
    return { path: "Items", query: q };
}
/**
 * Kinds a library has few of, asked for in one question: a server answers searches one after the other, and nine made a slow
 * one take four seconds. Episodes and songs would crowd the others out. `limit` answers may not be all of them.
 */
export const searchTogether = {
    kinds: ["MOVIES", "SHOWS", "COLLECTIONS", "PLAYLISTS"],
    limit: 100,
};
export function searchTogetherRequest(term: string) {
    const { path, query } = searchRequest("COLLECTIONS", term);
    return {
        path,
        query: {
            ...query,
            limit: String(searchTogether.limit),
            enableTotalRecordCount: "false",
            includeItemTypes: searchKinds
                .filter((k) => searchTogether.kinds.includes(k.kind))
                .map((k) => k.type)
                .join(","),
        },
    };
}
const forms = (text: string) => {
    const plain = text
        .toLowerCase()
        .replace(/[^\p{L}\p{N}]+/gu, " ")
        .trim();
    return plain
        ? [...new Set([plain, plain.replace(/^(the|a|an) /, "")])]
        : [];
};
export function searchGroupOrder(
    query: string,
    groups: { type: string; names: string[] }[],
) {
    const terms = forms(query);
    const ranks = new Map<string, number[]>();
    for (const group of groups) {
        if (ranks.has(group.type)) continue;
        const fixed = searchKinds.findIndex((k) => k.type === group.type);
        const names = group.names.flatMap(forms);
        const tier = names.some((n) => terms.includes(n))
            ? 0
            : names.some((n) => terms.some((t) => n.startsWith(t)))
              ? 1
              : 2;
        // An episode counts one tier lower: one nearly always begins with the
        // words typed, and "dragon" buried "How to Train Your Dragon" under them.
        ranks.set(group.type, [
            fixed < 0 ? 2 : fixed < 6 ? 0 : 1,
            group.type === "Episode" ? Math.min(tier + 1, 2) : tier,
            fixed,
        ]);
    }
    return [...ranks]
        .sort(([, a], [, b]) => a[0] - b[0] || a[1] - b[1] || a[2] - b[2])
        .map(([k]) => k);
}
/** CAT-38: what a viewer narrows results to. Collections stay under All. */
const typeKinds = {
    All: null,
    Movies: ["MOVIES"],
    Shows: ["SHOWS"],
    Episodes: ["EPISODES"],
    People: ["PEOPLE"],
    Playlists: ["PLAYLISTS"],
    Music: ["ALBUMS", "ARTISTS", "SONGS"],
} as const;
export type SearchType = keyof typeof typeKinds;
export function searchTypeLabel(type: SearchType): string {
    switch (type) {
        case "All":
            // For translators: search results of every kind.
            return trIn("titles", "All");
        case "Movies":
            return tr("Movies");
        case "Shows":
            // For translators: series on television, a heading over them.
            return tr("Shows");
        case "Episodes":
            return tr("Episodes");
        case "People":
            return tr("People");
        case "Playlists":
            return tr("Playlists");
        case "Music":
            return tr("Music");
    }
}
const holds = (type: SearchType, kind: string) =>
    !typeKinds[type] || (typeKinds[type] as readonly string[]).includes(kind);
/** The types these results hold, after All; none when there is nothing to choose between. */
export function searchTypes(kinds: string[]): SearchType[] {
    const held = (Object.keys(typeKinds) as SearchType[]).filter(
        (type) => type !== "All" && kinds.some((kind) => holds(type, kind)),
    );
    return held.length > 1 ? ["All", ...held] : [];
}
/** A type the results no longer hold (a newer query) shows everything again. */
export const narrowedType = (kinds: string[], chosen: SearchType) =>
    searchTypes(kinds).includes(chosen) ? chosen : "All";
export const narrowedSearch = (kinds: string[], chosen: SearchType) =>
    kinds.filter((kind) => holds(narrowedType(kinds, chosen), kind));

/** CAT-15: the newest first, each once however it was typed, eight at most. */
export function rememberedSearches(before: string[], typed: string) {
    const term = normalizeSearch(typed);
    if (term.length < 2) return before;
    const same = term.toLowerCase();
    return [term, ...before.filter((v) => v.toLowerCase() !== same)].slice(
        0,
        8,
    );
}
export function searchDuplicateIds(items: Item[]) {
    const groups = new Map<string, Set<string>>();
    for (const item of items) {
        const key = JSON.stringify([
            item.Type,
            item.Name.trim().toLowerCase(),
            item.ProductionYear,
        ]);
        const ids = groups.get(key) ?? new Set();
        ids.add(item.Id);
        groups.set(key, ids);
    }
    return [...groups.values()]
        .filter((ids) => ids.size > 1)
        .flatMap((ids) => [...ids])
        .sort();
}
export function searchLibraryName(ancestors: Item[], libraries: Item[]) {
    for (const ancestor of ancestors) {
        const view = libraries.find((v) => v.Id === ancestor.Id);
        if (view) return view.Name;
    }
    return ancestors.find((v) => v.Type === "CollectionFolder")?.Name ?? null;
}

function titleWords(text: string) {
    const words: { start: number; end: number; folded: string }[] = [];
    let start = 0;
    let folded = "";
    for (let i = 0; i <= text.length; i++) {
        const letter = text.charAt(i);
        if (/[\p{L}\p{Nd}]/u.test(letter)) {
            if (!folded) start = i;
            folded += (
                letterFold[letter.toUpperCase()] ?? letter
            ).toLowerCase();
        } else if (folded && letter !== "'" && letter !== "’") {
            words.push({ start, end: i, folded });
            folded = "";
        }
    }
    return words;
}

function slips(length: number) {
    return length < 4 ? 0 : length < 8 ? 1 : 2;
}

function editDistance(a: string, b: string, limit: number) {
    if (a === b) return 0;
    if (!limit || Math.abs(a.length - b.length) > limit) return Infinity;
    let last = Array.from({ length: b.length + 1 }, (_, j) => j);
    let beforeLast: number[] = [];
    for (let i = 1; i <= a.length; i++) {
        const row = [i];
        let minimum = i;
        for (let j = 1; j <= b.length; j++) {
            row[j] = Math.min(
                last[j] + 1,
                row[j - 1] + 1,
                last[j - 1] + (a[i - 1] === b[j - 1] ? 0 : 1),
            );
            if (
                i > 1 &&
                j > 1 &&
                a[i - 1] === b[j - 2] &&
                a[i - 2] === b[j - 1]
            ) {
                row[j] = Math.min(row[j], beforeLast[j - 2] + 1);
            }
            minimum = Math.min(minimum, row[j]);
        }
        if (minimum > limit) return Infinity;
        beforeLast = last;
        last = row;
    }
    return last[b.length] <= limit ? last[b.length] : Infinity;
}

type Correction = { text: string; cost: number; spare: number; length: number };

function compareCorrections(a: Correction, b: Correction) {
    return a.cost - b.cost || a.spare - b.spare || a.length - b.length;
}

function titleCorrection(
    words: string[],
    joined: string,
    title: string,
): Correction | null {
    const parts = titleWords(title);
    if (!parts.length) return null;
    let first = parts.length;
    let last = -1;
    let cost = 0;
    for (const [at, word] of words.entries()) {
        const limit = slips(word.length);
        let closest = -1;
        let fewest = Infinity;
        for (const [index, { folded }] of parts.entries()) {
            let distance = editDistance(word, folded, limit);
            // Only the last query word may still be a prefix of a title word.
            if (
                at === words.length - 1 &&
                word.length >= 4 &&
                folded.length > word.length
            ) {
                for (let n = word.length - 1; n <= word.length + 1; n++) {
                    distance = Math.min(
                        distance,
                        editDistance(word, folded.slice(0, n), limit),
                    );
                }
            }
            if (distance < fewest) {
                closest = index;
                fewest = distance;
                if (fewest === 0) break;
            }
        }
        if (closest < 0) {
            // Moving a space or hyphen costs nothing when comparing whole titles.
            cost = editDistance(
                joined,
                parts.map((part) => part.folded).join(""),
                slips(joined.length),
            );
            if (cost === Infinity) return null;
            first = 0;
            last = parts.length - 1;
            break;
        }
        first = Math.min(first, closest);
        last = Math.max(last, closest);
        cost += fewest;
    }
    return {
        text: title.slice(parts[first].start, parts[last].end),
        cost,
        spare: parts.length - (last - first + 1),
        length: title.length,
    };
}

// Kotlin's case-insensitive comparison maps one letter at a time (e.g. σ and ς).
function simpleCase(text: string) {
    return Array.from(text, (letter) => {
        const upper = letter.toUpperCase();
        if (upper === "İ") return "i";
        return (upper.length === letter.length ? upper : letter).toLowerCase();
    }).join("");
}

export function correctedSearch(
    query: string,
    titles: readonly string[],
): string | null {
    const words = titleWords(query).map((word) => word.folded);
    const joined = words.join("");
    if (joined.length < 4) return null;
    let best: Correction | null = null;
    for (const title of titles) {
        const match = titleCorrection(words, joined, title);
        if (match && (!best || compareCorrections(match, best) < 0)) {
            best = match;
        }
    }
    return best && simpleCase(best.text) !== simpleCase(normalizeSearch(query))
        ? best.text
        : null;
}
