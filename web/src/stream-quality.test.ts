/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
import { expect, it } from "vitest";
import {
    BandwidthQualityGuard,
    ConvertedStreamRate,
    LineRate,
} from "./stream-quality";

const PIECE = 5_400_000; // three seconds at 14.4 Mbps

it("measures a converted film from the pieces after the first", () => {
    const rate = new ConvertedStreamRate();
    expect(rate.sample(PIECE, 3_000, 0, 1_000)).toBeNull();
    // Three seconds of film say little yet.
    expect(rate.sample(PIECE, 6_000, 1_000, 2_000)).toBeNull();
    expect(rate.sample(PIECE, 9_000, 2_000, 3_000)).toBe(14_400_000);
});

it("starts the measurement over after a skip either way, or when told", () => {
    const over = (jump: (rate: ConvertedStreamRate) => number | null) => {
        const rate = new ConvertedStreamRate();
        for (let n = 1; n <= 4; n++)
            rate.sample(
                PIECE,
                20_000 + n * 3_000,
                10_000 + n * 1_000,
                n * 1_000,
            );
        return jump(rate);
    };
    // Forward inside what is loaded: the buffer grows by a minute that never arrived.
    expect(over((r) => r.sample(PIECE, 95_000, 80_000, 5_000))).toBeNull();
    expect(over((r) => r.sample(PIECE, 35_000, 2_000, 5_000))).toBeNull();
    expect(over((r) => r.sample(PIECE, 9_000, 15_000, 5_000))).toBeNull();
    expect(
        over((r) => {
            r.reset();
            return r.sample(PIECE, 35_000, 15_000, 5_000);
        }),
    ).toBeNull();
    // Playing on is no skip, and neither is a wait for the next piece.
    expect(over((r) => r.sample(PIECE, 35_000, 15_000, 9_000))).toBe(
        14_400_000,
    );
});

it("reads the line only while bytes come, so a slow conversion isn't a slow line", () => {
    const line = new LineRate();
    // Twenty seconds to convert, then a second to send.
    expect(line.sample(PIECE, 1_000)).toBe(43_200_000);
    expect(line.sample(2_000, 900)).toBe(43_200_000);
});

/** Pieces of three seconds that each take `every` seconds to come, to a film that plays whenever it has any. */
function watch(every: number, estimate: number, stream: number, cap = 20e6) {
    const guard = new BandwidthQualityGuard(),
        lowered: number[] = [];
    let ahead = 0,
        buffered = 0;
    for (let now = every; now < 180; now += every) {
        ahead = Math.max(0, ahead - every);
        buffered += 3;
        if (
            guard.reduces(
                cap,
                {
                    estimate,
                    bytes: PIECE,
                    nowMs: now * 1000,
                    bufferedMs: buffered * 1000,
                    aheadMs: ahead * 1000,
                    speed: 1,
                },
                () => (estimate / 5) * 4 < stream,
            )
        ) {
            lowered.push(Math.round(now));
            cap = 4e6;
        }
        ahead += 3;
    }
    return lowered;
}
it("lowers a film the line can't carry once, though each piece lands whole", () => {
    // The line brings 10.8 of the 14.4 Mbps: a stop of a second for every three of film.
    const lowered = watch(4, 10.8e6, 14.4e6);
    expect(lowered).toHaveLength(1);
    expect(lowered[0]).toBeLessThan(30);
});
it("leaves alone a film that plays well, and one that is late because the server converts slowly", () => {
    expect(watch(2, 21e6, 14.4e6, 40e6)).toEqual([]);
    expect(watch(4, 90e6, 14.4e6, 120e6)).toEqual([]);
});
it("counts neither one hiccup nor the time across an interruption", () => {
    const guard = new BandwidthQualityGuard();
    const piece = (now: number, buffered: number) =>
        guard.reduces(
            20e6,
            {
                estimate: 10e6,
                bytes: PIECE,
                nowMs: now * 1000,
                bufferedMs: buffered * 1000,
                aheadMs: 0,
                speed: 1,
            },
            () => true,
        );
    expect([piece(4, 3), piece(8, 6), piece(12, 9)]).toEqual([
        false,
        false,
        false,
    ]);
    guard.interrupt();
    expect([piece(16, 12), piece(20, 15)]).toEqual([false, false]);
});
