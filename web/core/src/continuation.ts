/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
import { tr, trIn, trn } from "./words";
export const countdownChoices = [0, 5, 10, 15, 20, 30];
export const watchingChoices = [0, 2, 3, 5, 8];
export function countdownFraction(remainingMs: number, totalMs: number) {
    return totalMs > 0 ? Math.max(0, Math.min(1, remainingMs / totalMs)) : 0;
}
export function automaticNext(i: {
    countdownSeconds: number;
    syncParticipating: boolean;
    accessible: boolean;
    foreground: boolean;
    pauseLatched: boolean;
    deferred: boolean;
}) {
    return (
        i.countdownSeconds > 0 &&
        !i.syncParticipating &&
        !i.accessible &&
        i.foreground &&
        !i.pauseLatched &&
        !i.deferred
    );
}
export function stillWatchingDue(
    episodes: number,
    seen: number,
    minutes: number,
) {
    return episodes > 0 && (seen >= episodes || minutes >= episodes * 30);
}
export const sleepOptions = [
    "Off",
    "EndOfEpisode",
    "Minutes30",
    "Minutes60",
    "Minutes90",
] as const;
export type SleepChoice = (typeof sleepOptions)[number];
export const sleepLabel = (choice: SleepChoice, movie: boolean) =>
    choice === "EndOfEpisode"
        ? movie
            ? tr("End of movie")
            : tr("End of episode")
        : choice === "Off"
          ? trIn("sleep timer", "Off")
          : trn(Number(choice.slice(7)), "{n} minute", "{n} minutes");
/** A timer that runs: "End of episode", or the date it ends at. */
export type KeptSleep = { choice: SleepChoice; ends?: number };
export class SleepTimer {
    choice: SleepChoice = "Off";
    private end = 0;
    private held?: string;
    asleep = false;
    choose(choice: SleepChoice, now: number) {
        this.choice = choice;
        this.end = choice.startsWith("Minutes")
            ? now + Number(choice.slice(7)) * 60_000
            : 0;
    }
    update(now: number, item: string, ended = false) {
        const fired =
            (this.end > 0 && now >= this.end) ||
            (this.choice === "EndOfEpisode" && ended);
        if (fired) {
            this.held = item;
            this.asleep = true;
            this.choose("Off", now);
        }
        return fired;
    }
    wake() {
        this.asleep = false;
    }
    /** For a page that is about to be loaded again; the clocks of two pages have only the date in common. */
    keep(now: number, date: number): KeptSleep | undefined {
        if (this.choice === "Off") return;
        return {
            choice: this.choice,
            ends: this.end ? date + this.end - now : undefined,
        };
    }
    /** Goes on where that page's timer stood. */
    goOn(kept: KeptSleep, now: number, date: number) {
        this.choice = kept.choice;
        this.end = kept.ends === undefined ? 0 : now + kept.ends - date;
    }
    allowsNext(item: string) {
        return (
            !this.asleep && this.held !== item && this.choice !== "EndOfEpisode"
        );
    }
    caption(now: number, movie = false) {
        if (this.choice === "EndOfEpisode")
            return movie
                ? tr("Sleep after this movie")
                : tr("Sleep after this episode");
        return this.end
            ? // For translators: the sleep timer pauses playback in {n} minutes. A short note beside the clock.
              tr("Sleep {n} min", {
                  n: Math.max(1, Math.ceil((this.end - now) / 60000)),
              })
            : null;
    }
}
