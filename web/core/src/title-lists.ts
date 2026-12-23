/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
// The pages that hold titles, and what plays from them (`spec/vectors/title-lists.json`).
import { missing } from "./discovery";
import { playItem, type FamilyItem } from "./detail-family";

/** BROWSE-06: most titles one Play or Shuffle holds. */
export const LIST_LIMIT = 300;

/** CAT-06b: the episode a season page is about: the one rested on, else the one the season plays. */
export function seasonPageEpisode<T extends FamilyItem>(
    season: T | undefined,
    episodes: T[],
    shown: string | null | undefined,
    nextUp: T[] = [],
): T | null {
    if (season?.Type !== "Season") return null;
    return (
        episodes.find((e) => e.Id === shown && !missing(e)) ??
        playItem(season, nextUp, episodes)
    );
}
/** CAT-06a: a show's Next up without the episode its Play already names. */
export const seriesNextUp = <T extends FamilyItem>(
    nextUp: T[],
    playing?: string | null,
) => nextUp.filter((i) => i.Id !== playing);

const KINDS: [key: string, title: string, types: string[]][] = [
    ["movies", "Movies", ["Movie"]],
    ["shows", "Shows", ["Series"]],
    ["seasons", "Seasons", ["Season"]],
    ["episodes", "Episodes", ["Episode"]],
    ["videos", "Videos", ["Video", "MusicVideo", "Trailer"]],
    ["collections", "Collections", ["BoxSet"]],
    ["playlists", "Playlists", ["Playlist"]],
    ["albums", "Albums", ["MusicAlbum"]],
    ["songs", "Songs", ["Audio"]],
];
/** BROWSE-12: a collection's titles as rows by kind, each in the order the server gave. */
export function collectionRows<T extends FamilyItem>(items: T[]) {
    const rest = items.filter((i) => !KINDS.some(([, , t]) => t.includes(i.Type)));
    return [
        ...KINDS.map(([key, title, types]) => ({
            key,
            title,
            items: items.filter((i) => types.includes(i.Type)),
        })),
        { key: "more", title: "More", items: rest },
    ].filter((r) => r.items.length);
}

/** A kind's own page: its name and the types it asks the server for. */
export function kindTypes(kind: string) {
    const own = KINDS.find(([key]) => key === kind);
    return own && { title: own[1], types: own[2] };
}

type Listed = FamilyItem & { IsFolder?: boolean };
/** Whether a list can start this title in the video player. */
export const playsInList = (i: Listed) =>
    !i.IsFolder &&
    !missing(i) &&
    ["Movie", "Episode", "Video", "MusicVideo"].includes(i.Type);
/** BROWSE-06: what plays from place `from` on; a title twice in a row plays once. */
export function listQueue<T extends Listed>(titles: T[], from = 0): T[] {
    const queue: T[] = [];
    for (const title of titles.slice(Math.max(0, from)))
        if (playsInList(title) && queue.at(-1)?.Id !== title.Id)
            queue.push(title);
    return queue.slice(0, LIST_LIMIT);
}
/** BROWSE-06: where a list stands once `playing` is on screen, looking on from `at`. */
export function listPlace(queue: string[], at: number, playing: string) {
    const found = queue.indexOf(playing, Math.max(0, at));
    return found < 0 ? at : found;
}
export function listCountLabel(items: FamilyItem[], total: number) {
    const types = [...new Set(items.map((i) => i.Type))],
        one = types.length === 1 && items.length >= total ? types[0] : "";
    const noun =
        (
            {
                Movie: "movie",
                Episode: "episode",
                Series: "show",
                Video: "video",
                MusicVideo: "video",
            } as Record<string, string>
        )[one] ?? "title";
    return `${total} ${noun}${total === 1 ? "" : "s"}`;
}
/** How long a list runs; unlike one title's length it may pass a day. */
export function listLengthLabel(ticks: number) {
    const minutes = Math.floor((ticks + 3e8) / 6e8);
    if (minutes <= 0) return "";
    if (minutes < 60) return `${minutes}m`;
    return minutes % 60 === 0 || minutes >= 6000
        ? `${Math.floor((minutes + 30) / 60)}h`
        : `${Math.floor(minutes / 60)}h ${minutes % 60}m`;
}
