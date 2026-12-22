/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */

export type CastQueueInput = {
    entries: string[];
    media: string[];
    current: string | null;
    receiverOrder?: string[];
    repeat?: string;
};

export type CastQueueProjection = {
    order: string[];
    item: string | null;
    next: string | null;
    previous: string | null;
    repeat: string;
    reason: string | null;
};

export function castQueue(input: CastQueueInput): CastQueueProjection {
    const repeat =
        input.repeat && ["off", "one", "all"].includes(input.repeat)
            ? input.repeat
            : "off";
    const entries = input.entries;
    const media = input.media;
    const receiverOrder = input.receiverOrder ?? [];
    const entrySet = new Set(entries);
    const valid = entries.length === media.length && entrySet.size === entries.length;
    const known =
        receiverOrder.length === 0 ||
        (new Set(receiverOrder).size === receiverOrder.length &&
            receiverOrder.every((e) => entrySet.has(e)));
    const order =
        valid && known
            ? receiverOrder.length > 0
                ? [...receiverOrder]
                : [...entries]
            : [...entries];
    const index = input.current === null ? -1 : order.indexOf(input.current);
    const entryIndex =
        valid && input.current !== null ? entries.indexOf(input.current) : -1;
    const item = entryIndex >= 0 ? media[entryIndex] : null;
    let next: string | null = null;
    if (index >= 0) {
        if (index + 1 < order.length) {
            next = order[index + 1];
        } else if (repeat === "all" && order.length > 0) {
            next = order[0];
        }
    }
    const previous = index > 0 ? order[index - 1] : null;
    const reason = !valid
        ? "invalid-record"
        : !known
          ? "foreign-queue"
          : item === null
            ? "unknown-entry"
            : null;
    return { order, item, next, previous, repeat, reason };
}

export type CastTrackReloadInput = {
    ticks: string | bigint;
    paused: boolean;
    available: boolean;
    durationTicks?: string | bigint | null;
};

export type CastTrackReload = {
    allowed: boolean;
    ticks: string;
    paused: boolean;
    action: string;
};

export function castTrackReload(input: CastTrackReloadInput): CastTrackReload {
    const raw = typeof input.ticks === "bigint" ? input.ticks : BigInt(input.ticks);
    let ticks = raw < 0n ? 0n : raw;
    if (input.durationTicks !== null && input.durationTicks !== undefined) {
        const dur =
            typeof input.durationTicks === "bigint"
                ? input.durationTicks
                : BigInt(input.durationTicks);
        if (dur > 0n && ticks > dur) ticks = dur;
    }
    return {
        allowed: input.available,
        ticks: ticks.toString(),
        paused: input.paused,
        action: input.available ? "renegotiate-and-load" : "unavailable",
    };
}
