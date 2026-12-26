/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
import { normalizeSearch } from "./catalog-search";

export const SeerrPermission = {
    ADMIN: 2n,
    REQUEST: 32n,
    REQUEST_MOVIE: 262144n,
    REQUEST_TV: 524288n,
} as const;

export type SeerrUser = {
    id: number;
    displayName?: string | null;
    username?: string | null;
    jellyfinUsername?: string | null;
    jellyfinUserId?: string | null;
    permissions?: number;
};

export function seerrCanRequest(
    permissions: number | bigint,
    type: string,
): boolean {
    let specific: bigint;
    if (type === "movie") specific = SeerrPermission.REQUEST_MOVIE;
    else if (type === "tv") specific = SeerrPermission.REQUEST_TV;
    else return false;
    const bits = BigInt(permissions);
    return (
        (bits &
            (SeerrPermission.ADMIN | SeerrPermission.REQUEST | specific)) !==
        0n
    );
}

export type SeerrSeasonStatus = {
    seasonNumber: number;
    status?: number;
};

export type SeerrMediaRequest = {
    id?: number;
    status?: number;
    is4k?: boolean;
    seasons?: SeerrSeasonStatus[];
};

export type SeerrMedia = {
    tmdbId?: number;
    mediaType?: string;
    status?: number;
    seasons?: SeerrSeasonStatus[];
    requests?: SeerrMediaRequest[];
};

export type SeerrSeason = {
    seasonNumber: number;
    name?: string;
    episodeCount?: number;
};

export type SeerrTitle = {
    id: number;
    mediaType?: string;
    title?: string | null;
    name?: string | null;
    posterPath?: string | null;
    releaseDate?: string | null;
    firstAirDate?: string | null;
    overview?: string | null;
    mediaInfo?: SeerrMedia | null;
    seasons?: SeerrSeason[];
};

export type SeerrRequest = {
    id: number;
    status: number;
    type: string;
    is4k?: boolean;
    media: SeerrMedia;
    seasons?: SeerrSeasonStatus[];
};

export type SeerrMode = "JELLYFIN" | "API_KEY";

export type SeerrSecret = {
    apiKey?: string;
    cookie?: string;
    username?: string;
    password?: string;
};

export type SeerrStatus =
    | "UNKNOWN"
    | "PENDING"
    | "PROCESSING"
    | "PARTIAL"
    | "AVAILABLE"
    | "BLOCKED"
    | "DELETED"
    | "APPROVED"
    | "DECLINED"
    | "FAILED"
    | "COMPLETED";

export type SeerrError =
    | "UNREACHABLE"
    | "PASSWORD"
    | "API_KEY"
    | "EXPIRED"
    | "PERMISSION"
    | "QUOTA"
    | "ALREADY_REQUESTED"
    | "BLOCKED"
    | "NOT_LINKED"
    | "SERVER"
    | "ADDRESS"
    | "STORAGE";

export class SeerrFailure extends Error {
    constructor(readonly reason: SeerrError) {
        super(reason);
    }
}

export function seerrPosterUrl(
    path?: string | null,
    width = 342,
): string | null {
    if (!path || path.length <= 1 || !path.startsWith("/") || path.includes("..")) {
        return null;
    }
    if (!/^[A-Za-z0-9._-]+$/.test(path.slice(1))) return null;
    return `https://image.tmdb.org/t/p/w${width}${path}`;
}

export function normalizeSeerrUrl(value: string): string {
    const trimmed = value.trim();
    if (!trimmed || /\s/.test(trimmed)) {
        // Not shown: caught by callers and turned into SeerrError.ADDRESS.
        throw new Error("Not an address");
    }
    const raw = trimmed.includes("://") ? trimmed : `https://${trimmed}`;
    const scheme = raw.slice(0, raw.indexOf("://")).toLowerCase();
    if (scheme !== "http" && scheme !== "https") {
        // Not shown: caught by callers and turned into SeerrError.ADDRESS.
        throw new Error("Unsupported protocol");
    }
    if (raw.includes("?") || raw.includes("#")) {
        // Not shown: caught by callers and turned into SeerrError.ADDRESS.
        throw new Error("Queries and fragments are not allowed");
    }
    let url: URL;
    try {
        url = new URL(raw);
    } catch {
        // Not shown: caught by callers and turned into SeerrError.ADDRESS.
        throw new Error("Not an address");
    }
    if (url.protocol !== `${scheme}:`) {
        // Not shown: caught by callers and turned into SeerrError.ADDRESS.
        throw new Error("Protocol mismatch");
    }
    if (!url.hostname || url.username || url.password) {
        // Not shown: caught by callers and turned into SeerrError.ADDRESS.
        throw new Error("Invalid host or credentials");
    }
    // Reject URLs containing `@` in the authority (empty userinfo like https://@host).
    const afterScheme = raw.slice(raw.indexOf("://") + 3);
    const authority = afterScheme.split("/", 1)[0];
    if (authority.includes("@")) {
        // Not shown: caught by callers and turned into SeerrError.ADDRESS.
        throw new Error("Credentials are not allowed");
    }
    let path = url.pathname.replace(/\/+$/, "");
    if (path.endsWith("/api/v1")) {
        path = path.slice(0, -"/api/v1".length).replace(/\/+$/, "");
    }
    const defaultPort = scheme === "https" ? "443" : "80";
    const port = url.port && url.port !== defaultPort ? `:${url.port}` : "";
    const host = url.hostname.toLowerCase();
    const formattedHost =
        host.includes(":") && !host.startsWith("[") ? `[${host}]` : host;
    return `${scheme}://${formattedHost}${port}${path}`;
}

export function encodeSeerrQuery(value: string): string {
    const bytes = new TextEncoder().encode(value);
    const hex = "0123456789ABCDEF";
    let out = "";
    for (const b of bytes) {
        if (
            (b >= 0x41 && b <= 0x5a) ||
            (b >= 0x61 && b <= 0x7a) ||
            (b >= 0x30 && b <= 0x39) ||
            b === 0x2d ||
            b === 0x2e ||
            b === 0x5f ||
            b === 0x7e
        ) {
            out += String.fromCharCode(b);
        } else {
            out += "%" + hex[b >>> 4] + hex[b & 15];
        }
    }
    return out;
}

export function seerrMediaStatus(value: number): SeerrStatus {
    switch (value) {
        case 2:
            return "PENDING";
        case 3:
            return "PROCESSING";
        case 4:
            return "PARTIAL";
        case 5:
            return "AVAILABLE";
        case 6:
            return "BLOCKED";
        case 7:
            return "DELETED";
        default:
            return "UNKNOWN";
    }
}

export function seerrRequestStatus(value: number): SeerrStatus {
    switch (value) {
        case 1:
            return "PENDING";
        case 2:
            return "APPROVED";
        case 3:
            return "DECLINED";
        case 4:
            return "FAILED";
        case 5:
            return "COMPLETED";
        default:
            return "UNKNOWN";
    }
}

export function seerrRequestDisplay(request: SeerrRequest): SeerrStatus {
    const media = seerrMediaStatus(request.media.status ?? 1);
    if (media === "AVAILABLE") return "AVAILABLE";
    if (request.status === 5) return "AVAILABLE";
    if (media === "PARTIAL" && request.status === 2) return "PARTIAL";
    if (media === "PROCESSING" && request.status === 2) return "PROCESSING";
    return seerrRequestStatus(request.status);
}

function seerrTitleLabel(t: SeerrTitle): string {
    return t.title ?? t.name ?? String(t.id);
}

function seerrTitleYear(t: SeerrTitle): string {
    return (t.releaseDate ?? t.firstAirDate ?? "").slice(0, 4);
}

function seerrTitleKey(name: string, year: string): string {
    return `${normalizeSearch(name).toLowerCase()}|${year}`;
}

export function seerrSearchOffers(
    titles: SeerrTitle[],
    library: Array<[string, number | null | undefined]> = [],
): SeerrTitle[] {
    const owned = new Set(
        library.map(([name, year]) =>
            seerrTitleKey(name, year != null ? String(year) : ""),
        ),
    );
    const seen = new Set<string>();
    const out: SeerrTitle[] = [];
    for (const t of titles) {
        const mediaType = t.mediaType ?? "";
        if (mediaType !== "movie" && mediaType !== "tv") continue;
        if (t.mediaInfo?.status === 5) continue;
        if (owned.has(seerrTitleKey(seerrTitleLabel(t), seerrTitleYear(t)))) {
            continue;
        }
        const key = `${mediaType}:${t.id}`;
        if (seen.has(key)) continue;
        seen.add(key);
        out.push(t);
    }
    return out;
}

export function seerrTakenSeasons(
    title: SeerrTitle,
): Record<number, SeerrStatus> {
    const media = title.mediaInfo;
    if (!media) return {};
    const taken: Record<number, SeerrStatus> = {};
    for (const s of media.seasons ?? []) {
        const status = s.status ?? 1;
        if (status !== 1 && status !== 7) {
            taken[s.seasonNumber] = seerrMediaStatus(status);
        }
    }
    for (const request of media.requests ?? []) {
        const reqStatus = request.status ?? 1;
        if (request.is4k || reqStatus === 3 || reqStatus === 5) continue;
        for (const season of request.seasons ?? []) {
            if (!(season.seasonNumber in taken)) {
                taken[season.seasonNumber] =
                    reqStatus === 2 ? "APPROVED" : "PENDING";
            }
        }
    }
    return taken;
}

export function seerrSelectableSeasons(title: SeerrTitle): number[] {
    const taken = seerrTakenSeasons(title);
    const nums = new Set<number>();
    for (const s of title.seasons ?? []) {
        if (
            s.seasonNumber > 0 &&
            (s.episodeCount ?? 0) > 0 &&
            !(s.seasonNumber in taken)
        ) {
            nums.add(s.seasonNumber);
        }
    }
    return [...nums].sort((a, b) => a - b);
}

export function seerrMovieRequestable(title: SeerrTitle): boolean {
    const status = title.mediaInfo?.status ?? 1;
    return status === 1 || status === 7;
}

export function seerrError(
    status: number,
    body: string,
    login = false,
    apiKey = false,
): SeerrError {
    const text = body.toLowerCase();
    if (status >= 300 && status <= 399) return "ADDRESS";
    if (status === 404 && (login || apiKey)) return "ADDRESS";
    if (text.includes("quota")) return "QUOTA";
    if (text.includes("blocklist")) return "BLOCKED";
    if (
        status === 409 ||
        status === 202 ||
        // Not shown: matching Seerr's English error response.
        text.includes("already exists") ||
        // Not shown: matching Seerr's English error response.
        text.includes("no seasons available")
    ) {
        return "ALREADY_REQUESTED";
    }
    if (login && (status === 401 || status === 403)) return "PASSWORD";
    if (apiKey && (status === 401 || status === 403)) return "API_KEY";
    if (status === 401) return "EXPIRED";
    if (status === 403) return "PERMISSION";
    return "SERVER";
}

export function seerrAuthHeaders(
    mode: SeerrMode,
    secret: SeerrSecret,
    userId: number,
    lookup = false,
): Array<[string, string]> {
    if (mode === "JELLYFIN") {
        const cookie = secret.cookie ?? "";
        // Not shown: HTTP header name.
        return cookie ? [["Cookie", cookie]] : [];
    }
    const apiKey = secret.apiKey ?? "";
    if (lookup) return [["X-Api-Key", apiKey]];
    if (userId > 0) {
        return [
            ["X-Api-Key", apiKey],
            ["X-API-User", String(userId)],
        ];
    }
    throw new SeerrFailure("NOT_LINKED");
}

export function seerrLinkedUser(
    users: SeerrUser[],
    jellyfinUserId: string,
): SeerrUser | null {
    const id = jellyfinUserId.replaceAll("-", "").toLowerCase();
    if (!id) return null;
    return (
        users.find(
            (u) =>
                u.jellyfinUserId?.replaceAll("-", "").toLowerCase() === id,
        ) ?? null
    );
}

export function seerrSessionCookie(setCookie: string[]): string | null {
    for (const raw of setCookie) {
        const part = raw.split(";", 1)[0].trim();
        if (part.startsWith("connect.sid=") && part.length > "connect.sid=".length) {
            return part;
        }
    }
    return null;
}
