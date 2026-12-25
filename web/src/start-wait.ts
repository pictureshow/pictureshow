/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
import { tr } from "@pictureshow/core";
import { StartPatience, StartTries } from "../core/src/playback-start";

/** What a wait says once it is slow, worked out when shown. */
export const waitMessages = {
    get stillWaiting() {
        return tr("This is taking a while");
    },
    get serverSilent() {
        return tr(
            "This is taking a while. The server hasn't sent anything yet.",
        );
    },
    get serverNeverSent() {
        return tr(
            "The server hasn't sent any of this title. Try again, or go back.",
        );
    },
    get serverStoppedSending() {
        return tr(
            "The server stopped sending this title. Try again, or go back.",
        );
    },
    get stoppedLoading() {
        return tr("The video stopped loading. Try again, or go back.");
    },
    /** PLAY-66, while the server is asked again. */
    get reconnecting() {
        return tr("Lost the connection. Reconnecting…");
    },
    /** PLAY-26, while a smaller stream is asked for. */
    get loweringQuality() {
        return tr("The connection is slow. Lowering the quality…");
    },
    /** The server answers small questions, and still the title didn't come. */
    get serverTooSlow() {
        return tr("The server took too long to answer. Try again, or go back.");
    },
};

// Not shown: kept for untouched player.tsx and start-wait.test.ts; use waitMessages.
export const STILL_WAITING = "This is taking a while";
export const SERVER_SILENT =
    // Not shown: kept for untouched player.tsx and start-wait.test.ts; use waitMessages.
    "This is taking a while. The server hasn't sent anything yet.";
export const SERVER_NEVER_SENT =
    // Not shown: kept for untouched player.tsx; use waitMessages.
    "The server hasn't sent any of this title. Try again, or go back.";

export const SERVER_STOPPED_SENDING =
    // Not shown: kept for untouched player.tsx; use waitMessages.
    "The server stopped sending this title. Try again, or go back.";

export const STOPPED_LOADING =
    // Not shown: kept for untouched player.tsx; use waitMessages.
    "The video stopped loading. Try again, or go back.";

/** PLAY-66, while the server is asked again. */
// Not shown: kept for untouched player.tsx; use waitMessages.
export const RECONNECTING = "Lost the connection. Reconnecting…";
/** PLAY-26, while a smaller stream is asked for. */
// Not shown: kept for untouched player.tsx; use waitMessages.
export const LOWERING_QUALITY = "The connection is slow. Lowering the quality…";

/** The server answers small questions, and still the title didn't come. */
export const SERVER_TOO_SLOW =
    // Not shown: kept for untouched player.tsx; use waitMessages.
    "The server took too long to answer. Try again, or go back.";

const SLOW_MS = 10_000,
    AFTER_SLOW_MS = 35_000;

export type WaitStep =
    /** Slow enough to say so. */
    | { notice?: string }
    /** The browser can't get the file going, or it can't arrive in time: worth asking for a conversion. */
    | { convert: true; notice: string }
    | { end: "silent" | "cut" | "slow" };

/**
 * A wait for the picture (PLAY-02, slow start of an original). A server whose disks were asleep
 * sends nothing for a while, which says nothing about the file, and neither does an index that comes
 * slowly; `StartPatience` has the clocks. A conversion that was asked for gets 35 seconds more.
 */
export class StartWait {
    private waitedMs: number;
    private patience: StartPatience;
    private answered = false;
    /** How long data has come since a conversion was worth asking for. */
    private convertedMs: number | undefined;
    constructor(tries = new StartTries()) {
        this.waitedMs = tries.waited ? SLOW_MS : 0;
        this.patience = new StartPatience(tries.stuckMs);
    }

    /** `ms` have passed; `silent` says whether the server owed an answer when they began. */
    tick(
        ms: number,
        silent: boolean,
        /** `opened`: the browser knows what is in the file; `short`: less came than the film plays. */
        file = { opened: true, short: false },
    ): WaitStep {
        this.waitedMs += ms;
        if (!silent) {
            this.answered = true;
            if (this.convertedMs !== undefined) this.convertedMs += ms;
        }
        const next = this.patience.wait(ms, { answered: !silent, ...file });
        if (next === "Stop") return { end: this.answered ? "cut" : "silent" };
        if ((this.convertedMs ?? 0) >= AFTER_SLOW_MS) return { end: "slow" };
        const notice = silent
            ? waitMessages.serverSilent
            : waitMessages.stillWaiting;
        if (next === "Convert" && this.convertedMs === undefined) {
            this.convertedMs = 0;
            return { convert: true, notice };
        }
        return this.waitedMs >= SLOW_MS ? { notice } : {};
    }
}
