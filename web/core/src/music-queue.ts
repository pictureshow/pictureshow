/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */

export type MusicQueueEntry = {
    id: string;
    media: string;
};

export type MusicQueueState = {
    order: string[];
    current: string | null;
    repeat: string;
    failed?: string[];
};

export function musicEntries(
    media: string[],
    firstSequence: bigint | number | string,
): MusicQueueEntry[] {
    const start = BigInt(firstSequence);
    return media.map((id, index) => ({
        id: `m${(start + BigInt(index)).toString()}`,
        media: id,
    }));
}

export function musicPermutation(
    ids: string[],
    seed: bigint | number | string,
): string[] {
    const result = [...ids];
    const modBase = 2147483646n;
    const s = BigInt(seed);
    let state = (((s % modBase) + modBase) % modBase) + 1n;
    for (let i = result.length - 1; i >= 1; i--) {
        state = (state * 48271n) % 2147483647n;
        const j = Number(state % BigInt(i + 1));
        const swap = result[i];
        result[i] = result[j];
        result[j] = swap;
    }
    return result;
}

export function musicWindow(q: MusicQueueState, size = 3): string[] {
    const current = q.current ?? null;
    if (current === null) return [];
    const order = q.order ?? [];
    const at = order.indexOf(current);
    if (at < 0) return [];
    if (q.repeat === "one") return [current];
    const after = [
        ...order.slice(at + 1),
        ...(q.repeat === "all" ? order.slice(0, at) : []),
    ];
    const failed = new Set(q.failed ?? []);
    return [
        current,
        ...after
            .filter((id) => !failed.has(id))
            .slice(0, Math.max(0, size - 1)),
    ];
}

export function musicOutputRepeats(q: MusicQueueState): boolean {
    return (
        q.current != null &&
        (q.repeat === "one" ||
            (q.repeat === "all" && (q.order ?? []).length === 1))
    );
}

export type WindowPlan = {
    replace: boolean;
    removeBefore: number;
    removeAfter: number;
    add: string[];
};

export function planWindow(
    held: string[],
    playing: string | null | undefined,
    target: string[],
): WindowPlan {
    if (!target.length) {
        return {
            replace: held.length > 0,
            removeBefore: 0,
            removeAfter: 0,
            add: [],
        };
    }
    const head = target[0];
    const at = held.indexOf(head);
    if (playing !== head || at < 0) {
        return {
            replace: true,
            removeBefore: 0,
            removeAfter: 0,
            add: [...target],
        };
    }
    const after = held.slice(at + 1);
    const wanted = target.slice(1);
    let keep = 0;
    while (
        keep < after.length &&
        keep < wanted.length &&
        after[keep] === wanted[keep]
    ) {
        keep++;
    }
    return {
        replace: false,
        removeBefore: at,
        removeAfter: after.length - keep,
        add: wanted.slice(keep),
    };
}

export type MusicPlayRequest = {
    context?: string | null;
    queueEntries: number;
    queueContext?: string | null;
    remoteAttached?: boolean;
    castAttached?: boolean;
    /** Whether something the listener put in by hand hasn't played yet. A caller that doesn't say is asked. */
    byHandWaiting?: boolean;
};

export function musicPlayDecision(r: MusicPlayRequest): string {
    if (r.remoteAttached || r.castAttached) return "confirm-destination";
    if (r.queueEntries === 0) return "play";
    if (r.context != null && r.context === r.queueContext) return "jump";
    return r.byHandWaiting === false ? "play" : "confirm-replace";
}

/** MUS-08: whether a song the listener added or moved is still to come, one that stands first and hasn't begun included. */
export function musicByHandWaiting(
    q: MusicQueueState & {
        byHand: string[];
        paused: boolean;
        positionTicks: string;
    },
): boolean {
    const waits = musicUpcoming(q);
    if (q.current != null && q.paused && q.positionTicks === "0")
        waits.push(q.current);
    return waits.some((id) => q.byHand.includes(id));
}

export function musicUpcoming(q: MusicQueueState): string[] {
    const order = q.order ?? [];
    const at = q.current != null ? order.indexOf(q.current) : -1;
    return at < 0 ? [...order] : order.slice(at + 1);
}
