/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
import { it, expect } from "vitest";
import { orderedSongs } from "./music-engine";
import { musicEntries } from "../core/src/music-queue";

it("keeps separate occurrences of a song in shuffled queue order", () => {
    const songs = ["a", "b", "a"].map((Id, i) => ({
        Id,
        Name: "Track " + i,
        Type: "Audio",
    }));
    const entries = musicEntries(
        songs.map((s) => s.Id),
        11,
    );
    const byEntry = new Map(entries.map((entry, i) => [entry.id, songs[i]]));
    expect(
        orderedSongs([entries[2].id, entries[0].id, entries[1].id], byEntry),
    ).toEqual([songs[2], songs[0], songs[1]]);
});
