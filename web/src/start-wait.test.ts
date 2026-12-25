/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
import { describe, expect, it } from "vitest";
import { SERVER_SILENT, StartWait, STILL_WAITING } from "./start-wait";

const seconds = (wait: StartWait, count: number, silent: boolean) => {
    const steps = Array.from({ length: count }, () => wait.tick(1000, silent));
    return {
        last: steps.at(-1)!,
        converted: steps.filter((step) => "convert" in step).length,
        ended: steps.findIndex((step) => "end" in step) + 1,
    };
};

describe("StartWait", () => {
    it("waits for a server that has sent nothing, and says so", () => {
        const wait = new StartWait();
        expect(seconds(wait, 9, true).last).toEqual({});
        const silent = seconds(wait, 6, true);
        expect(silent.converted).toBe(0);
        expect(silent.last).toEqual({ notice: SERVER_SILENT });
        // The first byte gives the file its own ten seconds.
        expect(seconds(wait, 9, false)).toMatchObject({
            converted: 0,
            last: { notice: STILL_WAITING },
        });
        expect(seconds(wait, 1, false).converted).toBe(1);
        expect(seconds(wait, 20, false).converted).toBe(0);
    });
    it("ends 45 silent seconds, or 45 with data arriving", () => {
        expect(seconds(new StartWait(), 45, true)).toMatchObject({
            converted: 0,
            ended: 45,
            last: { end: "silent" },
        });
        expect(seconds(new StartWait(), 45, false)).toMatchObject({
            converted: 1,
            ended: 45,
            last: { end: "slow" },
        });
    });
    it("gives a file its ten seconds while a later request waits for its answer", () => {
        const wait = new StartWait();
        seconds(wait, 6, false);
        expect(seconds(wait, 20, true)).toMatchObject({
            converted: 0,
            last: { notice: SERVER_SILENT },
        });
        expect(seconds(wait, 3, false).converted).toBe(0);
        // Silence is counted in a row, and says that the server had begun.
        expect(seconds(wait, 44, true).ended).toBe(0);
        expect(wait.tick(1000, true)).toEqual({ end: "cut" });
    });
    it("does not call a server silent once it has started sending", () => {
        const wait = new StartWait();
        seconds(wait, 40, true);
        expect(seconds(wait, 9, false)).toMatchObject({
            converted: 0,
            ended: 0,
        });
    });
    it("gives an index that comes slowly, or a slow line, 45 seconds before it converts", () => {
        for (const file of [
            { opened: false, short: false },
            { opened: true, short: true },
        ]) {
            const wait = new StartWait();
            let at = 0;
            for (let n = 1; n <= 45 && !at; n++)
                if ("convert" in wait.tick(1000, false, file)) at = n;
            expect(at).toBe(45);
        }
    });
});
