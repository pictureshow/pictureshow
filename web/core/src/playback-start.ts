/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
import { resumePosition } from "./playback-tuning";

export type PlaybackStartOrigin = "SavedResume" | "ExplicitPosition";

export function playbackStartPosition(
    positionMs: number,
    origin: PlaybackStartOrigin,
    rewindSeconds = 0,
): number {
    return origin === "SavedResume"
        ? resumePosition(positionMs, rewindSeconds)
        : Math.max(0, positionMs);
}

export function pressStartPositionMs(
    fromStart: boolean,
    cardTicks: number,
    freshTicks?: number | null,
): number {
    if (fromStart) return 0;
    const ticks = freshTicks != null ? freshTicks : cardTicks;
    return Math.trunc(Math.max(0, ticks) / 10_000);
}

export function pressResumes(
    playsAgain: boolean,
    played: boolean,
    cardTicks: number,
): boolean {
    return !playsAgain && (!played || cardTicks > 0);
}

/** A resume that lands this near the end can honestly finish without playing first. */
const END_TICKS = 100_000_000;

/**
 * PLAY-20: whether a viewing that is over tells the server where it stopped. One that never played has no
 * place to tell; a failed stop changes none there, and a live one lets go of its tuner.
 */
export const stopReports = (
    started: boolean,
    failed: boolean,
    live: boolean,
): boolean => started || failed || live;

/** PLAY-20: the stream ended before any of it played, short of the title's end: a cut-off file, not a finished viewing. */
export const endedEarly = (
    played: boolean,
    requestedTicks: number,
    runtimeTicks?: number | null,
): boolean =>
    !played &&
    requestedTicks > 0 &&
    (!runtimeTicks ||
        runtimeTicks <= 0 ||
        requestedTicks < runtimeTicks - END_TICKS);
