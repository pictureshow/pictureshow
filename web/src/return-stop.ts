/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
// A Detail page the viewer returns to from the player shows the stop the
// player just reported from its first frame, and gives way to the server's
// answer once the report has landed and a read made after it is in. Display
// only: nothing here reports or writes (core detail-return.ts has the rules).
import type { Item } from "@pictureshow/core";
import {
    detailDisplayedUserData,
    detailSeasonShownWatched,
    reportedStop,
    type ReportedStop,
} from "../core/src/detail-return";

/** Handed from the player to the Detail page it returns to. */
export type ReturnStop = {
    id: string;
    stop: ReportedStop;
    /** The stop report has landed (or failed); a later page visit shows the server as it is. */
    settled: boolean;
};

export function returnStop(
    id: string,
    positionTicks: number,
    runtimeTicks: number | null | undefined,
    naturalEnd: boolean,
): ReturnStop {
    return {
        id,
        stop: reportedStop(positionTicks, runtimeTicks, naturalEnd),
        settled: false,
    };
}

/**
 * One Detail visit's hint. A read that started before the report landed
 * predates it, so the hint stays over it; the first read that started after
 * the report landed is the server's answer, and the hint ends there.
 */
export class ReturnHint {
    private landed = false;
    private done = false;
    constructor(
        readonly id: string,
        readonly stop: ReportedStop,
    ) {}
    reportLanded() {
        this.landed = true;
    }
    /** Call as a read starts; pass the result to readLanded when it succeeds. */
    readStarted() {
        return this.landed;
    }
    readLanded(startedAfterReport: boolean) {
        if (startedAfterReport) this.done = true;
    }
    /** The server's answer is already on the page (a completion read confirmed it). */
    end() {
        this.done = true;
    }
    get active() {
        return !this.done;
    }
}

type Page<T extends Shown> = {
    item: T;
    seasons: T[];
    episodes: T[];
    next?: T;
};

type Shown = Item & { SeasonId?: string };

/** What the page shows: its data with the reported stop over it while the hint is active. */
export function presentReturn<T extends Shown, D extends Page<T>>(
    data: D,
    hint: ReturnHint | undefined,
): D {
    if (!hint?.active) return data;
    const apply = (item: T): T =>
        item.Id === hint.id
            ? {
                  ...item,
                  UserData: detailDisplayedUserData(
                      item.UserData ?? {},
                      hint.stop,
                      true,
                  ),
              }
            : item;
    const episodes = data.episodes.map(apply);
    const played = episodes.find((e) => e.Id === hint.id);
    let item = apply(data.item);
    if (item.Type === "Season")
        item = detailSeasonShownWatched(item, episodes, true);
    const seasons = played
        ? data.seasons.map((s) =>
              s.Id === played.SeasonId
                  ? detailSeasonShownWatched(
                        s,
                        episodes.filter((e) => e.SeasonId === s.Id),
                        true,
                    )
                  : s,
          )
        : data.seasons;
    // A Next up the stop finished is no longer next: the page names the
    // episode after it from its episode list, as the server will.
    const next = data.next && apply(data.next);
    return {
        ...data,
        item,
        seasons,
        episodes,
        next: next?.UserData?.Played && next.Id === hint.id ? undefined : next,
    };
}
