/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
// BROWSE-06: a reload in the middle of a title opens the player again where it was, with the list it played from. Kept in
// this tab only: ids and places, nothing of the titles themselves.
import { encode, type Item, type Jellyfin } from "@pictureshow/core";
import type { PlayQueue } from "./catalog-base";
import { wholeQueue } from "./playing-list";

const KEY = "pictureshow.playing",
    /** Later than this the server knows the place better: it may have gone on somewhere else. */
    SOON_MS = 60_000,
    /** Most titles of a list that are read again, and how many of them before the one that plays. */
    MOST = 1000,
    BEFORE = 200,
    PAGE = 100;
type Kept = {
    of: string;
    at: number;
    id: string;
    position: number;
    paused: boolean;
    queue?: Pick<PlayQueue, "ids" | "index" | "name" | "keys">;
};

/** The page is going: this is what plays in it. */
export function keepPlaying(
    of: string,
    id: string,
    position: number,
    paused: boolean,
    playing?: PlayQueue,
) {
    const whole = playing && wholeQueue(playing),
        kept: Kept = {
            of,
            at: Date.now(),
            id,
            position,
            paused,
            queue: whole && {
                ids: whole.ids,
                index: whole.index,
                name: whole.name,
                keys: whole.keys,
            },
        };
    try {
        sessionStorage.setItem(KEY, JSON.stringify(kept));
    } catch {}
}
/** What played in this tab when it was reloaded, once. Another tab made from this one doesn't play it too. */
export function takePlaying(of: string | undefined): Kept | undefined {
    try {
        const text = sessionStorage.getItem(KEY);
        sessionStorage.removeItem(KEY);
        const [navigation] = performance.getEntriesByType(
            "navigation",
        ) as PerformanceNavigationTiming[];
        if (!text || navigation?.type !== "reload") return;
        const kept = JSON.parse(text) as Kept;
        return kept.of === of &&
            /^[-a-zA-Z0-9_]{1,128}$/.test(kept.id) &&
            Number.isFinite(kept.position)
            ? kept
            : undefined;
    } catch {
        return;
    }
}
/** The player's route for it, read afresh; undefined when the title is gone. */
export async function playingRoute(client: Jellyfin, kept: Kept) {
    const reading = client.detail(kept.id),
        soon = Date.now() - kept.at < SOON_MS;
    reading.catch(() => {});
    let queue: PlayQueue | undefined;
    if (kept.queue) {
        const { index, name, keys } = kept.queue,
            from = Math.max(0, index - BEFORE),
            ids = kept.queue.ids.slice(from, from + MOST),
            found = new Map<string, Item>();
        await Promise.all(
            Array.from({ length: Math.ceil(ids.length / PAGE) }, (_, n) =>
                client
                    .catalog<{
                        Items: Item[];
                    }>(
                        `Items?ids=${encode(ids.slice(n * PAGE, (n + 1) * PAGE).join(","))}&fields=Overview&enableUserData=true`,
                    )
                    .then(({ Items }) =>
                        Items.forEach((i) => found.set(i.Id, i)),
                    ),
            ),
        );
        const item = await reading;
        found.set(item.Id, found.get(item.Id) ?? item);
        const left = ids
                .map((id, n) => ({ id, was: from + n }))
                .filter(({ id }) => found.has(id)),
            now = left.findIndex(({ was }) => was === index);
        if (now >= 0)
            queue = {
                ids: left.map(({ id }) => id),
                titles: left.map(({ id }) => found.get(id)!),
                index: now,
                name,
                keys: keys && left.map(({ was }) => keys[was]),
            };
    }
    return {
        kind: "player" as const,
        item: await reading,
        start: kept.position,
        resume: !soon,
        paused: kept.paused,
        queue,
    };
}
