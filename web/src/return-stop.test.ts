/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
import { describe, expect, it } from "vitest";
import type { Item } from "@pictureshow/core";
import { playItem, primaryLabel } from "../core/src/detail-family";
import { presentReturn, ReturnHint, returnStop } from "./return-stop";

// A Detail page returned to from the player shows the stop the player just
// reported from its first frame, and the server's answer once the report and
// a read made after it are in. Invented fixtures only.
const minute = 600_000_000;
type Shown = Item & { SeasonId?: string; IndexNumber?: number };
const film: Shown = {
    Id: "film",
    Name: "Invented film",
    Type: "Movie",
    RunTimeTicks: 20 * minute,
    UserData: { PlaybackPositionTicks: 12 * minute, IsFavorite: true },
};
const page = (item: Shown, episodes: Shown[] = [], next?: Shown) => ({
    item,
    seasons: [] as Shown[],
    episodes,
    next,
});
const shownStop = (data: ReturnType<typeof page>, hint?: ReturnHint) =>
    presentReturn(data, hint).item.UserData?.PlaybackPositionTicks;

describe("Detail return shows the reported stop", () => {
    it("shows the reported position over the pre-playback page, also over a read that predates the report", () => {
        const stopped = returnStop(film, 15 * minute + 550_000_000, false)!,
            hint = new ReturnHint(stopped.id, stopped.stop),
            cached = page(film);
        // First frame: the cached pre-playback page (12:00) with the stop over it.
        expect(shownStop(cached, hint)).toBe(15 * minute + 550_000_000);
        expect(
            primaryLabel(
                presentReturn(cached, hint).item,
                presentReturn(cached, hint).item,
            ),
        ).toBe("Resume from 15:55");
        expect(presentReturn(cached, hint).item.UserData?.IsFavorite).toBe(
            true,
        );
        // A read that started before the report landed still holds 12:00.
        const early = hint.readStarted();
        hint.reportLanded();
        hint.readLanded(early);
        expect(hint.active).toBe(true);
        expect(shownStop(page(film), hint)).toBe(15 * minute + 550_000_000);
    });

    it("gives way to the server's answer once a read after the report lands, even where it differs", () => {
        const stopped = returnStop(film, 15 * minute, false)!,
            hint = new ReturnHint(stopped.id, stopped.stop);
        hint.reportLanded();
        const after = hint.readStarted();
        // The server marked it watched under its own rules: that is shown as it is.
        const answered = page({
            ...film,
            UserData: {
                Played: true,
                PlaybackPositionTicks: 0,
                IsFavorite: true,
            },
        });
        hint.readLanded(after);
        expect(hint.active).toBe(false);
        expect(presentReturn(answered, hint)).toBe(answered);
        // A finished completion read already on the page ends it too.
        const other = new ReturnHint("film", stopped.stop);
        other.end();
        expect(presentReturn(page(film), other).item).toBe(film);
    });

    it("ticks a finished episode, names the next one and shows a finished season watched", () => {
        const ep = (n: number, played = false): Shown =>
            ({
                Id: "e" + n,
                Name: "Episode " + n,
                Type: "Episode",
                SeasonId: "s1",
                IndexNumber: n,
                ParentIndexNumber: 1,
                RunTimeTicks: minute,
                UserData: { Played: played, PlaybackPositionTicks: 0 },
            }) as Shown;
        const season: Shown = {
            Id: "s1",
            Name: "Season 1",
            Type: "Season",
            UserData: { Played: false, UnplayedItemCount: 1 },
        } as Shown;
        const stopped = returnStop(ep(3), 50 * 10_000_000, true)!,
            hint = new ReturnHint(stopped.id, stopped.stop);
        const seasonPage = presentReturn(
            page(season, [ep(1, true), ep(2, true), ep(3)]),
            hint,
        );
        expect(seasonPage.episodes[2].UserData?.Played).toBe(true);
        expect(seasonPage.item.UserData?.Played).toBe(true);
        // A series page whose Next up was the finished episode names the one after it.
        const series: Shown = {
            Id: "show",
            Name: "Show",
            Type: "Series",
            UserData: {},
        };
        const seriesPage = presentReturn(
            {
                item: series,
                seasons: [season],
                episodes: [ep(1, true), ep(2), ep(3)],
                next: ep(2),
            },
            new ReturnHint("e2", returnStop(ep(2), minute, true)!.stop),
        );
        expect(seriesPage.next).toBeUndefined();
        expect(playItem(seriesPage.item, [], seriesPage.episodes)?.Id).toBe(
            "e3",
        );
    });

    it("predicts the server's record: an early stop keeps no position", () => {
        expect(returnStop(film, 30 * 10_000_000, false)!.stop).toEqual({
            positionTicks: 0,
            ended: false,
        });
        expect(
            shownStop(
                page(film),
                new ReturnHint("film", { positionTicks: 0, ended: false }),
            ),
        ).toBe(0);
    });

    it("passes the item's kind: video by the video rule, others as reported, live channels not at all", () => {
        const at = (Type: string, RunTimeTicks?: number) =>
            returnStop(
                { Id: "x", Type, RunTimeTicks } as Shown,
                3 * minute,
                false,
            )?.stop;
        // No runtime: the server assumes a video was played through.
        expect(at("Movie")).toEqual({ positionTicks: 0, ended: true });
        expect(at("Recording", 60 * minute)).toEqual({
            positionTicks: 3 * minute,
            ended: false,
        });
        // Audio is recorded by another rule: shown as reported.
        expect(at("Audio")).toEqual({
            positionTicks: 3 * minute,
            ended: false,
        });
        expect(at("TvChannel")).toBeUndefined();
    });

    it("keeps the stop when its report failed, until a retry lands it or the viewer changes the item", () => {
        const stopped = returnStop(film, 15 * minute, false)!,
            hint = new ReturnHint(stopped.id, stopped.stop);
        // The report failed: reads show the server's stale 12:00, the page keeps 15:00.
        hint.readLanded(hint.readStarted());
        expect(hint.active).toBe(true);
        expect(shownStop(page(film), hint)).toBe(15 * minute);
        // A retry lands it; the next read is the server's answer.
        hint.reportLanded();
        hint.readLanded(hint.readStarted());
        expect(hint.active).toBe(false);
    });
});
