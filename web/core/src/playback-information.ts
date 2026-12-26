/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
import { decimal, tr, trIn } from "./words";

function reasonText(code: string): string {
    switch (code) {
        case "containernotsupported":
            return tr(
                "This device cannot open the file's container. The server repackages the stream into a compatible container.",
            );
        case "videocodecnotsupported":
            return tr(
                "This device cannot decode this video format. The server converts the video.",
            );
        case "audiocodecnotsupported":
            return tr(
                "This device cannot decode this audio format. The server converts the audio.",
            );
        case "subtitlecodecnotsupported":
            return tr(
                "This device cannot display this subtitle format. The server converts the subtitles or burns them into the video.",
            );
        case "audioisexternal":
            return tr(
                "The audio is in a separate file. The server combines it with the video.",
            );
        case "secondaryaudionotsupported":
            return tr(
                "This device cannot play the selected secondary audio directly. The server converts the audio.",
            );
        case "streamcountexceedslimit":
            return tr(
                "The file contains more streams than this device supports. The server selects compatible streams.",
            );
        case "videoprofilenotsupported":
            return tr(
                "This device does not support the video's codec profile. The server converts the video.",
            );
        case "videorangetypenotsupported":
            return tr(
                "This device does not support this video's HDR or color range. The server converts the video.",
            );
        case "videocodectagnotsupported":
            return tr(
                "This device does not recognize the video's codec tag. The server makes a compatible stream.",
            );
        case "videolevelnotsupported":
            return tr(
                "This video exceeds the decoder's supported codec level. The server converts the video.",
            );
        case "videoresolutionnotsupported":
            return tr(
                "This video's resolution exceeds this device's limit. The server reduces the resolution.",
            );
        case "videobitdepthnotsupported":
            return tr(
                "This device cannot decode the video's bit depth. The server converts the video.",
            );
        case "videoframeratenotsupported":
            return tr(
                "This video's frame rate exceeds this device's limit. The server reduces the frame rate.",
            );
        case "videorotationnotsupported":
            return tr(
                "This device cannot apply the video's rotation. The server rotates the video.",
            );
        case "refframesnotsupported":
            return tr(
                "This video needs more reference frames than the decoder supports. The server converts the video.",
            );
        case "anamorphicvideonotsupported":
            return tr(
                "This device cannot display the video's non-square pixels correctly. The server converts the video.",
            );
        case "interlacedvideonotsupported":
            return tr(
                "This device cannot display this interlaced video directly. The server deinterlaces it.",
            );
        case "audiochannelsnotsupported":
            return tr(
                "The selected audio has more channels than the current output supports. The server converts the audio.",
            );
        case "audioprofilenotsupported":
            return tr(
                "This device does not support the audio's codec profile. The server converts the audio.",
            );
        case "audiosampleratenotsupported":
            return tr(
                "This device does not support the audio's sample rate. The server converts the audio.",
            );
        case "audiobitdepthnotsupported":
            return tr(
                "This device does not support the audio's bit depth. The server converts the audio.",
            );
        case "audiobitratenotsupported":
            return tr(
                "The audio exceeds a supported bitrate limit. The server lowers its bitrate.",
            );
        case "unknownvideostreaminfo":
            return tr("The server could not identify the video's properties.");
        case "unknownaudiostreaminfo":
            return tr("The server could not identify the audio's properties.");
        case "directplayerror":
            return tr(
                "This device can't play the file as it is, so the server provides a stream it can play.",
            );
        default:
            return tr(
                "The server reported an additional conversion requirement that this client does not recognize.",
            );
    }
}

/** Translate Jellyfin's enum into safe, device-neutral text without echoing unknown values. */
export function transcodeReason(reason: unknown, qualityMbps?: unknown) {
    const code = typeof reason === "string" ? reason.toLowerCase() : "";
    if (
        typeof qualityMbps === "number" &&
        Number.isFinite(qualityMbps) &&
        qualityMbps > 0 &&
        ["containerbitrateexceedslimit", "videobitratenotsupported"].includes(
            code,
        )
    )
        return tr(
            "Quality is capped at {n} Mbps in Settings. The server lowers the bitrate.",
            { n: qualityMbps },
        );
    if (code === "videobitratenotsupported")
        return tr(
            "This stream exceeds a device or server bitrate limit. The server lowers its bitrate.",
        );
    return reasonText(code);
}

function allCopy(url: unknown) {
    if (typeof url !== "string") return false;
    try {
        const parsed = new URL(url, "https://pictureshow.invalid");
        const copy = (key: string) =>
            parsed.searchParams
                .getAll(key)
                .some((v) => v.toLowerCase() === "copy");
        return copy("VideoCodec") && copy("AudioCodec");
    } catch {
        return false;
    }
}

function converts(method: unknown, url?: unknown) {
    return method === "Transcode" && !allCopy(url);
}

export function playbackMethod(method: unknown, url?: unknown) {
    if (method === "DirectPlay")
        // For translators: the server sends the file as it is.
        return tr("Direct play");
    if (method === "DirectStream")
        // For translators: the server repackages the file without converting it. "Remux" is the technical word for that.
        return tr("Direct stream (remux)");
    if (method === "Transcode")
        return allCopy(url)
            ? tr("Direct stream (remux)")
            : // For translators: a noun, the way the server plays this: it converts the file while it plays.
              tr("Transcode");
    return tr("Not reported");
}

function subtitleStream(
    source:
        { MediaStreams?: Array<Record<string, unknown>> } | null | undefined,
    index: unknown,
) {
    if (
        typeof index !== "number" ||
        index < 0 ||
        !Array.isArray(source?.MediaStreams)
    )
        return undefined;
    return source.MediaStreams.find(
        (candidate) =>
            candidate.Type === "Subtitle" && candidate.Index === index,
    );
}

export function isBurnedIn(
    source:
        { MediaStreams?: Array<Record<string, unknown>> } | null | undefined,
    index: unknown,
) {
    return subtitleStream(source, index)?.DeliveryMethod === "Encode";
}

export function subtitleDelivery(
    source:
        { MediaStreams?: Array<Record<string, unknown>> } | null | undefined,
    index: unknown,
) {
    if (index === -1) return trIn("subtitles", "Off");
    const stream = subtitleStream(source, index);
    if (!stream) return tr("Not reported");
    if (stream.DeliveryMethod === "Encode")
        // For translators: subtitles the server draws into the picture.
        return tr("Burned in");
    if (stream.IsExternal === true || stream.DeliveryMethod === "External")
        // For translators: a subtitle or sound track in a file of its own beside the video.
        return tr("External");
    // For translators: subtitles inside the video file.
    return tr("Embedded");
}

function mbpsText(bits: number) {
    const hundredths = Math.trunc((bits + 5_000) / 10_000);
    // ".48" or ",48": only the point follows the language.
    return tr("{n} Mbps", {
        n: `${Math.trunc(hundredths / 100)}${decimal((hundredths % 100) / 100, 2, true).slice(1)}`,
    });
}

export function formatBitrate(bitrate: unknown) {
    if (
        typeof bitrate !== "number" ||
        !Number.isFinite(bitrate) ||
        bitrate <= 0
    )
        return tr("Not reported");
    if (bitrate < 1_000_000)
        return tr("{n} kbps", { n: Math.round(bitrate / 1000) });
    return mbpsText(bitrate);
}

const speedChoices = [0.5, 0.75, 1, 1.25, 1.5, 1.75, 2] as const;
export function speedSupported(speed: unknown, encoded: boolean) {
    return (
        typeof speed === "number" &&
        speedChoices.includes(speed as (typeof speedChoices)[number]) &&
        (!encoded || speed === 1)
    );
}

/** PLAY-27: the default device noun; each platform passes its own ("this browser" on web). */
// Not shown: deviceOn and its neighbours say it.
export const CONVERSION_DEVICE = "this device";
// Not shown: deviceOn and its neighbours say it.
export const BROWSER_DEVICE = "this browser";
/**
 * Web's path to Playback info, written for the input in use: the notice is clickable or
 * tappable, and from the keyboard Down reveals the controls that hold Playback info.
 */
export const BROWSER_NOTICE_ACTIONS = {
    get mouse() {
        return tr("Click this note for details and fixes.");
    },
    get touch() {
        return tr("Tap this note for details and fixes.");
    },
    get keyboard() {
        return tr("Press Down, then Options for Playback info.");
    },
};
export type NoticeInput = keyof typeof BROWSER_NOTICE_ACTIONS;

/** "won't play on this TV". */
function deviceOn(device: string): string {
    if (device === "this TV") return trIn("won't play on …", "this TV");
    if (device === "this phone") return trIn("won't play on …", "this phone");
    if (device === "this tablet") return trIn("won't play on …", "this tablet");
    if (device === "this computer")
        return trIn("won't play on …", "this computer");
    if (device === "this browser")
        return trIn("won't play on …", "this browser");
    if (device === "this device") return trIn("won't play on …", "this device");
    return device;
}

/** "too high for this TV", "converting this video for this TV". */
function deviceFor(device: string): string {
    if (device === "this TV") return trIn("too high for …", "this TV");
    if (device === "this phone") return trIn("too high for …", "this phone");
    if (device === "this tablet") return trIn("too high for …", "this tablet");
    if (device === "this computer")
        return trIn("too high for …", "this computer");
    if (device === "this browser")
        return trIn("too high for …", "this browser");
    if (device === "this device") return trIn("too high for …", "this device");
    return device;
}

/** "this TV can't play it". */
function deviceDoing(device: string): string {
    if (device === "this TV") return trIn("… can't play it", "this TV");
    if (device === "this phone") return trIn("… can't play it", "this phone");
    if (device === "this tablet") return trIn("… can't play it", "this tablet");
    if (device === "this computer")
        return trIn("… can't play it", "this computer");
    if (device === "this browser")
        return trIn("… can't play it", "this browser");
    if (device === "this device") return trIn("… can't play it", "this device");
    return device;
}

/** "decoded by this TV". */
function deviceBy(device: string): string {
    if (device === "this TV") return trIn("decoded by …", "this TV");
    if (device === "this phone") return trIn("decoded by …", "this phone");
    if (device === "this tablet") return trIn("decoded by …", "this tablet");
    if (device === "this computer")
        return trIn("decoded by …", "this computer");
    if (device === "this browser") return trIn("decoded by …", "this browser");
    if (device === "this device") return trIn("decoded by …", "this device");
    return device;
}

/**
 * Ordered by how useful fixing it is: the first category lets the video play directly.
 * Each carries the one true next step (core ConversionNotice): nothing in the browser fixes a
 * video limit, so it names a copy that would play as it is.
 */
type NoticeVideo = Record<string, unknown>;
/** H.264 at 1080p or less; unknown counts as no. */
const plainVideo = (v: NoticeVideo) =>
    String(v.Codec ?? "").toLowerCase() === "h264" &&
    typeof v.Width === "number" &&
    typeof v.Height === "number" &&
    v.Width <= 1920 &&
    v.Height <= 1080;
const noticeCategories: Array<
    [
        string[],
        (device: string) => string,
        () => string,
        // Whether the file already is the copy named: then the file itself is at fault, and there is nothing to advise.
        ((video: NoticeVideo) => boolean)?,
    ]
> = [
    [
        ["videocodecnotsupported"],
        // For translators: "Its" is the video's, in all of these.
        (device) =>
            tr(
                "Its video format won't play on {device}, so the server converts it.",
                { device: deviceOn(device) },
            ),
        // For translators: a copy of the video on the server that this device could play without converting.
        () => tr("A 1080p H.264 copy would play as it is."),
        plainVideo,
    ],
    [
        ["videorangetypenotsupported"],
        (device) =>
            tr(
                "Its HDR format won't play on {device}, so the server converts it.",
                { device: deviceOn(device) },
            ),
        () => tr("An SDR copy would play as it is."),
    ],
    [
        [
            "videoprofilenotsupported",
            "videolevelnotsupported",
            "videobitdepthnotsupported",
            "refframesnotsupported",
        ],
        (device) =>
            tr(
                "Its encoding is too demanding for {device}, so the server converts it.",
                { device: deviceFor(device) },
            ),
        () => tr("An 8-bit 1080p H.264 copy would play as it is."),
        (v) => plainVideo(v) && v.BitDepth === 8,
    ],
    [
        ["videoresolutionnotsupported"],
        (device) =>
            tr(
                "Its resolution is too high for {device}, so the server converts it.",
                { device: deviceFor(device) },
            ),
        () => tr("A 1080p copy would play as it is."),
    ],
    [
        ["videoframeratenotsupported"],
        (device) =>
            tr(
                "Its frame rate is too high for {device}, so the server converts it.",
                { device: deviceFor(device) },
            ),
        () => tr("A 30 fps copy would play as it is."),
    ],
    [
        ["interlacedvideonotsupported"],
        (device) =>
            tr(
                "Its interlaced video won't play on {device}, so the server converts it.",
                { device: deviceOn(device) },
            ),
        () => tr("A deinterlaced copy would play as it is."),
    ],
    [
        ["anamorphicvideonotsupported"],
        (device) =>
            tr(
                "Its non-square pixels won't display on {device}, so the server converts it.",
                { device: deviceOn(device) },
            ),
        () => tr("A square-pixel copy would play as it is."),
    ],
    [
        ["videorotationnotsupported"],
        (device) =>
            tr(
                "Its rotation won't display on {device}, so the server converts it.",
                { device: deviceOn(device) },
            ),
        () => tr("An upright copy would play as it is."),
    ],
];

export type ConversionNotice = {
    title: string;
    reason: string;
    /** The one next step the viewer, or whoever keeps the server's files, can take. */
    fix: string;
    /** True when the reason is subtitle burn-in rather than a video limit. */
    burnIn: boolean;
};

export function conversionNoticeTitle(device = CONVERSION_DEVICE) {
    return tr("Converting this video for {device}", {
        device: deviceFor(device),
    });
}

/** The URL's single parameter value, matching the name case-insensitively. */
function urlParameter(url: unknown, name: string) {
    if (typeof url !== "string") return undefined;
    try {
        const parsed = new URL(url, "https://pictureshow.invalid");
        const values = [...parsed.searchParams.entries()]
            .filter(([key]) => key.toLowerCase() === name.toLowerCase())
            .map(([, value]) => value);
        return values.length === 1 ? values[0].toLowerCase() : undefined;
    } catch {
        return undefined;
    }
}

/** Jellyfin lists its reasons in the transcoding URL's TranscodeReasons parameter. */
export function transcodeReasons(url: unknown): string[] {
    if (typeof url !== "string") return [];
    try {
        const parsed = new URL(url, "https://pictureshow.invalid");
        return [...parsed.searchParams.entries()]
            .filter(([key]) => key.toLowerCase() === "transcodereasons")
            .flatMap(([, value]) => value.split(","))
            .map((value) => value.trim())
            .filter(Boolean);
    } catch {
        return [];
    }
}

/**
 * PLAY-27. Returns null when no notice applies. Only a device limit that re-encodes
 * the video qualifies; a copied video stream is a remux unless burn-in is reported.
 */
export function conversionNotice(
    decision: {
        method: unknown;
        url: unknown;
        reasons: readonly unknown[];
        source?: { MediaStreams?: Array<Record<string, unknown>> } | null;
    },
    subtitleIndex: unknown,
    device = CONVERSION_DEVICE,
): ConversionNotice | null {
    if (decision.method !== "Transcode") return null;
    const reasons = new Set(
        decision.reasons
            .filter((r): r is string => typeof r === "string")
            .map((r) => r.toLowerCase()),
    );
    const burnedIn =
        reasons.has("subtitlecodecnotsupported") &&
        isBurnedIn(decision.source, subtitleIndex);
    const copied =
        !converts(decision.method, decision.url) ||
        urlParameter(decision.url, "VideoCodec") === "copy";
    const category = copied
        ? undefined
        : noticeCategories.find(([codes]) =>
              codes.some((code) => reasons.has(code)),
          );
    if (category) {
        const film = decision.source?.MediaStreams?.find(
            (s) => s.Type === "Video",
        );
        return {
            title: conversionNoticeTitle(device),
            reason: category[1](device),
            fix: film && category[3]?.(film) ? "" : category[2](),
            burnIn: false,
        };
    }
    if (!burnedIn) return null;
    return {
        title: conversionNoticeTitle(device),
        reason: tr("The selected subtitles must be burned in for {device}.", {
            device: deviceFor(device),
        }),
        fix: tr(
            "Choose text subtitles, such as SRT, or turn them off to avoid it.",
        ),
        burnIn: true,
    };
}

const noticeInputKeys = new Set([
    "method",
    "url",
    "reasons",
    "device",
    "subtitleIndex",
    "source",
]);
const noticeMethods = new Set(["DirectPlay", "DirectStream", "Transcode"]);
const streamKeys = new Set([
    "Type",
    "Index",
    "Codec",
    "DeliveryMethod",
    "IsExternal",
    "Width",
    "Height",
    "BitDepth",
]);
/** Jellyfin SubtitleDeliveryMethod values. */
const deliveryMethods = new Set(["Encode", "Embed", "External", "Hls", "Drop"]);
const plainObject = (v: unknown): v is Record<string, unknown> =>
    !!v && typeof v === "object" && !Array.isArray(v);
const nonEmptyString = (v: unknown): v is string =>
    typeof v === "string" && v.trim() !== "";

/** Why a conversion-notice vector input is malformed, or undefined when it is well formed. */
export function conversionNoticeInputProblem(
    input: unknown,
    extraKeys: readonly string[] = [],
) {
    // Not shown: vector validation error.
    if (!plainObject(input)) return "input is not an object";
    const unknownKey = Object.keys(input).find(
        (k) => !noticeInputKeys.has(k) && !extraKeys.includes(k),
    );
    // Not shown: vector validation error.
    if (unknownKey) return `unknown input key ${unknownKey}`;
    if (!noticeMethods.has(input.method as string))
        // Not shown: vector validation error.
        return "method is not DirectPlay, DirectStream or Transcode";
    // Not shown: vector validation error.
    if (typeof input.url !== "string") return "url is not a string";
    if (
        !Array.isArray(input.reasons) ||
        !input.reasons.every((r) => typeof r === "string")
    )
        // Not shown: vector validation error.
        return "reasons is not an array of strings";
    if (!nonEmptyString(input.device))
        // Not shown: vector validation error.
        return "device is not a non-empty string";
    if (
        input.subtitleIndex !== undefined &&
        !(
            Number.isInteger(input.subtitleIndex) &&
            (input.subtitleIndex as number) >= -1
        )
    )
        // Not shown: vector validation error.
        return "subtitleIndex is not an integer of at least -1";
    if (input.source !== undefined) {
        // Not shown: vector validation error.
        if (!plainObject(input.source)) return "source is not an object";
        const sourceKey = Object.keys(input.source).find(
            (k) => k !== "MediaStreams" && k !== "Id",
        );
        // Not shown: vector validation error.
        if (sourceKey) return `unknown source key ${sourceKey}`;
        const streams = input.source.MediaStreams;
        if (streams !== undefined) {
            if (!Array.isArray(streams))
                // Not shown: vector validation error.
                return "source.MediaStreams is not an array";
            for (const stream of streams) {
                // Not shown: vector validation error.
                if (!plainObject(stream)) return "a stream is not an object";
                const key = Object.keys(stream).find((k) => !streamKeys.has(k));
                // Not shown: vector validation error.
                if (key) return `unknown stream key ${key}`;
                if (
                    !["Video", "Audio", "Subtitle"].includes(
                        stream.Type as string,
                    )
                )
                    // Not shown: vector validation error.
                    return "a stream Type is not Video, Audio or Subtitle";
                if (
                    !Number.isInteger(stream.Index) ||
                    (stream.Index as number) < 0
                )
                    // Not shown: vector validation error.
                    return "a stream Index is not a non-negative integer";
                if (stream.Codec !== undefined && !nonEmptyString(stream.Codec))
                    // Not shown: vector validation error.
                    return "a stream Codec is not a non-empty string";
                if (
                    stream.DeliveryMethod !== undefined &&
                    !deliveryMethods.has(stream.DeliveryMethod as string)
                )
                    // Not shown: vector validation error.
                    return "a stream DeliveryMethod is not Encode, Embed, External, Hls or Drop";
                if (
                    stream.IsExternal !== undefined &&
                    typeof stream.IsExternal !== "boolean"
                )
                    // Not shown: vector validation error.
                    return "a stream IsExternal is not a boolean";
            }
        }
    }
    // A selected subtitle must be a stream the case carries, or the case no longer
    // exercises what it says; -1 (or absent) is the format's "no subtitle".
    if (typeof input.subtitleIndex === "number" && input.subtitleIndex >= 0) {
        const streams =
            plainObject(input.source) &&
            Array.isArray(input.source.MediaStreams)
                ? (input.source.MediaStreams as Array<Record<string, unknown>>)
                : [];
        const matches = streams.filter(
            (s) => s.Type === "Subtitle" && s.Index === input.subtitleIndex,
        ).length;
        if (matches !== 1)
            // Not shown: vector validation error.
            return `subtitleIndex ${input.subtitleIndex} matches ${matches} Subtitle streams, not exactly one`;
    }
    return undefined;
}

/** Strictly validated vector input; malformed cases throw instead of passing. */
export function conversionNoticeVector(input: unknown): string {
    const problem = conversionNoticeInputProblem(input);
    if (problem)
        // Not shown: vector validation error.
        throw new Error(`Malformed conversion-notice vector input: ${problem}`);
    const i = input as Record<string, unknown> & {
        device: string;
        reasons: string[];
    };
    const notice = conversionNotice(
        {
            method: i.method,
            url: i.url,
            reasons: i.reasons,
            source: i.source as {
                MediaStreams?: Array<Record<string, unknown>>;
            },
        },
        i.subtitleIndex ?? -1,
        i.device,
    );
    return notice
        ? [notice.title, notice.reason, notice.fix].filter(Boolean).join("\n")
        : "none";
}

function record(input: unknown) {
    if (!input || typeof input !== "object" || Array.isArray(input))
        // Not shown: vector validation error.
        throw new Error("Malformed playback-information vector input");
    return input as Record<string, unknown>;
}

/**
 * The strict runner for `playback-information.json`. Every operation is known here;
 * an unknown operation or a malformed input throws so the vector fails.
 */
export function runVector(c: {
    id?: unknown;
    operation?: unknown;
    input?: unknown;
    expected?: unknown;
}): unknown {
    if (typeof c?.id !== "string" || !("expected" in c))
        // Not shown: vector validation error.
        throw new Error("Malformed playback-information vector case");
    const i = record(c.input);
    switch (c.operation) {
        case "reason":
            if (!("reason" in i))
                // Not shown: vector validation error.
                throw new Error("Malformed reason vector input");
            return transcodeReason(i.reason, i.qualityMbps);
        case "method":
            return playbackMethod(i.method, i.url);
        case "subtitle":
            if (!("index" in i))
                // Not shown: vector validation error.
                throw new Error("Malformed subtitle vector input");
            return subtitleDelivery(
                i.source as { MediaStreams?: Array<Record<string, unknown>> },
                i.index,
            );
        case "bitrate":
            return formatBitrate(i.bitrate);
        case "speed":
            if (typeof i.encoded !== "boolean")
                // Not shown: vector validation error.
                throw new Error("Malformed speed vector input");
            return String(speedSupported(i.speed, i.encoded));
        case "conversion-notice":
            return conversionNoticeVector(i);
        case "conversion-explanation":
            return conversionExplanationVector(i);
        default:
            throw new Error(
                // Not shown: vector validation error.
                "Unknown playback-information operation: " +
                    String(c.operation),
            );
    }
}

/**
 * PLAY-27 yields to top-positioned cues: a fraction line in the top half, or a
 * non-negative line number. "auto" and negative (bottom-relative) lines do not count.
 */
export function cueNearTop(line: unknown, snapToLines: unknown) {
    if (typeof line !== "number" || !Number.isFinite(line)) return false;
    return snapToLines === false ? line < 50 : line >= 0;
}

/**
 * PLAY-27 web note: Chrome/Edge steps, shown in Playback info's technical details only
 * when this browser's own decision is the limit. They diagnose; the "What you can do"
 * remedies own the advice (such as trying another browser), so no step repeats one.
 */
export function chromiumDecodeSteps(browser: "chrome" | "edge"): string[] {
    return [
        browser === "edge"
            ? tr(
                  "Open edge://settings/system, turn on “Use graphics acceleration when available”, then select Restart.",
              )
            : tr(
                  "Open chrome://settings/system, turn on “Use graphics acceleration when available”, then select Relaunch.",
              ),
        browser === "edge"
            ? tr(
                  "Open edge://gpu and look under “Video Acceleration Information” for a “Decode hevc main” (or “main 10”) row. It is missing without a GPU and driver that decode it, and over Remote Desktop or in a virtual machine.",
              )
            : tr(
                  "Open chrome://gpu and look under “Video Acceleration Information” for a “Decode hevc main” (or “main 10”) row. It is missing without a GPU and driver that decode it, and over Remote Desktop or in a virtual machine.",
              ),
        tr(
            "Update the graphics driver from its vendor, or through Windows Update optional updates.",
        ),
    ];
}

const lower = (codes: readonly string[]) =>
    new Set(codes.map((c) => c.toLowerCase()));
const videoLimits: Array<
    [string[], (device: string, format?: string) => string]
> = [
    [
        ["videocodecnotsupported"],
        (device, format) =>
            format
                ? tr(
                      "The server is converting this video because {device} can't play its video format ({format}).",
                      { device, format },
                  )
                : tr(
                      "The server is converting this video because {device} can't play its video format.",
                      { device },
                  ),
    ],
    [
        ["videorangetypenotsupported"],
        (device) =>
            tr(
                "The server is converting this video because {device} can't play its HDR format.",
                { device },
            ),
    ],
    [
        [
            "videoprofilenotsupported",
            "videolevelnotsupported",
            "videobitdepthnotsupported",
            "refframesnotsupported",
        ],
        (device) =>
            tr(
                "The server is converting this video because {device} can't play its video encoding.",
                { device },
            ),
    ],
    [
        ["videoresolutionnotsupported"],
        (device) =>
            tr(
                "The server is converting this video because {device} can't play its resolution.",
                { device },
            ),
    ],
    [
        ["videoframeratenotsupported"],
        (device) =>
            tr(
                "The server is converting this video because {device} can't play its frame rate.",
                { device },
            ),
    ],
    [
        ["interlacedvideonotsupported"],
        (device) =>
            tr(
                "The server is converting this video because {device} can't play its interlaced video.",
                { device },
            ),
    ],
    [
        ["anamorphicvideonotsupported"],
        (device) =>
            tr(
                "The server is converting this video because {device} can't play its non-square pixels.",
                { device },
            ),
    ],
    [
        ["videorotationnotsupported"],
        (device) =>
            tr(
                "The server is converting this video because {device} can't play its rotation.",
                { device },
            ),
    ],
];
const bitrateCodes = [
    "containerbitrateexceedslimit",
    "videobitratenotsupported",
    "audiobitratenotsupported",
];
const audioFormatCodes = [
    "audiocodecnotsupported",
    "audioprofilenotsupported",
    "audiosampleratenotsupported",
    "audiobitdepthnotsupported",
    "secondaryaudionotsupported",
];
/**
 * Reasons that only change the package: the server re-encodes a stream only when a reason
 * says that stream must change. Jellyfin 12 sends DirectPlayError whenever no direct-play
 * profile matched the file (an MKV on the web), with both streams copied.
 */
const repackageCodes = [
    "directplayerror",
    "containernotsupported",
    "videocodectagnotsupported",
];

/** What the viewer can act on, most useful first. */
export type ConversionKind =
    | "direct"
    | "remux"
    | "video"
    | "burn-in"
    | "bitrate"
    | "audio"
    | "audio-channels"
    | "unexplained";

export function conversionKind(
    method: unknown,
    url: unknown,
    codes: readonly string[],
    burnedIn: boolean,
): ConversionKind {
    if (method === "DirectPlay") return "direct";
    if (method === "DirectStream") return "remux";
    if (method !== "Transcode") return "unexplained";
    if (allCopy(url)) return "remux";
    const set = lower(codes);
    if (
        urlParameter(url, "VideoCodec") !== "copy" &&
        videoLimits.some(([c]) => c.some((code) => set.has(code)))
    )
        return "video";
    // Burning subtitles in always re-encodes the picture. Jellyfin often sends no
    // SubtitleCodecNotSupported for it (an image subtitle on the web), so the
    // subtitle's delivery method alone decides.
    if (burnedIn) return "burn-in";
    if (bitrateCodes.some((c) => set.has(c))) return "bitrate";
    if (audioFormatCodes.some((c) => set.has(c))) return "audio";
    if (set.has("audiochannelsnotsupported")) return "audio-channels";
    if (set.size && [...set].every((c) => repackageCodes.includes(c)))
        return "remux";
    return "unexplained";
}

/** PLAY-26 web: one plain sentence that opens Playback info. Uses "convert", never "transcode". */
export function conversionSummary(
    kind: ConversionKind,
    codes: readonly string[],
    options: {
        device?: string;
        videoFormat?: string;
        qualityMbps?: number;
        /** The stream URL, whose TranscodingMaxAudioChannels names the mix-down target. */
        url?: unknown;
    } = {},
) {
    const device = options.device ?? BROWSER_DEVICE;
    const doing = deviceDoing(device);
    const on = deviceFor(device);
    switch (kind) {
        case "direct":
            return capitalize(
                tr(
                    "{device} is playing the file directly, with no conversion.",
                    {
                        device: doing,
                    },
                ),
            );
        case "remux":
            return tr(
                "The server is repackaging this video for {device} without converting it, so the quality is unchanged.",
                { device: on },
            );
        case "video": {
            const set = lower(codes);
            const limit =
                videoLimits.find(([c]) => c.some((code) => set.has(code))) ??
                videoLimits[0];
            return limit[1](doing, options.videoFormat);
        }
        case "burn-in":
            return tr(
                "The server is converting this video to burn the selected subtitles into the picture.",
            );
        case "bitrate":
            return typeof options.qualityMbps === "number" &&
                Number.isFinite(options.qualityMbps) &&
                options.qualityMbps > 0
                ? tr(
                      "The server is converting this video to keep it under your {n} Mbps quality limit.",
                      { n: options.qualityMbps },
                  )
                : tr(
                      "The server is converting this video to keep it under a bitrate limit.",
                  );
        case "audio":
            return tr(
                "The server is converting this video's sound into a format {device} can play.",
                { device: doing },
            );
        case "audio-channels": {
            const channels = urlParameter(
                options.url,
                "TranscodingMaxAudioChannels",
            );
            if (channels === "1")
                return tr(
                    "The server is mixing this video's sound down to mono for {device}, and nothing needs fixing.",
                    { device: on },
                );
            if (channels === "2")
                return tr(
                    "The server is mixing this video's sound down to stereo for {device}, and nothing needs fixing.",
                    { device: on },
                );
            if (channels === "6" || channels === "8")
                return tr(
                    "The server is mixing this video's sound down to {layout} for {device}, and nothing needs fixing.",
                    { layout: channels === "6" ? "5.1" : "7.1", device: on },
                );
            return tr(
                "The server is mixing this video's sound down to fewer channels for {device}, and nothing needs fixing.",
                { device: on },
            );
        }
        case "unexplained":
            return tr(
                "The server is converting this video and did not say why.",
            );
    }
}
const capitalize = (text: string) =>
    text.charAt(0).toUpperCase() + text.slice(1);

export type BrowserFamily = "chrome" | "edge" | "firefox" | "safari" | "other";
/**
 * The browser, from Client Hints brands when the browser gives them (Edge lists
 * "Microsoft Edge"), else from the user agent string.
 */
export function browserFamily(
    userAgent: string,
    brands?: readonly string[],
): BrowserFamily {
    if (brands?.some((b) => b === "Microsoft Edge")) return "edge";
    if (/\bEdg(e|A|iOS)?\//.test(userAgent)) return "edge";
    if (/(iPhone|iPad|iPod)/.test(userAgent)) return "safari";
    if (/\b(Firefox|FxiOS)\//.test(userAgent)) return "firefox";
    if (/(Chrome|Chromium)\//.test(userAgent) && !/\bOPR\//.test(userAgent))
        return "chrome";
    if (/\bSafari\//.test(userAgent) && /\bVersion\//.test(userAgent))
        return "safari";
    return "other";
}
export type OsFamily = "windows" | "mac" | "other";
/** The operating system, from Client Hints platform when given, else the user agent. */
export function osFamily(userAgent: string, platform?: string): OsFamily {
    const text = platform || userAgent;
    if (/Windows/i.test(text)) return "windows";
    if (
        /(macOS|Macintosh|Mac OS X)/i.test(text) &&
        !/(iPhone|iPad|iPod)/.test(userAgent)
    )
        return "mac";
    return "other";
}

const appRemedy = () =>
    tr("Use a Pictureshow app on your TV, phone or computer.");
/** Plain remedies for the viewer, tailored to the browser; empty when nothing helps. */
export function conversionRemedies(
    kind: ConversionKind,
    browser: BrowserFamily,
    os: OsFamily = "other",
    /** Other audio tracks that play as they are (`playableOtherAudioTracks`). */
    audioTracks = 0,
): string[] {
    switch (kind) {
        case "video":
            switch (browser) {
                case "chrome":
                    return [
                        tr(
                            "Turn on “Use graphics acceleration when available” in Chrome's System settings, then relaunch Chrome.",
                        ),
                        // Edge's extra formats (HEVC through Windows) are a Windows fact; on a Mac, Safari is the better browser.
                        ...(os === "windows"
                            ? [
                                  tr(
                                      "Try Microsoft Edge, which plays more video formats on Windows.",
                                  ),
                              ]
                            : os === "mac"
                              ? [
                                    tr(
                                        "Try Safari, which plays more video formats on a Mac.",
                                    ),
                                ]
                              : []),
                        appRemedy(),
                    ];
                case "edge":
                    return [
                        tr(
                            "Turn on “Use graphics acceleration when available” in Edge's System and performance settings, then restart Edge.",
                        ),
                        appRemedy(),
                    ];
                case "firefox":
                    return [
                        tr(
                            "Open Pictureshow in Chrome or Edge, which play more video formats.",
                        ),
                        appRemedy(),
                    ];
                case "safari":
                    return [
                        tr(
                            "Update macOS or iOS; newer versions of Safari play more video formats.",
                        ),
                        appRemedy(),
                    ];
                default:
                    return [
                        tr(
                            "Open Pictureshow in Chrome, Edge or Safari, which play more video formats.",
                        ),
                        appRemedy(),
                    ];
            }
        default:
            return sharedRemedies(kind, audioTracks, BROWSER_DEVICE);
    }
}

/**
 * PLAY-26: how many of the source's other audio tracks the server would copy as they are.
 * The transcoding URL names the formats its stream carries (`AudioCodec`) and the track
 * being converted (`AudioStreamIndex`); a track in another format is converted too, so
 * advice to switch tracks needs a track in one of those formats. No list, no advice.
 */
export function playableOtherAudioTracks(
    source:
        { MediaStreams?: Array<Record<string, unknown>> } | null | undefined,
    url: unknown,
): number {
    const name = (codec: unknown) => {
        const c = typeof codec === "string" ? codec.trim().toLowerCase() : "";
        return c === "dca" ? "dts" : c;
    };
    const carried = new Set(
        (urlParameter(url, "AudioCodec") ?? "")
            .split(",")
            .map(name)
            .filter((c) => c && c !== "copy"),
    );
    const selected = Number(urlParameter(url, "AudioStreamIndex"));
    return (source?.MediaStreams ?? []).filter(
        (s) =>
            s.Type === "Audio" &&
            !(Number.isInteger(selected) && s.Index === selected) &&
            carried.has(name(s.Codec)),
    ).length;
}

/**
 * PLAY-26 remedies every platform shares. A video limit has none here: its fixes depend on
 * the platform (web adds browser steps). A remedy that names another track needs one that
 * plays without conversion (`playableOtherAudioTracks`).
 */
export function sharedRemedies(
    kind: ConversionKind,
    playableAudioTracks: number,
    device = CONVERSION_DEVICE,
): string[] {
    switch (kind) {
        case "burn-in":
            return [
                tr(
                    "Turn subtitles off, or choose a text subtitle track, so they don't need to be burned in.",
                ),
            ];
        case "bitrate":
            return [
                tr(
                    "Raise the limit under Settings › Playback › Quality to play the original.",
                ),
            ];
        case "audio":
            return playableAudioTracks >= 1
                ? [
                      // For translators: "Audio" is the button in the player that lists the sound tracks.
                      tr(
                          "Choose another audio track in Audio; one that {device} can play needs no conversion.",
                          { device: deviceDoing(device) },
                      ),
                  ]
                : [];
        default:
            return [];
    }
}

export type ConversionExplanation = {
    kind: ConversionKind;
    /** The Method row, from the same classification as the summary. */
    method: string;
    /** Heading over the server's reasons; undefined when nothing is converted. */
    heading?: string;
    summary: string;
    /** Shared remedies; a platform may add its own for a video limit. */
    remedies: string[];
};

/**
 * The Method row and reasons heading follow the kind, not the URL alone: a Transcode whose
 * reasons only call for repackaging is reported as a direct stream, matching the summary.
 */
export function explainedMethod(
    kind: ConversionKind,
    method: unknown,
    _url: unknown,
): { method: string; heading?: string } {
    if (kind === "direct") return { method: tr("Direct play") };
    if (kind === "remux")
        return {
            method: tr("Direct stream (repackaged)"),
            heading: tr("Why the server repackages"),
        };
    if (!["DirectPlay", "DirectStream", "Transcode"].includes(String(method)))
        return { method: tr("Not reported") };
    return { method: tr("Transcode"), heading: tr("Why the server converts") };
}

/** PLAY-26: what Playback info leads with, from the decision and the selected subtitle. */
export function conversionExplanation(
    decision: {
        method: unknown;
        url: unknown;
        reasons: readonly unknown[];
        source?: { MediaStreams?: Array<Record<string, unknown>> } | null;
    },
    subtitleIndex: unknown,
    device = CONVERSION_DEVICE,
    options: { qualityMbps?: number; videoFormat?: string } = {},
): ConversionExplanation {
    const codes = decision.reasons.filter(
        (r): r is string => typeof r === "string",
    );
    const kind = conversionKind(
        decision.method,
        decision.url,
        codes,
        isBurnedIn(decision.source, subtitleIndex),
    );
    const audioTracks = playableOtherAudioTracks(decision.source, decision.url);
    return {
        kind,
        ...explainedMethod(kind, decision.method, decision.url),
        summary: conversionSummary(kind, codes, {
            ...options,
            device,
            url: decision.url,
        }),
        remedies: sharedRemedies(kind, audioTracks, device),
    };
}

/** Vector form: kind, method, heading (when any), summary, then each shared remedy, one per line. */
export function conversionExplanationVector(input: unknown): string {
    const problem = conversionNoticeInputProblem(input, [
        "qualityMbps",
        "videoFormat",
    ]);
    if (problem)
        throw new Error(
            // Not shown: vector validation error.
            `Malformed conversion-explanation vector input: ${problem}`,
        );
    const i = input as Record<string, unknown> & {
        device: string;
        reasons: string[];
    };
    if (
        i.qualityMbps !== undefined &&
        !(Number.isInteger(i.qualityMbps) && (i.qualityMbps as number) > 0)
    )
        throw new Error(
            // Not shown: vector validation error.
            "Malformed conversion-explanation vector input: qualityMbps is not a positive integer",
        );
    if (i.videoFormat !== undefined && !nonEmptyString(i.videoFormat))
        throw new Error(
            // Not shown: vector validation error.
            "Malformed conversion-explanation vector input: videoFormat is not a non-empty string",
        );
    const e = conversionExplanation(
        {
            method: i.method,
            url: i.url,
            reasons: i.reasons,
            source: i.source as {
                MediaStreams?: Array<Record<string, unknown>>;
            },
        },
        i.subtitleIndex ?? -1,
        i.device,
        {
            qualityMbps: i.qualityMbps as number | undefined,
            videoFormat: i.videoFormat as string | undefined,
        },
    );
    return [
        e.kind,
        `method: ${e.method}`,
        ...(e.heading ? [`heading: ${e.heading}`] : []),
        e.summary,
        ...e.remedies,
    ].join("\n");
}

function playbackInfoBitrate(bits: number | null | undefined): string {
    if (bits == null || bits <= 0) return tr("Not reported");
    if (bits < 1_000) return tr("<1 kbps");
    if (bits < 1_000_000)
        return tr("{n} kbps", { n: Math.trunc(bits / 1_000) });
    return mbpsText(bits);
}

function playbackInfoCodecName(value?: string | null): string | null {
    return value && /^[A-Za-z0-9_.-]{1,32}$/.test(value)
        ? value.toUpperCase()
        : null;
}

export type PlaybackInfoReasonTuning = {
    subtitleBurnIn?: string;
    hdr?: string;
    dolbyVision?: string;
};

export function playbackInfoReason(
    code: string,
    options: {
        qualityMbps?: number | null;
        tuning?: PlaybackInfoReasonTuning;
        activeBitrate?: number | null;
        videoCodec?: string | null;
        audioCodec?: string | null;
    } = {},
): string {
    const normalized = code.toLowerCase();
    const { qualityMbps, tuning, activeBitrate, videoCodec, audioCodec } =
        options;
    if (normalized === "videocodecnotsupported" && videoCodec != null) {
        return tr(
            "This device cannot decode {codec}. The server converts the video. Try a version with a supported video codec.",
            { codec: videoCodec },
        );
    }
    if (normalized === "audiocodecnotsupported" && audioCodec != null) {
        return tr(
            "This device cannot decode {codec}. The server converts the audio. Choose a compatible audio track if available.",
            { codec: audioCodec },
        );
    }
    if (videoCodec != null) {
        switch (normalized) {
            case "videoprofilenotsupported":
                return tr(
                    "This device does not support the {codec} codec profile. The server converts the video.",
                    { codec: videoCodec },
                );
            case "videolevelnotsupported":
                return tr(
                    "{codec} exceeds the decoder's supported codec level. The server converts the video.",
                    { codec: videoCodec },
                );
            case "videocodectagnotsupported":
                return tr(
                    "This device does not recognize the {codec} codec tag. The server makes a compatible stream.",
                    { codec: videoCodec },
                );
            case "videobitdepthnotsupported":
                return tr(
                    "This device cannot decode {codec} at this bit depth. The server converts the video.",
                    { codec: videoCodec },
                );
        }
    }
    if (normalized === "audioprofilenotsupported" && audioCodec != null) {
        return tr(
            "This device does not support the {codec} codec profile. The server converts the audio. Choose another audio track if available.",
            { codec: audioCodec },
        );
    }
    if (
        normalized === "subtitlecodecnotsupported" &&
        tuning?.subtitleBurnIn === "Always"
    ) {
        return tr(
            "Your subtitle burn-in setting requires conversion of the video.",
        );
    }
    if (
        normalized === "videorangetypenotsupported" &&
        (tuning?.hdr === "Disable" || tuning?.dolbyVision === "Disable")
    ) {
        return tr(
            "HDR or Dolby Vision is disabled in Playback settings. The server converts the video.",
        );
    }
    if (
        (normalized === "containerbitrateexceedslimit" ||
            normalized === "videobitratenotsupported") &&
        activeBitrate != null &&
        activeBitrate > 0
    ) {
        return tr(
            "Quality is capped at {rate} for this viewing. The server lowers the bitrate.",
            { rate: playbackInfoBitrate(activeBitrate) },
        );
    }
    return transcodeReason(code, qualityMbps);
}

export type PlaybackInfoDecision = {
    method: string;
    source: {
        DefaultAudioStreamIndex?: number | null;
        MediaStreams?: Array<{
            Type?: string;
            Index?: number;
            Codec?: string | null;
            Profile?: string | null;
            Width?: number | null;
            Height?: number | null;
        }>;
    };
    transcodeReasons?: string[];
};

export function playbackInfoReasons(
    decision: PlaybackInfoDecision,
    options: {
        qualityMbps?: number | null;
        tuning?: PlaybackInfoReasonTuning;
        activeBitrate?: number | null;
        audioIndex?: number | null;
    } = {},
): string[] {
    if (decision.method !== "Transcode") return [];
    const streams = decision.source.MediaStreams ?? [];
    const video = streams.find((s) => s.Type === "Video");
    const targetAudio =
        options.audioIndex ?? decision.source.DefaultAudioStreamIndex;
    const audio = streams.find(
        (s) => s.Type === "Audio" && s.Index === targetAudio,
    );
    const baseVideo = playbackInfoCodecName(video?.Codec);
    const videoName =
        baseVideo === null
            ? null
            : video?.Profile && /^[A-Za-z0-9 ._-]{1,40}$/.test(video.Profile)
              ? `${baseVideo} ${video.Profile}`
              : baseVideo;
    const audioName = playbackInfoCodecName(audio?.Codec);
    const list = [
        ...new Set(
            (decision.transcodeReasons ?? []).map((code) =>
                playbackInfoReason(code, {
                    ...options,
                    videoCodec: videoName,
                    audioCodec: audioName,
                }),
            ),
        ),
    ];
    return list.length
        ? list
        : [tr("The server did not report why it is converting this stream.")];
}

export type ReceivedVideo = {
    width?: number | null;
    height?: number | null;
    codec?: string | null;
};

export function playbackInfoObservations(
    decision: PlaybackInfoDecision,
    received: ReceivedVideo,
    device = CONVERSION_DEVICE,
    receiverAudio = false,
): string[] {
    const out: string[] = [];
    const source = (decision.source.MediaStreams ?? []).find(
        (s) => s.Type === "Video",
    );
    const codes = new Set(
        (decision.transcodeReasons ?? []).map((c) => c.toLowerCase()),
    );
    if (
        source?.Width != null &&
        source.Height != null &&
        source.Width > 0 &&
        source.Height > 0 &&
        received.width != null &&
        received.height != null &&
        received.width > 0 &&
        received.height > 0 &&
        (source.Width !== received.width ||
            source.Height !== received.height) &&
        !codes.has("videoresolutionnotsupported")
    ) {
        out.push(
            tr(
                "Scaled from {before} to {after} during playback. The server did not report a resolution reason.",
                {
                    before: `${source.Width}×${source.Height}`,
                    after: `${received.width}×${received.height}`,
                },
            ),
        );
    }
    const before = playbackInfoCodecName(source?.Codec);
    const after = playbackInfoCodecName(received.codec);
    const canonical = (v: string) =>
        v === "AVC" || v === "AVC1"
            ? "H264"
            : v === "H265" || v === "HVC1" || v === "HEV1"
              ? "HEVC"
              : v;
    const codecReasons = [
        "videocodecnotsupported",
        "videoprofilenotsupported",
        "videolevelnotsupported",
        "videobitdepthnotsupported",
        "videocodectagnotsupported",
    ];
    if (
        before !== null &&
        after !== null &&
        canonical(before) !== canonical(after) &&
        !codecReasons.some((c) => codes.has(c))
    ) {
        out.push(
            tr(
                "Video changed from {before} to {after} during playback. The server did not report a codec reason.",
                { before, after },
            ),
        );
    }
    if (decision.method === "DirectPlay") {
        out.push(
            receiverAudio
                ? // For translators: "receiver" is the amplifier a TV sends its sound to.
                  tr(
                      "Video decoded by {device}. Audio sent to your receiver for decoding.",
                      { device: deviceBy(device) },
                  )
                : tr("Decoded by {device}.", { device: deviceBy(device) }),
        );
    }
    return out;
}
