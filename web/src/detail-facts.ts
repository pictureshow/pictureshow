/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
import { listed, tr, trIn, trn, type Source, type Stream } from "@pictureshow/core";
import { defaultStream, captionIndex } from "@pictureshow/core/parity";
import { playerTrackLabels } from "./player-track-labels";
type MediaStream = Stream & {
    VideoRangeType?: string;
    AudioSpatialFormat?: string;
    ColorTransfer?: string;
    IsDefault?: boolean;
};
const codecs: Record<string, string> = {
    hevc: "HEVC",
    h265: "HEVC",
    "h.265": "HEVC",
    h264: "H.264",
    avc: "H.264",
    "h.264": "H.264",
    mpeg2video: "MPEG-2",
    mpeg2: "MPEG-2",
    mpeg4: "MPEG-4",
    vc1: "VC-1",
    msmpeg4v3: "DivX",
};
const ranges: Record<string, string> = {
    HDR10Plus: "HDR10+",
    SDR: "SDR",
    HLG: "HLG",
    HDR10: "HDR10",
};
function trackSummary(label: string, others: number) {
    return { label, others, text: label + (others ? ` (+${others})` : "") };
}
function compact(label: string) {
    const kept: string[] = [];
    const defaultBadge = tr("Default");
    const roleBadges = [tr("Forced"), tr("SDH"), tr("External")];
    const [before, after] = tr("Track {n}", { n: "\n" }).split("\n");
    for (const part of label.split(" · ")) {
        if (part === defaultBadge) continue;
        const key = part.toLowerCase().replace(/[^\p{L}\p{N}]/gu, "");
        const already = kept.some((old) => {
            const words = old.toLowerCase().match(/[\p{L}\p{N}]+/gu) ?? [];
            return words.some((_, a) =>
                words
                    .slice(a)
                    .some((_, b) => words.slice(a, a + b + 1).join("") === key),
            );
        });
        const numbered = part.startsWith(before) && part.endsWith(after);
        if (!already || roleBadges.includes(part) || numbered) kept.push(part);
    }
    return kept.join(" · ");
}
export function mediaFacts(
    source?: Source,
    language = "",
    captionLanguage?: string,
) {
    const streams: MediaStream[] = source?.MediaStreams ?? [];
    const video = streams.find((v) => v.Type === "Video" && !v.IsExternal);
    const audios = streams.filter((v) => v.Type === "Audio"),
        subs = streams.filter((v) => v.Type === "Subtitle");
    const ai =
        source?.DefaultAudioStreamIndex === -1
            ? (audios.find((v) => v.IsDefault) ?? audios[0])?.Index
            : defaultStream(
                  streams,
                  "Audio",
                  source?.DefaultAudioStreamIndex,
                  language,
              );
    const si =
        (source && captionLanguage
            ? captionIndex(source, captionLanguage)
            : null) ??
        defaultStream(
            streams,
            "Subtitle",
            source?.DefaultSubtitleStreamIndex,
            language,
        );
    const a = audios.findIndex((v) => v.Index === ai),
        s = subs.findIndex((v) => v.Index === si);
    const w = video?.Width ?? 0,
        h = video?.Height ?? 0,
        codec = video?.Codec?.trim().toLowerCase(),
        range = video?.VideoRangeType;
    const resolution =
        w >= 6400 || h >= 4000
            ? "8K"
            : w >= 3200 || h >= 2000
              ? "4K"
              : w >= 1800 || h >= 1000
                ? "1080p"
                : w >= 1200 || h >= 700
                  ? "720p"
                  : w > 0 || h > 0
                    ? "SD"
                    : null;
    const spatial = audios[a]?.AudioSpatialFormat ?? audios[a]?.Profile ?? "";
    // Dolby Vision outside its own rules is named by the picture under it.
    const look =
        range === "DOVIInvalid"
            ? ({ smpte2084: "HDR10", "arib-std-b67": "HLG" }[
                  video?.ColorTransfer?.toLowerCase() ?? ""
              ] ?? null)
            : range &&
              (/^DOVI(?:With(?:HDR10(?:Plus)?|HLG|SDR|EL(?:HDR10Plus)?))?$/.test(
                  range,
              )
                  ? "Dolby Vision"
                  : ranges[range]);
    const badges = [
        resolution,
        codec ? (codecs[codec] ?? codec.toUpperCase()) : null,
        look,
        /Dolby\s?Atmos/i.test(spatial)
            ? "Atmos"
            : /DTS:?X/i.test(spatial)
              ? "DTS:X"
              : null,
    ].filter((v): v is string => !!v);
    const audio =
        a < 0
            ? null
            : trackSummary(
                  compact(playerTrackLabels(audios)[a]),
                  audios.length - 1,
              );
    const subtitle = !subs.length
        ? null
        : s < 0
          ? trackSummary(trIn("subtitles", "Off"), subs.length)
          : trackSummary(compact(playerTrackLabels(subs)[s]), subs.length - 1);
    function spokenAudio(t: ReturnType<typeof trackSummary>) {
        const track = tr("Audio: {track}", {
            track: t.label.replaceAll(" · ", ", "),
        });
        return t.others
            ? track +
                  ", " +
                  trn(t.others, "{n} more audio track", "{n} more audio tracks")
            : track;
    }
    function spokenSubtitle(t: ReturnType<typeof trackSummary>) {
        if (s < 0)
            return trn(
                t.others,
                "Subtitles: off, {n} available",
                "Subtitles: off, {n} available",
            );
        const track = tr("Subtitles: {track}", {
            track: t.label.replaceAll(" · ", ", "),
        });
        return t.others
            ? track +
                  ", " +
                  trn(t.others, "{n} more subtitle", "{n} more subtitles")
            : track;
    }
    return {
        badges,
        audio,
        subtitle,
        spoken: [
            badges.join(", "),
            audio ? spokenAudio(audio) : null,
            subtitle ? spokenSubtitle(subtitle) : null,
        ]
            .filter(Boolean)
            .join(". "),
    };
}
/** Of a file's badges, what a viewer can see: its size, and its colours when they are more than usual. */
export const pictureFacts = (badges: string[]) =>
    badges.filter((b) =>
        /^(8K|4K|1080p|720p|SD|Dolby Vision|HDR10\+?|HLG)$/.test(b),
    );
export function creditsChoices(people: { Name: string; Type?: string }[]) {
    const names = (type: string) => [
        ...new Set(
            people
                .filter((p) => p.Type?.toLowerCase() === type)
                .map((p) => p.Name.trim())
                .filter(Boolean),
        ),
    ];
    const namesText = (a: string[]) =>
        a.length <= 2
            ? listed(a)
            : trn(
                  a.length - 2,
                  "{first}, {second} and {n} more",
                  "{first}, {second} and {n} more",
                  { first: a[0], second: a[1] },
              );
    const directors = names("director"),
        writers = names("writer");
    const directed = directors.length
        ? tr("Directed by {names}", { names: namesText(directors) })
        : null;
    const written = writers.length
        ? tr("Written by {names}", { names: namesText(writers) })
        : null;
    const full =
        directors.length &&
        directors.length === writers.length &&
        directors.every((v) => writers.includes(v))
            ? tr("Written and directed by {names}", {
                  names: namesText(directors),
              })
            : [directed, written].filter(Boolean).join(" · ");
    return [...new Set([full, directed].filter((v): v is string => !!v))];
}
export const tagline = (item: { Taglines?: string[] }) =>
    item.Taglines?.find((v) => v.trim())?.trim() ?? null;
