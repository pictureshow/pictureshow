/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
import { tr } from "./words";
export type Program = {
    Id: string;
    Name: string;
    ChannelId: string;
    ChannelName?: string;
    StartDate?: string;
    EndDate?: string;
    Overview?: string;
    IsSeries?: boolean;
    SeasonNumber?: number;
    EpisodeNumber?: number;
    EpisodeTitle?: string;
    TimerId?: string;
    SeriesTimerId?: string;
};
export type Channel = {
    Id: string;
    Name: string;
    ChannelNumber?: string;
    CurrentProgram?: Program;
    UserData?: { IsFavorite?: boolean };
};
export type LiveInfo = {
    IsEnabled?: boolean;
    Services?: { Tuners?: unknown[] | null }[];
    EnabledUsers?: string[] | null;
};

export function tunerOffered(info: LiveInfo, userId: string) {
    const canonical = (id: string) => id.replaceAll("-", "").toLowerCase();
    return (
        info.IsEnabled === true &&
        (!info.EnabledUsers ||
            info.EnabledUsers.some(
                (id) => canonical(id) === canonical(userId),
            )) &&
        (info.Services ?? []).some(
            (s) => !Array.isArray(s.Tuners) || s.Tuners.length > 0,
        )
    );
}
function instant(value?: string) {
    return value && /(?:Z|[+-]\d\d:\d\d)$/i.test(value)
        ? Date.parse(value)
        : NaN;
}
function compare(a: string, b: string) {
    return a < b ? -1 : Number(a > b);
}
function unique<T extends { Id: string }>(rows: T[]) {
    const seen = new Set<string>();
    return rows.filter(
        (row) => !!row.Id && !seen.has(row.Id) && !!seen.add(row.Id),
    );
}
export function sortedChannels(rows: Channel[]) {
    const collator = new Intl.Collator("en", {
        numeric: true,
        sensitivity: "base",
    });
    return unique(rows).sort((a, b) => {
        const first = a.ChannelNumber?.trim() ?? "",
            second = b.ChannelNumber?.trim() ?? "";
        return (
            Number(!first) - Number(!second) ||
            collator.compare(first, second) ||
            compare(a.Name.toLowerCase(), b.Name.toLowerCase()) ||
            compare(a.Id, b.Id)
        );
    });
}
export function guidePrograms(
    programs: Program[],
    channels: string[],
    start: string,
    end: string,
) {
    const lo = instant(start),
        hi = instant(end);
    if (!(hi > lo && hi - lo <= 86400000))
        // Not shown: a mistake in the code that asks.
        throw new Error("Choose a guide window of up to one day.");
    const allowed = new Set(channels);
    return unique(
        programs.filter((p) => {
            const from = instant(p.StartDate),
                to = instant(p.EndDate);
            return (
                allowed.has(p.ChannelId) && to > from && from < hi && to > lo
            );
        }),
    ).sort(
        (a, b) =>
            instant(a.StartDate) - instant(b.StartDate) ||
            compare(a.ChannelId, b.ChannelId) ||
            compare(a.Id, b.Id),
    );
}
export function onAir(program: Program, now: number) {
    return instant(program.StartDate) <= now && now < instant(program.EndDate);
}
export function guidePreview(
    program: Program,
    channel: string | undefined,
    now: number,
) {
    if (!channel?.trim()) return program.Name;
    const start = instant(program.StartDate),
        end = instant(program.EndDate);
    const values = { channel, program: program.Name };
    if (!Number.isFinite(start + end))
        // For translators: a TV channel and what it shows: "On Channel 4: News".
        return tr("On {channel}: {program}", values);
    if (now < start) return tr("Later on {channel}: {program}", values);
    if (now >= end) return tr("Earlier on {channel}: {program}", values);
    return tr("Now on {channel}: {program}", values);
}
export function programQuery(
    userId: string,
    channels: string[],
    start: string,
    end: string,
    startIndex = 0,
    limit = 100,
) {
    if (
        !channels.length ||
        channels.length > 100 ||
        limit < 1 ||
        limit > 500 ||
        startIndex < 0
    )
        // Not shown: a mistake in the code that asks.
        throw new Error("Invalid guide page.");
    return {
        userId,
        channelIds: channels.join(","),
        minEndDate: start,
        maxStartDate: end,
        startIndex: String(startIndex),
        limit: String(limit),
        enableImages: "true",
        enableUserData: "true",
        // Not shown: Jellyfin API field name.
        fields: "Overview",
    };
}
export type GuideAge = {
    fetchedAt?: number | null;
    offline?: boolean;
    refreshing?: boolean;
};
export function refreshDue(snapshot: GuideAge, now: number) {
    return (
        !snapshot.offline &&
        !snapshot.refreshing &&
        snapshot.fetchedAt != null &&
        now - snapshot.fetchedAt >= 240000
    );
}
export function guideActionAllowed(
    snapshot: GuideAge,
    channels: string[],
    p: Program,
    now: number,
) {
    return (
        snapshot.fetchedAt != null &&
        !snapshot.offline &&
        !snapshot.refreshing &&
        now >= snapshot.fetchedAt &&
        now - snapshot.fetchedAt <= 300000 &&
        channels.includes(p.ChannelId) &&
        instant(p.EndDate) > now
    );
}
export function acceptGuidePage(
    account: string,
    generation: number,
    responseAccount: string,
    responseGeneration: number,
    channels: string[],
    current: Program[],
    incoming: Program[],
) {
    if (account !== responseAccount || generation !== responseGeneration)
        return current;
    const allowed = new Set(channels);
    return unique(
        [...current, ...incoming].filter((p) => allowed.has(p.ChannelId)),
    );
}
