/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
import { episodeLabel, type Item } from "./index";
import type { Schedule } from "./live-tv";
import { recordingStatus } from "./live-tv";

const formats = new Map<string, Intl.DateTimeFormat>();
function formatter(
    locale: string | undefined,
    options: Intl.DateTimeFormatOptions,
) {
    const key = JSON.stringify([locale, options]);
    let format = formats.get(key);
    if (!format) {
        format = new Intl.DateTimeFormat(locale, options);
        formats.set(key, format);
    }
    return format;
}

export const guideDuration = 3 * 3600000;
export const slotDuration = 1800000;
export type Airing = {
    id: string;
    start: number;
    end: number;
    channel?: string;
};
export type Cell = Airing & { lane: number };
export const tickX = (tick: number) => tick * 180;
export const guideTextFits = (width: number) => width >= 72;
export const guideColumn = (tv: boolean, width: number, scale: number) =>
    tv || width >= 840 ? 200 * Math.max(scale, 1) : 80;
export const guideLane = (tv: boolean, scale: number) =>
    (tv ? 56 : 60) * Math.max(scale, 1);
export const guideRuler = (tv: boolean, scale: number, compact: boolean) =>
    tv ? Math.round(4800 * Math.max(scale, 1)) / 100 : compact ? 24 : 36;
export function guideCells(rows: Airing[], start: number, end: number): Cell[] {
    const seen = new Set<string>(),
        ends: number[] = [],
        cells: Cell[] = [];
    const sorted = rows
        .filter((row) => !seen.has(row.id) && !!seen.add(row.id))
        .sort((a, b) => a.start - b.start);
    for (const row of sorted) {
        const left = Math.max(start, row.start),
            right = Math.min(end, row.end);
        if (!(left < right)) continue;
        let lane = ends.findIndex((previous) => previous <= left);
        if (lane < 0) lane = ends.length;
        ends[lane] = right;
        cells.push({ ...row, start: left, end: right, lane });
    }
    return cells;
}
export const initialFocus = (cells: Cell[], now: number) =>
    cells.find((c) => c.start <= now && now < c.end) ??
    cells.find((c) => c.start > now) ??
    cells.at(-1);
export function nowFocus(
    channels: string[],
    rows: Airing[],
    selected: string | null,
    start: number,
    now: number,
) {
    const selectedChannel = selected?.startsWith("c:")
        ? selected.slice(2)
        : rows.find((r) => "p:" + r.id === selected)?.channel;
    const forChannel = (id: string) =>
        guideCells(
            rows.filter((r) => r.channel === id),
            start,
            start + guideDuration,
        );
    const channel =
        channels.find(
            (id) => id === selectedChannel && forChannel(id).length,
        ) ?? channels.find((id) => forChannel(id).length);
    if (!channel) return null;
    const focused = initialFocus(forChannel(channel), now);
    return focused ? "p:" + focused.id : null;
}
export function textWindow(
    x: number,
    width: number,
    viewport: number,
    visible: number,
) {
    width = Math.max(0, width);
    return {
        inset: Math.min(width, Math.max(0, viewport - x)),
        width: Math.max(
            0,
            Math.min(x + width, viewport + Math.max(visible, 0)) -
                Math.max(viewport, x),
        ),
    };
}
export function rulerVisible(
    x: number,
    width: number,
    viewport: number,
    visible: number,
) {
    return (
        width > 0 && x >= viewport + 8 && x + width <= viewport + visible - 8
    );
}
export function startWindow(now: number, zone?: string) {
    const local = formatter("en", {
        timeZone: zone,
        minute: "2-digit",
        second: "2-digit",
    }).formatToParts(now);
    const minutes = Number(local.find((p) => p.type === "minute")?.value),
        seconds = Number(local.find((p) => p.type === "second")?.value);
    return (
        now -
        ((minutes % 30) * 60 + seconds) * 1000 -
        (((now % 1000) + 1000) % 1000)
    );
}
export function guideClock(
    time: number,
    zone?: string,
    locale?: string,
    hour24?: boolean,
) {
    if (!Number.isFinite(time)) return "";
    const opts: Intl.DateTimeFormatOptions = {
        timeZone: zone,
        hour: hour24 ? "2-digit" : "numeric",
        minute: "2-digit",
    };
    if (hour24 !== undefined) opts.hourCycle = hour24 ? "h23" : "h12";
    let clock = formatter(locale, opts)
        .format(time)
        .replace(/[\u202f\u00a0]/g, " ");
    const offset = (t: number) =>
        formatter("en", {
            timeZone: zone,
            timeZoneName: "longOffset",
        })
            .formatToParts(t)
            .find((p) => p.type === "timeZoneName")?.value ?? "GMT";
    const before = offset(time - 86400000),
        after = offset(time + 86400000);
    if (before !== after) {
        const minutes = (v: string) => {
            const p = /([+-])(\d+):(\d+)/.exec(v);
            return p
                ? (p[1] === "-" ? -1 : 1) * (60 * Number(p[2]) + Number(p[3]))
                : 0;
        };
        const fold = minutes(before) - minutes(after);
        if (
            fold > 0 &&
            (offset(time - fold * 60000) !== offset(time) ||
                offset(time + fold * 60000) !== offset(time))
        )
            clock += " " + (offset(time).slice(3) || "+00:00");
    }
    return clock;
}
export const scheduleGroups = [
    "Recording now",
    "Upcoming",
    "Series rules",
    "Other schedules",
    "Past",
];
export type Rule = { schedule: Schedule; series: boolean };
export function scheduleGroup(s: Schedule, now: number) {
    const start = Date.parse(s.StartDate ?? ""),
        end = Date.parse(s.EndDate ?? "");
    if (!(end > start)) return "Other schedules";
    if (end <= now) return "Past";
    if (start > now) return "Upcoming";
    return s.Status === "InProgress" || s.Status === "New"
        ? "Recording now"
        : "Other schedules";
}
export const scheduleKey = (rule: Rule) =>
    "s:" + (rule.series ? "series:" : "timer:") + rule.schedule.Id;
export const scheduleStatus = (s: Schedule, series: boolean) =>
    s.Status?.trim()
        ? recordingStatus(s.Status)
        : series
          ? "Series rule"
          : "Status unavailable";
export const days = [
    "Monday",
    "Tuesday",
    "Wednesday",
    "Thursday",
    "Friday",
    "Saturday",
    "Sunday",
];
export function scheduleDays(input: string[]) {
    const sorted = days.filter((day) => input.includes(day));
    return sorted.length === 7
        ? "Every day"
        : sorted.join() == days.slice(0, 5).join()
          ? "Weekdays"
          : sorted.join() == days.slice(5).join()
            ? "Weekends"
            : sorted.join(", ") || "No days selected";
}
export function schedulePriority(p: number) {
    return (
        ["Lowest", "Low", "Normal", "High", "Highest"][p + 2] ??
        "Provider setting"
    );
}
export function guideReference(
    fetched: number | null,
    offline: boolean,
    now: number,
) {
    if (offline)
        return "Saved guide is for reference. Reconnect before scheduling or tuning.";
    if (fetched === null) return null;
    if (now < fetched)
        return "Guide freshness is unavailable. Refresh before scheduling or tuning.";
    if (now - fetched > 300000)
        return "Guide is out of date. Refresh before scheduling or tuning.";
    return null;
}
export const channelIdle = (unavailable: boolean, hasPrograms: boolean) =>
    unavailable
        ? "Guide unavailable"
        : hasPrograms
          ? "Nothing on now"
          : "No guide data";
export const recordingProgress = (
    growing: boolean,
    percent: number | undefined,
) =>
    growing &&
    percent !== undefined &&
    Number.isFinite(percent) &&
    percent >= 0 &&
    percent <= 100
        ? percent / 100
        : null;

type ClockSettings = { zone?: string; locale?: string; hour24?: boolean };
const dateKey = (value: number, zone?: string) =>
    formatter("en-CA", {
        timeZone: zone,
        year: "numeric",
        month: "2-digit",
        day: "2-digit",
    }).format(value);
function dayLabel(value: number, now: number, { zone, locale }: ClockSettings) {
    const date = dateKey(value, zone),
        today = dateKey(now, zone);
    if (date === today) return "Today";
    const midnight = Date.parse(today + "T00:00:00Z");
    if (date === new Date(midnight + 86400000).toISOString().slice(0, 10))
        return "Tomorrow";
    const parts = formatter(locale, {
        timeZone: zone,
        weekday: "short",
        day: "numeric",
    }).formatToParts(value);
    return ["weekday", "day"]
        .map((t) => parts.find((p) => p.type === t)?.value)
        .join(" ");
}
export function timeRange(
    start?: string,
    end?: string,
    now = Date.now(),
    settings: ClockSettings = {},
) {
    const a = Date.parse(start ?? ""),
        b = Date.parse(end ?? "");
    if (!Number.isFinite(a) || !Number.isFinite(b)) return "Time unavailable";
    const { zone, locale, hour24 } = settings;
    let first = guideClock(a, zone, locale, hour24);
    const last = guideClock(b, zone, locale, hour24),
        same = dateKey(a, zone) === dateKey(b, zone);
    const period = formatter(locale, {
        timeZone: zone,
        hour: "numeric",
        hour12: true,
    })
        .formatToParts(a)
        .find((p) => p.type === "dayPeriod")?.value;
    if (same && period && first.endsWith(period) && last.endsWith(period))
        first = first.slice(0, -period.length).trimEnd();
    const day = dayLabel(a, now, settings);
    return (
        (day === "Today" ? "" : day + " · ") +
        first +
        " – " +
        (same ? "" : dayLabel(b, now, settings) + " · ") +
        last
    );
}
export const freshnessLabel = (
    stamp: number | null,
    offline: boolean,
    { zone, locale, hour24 }: ClockSettings = {},
) =>
    stamp == null
        ? null
        : (offline ? "Offline · last loaded " : "Updated ") +
          guideClock(stamp, zone, locale, hour24);
export const isScheduled = (timer?: string) => !!timer?.trim();
export function programTimeState(end: string | undefined, now: number) {
    const time = Date.parse(end ?? "");
    return { ended: time <= now, creationAvailable: time > now };
}
export function relativeAiring(
    range: string,
    start: string | undefined,
    end: string | undefined,
    now: number,
) {
    const until = Date.parse(start ?? "") - now;
    if (programTimeState(end, now).ended) return "Ended · " + range;
    if (until > 0 && until <= 3600000)
        return "Starts in " + Math.ceil(until / 60000) + " min · " + range;
    return (until > 0 ? "Upcoming · " : "") + range;
}
export function programLines(
    channel: string | undefined,
    range: string,
    episode: string | null,
    title: string | undefined,
    tv: boolean,
) {
    const join = (values: (string | null | undefined)[]) =>
        values.filter(Boolean).join(" · ");
    return tv
        ? [join([channel, range, episode, title])]
        : [join([channel, range]), join([episode, title])].filter(Boolean);
}
export function programEpisode(season?: number, episode?: number) {
    if (season == null && episode == null) return null;
    return episodeLabel({
        Id: "",
        Name: "",
        Type: "Episode",
        ParentIndexNumber: season,
        IndexNumber: episode,
    });
}
function recordingRuntime(ticks?: number) {
    if (!ticks || ticks < 1 || ticks > 864e9) return "";
    if (ticks < 6e9) {
        const seconds = Math.max(1, Math.round(ticks / 1e7)),
            m = Math.floor(seconds / 60),
            s = seconds % 60;
        return m ? m + "m" + (s ? " " + s + "s" : "") : seconds + " s";
    }
    const m = Math.floor(ticks / 6e8);
    return m >= 60 ? Math.floor(m / 60) + "h " + (m % 60) + "m" : m + "m";
}
export type Recording = Item & {
    EpisodeTitle?: string;
    Status?: string;
    IsInProgress?: boolean;
    CompletionPercentage?: number;
    StartDate?: string;
    EndDate?: string;
};
export function recordingMetadata(
    item: Recording,
    now: number,
    settings: ClockSettings = {},
) {
    const { zone, locale, hour24 } = settings;
    const code = programEpisode(item.ParentIndexNumber, item.IndexNumber);
    const title =
        item.EpisodeTitle?.trim() ||
        (item.Name !== item.SeriesName && item.Name?.trim()) ||
        code ||
        "Recording";
    const growing = !!item.IsInProgress || item.Status === "InProgress",
        start = Date.parse(item.StartDate ?? ""),
        end = Date.parse(item.EndDate ?? "");
    const when =
        growing && end > start
            ? "Ends " + guideClock(end, zone, locale, hour24)
            : Number.isFinite(start)
              ? dayLabel(start, now, settings) +
                " · " +
                guideClock(start, zone, locale, hour24)
              : "";
    return {
        title,
        metadata: [
            code === title ? "" : code,
            when,
            recordingRuntime(item.RunTimeTicks),
        ]
            .filter(Boolean)
            .join(" · "),
        progress: recordingProgress(growing, item.CompletionPercentage),
    };
}

export const compactGuide = (height: number, tv: boolean) =>
    !tv && height < 480;
export function revealDistance(offset: number, size: number, viewport: number) {
    const end = offset + size;
    if ((offset >= 0 && end <= viewport) || (offset < 0 && end > viewport))
        return 0;
    return Math.abs(offset) < Math.abs(end - viewport)
        ? offset
        : end - viewport;
}
export type PixelCell = { id: string; x: number; width: number; lane: number };
export function viewportFocus(
    cells: PixelCell[],
    current: string | null,
    left: number,
    width: number,
) {
    if (width <= 0) return null;
    const visible = cells.filter(
        (c) => c.x + c.width > left && c.x < left + width,
    );
    const selected = cells.find((c) => c.id === current);
    if (selected && visible.includes(selected)) return selected.id;
    const crossing = visible.filter((c) => c.x <= left);
    return (
        (
            crossing.find((c) => c.lane === selected?.lane) ??
            crossing[0] ??
            visible.sort(
                (a, b) =>
                    Math.abs(a.x - left) - Math.abs(b.x - left) ||
                    Number(b.lane === selected?.lane) -
                        Number(a.lane === selected?.lane),
            )[0]
        )?.id ?? null
    );
}
export const nowEnabled = (
    keyboard: boolean,
    enabled: boolean,
    atNow: boolean,
) => enabled && (keyboard || !atNow);

export function effectiveChanges(schedule: Schedule, edits: Schedule) {
    return Object.entries(edits).some(([key, value]) => {
        const prior = schedule[key];
        if (key === "Days" && Array.isArray(value) && Array.isArray(prior)) {
            const a = new Set(prior),
                b = new Set(value);
            return a.size !== b.size || [...a].some((day) => !b.has(day));
        }
        return prior !== value;
    });
}
export const canConfirm = (
    existing: boolean,
    changed: boolean,
    busy: boolean,
    canSubmit = true,
) => canSubmit && !busy && (!existing || changed);
export const reviewLabel = (existing: boolean, changed: boolean) =>
    existing
        ? changed
            ? "Review changes"
            : "Review schedule"
        : "Review recording";
export function reviewSummary(
    s: Schedule,
    series: boolean,
    existing: boolean,
    touch: boolean,
    now = Date.now(),
    settings: ClockSettings = {},
) {
    if (existing)
        return (
            "Applies these options to this " +
            (series ? "series rule" : "recording schedule") +
            "."
        );
    if (!series)
        return touch
            ? "Records this airing once."
            : "Records " +
                  (s.Name || "this airing") +
                  " on " +
                  (s.ChannelName || "this channel") +
                  ", " +
                  timeRange(s.StartDate, s.EndDate, now, settings) +
                  ".";
    const episodes =
        s.RecordNewOnly === true
            ? "new episodes"
            : s.RecordNewOnly === false
              ? "all episodes"
              : "episodes";
    const channels =
        s.RecordAnyChannel === true
            ? " on any channel"
            : s.RecordAnyChannel === false
              ? " on this channel"
              : " using the options below";
    return (
        "Records " +
        episodes +
        channels +
        ". Recordings you already have stay if you cancel."
    );
}
