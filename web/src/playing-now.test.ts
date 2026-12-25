/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
import { afterEach, expect, test, vi } from "vitest";
import type { Jellyfin } from "@pictureshow/core";
import { SleepTimer, type SleepChoice } from "../core/src/continuation";
import {
    keepPlaying,
    playingRoute,
    stillPlaying,
    takePlaying,
} from "./playing-now";

const MINUTE = 60_000;
function tab(type = "reload") {
    const kept = new Map<string, string>();
    vi.useFakeTimers();
    vi.stubGlobal("sessionStorage", {
        getItem: (key: string) => kept.get(key) ?? null,
        setItem: (key: string, text: string) => kept.set(key, text),
        removeItem: (key: string) => kept.delete(key),
    });
    vi.spyOn(performance, "getEntriesByType").mockReturnValue([
        { type } as PerformanceNavigationTiming,
    ]);
    keepPlaying("me", "film", 20, false, false);
    return kept;
}
afterEach(() => {
    vi.useRealTimers();
    vi.unstubAllGlobals();
    vi.restoreAllMocks();
});

test("a reload plays on; an old note, a link, another page or somebody else doesn't, and none is left for later", () => {
    const kept = tab();
    expect(takePlaying("me", false)?.position).toBe(20);
    expect(takePlaying("me", false)).toBeUndefined();
    for (const [type, of, linked, later] of [
        ["reload", "me", false, MINUTE + 1],
        ["reload", "me", true, 0],
        ["back_forward", "me", false, 0],
        ["reload", "you", false, 0],
    ] as const) {
        const here = tab(type);
        vi.advanceTimersByTime(later);
        expect(takePlaying(of, linked)).toBeUndefined();
        expect(here.size).toBe(0);
    }
    expect(kept.size).toBe(0);
});
test("one taken in time is too old by the time somebody signs in an hour later", () => {
    tab();
    const taken = takePlaying("me", false)!;
    expect(stillPlaying(taken)).toBe(true);
    vi.advanceTimersByTime(60 * MINUTE);
    expect(stillPlaying(taken)).toBe(false);
});
test("the sleep timer runs on over a reload, and one that ran out meanwhile leaves the film paused", async () => {
    const client = {
            detail: async () => ({ Id: "film" }),
        } as unknown as Jellyfin,
        reload = async (choice: SleepChoice, ranFor: number, away: number) => {
            tab();
            const before = new SleepTimer();
            before.choose(choice, performance.now());
            vi.advanceTimersByTime(ranFor);
            const kept = before.keep(performance.now(), Date.now());
            keepPlaying("me", "film", 20, false, false, undefined, kept);
            const taken = takePlaying("me", false)!;
            vi.advanceTimersByTime(away);
            const { paused, sleep } = await playingRoute(client, taken),
                after = new SleepTimer();
            // The clock that counts from a page's own beginning begins again.
            if (sleep) after.goOn(sleep, 5000, Date.now());
            return { paused, after };
        };
    const half = await reload("Minutes30", 10 * MINUTE, 20_000);
    expect(half.paused).toBe(false);
    expect(half.after.choice).toBe("Minutes30");
    expect(half.after.update(5000 + 19 * MINUTE, "film")).toBe(false);
    expect(half.after.update(5000 + 20 * MINUTE, "film")).toBe(true);
    const end = await reload("EndOfEpisode", 10 * MINUTE, 20_000);
    expect(end.paused).toBe(false);
    expect(end.after.allowsNext("film")).toBe(false);
    const over = await reload("Minutes30", 30 * MINUTE - 5000, 20_000);
    expect(over.paused).toBe(true);
    expect(over.after.choice).toBe("Off");
});
