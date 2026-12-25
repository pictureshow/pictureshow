/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
import { counted, tr } from "@pictureshow/core";
/** Validate optional converted WebVTT before caching it. A bad optional response
 * retries independently rather than leaving a permanently failed native track. */
export function validSubtitleText(text: string): boolean {
    const normalized = text.replace(/^\uFEFF/, "").replace(/\r\n?/g, "\n");
    if (!/^WEBVTT(?:[ \t].*)?(?:\n|$)/.test(normalized)) return false;
    const timestamp = (value: string) => {
        const m = /^(?:(\d{2,}):)?(\d{2}):(\d{2})\.(\d{3})$/.exec(value);
        if (!m || +m[2] > 59 || +m[3] > 59) return NaN;
        return (+m[1] || 0) * 3600 + +m[2] * 60 + +m[3] + +m[4] / 1000;
    };
    for (const block of normalized.split(/\n[ \t]*\n/).slice(1)) {
        if (
            !block.trim() ||
            /^(?:NOTE(?:[ \t\n]|$)|STYLE(?:\n|$)|REGION(?:\n|$))/.test(block)
        )
            continue;
        const lines = block.split("\n");
        const timing = lines.find((line) => line.includes("-->"));
        if (!timing) return false;
        const match = /^([^ \t]+)[ \t]+-->[ \t]+([^ \t]+)(?:[ \t].*)?$/.exec(
            timing,
        );
        if (!match) return false;
        const start = timestamp(match[1]),
            end = timestamp(match[2]);
        if (!Number.isFinite(start) || !Number.isFinite(end) || end <= start)
            return false;
    }
    return true;
}

/** PLAY-11's value line: "in sync", or the signed delay and which way it moves the captions. */
export function subtitleDelayLabel(ms: number): string {
    ms = normalizeDelay(ms);
    if (ms === 0) return tr("Timing: in sync");
    const amount = counted(Math.abs(ms));
    return ms > 0
        ? tr("Timing: +{amount} ms (later)", { amount })
        : tr("Timing: −{amount} ms (earlier)", { amount });
}

export function timingHelpText() {
    // For translators: "Later" is the button beside it.
    return tr("Use Later if captions appear too early.");
}
export function burnedTimingText() {
    return tr(
        "These subtitles are encoded into the video. Timing and appearance cannot be changed.",
    );
}
// Not shown: kept for untouched player.tsx and player-vector-adapter.ts; use timingHelpText().
export const timingHelp = "Use Later if captions appear too early.";
export const burnedTiming =
    // Not shown: kept for untouched player.tsx and player-vector-adapter.ts; use burnedTimingText().
    "These subtitles are encoded into the video. Timing and appearance cannot be changed.";
export const normalizeDelay = (ms: number) =>
    Math.trunc(Math.min(10000, Math.max(-10000, ms)) / 100) * 100 || 0;
export const stepDelay = (ms: number, direction: number) =>
    normalizeDelay(normalizeDelay(ms) + Math.sign(direction) * 100);
/** A held button: 0.1 s steps for the first second, then 0.2 s, then 0.5 s, each landing on its own multiples. */
export const heldStepDelay = (ms: number, direction: number, heldMs: number) => {
    const size = heldMs < 1000 ? 100 : heldMs < 2000 ? 200 : 500,
        from = normalizeDelay(ms);
    if (!direction) return from;
    const sign = Math.sign(direction);
    return normalizeDelay(sign * (Math.floor((sign * from) / size) + 1) * size);
};
export const canStepDelay = (ms: number, direction: number) =>
    stepDelay(ms, direction) !== normalizeDelay(ms);
export const timingSection = (on: boolean, burned: boolean) =>
    // Not shown: timing section state identifier.
    !on ? "Hidden" : burned ? "BurnedIn" : "Controls";
