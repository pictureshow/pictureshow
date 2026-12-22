/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
import { describe, expect, it } from "vitest";
import { decoderArrived, nextCardDue, PlaybackEnd } from "./player-end";

describe("decoderArrived", () => {
    const at = (
        position: number,
        since: number,
        seeking = false,
        rate = 1,
        target = 600,
    ) => decoderArrived({ position, target, seeking, rate, since });
    it("counts a decoder that has played on since it was asked", () => {
        expect(at(600.2, 0)).toBe(true);
        expect(at(601.3, 1.5)).toBe(true);
        expect(at(602.8, 1.5, false, 2)).toBe(true);
    });
    it("does not count one that ignored the request, jumped past it or is still on its way", () => {
        expect(at(0, 30)).toBe(false);
        expect(at(599, 30)).toBe(false);
        expect(at(640, 1.5)).toBe(false);
        expect(at(601.3, 1.5, true)).toBe(false);
    });
});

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
