/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
import { emptyContainer, type PresentationItem } from "./catalog-presentation";
import { missing, similarItems, type DiscoveryItem } from "./discovery";
import type { HomePrefs, HomeRow } from "./home";
import { tr, trn } from "./words";

export type NamedItem = { Id?: string; Name?: string };

export type PersonalDiscoveryItem = PresentationItem &
    DiscoveryItem & {
        People?: {
            Id?: string;
            Name?: string;
            Role?: string;
            Type?: string;
            PrimaryImageTag?: string;
        }[];
        AlbumId?: string;
        AlbumArtists?: NamedItem[];
        ArtistItems?: NamedItem[];
        UserData?: PresentationItem["UserData"] & { PlayCount?: number };
    };

export type MovieRecommendation = {
    Items?: PersonalDiscoveryItem[];
    RecommendationType?: string;
    BaselineItemName?: string | null;
    CategoryId?: string;
};

export const OPTIONAL_HOME_ROW_KEYS: ReadonlySet<string> = new Set([
    "personal:because-you-watched",
    "personal:top-genres",
    "personal:continue-series",
    "personal:people",
]);

export function optionalHomeRows(): [string, string][] {
    return [
        ["personal:because-you-watched", tr("Because you watched")],
        ["personal:top-genres", tr("Unwatched in your top genres")],
        ["personal:continue-series", tr("Continue this series")],
        [
            "personal:people",
            // For translators: a heading over pictures of the actors in what this viewer watches.
            tr("Cast you watch"),
        ],
    ];
}

function isWatched(item: PersonalDiscoveryItem): boolean {
    return Boolean(item.UserData?.Played) && !emptyContainer(item);
}

function isResumable(item: PersonalDiscoveryItem): boolean {
    return (item.UserData?.PlaybackPositionTicks ?? 0) > 0;
}

export function isHomeRowVisible(key: string, preferences: HomePrefs): boolean {
    const hidden = preferences.hidden ?? [];
    const optionalRows = preferences.optionalRows ?? [];
    if (OPTIONAL_HOME_ROW_KEYS.has(key)) {
        return optionalRows.includes(key) && !hidden.includes(key);
    }
    return !hidden.includes(key);
}

export function toggleHomeRowVisibility(
    preferences: HomePrefs,
    key: string,
): HomePrefs {
    const hidden = new Set(preferences.hidden ?? []);
    const optionalRows = new Set(preferences.optionalRows ?? []);
    if (OPTIONAL_HOME_ROW_KEYS.has(key)) {
        if (isHomeRowVisible(key, preferences)) {
            optionalRows.delete(key);
            hidden.add(key);
        } else {
            optionalRows.add(key);
            hidden.delete(key);
        }
        return {
            ...preferences,
            optionalRows: [...optionalRows],
            hidden: [...hidden],
        };
    }
    if (hidden.has(key)) hidden.delete(key);
    else hidden.add(key);
    return { ...preferences, hidden: [...hidden] };
}

export function movieRecommendationTitle(
    type: string,
    baselineName?: string | null,
): string {
    const baseline = (baselineName ?? "").trim();
    if (!baseline) return tr("Recommended for you");
    switch (type) {
        case "SimilarToRecentlyPlayed":
            return tr("Because you watched {title}", { title: baseline });
        case "SimilarToLikedItem":
            return tr("Because you liked {title}", { title: baseline });
        case "HasDirectorFromRecentlyPlayed":
        case "HasLikedDirector":
            return tr("Directed by {names}", { names: baseline });
        case "HasActorFromRecentlyPlayed":
        case "HasLikedActor":
            return tr("Starring {name}", { name: baseline });
        default:
            return tr("Because you watched {title}", { title: baseline });
    }
}

export function movieRecommendationRows(
    recommendations: MovieRecommendation[],
    keyPrefix = "rec:because",
    maxRows = 2,
    maxItems = 12,
): HomeRow[] {
    if (maxRows <= 0 || maxItems <= 0) return [];
    const seen = new Set<string>();
    const result: HomeRow[] = [];
    for (const category of recommendations) {
        if (result.length >= maxRows) break;
        const items: PersonalDiscoveryItem[] = [];
        const localSeen = new Set<string>();
        for (const item of category.Items ?? []) {
            if (missing(item) || localSeen.has(item.Id)) continue;
            localSeen.add(item.Id);
            if (seen.has(item.Id)) continue;
            seen.add(item.Id);
            items.push(item);
            if (items.length >= maxItems) break;
        }
        if (!items.length) continue;
        const key = maxRows === 1 ? keyPrefix : `${keyPrefix}:${result.length}`;
        result.push({
            key,
            title: movieRecommendationTitle(
                category.RecommendationType ?? "",
                category.BaselineItemName,
            ),
            items,
        });
    }
    return result;
}

export function becauseYouWatchedRow(
    key: string,
    seed: PersonalDiscoveryItem,
    similar: PersonalDiscoveryItem[],
    liked = false,
    limit = 12,
): HomeRow | null {
    const picked = similarItems(seed, similar, limit);
    if (!picked.length) return null;
    const title = liked
        ? tr("Because you liked {title}", { title: seed.Name })
        : tr("Because you watched {title}", { title: seed.Name });
    return { key, title, items: picked };
}

export function topGenresFromHistory(
    history: PersonalDiscoveryItem[],
    limit = 2,
): string[] {
    if (limit <= 0) return [];
    const counts = new Map<string, { name: string; count: number; order: number }>();
    let order = 0;
    const seenItems = new Set<string>();
    for (const item of history) {
        if (missing(item) || seenItems.has(item.Id)) continue;
        seenItems.add(item.Id);
        const seenGenres = new Set<string>();
        for (const raw of item.Genres ?? []) {
            const genre = raw.trim();
            if (!genre) continue;
            const key = genre.toLowerCase();
            if (seenGenres.has(key)) continue;
            seenGenres.add(key);
            const prev = counts.get(key);
            if (prev) prev.count += 1;
            else counts.set(key, { name: genre, count: 1, order: order++ });
        }
    }
    return [...counts.values()]
        .sort((a, b) => b.count - a.count || a.order - b.order)
        .slice(0, limit)
        .map((entry) => entry.name);
}

export function unwatchedGenrePicks(
    items: PersonalDiscoveryItem[],
    excludeIds: Iterable<string> = [],
    limit = 16,
): PersonalDiscoveryItem[] {
    const excluded = new Set(excludeIds);
    const seen = new Set<string>();
    const out: PersonalDiscoveryItem[] = [];
    const cap = Math.max(0, limit);
    for (const item of items) {
        if (out.length >= cap) break;
        if (
            missing(item) ||
            isWatched(item) ||
            item.UserData?.Played ||
            isResumable(item) ||
            excluded.has(item.Id) ||
            seen.has(item.Id)
        ) {
            continue;
        }
        seen.add(item.Id);
        out.push(item);
    }
    return out;
}

export function continueSeriesIds(
    nextUp: PersonalDiscoveryItem[],
    playedEpisodes: PersonalDiscoveryItem[],
    resume: PersonalDiscoveryItem[],
    hiddenSeries: Iterable<string> = [],
    limit = 20,
): string[] {
    if (limit <= 0) return [];
    const excluded = new Set(hiddenSeries);
    for (const item of resume) {
        const sid = item.SeriesId?.trim();
        if (sid) excluded.add(sid);
    }
    const seen = new Set<string>();
    const out: string[] = [];
    for (const item of [...nextUp, ...playedEpisodes]) {
        if (out.length >= limit) break;
        if (missing(item)) continue;
        const sid = item.SeriesId?.trim();
        if (!sid || excluded.has(sid) || seen.has(sid)) continue;
        seen.add(sid);
        out.push(sid);
    }
    return out;
}

export function continueSeriesItems(
    series: PersonalDiscoveryItem[],
    activeResumeSeriesIds: Iterable<string> = [],
    limit = 16,
): PersonalDiscoveryItem[] {
    const active = new Set(activeResumeSeriesIds);
    const seen = new Set<string>();
    const filtered: { item: PersonalDiscoveryItem; index: number }[] = [];
    for (const item of series) {
        if (
            item.Type !== "Series" ||
            missing(item) ||
            isWatched(item) ||
            active.has(item.Id) ||
            (item.UserData?.UnplayedItemCount != null &&
                item.UserData.UnplayedItemCount <= 0) ||
            seen.has(item.Id)
        ) {
            continue;
        }
        seen.add(item.Id);
        filtered.push({ item, index: filtered.length });
    }
    return filtered
        .sort((a, b) => {
            const aProg = (a.item.UserData?.PlayedPercentage ?? 0) > 0 ? 1 : 0;
            const bProg = (b.item.UserData?.PlayedPercentage ?? 0) > 0 ? 1 : 0;
            return bProg - aProg || a.index - b.index;
        })
        .slice(0, Math.max(0, limit))
        .map((entry) => entry.item);
}

function castRolePriority(type?: string | null): number {
    switch (type) {
        case "Actor":
            return 0;
        case "Director":
            return 1;
        case "GuestStar":
            return 2;
        case "Writer":
            return 3;
        default:
            return 4;
    }
}

export type TopCast = {
    people: PersonalDiscoveryItem[];
    captions: Record<string, string>;
    heroTitles: Record<string, PersonalDiscoveryItem>;
};

export function topCastFromHistory(
    history: PersonalDiscoveryItem[],
    limit = 16,
    perTitle = 2,
): TopCast {
    if (limit <= 0) return { people: [], captions: {}, heroTitles: {} };
    type Acc = {
        id: string;
        name: string;
        imageTag: string | null;
        rolePriority: number;
        titles: Map<string, PersonalDiscoveryItem>;
        firstOrder: number;
    };
    const byId = new Map<string, Acc>();
    let order = 0;
    const seenItems = new Set<string>();
    for (const item of history) {
        if (missing(item) || seenItems.has(item.Id)) continue;
        seenItems.add(item.Id);
        const seenInItem = new Set<string>();
        for (const person of item.People ?? []) {
            const pid = (person.Id ?? "").trim();
            const pname = (person.Name ?? "").trim();
            if (!pid || !pname || seenInItem.has(pid)) continue;
            seenInItem.add(pid);
            const prio = castRolePriority(person.Type);
            const tag = person.PrimaryImageTag?.trim() || null;
            const existing = byId.get(pid);
            if (!existing) {
                const titles = new Map<string, PersonalDiscoveryItem>();
                titles.set(item.Name, item);
                byId.set(pid, {
                    id: pid,
                    name: pname,
                    imageTag: tag,
                    rolePriority: prio,
                    titles,
                    firstOrder: order++,
                });
            } else {
                if (existing.imageTag === null && tag !== null) existing.imageTag = tag;
                if (prio < existing.rolePriority) existing.rolePriority = prio;
                if (!existing.titles.has(item.Name)) existing.titles.set(item.Name, item);
            }
        }
    }
    const perSingleTitle = new Map<string, number>();
    const capPerTitle = Math.max(1, perTitle);
    const ranked = [...byId.values()]
        .sort((a, b) => {
            if (b.titles.size !== a.titles.size) return b.titles.size - a.titles.size;
            const aImg = a.imageTag !== null ? 1 : 0;
            const bImg = b.imageTag !== null ? 1 : 0;
            if (bImg !== aImg) return bImg - aImg;
            if (a.rolePriority !== b.rolePriority) return a.rolePriority - b.rolePriority;
            return a.firstOrder - b.firstOrder;
        })
        .filter((acc) => {
            if (acc.titles.size > 1) return true;
            const title = acc.titles.keys().next().value!;
            const count = perSingleTitle.get(title) ?? 0;
            if (count >= capPerTitle) return false;
            perSingleTitle.set(title, count + 1);
            return true;
        })
        .slice(0, limit);

    const people: PersonalDiscoveryItem[] = ranked.map((acc) => ({
        Id: acc.id,
        Name: acc.name,
        Type: "Person",
        ImageTags: acc.imageTag ? ({ Primary: acc.imageTag } as Record<string, string>) : {},
    }));
    const captions: Record<string, string> = {};
    const heroTitles: Record<string, PersonalDiscoveryItem> = {};
    for (const acc of ranked) {
        const firstTitle = acc.titles.keys().next().value!;
        captions[acc.id] =
            acc.titles.size > 1
                ? trn(acc.titles.size, "{n} title", "{n} titles")
                : // For translators: under an actor's face, the one title they are in.
                  tr("In {title}", { title: firstTitle });
        heroTitles[acc.id] = acc.titles.values().next().value!;
    }
    return { people, captions, heroTitles };
}

export function searchSuggestionItems(
    suggestions: PersonalDiscoveryItem[],
    popularUnwatched: PersonalDiscoveryItem[],
    nextUp: PersonalDiscoveryItem[] = [],
    limit = 16,
): PersonalDiscoveryItem[] {
    if (limit <= 0) return [];
    const seenIds = new Set<string>();
    const seenTitleKeys = new Set<string>();
    const primary: PersonalDiscoveryItem[] = [];
    for (const item of [...suggestions, ...popularUnwatched]) {
        if (primary.length >= limit) break;
        if (missing(item) || isWatched(item) || seenIds.has(item.Id)) continue;
        const titleKey = `${item.Type}\0${item.Name.trim().toLowerCase()}`;
        if (seenTitleKeys.has(titleKey)) continue;
        seenIds.add(item.Id);
        seenTitleKeys.add(titleKey);
        primary.push(item);
    }
    if (primary.length) return primary;
    const fallbackIds = new Set<string>();
    const fallback: PersonalDiscoveryItem[] = [];
    for (const item of nextUp) {
        if (fallback.length >= limit) break;
        if (missing(item) || fallbackIds.has(item.Id)) continue;
        fallbackIds.add(item.Id);
        fallback.push(item);
    }
    return fallback;
}

export function musicMostPlayedAlbumIds(
    playedTracks: PersonalDiscoveryItem[],
    limit = 16,
): string[] {
    if (limit <= 0) return [];
    const totals = new Map<string, { weight: number; order: number }>();
    let order = 0;
    const seen = new Set<string>();
    for (const track of playedTracks) {
        if (track.Type !== "Audio" || missing(track) || seen.has(track.Id)) continue;
        seen.add(track.Id);
        const albumId = (track.AlbumId ?? "").trim();
        if (!albumId) continue;
        const weight = Math.max(1, track.UserData?.PlayCount ?? 0);
        const prev = totals.get(albumId);
        if (prev) prev.weight += weight;
        else totals.set(albumId, { weight, order: order++ });
    }
    return [...totals.entries()]
        .sort((a, b) => b[1].weight - a[1].weight || a[1].order - b[1].order)
        .slice(0, limit)
        .map(([id]) => id);
}

export function musicMostPlayedArtistIds(
    playedTracks: PersonalDiscoveryItem[],
    limit = 16,
): string[] {
    if (limit <= 0) return [];
    const totals = new Map<string, { weight: number; order: number }>();
    let order = 0;
    const seen = new Set<string>();
    for (const track of playedTracks) {
        if (track.Type !== "Audio" || missing(track) || seen.has(track.Id)) continue;
        seen.add(track.Id);
        const credits = track.AlbumArtists?.length
            ? track.AlbumArtists
            : (track.ArtistItems ?? []);
        const weight = Math.max(1, track.UserData?.PlayCount ?? 0);
        const seenArtists = new Set<string>();
        for (const artist of credits) {
            const artistId = (artist.Id ?? "").trim();
            if (!artistId || seenArtists.has(artistId)) continue;
            seenArtists.add(artistId);
            const prev = totals.get(artistId);
            if (prev) prev.weight += weight;
            else totals.set(artistId, { weight, order: order++ });
        }
    }
    return [...totals.entries()]
        .sort((a, b) => b[1].weight - a[1].weight || a[1].order - b[1].order)
        .slice(0, limit)
        .map(([id]) => id);
}

export function musicInstantMixSeed(
    playedTracks: PersonalDiscoveryItem[],
    favorites: PersonalDiscoveryItem[],
    recentAlbums: PersonalDiscoveryItem[],
): PersonalDiscoveryItem | null {
    const valid = (i: PersonalDiscoveryItem) => !missing(i) && Boolean(i.Id.trim());
    return (
        playedTracks.find(valid) ??
        favorites.find(valid) ??
        recentAlbums.find(valid) ??
        null
    );
}
