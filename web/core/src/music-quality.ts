/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
import { tr } from "./words";

export const MUSIC_QUALITY_AUTO = "auto";
export const MUSIC_QUALITIES = [MUSIC_QUALITY_AUTO, "original", "256", "128"] as const;

const UNCAPPED = 320_000_000;

export function musicBitrateCeiling(quality: string, metered: boolean): number {
    switch (quality) {
        case "original":
            return UNCAPPED;
        case "256":
            return 256_000;
        case "128":
            return 128_000;
        default:
            return metered ? 256_000 : UNCAPPED;
    }
}

const LOSSLESS_CODECS = new Set([
    "flac",
    "alac",
    "ape",
    "wavpack",
    "tak",
    "truehd",
    "mlp",
]);

export function audioCodecIsLossless(codec?: string | null): boolean {
    if (!codec) return false;
    const name = codec.toLowerCase();
    return LOSSLESS_CODECS.has(name) || name.startsWith("pcm_");
}

export type MusicAudioCodec =
    | "AAC"
    | "AC3"
    | "EAC3"
    | "TRUEHD"
    | "DTS"
    | "FLAC"
    | "ALAC"
    | "OPUS"
    | "VORBIS"
    | "MP3"
    | "MP2"
    | "PCM";

const AUDIO_CODEC_ORDER: readonly MusicAudioCodec[] = [
    "AAC",
    "AC3",
    "EAC3",
    "TRUEHD",
    "DTS",
    "FLAC",
    "ALAC",
    "OPUS",
    "VORBIS",
    "MP3",
    "MP2",
    "PCM",
];

const AUDIO_CODEC_SERVER_NAMES: Record<MusicAudioCodec, readonly string[]> = {
    AAC: ["aac"],
    AC3: ["ac3"],
    EAC3: ["eac3"],
    TRUEHD: ["truehd"],
    DTS: ["dts"],
    FLAC: ["flac"],
    ALAC: ["alac"],
    OPUS: ["opus"],
    VORBIS: ["vorbis"],
    MP3: ["mp3"],
    MP2: ["mp2"],
    PCM: [
        "pcm_s16le",
        "pcm_s16be",
        "pcm_s24le",
        "pcm_s24be",
        "pcm_s32le",
        "pcm_f32le",
        "pcm_u8",
    ],
};

const MUSIC_CONTAINERS: readonly [string, ReadonlySet<MusicAudioCodec>][] = [
    ["flac", new Set(["FLAC"])],
    ["mp3", new Set(["MP3"])],
    ["aac", new Set(["AAC"])],
    ["m4a,m4b,mp4,mov", new Set(["AAC", "ALAC", "FLAC", "MP3", "OPUS"])],
    ["ogg,oga", new Set(["VORBIS", "OPUS", "FLAC"])],
    ["opus", new Set(["OPUS"])],
    ["webm,webma", new Set(["OPUS", "VORBIS"])],
    ["wav", new Set(["PCM"])],
    [
        "mka,mkv",
        new Set(["AAC", "ALAC", "FLAC", "MP3", "OPUS", "VORBIS", "PCM"]),
    ],
];

export type MusicDeviceProfile = {
    Name: string;
    MaxStreamingBitrate: number;
    MaxStaticBitrate: number;
    MusicStreamingTranscodingBitrate: number;
    MaxStaticMusicBitrate: number;
    DirectPlayProfiles: {
        Container: string;
        AudioCodec: string;
        Type: "Audio";
    }[];
    TranscodingProfiles: {
        Container: string;
        Type: "Audio";
        VideoCodec: string;
        AudioCodec: string;
        Protocol: "Hls";
        MaxAudioChannels: string;
        BreakOnNonKeyFrames: boolean;
    }[];
};

export function musicDeviceProfile(
    decoders: Iterable<MusicAudioCodec>,
    ceiling: number,
    // Not shown: for the server.
    name = "Pictureshow music",
): MusicDeviceProfile {
    const decoderSet = new Set(decoders);
    const DirectPlayProfiles: MusicDeviceProfile["DirectPlayProfiles"] = [];
    for (const [containers, supported] of MUSIC_CONTAINERS) {
        const codecs = AUDIO_CODEC_ORDER.filter(
            (c) => supported.has(c) && decoderSet.has(c),
        );
        if (codecs.length > 0) {
            DirectPlayProfiles.push({
                Container: containers,
                AudioCodec: codecs
                    .flatMap((c) => AUDIO_CODEC_SERVER_NAMES[c])
                    .join(","),
                Type: "Audio",
            });
        }
    }
    const TranscodingProfiles: MusicDeviceProfile["TranscodingProfiles"] =
        decoderSet.has("AAC")
            ? [
                  {
                      Container: "ts",
                      Type: "Audio",
                      VideoCodec: "",
                      AudioCodec: "aac",
                      Protocol: "Hls",
                      MaxAudioChannels: "2",
                      BreakOnNonKeyFrames: true,
                  },
              ]
            : [];
    return {
        Name: name,
        MaxStreamingBitrate: ceiling,
        MaxStaticBitrate: ceiling,
        MusicStreamingTranscodingBitrate: Math.min(ceiling, 256_000),
        MaxStaticMusicBitrate: ceiling,
        DirectPlayProfiles,
        TranscodingProfiles,
    };
}

export type MusicOutput = {
    label: string;
    lossless: boolean;
    converted: boolean;
    reason: string | null;
};

export type MusicMediaSource = {
    Container?: string | null;
    MediaStreams?: { Type?: string; Codec?: string | null }[];
};

const LOSSY_ROUTES = new Set(["bluetooth", "cast", "remote"]);

export function musicOutputFacts(
    source: MusicMediaSource,
    method: "DirectPlay" | "DirectStream" | "Transcode",
    route: string,
    ceiling: number,
    reasons: string[] = [],
): MusicOutput {
    const stream = (source.MediaStreams ?? []).find((s) => s.Type === "Audio");
    const codec =
        stream?.Codec?.trim().toUpperCase() ||
        source.Container?.trim().toUpperCase() ||
        "";
    const converted = method === "Transcode";
    const lossyRoute = LOSSY_ROUTES.has(route);
    const sourceLossless = audioCodecIsLossless(stream?.Codec);
    const lossless = !converted && sourceLossless && !lossyRoute;
    const rate = Math.trunc(Math.min(ceiling, 256_000) / 1000);

    let label: string;
    if (converted) {
        label = tr("Converted to AAC, up to {n} kbps (lossy)", { n: rate });
    } else {
        // For translators: stands where a format's name would (FLAC, AAC) when nobody knows it.
        const format = codec || tr("Original file");
        if (lossless) label = tr("{format} (lossless)", { format });
        else if (sourceLossless) {
            label =
                route === "bluetooth"
                    ? tr("{format} sent over Bluetooth (lossy)", { format })
                    : tr("{format} sent to another device", { format });
        } else {
            // For translators: {format} is the file as it is, not converted: "AAC (original)".
            label = tr("{format} (original)", { format });
        }
    }

    let reason: string | null = null;
    if (converted) {
        if (reasons.some((r) => r.includes("Bitrate"))) {
            reason = tr(
                "It's above the Music quality you picked. Change Music quality in Settings to hear the original.",
            );
        } else {
            // For translators: stands where a format's name would: "This device can't decode this file".
            const format = codec || tr("this file");
            if (reasons.includes("AudioChannelsNotSupported")) {
                reason = tr(
                    "This device can't play {format} at its channel count, so the server converts it. It still plays, and a stereo copy on the server plays directly.",
                    { format },
                );
            } else if (reasons.includes("AudioSampleRateNotSupported")) {
                reason = tr(
                    "This device can't play {format} at its sample rate, so the server converts it. It still plays, and a 48 kHz copy on the server plays directly.",
                    { format },
                );
            } else if (reasons.includes("AudioBitDepthNotSupported")) {
                reason = tr(
                    "This device can't play {format} at its bit depth, so the server converts it. It still plays, and a 16-bit copy on the server plays directly.",
                    { format },
                );
            } else if (
                sourceLossless &&
                stream?.Codec?.toLowerCase() !== "flac"
            ) {
                reason = tr(
                    "This device can't decode {format}, so the server converts it. It still plays, and a FLAC copy on the server plays directly.",
                    { format },
                );
            } else {
                reason = tr(
                    "This device can't decode {format}, so the server converts it. It still plays, and an AAC copy on the server plays directly.",
                    { format },
                );
            }
        }
    }

    return { label, lossless, converted, reason };
}
