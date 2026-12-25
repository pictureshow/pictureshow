/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
import { expect, test } from "vitest";
import { homeRows, type HomeItem } from "../core/src/home";
import { rowsAfter } from "./home-after";

const ep = (n: number, ticks = 0, day?: number): HomeItem =>
        ({
            Id: "e" + n,
            Name: "Episode " + n,
            Type: "Episode",
            SeriesId: "show",
            ParentIndexNumber: 1,
            IndexNumber: n,
            UserData: {
                PlaybackPositionTicks: ticks,
                LastPlayedDate: day && `2026-12-0${day}T10:00:00.0000000Z`,
            },
        }) as HomeItem,
    film = (id: string, day: number) =>
        ({
            ...ep(0, 50, day),
            Id: id,
            Type: "Movie",
            SeriesId: undefined,
        }) as HomeItem,
    rows = (resume: HomeItem[], nextup: HomeItem[]) => [
        { key: "resume", title: "", items: resume },
        { key: "nextup", title: "", items: nextup },
    ],
    at = Date.parse("2026-12-09T10:00:00Z"),
    ended = { positionTicks: 0, ended: true },
    ids = (
        raw: ReturnType<typeof rows>,
        played: Parameters<typeof rowsAfter>[1],
    ) => {
        const { raw: after, ...evidence } = rowsAfter(raw, played);
        return homeRows(after, {}, evidence)
            .flatMap((r) => r.items)
            .map((i) => i.Id);
    };

test("what was just watched stands first, and a finished title gives way to the next episode", () => {
    const before = rows([film("old", 5), ep(1, 90, 4)], []);
    // Stopped in the middle, also when it wasn't on Home before.
    expect(
        ids(before, [
            {
                item: film("new", 1),
                stop: { positionTicks: 70, ended: false },
                at,
            },
        ]),
    ).toEqual(["new", "old", "e1"]);
    expect(
        ids(before, [{ item: ep(1), stop: ended, at, next: ep(2) }]),
    ).toEqual(["e2", "old"]);
    // One after the other, and the second one left in the middle.
    expect(
        ids(before, [
            { item: ep(1), stop: ended, at, next: ep(2) },
            {
                item: ep(2),
                stop: { positionTicks: 40, ended: false },
                at: at + 1,
            },
        ]),
    ).toEqual(["e2", "old"]);
    expect(ids(before, [{ item: film("old", 5), stop: ended, at }])).toEqual([
        "e1",
    ]);
});
test("the last episode takes its show off, and an unknown next one leaves the others alone", () => {
    const before = rows([film("old", 5)], [ep(3)]);
    expect(ids(before, [{ item: ep(3), stop: ended, at, next: null }])).toEqual(
        ["old"],
    );
    expect(ids(before, [{ item: ep(9), stop: ended, at }])).toEqual([
        "old",
        "e3",
    ]);
});
