/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
import { languageKey, trackRoles } from "../core/src/track-language";
import { Words, tr, trn, type Stream } from "@pictureshow/core";

/**
 * PLAY-08 track labels: the shared policy of Kotlin core's TrackLabelPolicy.kt,
 * checked by the `track-labels` vectors. A track's language names it; without
 * one, its own title or the short format ("SRT", "PGS", "AAC stereo") does, and
 * a track number keeps same-looking tracks apart. The server's DisplayTitle is
 * never used: it repeats codec names and says "Undefined" for a missing
 * language.
 */
type LabelStream = Stream & {
    Title?: string;
    IsDefault?: boolean;
    IsForced?: boolean;
    IsHearingImpaired?: boolean;
    IsExternalUrl?: boolean;
};

// Exact generated names only; see spec/features/track-labels.md and shared vectors.
const muxerHandlerNames = new Set(
    // Not shown: exact generated muxer handler names, only compared with.
    `core media audio
core media video
core media text
core media subtitle
core media closed caption
core media metadata
datahandler
picturehandler
videohandler
soundhandler
closedcaptionhandler
subtitlehandler
hinthandler
timecodehandler
gopro met
cam meta
cam dbgi
gpac iso video handler
gpac iso auxiliary video handler
gpac iso picture sequence handler
gpac iso audio handler
gpac iso hint handler
gpac timed metadata handler
gpac mpeg-4 od handler
gpac mpeg-4 ocr handler
gpac mpeg-4 scene description handler
gpac mpeg-4 mpeg-7 handler
gpac mpeg-4 oci handler
gpac mpeg-4 ipmp handler
gpac mpeg-4 mpeg-j handler
gpac streaming text handler
gpac mpeg subtitle handler
gpac dims handler
gpac tmcd handler
gpac isomedia handler`.split("\n"),
);
const lavfIdentifier = /^lavf(?:[0-9]+\.[0-9]+\.[0-9]+)?$/;
function isMuxerHandlerName(title: string): boolean {
    const lower = title.toLowerCase();
    // RegExp's $ also accepts a final newline; compare the entire match for Kotlin parity.
    return (
        muxerHandlerNames.has(lower) ||
        lavfIdentifier.exec(lower)?.[0] === lower
    );
}

const bibliographic: Record<string, string> = {
    fre: "fr",
    ger: "de",
    chi: "zh",
    dut: "nl",
    gre: "el",
    cze: "cs",
    rum: "ro",
    slo: "sk",
    ice: "is",
    per: "fa",
    arm: "hy",
    baq: "eu",
    geo: "ka",
    mac: "mk",
    mao: "mi",
    may: "ms",
    alb: "sq",
    bur: "my",
    wel: "cy",
    tib: "bo",
};
const displayNames = new Map<string, Intl.DisplayNames>();
function languageInLocale(language: string, locale: string): string | undefined {
    const tag = language.replace(/_/g, "-");
    try {
        let names = displayNames.get(locale);
        if (!names) {
            names = new Intl.DisplayNames([locale], { type: "language" });
            displayNames.set(locale, names);
        }
        for (const candidate of [tag, bibliographic[tag.toLowerCase()]]) {
            if (!candidate) continue;
            const name = names.of(candidate);
            if (name && name.toLowerCase() !== candidate.toLowerCase())
                return name;
        }
    } catch {}
    return undefined;
}
function englishTrackLanguage(language?: string | null): string | undefined {
    if (!language || !language.trim() || language === "und") return undefined;
    return languageInLocale(language, Words.ENGLISH) ?? language;
}
export function trackLanguage(language?: string | null): string | undefined {
    if (!language || !language.trim() || language === "und") return undefined;
    const locale = Words.locale;
    const name = languageInLocale(language, locale);
    if (!name) return language;
    const first = Array.from(name)[0] ?? "";
    return Words.given(
        first.toLocaleUpperCase(locale) + name.slice(first.length),
    );
}

/** A whole phrase of `title`, case-insensitive, not preceded by "non-". */
export function trackMetadataNames(title: string, value: string): boolean {
    const lowerTitle = title.toLowerCase(),
        lowerValue = value.toLowerCase();
    const word = /[\p{L}\p{N}]/u;
    for (
        let at = lowerTitle.indexOf(lowerValue);
        at >= 0;
        at = lowerTitle.indexOf(lowerValue, at + 1)
    ) {
        const end = at + lowerValue.length;
        if (at > 0 && word.test(title[at - 1])) continue;
        if (end < title.length && word.test(title[end])) continue;
        if (/\bnon\p{Pd}$/iu.test(title.slice(0, at))) continue;
        return true;
    }
    return false;
}

function codecName(s: LabelStream): string {
    if (!s.Codec?.trim()) return "";
    switch (s.Codec.toLowerCase()) {
        case "eac3":
            return "E-AC-3";
        case "ac3":
            return "AC-3";
        case "truehd":
            return "TrueHD";
        case "dts":
            return "DTS";
        case "subrip":
        case "srt":
            return "SRT";
        case "hdmv_pgs_subtitle":
        case "pgssub":
        case "pgs":
            return "PGS";
        case "dvd_subtitle":
        case "dvdsub":
        case "vobsub":
            return "VobSub";
        case "mov_text":
            return "mov_text";
        case "opus":
            // Not shown: a name, the same in every language.
            return "Opus";
        default:
            return s.Codec.toUpperCase();
    }
}
function audioLayout(s: Stream) {
    if (s.Type !== "Audio") return "";
    const layout = s.ChannelLayout?.trim().toLowerCase() ?? "";
    if (["mono", "1.0"].includes(layout)) return "mono";
    if (["stereo", "2.0"].includes(layout)) return "stereo";
    // Not shown: see shownLayout.
    if (layout === "downmix") return "stereo downmix";
    if (
        /^(?:quad(?:\(side\))?|hexagonal|octagonal|cube|hexadecagonal|binaural)$/.test(
            layout,
        )
    )
        return layout;
    if (/^[1-9]\d*\.\d+(?:\([^()]+\))?$/.test(layout))
        return layout.split("(")[0];
    return s.Channels == null
        ? ""
        : ({ 1: "mono", 2: "stereo", 6: "5.1", 8: "7.1" }[s.Channels] ??
              // Not shown: see shownLayout.
              s.Channels + " channels");
}
function shownLayout(s: Stream, english: string): string {
    if (english === "mono")
        // For translators: sound with one channel, after a format's name: "AAC mono".
        return tr("mono");
    if (english === "stereo")
        // For translators: sound with two channels, after a format's name: "AAC stereo".
        return tr("stereo");
    if (english === "stereo downmix")
        // For translators: sound mixed down to two channels, after a format's name.
        return tr("stereo downmix");
    if (s.Channels != null && english === s.Channels + " channels")
        return trn(s.Channels, "{n} channel", "{n} channels");
    return english;
}
const formatNoise =
    /\b(?:\d+(?:\.\d+)?\s*(?:k?hz|kbps|kbs|kb\/s|kibs|kib\/s|mbps|mb\/s)|(?:16|24|32)[\s-]?bit|(?:dts|ddp?|aac)\+?[1257]\.[01]|dts(?:-hd)?\s+master\s+audio|dolby\s+(?:digital(?:\s+plus)?|atmos|truehd)|dts-hd(?:\s*ma)?|e-?ac-?3|ac-?3|ddp|dd\+?|dts|truehd|aac|flac|opus|mp[23]|l?pcm|vorbis|alac|subrip|srt|pgssub|pgs|hdmv_pgs_subtitle|vobsub|dvdsub|dvd_subtitle|mov_text|ass|ssa|webvtt|vtt|mono|stereo|surround|[1257]\.[01]|[1-8]ch|audio|subtitles?|track)\b/gi;
function redundant(title: string, words: string[]) {
    let rest = title;
    for (const word of words.filter(Boolean)) {
        const escaped = word.replace(/[.*+?^\${}()|[\]\\]/g, "\\$&");
        rest = rest.replace(
            new RegExp(
                "(?<![\\p{L}\\p{N}])(?<!\\bnon\\p{Pd})" +
                    escaped +
                    "(?![\\p{L}\\p{N}])",
                "giu",
            ),
            " ",
        );
    }
    return !rest
        .replace(formatNoise, " ")
        .replace(/[\s\-·•()\[\]{}/,:|+@]+/g, "");
}

export function playerTrackLabel(
    s: LabelStream,
    trackNumber?: number,
    showDefault = true,
) {
    const parts: string[] = [],
        language = trackLanguage(s.Language),
        englishLanguage = englishTrackLanguage(s.Language),
        codec = codecName(s),
        englishChannels = audioLayout(s),
        channels = shownLayout(s, englishChannels),
        fmt = codec ? (channels ? codec + " " + channels : codec) : "",
        englishFmt = codec
            ? englishChannels
                ? codec + " " + englishChannels
                : codec
            : "";
    const formats = [...new Set([fmt, englishFmt].filter(Boolean))];
    const title =
        s.Title?.trim() && !isMuxerHandlerName(s.Title) ? s.Title : undefined;
    const { forced, sdh, external } = trackRoles(s);
    const badges: [string, string, boolean][] = [
        [
            // Not shown: English word looked for in the server's title.
            "Default",
            // For translators: the track the file itself picks.
            tr("Default"),
            !!s.IsDefault,
        ],
        [
            // Not shown: English word looked for in the server's title.
            "Forced",
            // For translators: subtitles only for speech in a foreign language, shown even with subtitles off.
            tr("Forced"),
            forced,
        ],
        [
            "SDH",
            // For translators: subtitles for the deaf and hard of hearing. Keep SDH unless your language has its own short name.
            tr("SDH"),
            sdh,
        ],
        [
            // Not shown: English word looked for in the server's title.
            "External",
            // For translators: a subtitle or sound track in a file of its own beside the video.
            tr("External"),
            external,
        ],
    ];
    const descriptive =
        title &&
        (!language ||
            !redundant(title, [
                language,
                englishLanguage ?? "",
                s.Language ?? "",
                ...formats,
                ...badges
                    .filter((b) => b[2])
                    .flatMap((b) => [b[0], b[1]]),
            ]))
            ? title
            : undefined;
    if (language) parts.push(language);
    else if (title) parts.push(title);
    if (
        fmt &&
        (language ||
            !title ||
            !formats.some((f) => trackMetadataNames(title, f)))
    )
        parts.push(fmt);
    if (language && descriptive) parts.push(descriptive);
    if (s.Type !== "Subtitle") {
        if (!fmt)
            parts.push(
                [tr("Unknown format"), channels].filter(Boolean).join(" "),
            );
        if (!language && trackNumber != null)
            parts.push(tr("Track {n}", { n: trackNumber }));
    }
    for (const [english, shown, on] of badges)
        if (
            on &&
            (english !== "Default" || showDefault) &&
            !(
                descriptive &&
                (trackMetadataNames(descriptive, english) ||
                    trackMetadataNames(descriptive, shown))
            )
        )
            parts.push(shown);
    return (
        parts.join(" · ") ||
        (trackNumber != null
            ? tr("Track {n}", { n: trackNumber })
            : tr("Unknown format"))
    );
}

export function orderedTracks(
    streams: Stream[],
    preferredLanguages: string[] = [],
) {
    const preferred = preferredLanguages.map(languageKey).filter(Boolean);
    const priority = (s: Stream) => {
        const key = languageKey(s.Language);
        const idx = key ? preferred.indexOf(key) : -1;
        return idx >= 0 ? idx : preferred.length + (key ? 0 : 1);
    };
    const locale = Words.locale;
    return [...streams].sort(
        (a, b) =>
            priority(a) - priority(b) ||
            (trackLanguage(a.Language) ?? "").localeCompare(
                trackLanguage(b.Language) ?? "",
                locale,
            ),
    );
}

export function playerTrackLabels(streams: Stream[]): string[] {
    const list = streams as LabelStream[];
    const defaults = list.filter((s) => s.IsDefault).length;
    let labels = list.map((s, i) =>
        playerTrackLabel(s, i + 1, defaults === 1 && list.length > 1),
    );
    // Menu order only; repeat in case a server title already ends in a number.
    while (new Set(labels).size !== labels.length) {
        const seen = new Map<string, number>();
        for (const l of labels) seen.set(l, (seen.get(l) ?? 0) + 1);
        labels = labels.map((l, i) =>
            (seen.get(l) ?? 0) > 1
                ? `${l} · ` + tr("Track {n}", { n: i + 1 })
                : l,
        );
    }
    return labels;
}

export const emptyTrackMessage = (type: string, total: number) =>
    total
        ? null
        : type === "Audio"
          ? tr("This video has no audio tracks.")
          : tr("This video has no subtitles.");
