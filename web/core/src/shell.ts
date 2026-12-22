/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
import { normalizeQuickConnectCode, validQuickConnectCode } from "./quick-connect";
import { serverHeaderOrigin } from "./server-headers";
type ServerIdentity = { id: string; url: string; name: string };
const host = (url: string) => {
    try {
        return new URL(url).hostname;
    } catch {
        return "";
    }
};
const shortHost = (hostname: string) =>
    hostname.startsWith("[") || /^[.0-9]+$/.test(hostname)
        ? hostname
        : hostname.split(".")[0];
export function displayServer(server: ServerIdentity, all: ServerIdentity[]) {
    const name = server.name.trim();
    const other = all.filter((s) => s.id !== server.id);
    const named =
        name &&
        !/^(?:[0-9a-f]{12}|[0-9a-f]{32}|[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12})$/i.test(
            name,
        );
    if (!named && !other.length) return null;
    const full = host(server.url),
        short = shortHost(full);
    const label = other.some((s) => shortHost(host(s.url)) === short)
        ? full
        : short;
    return named
        ? other.some((s) => s.name.trim().toLowerCase() === name.toLowerCase())
            ? name + " · " + label
            : name
        : label;
}
export type LiveInfo = {
    IsEnabled?: boolean;
    EnabledUsers?: string[];
    Services?: { Tuners?: unknown[] }[];
};
export function liveTvOffered(info: LiveInfo | null, userId?: string) {
    if (!info) return true;
    if (info.IsEnabled === false) return false;
    const plain = (s: string) => s.replaceAll("-", "").toLowerCase();
    if (
        Array.isArray(info.EnabledUsers) &&
        userId &&
        !info.EnabledUsers.some((id) => plain(id) === plain(userId))
    )
        return false;
    return !!info.Services?.some(
        (s) => !Array.isArray(s.Tuners) || s.Tuners.length > 0,
    );
}
export function railIcon(collectionType?: string, name?: string) {
    if (name?.toLowerCase().includes("youtube")) return "videos";
    return (
        (
            {
                movies: "movies",
                tvshows: "shows",
                music: "music",
                homevideos: "videos",
                musicvideos: "videos",
                boxsets: "collection",
                playlists: "playlist",
                photos: "photos",
                books: "books",
                livetv: "live-tv",
            } as Record<string, string>
        )[collectionType?.toLowerCase() ?? ""] ?? "folder"
    );
}
export function quickConnectApprovalUrl(
    serverUrl: string,
    code: string,
): string | null {
    if (serverHeaderOrigin(serverUrl) === null) return null;
    const normalized = normalizeQuickConnectCode(code);
    if (!validQuickConnectCode(normalized)) return null;
    const base = serverUrl.trim().replace(/\/+$/, "");
    return `${base}/web/#/quickconnect?code=${normalized}`;
}
