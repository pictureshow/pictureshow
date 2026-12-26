/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
import { expect, it } from "vitest";
import { TrailerPatience, trailersMayPlay } from "./trailers-before";

// PLAY-36: a trailer never delays its film.
it("only a film from its start waits for trailers", () => {
    const film = { Type: "Movie" };
    expect(trailersMayPlay(film, 0, true)).toBe(true);
    expect(trailersMayPlay(film, 0, false)).toBe(false);
    expect(trailersMayPlay(film, 1, true)).toBe(false);
    expect(trailersMayPlay(film, 0, true, true)).toBe(false);
    expect(trailersMayPlay({ Type: "Episode" }, 0, true)).toBe(false);
});
it("the film stops waiting when a trailer does not begin or stands still", () => {
    const silent = new TrailerPatience(0);
    expect(
        [100, 4000, 4001].map((now) => silent.givesWay(now, null, false)),
    ).toEqual([false, false, true]);

    const stuck = new TrailerPatience(0);
    expect(
        [3900, 11900, 11901].map((now) => stuck.givesWay(now, 40, false)),
    ).toEqual([false, false, true]);

    const rewound = new TrailerPatience(0);
    expect(rewound.givesWay(1000, 60000, false)).toBe(false);
    expect(rewound.givesWay(2000, 5000, false)).toBe(false);
    expect(rewound.givesWay(10000, 13000, false)).toBe(false);

    const paused = new TrailerPatience(0);
    expect(paused.givesWay(1000, 500, false)).toBe(false);
    expect(paused.givesWay(600000, 500, true)).toBe(false);
    expect(paused.givesWay(607000, 500, false)).toBe(false);
});
