/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
import { describe, expect, it } from "vitest";
import { PlayerOrientationLock } from "./player-orientation";

function fake() {
    const calls: string[] = [];
    let resolveLock: (() => void) | undefined;
    const state = { fullscreen: true, deferred: false };
    const api = {
        lock: (value: string) => {
            calls.push("lock " + value);
            return state.deferred
                ? new Promise<void>((r) => (resolveLock = r))
                : Promise.resolve();
        },
        unlock: () => calls.push("unlock"),
    };
    const lock = new PlayerOrientationLock(
        () => api,
        () => state.fullscreen,
    );
    return { calls, state, lock, resolve: () => resolveLock?.() };
}

describe("PlayerOrientationLock", () => {
    it("gives the picture's lock back when fullscreen ends", async () => {
        const f = fake();
        expect(await f.lock.follow("portrait")).toBe(true);
        f.state.fullscreen = false;
        f.lock.fullscreenChanged(false);
        expect(f.calls).toEqual(["lock portrait", "unlock"]);
        expect(f.lock.owned).toBe(false);
    });

    it("does not keep a lock that resolves after fullscreen ended", async () => {
        const f = fake();
        f.state.deferred = true;
        const pending = f.lock.follow("landscape");
        f.state.fullscreen = false;
        f.lock.fullscreenChanged(false);
        f.resolve();
        expect(await pending).toBe(false);
        expect(f.lock.owned).toBe(false);
        expect(f.calls).toEqual(["lock landscape", "unlock"]);
    });

    it("asks for nothing outside fullscreen", async () => {
        const f = fake();
        f.state.fullscreen = false;
        expect(await f.lock.follow("landscape")).toBe(false);
        expect(f.calls).toEqual([]);
    });

    it("lets the viewer's toggle win over the picture for the rest of the viewing", async () => {
        const f = fake();
        expect(await f.lock.choose("landscape")).toBe(true);
        expect(await f.lock.follow("portrait")).toBe(false);
        expect(f.calls).toEqual(["lock landscape"]);
        f.lock.release();
        expect(f.calls).toEqual(["lock landscape", "unlock"]);
    });
});
