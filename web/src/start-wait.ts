/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */

/** What a wait says once it is slow. */
export const STILL_WAITING =
    "Still waiting for playback. You can go back and try again.";
export const SERVER_SILENT =
    "Waiting for the server to send this title. You can go back and try again.";
export const SERVER_NEVER_SENT =
    "The server hasn't sent any of this title. Try again, or go back.";

export const STOPPED_LOADING =
    "The video stopped loading. Try again, or go back.";

/** PLAY-66, while the server is asked again. */
export const RECONNECTING = "Lost the connection. Reconnecting…";

const SLOW_MS = 10_000,
    SILENT_MS = 45_000,
    AFTER_SLOW_MS = 35_000;

export type WaitStep =
    /** Slow enough to say so. */
    | { notice?: string }
    /** Data has been arriving for ten seconds and there is no picture: worth asking for a conversion. */
    | { convert: true; notice: string }
    | { end: "silent" | "slow" };

/**
 * A wait for the picture (PLAY-02, slow start of an original). A server whose disks were asleep
 * sends nothing for a while, which says nothing about the file: the ten seconds a start gets begin
 * with its first byte, and silence ends on its own after 45 seconds.
 */
export class StartWait {
    private silentMs = 0;
    private arrivingMs = 0;
    private converted = false;

    /** `ms` have passed; `silent` says whether nothing of the title had arrived when they began. */
    tick(ms: number, silent: boolean): WaitStep {
        if (silent) this.silentMs += ms;
        else this.arrivingMs += ms;
        if (this.silentMs >= SILENT_MS) return { end: "silent" };
        if (this.arrivingMs >= SLOW_MS + AFTER_SLOW_MS) return { end: "slow" };
        const notice = silent ? SERVER_SILENT : STILL_WAITING;
        if (this.arrivingMs >= SLOW_MS && !this.converted) {
            this.converted = true;
            return { convert: true, notice };
        }
        return this.silentMs + this.arrivingMs >= SLOW_MS ? { notice } : {};
    }
}
