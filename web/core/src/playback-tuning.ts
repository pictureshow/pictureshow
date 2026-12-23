/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
import {
    automaticQuality,
    qualityChoices,
    type QualityNetwork,
} from "./player-quality";
import { countdownChoices } from "./continuation";
export const resumeSteps = [0, 5, 10, 15, 30];
export const resumePosition = (saved: number, rewind = 0) =>
    Math.max(0, saved - (resumeSteps.includes(rewind) ? rewind : 0) * 1000);
export const allowEarlyNext = (hasScene: boolean, mode?: string) =>
    mode === "NextEpisode" || !hasScene;
export const canAutoAdvance = (
    ended: boolean,
    t: { postCredits?: string; nextEpisodeCountdownSeconds?: number },
) => {
    const sec = t.nextEpisodeCountdownSeconds ?? 10;
    return (
        (countdownChoices.includes(sec) ? sec : 10) > 0 &&
        (ended || t.postCredits === "NextEpisode")
    );
};
export const classifyNetwork = (
    metered: boolean,
    local: boolean,
): QualityNetwork => (metered ? "Metered" : local ? "Home" : "Remote");
export type QualityTuning = {
    remoteBitrateMbps?: number | null;
    meteredBitrateMbps?: number | null;
    autoAdjustQuality?: boolean;
};
export function qualityCap(
    home: number | null | undefined,
    network: QualityNetwork,
    estimate?: number,
    override?: number | null,
    t: QualityTuning = {},
) {
    const valid = (n: number | null | undefined) =>
        qualityChoices.some((v) => v === n);
    const setting =
        network === "Home"
            ? home
            : network === "Remote"
              ? t.remoteBitrateMbps
              : t.meteredBitrateMbps;
    const fallback = network === "Home" ? 200 : network === "Remote" ? 20 : 4;
    const ceiling = valid(setting)
        ? (setting ?? 200) * 1_000_000
        : fallback * 1_000_000;
    if (override != null && valid(override)) return override * 1_000_000;
    return !estimate || t.autoAdjustQuality === false
        ? ceiling
        : automaticQuality(estimate, undefined, ceiling).cap;
}
export const canReduceQuality = (
    current: number,
    proposed: number,
    count: number,
    bytes: number,
    elapsed: number,
) =>
    proposed > 0 &&
    proposed < current &&
    count >= 2 &&
    bytes >= 131072 &&
    elapsed >= 30000;
export const fallingBehind = (
    ahead: number,
    gained: number,
    elapsed: number,
    speed: number,
) =>
    ahead < 5000 &&
    elapsed > 0 &&
    gained >= 0 &&
    gained < elapsed * Math.max(0.1, speed);
export const shortageStart = (previous: number, ahead: number, now: number) =>
    ahead < 5000 && now >= previous && now - previous <= 5000 ? previous : now;
export const sustainedShortage = (ms: number) => ms >= 10000;

/** PLAY-26: a file that plays as it is and fits the new network's cap plays on when the kind of network changes. */
export const keepsStream = (
    original: boolean,
    streamBitrate: number | null | undefined,
    cap: number,
) =>
    original &&
    streamBitrate != null &&
    streamBitrate > 0 &&
    streamBitrate <= cap;

/** Less film than this says little about a stream's rate: a quiet scene, one odd piece. */
const MEASURED_MEDIA_MS = 5000;

/**
 * PLAY-26: the rate of a stream nobody states, as when the server converts: the bytes that arrived over the film they
 * added to the buffer. Null until that is five seconds of film.
 */
export const measuredBitrate = (bytes: number, mediaMs: number) =>
    bytes <= 0 || mediaMs < MEASURED_MEDIA_MS
        ? null
        : Math.floor((bytes * 8000) / mediaMs);

export type SubtitleBurnIn = "Automatic" | "Always" | "ImageOnly";
export function subtitlePolicy(mode: SubtitleBurnIn = "Automatic") {
    return {
        textMethods: mode === "Always" ? ["Encode"] : ["Embed", "External"],
        imageMethods: mode === "Automatic" ? ["Embed", "Encode"] : ["Encode"],
    };
}
