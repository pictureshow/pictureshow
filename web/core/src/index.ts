/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
import type { WhoAnswers } from "./who-answers";
import { decodeCatalog } from "./server-text";
import { subtitlePolicy, type SubtitleBurnIn } from "./playback-tuning";
import { audioTrackIndex } from "./audio-track-selection";
import { conversionRules, type ConversionChoices } from "./viewer-settings";
import type { PlaybackHttpOutcome } from "./rc26";
import {
    lyricsPath,
    parseLyrics,
    type Lyrics,
    type LyricsResponse,
} from "./music-lyrics";
import { Words, tr } from "./words";
export * from "./picture-band";
export * from "./music-lyrics";
export * from "./words";
export type Server = { id: string; name: string; url: string; version: string };
export type Account = {
    server: Server;
    user: { Id: string; Name: string };
    accessToken: string;
    deviceId: string;
};
export type Stream = {
    Type: string;
    Index: number;
    Codec?: string;
    DisplayTitle?: string;
    Title?: string;
    IsDefault?: boolean;
    IsForced?: boolean;
    IsHearingImpaired?: boolean;
    IsExternalUrl?: boolean;
    ChannelLayout?: string;
    Language?: string;
    IsExternal?: boolean;
    IsTextSubtitleStream?: boolean;
    Profile?: string;
    Level?: number;
    BitDepth?: number;
    Width?: number;
    Height?: number;
    /** Degrees the picture is turned for display (a phone video's tag); Width and Height are the stored frame's. */
    Rotation?: number | null;
    BitRate?: number;
    RealFrameRate?: number;
    DeliveryUrl?: string;
    DeliveryMethod?: string;
    Channels?: number;
};
export type Source = {
    /** This file's own length; the title's is not always the same. */
    RunTimeTicks?: number | null;
    Id: string;
    Container?: string;
    Size?: number;
    Bitrate?: number;
    TranscodingContainer?: string;
    MediaStreams?: Stream[];
    SupportsDirectPlay?: boolean;
    SupportsDirectStream?: boolean;
    TranscodingUrl?: string;
    RequiredHttpHeaders?: Record<string, string>;
    DefaultAudioStreamIndex?: number;
    DefaultSubtitleStreamIndex?: number;
    LiveStreamId?: string;
};
export type Item = {
    Id: string;
    Name: string;
    Type: string;
    Overview?: string;
    ProductionYear?: number;
    RunTimeTicks?: number;
    SeriesId?: string;
    SeriesName?: string;
    IndexNumber?: number;
    ParentIndexNumber?: number;
    CollectionType?: string;
    ImageTags?: Record<string, string>;
    UserData?: {
        PlaybackPositionTicks?: number;
        PlayedPercentage?: number;
        LastPlayedDate?: string;
        PlayCount?: number;
        Played?: boolean;
        IsFavorite?: boolean;
        UnplayedItemCount?: number;
    };
    ChildCount?: number;
    RecursiveItemCount?: number;
    MediaSourceCount?: number;
    LockData?: boolean;
    HasLyrics?: boolean | null;
    MediaSources?: Source[];
};
export type Page = { Items: Item[] };
export type Row = { key: string; title: string; items: Item[] };
export class ClientError extends Error {
    /** `detail` holds the technical causes, shown under "More details". */
    constructor(
        public kind: string,
        message: string,
        public detail?: readonly string[],
        public status?: number,
    ) {
        super(message);
    }
}
/** Not the server this sign-in belongs to has answered at its address. */
export class AnotherServer extends ClientError {
    constructor(
        public at: Server,
        kind = "NETWORK",
    ) {
        super(
            kind,
            tr(
                "Another server is using your server's address on this network.",
            ),
        );
    }
}
let guard: WhoAnswers | undefined;
/** Set once by the app: it knows when the network changes. */
export function guardSignIns(by: WhoAnswers) {
    guard = by;
}
/** Runs before every way a sign-in leaves the app; undefined when it may go at once. */
export function mayGo(
    { server }: { server: Server },
    /** Asked for by a film or song that plays already. */
    playing = false,
): Promise<void> | undefined {
    const said = guard?.check(server.url, server.id, playing) ?? "go";
    if (said === "go") return;
    return Promise.resolve(said).then((verdict) => {
        if (verdict === "another") throw new AnotherServer(server);
        if (verdict === "unreachable")
            throw new ClientError(
                "NETWORK",
                errorCopy.network,
                errorCopy.networkDetail,
            );
    });
}
let networkDetailCache:
    { language: string; first: string; lines: readonly string[] } | undefined;
function networkDetail(): readonly string[] {
    const first = tr("The server is off, or on a different network.");
    if (
        networkDetailCache &&
        networkDetailCache.language === Words.language &&
        networkDetailCache.first === first
    ) {
        return networkDetailCache.lines;
    }
    const lines = [
        first,
        tr(
            "The address uses https, but this browser doesn't trust the server's certificate.",
        ),
        tr(
            "This page is on https and the server address is http, which browsers block.",
        ),
        tr(
            "The server doesn't allow this website in its network settings (CORS).",
        ),
        tr("The browser asked for local network access and it was refused."),
    ];
    networkDetailCache = { language: Words.language, first, lines };
    return lines;
}
/** Plain copy for errors people read; the technical causes go in `detail`. */
export const errorCopy = {
    get network() {
        return tr(
            "Couldn't reach your server. Check your connection and try again.",
        );
    },
    get unreachableAddress() {
        return tr(
            "Pictureshow couldn't reach a server at that address. Check the spelling, and include the port if your server uses one (Jellyfin's usual port is 8096), for example http://myserver:8096.",
        );
    },
    get networkDetail() {
        return networkDetail();
    },
    get wrongPassword() {
        return tr(
            "That username and password didn't work. Check them and try again.",
        );
    },
    get expired() {
        return tr("Your sign-in has ended. Sign in again.");
    },
};
export const encode = (s: string) =>
    encodeURIComponent(s).replace(
        /[!\x27()*]/g,
        (c) => "%" + c.charCodeAt(0).toString(16).toUpperCase(),
    );
/**
 * Whether an address can only lead to this device or a machine at home: a private number, a bare name, or a name that
 * no public directory hands out. 100.64/10 isn't one of them, because mobile networks use it as well.
 */
function leadsHome(url: string) {
    // The browser has already written every way of spelling a number as the plain one.
    const host = new URL(url).hostname.toLowerCase().replace(/\.$/, "");
    if (host.startsWith("["))
        return host === "[::1]" || /^\[(f[cd]|fe[89ab])/.test(host);
    if (/^\d+(\.\d+){3}$/.test(host))
        return /^(127\.|10\.|169\.254\.|192\.168\.|172\.(1[6-9]|2\d|3[01])\.)/.test(
            host,
        );
    return (
        !host.includes(".") ||
        /\.(localhost|local|lan|home|home\.arpa|internal)$/.test(host)
    );
}
/**
 * AUTH-29: whether the viewer is asked before `url`, which answered for what they typed. Without encryption anybody on
 * the way can answer, so away from home it is never a quiet second choice. Who types http:// has said it.
 */
export const asksFirst = (input: string, url: string) =>
    !input.includes("://") && url.startsWith("http://") && !leadsHome(url);
/**
 * An address some machine named. Its http:// isn't the viewer's word, so away from home it is looked up like one typed
 * without it: https first, then the question.
 */
export function suggestedAddress(address: string) {
    const text = address.trim();
    return /^http:\/\//i.test(text) && !leadsHome(text)
        ? text.slice("http://".length)
        : text;
}
/** Only an address without encryption answered; `url` is what the viewer is asked about. */
export class Unencrypted extends ClientError {
    constructor(public url: string) {
        super(
            "UNENCRYPTED",
            // For translators: under the title "Connect without encryption?". {address} is the server's address as typed.
            tr(
                "{address} doesn't offer a secure connection. Others on this network could get into your account.",
                { address: new URL(url).hostname },
            ),
        );
    }
}
export function addressCandidates(input: string): string[] {
    const text = input.trim().replace(/\/+$/, "");
    if (!text || /[\s\\]/.test(text))
        throw new ClientError(
            "INVALID_ADDRESS",
            tr("Enter a valid HTTP or HTTPS server address."),
        );
    const explicit = text.includes("://");
    let u: URL;
    try {
        u = new URL(explicit ? text : "https://" + text);
    } catch {
        throw new ClientError(
            "INVALID_ADDRESS",
            tr("Enter a valid server address."),
        );
    }
    if (
        !["http:", "https:"].includes(u.protocol) ||
        u.username ||
        u.password ||
        u.search ||
        u.hash ||
        u.port === "0"
    )
        throw new ClientError(
            "INVALID_ADDRESS",
            tr("Use HTTP or HTTPS without credentials, a query or a fragment."),
        );
    const authority = text.split("://").pop()!.split("/")[0];
    const port = authority.startsWith("[")
        ? authority.split("]")[1]?.startsWith(":")
        : authority.includes(":");
    const explicitPort = port
        ? authority.slice(authority.lastIndexOf(":") + 1)
        : "";
    if (
        port &&
        (!/^\d+$/.test(explicitPort) ||
            +explicitPort < 1 ||
            +explicitPort > 65535)
    )
        throw new ClientError("INVALID_ADDRESS", tr("Use a valid port."));
    return (explicit ? [u.protocol.slice(0, -1)] : ["https", "http"]).flatMap(
        (s) =>
            (port
                ? [+explicitPort]
                : s === "https"
                  ? [443, 8920]
                  : [80, 8096]
            ).map(
                (p) =>
                    `${s}://${u.hostname}${(s === "https" && p === 443) || (s === "http" && p === 80) ? "" : ":" + p}${u.pathname.replace(/\/+$/, "")}`,
            ),
    );
}
export function supportedVersion(v: string) {
    const n = v.split(/[-+]/)[0].split(".").map(Number);
    if (n.length < 3 || n.some((x) => !Number.isInteger(x))) return false;
    for (let i = 0; i < 3; i++) {
        if (n[i] !== [10, 10, 0][i]) return n[i] > [10, 10, 0][i];
    }
    return !v.includes("-");
}
// Not shown: default device name sent to the server and compared on save.
export const WEB_DEVICE_NAME = "Web browser";
const deviceNameKey = "pictureshow.device-name";
/** SET-32: this browser as the server lists it; asked for with each request, so a new name needs no reload. */
export function deviceName() {
    try {
        return localStorage.getItem(deviceNameKey) ?? WEB_DEVICE_NAME;
    } catch {
        return WEB_DEVICE_NAME;
    }
}
export function renameDevice(typed: string) {
    const name = typed
        .replace(/[\x22\\\p{Cc}]/gu, "")
        .trim()
        .slice(0, 40)
        .trim();
    try {
        if (name && name !== WEB_DEVICE_NAME)
            localStorage.setItem(deviceNameKey, name);
        else localStorage.removeItem(deviceNameKey);
    } catch {}
}
export function authorization(
    deviceId: string,
    token?: string,
    device = deviceName(),
    version = "0.1.0",
) {
    return (
        "MediaBrowser " +
        Object.entries({
            Client: "Pictureshow",
            Device: device,
            DeviceId: deviceId,
            Version: version,
            ...(token ? { Token: token } : {}),
        })
            .map(([k, v]) => `${k}="${encode(v)}"`)
            .join(", ")
    );
}
const tokenNames = [
    "apikey",
    "api_key",
    "x-emby-token",
    "x-mediabrowser-token",
    "token",
    "access_token",
    "secret",
];
export function stripTokens(u: URL) {
    for (const k of [...u.searchParams.keys()])
        if (tokenNames.includes(k.toLowerCase())) u.searchParams.delete(k);
    return u;
}
export function redactUrl(value: string) {
    try {
        const u = new URL(value);
        for (const k of [...u.searchParams.keys()])
            if (tokenNames.includes(k.toLowerCase()))
                u.searchParams.set(k, "REDACTED");
        return u.href;
    } catch {
        // Not shown: redacted diagnostic placeholder.
        return "[invalid URL]";
    }
}
export function resolve(server: string, path: string) {
    return /^([a-z][a-z\d+.-]*:|\/\/)/i.test(path)
        ? new URL(path, server).href
        : server.replace(/\/$/, "") + "/" + path.replace(/^\//, "");
}
export function sameOrigin(server: string, target: string) {
    try {
        if (/[\s\\\x00-\x1f\x7f]/.test(target) || !/^https?:\/\//i.test(target))
            return false;
        const authority = target.split("://")[1].split(/[/?#]/)[0];
        if (authority.includes("%") || authority.endsWith(":")) return false;
        const u = new URL(target),
            s = new URL(server);
        return (
            !u.username &&
            !u.password &&
            u.port !== "0" &&
            u.origin === s.origin
        );
    } catch {
        return false;
    }
}
export function mediaUrl(account: Account, path: string) {
    if (/[\s\\\x00-\x1f\x7f]/.test(path))
        throw new ClientError("UNSAFE_STREAM_URL", tr("Invalid media URL."));
    const target = resolve(account.server.url, path);
    if (!sameOrigin(account.server.url, target))
        throw new ClientError(
            "UNSAFE_STREAM_URL",
            tr(
                "Your server sent the address of another server for this video, so Pictureshow didn't open it.",
            ),
        );
    const u = stripTokens(new URL(target));
    u.searchParams.set("ApiKey", account.accessToken);
    return u.href;
}
/** Chromium's local HTTP mixed-content exemption requires an explicit fetch address space. Other engines ignore the extension. */
export function localAddressSpace(
    value: string,
): "local" | "loopback" | undefined {
    const u = new URL(value);
    if (u.protocol !== "http:") return;
    const h = u.hostname.toLowerCase();
    if (
        h === "localhost" ||
        h.endsWith(".localhost") ||
        h === "[::1]" ||
        /^127\./.test(h)
    )
        return "loopback";
    if (
        h.endsWith(".local") ||
        /^(10\.|192\.168\.|169\.254\.|172\.(1[6-9]|2\d|3[01])\.)/.test(h) ||
        /^\[(fc|fd|fe80)/.test(h)
    )
        return "local";
}
export function networkOptions(url: string): RequestInit {
    const targetAddressSpace = localAddressSpace(url);
    return {
        credentials: "omit",
        referrerPolicy: "no-referrer",
        redirect: "error",
        ...(targetAddressSpace ? { targetAddressSpace } : {}),
    } as RequestInit;
}
export async function fetchMedia(
    account: Account,
    path: string,
    /** `patient`: whoever asks watches for a silent server; otherwise all of it has to be there in 30 seconds. */
    { patient, ...init }: RequestInit & { patient?: boolean } = {},
) {
    const wait = mayGo(account, patient);
    if (wait) await wait;
    let r: Response;
    try {
        const timeout = patient ? undefined : AbortSignal.timeout(30000);
        r = await fetch(
            authenticatedMediaRequest(account, path, {
                ...init,
                signal:
                    init.signal && timeout
                        ? AbortSignal.any([init.signal, timeout])
                        : (init.signal ?? timeout),
            }),
        );
    } catch {
        throw new ClientError(
            "NETWORK",
            tr(
                "Media could not be loaded. Check HTTPS, CORS and local network permission.",
            ),
        );
    }
    if (!r.ok)
        throw new ClientError(
            r.status === 401 ? "EXPIRED" : "SERVER",
            tr("Media could not be loaded ({code}).", { code: r.status }),
            undefined,
            r.status,
        );
    return r;
}
/** More zeros than this at the end of a file are room the server hasn't written to yet. */
const ZEROS_AT_END = 16;
/** APP-11: whether a picture's file is all there: each kind says at its end, or in its head, where it stops. */
export function wholePicture(bytes: Uint8Array): boolean {
    const n = bytes.length,
        says = (at: number, text: string) =>
            at >= 0 &&
            String.fromCharCode(...bytes.subarray(at, at + text.length)) ===
                text;
    if (
        !n ||
        (n >= ZEROS_AT_END && bytes.subarray(-ZEROS_AT_END).every((b) => !b))
    )
        return false;
    if (bytes[0] === 0xff && bytes[1] === 0xd8)
        return n >= 4 && bytes[n - 2] === 0xff && bytes[n - 1] === 0xd9;
    if (says(1, "PNG")) return says(n - 8, "IEND");
    if (says(0, "RIFF"))
        return (
            says(8, "WEBP") &&
            new DataView(bytes.buffer, bytes.byteOffset).getUint32(4, true) +
                8 ===
                n
        );
    return true;
}
/**
 * A picture's file. Jellyfin makes a size the first time it is asked for, and whoever asks in that moment gets the file
 * half written; the browser may keep that. So one that isn't whole is asked for once more a moment later, past the
 * cache (`again`); what comes then is shown if it can be drawn.
 */
export async function askForPicture(
    ask: (again: boolean) => Promise<Response>,
    signal?: AbortSignal | null,
): Promise<Blob> {
    const first = await ask(false);
    if (!first.ok) return first.blob();
    const blob = await first.blob().catch(() => undefined);
    signal?.throwIfAborted();
    if (blob && wholePicture(new Uint8Array(await blob.arrayBuffer())))
        return blob;
    await new Promise((done) => setTimeout(done, 700));
    signal?.throwIfAborted();
    return (await ask(true)).blob();
}
/** The pictures being asked for now: the same one on several cards is one request, let go when nobody waits any more. */
const asked = new Map<
    string,
    { picture: Promise<Blob>; waiting: number; stop: AbortController }
>();
export function fetchPicture(
    account: Account,
    path: string,
    { signal }: { signal?: AbortSignal } = {},
): Promise<Blob> {
    if (signal?.aborted) return Promise.reject(signal.reason);
    const key = [account.server.url, account.accessToken, path].join("\n");
    let one = asked.get(key);
    if (!one) {
        const stop = new AbortController(),
            made = {
                stop,
                waiting: 0,
                picture: askForPicture(
                    (again) =>
                        fetchMedia(account, path, {
                            signal: stop.signal,
                            ...(again && { cache: "reload" }),
                        }),
                    stop.signal,
                ).finally(() => {
                    if (asked.get(key) === made) asked.delete(key);
                }),
            };
        asked.set(key, (one = made));
    }
    const { picture, stop } = one,
        mine = one;
    mine.waiting++;
    return new Promise<Blob>((resolve, reject) => {
        const leave = () => {
            reject(signal!.reason);
            if (--mine.waiting) return;
            if (asked.get(key) === mine) asked.delete(key);
            stop.abort();
        };
        signal?.addEventListener("abort", leave, { once: true });
        picture
            .then(resolve, reject)
            .finally(() => signal?.removeEventListener("abort", leave));
    });
}
// Normalize the browser clock to integral nanoseconds before protocol truncation.
export const ticks = (seconds: number) =>
    Math.trunc(Math.round(seconds * 1_000_000_000) / 100);
/** A place in a title, or its length on the clock: "0:00", "2:58", "2:08:52". */
export function clockLabel(seconds: number): string {
    const s = Math.floor(Math.max(0, seconds)),
        two = (n: number) => String(n).padStart(2, "0");
    return s >= 3600
        ? `${Math.floor(s / 3600)}:${two(Math.floor(s / 60) % 60)}:${two(s % 60)}`
        : `${Math.floor(s / 60)}:${two(s % 60)}`;
}
export function resumeLabel(t: number) {
    return tr("Resume from {time}", { time: clockLabel(t / 1e7) });
}
export function episodeCode(item: Item) {
    const s = item.ParentIndexNumber,
        e = item.IndexNumber;
    if ((s ?? 0) >= 1900 || (e ?? 0) >= 10000) return null;
    if (s === 0 && e != null)
        // For translators: an episode that belongs to no season, such as a Christmas special; E is for episode.
        return tr("Special E{episode}", { episode: e });
    if (s === 0)
        // For translators: an episode that belongs to no season, such as a Christmas special.
        return tr("Special");
    if (s != null && e != null)
        // For translators: season and episode on a card, as short as it can be.
        return tr("S{season} E{episode}", { season: s, episode: e });
    if (s != null)
        // For translators: a season on a card, as short as it can be.
        return tr("S{season}", { season: s });
    if (e != null)
        // For translators: an episode on a card, as short as it can be.
        return tr("E{episode}", { episode: e });
    return null;
}
export function episodeLabel(item: Item) {
    // For translators: stands for an episode with no number.
    return episodeCode(item) ?? tr("Episode");
}
export function progress(i: Item) {
    const p = i.UserData?.PlayedPercentage;
    return Math.min(
        1,
        Math.max(
            0,
            p != null && Number.isFinite(p)
                ? p / 100
                : i.RunTimeTicks
                  ? (i.UserData?.PlaybackPositionTicks ?? 0) / i.RunTimeTicks
                  : 0,
        ),
    );
}
export function assembleHome(
    views: Item[],
    resume: Item[],
    next: Item[],
    latest: Record<string, Item[]>,
): Row[] {
    return [
        ...(resume.length
            ? [{ key: "resume", title: tr("Continue watching"), items: resume }]
            : []),
        ...(next.length
            ? [{ key: "nextup", title: tr("Next up"), items: next }]
            : []),
        ...views
            .filter(
                (v) =>
                    ["movies", "tvshows"].includes(v.CollectionType ?? "") &&
                    latest[v.Id]?.length,
            )
            .map((v) => ({
                key: "latest:" + v.Id,
                title: tr("Latest in {library}", { library: v.Name }),
                items: latest[v.Id],
            })),
        // HOME-27: Latest rows come before Libraries.
        ...(views.length
            ? [
                  {
                      key: "libraries",
                      // For translators: a tab at the foot of the phone's screen: the film, show and music libraries. As short as you can.
                      title: tr("Libraries"),
                      items: views,
                  },
              ]
            : []),
    ];
}
export type Decision = {
    itemId: string;
    source: Source;
    method: "DirectPlay" | "DirectStream" | "Transcode";
    url: string;
    playSessionId?: string;
    /** This browser plays the file as it is; a choice in Settings had the server convert it (SET-34). */
    chosen?: true;
};
export type Probe = (mime: string) => boolean;
/**
 * The one capability probe: the player negotiates with it and Troubleshooting lists
 * what it accepts, so both screens state the same truth. "maybe" is not a yes.
 */
export const elementProbe =
    (el: Pick<HTMLMediaElement, "canPlayType">): Probe =>
    (mime) =>
        el.canPlayType(mime) === "probably";
const videoCodecs: Record<string, string> = {
    h264: "avc1.640028",
    hevc: "hvc1.1.6.L120.B0",
    av1: "av01.0.08M.08",
    vp9: "vp09.00.40.08",
    vp8: "vp8",
    mpeg4: "mp4v.20.9",
};
const audioCodecs: Record<string, string> = {
    aac: "mp4a.40.2",
    mp3: "mp3",
    opus: "opus",
    vorbis: "vorbis",
    flac: "flac",
    ac3: "ac-3",
    eac3: "ec-3",
};
export function canDirect(source: Source, probe: Probe, audioIndex?: number) {
    const container = source.Container?.toLowerCase();
    const mime =
        container === "mp4" || container === "m4v"
            ? "video/mp4"
            : container === "webm"
              ? "video/webm"
              : undefined;
    if (!mime) return false;
    const streams = source.MediaStreams ?? [],
        v = streams.find((s) => s.Type === "Video"),
        a =
            audioIndex != null
                ? streams.find(
                      (s) => s.Type === "Audio" && s.Index === audioIndex,
                  )
                : (streams.find(
                      (s) =>
                          s.Type === "Audio" &&
                          s.Index === source.DefaultAudioStreamIndex,
                  ) ?? streams.find((s) => s.Type === "Audio"));
    if (
        (v?.BitDepth ?? 8) > 8 ||
        (v?.Width ?? 0) > 3840 ||
        (v?.Height ?? 0) > 2160 ||
        (v?.RealFrameRate ?? 0) > 60 ||
        !v?.Codec ||
        !videoCodecs[v.Codec] ||
        (a && (!a.Codec || !audioCodecs[a.Codec]))
    )
        return false;
    // A plain video URL cannot choose another embedded audio track portably.
    if (
        audioIndex != null &&
        audioIndex !==
            audioTrackIndex(streams, undefined, source.DefaultAudioStreamIndex)
    )
        return false;
    return probe(
        `${mime}; codecs="${[videoCodecs[v.Codec], a?.Codec ? audioCodecs[a.Codec] : undefined].filter(Boolean).join(",")}"`,
    );
}
/**
 * PLAY-27 per-file gate: whether this browser's own probes say it can decode the
 * source's picture. A notice must never blame the browser for video it could play.
 */
export function canDecodeVideo(source: Source | undefined, probe: Probe) {
    const v = source?.MediaStreams?.find((s) => s.Type === "Video");
    if (
        !v?.Codec ||
        !videoCodecs[v.Codec] ||
        (v.BitDepth ?? 8) > 8 ||
        (v.Width ?? 0) > 3840 ||
        (v.Height ?? 0) > 2160 ||
        (v.RealFrameRate ?? 0) > 60
    )
        return false;
    return probe(`video/mp4; codecs="${videoCodecs[v.Codec]}"`);
}
/**
 * The most audio channels the web app accepts in a stream. Chrome, Edge, Firefox and Safari
 * decode 5.1 AAC and mix it down to the speakers they have; a lower cap made the server
 * re-encode every 5.1 track to stereo (SET-19: no downmix by default).
 */
export const BROWSER_AUDIO_CHANNELS = 6;
/**
 * Video formats the server may copy, unconverted, into fragmented-MP4 HLS for this
 * browser: the ones this browser's own probe plays. MPEG-TS can carry only H.264 to
 * hls.js, so without this an AV1, HEVC or VP9 file the browser decodes was re-encoded
 * and Playback info blamed the browser for a format Troubleshooting said it plays.
 * With a `source`, its own video format is offered only when this browser decodes that
 * file (bit depth, size, frame rate: `canDecodeVideo`), because Jellyfin 12 reports a
 * copy for codec conditions it later fails at stream time.
 */
export function hlsCopyVideoCodecs(probe: Probe, source?: Source) {
    const own = source?.MediaStreams?.find((s) => s.Type === "Video")?.Codec;
    return (["hevc", "av1", "vp9"] as const).filter(
        (codec) =>
            probe(`video/mp4; codecs="${videoCodecs[codec]}"`) &&
            (own !== codec || canDecodeVideo(source, probe)),
    );
}
/** The audio formats a converted stream carries; a track in another format is converted. */
export function hlsAudioCodec(probe: Probe) {
    return probe(`audio/mp4; codecs="${audioCodecs.aac}"`) ? "aac" : "mp3";
}
/** SET-34: whether a choice in Settings sends this file to the server for converting. */
function convertedByChoice(
    source: Source | undefined,
    choices?: ConversionChoices,
) {
    if (!choices) return false;
    const rules = conversionRules(choices),
        v = source?.MediaStreams?.find((s) => s.Type === "Video");
    return (
        !choices.playOriginals ||
        rules.everything ||
        (rules.av1 && v?.Codec === "av1") ||
        // Wide films keep their full 1920 across.
        (rules.fourK && ((v?.Width ?? 0) > 1920 || (v?.Height ?? 0) > 1080))
    );
}
export function browserProfile(
    probe: Probe,
    bitrate = 200_000_000,
    source?: Source,
    burnIn: SubtitleBurnIn = "Automatic",
    choices?: ConversionChoices,
) {
    const rules = choices && conversionRules(choices);
    const video = Object.entries(videoCodecs)
        .filter(([, v]) => probe(`video/mp4; codecs="${v}"`))
        .map(([k]) => k);
    const target = video.includes("h264")
        ? "h264"
        : video.includes("vp9")
          ? "vp9"
          : "h264";
    const copy = hlsCopyVideoCodecs(probe, source).filter(
        (c) => c !== target && !(c === "av1" && rules?.av1),
    );
    const size = rules?.fourK
        ? [
              ["Width", "1920"],
              ["Height", "1080"],
          ].map(([Property, Value]) => ({
              Condition: "LessThanEqual",
              Property,
              Value,
              IsRequired: false,
          }))
        : [];
    // HEVC goes only into fMP4, and the server passes over it when it may not make it.
    const hevcFirst =
        choices?.convertedFormat === "Hevc" && copy.includes("hevc");
    const ts = {
        Container: "ts",
        Type: "Video",
        VideoCodec: target,
        AudioCodec: hlsAudioCodec(probe),
        Protocol: "hls",
        Context: "Streaming",
        // Browsers decode 5.1 and mix it down themselves, so a 5.1 AAC
        // track is copied, not converted to stereo by the server.
        MaxAudioChannels: String(BROWSER_AUDIO_CHANNELS),
        MinSegments: 2,
        BreakOnNonKeyFrames: true,
        ...(size.length ? { Conditions: size } : {}),
    };
    const mp4 = {
        ...ts,
        Container: "mp4",
        VideoCodec: (hevcFirst
            ? ["hevc", target, ...copy.filter((c) => c !== "hevc")]
            : [target, ...copy]
        ).join(","),
    };
    return {
        // Not shown: Jellyfin device profile name.
        Name: "Pictureshow Web",
        MaxStreamingBitrate: bitrate,
        DirectPlayProfiles: [],
        // The server ranks profiles by what each lets it copy and keeps list order
        // on a tie, so H.264 files stay on TS and only a copyable AV1, HEVC or VP9
        // video takes fMP4. The first codec is the conversion target in both.
        TranscodingProfiles: hevcFirst
            ? [mp4, ts]
            : [ts, ...(copy.length ? [mp4] : [])],
        ...(size.length
            ? { CodecProfiles: [{ Type: "Video", Conditions: size }] }
            : {}),
        // The web player loads text as WebVTT and asks the server to render image tracks.
        SubtitleProfiles: [
            ...["vtt", "srt"].map((Format) => ({
                Format,
                Method: subtitlePolicy(burnIn).textMethods.includes("External")
                    ? "External"
                    : "Encode",
            })),
            { Format: "ass", Method: "Encode" },
            { Format: "pgssub", Method: "Encode" },
        ],
    };
}
const codecNames: Record<string, string> = {
    h264: "H.264",
    // Not shown: codec name.
    hevc: "HEVC (H.265)",
    av1: "AV1",
    vp9: "VP9",
    vp8: "VP8",
    mpeg4: "MPEG-4",
    aac: "AAC",
    mp3: "MP3",
    opus: "Opus",
    vorbis: "Vorbis",
    flac: "FLAC",
    ac3: "Dolby Digital",
    eac3: "Dolby Digital Plus",
};
/**
 * INFO-01 on web: a plain verdict for Troubleshooting, ahead of the technical
 * report. `streaming` is whether the browser can play the server's converted
 * stream at all (Media Source Extensions or native HLS).
 */
export function browserPlaybackSummary(probe: Probe, streaming: boolean) {
    const video = Object.entries(videoCodecs)
        .filter(([, v]) => probe(`video/mp4; codecs="${v}"`))
        .map(([k]) => codecNames[k]);
    const audio = Object.entries(audioCodecs)
        .filter(([, v]) => probe(`audio/mp4; codecs="${v}"`))
        .map(([k]) => codecNames[k]);
    const h264 = video.includes("H.264");
    const verdict =
        h264 && streaming
            ? tr(
                  "This browser can play most videos. When a file is in a format it can't play, your server converts it, so it still plays.",
              )
            : h264
              ? tr(
                    "This browser can play common video files directly, but it can't play the server's converted streams, so some files won't play. Try a recent version of Chrome, Edge, Firefox or Safari.",
                )
              : streaming
                ? tr(
                      "This browser can't play H.264, the most common video format, so your server has to convert most videos. Try a recent version of Chrome, Edge, Firefox or Safari.",
                  )
                : tr(
                      "This browser can't play videos from your server. Try a recent version of Chrome, Edge, Firefox or Safari.",
                  );
    return { verdict, video, audio };
}
export class Jellyfin {
    constructor(
        public server: Server,
        public deviceId: string,
        public account?: Account,
        private fetcher: typeof fetch = fetch,
    ) {}
    async request<T>(
        path: string,
        body?: unknown,
        method = body === undefined ? "GET" : "POST",
        keepalive = false,
        observe?: (outcome: PlaybackHttpOutcome) => void,
        timeoutMs = 30000,
    ): Promise<T> {
        const began = performance.now();
        let status: number | null = null;
        let failure: PlaybackHttpOutcome["failure"] = null;
        try {
            const url = resolve(this.server.url, path);
            if (!sameOrigin(this.server.url, url))
                throw new ClientError(
                    "UNSAFE_STREAM_URL",
                    tr("Invalid API origin."),
                );
            // Also without a sign-in: the password and Quick Connect's secret are for this server alone.
            const wait = mayGo(this);
            if (wait) await wait;
            let r: Response;
            try {
                r = await this.fetcher.call(globalThis, url, {
                    ...networkOptions(url),
                    method,
                    headers: {
                        Authorization: authorization(
                            this.account?.deviceId ?? this.deviceId,
                            this.account?.accessToken,
                        ),
                        ...(body === undefined
                            ? {}
                            : {
                                  "Content-Type":
                                      body instanceof Blob
                                          ? body.type
                                          : "application/json",
                              }),
                    },
                    body:
                        body === undefined || body instanceof Blob
                            ? body
                            : JSON.stringify(body),
                    credentials: "omit",
                    referrerPolicy: "no-referrer",
                    redirect: "error",
                    signal: AbortSignal.timeout(timeoutMs),
                    keepalive,
                });
            } catch (e) {
                failure =
                    e instanceof DOMException && e.name === "TimeoutError"
                        ? "Timeout"
                        : e instanceof DOMException && e.name === "AbortError"
                          ? "Cancelled"
                          : "Network";
                throw new ClientError(
                    "NETWORK",
                    errorCopy.network,
                    errorCopy.networkDetail,
                );
            }
            status = r.status;
            if (!r.ok) failure = "Http";
            if (!r.ok)
                throw new ClientError(
                    r.status === 401
                        ? "EXPIRED"
                        : r.status === 403
                          ? "FORBIDDEN"
                          : r.status === 404
                            ? "NOT_FOUND"
                            : "SERVER",
                    r.status === 401
                        ? errorCopy.expired
                        : tr(
                              "The server could not complete the request ({status}).",
                              { status: r.status },
                          ),
                    undefined,
                    r.status,
                );
            if (r.status === 204) return undefined as T;
            const text = await r.text();
            try {
                return (text ? JSON.parse(text) : undefined) as T;
            } catch {
                failure = "InvalidResponse";
                throw new ClientError(
                    "INVALID_RESPONSE",
                    tr("The server returned an unreadable response."),
                );
            }
        } catch (error) {
            if (failure === null)
                failure =
                    error instanceof DOMException &&
                    error.name === "TimeoutError"
                        ? "Timeout"
                        : error instanceof DOMException &&
                            error.name === "AbortError"
                          ? "Cancelled"
                          : error instanceof ClientError &&
                              error.kind === "UNSAFE_STREAM_URL"
                            ? "InvalidResponse"
                            : "Network";
            throw error;
        } finally {
            observe?.({
                status,
                failure,
                elapsedMs: Math.max(0, Math.round(performance.now() - began)),
            });
        }
    }
    static async probe(input: string, deviceId: string) {
        let error: unknown;
        for (const url of addressCandidates(input)) {
            try {
                const network = guard?.network();
                const client = new Jellyfin(
                    { id: "", name: "", url, version: "" },
                    deviceId,
                );
                const v = await client.request<{
                    Id: string;
                    ServerName: string;
                    Version: string;
                    ProductName: string;
                }>("System/Info/Public");
                if (v.ProductName !== "Jellyfin Server")
                    throw new ClientError(
                        "NOT_JELLYFIN",
                        tr("This address is not a Jellyfin server."),
                    );
                if (!supportedVersion(v.Version))
                    throw new ClientError(
                        "UNSUPPORTED_VERSION",
                        tr("Jellyfin 10.10.0 or newer is required."),
                    );
                if (asksFirst(input, url)) throw new Unencrypted(url);
                guard?.saw(url, v.Id, network);
                return {
                    id: v.Id,
                    name: v.ServerName,
                    url,
                    version: v.Version,
                };
            } catch (e) {
                if (e instanceof Unencrypted) throw e;
                error = e;
            }
        }
        // While connecting, "no answer" almost always means a mistyped address.
        if (error instanceof ClientError && error.kind === "NETWORK")
            throw new ClientError(
                "NETWORK",
                errorCopy.unreachableAddress,
                errorCopy.networkDetail,
            );
        throw error;
    }
    async authenticate(username: string, password: string) {
        let v: { User: Account["user"]; AccessToken: string; ServerId: string };
        try {
            v = await this.request("Users/AuthenticateByName", {
                Username: username,
                Pw: password,
            });
        } catch (e) {
            // A 401 here is a wrong username or password, not an ended sign-in.
            if (e instanceof ClientError && e.kind === "EXPIRED")
                throw new ClientError(
                    "INVALID_CREDENTIALS",
                    errorCopy.wrongPassword,
                );
            throw e;
        }
        return this.accept(v);
    }
    accept(v: {
        User: Account["user"];
        AccessToken: string;
        ServerId: string;
    }) {
        // Set up anew at the same address, it is a new server.
        if (v.ServerId && v.ServerId !== this.server.id)
            throw new AnotherServer(this.server, "INVALID_RESPONSE");
        if (!v.ServerId || !v.User?.Id || !v.AccessToken)
            throw new ClientError(
                "INVALID_RESPONSE",
                tr("The server returned an incomplete sign-in."),
            );
        return (this.account = {
            server: this.server,
            user: v.User,
            accessToken: v.AccessToken,
            deviceId: this.deviceId,
        });
    }
    catalog<T>(path: string, timeoutMs?: number) {
        return this.request<T>(
            path +
                (path.includes("?") ? "&" : "?") +
                "userId=" +
                encode(this.account!.user.Id),
            undefined,
            "GET",
            false,
            undefined,
            timeoutMs,
        ).then(decodeCatalog);
    }
    async detail(id: string) {
        const d = await this.catalog<Item>("Items/" + encode(id));
        const b = await this.catalog<Page>("Items?ids=" + encode(id));
        const i = b.Items?.find((i) => i.Id === id);
        if (!i)
            throw new ClientError(
                "INVALID_RESPONSE",
                tr("The server's answer was incomplete. Try again."),
            );
        d.UserData = i.UserData;
        if (i.ChildCount !== undefined) d.ChildCount = i.ChildCount;
        if (i.RecursiveItemCount !== undefined)
            d.RecursiveItemCount = i.RecursiveItemCount;
        return d;
    }
    // Jellyfin 12 applies parent, rating and tag restrictions to ordinary browse.
    async latest<T extends Item = Item>(parent: string, fields = "Settings") {
        const page = await this.catalog<{ Items: T[] }>(
            "Items?parentId=" +
                encode(parent) +
                "&includeItemTypes=Movie,Series&recursive=true&sortBy=DateCreated&sortOrder=Descending&limit=24&fields=" +
                encode(fields),
        );
        return page.Items;
    }
    async home() {
        const [views, resume, next] = await Promise.all([
            this.catalog<Page>("UserViews"),
            this.catalog<Page>("UserItems/Resume?mediaTypes=Video&limit=24"),
            this.catalog<Page>("Shows/NextUp?limit=24"),
        ]);
        const latest = Object.fromEntries(
            await Promise.all(
                views.Items.filter((v) =>
                    ["movies", "tvshows"].includes(v.CollectionType ?? ""),
                ).map(async (v) => [v.Id, await this.latest(v.Id)]),
            ),
        );
        return assembleHome(views.Items, resume.Items, next.Items, latest);
    }
    async prepare(
        item: Item,
        probe: Probe,
        position: number,
        audio?: number,
        subtitle?: number,
        forceHls = false,
        bitrateMbps: number | null = null,
        mediaSourceId?: string,
        burnIn: SubtitleBurnIn = "Automatic",
        choices?: ConversionChoices,
    ): Promise<Decision> {
        audio = audio != null && audio >= 0 ? audio : undefined;
        const bitrate =
            bitrateMbps && bitrateMbps > 0
                ? Math.round(bitrateMbps * 1_000_000)
                : 200_000_000;
        const metadata =
            mediaSourceId != null
                ? item.MediaSources?.find((s) => s.Id === mediaSourceId)
                : item.MediaSources?.[0];
        if (mediaSourceId != null && !metadata)
            throw new ClientError(
                "NO_COMPATIBLE_SOURCE",
                tr("This media source is no longer available. Retry."),
            );
        const requiresEncodedSubtitle = (source?: Source) => {
            const chosen = subtitle ?? source?.DefaultSubtitleStreamIndex;
            const stream = source?.MediaStreams?.find(
                (candidate) =>
                    candidate.Type === "Subtitle" && candidate.Index === chosen,
            );
            return (
                !!stream &&
                (burnIn === "Always" ||
                    stream.DeliveryMethod?.toLowerCase() === "encode" ||
                    !["srt", "subrip", "vtt", "webvtt"].includes(
                        stream.Codec?.toLowerCase() ?? "",
                    ))
            );
        };
        const encodedSubtitle = requiresEncodedSubtitle(metadata);
        const plays =
                !forceHls &&
                !encodedSubtitle &&
                !!metadata &&
                canDirect(metadata, probe, audio),
            chosen = plays && convertedByChoice(metadata, choices),
            direct = plays && !chosen;
        const body = {
            UserId: this.account!.user.Id,
            MediaSourceId:
                mediaSourceId ??
                (audio != null || subtitle != null ? metadata?.Id : undefined),
            StartTimeTicks: ticks(position),
            AudioStreamIndex: audio,
            SubtitleStreamIndex: subtitle,
            MaxStreamingBitrate: bitrate,
            MaxAudioChannels: BROWSER_AUDIO_CHANNELS,
            EnableDirectPlay: direct,
            EnableDirectStream: false,
            EnableTranscoding: true,
            AllowVideoStreamCopy: choices?.convert !== "Everything",
            AllowAudioStreamCopy: true,
            DeviceProfile: {
                ...browserProfile(probe, bitrate, metadata, burnIn, choices),
                DirectPlayProfiles: direct
                    ? [
                          {
                              Container: metadata!.Container,
                              Type: "Video",
                              VideoCodec: metadata!.MediaStreams?.find(
                                  (s) => s.Type === "Video",
                              )?.Codec,
                              AudioCodec: metadata!.MediaStreams?.find(
                                  (s) => s.Type === "Audio",
                              )?.Codec,
                          },
                      ]
                    : [],
            },
        };
        let info = await this.request<{
            MediaSources: Source[];
            PlaySessionId?: string;
            ErrorCode?: string;
        }>("Items/" + encode(item.Id) + "/PlaybackInfo", body);
        if (info.ErrorCode)
            throw new ClientError(
                "SERVER_REFUSED",
                tr("The server refused playback."),
            );
        let boundSourceId = body.MediaSourceId;
        if (boundSourceId == null && (audio != null || subtitle != null)) {
            const preferred =
                info.MediaSources?.find(
                    (s) =>
                        (direct &&
                            s.SupportsDirectPlay &&
                            canDirect(s, probe, audio)) ||
                        s.TranscodingUrl,
                ) ?? info.MediaSources?.[0];
            if (preferred?.Id?.trim()) {
                boundSourceId = preferred.Id;
                info = await this.request<typeof info>(
                    "Items/" + encode(item.Id) + "/PlaybackInfo",
                    { ...body, MediaSourceId: boundSourceId },
                );
                if (info.ErrorCode)
                    throw new ClientError(
                        "SERVER_REFUSED",
                        tr("The server refused playback."),
                    );
            }
        }
        let source = info.MediaSources?.find(
            (s) =>
                (boundSourceId == null || s.Id === boundSourceId) &&
                ((direct &&
                    s.SupportsDirectPlay &&
                    canDirect(s, probe, audio)) ||
                    s.TranscodingUrl),
        );
        if (!source)
            throw new ClientError(
                "NO_COMPATIBLE_SOURCE",
                tr("This video cannot be played in this browser."),
            );
        if (audio == null && (source.DefaultAudioStreamIndex ?? 0) < 0) {
            const fallback = audioTrackIndex(
                source.MediaStreams ?? [],
                undefined,
                source.DefaultAudioStreamIndex,
            );
            if (fallback >= 0)
                return this.prepare(
                    item,
                    probe,
                    position,
                    fallback,
                    subtitle,
                    forceHls,
                    bitrateMbps,
                    source.Id,
                    burnIn,
                    choices,
                );
        }
        if (audio != null && (source.DefaultAudioStreamIndex ?? 0) < 0) {
            source = { ...source, DefaultAudioStreamIndex: audio };
        }
        // A user-scoped PlaybackInfo may return a newer remembered choice than
        // item metadata. Evaluate the negotiated subtitle before opening direct
        // media, and let the server decide its own default again if burn-in is needed.
        if (
            direct &&
            requiresEncodedSubtitle(source) &&
            !source.TranscodingUrl
        ) {
            const selectedSourceId = source.Id;
            info = await this.request<typeof info>(
                "Items/" + encode(item.Id) + "/PlaybackInfo",
                {
                    ...body,
                    MediaSourceId: selectedSourceId,
                    EnableDirectPlay: false,
                    DeviceProfile: {
                        ...body.DeviceProfile,
                        DirectPlayProfiles: [],
                    },
                },
            );
            if (info.ErrorCode)
                throw new ClientError(
                    "SERVER_REFUSED",
                    tr("The server refused playback."),
                );
            source = info.MediaSources?.find(
                (candidate) =>
                    candidate.Id === selectedSourceId &&
                    !!candidate.TranscodingUrl,
            );
            if (!source)
                throw new ClientError(
                    "NO_COMPATIBLE_SOURCE",
                    tr("This video cannot be played in this browser."),
                );
        }
        if (
            Object.keys(source.RequiredHttpHeaders ?? {}).some(
                (k) =>
                    ![
                        "authorization",
                        "x-emby-token",
                        "apikey",
                        "api_key",
                    ].includes(k.toLowerCase()),
            )
        )
            throw new ClientError(
                "NO_COMPATIBLE_SOURCE",
                tr(
                    "This media requires headers that browser video cannot send.",
                ),
            );
        const useDirect =
            direct &&
            !requiresEncodedSubtitle(source) &&
            source.SupportsDirectPlay &&
            canDirect(source, probe, audio);
        const path = useDirect
            ? `Videos/${encode(item.Id)}/stream?static=true&mediaSourceId=${encode(source.Id)}&playSessionId=${encode(info.PlaySessionId ?? "")}`
            : source.TranscodingUrl!;
        return {
            itemId: item.Id,
            source,
            method: useDirect ? "DirectPlay" : "Transcode",
            url: mediaUrl(this.account!, path),
            playSessionId: info.PlaySessionId,
            ...(chosen && !requiresEncodedSubtitle(source)
                ? { chosen: true as const }
                : {}),
        };
    }
    report(
        decision: Decision,
        event: "start" | "progress" | "stop",
        position: number,
        paused: boolean,
        audio?: number | null,
        subtitle?: number | null,
        failed = false,
        keepalive = false,
        muted = false,
        observe?: (outcome: PlaybackHttpOutcome) => void,
    ) {
        return this.request<void>(
            "Sessions/Playing" +
                (event === "start"
                    ? ""
                    : event === "stop"
                      ? "/Stopped"
                      : "/Progress"),
            event === "stop"
                ? stopReport(decision, position, failed)
                : progressReport(
                      decision,
                      position,
                      paused,
                      audio,
                      subtitle,
                      true,
                      muted,
                  ),
            "POST",
            keepalive,
            observe,
            // The next progress says it anew; one that hangs would only hold up the Stop behind it.
            event === "progress" ? 10_000 : undefined,
        );
    }
    /** Says that a conversion is still wanted, and nothing about the viewer: a viewing that hasn't played reports no progress. */
    keepEncoding(d: Decision) {
        return d.method === "Transcode" && d.playSessionId
            ? this.request<void>(
                  `Sessions/Playing/Ping?playSessionId=${encode(d.playSessionId)}`,
                  undefined,
                  "POST",
              )
            : Promise.resolve();
    }
    stopEncoding(d: Decision) {
        return d.method === "Transcode" && d.playSessionId
            ? this.request<void>(
                  `Videos/ActiveEncodings?deviceId=${encode(this.deviceId)}&playSessionId=${encode(d.playSessionId)}`,
                  undefined,
                  "DELETE",
              )
            : Promise.resolve();
    }
    /** MUS-16: fetch a song's lyrics. A 404 is a normal absence (null); every other failure throws. */
    async lyrics(song: string): Promise<Lyrics | null> {
        try {
            return parseLyrics(
                await this.request<LyricsResponse>(lyricsPath(song)),
            );
        } catch (error) {
            if (error instanceof ClientError && error.kind === "NOT_FOUND")
                return null;
            throw error;
        }
    }
}

export const resumeStartMs = (
    value: number,
    resume = true,
    explicitPositionMs?: number | null,
) =>
    Math.max(0, explicitPositionMs ?? (resume ? Math.floor(value / 10000) : 0));
export function stripApiKey(value: string) {
    const q = value.indexOf("?");
    if (q < 0) return value;
    const h = value.indexOf("#", q),
        end = h < 0 ? value.length : h;
    const pairs = value
        .slice(q + 1, end)
        .split("&")
        .filter((p) => {
            try {
                return !tokenNames.includes(
                    decodeURIComponent(p.split("=")[0]).toLowerCase(),
                );
            } catch {
                return true;
            }
        });
    return (
        value.slice(0, q) +
        (pairs.length ? "?" + pairs.join("&") : "") +
        value.slice(end)
    );
}

export const ticksFromNanoseconds = (value: number) => Math.trunc(value / 100);
function reportBase(d: Decision, seconds: number) {
    return {
        ItemId: d.itemId,
        MediaSourceId: d.source.Id,
        PlaySessionId: d.playSessionId,
        ...(d.source.LiveStreamId
            ? { LiveStreamId: d.source.LiveStreamId }
            : {}),
        PositionTicks: ticks(seconds),
    };
}
export function progressReport(
    d: Decision,
    seconds: number,
    paused: boolean,
    audio?: number | null,
    subtitle?: number | null,
    canSeek = true,
    muted = false,
) {
    return {
        ...reportBase(d, seconds),
        PlayMethod: d.method,
        IsPaused: paused,
        IsMuted: muted,
        CanSeek: canSeek,
        RepeatMode: "RepeatNone",
        PlaybackOrder: "Default",
        ...(audio != null ? { AudioStreamIndex: audio } : {}),
        ...(subtitle != null ? { SubtitleStreamIndex: subtitle } : {}),
    };
}
export function stopReport(d: Decision, seconds: number, failed = false) {
    return { ...reportBase(d, seconds), Failed: failed };
}

/** The same, once the address has said it is this sign-in's server. */
export function guardedMediaRequest(
    account: Account,
    path: string,
    init?: RequestInit,
) {
    const wait = mayGo(account, true);
    return wait
        ? wait.then(() => authenticatedMediaRequest(account, path, init))
        : authenticatedMediaRequest(account, path, init);
}
/** The hls.js fetch loader supplies Headers (including Range), not a plain record. */
export function authenticatedMediaRequest(
    account: Account,
    path: string,
    init: RequestInit = {},
) {
    const url = mediaUrl(account, path);
    const headers = new Headers(init.headers);
    headers.set(
        "Authorization",
        authorization(account.deviceId, account.accessToken),
    );
    return new Request(url, { ...init, ...networkOptions(url), headers });
}
