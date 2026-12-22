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

export type ObservedLiveWindowInput = {
    offsetMs: number;
    durationMs: number;
    defaultPositionMs: number;
    seekable: boolean;
};

export const LIVE_SEEK_MARK_DP = 32;
export const LIVE_SEEK_DISABLED_ALPHA = 0.38;
export const LIVE_SEEK_SCRIM_ALPHA = 0.4;
export const LIVE_REVIEW_SUMMARY_MIN_HEIGHT_DP = 48;
export const LIVE_DISABLED_FOCUS_BORDER_DP = 2;
export const QUALITY_SCROLL_DIVIDER_DP = 1;
export const RECORDING_DETAIL_MUTATION_SIZE_DP = 48;
export const RECORDING_DETAIL_LABEL_MIN_HEIGHT_DP = 28;
const FOCUS_SCALE_OVERHANG = 0.05;

export const liveChannelMonogramVisible = (imageLoaded: boolean) => !imageLoaded;

export const liveDisclosureRotation = (expanded: boolean) =>
    expanded ? -90 : 90;

export const liveEditorShouldRevealHeader = (
    tv: boolean,
    firstActionRowFocused: boolean,
) => tv && firstActionRowFocused;

export const liveReviewSummaryFocusable = (tv: boolean) => tv;

export function qualityScrollCues(
    offsetDp: number,
    remainingDp: number,
): [boolean, boolean] {
    return [offsetDp > 8, remainingDp > 8];
}

export function recordingDetailActionOrder(
    hasFromStart: boolean,
    hasDownload: boolean,
): string[] {
    const out = ["primary"];
    if (hasFromStart) out.push("from-start");
    if (hasDownload) out.push("download");
    out.push("played", "favorite");
    return out;
}

export function touchTabFor(route?: string | null): string | null {
    if (route === "home") return "home";
    if (route === "libraries" || route === "live-tv") return "libraries";
    if (route?.startsWith("search?")) return "search";
    if (route === "seerr") return "seerr";
    if (route === "seerr-connect") return "settings";
    if (
        route === "settings" ||
        route === "accounts" ||
        route === "about" ||
        route === "licenses" ||
        route === "supporter" ||
        route?.startsWith("license/")
    ) {
        return "settings";
    }
    return null;
}

export function isLiveTvLibrary(item: {
    Type?: string;
    CollectionType?: string | null;
}): boolean {
    return (
        (item.Type === "UserView" || item.Type === "CollectionFolder") &&
        item.CollectionType?.toLowerCase() === "livetv"
    );
}

export function liveOrdinaryLibraries<
    T extends { Type?: string; CollectionType?: string | null },
>(libraries: T[]): T[] {
    return libraries.filter((item) => !isLiveTvLibrary(item));
}

export function liveVisibleError(message: string): string {
    return /\bhttp\b|\b[45][0-9]{2}\b/i.test(message)
        ? "Couldn't complete this change. Check your connection and try again."
        : message;
}

export function liveRefreshPresentation(
    loading: boolean,
    writing: boolean,
    tv: boolean,
    pulled: boolean,
): { pullRefreshing: boolean; headerLoading: boolean } {
    return {
        pullRefreshing: loading && pulled && !tv,
        headerLoading: writing || (loading && (tv || !pulled)),
    };
}

export function liveScrollOwner(tab: string, linear: boolean): string {
    return tab === "Guide" ? (linear ? "Guide:List" : "Guide:Grid") : tab;
}

export const liveGuideUnavailable = (readFailed: boolean) => readFailed;

export const livePauseRequestsControlFocus = (
    live: boolean,
    surfaceFocused: boolean,
) => live && surfaceFocused;

export const liveProgramRecordInitialFocus = (tv: boolean, primary: boolean) =>
    tv && primary;

export const liveProgramContentInset = (tv: boolean) => (tv ? 16 : 0);

export function liveRecordingStatus(status: string): string {
    switch (status) {
        case "New":
            return "Scheduled";
        case "InProgress":
            return "Recording";
        case "Completed":
            return "Completed";
        case "Cancelled":
            return "Cancelled";
        case "ConflictedOk":
            return "Overlaps";
        case "ConflictedNotOk":
            return "Won’t record";
        case "Error":
            return "Failed";
        default:
            return `Unknown status (${status})`;
    }
}

export function liveProgramRecordingLabel(status: string): string {
    return status === "New"
        ? "Recording scheduled"
        : liveRecordingStatus(status);
}

function windowCanTimeShift(w?: ObservedLiveWindowInput | null): boolean {
    return Boolean(w && w.seekable && w.durationMs > 0);
}

function windowContains(
    w: ObservedLiveWindowInput | null | undefined,
    positionMs: number,
): boolean {
    return (
        windowCanTimeShift(w) &&
        positionMs >= 0 &&
        positionMs <= w!.durationMs
    );
}

function windowGoLive(
    w: ObservedLiveWindowInput | null | undefined,
): number | null {
    if (!w || w.durationMs <= 0) return null;
    if (w.defaultPositionMs < 0 || w.defaultPositionMs > w.durationMs)
        return null;
    return w.defaultPositionMs;
}

function windowBehindLiveMs(
    w: ObservedLiveWindowInput | null | undefined,
    positionMs: number,
): number | null {
    const goLive = windowGoLive(w);
    if (goLive === null || !w || positionMs < 0 || positionMs > w.durationMs) {
        return null;
    }
    return Math.max(0, goLive - positionMs);
}

function windowAtLiveEdge(
    w: ObservedLiveWindowInput | null | undefined,
    positionMs: number,
    expired = false,
): boolean {
    if (expired) return false;
    const behind = windowBehindLiveMs(w, positionMs);
    return behind !== null && behind <= 2000;
}

export function touchLiveSliderAvailable(
    window: ObservedLiveWindowInput | null | undefined,
    expired: boolean,
): boolean {
    return windowCanTimeShift(window) && !expired;
}

export function liveTrackPositionFraction(
    window: ObservedLiveWindowInput | null | undefined,
    positionMs: number,
    expired = false,
): number | null {
    if (!window || !windowContains(window, positionMs) || expired) return null;
    const edge = windowGoLive(window);
    if (edge == null || edge <= 0) return null;
    if (windowAtLiveEdge(window, positionMs)) return 1;
    return Math.max(0, Math.min(1, positionMs / edge));
}

export function liveBufferScrubEnd(window: ObservedLiveWindowInput): number {
    const edge = windowGoLive(window);
    return edge != null && edge > 0 ? edge : Math.max(0, window.durationMs);
}

export function liveBufferSliderPosition(
    window: ObservedLiveWindowInput,
    positionMs: number,
    expired: boolean,
): number {
    const end = liveBufferScrubEnd(window);
    const fraction = liveTrackPositionFraction(window, positionMs, expired);
    if (fraction !== null) return fraction * end;
    return Math.max(0, Math.min(end, positionMs));
}

export function liveBufferEndpointLabels(
    window: ObservedLiveWindowInput | null | undefined,
    positionMs: number,
    expired: boolean,
): [string, string] {
    if (expired) return ["Buffer expired", ""];
    if (!windowCanTimeShift(window)) return ["Time shift unavailable", ""];
    if (liveTrackPositionFraction(window, positionMs, expired) !== null) {
        return ["Available buffer · start", "Live edge"];
    }
    return ["Measured buffer", "Live edge unavailable"];
}

function formatPlayerTime(milliseconds: number): string {
    const seconds = Math.trunc(Math.max(0, milliseconds) / 1000);
    const hours = Math.trunc(seconds / 3600);
    const mins = Math.trunc((seconds % 3600) / 60);
    const secs = String(seconds % 60).padStart(2, "0");
    return hours > 0
        ? `${hours}:${String(mins).padStart(2, "0")}:${secs}`
        : `${Math.trunc(seconds / 60)}:${secs}`;
}

export function behindLiveClock(behindMs: number | null | undefined): string {
    return behindMs != null ? `−${formatPlayerTime(behindMs)}` : "Live";
}

export function liveBehindDescription(behindMs: number): string {
    const seconds = Math.trunc(Math.max(0, behindMs) / 1000);
    const minutes = Math.trunc(seconds / 60);
    return minutes > 0
        ? `${minutes} min ${seconds % 60} sec behind live`
        : `${seconds} sec behind live`;
}

export type LiveTimelineReadout = { status: string; clock: string };

export function liveTimelineReadout(
    window: ObservedLiveWindowInput | null | undefined,
    positionMs: number,
    paused: boolean,
    expired: boolean,
    canTimeShift: boolean,
): LiveTimelineReadout {
    if (expired) return { status: "Paused · Buffer expired", clock: "" };
    if (!canTimeShift) return { status: "Time shift unavailable", clock: "" };
    const behind = windowBehindLiveMs(window, positionMs);
    if (behind === null) {
        return { status: "Live position unavailable", clock: "" };
    }
    if (windowAtLiveEdge(window, positionMs, expired)) {
        return { status: paused ? "Paused · At live edge" : "Live", clock: "" };
    }
    return {
        status: paused ? "Paused" : "",
        clock: behindLiveClock(behind),
    };
}

export function liveTimelineLabel(
    paused: boolean,
    canTimeShift: boolean,
    expired: boolean,
    behindMs: number | null | undefined = null,
): string {
    if (expired) return "Paused · Buffer expired. Go live to resume.";
    if (!canTimeShift) return "Live · Time shift unavailable";
    if (behindMs == null) return "Live position unavailable";
    if (paused && behindMs > 2000) {
        return `Paused · ${liveBehindDescription(behindMs)}`;
    }
    if (paused) return "Paused · At live edge";
    if (behindMs > 2000) return liveBehindDescription(behindMs);
    return "Live";
}

export function liveTimelineVisualStatus(
    readout: LiveTimelineReadout,
    behindMs: number | null | undefined,
): string {
    if (readout.clock && behindMs != null) {
        return [readout.status, liveBehindDescription(behindMs)]
            .filter((s) => s.trim().length > 0)
            .join(" · ");
    }
    return readout.status;
}

export function liveForwardSeekAllowed(
    isLive: boolean,
    window: ObservedLiveWindowInput | null | undefined,
    positionMs: number,
    expired: boolean,
): boolean {
    return (
        !isLive ||
        (windowContains(window, positionMs) &&
            !expired &&
            !windowAtLiveEdge(window, positionMs, expired))
    );
}

export function liveGuideFocusShift(
    x: number,
    width: number,
    viewportLeft: number,
    viewportWidth: number,
): number {
    const growth = Math.max(0, width) * 0.05;
    const minimum = viewportLeft + 8 - (x - growth);
    const maximum = viewportLeft + viewportWidth - 8 - (x + width + growth);
    const requested =
        minimum <= maximum
            ? Math.max(minimum, Math.min(maximum, 0))
            : minimum;
    const limit = growth + 8;
    return Math.max(-limit, Math.min(limit, requested));
}

function focusedCardScrollDistance(
    offset: number,
    size: number,
    containerSize: number,
    margin: number,
    wanted: number,
    scrollToTop: number | null = null,
    topInset = 0,
): number {
    const overhang = size * FOCUS_SCALE_OVERHANG + margin;
    if (size + 2 * overhang + topInset >= containerSize) {
        return offset - overhang - topInset;
    }
    if (
        scrollToTop !== null &&
        offset + scrollToTop + size + overhang <= containerSize
    ) {
        return -scrollToTop;
    }
    const top = offset - wanted;
    if (top < overhang + topInset) return offset - overhang - topInset;
    if (top + size + overhang > containerSize) {
        return offset + size + overhang - containerSize;
    }
    return wanted;
}

function sectionTitleScrollDistance(
    distance: number,
    offset: number,
    size: number,
    containerSize: number,
    margin: number,
    above: number,
    gap: number,
): number {
    const top = offset - distance;
    if (top >= above || top <= gap) return distance;
    if (above + size + size * FOCUS_SCALE_OVERHANG + margin <= containerSize) {
        return offset - above;
    }
    const overhang = size * FOCUS_SCALE_OVERHANG;
    return overhang <= gap
        ? offset - gap
        : offset - Math.max(above, overhang);
}

export function liveRecordingScrollDistance(
    offset: number,
    size: number,
    containerSize: number,
    margin: number,
    above: number,
    heading: number,
    topInset: number,
    bottomInset: number,
): number {
    const available = Math.max(0, containerSize - topInset - bottomInset);
    const safeOffset = offset - topInset;
    const distance = focusedCardScrollDistance(
        safeOffset,
        size,
        available,
        margin,
        safeOffset - above,
    );
    return sectionTitleScrollDistance(
        distance,
        safeOffset,
        size,
        available,
        margin,
        above,
        Math.max(0, above - heading),
    );
}

export function liveRecordingTrailingSpace(
    viewportHeight: number,
    shelfHeight: number,
    topInset: number,
    contentPadding: number,
): number {
    return Math.max(contentPadding, viewportHeight - shelfHeight - topInset);
}

export function liveRecordingCaptionHeight(
    fontScale: number,
    titleLineHeight: number,
    metadataLineHeight: number,
): number {
    return (titleLineHeight * 2 + metadataLineHeight * 2) * fontScale + 24;
}
