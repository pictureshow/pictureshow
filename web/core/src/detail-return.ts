/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
// What a Detail page shows on return from the player while its stop report is
// on its way (core DetailFeedback.kt: reportedStop, detailDisplayedUserData,
// detailSeasonShownWatched; vectors stop-rule, reported-stop, season-watched-shown).

const TICKS_PER_SECOND = 10_000_000;

/** Where this device's player stopped an item, as its stop report said. */
export type ReportedStop = { positionTicks: number; ended: boolean };

/**
 * The stop as the server will most likely record it (Jellyfin's default video
 * rule: MinResumePct 5, MaxResumePct 90, MinResumeDurationSeconds 300), so a
 * page doesn't show "Resume from 0:57" only to flip to watched a moment later.
 */
export function reportedStop(
    positionTicks: number,
    runtimeTicks: number | null | undefined,
    naturalEnd: boolean,
    video = true,
): ReportedStop {
    const position = Math.max(0, positionTicks);
    const runtime = runtimeTicks && runtimeTicks > 0 ? runtimeTicks : null;
    if (naturalEnd) return { positionTicks: 0, ended: true };
    // Not video (audio, a book): the server records it by another rule.
    if (!video) return { positionTicks: position, ended: false };
    // No runtime: Jellyfin assumes the video was played through.
    if (runtime === null) return { positionTicks: 0, ended: true };
    if (position === 0) return { positionTicks: 0, ended: false };
    if (position * 100 < runtime * 5) return { positionTicks: 0, ended: false };
    if (position * 100 > runtime * 90 || position >= runtime - TICKS_PER_SECOND)
        return { positionTicks: 0, ended: true };
    if (runtime < 300 * TICKS_PER_SECOND)
        return { positionTicks: 0, ended: true };
    return { positionTicks: position, ended: false };
}

type UserData = {
    PlaybackPositionTicks?: number;
    Played?: boolean;
    PlayedPercentage?: number | null;
    [key: string]: unknown;
};

/**
 * The user data a page shows: while the report is pending, the stop the
 * player just reported; once it has landed, the server's answer as it is.
 */
export function detailDisplayedUserData<T extends UserData>(
    server: T,
    reported: ReportedStop | null | undefined,
    reportPending: boolean,
): T {
    if (!reportPending || !reported) return server;
    if (reported.ended)
        return {
            ...server,
            Played: true,
            PlaybackPositionTicks: 0,
            PlayedPercentage: undefined,
        };
    return {
        ...server,
        PlaybackPositionTicks: reported.positionTicks,
        PlayedPercentage: undefined,
    };
}

type ShownItem = {
    Type?: string;
    LocationType?: string;
    UserData?: UserData & { UnplayedItemCount?: number };
};

/**
 * A season page shows itself watched while a stop report is on its way when
 * every episode it has (not missing) now shows watched. Seasons only.
 */
export function detailSeasonShownWatched<T extends ShownItem>(
    season: T,
    episodes: ShownItem[],
    reportPending: boolean,
): T {
    const available = episodes.filter(
        (e) => e.LocationType?.toLowerCase() !== "virtual",
    );
    const allWatched =
        available.length > 0 && available.every((e) => !!e.UserData?.Played);
    if (
        reportPending &&
        season.Type === "Season" &&
        allWatched &&
        !season.UserData?.Played
    )
        return {
            ...season,
            UserData: {
                ...season.UserData,
                Played: true,
                UnplayedItemCount: 0,
            },
        };
    return season;
}
