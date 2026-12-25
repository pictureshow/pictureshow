/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
import type { Stream } from "./index";
export type Culture = {
    DisplayName: string;
    TwoLetterISOLanguageName?: string;
    ThreeLetterISOLanguageName: string;
    ThreeLetterISOLanguageNames?: string[];
};
export type Candidate = {
    Id: string;
    Name?: string;
    ProviderName?: string;
    Format?: string;
    IsHashMatch?: boolean;
    MachineTranslated?: boolean;
    AiTranslated?: boolean;
    HearingImpaired?: boolean;
    Forced?: boolean;
    DownloadCount?: number;
    CommunityRating?: number;
    ThreeLetterISOLanguageName?: string;
};
export type Adopted = { audioIndex: number; subtitleIndex: number };
export function subtitleAccess(
    playable: boolean,
    admin?: boolean | null,
    manage?: boolean | null,
    fetchers?: unknown[] | null,
) {
    if (!playable) return "Unavailable";
    if (!admin && manage === false) return "NotAllowed";
    return fetchers?.length === 0 ? "NoProvider" : "Allowed";
}
export const subtitleFailure = (status: number | null) =>
    status === null
        ? "Unreachable"
        : [401, 403].includes(status)
          ? "NotAllowed"
          : "Failed";
const machine = (v: Candidate) => !!(v.MachineTranslated || v.AiTranslated);
export function rankedSubtitles(results: Candidate[]) {
    const seen = new Set<string>();
    return results
        .filter((result) => {
            if (!result.Id?.trim() || seen.has(result.Id)) return false;
            seen.add(result.Id);
            return true;
        })
        .sort(
            (a, b) =>
                +!!b.IsHashMatch - +!!a.IsHashMatch ||
                +machine(a) - +machine(b) ||
                (b.DownloadCount ?? 0) - (a.DownloadCount ?? 0) ||
                (b.CommunityRating ?? 0) - (a.CommunityRating ?? 0),
        );
}
export function subtitleFacts(r: Candidate) {
    return [
        r.IsHashMatch && "hash-match",
        r.HearingImpaired && "hearing-impaired",
        r.Forced && "forced",
        machine(r) && "machine-translated",
        r.Format?.trim() && "format:" + r.Format.trim().toUpperCase(),
        r.ProviderName?.trim() && "provider:" + r.ProviderName.trim(),
        (r.DownloadCount ?? 0) > 0 && "downloads:" + r.DownloadCount,
    ].filter((v): v is string => !!v);
}
export function subtitleTitle(r: Candidate) {
    return (
        r.Name?.trim() ||
        [r.ProviderName?.trim(), r.Format?.trim().toUpperCase()]
            .filter(Boolean)
            .join(" · ") ||
        r.Id
    );
}
export function searchCode(
    raw: string | undefined | null,
    cultures: Culture[],
) {
    const key = raw?.trim().toLowerCase().split(/[_-]/)[0];
    if (!key) return undefined;
    return (
        cultures
            .find((c) =>
                [
                    c.TwoLetterISOLanguageName,
                    c.ThreeLetterISOLanguageName,
                    ...(c.ThreeLetterISOLanguageNames ?? []),
                ].some((x) => x?.toLowerCase() === key),
            )
            ?.ThreeLetterISOLanguageName?.toLowerCase() ??
        (key.length === 3 ? key : undefined)
    );
}
export function initialLanguage(
    prefs: (string | undefined | null)[],
    cultures: Culture[],
) {
    return (
        [...prefs, "eng"]
            .map((p) => searchCode(p, cultures))
            .find(
                (p) =>
                    p &&
                    (!cultures.length ||
                        cultures.some(
                            (c) =>
                                c.ThreeLetterISOLanguageName?.toLowerCase() ===
                                p,
                        )),
            ) ?? "eng"
    );
}
const common =
    // Not shown: ISO 639-2 language codes.
    "eng spa fre ger por ita dut pol rus ara chi jpn kor tur swe heb".split(
        " ",
    );
export function languageChoices(first: string[], cultures: Culture[]) {
    const usable = new Map<string, Culture>();
    for (const c of cultures) {
        const key = c.ThreeLetterISOLanguageName?.trim().toLowerCase();
        if (key && c.DisplayName?.trim() && !usable.has(key))
            usable.set(key, c);
    }
    const ordered: Culture[] = [];
    for (const raw of [...first, ...common]) {
        const key = searchCode(raw, cultures) ?? "",
            c = usable.get(key);
        if (c) {
            ordered.push(c);
            usable.delete(key);
        }
    }
    return [
        ...ordered,
        ...[...usable.values()].sort((a, b) =>
            a.DisplayName.localeCompare(b.DisplayName),
        ),
    ];
}
const codec = (v?: string) =>
    ({ srt: "subrip", ssa: "ass", vtt: "webvtt" })[v?.toLowerCase() ?? ""] ??
    v?.toLowerCase();
const signature = (s: Stream) =>
    JSON.stringify([
        s.Type,
        codec(s.Codec),
        s.Language?.toLowerCase(),
        s.Title,
        !!s.IsForced,
        !!s.IsHearingImpaired,
    ]);
export function adoptSubtitle(
    before: Stream[],
    after: Stream[],
    selectedAudio: number,
    language?: string,
    format?: string,
): Adopted | null {
    const mapping = new Map<number, number>();
    const byIndex = (a: Stream, b: Stream) => a.Index - b.Index;
    for (const type of new Set(before.map((s) => s.Type))) {
        const old = before.filter((s) => s.Type === type).sort(byIndex),
            fresh = after.filter((s) => s.Type === type).sort(byIndex);
        const embedded = fresh.filter((s) => !s.IsExternal),
            external = fresh.filter((s) => s.IsExternal);
        old.filter((s) => !s.IsExternal).forEach((s, i) => {
            if (embedded[i]) mapping.set(s.Index, embedded[i].Index);
        });
        for (const s of old.filter((s) => s.IsExternal)) {
            const i = external.findIndex((n) => signature(n) === signature(s));
            if (i >= 0) mapping.set(s.Index, external.splice(i, 1)[0].Index);
        }
    }
    const accounted = new Set(mapping.values());
    const points = (s: Stream) =>
        2 * +(s.Language?.toLowerCase() === language?.toLowerCase()) +
        +(!!format && codec(s.Codec) === codec(format));
    const added = after
        .filter(
            (s) =>
                s.Type === "Subtitle" &&
                s.IsExternal &&
                !accounted.has(s.Index),
        )
        .sort((a, b) => points(b) - points(a) || byIndex(a, b))[0];
    return added
        ? {
              subtitleIndex: added.Index,
              audioIndex:
                  selectedAudio < 0
                      ? selectedAudio
                      : (mapping.get(selectedAudio) ?? -1),
          }
        : null;
}
