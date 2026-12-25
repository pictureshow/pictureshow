/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
import type { Source, Stream } from "./index";
import { defaultStream } from "./parity";
import { tr } from "./words";

/**
 * PLAY-65: what a viewer picked for one title before playing it. The tracks are kept with a description of themselves,
 * because a server renumbers streams when a file is replaced or a subtitle is added, and an old number would then quietly
 * play something else.
 */
export type PlayChoice = {
    source: string;
    audio: number | null;
    /** -1 is Off, a real choice; null leaves it to the usual rules. */
    subtitle: number | null;
    audioTrack?: string;
    subtitleTrack?: string;
    /**
     * Which of the three the viewer changed; the others are kept only so that the page and the player agree. A choice
     * saved before this was written down says nothing about it, and then nothing counts as the viewer's.
     */
    picked?: PickedRows;
};
export type PickedRows = {
    version?: boolean;
    audio?: boolean;
    subtitle?: boolean;
};
export type VersionPlace = {
    PlaybackPositionTicks?: number;
    LastPlayedDate?: string;
};
type NamedSource = Source & { Name?: string };

const tracks = (source: Source, type: string) =>
    (source.MediaStreams ?? []).filter((s) => s.Type === type);
const signature = (s: Stream & { Channels?: number }) =>
    [
        s.Language?.toLowerCase() ?? "",
        s.Title ?? "",
        s.Codec?.toLowerCase() ?? "",
        s.Channels ?? 0,
        !!s.IsForced,
        !!s.IsHearingImpaired,
        !!s.IsExternal,
    ].join("|");

/** The versions a list can offer: one without an ID can't be asked for, and two with the same one are the same file. */
export const choosableVersions = (sources: Source[] = []) =>
    sources.filter(
        (s, i) => s.Id?.trim() && sources.findIndex((o) => o.Id === s.Id) === i,
    );

/** Something to choose: a second version, a second language or commentary, or any subtitles at all. */
export const playChoiceOffered = (sources: Source[]) =>
    sources.length > 1 ||
    sources.some(
        (s) =>
            tracks(s, "Audio").length > 1 || tracks(s, "Subtitle").length > 0,
    );

export function playChoiceOf(
    source: Source,
    audio: number | null,
    subtitle: number | null,
    picked?: PickedRows,
): PlayChoice {
    const spoken = tracks(source, "Audio").find((s) => s.Index === audio),
        shown = tracks(source, "Subtitle").find((s) => s.Index === subtitle);
    return {
        source: source.Id,
        audio: audio !== null && audio >= 0 ? audio : null,
        subtitle,
        ...(spoken && { audioTrack: signature(spoken) }),
        ...(shown && { subtitleTrack: signature(shown) }),
        ...(picked && { picked }),
    };
}
/** The same file and tracks, whoever chose them. */
export const playsTheSame = (a: PlayChoice, b?: PlayChoice) =>
    !!b &&
    a.source === b.source &&
    a.audio === b.audio &&
    a.subtitle === b.subtitle;

export const playChoiceOnAudio = (
    now: PlayChoice,
    source: Source,
    index: number,
) => playChoiceOf(source, index, now.subtitle, { ...now.picked, audio: true });
export const playChoiceOnSubtitle = (
    now: PlayChoice,
    source: Source,
    index: number,
) => playChoiceOf(source, now.audio, index, { ...now.picked, subtitle: true });

/** What plays when nothing was picked: the player's own rule for a freshly opened source. */
export const usualPlayChoice = (source: Source, language: string) =>
    playChoiceOf(
        source,
        defaultStream(
            source.MediaStreams ?? [],
            "Audio",
            source.DefaultAudioStreamIndex,
            language,
        ),
        defaultStream(
            source.MediaStreams ?? [],
            "Subtitle",
            source.DefaultSubtitleStreamIndex,
            language,
        ),
    );

function find(list: Stream[], index: number | null, track?: string) {
    if (index === null || track === undefined) return null;
    const same = list.filter((s) => signature(s) === track);
    return (
        (
            same.find((s) => s.Index === index) ??
            (same.length === 1 ? same[0] : undefined)
        )?.Index ?? null
    );
}

/**
 * The saved choice against the files the title has now. Null once its version is gone. A track found under another number
 * keeps the choice; one that is gone goes back to the usual rule for that kind of track only.
 */
export function resolvePlayChoice(saved: PlayChoice, sources: Source[]) {
    const source = sources.find((s) => s.Id === saved.source);
    if (!source) return null;
    const audio = find(tracks(source, "Audio"), saved.audio, saved.audioTrack),
        subtitle =
            saved.subtitle === -1
                ? -1
                : find(
                      tracks(source, "Subtitle"),
                      saved.subtitle,
                      saved.subtitleTrack,
                  );
    return playChoiceOf(source, audio, subtitle, {
        version: !!saved.picked?.version,
        audio: !!saved.picked?.audio && audio !== null,
        subtitle: !!saved.picked?.subtitle && subtitle !== null,
    });
}

/**
 * The same tracks on another version: the very same one if it's there, else one in the same language, else that version's
 * usual. Off stays off.
 */
export function playChoiceOnVersion(
    now: PlayChoice,
    from: Source,
    to: Source,
    language: string,
) {
    const usual = usualPlayChoice(to, language);
    const carried = (type: string, index: number | null, track?: string) => {
        const spoken = tracks(from, type)
                .find((s) => s.Index === index)
                ?.Language?.toLowerCase(),
            list = tracks(to, type);
        return (
            list.find((s) => signature(s) === track) ??
            (spoken?.trim()
                ? list.find((s) => s.Language?.toLowerCase() === spoken)
                : undefined)
        )?.Index;
    };
    const audio = carried("Audio", now.audio, now.audioTrack),
        subtitle =
            now.subtitle === -1
                ? -1
                : carried("Subtitle", now.subtitle, now.subtitleTrack);
    return playChoiceOf(to, audio ?? usual.audio, subtitle ?? usual.subtitle, {
        version: true,
        audio: !!now.picked?.audio && audio !== undefined,
        subtitle: !!now.picked?.subtitle && subtitle !== undefined,
    });
}

/**
 * Where the chosen version starts. A server that keeps a place for each version has the last word once this one has been
 * watched after the title itself; until then the film carries on from where the title was left.
 */
export function playChoicePosition(title: VersionPlace, version: VersionPlace) {
    const own = version.PlaybackPositionTicks ?? 0,
        newer =
            version.LastPlayedDate != null &&
            version.LastPlayedDate >= (title.LastPlayedDate ?? "");
    return newer || own > 0 ? own : (title.PlaybackPositionTicks ?? 0);
}

/**
 * Where a version other than the title's own file resumes. Without both places read there is nothing to compare, and the
 * one the page showed stands: the title's own could be another version's.
 */
export const playChoiceStart = (
    page: number,
    title?: VersionPlace | null,
    version?: VersionPlace | null,
) => (title && version ? playChoicePosition(title, version) : page);

function size(source: Source) {
    const video = tracks(source, "Video")[0],
        // A cropped or upright picture loses one side and keeps the other, so either names it.
        long = Math.max(video?.Width ?? 0, video?.Height ?? 0),
        short = Math.min(video?.Width ?? 0, video?.Height ?? 0);
    if (!long) return null;
    if (long >= 3200 || short >= 2000) return "4K";
    if (long >= 2200 || short >= 1300) return "1440p";
    if (long >= 1700 || short >= 1000) return "1080p";
    if (long >= 1100 || short >= 700) return "720p";
    return "SD";
}
/** "4K", "1080p". Two versions of the same size go by the names the server gives them. */
export function versionName(source: NamedSource, sources: NamedSource[]) {
    const own = size(source);
    return own && sources.filter((s) => size(s) === own).length <= 1
        ? own
        : source.Name?.trim() || own;
}

/** "4K · English · Subtitles off". A part that says nothing (no subtitles to turn off, a language nobody named) is left out. */
export function playChoiceLine(
    choice: PlayChoice,
    sources: NamedSource[],
    languageName: (language?: string | null) => string | null | undefined,
) {
    const source = sources.find((s) => s.Id === choice.source);
    if (!source) return "";
    const spoken = tracks(source, "Audio").find(
            (s) => s.Index === choice.audio,
        ),
        subtitles = tracks(source, "Subtitle"),
        shown = subtitles.find((s) => s.Index === choice.subtitle);
    let audio = spoken && languageName(spoken.Language);
    if (
        spoken &&
        [spoken.Title, spoken.DisplayTitle].some((t) =>
            /commentary/i.test(t ?? ""),
        )
    ) {
        if (audio) {
            // For translators: {language} is a language's name with a capital: "English commentary", "Commentary: English".
            const words = tr("{language} commentary", { language: audio });
            audio = words[0].toUpperCase() + words.slice(1);
        } else {
            // For translators: the makers talking over the film.
            audio = tr("Commentary");
        }
    }
    const named = shown && languageName(shown.Language);
    return [
        versionName(source, sources),
        audio,
        !subtitles.length
            ? null
            : !shown
              ? tr("Subtitles off")
              : named
                ? // For translators: {language} is a language's name with a capital: "English subtitles", "Subtitles: English".
                  tr("{language} subtitles", { language: named })
                : tr("Subtitles on"),
    ]
        .filter(Boolean)
        .join(" · ");
}
