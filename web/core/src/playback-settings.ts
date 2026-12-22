/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
import { countdownChoices } from "./continuation";
import { qualityChoices } from "./player-quality";
import { resumeSteps } from "./playback-tuning";
import type {
    CapabilityOverride,
    PassthroughEncoding,
    PostCredits,
    SubtitleBurnInMode,
} from "./settings-presentation";
import type { StillWatchingPolicy } from "./discovery";

export type ActiveReadBandwidthSample = {
    bitrate: number;
    bytes: number;
};

export class ActiveReadBandwidth {
    private bytes = 0;
    private nanos = 0;

    reset(): void {
        this.bytes = 0;
        this.nanos = 0;
    }

    record(
        readBytes: number,
        activeReadNanos: number,
        network: boolean,
        fullSpeed: boolean,
    ): ActiveReadBandwidthSample | null {
        if (!network || !fullSpeed) {
            this.reset();
            return null;
        }
        if (readBytes <= 0 || activeReadNanos < 0) return null;
        this.bytes += readBytes;
        this.nanos += activeReadNanos;
        if (this.bytes < 131_072 || this.nanos < 1_000_000_000) return null;
        const bitrate = Math.max(
            1,
            Math.trunc((this.bytes * 8_000_000_000) / this.nanos),
        );
        const sample: ActiveReadBandwidthSample = { bitrate, bytes: this.bytes };
        this.reset();
        return sample;
    }
}

export function isUniqueLocalAddress(addressBytes: number[]): boolean {
    return addressBytes.length === 16 && (addressBytes[0] & 0xfe) === 0xfc;
}

export const SUBTITLE_COLORS = [
    "System",
    "White",
    "Yellow",
    "Black",
    "Green",
    "Cyan",
] as const;
export const SUBTITLE_EDGES = ["System", "None", "Outline", "Shadow"] as const;
export const SUBTITLE_POSITIONS = [
    "Authored",
    "Bottom",
    "Middle",
    "Top",
] as const;

export type SubtitleStyle = {
    foreground: string;
    edge: string;
    edgeColor: string;
    backgroundColor: string;
    textOpacity: number;
    backgroundOpacity: number;
    position: string;
    bold: boolean;
    italic: boolean;
    imageOpacity: number;
    overrideEmbedded: boolean;
};

export function defaultSubtitleStyle(): SubtitleStyle {
    return {
        foreground: "System",
        edge: "System",
        edgeColor: "Black",
        backgroundColor: "Black",
        textOpacity: 100,
        backgroundOpacity: 80,
        position: "Authored",
        bold: false,
        italic: false,
        imageOpacity: 100,
        overrideEmbedded: false,
    };
}

export function normalizeSubtitleStyle(
    style: Partial<SubtitleStyle> = {},
): SubtitleStyle {
    const base = { ...defaultSubtitleStyle(), ...style };
    const clamp = (v: number) => Math.max(0, Math.min(100, Math.trunc(v)));
    const isColor = (c: string) =>
        (SUBTITLE_COLORS as readonly string[]).includes(c);
    return {
        foreground: isColor(base.foreground) ? base.foreground : "System",
        edge: (SUBTITLE_EDGES as readonly string[]).includes(base.edge)
            ? base.edge
            : "System",
        edgeColor:
            isColor(base.edgeColor) && base.edgeColor !== "System"
                ? base.edgeColor
                : "Black",
        backgroundColor:
            isColor(base.backgroundColor) && base.backgroundColor !== "System"
                ? base.backgroundColor
                : "Black",
        textOpacity: clamp(base.textOpacity),
        backgroundOpacity: clamp(base.backgroundOpacity),
        position: (SUBTITLE_POSITIONS as readonly string[]).includes(
            base.position,
        )
            ? base.position
            : "Authored",
        bold: Boolean(base.bold),
        italic: Boolean(base.italic),
        imageOpacity: clamp(base.imageOpacity),
        overrideEmbedded: Boolean(base.overrideEmbedded),
    };
}

export type PlaybackEngineChoice = "Automatic" | "Mpv";
export type DialogueBoostMode = "Off" | "Dialogue" | "Night";

export type PlaybackTuningFull = {
    remoteBitrateMbps: number | null;
    meteredBitrateMbps: number | null;
    autoAdjustQuality: boolean;
    subtitleBurnIn: SubtitleBurnInMode;
    disabledPassthrough: PassthroughEncoding[];
    downmix: boolean;
    maxAudioChannels?: number | null;
    hdr: CapabilityOverride;
    dolbyVision: CapabilityOverride;
    preferDolbyVision: boolean;
    rewindSeconds: number;
    postCredits: PostCredits;
    matchFrameRate: boolean;
    nextEpisodeCountdownSeconds: number;
    stillWatching: StillWatchingPolicy;
    engine: PlaybackEngineChoice;
    dialogueBoost: DialogueBoostMode;
};

const BURN_IN_VALUES = new Set<string>(["Always", "Automatic", "ImageOnly"]);
const PASSTHROUGH_VALUES = new Set<string>([
    "AC3",
    "EAC3",
    "EAC3_JOC",
    "TRUEHD",
    "DTS",
    "DTS_HD",
]);
const CAPABILITY_VALUES = new Set<string>(["Detected", "Force", "Disable"]);
const POST_CREDITS_VALUES = new Set<string>(["KeepScenes", "NextEpisode"]);
const STILL_WATCHING_VALUES = new Set<string>([
    "Off",
    "TwoEpisodes",
    "ThreeEpisodes",
    "FiveEpisodes",
    "EightEpisodes",
]);
const ENGINE_VALUES = new Set<string>(["Automatic", "Mpv"]);
const DIALOGUE_BOOST_VALUES = new Set<string>(["Off", "Dialogue", "Night"]);
const BITRATE_SET = new Set<number | null>(qualityChoices);

export function defaultPlaybackTuning(): PlaybackTuningFull {
    return {
        remoteBitrateMbps: 20,
        meteredBitrateMbps: 4,
        autoAdjustQuality: true,
        subtitleBurnIn: "Automatic",
        disabledPassthrough: [],
        downmix: false,
        hdr: "Detected",
        dolbyVision: "Detected",
        preferDolbyVision: false,
        rewindSeconds: 0,
        postCredits: "KeepScenes",
        matchFrameRate: false,
        nextEpisodeCountdownSeconds: 10,
        stillWatching: "ThreeEpisodes",
        engine: "Automatic",
        dialogueBoost: "Off",
    };
}

export function normalizePlaybackTuning(
    input: Partial<PlaybackTuningFull> = {},
): PlaybackTuningFull {
    const merged: PlaybackTuningFull = {
        ...defaultPlaybackTuning(),
        ...input,
        disabledPassthrough: [...new Set(input.disabledPassthrough ?? [])],
    };
    const remoteBitrateMbps =
        merged.remoteBitrateMbps === null
            ? null
            : BITRATE_SET.has(merged.remoteBitrateMbps)
              ? merged.remoteBitrateMbps
              : 20;
    const meteredBitrateMbps =
        merged.meteredBitrateMbps === null
            ? null
            : BITRATE_SET.has(merged.meteredBitrateMbps)
              ? merged.meteredBitrateMbps
              : 4;
    const maxAudioChannels =
        merged.maxAudioChannels != null &&
        [2, 6, 8].includes(merged.maxAudioChannels)
            ? merged.maxAudioChannels
            : undefined;
    const rewindSeconds = resumeSteps.includes(merged.rewindSeconds)
        ? merged.rewindSeconds
        : 0;
    const nextEpisodeCountdownSeconds = (
        countdownChoices as readonly number[]
    ).includes(merged.nextEpisodeCountdownSeconds)
        ? merged.nextEpisodeCountdownSeconds
        : 10;
    const result: PlaybackTuningFull = {
        remoteBitrateMbps,
        meteredBitrateMbps,
        autoAdjustQuality: merged.autoAdjustQuality,
        subtitleBurnIn: merged.subtitleBurnIn,
        disabledPassthrough: merged.disabledPassthrough,
        downmix: merged.downmix,
        ...(maxAudioChannels !== undefined ? { maxAudioChannels } : {}),
        hdr: merged.hdr,
        dolbyVision: merged.dolbyVision,
        preferDolbyVision: merged.preferDolbyVision,
        rewindSeconds,
        postCredits: merged.postCredits,
        matchFrameRate: merged.matchFrameRate,
        nextEpisodeCountdownSeconds,
        stillWatching: merged.stillWatching,
        engine: merged.engine,
        dialogueBoost: merged.dialogueBoost,
    };
    return result;
}

function isInt(v: unknown): v is number {
    return typeof v === "number" && Number.isInteger(v);
}

export function parsePlaybackTuningJson(raw?: string | null): PlaybackTuningFull {
    const fallback = defaultPlaybackTuning();
    if (!raw) return fallback;
    let obj: unknown;
    try {
        obj = JSON.parse(raw);
    } catch {
        return fallback;
    }
    if (!obj || typeof obj !== "object" || Array.isArray(obj)) return fallback;
    const rec = obj as Record<string, unknown>;
    const patch: Partial<PlaybackTuningFull> = {};
    if ("remoteBitrateMbps" in rec && (rec.remoteBitrateMbps === null || isInt(rec.remoteBitrateMbps))) {
        patch.remoteBitrateMbps = rec.remoteBitrateMbps;
    }
    if ("meteredBitrateMbps" in rec && (rec.meteredBitrateMbps === null || isInt(rec.meteredBitrateMbps))) {
        patch.meteredBitrateMbps = rec.meteredBitrateMbps;
    }
    if (typeof rec.autoAdjustQuality === "boolean") {
        patch.autoAdjustQuality = rec.autoAdjustQuality;
    }
    if (typeof rec.subtitleBurnIn === "string" && BURN_IN_VALUES.has(rec.subtitleBurnIn)) {
        patch.subtitleBurnIn = rec.subtitleBurnIn as SubtitleBurnInMode;
    }
    if (
        Array.isArray(rec.disabledPassthrough) &&
        rec.disabledPassthrough.every(
            (v) => typeof v === "string" && PASSTHROUGH_VALUES.has(v),
        )
    ) {
        patch.disabledPassthrough = rec.disabledPassthrough as PassthroughEncoding[];
    }
    if (typeof rec.downmix === "boolean") patch.downmix = rec.downmix;
    if ("maxAudioChannels" in rec && (rec.maxAudioChannels === null || isInt(rec.maxAudioChannels))) {
        patch.maxAudioChannels = rec.maxAudioChannels;
    }
    if (typeof rec.hdr === "string" && CAPABILITY_VALUES.has(rec.hdr)) {
        patch.hdr = rec.hdr as CapabilityOverride;
    }
    if (typeof rec.dolbyVision === "string" && CAPABILITY_VALUES.has(rec.dolbyVision)) {
        patch.dolbyVision = rec.dolbyVision as CapabilityOverride;
    }
    if (typeof rec.preferDolbyVision === "boolean") {
        patch.preferDolbyVision = rec.preferDolbyVision;
    }
    if (isInt(rec.rewindSeconds)) patch.rewindSeconds = rec.rewindSeconds;
    if (typeof rec.postCredits === "string" && POST_CREDITS_VALUES.has(rec.postCredits)) {
        patch.postCredits = rec.postCredits as PostCredits;
    }
    if (typeof rec.matchFrameRate === "boolean") {
        patch.matchFrameRate = rec.matchFrameRate;
    }
    if (isInt(rec.nextEpisodeCountdownSeconds)) {
        patch.nextEpisodeCountdownSeconds = rec.nextEpisodeCountdownSeconds;
    }
    if (typeof rec.stillWatching === "string" && STILL_WATCHING_VALUES.has(rec.stillWatching)) {
        patch.stillWatching = rec.stillWatching as StillWatchingPolicy;
    }
    if (typeof rec.engine === "string" && ENGINE_VALUES.has(rec.engine)) {
        patch.engine = rec.engine as PlaybackEngineChoice;
    }
    if (typeof rec.dialogueBoost === "string" && DIALOGUE_BOOST_VALUES.has(rec.dialogueBoost)) {
        patch.dialogueBoost = rec.dialogueBoost as DialogueBoostMode;
    }
    return normalizePlaybackTuning(patch);
}

export function parseSubtitleStyleJson(raw?: string | null): SubtitleStyle {
    const fallback = defaultSubtitleStyle();
    if (!raw) return fallback;
    let obj: unknown;
    try {
        obj = JSON.parse(raw);
    } catch {
        return fallback;
    }
    if (!obj || typeof obj !== "object" || Array.isArray(obj)) return fallback;
    const rec = obj as Record<string, unknown>;
    const patch: Partial<SubtitleStyle> = {};
    if (typeof rec.foreground === "string") patch.foreground = rec.foreground;
    if (typeof rec.edge === "string") patch.edge = rec.edge;
    if (typeof rec.edgeColor === "string") patch.edgeColor = rec.edgeColor;
    if (typeof rec.backgroundColor === "string") patch.backgroundColor = rec.backgroundColor;
    if (isInt(rec.textOpacity)) patch.textOpacity = rec.textOpacity;
    if (isInt(rec.backgroundOpacity)) patch.backgroundOpacity = rec.backgroundOpacity;
    if (typeof rec.position === "string") patch.position = rec.position;
    if (typeof rec.bold === "boolean") patch.bold = rec.bold;
    if (typeof rec.italic === "boolean") patch.italic = rec.italic;
    if (isInt(rec.imageOpacity)) patch.imageOpacity = rec.imageOpacity;
    if (typeof rec.overrideEmbedded === "boolean") patch.overrideEmbedded = rec.overrideEmbedded;
    return normalizeSubtitleStyle(patch);
}

const PASSTHROUGH_MAX_CHANNELS: Record<PassthroughEncoding, number> = {
    AC3: 6,
    EAC3: 8,
    EAC3_JOC: 8,
    TRUEHD: 8,
    DTS: 6,
    DTS_HD: 8,
};

function effectiveHdrFormats(
    detected: string[],
    tuning: PlaybackTuningFull,
): string[] {
    const hdr = ["HDR10", "HDR10_PLUS", "HLG"];
    const set = new Set(detected);
    if (tuning.hdr === "Force") {
        for (const f of hdr) set.add(f);
    } else if (tuning.hdr === "Disable") {
        for (const f of hdr) set.delete(f);
    }
    if (tuning.dolbyVision === "Force") {
        set.add("DOLBY_VISION");
    } else if (tuning.dolbyVision === "Disable") {
        set.delete("DOLBY_VISION");
    }
    if (tuning.preferDolbyVision && set.has("DOLBY_VISION")) {
        set.delete("HDR10_PLUS");
    }
    return [...set];
}

export function effectiveCapabilities(detected: any): any {
    const tuning = normalizePlaybackTuning(detected.settings?.tuning ?? {});
    const outputLimit = tuning.downmix ? 2 : (tuning.maxAudioChannels ?? null);
    const disabled = new Set(tuning.disabledPassthrough);
    const passthroughEnabled = Boolean(detected.settings?.passthroughEnabled);
    const formats = ((detected.audioOutput?.passthrough ?? []) as PassthroughEncoding[]).filter(
        (enc) =>
            passthroughEnabled &&
            !tuning.downmix &&
            !disabled.has(enc) &&
            (outputLimit === null || PASSTHROUGH_MAX_CHANNELS[enc] <= outputLimit),
    );
    const pcm = Math.min(
        detected.audioOutput?.pcmChannels ?? 2,
        outputLimit ?? Number.MAX_SAFE_INTEGER,
    );
    return {
        ...detected,
        videoDecoders: (detected.videoDecoders ?? []).map((decoder: any) => {
            const hdr = effectiveHdrFormats(decoder.hdrFormats ?? [], tuning);
            const force =
                tuning.hdr === "Force" || tuning.dolbyVision === "Force";
            let dolbyVisionProfiles: number[] = [
                ...(decoder.dolbyVisionProfiles ?? []),
            ];
            if (tuning.dolbyVision === "Disable") {
                dolbyVisionProfiles = [];
            } else if (tuning.dolbyVision === "Force" && decoder.codec === "HEVC") {
                dolbyVisionProfiles = [...new Set([...dolbyVisionProfiles, 5, 7, 8])];
            }
            return {
                ...decoder,
                hdrFormats: hdr,
                dolbyVisionProfiles,
                maxBitDepth:
                    force && decoder.codec === "HEVC"
                        ? Math.max(10, decoder.maxBitDepth ?? 8)
                        : (decoder.maxBitDepth ?? 8),
                profileCapabilities: (decoder.profileCapabilities ?? []).map(
                    (tuple: any) => ({
                        ...tuple,
                        hdrFormats: effectiveHdrFormats(
                            tuple.hdrFormats ?? [],
                            tuning,
                        ),
                    }),
                ),
            };
        }),
        display: {
            ...detected.display,
            hdrFormats: effectiveHdrFormats(
                detected.display?.hdrFormats ?? [],
                tuning,
            ),
        },
        audioDecoders: (detected.audioDecoders ?? []).map((decoder: any) => ({
            ...decoder,
            maxChannels: Math.min(
                decoder.maxChannels,
                outputLimit ?? Number.MAX_SAFE_INTEGER,
            ),
        })),
        audioOutput: {
            pcmChannels: pcm,
            passthrough: formats,
        },
    };
}
