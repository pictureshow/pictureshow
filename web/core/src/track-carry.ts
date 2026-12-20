/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
import type { Item, Source, Stream, Jellyfin, Page } from "./index";
import { languageKey, trackRoles } from "./track-language";
import { audioTrackIndex } from "./audio-track-selection";

type Rules = { mode: string; language: string };
export type ViewerConfiguration = {
    RememberAudioSelections?: boolean;
    RememberSubtitleSelections?: boolean;
    SubtitleMode?: string;
    SubtitleLanguagePreference?: string;
    AudioLanguagePreference?: string;
};
export type TrackChoice = {
    audio: number | null;
    subtitle: number | null;
    subtitleComputed: boolean;
};
export function carrySources(recent: Item[], targetId: string) {
    const found: Item[] = [];
    for (const item of recent) {
        if (!item.UserData?.LastPlayedDate?.trim()) continue;
        if (item.Id === targetId) break;
        if (item.MediaSources?.length) found.push(item);
    }
    return found;
}
function streams(source: Source, type: string) {
    return (source.MediaStreams ?? []).filter((s) => s.Type === type);
}
function intent(s: Stream) {
    const roles = trackRoles(s);
    return JSON.stringify([
        languageKey(s.Language),
        s.Type === "Subtitle" && roles.forced,
        s.Type === "Subtitle" && roles.sdh,
    ]);
}
function byPriority(a: number[], b: number[]) {
    for (let n = 0; n < a.length; n++) if (a[n] !== b[n]) return a[n] - b[n];
    return 0;
}
function match(
    old: Stream[],
    picked: Stream,
    target: Stream[],
    eligible: (s: Stream) => boolean = () => true,
) {
    const same = (a?: string, b?: string) =>
        !!a?.trim() && a.toLowerCase() === b?.toLowerCase();
    const priority = (s: Stream) => [
        +!same(s.Title, picked.Title),
        +!same(s.Codec, picked.Codec),
        +(s.Type === "Audio"
            ? s.Channels !== picked.Channels
            : !!s.IsExternal !== !!picked.IsExternal),
        +(target.indexOf(s) !== old.indexOf(picked)),
        s.Index,
    ];
    return (
        target
            .filter((s) => intent(s) === intent(picked) && eligible(s))
            .sort((a, b) => byPriority(priority(a), priority(b)))[0]?.Index ??
        null
    );
}
function surround(s: Stream) {
    return s.Channels == null ? null : s.Channels > 2;
}
function matchLayout(
    old: Stream[],
    picked: Stream,
    target: Stream[],
    current: Stream,
) {
    const wanted = intent(picked);
    if (intent(current) !== wanted) return null;
    const from = surround(current),
        to = surround(picked);
    if (from === null || to === null || from === to) return null;
    // A layout was a choice only if both were offered in this language.
    if (!old.some((s) => intent(s) === wanted && surround(s) === from))
        return null;
    return match(old, picked, target, (s) => surround(s) === to);
}
function subtitleDefault(
    target: Stream[],
    rules: Rules,
    audioLanguage?: string,
) {
    const preferred = languageKey(rules.language);
    const likes = (s: Stream) =>
        !preferred || languageKey(s.Language) === preferred;
    const undefinedLang = (s: Stream) =>
        !s.Language ||
        ["und", "unknown", "undetermined", "mul", "zxx"].includes(
            s.Language.toLowerCase(),
        );
    const rank = (s: Stream) => [
        +!s.IsExternal,
        +!s.IsDefault,
        +!(!s.IsForced && likes(s)),
        +!(s.IsForced && likes(s)),
        +!(s.IsForced && undefinedLang(s)),
        +!s.IsForced,
    ];
    const sorted = [...target].sort((a, b) => byPriority(rank(a), rank(b)));
    const forced = sorted
        .filter((s) => s.IsForced && (likes(s) || undefinedLang(s)))
        .sort((a, b) =>
            byPriority(
                [+!likes(a), +!undefinedLang(a)],
                [+!likes(b), +!undefinedLang(b)],
            ),
        )[0];
    switch (rules.mode) {
        case "None":
            return -1;
        case "Smart":
            return (
                (!preferred || audioLanguage !== preferred
                    ? sorted.find(likes)
                    : forced
                )?.Index ?? -1
            );
        case "Always":
            return (
                (sorted.find((s) => !s.IsForced && likes(s)) ?? forced)
                    ?.Index ?? -1
            );
        case "OnlyForced":
            return forced?.Index ?? -1;
        default:
            return (
                sorted.find((s) => s.IsExternal || s.IsDefault || s.IsForced)
                    ?.Index ?? -1
            );
    }
}
export function carryTracks(input: {
    sources: Source[];
    target: Source;
    targetAudio: number;
    targetSubtitle: number;
    rememberAudio: boolean;
    rememberSubtitles: boolean;
    subtitleRules?: Rules;
}): TrackChoice {
    const {
        sources,
        target,
        targetAudio,
        targetSubtitle,
        rememberAudio,
        rememberSubtitles,
        subtitleRules,
    } = input;
    const audios = streams(target, "Audio"),
        subtitles = streams(target, "Subtitle");
    const current = audios.find((s) => s.Index === targetAudio);
    let audio: number | null = null;
    if (rememberAudio)
        for (const source of sources) {
            const old = streams(source, "Audio"),
                picked = old.find(
                    (s) => s.Index === source.DefaultAudioStreamIndex,
                );
            if (!picked) continue;
            if (current) {
                audio = matchLayout(old, picked, audios, current);
                if (audio !== null) break;
            }
            if (new Set(old.map(intent)).size < 2) continue;
            if (current && intent(picked) === intent(current)) break;
            if (current && !old.some((s) => intent(s) === intent(current)))
                continue;
            if (languageKey(picked.Language))
                audio = match(old, picked, audios);
            break;
        }
    const audioLang = languageKey(
        audios.find((s) => s.Index === (audio ?? targetAudio))?.Language,
    );
    const languageChanged =
        audio !== null && audioLang !== languageKey(current?.Language);
    const baseline =
        languageChanged && subtitleRules
            ? subtitleDefault(subtitles, subtitleRules, audioLang)
            : targetSubtitle;
    const playing = subtitles.find((s) => s.Index === baseline);
    let agreed = false;
    if (rememberSubtitles)
        for (const source of sources) {
            const index = source.DefaultSubtitleStreamIndex,
                old = streams(source, "Subtitle");
            if (
                index == null ||
                languageKey(
                    streams(source, "Audio").find(
                        (s) => s.Index === source.DefaultAudioStreamIndex,
                    )?.Language,
                ) !== audioLang
            )
                continue;
            if (index < 0) {
                if (!old.length) continue;
                if (baseline >= 0)
                    return { audio, subtitle: -1, subtitleComputed: false };
                agreed = true;
                break;
            }
            const picked = old.find((s) => s.Index === index);
            if (!picked) continue;
            if (playing && intent(playing) === intent(picked)) {
                agreed = true;
                break;
            }
            const offered =
                playing && old.some((s) => intent(s) === intent(playing));
            if (playing && !offered && !(languageChanged && !subtitleRules))
                continue;
            if (!languageKey(picked.Language)) break;
            const found = match(old, picked, subtitles);
            if (found !== null)
                return { audio, subtitle: found, subtitleComputed: false };
            if (
                offered &&
                languageKey(playing.Language) === languageKey(picked.Language)
            )
                return { audio, subtitle: -1, subtitleComputed: false };
            break;
        }
    const changed =
        baseline !== targetSubtitle && (baseline >= 0 || targetSubtitle >= 0);
    return {
        audio,
        subtitle: changed ? baseline : null,
        subtitleComputed: changed && !agreed,
    };
}
export async function loadTrackHistory(client: Jellyfin, item: Item) {
    if (item.Type !== "Episode" || !item.SeriesId) return [];
    const page = await client.catalog<Page>(
        "Items?parentId=" +
            encodeURIComponent(item.SeriesId) +
            "&recursive=true&includeItemTypes=Episode&sortBy=DatePlayed&sortOrder=Descending&limit=10&fields=MediaSources&enableUserData=true&enableImages=false",
    );
    return carrySources(page.Items, item.Id).map((i) => i.MediaSources![0]);
}
export function chooseForViewer(
    sources: Source[],
    target: Source,
    config?: ViewerConfiguration,
) {
    return carryTracks({
        sources,
        target,
        targetAudio: audioTrackIndex(
            target.MediaStreams ?? [],
            undefined,
            target.DefaultAudioStreamIndex,
        ),
        targetSubtitle: target.DefaultSubtitleStreamIndex ?? -1,
        rememberAudio: config?.RememberAudioSelections !== false,
        rememberSubtitles: config?.RememberSubtitleSelections !== false,
        subtitleRules: config
            ? {
                  mode: config.SubtitleMode ?? "Default",
                  language: config.SubtitleLanguagePreference ?? "",
              }
            : undefined,
    });
}
