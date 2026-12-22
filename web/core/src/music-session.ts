/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */

export type MusicSessionState = {
    intent: string;
    interrupted: boolean;
    ducked: boolean;
    effect: string;
    keys: string[];
};

export type MusicSessionEvent = {
    op: string;
    key?: string | null;
};

const RECENT_KEYS = 8;

export function defaultMusicSessionState(
    partial: Partial<MusicSessionState> = {},
): MusicSessionState {
    return {
        intent: partial.intent ?? "stopped",
        interrupted: partial.interrupted ?? false,
        ducked: partial.ducked ?? false,
        effect: partial.effect ?? "none",
        keys: [...(partial.keys ?? [])],
    };
}

export function reduceMusicSession(
    state: Partial<MusicSessionState>,
    event: MusicSessionEvent,
): MusicSessionState {
    const s = { ...defaultMusicSessionState(state), effect: "none" };
    const active = s.intent === "play" || s.intent === "pause";
    switch (event.op) {
        case "key": {
            const key = event.key;
            if (key == null) return { ...s, effect: "ignore" };
            if (s.keys.includes(key)) return { ...s, effect: "ignore" };
            return {
                ...s,
                effect: "accept",
                keys: [...s.keys, key].slice(-RECENT_KEYS),
            };
        }
        case "viewer-play":
            if (s.intent === "play" && !s.interrupted) return s;
            return { ...s, intent: "play", interrupted: false, effect: "play" };
        case "viewer-pause":
            if (!active || s.intent === "pause") return s;
            return { ...s, intent: "pause", effect: "pause" };
        case "interrupted":
            if (s.intent !== "play" || s.interrupted) return s;
            return { ...s, interrupted: true, effect: "pause" };
        case "interruption-ended":
            if (!s.interrupted) return s;
            if (s.intent === "play") {
                return { ...s, interrupted: false, effect: "play" };
            }
            return { ...s, interrupted: false };
        case "focus-lost":
        case "noisy":
            if (s.intent !== "play") return s;
            return {
                ...s,
                intent: "pause",
                interrupted: false,
                effect: "pause",
            };
        case "duck":
            return { ...s, ducked: true };
        case "unduck":
            return { ...s, ducked: false };
        case "route-connected":
            return s;
        case "video-start":
        case "stop":
            if (!active) return s;
            return {
                ...s,
                intent: "stopped",
                interrupted: false,
                ducked: false,
                effect: "stop-keep",
            };
        case "queue-clear":
        case "sign-out":
        case "revoked":
            return {
                ...s,
                intent: "stopped",
                interrupted: false,
                ducked: false,
                effect: "stop-clear",
            };
        default:
            throw new Error(`Unknown music session operation: ${event.op}`);
    }
}
