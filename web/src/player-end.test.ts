/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
import { describe, expect, it } from "vitest";
import { nextCardDue, PlaybackEnd } from "./player-end";

describe("PlaybackEnd", () => {
    it("takes the next card down when the viewer seeks back from the held final frame", () => {
        const end = new PlaybackEnd();
        end.current = true;
        expect(nextCardDue(end, 60_000, 54_000)).toBe(true);
        expect(end.leave(20, 60)).toBe(true);
        expect(nextCardDue(end, 20_000, 54_000)).toBe(false);
        // Playing on reaches the trigger again.
        expect(nextCardDue(end, 54_500, 54_000)).toBe(true);
    });

    it("keeps the end for a seek that stays at it", () => {
        const end = new PlaybackEnd();
        end.current = true;
        expect(end.leave(59, 60)).toBe(false);
        expect(end.current).toBe(true);
        expect(end.generation).toBe(0);
    });

    it("moves its generation so a completion begun at the end can see it was left", () => {
        const end = new PlaybackEnd();
        end.current = true;
        const began = end.generation;
        end.leave(5, 60);
        expect(end.generation).not.toBe(began);
        // Not at the end: nothing to leave.
        expect(end.leave(1, 60)).toBe(false);
    });

    it("leaves the end for any seek when the duration is unknown", () => {
        const end = new PlaybackEnd();
        end.current = true;
        expect(end.leave(3, 0)).toBe(true);
    });
});
