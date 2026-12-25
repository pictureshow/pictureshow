/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
import { tr } from "./words";

export type RemoteTrack = {
    type: "Audio" | "Subtitle";
    index: number;
    label: string;
};

export type RemoteNowPlaying = {
    item: string;
    title: string | null;
    durationTicks: string;
    positionTicks: string;
    paused: boolean;
    canSeek: boolean;
    audio: number | null;
    subtitle: number | null;
    volume: number | null;
    muted: boolean;
    tracks: RemoteTrack[];
};

export type RemoteTarget = {
    session: string;
    device: string;
    name: string;
    client: string;
    viewer: string | null;
    viewerName: string | null;
    sameViewer: boolean;
    duplicateName: boolean;
    commands: string[];
    now: RemoteNowPlaying | null;
};

export function normalizedId(value: unknown): string | null {
    if (typeof value !== "string") return null;
    const compact = value.toLowerCase().replaceAll("-", "");
    return /^[0-9a-f]{32}$/.test(compact) ? compact : null;
}

export function remoteTrackSelected(
    reported: number | null | undefined,
    offered: number,
): boolean {
    return reported != null && reported === offered;
}

export function remoteTargetsPath(viewer: string): string {
    return `Sessions?controllableByUserId=${viewer}`;
}

export function remoteSocketUrl(serverUrl: string): string | null {
    const base = serverUrl.trim().replace(/\/+$/, "");
    const lower = base.toLowerCase();
    let prefix: string;
    let offset: number;
    if (lower.startsWith("https://")) {
        prefix = "wss://";
        offset = 8;
    } else if (lower.startsWith("http://")) {
        prefix = "ws://";
        offset = 7;
    } else {
        return null;
    }
    const rest = base.slice(offset);
    return rest.trim().length > 0 ? `${prefix}${rest}/socket` : null;
}

function textField(v: unknown): string | null {
    return typeof v === "string" && v.trim().length > 0 ? v : null;
}

function flagField(v: unknown): boolean {
    return v === true;
}

function intField(v: unknown): number | null {
    if (typeof v === "number" && Number.isInteger(v) && v >= -2147483648 && v <= 2147483647) {
        return v;
    }
    if (typeof v === "bigint" && v >= -2147483648n && v <= 2147483647n) {
        return Number(v);
    }
    return null;
}

function ticksField(v: unknown): string {
    if (typeof v === "bigint") {
        if (v < -9223372036854775808n || v > 9223372036854775807n) return "0";
        return v < 0n ? "0" : v.toString();
    }
    if (typeof v === "number" && Number.isInteger(v) && Number.isFinite(v)) {
        return v < 0 ? "0" : BigInt(v).toString();
    }
    return "0";
}

function stringsField(v: unknown): string[] {
    if (!Array.isArray(v)) return [];
    const out: string[] = [];
    for (const item of v) {
        const s = textField(item);
        if (s !== null) out.push(s);
    }
    return out;
}

function extractTracks(streams: unknown): RemoteTrack[] {
    if (!Array.isArray(streams)) return [];
    const out: RemoteTrack[] = [];
    for (const el of streams) {
        if (!el || typeof el !== "object" || Array.isArray(el)) continue;
        const stream = el as Record<string, unknown>;
        const type = textField(stream.Type);
        if (type !== "Audio" && type !== "Subtitle") continue;
        const index = intField(stream.Index);
        if (index === null) continue;
        const label =
            textField(stream.DisplayTitle) ??
            textField(stream.Language) ??
            (type === "Audio"
                ? // For translators: a sound track nobody named, with its number.
                  tr("Audio {n}", { n: index })
                : // For translators: a subtitle track nobody named, with its number.
                  tr("Subtitle {n}", { n: index }));
        out.push({ type, index, label });
    }
    return out;
}

function cmpStr(a: string, b: string): number {
    return a < b ? -1 : a > b ? 1 : 0;
}

export function remoteTargets(
    sessions: unknown[],
    viewer: string,
    selfDevice: string,
): RemoteTarget[] {
    const me = normalizedId(viewer);
    const rows: RemoteTarget[] = [];
    for (const el of sessions) {
        if (!el || typeof el !== "object" || Array.isArray(el)) continue;
        const row = el as Record<string, unknown>;
        const session = textField(row.Id);
        if (!session || !/^[A-Za-z0-9-]+$/.test(session)) continue;
        const device = textField(row.DeviceId);
        if (!device || device === selfDevice) continue;
        if (!flagField(row.SupportsRemoteControl)) continue;
        if (!stringsField(row.PlayableMediaTypes).includes("Video")) continue;
        const rawUser = normalizedId(textField(row.UserId));
        const user = rawUser && !/^0+$/.test(rawUser) ? rawUser : null;
        const same = user !== null && user === me;
        const nowItem =
            row.NowPlayingItem &&
            typeof row.NowPlayingItem === "object" &&
            !Array.isArray(row.NowPlayingItem)
                ? (row.NowPlayingItem as Record<string, unknown>)
                : null;
        const item = normalizedId(textField(nowItem?.Id));
        const state =
            row.PlayState &&
            typeof row.PlayState === "object" &&
            !Array.isArray(row.PlayState)
                ? (row.PlayState as Record<string, unknown>)
                : null;
        rows.push({
            session,
            device,
            name: textField(row.DeviceName) ?? tr("Unnamed device"),
            client: textField(row.Client) ?? "",
            viewer: user,
            viewerName: user !== null ? textField(row.UserName) : null,
            sameViewer: same,
            duplicateName: false,
            commands: [...new Set(stringsField(row.SupportedCommands))],
            now: item
                ? {
                      item,
                      title: same ? textField(nowItem?.Name) : null,
                      durationTicks: ticksField(nowItem?.RunTimeTicks),
                      positionTicks: ticksField(state?.PositionTicks),
                      paused: flagField(state?.IsPaused),
                      canSeek: flagField(state?.CanSeek),
                      audio: intField(state?.AudioStreamIndex),
                      subtitle: intField(state?.SubtitleStreamIndex),
                      volume: intField(state?.VolumeLevel),
                      muted: flagField(state?.IsMuted),
                      tracks: same ? extractTracks(nowItem?.MediaStreams) : [],
                  }
                : null,
        });
    }
    const counts = new Map<string, number>();
    for (const r of rows) counts.set(r.name, (counts.get(r.name) ?? 0) + 1);
    return rows
        .map((r) => ({ ...r, duplicateName: (counts.get(r.name) ?? 0) > 1 }))
        .sort(
            (a, b) =>
                Number(!a.sameViewer) - Number(!b.sameViewer) ||
                cmpStr(a.name, b.name) ||
                cmpStr(a.session, b.session),
        );
}
