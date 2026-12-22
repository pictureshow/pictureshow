/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
import { defaultTemporaryState, reduceTemporary } from "./control";

const CAST_SESSION_ENDS = new Set([
    "stop-confirmed",
    "receiver-ended",
    "load-failed",
    "load-timeout",
    "cancel",
    "play-here-unconfirmed",
    "foreign-media",
    "replaced",
]);

const CAST_SESSION_LEAVES = new Set(["forget", "viewer-change", "sign-out"]);

const CAST_SESSION_KEEPS = new Set([
    "stop-unconfirmed",
    "disconnect",
    "link-lost",
    "link-suspended",
]);

export type CastTemporaryBinding = {
    server: string;
    viewer: string;
    device: string;
    sender: string;
    generation: string;
    phase?: string;
    secretRef?: string | null;
};

export type CastSessionEvent = {
    op: string;
    binding: CastTemporaryBinding;
    returnedViewer?: string | null;
    secretRef?: string | null;
};

export function reduceCastSession(
    rawState: unknown,
    event: CastSessionEvent,
): Record<string, any> {
    const state = defaultTemporaryState(rawState);
    const temporary = (op: string) =>
        reduceTemporary(state, {
            op,
            binding: event.binding,
            ...(event.returnedViewer !== undefined
                ? { returnedViewer: event.returnedViewer }
                : {}),
            ...(event.secretRef !== undefined ? { secretRef: event.secretRef } : {}),
        });
    if (event.op === "provision") return temporary("create");
    if (
        ["issued", "persisted", "logout-ok", "logout-failed", "reconnect"].includes(
            event.op,
        )
    ) {
        return temporary(event.op);
    }
    if (CAST_SESSION_ENDS.has(event.op) || CAST_SESSION_LEAVES.has(event.op)) {
        const b = event.binding;
        const record = (state.records as any[]).find(
            (r) =>
                r.server === b.server &&
                r.viewer === b.viewer &&
                r.device === b.device,
        );
        if (!record) {
            return { ...state, effect: "none", reason: null };
        }
        const stale =
            record.generation !== b.generation || record.sender !== b.sender;
        if (stale && !CAST_SESSION_LEAVES.has(event.op)) {
            return { ...state, effect: "none", reason: "stale-binding" };
        }
        return reduceTemporary(state, { op: "end", binding: record });
    }
    if (CAST_SESSION_KEEPS.has(event.op)) {
        return { ...state, effect: "keep", reason: null };
    }
    throw new Error(`Unknown cast-session operation: ${event.op}`);
}

export type CastViewedItem = {
    entry: string;
    itemId: string;
    url?: string;
};

export type CastViewingRecord = {
    nonce: string;
    server: string;
    viewer: string;
    route: string;
    device: string;
    session: string;
    generation: string | bigint;
    items: CastViewedItem[];
    previous?: CastViewingRecord | null;
};

export type CastReattachInput = {
    record?: CastViewingRecord | null;
    server: string;
    viewer: string;
    mediaSession?: string | bigint;
    playerState?: string;
    customData?: Record<string, string>;
    contentUrl?: string | null;
    route?: string | null;
    idleReason?: string | null;
    emptyBefore?: boolean;
};

export type CastReattach = {
    decision: string;
    reason: string | null;
    generation: string | null;
    entry: string | null;
};

export const CAST_GENERATION_LIMIT = 1n << 53n;

export function castUrlBase(url: string): string {
    const q = url.indexOf("?");
    return q < 0 ? url : url.slice(0, q);
}

export function castReattach(input: CastReattachInput): CastReattach {
    const stored = input.record ?? null;
    if (!stored) {
        return { decision: "foreign", reason: "no-record", generation: null, entry: null };
    }
    const customData = input.customData ?? {};
    const record =
        stored.previous && stored.previous.nonce === customData.nonce
            ? stored.previous
            : stored;
    if (record.server !== input.server || record.viewer !== input.viewer) {
        return {
            decision: "foreign",
            reason: "other-account",
            generation: null,
            entry: null,
        };
    }
    if (!record.route.trim() || input.route !== record.route) {
        return { decision: "foreign", reason: "route", generation: null, entry: null };
    }
    const mediaSession =
        input.mediaSession === undefined
            ? -1n
            : typeof input.mediaSession === "bigint"
              ? input.mediaSession
              : BigInt(input.mediaSession);
    const playerState = input.playerState ?? "idle";
    const idleReason = input.idleReason ?? null;
    const emptyBefore = input.emptyBefore ?? false;

    if (mediaSession < 0n && idleReason === null && !emptyBefore) {
        return { decision: "recheck", reason: null, generation: null, entry: null };
    }
    if (mediaSession < 0n || playerState === "idle") {
        return { decision: "ended", reason: null, generation: null, entry: null };
    }
    if (customData.nonce !== record.nonce) {
        return { decision: "foreign", reason: "nonce", generation: null, entry: null };
    }
    const rawGen = customData.generation;
    const recordGen =
        typeof record.generation === "bigint"
            ? record.generation
            : BigInt(record.generation);
    if (rawGen === undefined || !/^-?\d+$/.test(rawGen)) {
        return {
            decision: "foreign",
            reason: "generation",
            generation: null,
            entry: null,
        };
    }
    const claimed = BigInt(rawGen);
    if (claimed <= 0n || claimed > CAST_GENERATION_LIMIT || claimed !== recordGen) {
        return {
            decision: "foreign",
            reason: "generation",
            generation: null,
            entry: null,
        };
    }
    const entry = customData.entry ?? null;
    const item = record.items.find((i) => i.entry === entry) ?? null;
    if (!item) {
        return { decision: "foreign", reason: "entry", generation: null, entry: null };
    }
    const itemUrl = item.url ?? "";
    if (!itemUrl.trim() || input.contentUrl == null || castUrlBase(input.contentUrl) !== itemUrl) {
        return { decision: "foreign", reason: "url", generation: null, entry: null };
    }
    return {
        decision: "adopt",
        reason: null,
        generation: recordGen.toString(),
        entry,
    };
}
