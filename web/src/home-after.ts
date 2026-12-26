/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
// HOME-30: Home right after watching. Until the server's rows come from after a stop, what this browser just played is
// laid over them: a started title stands first, a finished one gives way to the episode after it.
import type { Item } from "@pictureshow/core";
import {
    detailDisplayedUserData,
    type ReportedStop,
} from "../core/src/detail-return";
import type { HomeItem, HomeRow } from "../core/src/home";

export type JustPlayed = {
    item: Item;
    stop: ReportedStop;
    /** When, in ms since 1970. */
    at: number;
    /** The show's episode after it: null when it has none, undefined when the player never learned. */
    next?: Item | null;
};
/** The rows as they came from the server, with these viewings, oldest first, over them; and what dates the new cards. */
export function rowsAfter(rows: HomeRow[], played: JustPlayed[]) {
    const showWatched: Record<string, string> = {},
        history: HomeItem[] = [];
    let raw = rows;
    for (const { item, stop, at, next } of played) {
        const LastPlayedDate = new Date(at).toISOString(),
            known = (one: Item) =>
                raw.flatMap((r) => r.items).find((i) => i.Id === one.Id) ??
                (one as HomeItem),
            card = known(item),
            seen: HomeItem = {
                ...card,
                UserData: {
                    ...detailDisplayedUserData(card.UserData ?? {}, stop, true),
                    LastPlayedDate,
                },
            },
            started = !stop.ended && stop.positionTicks > 0,
            show = item.Type === "Episode" ? item.SeriesId : undefined,
            following = next && known(next);
        if (stop.ended) history.push(seen);
        if (following) showWatched[following.Id] = LastPlayedDate;
        const change = (key: string, items: HomeItem[]) => {
            if (key === "resume")
                return [
                    ...(started ? [seen] : []),
                    ...items.filter((i) => i.Id !== item.Id),
                ];
            if (key === "nextup" && stop.ended)
                return [
                    ...(following ? [following] : []),
                    ...items.filter(
                        (i) =>
                            i.Id !== item.Id &&
                            (next === undefined ||
                                !show ||
                                i.SeriesId !== show),
                    ),
                ];
            return items.map((i) =>
                i.Id === item.Id ? { ...i, UserData: seen.UserData } : i,
            );
        };
        raw = raw.map((r) => ({ ...r, items: change(r.key, r.items) }));
    }
    return { raw, showWatched, history };
}
