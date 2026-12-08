/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
import type { Item } from "./index";
export const searchKinds = [
    { kind: "MOVIES", type: "Movie", title: "Movies" },
    { kind: "SHOWS", type: "Series", title: "Shows" },
    { kind: "EPISODES", type: "Episode", title: "Episodes" },
    { kind: "PEOPLE", type: "Person", title: "People" },
    { kind: "COLLECTIONS", type: "BoxSet", title: "Collections" },
    { kind: "ALBUMS", type: "MusicAlbum", title: "Albums" },
    { kind: "ARTISTS", type: "MusicArtist", title: "Artists" },
    { kind: "SONGS", type: "Audio", title: "Songs" },
    { kind: "PLAYLISTS", type: "Playlist", title: "Playlists" },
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
        "PrimaryImageAspectRatio,ProductionYear,Overview,Genres,ChildCount,RecursiveItemCount";
    if (kind === "ARTISTS") return { path: "Artists", query: q };
    q.recursive = "true";
    if (type) q.includeItemTypes = type;
    if (kind === "COLLECTIONS") q.fields += ",Settings";
    if (kind === "SONGS") q.fields += ",SortName,ParentId";
    if (kind === "PLAYLISTS") q.mediaTypes = "Audio";
    return { path: "Items", query: q };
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
        ranks.set(group.type, [fixed < 0 ? 2 : fixed < 5 ? 0 : 1, tier, fixed]);
    }
    return [...ranks]
        .sort(([, a], [, b]) => a[0] - b[0] || a[1] - b[1] || a[2] - b[2])
        .map(([k]) => k);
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
