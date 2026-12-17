/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
import { encode, type Jellyfin } from "@pictureshow/core";
import type { HomeItem } from "../core/src/home";

const showDates = new Map<string, Record<string, string>>();
const storagePrefix = (client: Jellyfin) =>
    "pictureshow.home.showWatched:" +
    JSON.stringify([client.server.url, client.account!.user.Id]) +
    ":";

export function showDatesFor(client: Jellyfin) {
    const prefix = storagePrefix(client);
    let dates = showDates.get(prefix);
    if (!dates) {
        dates = Object.create(null) as Record<string, string>;
        showDates.set(prefix, dates);
    }
    return dates;
}

export function clearShowDates(client: Jellyfin) {
    const prefix = storagePrefix(client);
    showDates.delete(prefix);
    try {
        for (let i = sessionStorage.length - 1; i >= 0; i--) {
            const key = sessionStorage.key(i);
            if (key?.startsWith(prefix)) sessionStorage.removeItem(key);
        }
    } catch {
        /* Storage is optional. */
    }
}

export async function dateNextEpisodes(
    client: Jellyfin,
    next: HomeItem[],
    dates: Record<string, string>,
) {
    const prefix = storagePrefix(client);
    const groups = new Map<string, string[]>();
    const seen = new Set<string>();
    for (const item of next) {
        if (
            (item.Type && item.Type !== "Episode") ||
            !item.SeriesId?.trim() ||
            (item.UserData?.PlaybackPositionTicks ?? 0) > 0 ||
            seen.has(item.Id)
        )
            continue;
        seen.add(item.Id);
        const copies = groups.get(item.SeriesId);
        if (copies) copies.push(item.Id);
        else groups.set(item.SeriesId, [item.Id]);
    }
    let reads = 0;
    await Promise.all(
        [...groups].map(async ([series, episodes]) => {
            let date: string | undefined;
            for (const id of episodes) {
                if (!dates[id]) {
                    try {
                        const cached = sessionStorage.getItem(prefix + id);
                        if (cached) dates[id] = cached;
                    } catch {
                        /* The in-memory cache still covers returns to Home. */
                    }
                }
                date ??= dates[id];
            }
            if (!date) {
                if (reads >= 24) return;
                reads++;
                const page = await client
                    .catalog<{ Items: HomeItem[] }>(
                        "Items?parentId=" +
                            encode(series) +
                            "&includeItemTypes=Episode&recursive=true&sortBy=DatePlayed&sortOrder=Descending&limit=1" +
                            "&fields=&enableUserData=true&enableImages=false&enableTotalRecordCount=false",
                        1200,
                    )
                    .catch(() => undefined);
                date = page?.Items?.[0]?.UserData?.LastPlayedDate?.trim();
            }
            // A read from before a watch change must never repopulate the cache.
            if (!date || showDates.get(prefix) !== dates) return;
            for (const id of episodes) {
                if (dates[id] === date) continue;
                dates[id] = date;
                try {
                    sessionStorage.setItem(prefix + id, date);
                } catch {
                    /* Storage is optional. */
                }
            }
        }),
    );
}
