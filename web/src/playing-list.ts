/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
// BROWSE-06: a long list goes on past its first titles while they play. The player's route holds what it began with;
// what is read since stands here, for the one list that plays.
import { useSyncExternalStore } from "react";
import { tr, type Item } from "@pictureshow/core";
import type { ListReader } from "../core/src/title-lists";
import { listQueue } from "../core/src/title-lists";
import type { PlayQueue } from "./catalog-base";

export function listStartFailed(): string {
    return tr("Couldn't reach the server to play this. Try again.");
}
export function listCutShort(): string {
    return tr("Couldn't reach the server to play the rest of this list.");
}
export const LIST_START_FAILED = listStartFailed(),
    LIST_CUT_SHORT = listCutShort();
/** Only so that a broken answer can't be read for ever. */
const LONGEST = 10_000,
    PAUSES = [3_000, 10_000, 30_000, 60_000];

export type Rest = Pick<PlayQueue, "ids" | "titles" | "keys"> & {
    /** More of it is still being read, or asked for again. */
    unread: boolean;
    /** The server never gave the rest, and the player hasn't said so yet. */
    cutShort: boolean;
};
let held: { list: string; rest: Rest } | undefined,
    newest = 0;
const listeners = new Set<() => void>();
const set = (list: string, rest: Rest) => {
    held = { list, rest };
    listeners.forEach((listen) => listen());
};
const restOf = (queue?: PlayQueue) =>
    queue?.list && held?.list === queue.list ? held.rest : undefined;
/** The queue with all of its list that has been read by now. */
export function wholeQueue(queue: PlayQueue): PlayQueue {
    const rest = restOf(queue);
    return rest && rest.ids.length > queue.ids.length
        ? { ...queue, ids: rest.ids, titles: rest.titles, keys: rest.keys }
        : queue;
}
export function usePlayingList(queue?: PlayQueue) {
    const rest = useSyncExternalStore(
        (listen) => {
            listeners.add(listen);
            return () => void listeners.delete(listen);
        },
        () => restOf(queue),
    );
    return { queue: queue && wholeQueue(queue), rest };
}
/** The player has said that the rest can't be read. */
export function saidCutShort(queue?: PlayQueue) {
    const rest = restOf(queue);
    if (rest) set(queue!.list!, { ...rest, cutShort: false });
}
/** The player is closed, so nothing waits for the rest. */
export function stopReading() {
    held = undefined;
}
/** Another title of the list, once it is read; undefined when there is none within `ms`. */
export function oneMore(queue: PlayQueue, ms: number) {
    return new Promise<string | undefined>((done) => {
        const look = () => {
                const more = wholeQueue(queue).ids[queue.index + 1];
                if (more || !restOf(queue)?.unread) end(more);
            },
            end = (more?: string) => {
                clearTimeout(late);
                listeners.delete(look);
                done(more);
            },
            late = setTimeout(end, ms);
        listeners.add(look);
        look();
    });
}
/** Reads the rest of a list whose first titles, `first`, play now. A server away for a moment is asked again. */
export function goOnReading<T extends Item & { IsFolder?: boolean }>(
    reader: ListReader<T>,
    first: T[],
    keys?: (titles: T[]) => string[],
) {
    const list = String(++newest),
        known = first.map((t) => t.Id),
        put = (titles: T[], unread: boolean, cutShort = false) =>
            set(list, {
                ids: titles.map((t) => t.Id),
                titles,
                keys: keys?.(titles),
                unread,
                cutShort,
            }),
        playing = () => held?.list === list;
    let now = first;
    put(now, !reader.finished);
    void (async () => {
        for (let had = 0, tries = 0; !reader.finished;) {
            const all = await reader.read(LONGEST),
                longer = listQueue(all, 0, LONGEST);
            if (!playing()) return;
            // Anything that doesn't begin with what plays would move the place under the viewer.
            if (known.every((id, i) => longer[i]?.Id === id)) now = longer;
            put(now, reader.stalled);
            if (!reader.stalled) return;
            if (all.length > had) tries = 0;
            had = all.length;
            const pause = PAUSES[tries++];
            if (pause === undefined) return put(now, false, true);
            await new Promise((done) => setTimeout(done, pause));
            if (!playing()) return;
        }
    })();
    return list;
}
