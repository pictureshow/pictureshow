/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
import { tr } from "./words";
// Not shown: internal tab names.
export type LiveTab = "Channels" | "Guide" | "Recordings" | "Schedules";
type EmptyInput = {
    tab: LiveTab;
    access?: boolean;
    manage?: boolean;
    tuner?: boolean;
    loading: boolean;
    offline: boolean;
    channels: number;
    filtered: number;
    programs: number;
    recordings: number;
    schedules: number;
    favorites: boolean;
    search: string;
};
export const recoveryActions = {
    get Back() {
        return tr("Back");
    },
    get Retry() {
        return tr("Retry");
    },
    get AllChannels() {
        return tr("Show all channels");
    },
    get Channels() {
        return tr("Go to channels");
    },
    get Guide() {
        return tr("Browse guide");
    },
    get ClearFilters() {
        return tr("Clear filters");
    },
};
export function liveEmpty(input: EmptyInput) {
    const empty = (
        title: string,
        body: string,
        action: keyof typeof recoveryActions,
    ) => ({ title, body, action, label: recoveryActions[action] });
    if (input.access === false)
        return empty(
            tr("Live TV isn't available on this account"),
            tr("Ask your server administrator to allow Live TV access."),
            // Not shown: recovery action id.
            "Back",
        );
    if (input.loading) return null;
    const tab = input.tab;
    if (tab === "Schedules" && input.manage === false)
        return empty(
            tr("Recording schedules aren't available"),
            tr("Ask your server administrator to allow recording management."),
            // Not shown: recovery action id.
            "Channels",
        );
    const contents = {
        Channels: input.channels,
        Guide: input.programs,
        Recordings: input.recordings,
        Schedules: input.schedules,
    };
    if (input.offline && !contents[tab])
        return empty(
            tr("Couldn't load Live TV"),
            tr("Couldn't reach the server. Check your connection and try again."),
            // Not shown: recovery action id.
            "Retry",
        );
    if (tab === "Channels" || tab === "Guide") {
        if (!input.channels)
            return empty(
                input.tuner === false
                    ? tr("No tuner configured")
                    : tr("No channels available"),
                tr(
                    "Ask your server administrator to add a tuner in Jellyfin's Live TV settings.",
                ),
                // Not shown: recovery action id.
                "Retry",
            );
        if (!input.filtered) {
            if (input.favorites && !input.search.trim())
                return empty(
                    tr("No favorite channels yet"),
                    tr("Star a channel to pin it here."),
                    "AllChannels",
                );
            return empty(
                tr("No matching channels"),
                tr("Try another channel name or clear your search and filters."),
                "ClearFilters",
            );
        }
        if (tab === "Guide" && !input.programs)
            return empty(
                tr("No guide data"),
                tr(
                    "Try another time, or ask your server administrator to set up a TV guide.",
                ),
                // Not shown: recovery action id.
                "Channels",
            );
    }
    if (tab === "Recordings" && !input.recordings) {
        if (input.manage === false)
            return empty(
                tr("No recordings yet"),
                tr(
                    "Recording isn't turned on for your account. Ask your server administrator.",
                ),
                // Not shown: recovery action id.
                "Channels",
            );
        return empty(
            tr("No recordings yet"),
            tr("Record a program from the guide to watch it here later."),
            // Not shown: recovery action id.
            "Guide",
        );
    }
    if (tab === "Schedules" && !input.schedules)
        return empty(
            tr("No scheduled recordings"),
            tr("Choose a program in the guide to record once or as a series."),
            // Not shown: recovery action id.
            "Guide",
        );
    return null;
}
