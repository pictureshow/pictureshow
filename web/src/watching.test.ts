/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
// HOME-32: what "Remove from Continue watching" does to the viewer's watch state, and that it can be undone.
import { beforeEach, describe, expect, it, vi } from "vitest";
import { ClientError, type Jellyfin } from "@pictureshow/core";
import type { HomeItem } from "../core/src/home";

const prefs = vi.hoisted(() => ({
    putAway: {} as Record<string, string>,
    kept: true,
}));
vi.mock("./home-store", () => ({
    changeHomePreferences: async (
        _: unknown,
        change: (p: { putAway: Record<string, string> }) => typeof prefs,
    ) => {
        if (prefs.kept) prefs.putAway = change(prefs).putAway;
        return { putAway: prefs.putAway };
    },
}));
import {
    canPutBack,
    goneFromWatching,
    putBackInWatching,
    takeOutOfWatching,
} from "./watching";

const film = {
        Id: "film",
        Type: "Movie",
        Name: "Film",
        RunTimeTicks: 9000,
        UserData: {
            LastPlayedDate: "2026-12-05T10:00:00Z",
            PlaybackPositionTicks: 500,
            PlayCount: 2,
            IsFavorite: true,
        },
    } as HomeItem,
    episode = {
        Id: "e2",
        Type: "Episode",
        Name: "Two",
        SeriesId: "show",
        SeriesName: "Show",
        RunTimeTicks: 9000,
        UserData: {
            LastPlayedDate: "2026-12-06T10:00:00Z",
            PlaybackPositionTicks: 700,
        },
    } as HomeItem;

/** A server holding one title; `writes` is everything it was asked to change. */
function server(user: string, held: HomeItem) {
    const it = {
        held,
        newest: held as HomeItem | undefined,
        away: false,
        refuses: false,
        writes: [] as [string, unknown][],
        client: undefined as unknown as Jellyfin,
    };
    it.client = {
        server: { id: "s", url: "https://fixture.invalid" },
        account: {
            server: { id: "s", url: "https://fixture.invalid" },
            user: { Id: user },
            accessToken: "t",
        },
        detail: async () => {
            if (it.away) throw new ClientError("NETWORK", "Away");
            return it.held;
        },
        catalog: async () => ({ Items: it.newest ? [it.newest] : [] }),
        request: async (path: string, body: unknown) => {
            if (it.refuses) throw new ClientError("SERVER", "No");
            it.writes.push([path.split("?")[0], body]);
            it.held = {
                ...it.held,
                UserData: { ...it.held.UserData, ...(body as object) },
            };
            return it.held.UserData;
        },
    } as unknown as Jellyfin;
    return it;
}
const place = (id: string, ticks: number) => [
    `UserItems/${id}/UserData`,
    { PlaybackPositionTicks: ticks },
];
beforeEach(() => {
    prefs.putAway = {};
    prefs.kept = true;
});

describe("taking a title out of Continue watching", () => {
    it("forgets only a film's place, and gives it back", async () => {
        const s = server("film", film),
            out = await takeOutOfWatching(s.client, film);
        expect(s.writes).toEqual([place("film", 0)]);
        expect(out.UserData).toMatchObject({
            PlaybackPositionTicks: 0,
            PlayCount: 2,
            IsFavorite: true,
        });
        expect(prefs.putAway).toEqual({});
        expect(canPutBack(s.client, "film")).toBe(true);
        const back = await putBackInWatching(s.client, out);
        expect(s.writes.at(-1)).toEqual(place("film", 500));
        expect(back.UserData?.PlaybackPositionTicks).toBe(500);
        expect(canPutBack(s.client, "film")).toBe(false);
    });
    it("puts back the place the server had, not the one an old card shows", async () => {
        const s = server("old-card", {
                ...film,
                UserData: { ...film.UserData, PlaybackPositionTicks: 800 },
            }),
            out = await takeOutOfWatching(s.client, film);
        await putBackInWatching(s.client, out);
        expect(s.writes.at(-1)).toEqual(place("film", 800));
    });
    it("never writes over a newer place", async () => {
        const s = server("newer", film),
            out = await takeOutOfWatching(s.client, film);
        s.held = { ...film, UserData: { PlaybackPositionTicks: 2000 } };
        const back = await putBackInWatching(s.client, out);
        expect(s.writes).toEqual([place("film", 0)]);
        expect(back.UserData?.PlaybackPositionTicks).toBe(2000);
        expect(canPutBack(s.client, "film")).toBe(false);
    });
    it("puts nothing back while the server can't say where the title stands", async () => {
        const s = server("away", film),
            out = await takeOutOfWatching(s.client, film);
        s.away = true;
        await expect(putBackInWatching(s.client, out)).rejects.toThrow("Away");
        expect(s.writes).toEqual([place("film", 0)]);
        expect(canPutBack(s.client, "film")).toBe(true);
    });
    it("doesn't offer one viewer's place to another", async () => {
        const s = server("first", film),
            other = server("second", film),
            out = await takeOutOfWatching(s.client, film);
        expect(canPutBack(other.client, "film")).toBe(false);
        await putBackInWatching(other.client, out);
        expect(other.writes).toEqual([]);
        expect(canPutBack(s.client, "film")).toBe(true);
    });
    it("takes an episode's whole show out, by the day it was last watched, and brings it back", async () => {
        const s = server("show", episode),
            out = await takeOutOfWatching(s.client, episode);
        expect(prefs.putAway).toEqual({ show: "2026-12-06T10:00:00Z" });
        expect(goneFromWatching({ ...episode, Id: "e3" }, out)).toBe(true);
        expect(goneFromWatching(film, out)).toBe(false);
        await putBackInWatching(s.client, out);
        expect(prefs.putAway).toEqual({});
        expect(s.writes.at(-1)).toEqual(place("e2", 700));
    });
    it("changes nothing when the show can't be kept out", async () => {
        const s = server("unsaved", episode);
        prefs.kept = false;
        await expect(takeOutOfWatching(s.client, episode)).rejects.toThrow();
        expect(s.writes).toEqual([]);
        expect(canPutBack(s.client, "e2")).toBe(false);
    });
    it("brings the show back when its place can't be forgotten", async () => {
        const s = server("refused", episode);
        s.refuses = true;
        await expect(takeOutOfWatching(s.client, episode)).rejects.toThrow();
        expect(prefs.putAway).toEqual({});
        expect(canPutBack(s.client, "e2")).toBe(false);
    });
});
