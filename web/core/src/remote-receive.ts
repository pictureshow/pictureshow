/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
import { normalizedId } from "./remote-targets";
import {
    RemoteNavigationCommands,
    RemoteVolumeCommands,
    remoteTextRejection,
    type RemoteInbound,
} from "./remote-wire";

const REMOTE_INPUT_LIFETIME_MS = 5_000n;
const REMOTE_OPEN_LIFETIME_MS = 30_000n;
const REMOTE_SEEN_LIMIT = 64;
const REMOTE_HELD_LIMIT = 8;
const REMOTE_NAV_PER_SECOND = 12;
const REMOTE_SKIP_TICKS = 300_000_000n;

export type RemoteViewing = {
    item: string;
    ready: boolean;
    durationTicks: string;
    ticks: string;
    paused: boolean;
    canSeek: boolean;
};

export type RemoteHeld = {
    message: RemoteInbound;
    receivedAtMs: string;
};

export type RemoteEffect = {
    op: string;
    items: string[];
    index: number | null;
    ticks: string | null;
    level: number | null;
    name: string | null;
    text: string | null;
    generation: string;
};

export type RemoteReceiveState = {
    server: string;
    viewer: string;
    generation: string;
    connected: boolean;
    policy: string;
    advertised: string[];
    seen: string[];
    opening: boolean;
    openedAtMs: string;
    openingItem: string | null;
    relayEnforcesRights: boolean;
    viewing: RemoteViewing | null;
    held: RemoteHeld[];
    field: string;
    navWindowMs: string;
    navCount: number;
    effects: RemoteEffect[];
    rejection: string | null;
};

export type RemoteReceiveEvent = {
    op: string;
    message?: Partial<RemoteInbound> | null;
    nowMs?: string | number;
    viewing?: Partial<RemoteViewing> | null;
    field?: string | null;
    server?: string | null;
    viewer?: string | null;
    policy?: string | null;
    advertised?: string[] | null;
    generation?: string | number;
    ok?: boolean;
};

const PlayModes: Record<string, string> = {
    PlayNow: "open",
    PlayNext: "queue-next",
    PlayLast: "queue-add",
};

const TransportCommands = new Set([
    "Pause",
    "Unpause",
    "PlayPause",
    "Seek",
    "Stop",
    "NextTrack",
    "PreviousTrack",
    "Rewind",
    "FastForward",
]);

function dec(v: string | number | bigint | undefined): string {
    return BigInt(v ?? 0).toString();
}

function normViewing(v?: Partial<RemoteViewing> | null): RemoteViewing | null {
    if (!v) return null;
    return {
        item: v.item ?? "",
        ready: Boolean(v.ready),
        durationTicks: dec(v.durationTicks),
        ticks: dec(v.ticks),
        paused: Boolean(v.paused),
        canSeek: Boolean(v.canSeek),
    };
}

function normInbound(m: Partial<RemoteInbound>): RemoteInbound {
    return {
        kind: m.kind ?? "",
        id: m.id ?? null,
        controller: m.controller ?? null,
        command: m.command ?? null,
        items: [...(m.items ?? [])],
        ticks: m.ticks != null ? dec(m.ticks) : null,
        index: m.index ?? null,
        arguments: { ...(m.arguments ?? {}) },
        keepAliveSeconds: m.keepAliveSeconds ?? null,
        reason: m.reason ?? null,
    };
}

function normState(
    state: Partial<RemoteReceiveState> & { server: string; viewer: string },
): RemoteReceiveState {
    return {
        server: state.server,
        viewer: state.viewer,
        generation: dec(state.generation),
        connected: state.connected ?? true,
        policy: state.policy ?? "same-viewer",
        advertised: [...(state.advertised ?? [])],
        seen: [...(state.seen ?? [])],
        opening: state.opening ?? false,
        openedAtMs: dec(state.openedAtMs),
        openingItem: state.openingItem ?? null,
        relayEnforcesRights: state.relayEnforcesRights ?? false,
        viewing: normViewing(state.viewing),
        held: (state.held ?? []).map((h) => ({
            message: normInbound(h.message),
            receivedAtMs: dec(h.receivedAtMs),
        })),
        field: state.field ?? "none",
        navWindowMs: dec(state.navWindowMs),
        navCount: state.navCount ?? 0,
        effects: [],
        rejection: null,
    };
}

function makeEffect(
    patch: Partial<RemoteEffect> & { op: string; generation: string },
): RemoteEffect {
    return {
        op: patch.op,
        items: patch.items ?? [],
        index: patch.index ?? null,
        ticks: patch.ticks ?? null,
        level: patch.level ?? null,
        name: patch.name ?? null,
        text: patch.text ?? null,
        generation: patch.generation,
    };
}

export function remoteRelayEnforcesRights(
    serverVersion?: string | null,
): boolean {
    if (!serverVersion) return false;
    const parts = serverVersion.split(".");
    const nums: number[] = [];
    for (const p of parts) {
        if (!/^\d+$/.test(p)) return false;
        nums.push(Number(p));
    }
    if (nums.length < 2) return false;
    return nums[0] > 12 || (nums[0] === 12 && nums[1] >= 4);
}

function transportEffect(
    s: RemoteReceiveState,
    viewing: RemoteViewing,
    message: RemoteInbound,
): RemoteEffect | null {
    const effect = (op: string, ticks: string | null = null) =>
        makeEffect({ op, ticks, generation: s.generation });
    const duration = BigInt(viewing.durationTicks);
    const bounded = (ticks: bigint): string => {
        if (duration > 0n) {
            if (ticks < 0n) return "0";
            if (ticks > duration) return duration.toString();
            return ticks.toString();
        }
        return ticks < 0n ? "0" : ticks.toString();
    };
    switch (message.command) {
        case "Pause":
            return effect(viewing.paused ? "report" : "pause");
        case "Unpause":
            return effect(viewing.paused ? "unpause" : "report");
        case "PlayPause":
            return effect(viewing.paused ? "unpause" : "pause");
        case "Stop":
            return effect("stop");
        case "NextTrack":
            return effect("next");
        case "PreviousTrack":
            return effect("previous");
        case "Seek":
            return viewing.canSeek
                ? effect("seek", bounded(BigInt(message.ticks!)))
                : null;
        case "Rewind":
            return viewing.canSeek
                ? effect("seek", bounded(BigInt(viewing.ticks) - REMOTE_SKIP_TICKS))
                : null;
        case "FastForward":
            return viewing.canSeek
                ? effect("seek", bounded(BigInt(viewing.ticks) + REMOTE_SKIP_TICKS))
                : null;
        default:
            return null;
    }
}

function drain(s: RemoteReceiveState, nowMs: bigint): RemoteReceiveState {
    const fresh = s.held.filter(
        (h) => nowMs - BigInt(h.receivedAtMs) < REMOTE_INPUT_LIFETIME_MS,
    );
    let viewing = s.viewing!;
    const effects: RemoteEffect[] = [];
    for (const held of fresh) {
        const eff = transportEffect(s, viewing, held.message);
        if (eff) {
            effects.push(eff);
            if (eff.op === "pause") viewing = { ...viewing, paused: true };
            if (eff.op === "unpause") viewing = { ...viewing, paused: false };
        }
    }
    return { ...s, held: [], viewing, effects };
}

function handlePlay(
    s: RemoteReceiveState,
    message: RemoteInbound,
    nowMs: bigint,
): RemoteReceiveState {
    const op = message.command ? PlayModes[message.command] : undefined;
    if (!op) return { ...s, rejection: "unsupported" };
    if (op === "open") {
        const idx = message.index ?? 0;
        return {
            ...s,
            opening: true,
            openedAtMs: nowMs.toString(),
            openingItem: message.items[idx] ?? null,
            held: [],
            effects: [
                makeEffect({
                    op,
                    items: message.items,
                    index: idx,
                    ticks: message.ticks,
                    generation: s.generation,
                }),
            ],
        };
    }
    if (s.viewing === null && !s.opening) {
        return { ...s, rejection: "no-active-viewing" };
    }
    return {
        ...s,
        effects: [
            makeEffect({
                op,
                items: message.items,
                generation: s.generation,
            }),
        ],
    };
}

function handleTransport(
    s: RemoteReceiveState,
    message: RemoteInbound,
    nowMs: bigint,
): RemoteReceiveState {
    if (!message.command || !TransportCommands.has(message.command)) {
        return { ...s, rejection: "unsupported" };
    }
    if (
        message.command === "Seek" &&
        (message.ticks === null || BigInt(message.ticks) < 0n)
    ) {
        return { ...s, rejection: "invalid-ticks" };
    }
    if (s.opening || s.viewing?.ready === false) {
        if (message.command === "Stop") {
            return {
                ...s,
                opening: false,
                held: [],
                effects: [makeEffect({ op: "stop", generation: s.generation })],
            };
        }
        if (s.held.length >= REMOTE_HELD_LIMIT) {
            return { ...s, rejection: "busy" };
        }
        return {
            ...s,
            held: [...s.held, { message, receivedAtMs: nowMs.toString() }],
        };
    }
    if (s.viewing === null) {
        return { ...s, rejection: "no-active-viewing" };
    }
    const eff = transportEffect(s, s.viewing, message);
    if (!eff) {
        const notSeekable =
            (message.command === "Seek" ||
                message.command === "Rewind" ||
                message.command === "FastForward") &&
            !s.viewing.canSeek;
        return { ...s, rejection: notSeekable ? "not-seekable" : null };
    }
    return { ...s, effects: [eff] };
}

function parseIntStrict(value: string | undefined): number | null {
    if (value == null || !/^-?\d+$/.test(value)) return null;
    const n = Number(value);
    if (!Number.isSafeInteger(n) || n < -2147483648 || n > 2147483647) {
        return null;
    }
    return n;
}

function handleGeneral(
    s: RemoteReceiveState,
    message: RemoteInbound,
    nowMs: bigint,
): RemoteReceiveState {
    const name = message.command!;
    if (!s.advertised.includes(name)) return { ...s, rejection: "unsupported" };
    if ((RemoteNavigationCommands as readonly string[]).includes(name)) {
        const sameWindow = nowMs - BigInt(s.navWindowMs) < 1_000n;
        const count = sameWindow ? s.navCount + 1 : 1;
        if (count > REMOTE_NAV_PER_SECOND) {
            return { ...s, rejection: "rate-limited" };
        }
        return {
            ...s,
            navWindowMs: sameWindow ? s.navWindowMs : nowMs.toString(),
            navCount: count,
            effects: [
                makeEffect({ op: "nav", name, generation: s.generation }),
            ],
        };
    }
    if (name === "SendString") {
        if (s.field === "secret") return { ...s, rejection: "secret-field" };
        if (s.field !== "search") return { ...s, rejection: "no-active-field" };
        const text = message.arguments.String;
        const rej = remoteTextRejection(text);
        if (rej) return { ...s, rejection: rej };
        return {
            ...s,
            effects: [
                makeEffect({ op: "text", text, generation: s.generation }),
            ],
        };
    }
    if (name === "SetAudioStreamIndex" || name === "SetSubtitleStreamIndex") {
        if (s.viewing?.ready !== true) {
            return { ...s, rejection: "no-active-viewing" };
        }
        const min = name === "SetAudioStreamIndex" ? 0 : -1;
        const index = parseIntStrict(message.arguments.Index);
        if (index === null || index < min) {
            return { ...s, rejection: "invalid-index" };
        }
        return {
            ...s,
            effects: [
                makeEffect({
                    op: name === "SetAudioStreamIndex" ? "audio" : "subtitle",
                    index,
                    generation: s.generation,
                }),
            ],
        };
    }
    if (name === "SetVolume") {
        const level = parseIntStrict(message.arguments.Volume);
        if (level === null || level < 0 || level > 100) {
            return { ...s, rejection: "invalid-volume" };
        }
        return {
            ...s,
            effects: [
                makeEffect({ op: "volume", level, generation: s.generation }),
            ],
        };
    }
    if ((RemoteVolumeCommands as readonly string[]).includes(name)) {
        return {
            ...s,
            effects: [
                makeEffect({ op: "volume-key", name, generation: s.generation }),
            ],
        };
    }
    return { ...s, rejection: "unsupported" };
}

function handleMessage(
    s: RemoteReceiveState,
    message: RemoteInbound,
    nowMs: bigint,
): RemoteReceiveState {
    if (message.kind === "keepalive" || message.kind === "ignored") return s;
    if (message.kind === "malformed") return { ...s, rejection: "malformed" };
    if (!s.connected) return { ...s, rejection: "disconnected" };
    if (message.id === null) return { ...s, rejection: "malformed" };
    if (s.seen.includes(message.id)) return { ...s, rejection: "duplicate" };
    const marked: RemoteReceiveState = {
        ...s,
        seen: [...s.seen, message.id].slice(-REMOTE_SEEN_LIMIT),
    };
    if (s.policy === "off") return { ...marked, rejection: "disabled" };
    const controller = message.controller;
    if (controller === null) return { ...marked, rejection: "no-controller" };
    const viewerNorm = normalizedId(s.viewer);
    if (s.policy === "same-viewer") {
        if (controller !== viewerNorm) {
            return { ...marked, rejection: "other-viewer" };
        }
    } else if (controller !== viewerNorm && !s.relayEnforcesRights) {
        return { ...marked, rejection: "other-viewer" };
    }
    switch (message.kind) {
        case "play":
            return handlePlay(marked, message, nowMs);
        case "playstate":
            return handleTransport(marked, message, nowMs);
        case "general":
            return handleGeneral(marked, message, nowMs);
        default:
            return { ...marked, rejection: "malformed" };
    }
}

export function reduceRemoteReceive(
    state: Partial<RemoteReceiveState> & { server: string; viewer: string },
    event: RemoteReceiveEvent,
): RemoteReceiveState {
    const s = normState(state);
    const nowMs = BigInt(event.nowMs ?? 0);
    switch (event.op) {
        case "message":
            return handleMessage(s, normInbound(event.message!), nowMs);
        case "viewing": {
            const next = normViewing(event.viewing);
            const arrived =
                next?.ready === true &&
                (!s.opening || next.item === s.openingItem);
            const settled: RemoteReceiveState = {
                ...s,
                viewing: next,
                opening: s.opening && !arrived,
            };
            if (!arrived) {
                return {
                    ...settled,
                    held:
                        next === null && !settled.opening ? [] : settled.held,
                };
            }
            return drain(settled, nowMs);
        }
        case "resolved":
            if (dec(event.generation) !== s.generation) {
                return { ...s, rejection: "stale-generation" };
            }
            if (event.ok) return s;
            return { ...s, opening: false, held: [], rejection: "unavailable" };
        case "field": {
            const f = event.field;
            return {
                ...s,
                field: f === "search" || f === "secret" ? f : "none",
            };
        }
        case "policy": {
            const p =
                event.policy === "off" ||
                event.policy === "same-viewer" ||
                event.policy === "server-allowed"
                    ? event.policy
                    : "same-viewer";
            return {
                ...s,
                policy: p,
                advertised: event.advertised ? [...event.advertised] : s.advertised,
                held: p === "off" ? [] : s.held,
            };
        }
        case "tick":
            return {
                ...s,
                held: s.held.filter(
                    (h) =>
                        nowMs - BigInt(h.receivedAtMs) <
                        REMOTE_INPUT_LIFETIME_MS,
                ),
                opening:
                    s.opening &&
                    nowMs - BigInt(s.openedAtMs) < REMOTE_OPEN_LIFETIME_MS,
            };
        case "disconnect":
            return { ...s, connected: false, held: [], navCount: 0 };
        case "reconnect":
            return {
                ...s,
                connected: true,
                generation: (BigInt(s.generation) + 1n).toString(),
                held: [],
                navCount: 0,
            };
        case "account":
            return {
                ...s,
                server: event.server!,
                viewer: event.viewer!,
                generation: (BigInt(s.generation) + 1n).toString(),
                seen: [],
                opening: false,
                viewing: null,
                held: [],
                field: "none",
                navCount: 0,
            };
        default:
            throw new Error(`Unknown remote-receive operation: ${event.op}`);
    }
}
