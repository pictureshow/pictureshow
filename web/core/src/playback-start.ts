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

const PLAYED_MS = 250,
    SEEK_MS = 2_000;

/**
 * PLAY-20: a viewing has played once its picture or sound has really moved. Being ready isn't that: a title the browser
 * wouldn't start, or whose tab was left while it loaded, is ready too. Fed with the clock a few times a second; only steps
 * between two looks at a playing clock count, and one longer than playback can make in that time is a seek.
 */
export class PlayedClock {
    private at: number | undefined;
    private moved = 0;

    look(positionMs: number, playing: boolean): boolean {
        const step =
            playing && this.at !== undefined ? positionMs - this.at : 0;
        this.at = playing ? positionMs : undefined;
        if (step > 0 && step <= SEEK_MS) this.moved += step;
        return this.moved >= PLAYED_MS;
    }
}

/** A conversion can list one piece more than the server makes, so the last seconds of a title may go missing. */
const LAST_PIECE_TICKS = 300_000_000;
/** In a short clip those seconds would be most of it. */
const LAST_PART = 20;

/**
 * PLAY-20: the stream was cut and the player, which can't tell, says the title ended: a failure at the
 * place it played to, never a finished viewing.
 */
export const brokeOff = (
    cut: boolean,
    playedToTicks: number,
    runtimeTicks?: number | null,
): boolean =>
    cut &&
    (!runtimeTicks ||
        runtimeTicks <= 0 ||
        playedToTicks <
            runtimeTicks -
                Math.min(
                    LAST_PIECE_TICKS,
                    Math.floor(runtimeTicks / LAST_PART),
                ));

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

const QUICK_TRIES = 14,
    TRIES = 30;

/** PLAY-66: how often in a row a broken stream is asked for again while the server answers; the next break is the file's fault. */
export const STREAM_BREAKS = 3;

/**
 * PLAY-66: a title that was playing when the server went quiet isn't over. How long to wait before asking for it again when
 * `tries` have come to nothing since it last played; null when it is over: at once for a title that hasn't played and for a
 * live channel, else after about five minutes.
 */
export function reconnectWaitMs(
    tries: number,
    played: boolean,
    live: boolean,
): number | null {
    if (!played || live || tries >= TRIES) return null;
    if (tries < 3) return 1_000 * 2 ** tries;
    return tries < QUICK_TRIES ? 5_000 : 15_000;
}

/** PLAY-66: no answer at all, or a proxy saying that the server behind it gave none. */
export const unanswered = (
    network: boolean,
    status?: number | null,
): boolean => (status == null ? network : status >= 502 && status <= 504);
