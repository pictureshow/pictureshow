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
