/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
export function catalogReturnRefresh(page: string): string {
    switch (page) {
        case "Home": return "HomeRows";
        case "Detail": return "TitleAndChildren";
        case "Library": case "Person": return "LoadedCards";
        case "Search": return "SearchResults";
        default: return "None";
    }
}
export function playbackReturnData(previous: Record<string, unknown>, position: number, ended: boolean) {
    return { ...previous, PlaybackPositionTicks: ended ? 0 : Math.max(0, position), Played: !!previous.Played || ended };
}
export type WatchingPlace = { index: number; fromStart: boolean };
export function watchingPlace(
    seenFirst: string | null | undefined,
    ids: string[],
    savedId: string | null | undefined,
    savedIndex: number,
    along: boolean,
): WatchingPlace {
    if (!ids.length) return { index: -1, fromStart: false };
    if (seenFirst != null && ids[0] !== seenFirst && !along) {
        return { index: 0, fromStart: true };
    }
    const kept = savedId != null ? ids.indexOf(savedId) : -1;
    return {
        index:
            kept >= 0
                ? kept
                : Math.max(0, Math.min(ids.length - 1, savedIndex)),
        fromStart: false,
    };
}
