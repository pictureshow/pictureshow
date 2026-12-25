/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
import { resolve, stripApiKey } from "./index";
import { tr } from "./words";

export type CastCapabilityInput = {
    surface?: string;
    osSupported?: boolean;
    browserSupported?: boolean;
    services?: string;
    viewerEnabled?: boolean;
    localNetworkAllowed?: boolean;
    discovery?: string;
    targets?: number;
};

export type CastCapability = {
    state: string;
    visible: boolean;
    canDiscover: boolean;
    jellyfinRemote: boolean;
};

export function castCapability(input: CastCapabilityInput): CastCapability {
    const surface = input.surface ?? "touch";
    const osSupported = input.osSupported ?? true;
    const browserSupported = input.browserSupported ?? true;
    const services = input.services ?? "ok";
    const viewerEnabled = input.viewerEnabled ?? true;
    const localNetworkAllowed = input.localNetworkAllowed ?? true;
    const discovery = input.discovery ?? "idle";
    const targets = input.targets ?? 0;

    const blocked = (state: string, visible = true): CastCapability => ({
        state,
        visible,
        canDiscover: false,
        jellyfinRemote: true,
    });

    if (surface === "tv") return blocked("tv-interface", false);
    if (surface === "browser" && !browserSupported) return blocked("browser-unsupported");
    if (!osSupported) return blocked("os-too-old");
    if (services === "missing") return blocked("services-missing");
    if (services !== "ok") return blocked("services-update-required");
    if (!viewerEnabled) return blocked("viewer-disabled");
    if (!localNetworkAllowed) return blocked("permission-denied");
    if (targets > 0) {
        return { state: "ready", visible: true, canDiscover: true, jellyfinRemote: true };
    }
    if (discovery === "searching") {
        return { state: "searching", visible: true, canDiscover: true, jellyfinRemote: true };
    }
    if (discovery === "finished") {
        return { state: "no-targets", visible: true, canDiscover: true, jellyfinRemote: true };
    }
    return { state: "idle", visible: true, canDiscover: true, jellyfinRemote: true };
}

export type CastTrack = {
    id: number;
    type: string;
    label: string;
    available?: boolean;
};

export type CastControlsInput = {
    commands?: string[];
    durationTicks?: string | bigint | null;
    live?: boolean;
    seekableStartTicks?: string | bigint | null;
    seekableEndTicks?: string | bigint | null;
    tracks?: CastTrack[];
    activeTracks?: number[];
};

export type CastTrackControl = {
    id: number;
    type: string;
    label: string;
    selectable: boolean;
    selected: boolean;
};

export type CastControls = {
    pause: boolean;
    seek: boolean;
    stop: boolean;
    volume: boolean;
    volumeReason: string | null;
    timeline: string;
    seekStartTicks: string | null;
    seekEndTicks: string | null;
    tracks: CastTrackControl[];
};

function toBigOrNull(v: string | bigint | null | undefined): bigint | null {
    if (v === null || v === undefined) return null;
    return typeof v === "bigint" ? v : BigInt(v);
}

export function castControls(input: CastControlsInput): CastControls {
    const commands = input.commands ?? [];
    const duration = toBigOrNull(input.durationTicks);
    const known = duration !== null && duration > 0n ? duration : null;
    const live = Boolean(input.live) || known === null;
    const seekStart = toBigOrNull(input.seekableStartTicks);
    const seekEnd = toBigOrNull(input.seekableEndTicks);
    const hasWindow = seekStart !== null && seekEnd !== null && seekEnd > seekStart;
    const canSeek = commands.includes("seek") && (live ? hasWindow : true);
    const volume = commands.includes("volume");
    const activeSet = new Set(input.activeTracks ?? []);
    return {
        pause: commands.includes("pause"),
        seek: canSeek,
        stop: commands.includes("stop"),
        volume,
        volumeReason: volume ? null : "receiver-fixed-volume",
        timeline: live ? "live" : "vod",
        seekStartTicks: !canSeek ? null : live ? seekStart!.toString() : "0",
        seekEndTicks: !canSeek ? null : live ? seekEnd!.toString() : known!.toString(),
        tracks: (input.tracks ?? []).map((track) => {
            const available = track.available ?? true;
            return {
                id: track.id,
                type: track.type,
                label: track.label,
                selectable: available && (track.type === "audio" || commands.includes("tracks")),
                selected: available && activeSet.has(track.id),
            };
        }),
    };
}

export type CastSenderVpn = {
    active?: boolean;
    ranges?: string[];
};

export type CastReachInput = {
    baseUrl: string;
    vpn?: CastSenderVpn;
};

export type CastReach = {
    category: string;
    allowed: boolean;
};

function parseIpv4(host: string): bigint | null {
    const parts = host.split(".");
    if (parts.length !== 4) return null;
    let value = 0n;
    for (const part of parts) {
        if (!/^\d+$/.test(part)) return null;
        const octet = Number(part);
        if (octet < 0 || octet > 255 || String(octet) !== part) return null;
        value = (value << 8n) | BigInt(octet);
    }
    return value;
}

function isPrivateV4(v: bigint): boolean {
    return (v >> 24n) === 10n || (v >> 20n) === 0xac1n || (v >> 16n) === 0xc0a8n;
}

function inRange(v: bigint, cidr: string): boolean {
    const slash = cidr.indexOf("/");
    const ipPart = slash < 0 ? cidr : cidr.slice(0, slash);
    const prefixPart = slash < 0 ? "32" : cidr.slice(slash + 1);
    const network = parseIpv4(ipPart);
    if (network === null) return false;
    if (!/^\d+$/.test(prefixPart)) return false;
    const prefix = Number(prefixPart);
    if (prefix < 0 || prefix > 32) return false;
    if (prefix === 0) return true;
    const shift = BigInt(32 - prefix);
    return (v >> shift) === (network >> shift);
}

export function castReach(input: CastReachInput): CastReach {
    const sep = input.baseUrl.indexOf("://");
    const scheme = sep < 0 ? "" : input.baseUrl.slice(0, sep).toLowerCase();
    const afterScheme = sep < 0 ? "" : input.baseUrl.slice(sep + 3);
    const authority = afterScheme.split(/[/?#]/)[0].split("@").pop() ?? "";
    const host = (
        authority.startsWith("[")
            ? authority.slice(1).split("]")[0]
            : authority.split(":")[0]
    ).toLowerCase();
    if ((scheme !== "http" && scheme !== "https") || !host) {
        return { category: "invalid", allowed: false };
    }
    const v4 = parseIpv4(host);
    const isLoopback = v4 !== null && (v4 >> 24n) === 127n;
    if (host === "localhost" || host.endsWith(".localhost") || host === "::1" || isLoopback) {
        return { category: "loopback", allowed: false };
    }
    const isLinkLocal = v4 !== null && (v4 >> 16n) === 0xa9fen;
    const isV6 = host.includes(":");
    if (
        isLinkLocal ||
        (isV6 && ["fe8", "fe9", "fea", "feb"].some((p) => host.startsWith(p)))
    ) {
        return { category: "link-local", allowed: false };
    }
    const vpn = input.vpn ?? {};
    if (vpn.active) {
        if (v4 !== null && (vpn.ranges ?? []).some((r) => inRange(v4, r))) {
            return { category: "sender-vpn", allowed: false };
        }
        if (v4 !== null && (v4 >> 22n) === ((100n << 2n) | 1n)) {
            return { category: "sender-vpn", allowed: false };
        }
        if (v4 === null) return { category: "vpn-possible", allowed: true };
    }
    const isPrivate =
        host.endsWith(".local") ||
        host.endsWith(".lan") ||
        host.endsWith(".home.arpa") ||
        (!host.includes(".") && !isV6) ||
        (isV6 && (host.startsWith("fc") || host.startsWith("fd"))) ||
        (v4 !== null && isPrivateV4(v4));
    return { category: `${isPrivate ? "private-" : "public-"}${scheme}`, allowed: true };
}

export const CAST_RECEIVER_FORMATS = {
    directVideoContainers: ["mp4", "m4v"],
    directVideoCodecs: ["h264"],
    directAudioCodecs: ["aac", "mp3"],
    transcodeContainer: "ts",
    transcodeVideoCodec: "h264",
    transcodeAudioCodec: "aac",
    MAX_AUDIO_CHANNELS: "2",
    MAX_WIDTH: "1920",
    MAX_HEIGHT: "1080",
    MAX_H264_LEVEL: "41",
    MAX_BITRATE: 20_000_000,
    SUBTITLE_FORMAT: "vtt",
} as const;

export function castDeviceProfile(music = false) {
    const f = CAST_RECEIVER_FORMATS;
    return {
        // Not shown: the server's name for what the receiver plays.
        Name: "Pictureshow Cast receiver",
        MaxStreamingBitrate: f.MAX_BITRATE,
        MaxStaticBitrate: f.MAX_BITRATE,
        DirectPlayProfiles: [
            {
                Container: f.directVideoContainers.join(","),
                AudioCodec: f.directAudioCodecs.join(","),
                VideoCodec: f.directVideoCodecs.join(","),
                Type: "Video",
            },
            ...(music
                ? [
                      {
                          Container: "mp3,m4a,aac,mp4",
                          AudioCodec: "aac,mp3",
                          Type: "Audio",
                      },
                  ]
                : []),
        ],
        TranscodingProfiles: [
            {
                Container: f.transcodeContainer,
                Type: "Video",
                VideoCodec: f.transcodeVideoCodec,
                AudioCodec: f.transcodeAudioCodec,
                Protocol: "Hls",
                Context: "Streaming",
                MaxAudioChannels: f.MAX_AUDIO_CHANNELS,
                MinSegments: 1,
                BreakOnNonKeyFrames: true,
            },
            ...(music
                ? [
                      {
                          Container: "ts",
                          Type: "Audio",
                          VideoCodec: "",
                          AudioCodec: "aac",
                          Protocol: "Hls",
                          Context: "Streaming",
                          MaxAudioChannels: f.MAX_AUDIO_CHANNELS,
                          MinSegments: 1,
                          BreakOnNonKeyFrames: true,
                      },
                  ]
                : []),
        ],
        CodecProfiles: [
            {
                Type: "Video",
                Codec: "h264",
                Conditions: [
                    { Condition: "LessThanEqual", Property: "Width", Value: f.MAX_WIDTH, IsRequired: true },
                    { Condition: "LessThanEqual", Property: "Height", Value: f.MAX_HEIGHT, IsRequired: true },
                    { Condition: "LessThanEqual", Property: "VideoLevel", Value: f.MAX_H264_LEVEL, IsRequired: true },
                    { Condition: "LessThanEqual", Property: "VideoBitDepth", Value: "8", IsRequired: true },
                    { Condition: "Equals", Property: "VideoRangeType", Value: "SDR", IsRequired: true },
                ],
            },
            {
                Type: "VideoAudio",
                Conditions: [
                    { Condition: "LessThanEqual", Property: "AudioChannels", Value: f.MAX_AUDIO_CHANNELS, IsRequired: true },
                ],
            },
        ],
        SubtitleProfiles: [{ Format: f.SUBTITLE_FORMAT, Method: "External" }],
    };
}

function rfc3986Encode(value: string): string {
    const bytes = new TextEncoder().encode(value);
    let out = "";
    for (const b of bytes) {
        if (
            (b >= 65 && b <= 90) ||
            (b >= 97 && b <= 122) ||
            (b >= 48 && b <= 57) ||
            b === 45 ||
            b === 46 ||
            b === 95 ||
            b === 126
        ) {
            out += String.fromCharCode(b);
        } else {
            out += "%" + b.toString(16).toUpperCase().padStart(2, "0");
        }
    }
    return out;
}

function withToken(url: string, token: string): string {
    const hashIdx = url.indexOf("#");
    const fragment = hashIdx < 0 ? url.length : hashIdx;
    const sep = url.slice(0, fragment).includes("?") ? "&" : "?";
    return (
        url.slice(0, fragment) +
        sep +
        "ApiKey=" +
        rfc3986Encode(token) +
        url.slice(fragment)
    );
}

export type CastMediaStream = {
    Type?: string;
    Index: number;
    IsTextSubtitleStream?: boolean;
    IsExternalUrl?: boolean;
    DisplayTitle?: string | null;
    Title?: string | null;
    Language?: string | null;
};

export type CastMediaSource = {
    Id?: string | null;
    Container?: string | null;
    MediaStreams?: CastMediaStream[];
};

export type CastPlayDecision = {
    itemId: string;
    mediaSource: CastMediaSource;
    method: string;
    url: string;
};

export function castMediaUrl(decision: CastPlayDecision, token: string): string {
    return withToken(stripApiKey(decision.url), token);
}

export function castContentType(decision: CastPlayDecision): string {
    if (decision.method === "Transcode") return "application/x-mpegURL";
    const container = decision.mediaSource.Container?.split(",")[0]?.toLowerCase();
    switch (container) {
        case "webm":
            return "video/webm";
        case "mp3":
            return "audio/mpeg";
        case "m4a":
        case "aac":
            return "audio/mp4";
        default:
            return "video/mp4";
    }
}

export type CastSubtitle = {
    trackId: number;
    streamIndex: number;
    label: string;
    language: string | null;
    url: string;
};

export function castTrackId(streamIndex: number): number {
    return streamIndex + 1;
}

export function castSubtitles(
    serverUrl: string,
    decision: CastPlayDecision,
    token: string,
): CastSubtitle[] {
    const source = decision.mediaSource.Id;
    if (!source) return [];
    return (decision.mediaSource.MediaStreams ?? [])
        .filter(
            (s) =>
                s.Type === "Subtitle" &&
                Boolean(s.IsTextSubtitleStream) &&
                !s.IsExternalUrl,
        )
        .map((stream) => {
            const path =
                `/Videos/${rfc3986Encode(decision.itemId)}/${rfc3986Encode(source)}` +
                `/Subtitles/${stream.Index}/0/Stream.vtt`;
            return {
                trackId: castTrackId(stream.Index),
                streamIndex: stream.Index,
                label:
                    stream.DisplayTitle ??
                    stream.Title ??
                    stream.Language ??
                    tr("Subtitle {n}", { n: stream.Index }),
                language: stream.Language ?? null,
                url: withToken(resolve(serverUrl, path), token),
            };
        });
}
