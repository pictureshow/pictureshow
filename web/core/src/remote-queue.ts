/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
import { reduceQueue } from "./control";

export type RemoteQueueState = {
    queue: Record<string, any>;
    sequence: number;
    current: string | null;
    upNext: string[];
};

export type RemoteQueueEvent = {
    op: string;
    items?: string[];
    watching?: string | null;
    item?: string | null;
};

function normState(state: Partial<RemoteQueueState> & { queue: Record<string, any> }): RemoteQueueState {
    const q = state.queue;
    return {
        queue: q,
        sequence: state.sequence ?? 0,
        current: state.current ?? null,
        upNext: [...(state.upNext ?? [])],
    };
}

function clearQueue(s: RemoteQueueState): RemoteQueueState {
    const nextRev = (BigInt(s.queue.revision ?? "0") + 1n).toString();
    return {
        ...s,
        queue: {
            server: s.queue.server,
            viewer: s.queue.viewer,
            entries: [],
            order: [],
            current: null,
            history: [],
            visited: [],
            positionTicks: "0",
            paused: true,
            repeat: "off",
            shuffled: false,
            revision: nextRev,
            generation: "0",
            completion: "0",
            operations: [],
            failed: [],
            automatic: [],
        },
    };
}

function edit(
    s: RemoteQueueState,
    op: string,
    entries: string[] = [],
    automatic: string[] = [],
): RemoteQueueState {
    let sequence = s.sequence;
    const made = (items: string[]) =>
        items.map((media) => ({ id: `r${++sequence}`, media }));
    const q = s.queue;
    const event: Record<string, unknown> = {
        op,
        revision: q.revision ?? "0",
        generation: q.generation ?? "0",
    };
    if (op === "play-now" || op === "play-next" || op === "append") {
        event.entries = made(entries);
        event.automatic = made(automatic);
    } else if (op === "next" || op === "end" || op === "error") {
        event.completion = q.completion ?? "0";
    }
    const reduced = reduceQueue(q, event);
    return { ...s, queue: reduced.queue, sequence };
}

function open(s: RemoteQueueState, items: string[]): RemoteQueueState {
    if (!items.length) return s;
    const first = items[0];
    const rest = items.filter((item, index) => index > 0 && item !== items[index - 1]);
    return edit(s, "play-now", [first], rest);
}

function repeatsNeighbour(
    q: Record<string, any>,
    named: string,
    next: boolean,
): boolean {
    const media = new Map<string, string>(
        (q.entries ?? []).map((e: { id: string; media: string }) => [e.id, e.media]),
    );
    const order: string[] = q.order ?? [];
    const automatic = new Set<string>(q.automatic ?? []);
    const currentIdx = q.current != null ? order.indexOf(q.current) : -1;
    const upcoming = order
        .slice(currentIdx + 1)
        .filter((id) => !automatic.has(id) || media.get(id) !== named);
    let at: number;
    if (next) {
        at = 0;
    } else {
        const firstAuto = upcoming.findIndex((id) => automatic.has(id));
        at = firstAuto >= 0 ? firstAuto : upcoming.length;
    }
    const before = at - 1 >= 0 ? upcoming[at - 1] : q.current;
    return media.get(before) === named || media.get(upcoming[at]) === named;
}

function add(
    s: RemoteQueueState,
    watching: string,
    items: string[],
    next: boolean,
): RemoteQueueState {
    if (!items.length) return s;
    const named = items[0];
    const adopted = s.current === watching ? s : open(s, [watching]);
    const entries = repeatsNeighbour(adopted.queue, named, next) ? [] : [named];
    return edit(
        adopted,
        next ? "play-next" : "append",
        entries,
        items.slice(1),
    );
}

export function reduceRemoteQueue(
    state: Partial<RemoteQueueState> & { queue: Record<string, any> },
    event: RemoteQueueEvent,
): RemoteQueueState {
    const s = normState(state);
    const items = event.items ?? [];
    let next: RemoteQueueState;
    switch (event.op) {
        case "open":
            next = open(s, items);
            break;
        case "add-next":
            next = add(s, event.watching!, items, true);
            break;
        case "add-last":
            next = add(s, event.watching!, items, false);
            break;
        case "previous":
            next = s.queue.current == null ? s : edit(s, "previous");
            break;
        case "observed": {
            const item = event.item!;
            if (item === s.current) next = s;
            else if (item === s.upNext[0]) next = edit(s, "next");
            else next = clearQueue(s);
            break;
        }
        case "clear":
            next = clearQueue(s);
            break;
        default:
            throw new Error(`Unknown remote-queue operation: ${event.op}`);
    }
    const q = next.queue;
    const media = new Map<string, string>(
        (q.entries ?? []).map((e: { id: string; media: string }) => [e.id, e.media]),
    );
    const order: string[] = q.order ?? [];
    const currentIdx = q.current != null ? order.indexOf(q.current) : -1;
    const current = q.current != null ? (media.get(q.current) ?? null) : null;
    const upNext = order
        .slice(currentIdx + 1)
        .map((id) => media.get(id))
        .filter((m): m is string => m !== undefined);
    return { ...next, current, upNext };
}
