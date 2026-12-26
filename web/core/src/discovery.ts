/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
import { encode, type Item } from "./index";
import { tr } from "./words";

export interface DiscoveryItem extends Item {
    LocationType?: string;
    ParentId?: string;
    ExtraType?: string;
    RemoteTrailers?: { Url?: string; Name?: string }[];
}
export const missing = (item: DiscoveryItem) =>
    item.LocationType?.toLowerCase() === "virtual";
export function discoveryReads(type: string) {
    const trailers = type === "Movie" || type === "Series";
    return {
        trailers,
        extras: trailers || type === "Episode",
        similar: trailers,
    };
}
export function youTubeId(url: string) {
    try {
        const parsed = new URL(url.trim());
        if (!["http:", "https:"].includes(parsed.protocol)) return null;
        const host = parsed.hostname.replace(/^www\./, "").replace(/^m\./, "");
        const [kind, value] = parsed.pathname.split("/").filter(Boolean);
        let id: string | null = null;
        if (host === "youtu.be") id = kind;
        if (
            [
                "youtube.com",
                "youtube-nocookie.com",
                "music.youtube.com",
            ].includes(host)
        )
            id =
                kind === "watch"
                    ? parsed.searchParams.get("v")
                    : ["embed", "shorts", "v", "live"].includes(kind)
                      ? value
                      : null;
        return id && /^[A-Za-z0-9_-]{11}$/.test(id) ? id : null;
    } catch {
        return null;
    }
}
/**
 * CAT-30a: the picture an online trailer's own address gives its card: none, whatever the address. Asking YouTube for a
 * still would tell it which titles somebody looks at, so nothing outside is asked before a trailer is opened.
 */
export function trailerThumbnail(_url: string): string | null {
    return null;
}
/** CAT-30a: the tag of the title's second backdrop, for its online trailers; the first one is behind the page. */
export function secondBackdrop(item: { BackdropImageTags?: string[] }) {
    const [first, second] = item.BackdropImageTags ?? [];
    return second?.trim() && second !== first ? second : null;
}
/** A dim, slightly coloured gradient for a card that has no picture; the same title always has the same. */
export function placeholderTint(seed: string) {
    let hash = 0;
    for (let i = 0; i < seed.length; i++)
        hash = (hash * 31 + seed.charCodeAt(i)) | 0;
    const hue = (hash & 0x7fffffff) % 360;
    // Not shown: CSS gradient value.
    return `linear-gradient(135deg, hsl(${hue} 28% 22%), hsl(${(hue + 24) % 360} 30% 14%))`;
}
export function trailerChoices(
    local: DiscoveryItem[],
    remote: NonNullable<DiscoveryItem["RemoteTrailers"]>,
) {
    const seen = new Set<string>();
    const choices: {
        key: string;
        title: string;
        itemId: string | null;
        url: string | null;
        youTubeId: string | null;
    }[] = [];
    let count = 0;
    const unnamed = () =>
        ++count === 1 ? tr("Trailer") : tr("Trailer {n}", { n: count });
    for (const item of local) {
        if (missing(item) || seen.has(item.Id)) continue;
        seen.add(item.Id);
        choices.push({
            key: "local:" + item.Id,
            title:
                item.Name?.trim() && item.Name !== "Untitled"
                    ? item.Name
                    : unnamed(),
            itemId: item.Id,
            url: null,
            youTubeId: null,
        });
    }
    seen.clear();
    for (const entry of remote) {
        const url = entry.Url?.trim();
        if (!url) continue;
        try {
            if (!["https:", "http:"].includes(new URL(url).protocol)) continue;
        } catch {
            continue;
        }
        const id = youTubeId(url);
        const key = "remote:" + (id ?? url);
        if (seen.has(key)) continue;
        seen.add(key);
        choices.push({
            key,
            title: entry.Name?.trim() || unnamed(),
            itemId: null,
            url,
            youTubeId: id,
        });
    }
    return choices;
}
const EXTRA_ORDER = [
    "BehindTheScenes",
    "Featurette",
    "Interview",
    "DeletedScene",
    "Scene",
    "Short",
    "Clip",
    "Unknown",
];
export function extraLabel(kind?: string): string | null {
    switch (kind ?? "Unknown") {
        case "BehindTheScenes":
            // For translators: a kind of bonus video, on its card.
            return tr("Behind the scenes");
        case "Featurette":
            // For translators: a short film about the film, on its card.
            return tr("Featurette");
        case "Interview":
            return tr("Interview");
        case "DeletedScene":
            return tr("Deleted scene");
        case "Scene":
            // For translators: a kind of bonus video, on its card.
            return tr("Scene");
        case "Short":
            // For translators: a short film.
            return tr("Short");
        case "Clip":
            // For translators: a piece of video.
            return tr("Clip");
        case "Unknown":
            // For translators: a bonus video of no particular kind.
            return tr("Extra");
        default:
            return null;
    }
}
export function extras<T extends DiscoveryItem>(items: T[]) {
    const seen = new Set<string>();
    return items
        .filter((item) => {
            if (missing(item) || seen.has(item.Id)) return false;
            seen.add(item.Id);
            return EXTRA_ORDER.includes(item.ExtraType ?? "Unknown");
        })
        .sort(
            (a, b) =>
                EXTRA_ORDER.indexOf(a.ExtraType ?? "Unknown") -
                EXTRA_ORDER.indexOf(b.ExtraType ?? "Unknown"),
        );
}
export function similarItems<T extends DiscoveryItem>(
    self: T,
    others: T[],
    limit = 12,
) {
    const identity = (i: T) =>
        JSON.stringify([i.Name.toLowerCase(), i.ProductionYear]);
    const names = new Set([identity(self)]),
        ids = new Set([self.Id]);
    return others
        .filter((i) => {
            if (missing(i) || ids.has(i.Id) || names.has(identity(i)))
                return false;
            ids.add(i.Id);
            names.add(identity(i));
            return true;
        })
        .slice(0, Math.max(0, limit));
}
export function photoStep(
    index: number,
    count: number,
    forward: boolean,
    slideshow: boolean,
) {
    if (count < 1) return null;
    const next = Math.max(0, Math.min(count - 1, index)) + (forward ? 1 : -1);
    if (next >= 0 && next < count) return next;
    return forward && slideshow && count > 1 ? 0 : null;
}
export function photoPath(item: Item, width: number, height: number) {
    const tag = item.ImageTags?.Primary;
    return tag?.trim()
        ? `Items/${encode(item.Id)}/Images/Primary?tag=${encode(tag)}&maxWidth=${Math.max(1, width)}&maxHeight=${Math.max(1, height)}&quality=90`
        : null;
}
export const catalogFields =
    "Overview,Genres,PrimaryImageAspectRatio,ChildCount,RecursiveItemCount,MediaSourceCount";
export function discoveryRequest(
    kind: "trailers" | "extras" | "similar",
    id: string,
) {
    const path = "Items/" + encode(id) + "/";
    if (kind === "similar")
        return {
            path: path + "Similar",
            query: { limit: "16", fields: catalogFields } as Record<
                string,
                string
            >,
        };
    return {
        path: path + (kind === "extras" ? "SpecialFeatures" : "LocalTrailers"),
        query: {} as Record<string, string>,
    };
}
export function photoRequest(
    parentId: string,
    sortBy: string,
    descending: boolean,
) {
    return {
        path: "Items",
        query: {
            parentId,
            includeItemTypes: "Photo",
            sortBy,
            sortOrder: descending ? "Descending" : "Ascending",
            limit: "1000",
        },
    };
}

export type StillWatchingPolicy =
    "Off" | "TwoEpisodes" | "ThreeEpisodes" | "FiveEpisodes" | "EightEpisodes";

const STILL_WATCHING_THRESHOLDS: Record<
    StillWatchingPolicy,
    { episodes: number; minutes: number }
> = {
    Off: { episodes: 0, minutes: 0 },
    TwoEpisodes: { episodes: 2, minutes: 60 },
    ThreeEpisodes: { episodes: 3, minutes: 90 },
    FiveEpisodes: { episodes: 5, minutes: 150 },
    EightEpisodes: { episodes: 8, minutes: 240 },
};

export function stillWatchingDue(
    policy: StillWatchingPolicy,
    episodesInARow: number,
    minutesSinceInput: number,
): boolean {
    if (policy === "Off") return false;
    const threshold = STILL_WATCHING_THRESHOLDS[policy];
    return (
        episodesInARow >= threshold.episodes ||
        minutesSinceInput >= threshold.minutes
    );
}

export type ScreensaverItem = DiscoveryItem & {
    BackdropImageTags?: string[];
    OfficialRating?: string;
};

export function screensaverArt<T extends ScreensaverItem>(
    items: T[],
    maxAge: number | null | undefined,
    ratingAge: (rating: string) => number | null | undefined,
): T[] {
    const seen = new Set<string>();
    const out: T[] = [];
    for (const item of items) {
        if (
            seen.has(item.Id) ||
            missing(item) ||
            !item.BackdropImageTags?.some((t) => t.trim().length > 0)
        ) {
            continue;
        }
        if (maxAge != null) {
            const age = item.OfficialRating
                ? ratingAge(item.OfficialRating)
                : null;
            if (age == null || age > maxAge) continue;
        }
        seen.add(item.Id);
        out.push(item);
    }
    return out;
}
