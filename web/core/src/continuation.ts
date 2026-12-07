/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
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
            ? "End of movie"
            : "End of episode"
        : choice === "Off"
          ? "Off"
          : choice.slice(7) + " minutes";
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
    allowsNext(item: string) {
        return (
            !this.asleep && this.held !== item && this.choice !== "EndOfEpisode"
        );
    }
    caption(now: number, movie = false) {
        if (this.choice === "EndOfEpisode")
            return movie
                ? "Sleep after this movie"
                : "Sleep after this episode";
        return this.end
            ? "Sleep " +
                  Math.max(1, Math.ceil((this.end - now) / 60000)) +
                  " min"
            : null;
    }
}
