/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
// The pages that hold titles, and what plays from them (`spec/vectors/title-lists.json`).
import { missing } from "./discovery";
import { playItem, type FamilyItem } from "./detail-family";
import { tr, trIn, trn } from "./words";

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
/**
 * CAT-06b: the episode a show's page is about while `season` is open: the one rested on, else what the show plays next,
 * else, with another season open, what that one plays.
 */
export function showPageEpisode<T extends FamilyItem>(
    title: T,
    season: T | undefined,
    episodes: T[],
    shown: string | null | undefined,
    nextUp: T[] = [],
): T | null {
    if (title.Type !== "Series")
        return seasonPageEpisode(season ?? title, episodes, shown, nextUp);
    const rested = episodes.find((e) => e.Id === shown && !missing(e)),
        next = (nextUp[0] as { SeasonId?: string } | undefined)?.SeasonId,
        elsewhere = !!season && !!next && next !== season.Id;
    return (
        rested ??
        playItem(
            elsewhere && episodes.length ? season : title,
            nextUp,
            episodes,
        )
    );
}
/** CAT-06a: a show's Next up without the episode its Play already names. */
export const seriesNextUp = <T extends FamilyItem>(
    nextUp: T[],
    playing?: string | null,
) => nextUp.filter((i) => i.Id !== playing);

const KINDS: [key: string, title: () => string, types: string[]][] = [
    ["movies", () => tr("Movies"), ["Movie"]],
    [
        "shows",
        () =>
            // For translators: series on television, a heading over them.
            tr("Shows"),
        ["Series"],
    ],
    ["seasons", () => tr("Seasons"), ["Season"]],
    ["episodes", () => tr("Episodes"), ["Episode"]],
    ["videos", () => tr("Videos"), ["Video", "MusicVideo", "Trailer"]],
    ["collections", () => tr("Collections"), ["BoxSet"]],
    ["playlists", () => tr("Playlists"), ["Playlist"]],
    ["albums", () => tr("Albums"), ["MusicAlbum"]],
    ["songs", () => tr("Songs"), ["Audio"]],
];
/** BROWSE-12: a collection's titles as rows by kind, each in the order the server gave. */
export function collectionRows<T extends FamilyItem>(items: T[]) {
    const rest = items.filter(
        (i) => !KINDS.some(([, , t]) => t.includes(i.Type)),
    );
    return [
        ...KINDS.map(([key, title, types]) => ({
            key,
            title: title(),
            items: items.filter((i) => types.includes(i.Type)),
        })),
        { key: "more", title: trIn("other titles", "More"), items: rest },
    ].filter((r) => r.items.length);
}

/** A kind's own page: its name and the types it asks the server for. */
export function kindTypes(kind: string) {
    const own = KINDS.find(([key]) => key === kind);
    return own && { title: own[1](), types: own[2] };
}

type Listed = FamilyItem & { IsFolder?: boolean };
/** Whether a list can start this title in the video player. */
export const playsInList = (i: Listed) =>
    !i.IsFolder &&
    !missing(i) &&
    ["Movie", "Episode", "Video", "MusicVideo"].includes(i.Type);
/** BROWSE-06: what plays from place `from` on; a title twice in a row plays once. */
export function listQueue<T extends Listed>(
    titles: T[],
    from = 0,
    limit = LIST_LIMIT,
): T[] {
    const queue: T[] = [];
    for (const title of titles.slice(Math.max(0, from)))
        if (playsInList(title) && queue.at(-1)?.Id !== title.Id)
            queue.push(title);
    return queue.slice(0, limit);
}
/**
 * BROWSE-06: a list's titles in order, shows and collections inside it part by part. `page` gives a part, or null when the
 * server can't; the next `read` then goes on from there.
 */
export class ListReader<T extends Listed> {
    private out: T[] = [];
    private next = 0;
    private offset = 0;
    private specials: T[] = [];
    private begun = false;
    stalled = false;
    /** The place in the list each title came from; one that stands there twice has two. */
    readonly places = new Map<T, number>();
    constructor(
        private titles: T[],
        private page: (
            title: T,
            offset: number,
        ) => Promise<{ items: T[]; total: number } | null>,
    ) {}
    get finished() {
        return this.next >= this.titles.length;
    }
    /** Nothing before the part that couldn't be read can play. */
    get failed() {
        return this.stalled && !this.out.some(playsInList);
    }
    /** Everything read so far, once `count` titles that can play are in it or the list has ended. */
    async read(count: number) {
        this.stalled = false;
        while (
            !this.finished &&
            !this.stalled &&
            this.out.filter(playsInList).length < count
        ) {
            const title = this.titles[this.next];
            if (title.IsFolder || ["Series", "Season"].includes(title.Type))
                await this.part(title);
            else {
                this.add([title]);
                this.next++;
            }
        }
        return [...this.out];
    }
    private add(titles: T[]) {
        for (const title of titles) {
            const own = { ...title };
            this.places.set(own, this.next);
            this.out.push(own);
        }
    }
    private async part(title: T) {
        const found = await this.page(title, this.offset);
        if (!found) {
            this.stalled = true;
            return;
        }
        this.offset += found.items.length;
        // Specials would come first, before a show has begun; a show of nothing else still plays them.
        const here = found.items.filter((i) => !missing(i)),
            early = (i: T) =>
                title.Type === "Series" && i.ParentIndexNumber === 0,
            own = here.filter((i) => !early(i));
        this.specials.push(...here.filter(early));
        this.begun ||= own.length > 0;
        this.add(own);
        if (!found.items.length || this.offset >= found.total) {
            if (!this.begun) this.add(this.specials);
            this.next++;
            this.offset = 0;
            this.specials = [];
            this.begun = false;
        }
    }
}
/** BROWSE-06: where a list stands once `playing` is on screen, looking on from `at`. */
export function listPlace(queue: string[], at: number, playing: string) {
    const found = queue.indexOf(playing, Math.max(0, at));
    return found < 0 ? at : found;
}
export function listCountLabel(items: FamilyItem[], total: number) {
    const types = [...new Set(items.map((i) => i.Type))],
        one = types.length === 1 && items.length >= total ? types[0] : "";
    switch (one) {
        case "Movie":
            return trn(total, "{n} movie", "{n} movies");
        case "Episode":
            return trn(total, "{n} episode", "{n} episodes");
        case "Series":
            return trn(total, "{n} show", "{n} shows");
        case "Video":
        case "MusicVideo":
            return trn(total, "{n} video", "{n} videos");
        default:
            return trn(total, "{n} title", "{n} titles");
    }
}
/** How long a list runs; unlike one title's length it may pass a day. */
export function listLengthLabel(ticks: number) {
    const minutes = Math.floor((ticks + 3e8) / 6e8);
    if (minutes <= 0) return "";
    if (minutes < 60)
        // For translators: a length of time, h for hours, m for minutes and s for seconds, as short as it can be.
        return tr("{m}m", { m: minutes });
    if (minutes % 60 === 0 || minutes >= 6000)
        // For translators: a length in hours, as short as it can be.
        return tr("{h}h", { h: Math.floor((minutes + 30) / 60) });
    // For translators: a length in hours and minutes, as short as it can be.
    return tr("{h}h {m}m", {
        h: Math.floor(minutes / 60),
        m: minutes % 60,
    });
}
