/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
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
    Back: "Back",
    Retry: "Retry",
    AllChannels: "Show all channels",
    Channels: "Go to channels",
    Guide: "Browse guide",
    ClearFilters: "Clear filters",
};
export function liveEmpty(input: EmptyInput) {
    const empty = (
        title: string,
        body: string,
        action: keyof typeof recoveryActions,
    ) => ({ title, body, action, label: recoveryActions[action] });
    if (input.access === false)
        return empty(
            "Live TV isn't available on this account",
            "Ask your server administrator to allow Live TV access.",
            "Back",
        );
    if (input.loading) return null;
    const tab = input.tab;
    if (tab === "Schedules" && input.manage === false)
        return empty(
            "Recording schedules aren't available",
            "Ask your server administrator to allow recording management.",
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
            "Couldn't load Live TV",
            "Couldn't reach the server. Check your connection and try again.",
            "Retry",
        );
    if (tab === "Channels" || tab === "Guide") {
        if (!input.channels)
            return empty(
                input.tuner === false
                    ? "No tuner configured"
                    : "No channels available",
                "Ask your server administrator to add a tuner in Jellyfin's Live TV settings.",
                "Retry",
            );
        if (!input.filtered) {
            if (input.favorites && !input.search.trim())
                return empty(
                    "No favorite channels yet",
                    "Star a channel to pin it here.",
                    "AllChannels",
                );
            return empty(
                "No matching channels",
                "Try another channel name or clear your search and filters.",
                "ClearFilters",
            );
        }
        if (tab === "Guide" && !input.programs)
            return empty(
                "No guide data",
                "Try another time, or ask your server administrator to set up a TV guide.",
                "Channels",
            );
    }
    if (tab === "Recordings" && !input.recordings) {
        if (input.manage === false)
            return empty(
                "No recordings yet",
                "Recording isn't turned on for your account. Ask your server administrator.",
                "Channels",
            );
        return empty(
            "No recordings yet",
            "Record a program from the guide to watch it here later.",
            "Guide",
        );
    }
    if (tab === "Schedules" && !input.schedules)
        return empty(
            "No scheduled recordings",
            "Choose a program in the guide to record once or as a series.",
            "Guide",
        );
    return null;
}
