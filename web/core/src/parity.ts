import { searchRequest } from "./catalog-search";
/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
import {
    authorization,
    encode,
    resolve,
    sameOrigin,
    stripApiKey,
    networkOptions,
    ClientError,
} from "./index";

/** A container id or GUID standing in for a server name. */
const MACHINE_NAME =
    /^(?:[0-9a-f]{12}|[0-9a-f]{32}|[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12})$/;

/**
 * What an entry for this server is called, against the others listed with it. Jellyfin's name is free text and defaults to
 * the machine's hostname, so two entries can share it. The address then tells them apart. A server with no name, or named by a
 * container id or GUID, is its address.
 */
export function serverLabel(
    server: { id: string; name: string; url: string },
    all: { id: string; name: string; url: string }[],
): string {
    const name = server.name.trim();
    // A server left on its container's hostname is named like "3f9a1c0be472"; that id means nothing to a viewer.
    if (!name || MACHINE_NAME.test(name.toLowerCase())) return server.url;
    const distinct = new Map<string, { name: string }>();
    for (const s of all) {
        const key = s.id + " " + s.url;
        if (!distinct.has(key)) distinct.set(key, s);
    }
    const repeats =
        [...distinct.values()].filter(
            (s) => s.name.trim().toLowerCase() === name.toLowerCase(),
        ).length > 1;
    return repeats ? name + " · " + server.url : name;
}

/**
 * Which search results need their library named, because another result of the same kind shows the same card text: the
 * same title, year and (for episodes) series. Two copies of one film in two libraries are otherwise identical cards
 * (CAT-14a). People are never labelled with a library. Returned in input order.
 */
export function searchDuplicateLabels(
    items: {
        id: string;
        type?: string;
        name?: string;
        year?: number | null;
        seriesName?: string | null;
    }[],
): string[] {
    const norm = (s?: string | null) =>
        (s ?? "").trim().replace(/\s+/g, " ").toLowerCase();
    const key = (i: (typeof items)[number]) =>
        [i.type ?? "", norm(i.name), i.year ?? "", norm(i.seriesName)].join(
            "\u0000",
        );
    const counts = new Map<string, number>();
    for (const i of items)
        if (i.type !== "Person" && norm(i.name))
            counts.set(key(i), (counts.get(key(i)) ?? 0) + 1);
    return items.filter((i) => (counts.get(key(i)) ?? 0) > 1).map((i) => i.id);
}

export const BITRATES = [null, 120, 80, 40, 20, 10, 4, 3, 2, 1] as const;
export const SEGMENT_TYPES = [
    "Intro",
    "Outro",
    "Recap",
    "Preview",
    "Commercial",
] as const;
export type SegmentMode = "Ask" | "Automatic" | "Off";
export type SegmentModes = Record<string, SegmentMode>;
export type Segment = {
    Id: string;
    Type: string;
    StartTicks: number;
    EndTicks: number;
};
/** A segment as the timing rules read it; a player's copy may lack its Id. */
export type SegmentSpan = Omit<Segment, "Id"> & { Id?: string };
export type Settings = {
    bitrateMbps: number | null;
    passthrough: boolean;
    subtitleSize: string;
    subtitleBackground: string;
    segmentModes: SegmentModes;
    maxStreamingBitrate: number;
    passthroughEnabled: boolean;
};
export function validateBitrate(value: unknown) {
    return BITRATES.includes(value as any);
}
export function validateMaxStreamingBitrate(value: number): number {
    if (!Number.isFinite(value) || value <= 0)
        throw new RangeError("Bitrate must be positive.");
    return value;
}
export function decodeSettings(raw: any = {}): Settings {
    const bitrateMbps = validateBitrate(raw.bitrateMbps)
        ? raw.bitrateMbps
        : null;
    const passthrough =
        typeof raw.passthrough === "boolean" ? raw.passthrough : true;
    return {
        bitrateMbps,
        passthrough,
        subtitleSize: [
            "System",
            "Small",
            "Normal",
            "Large",
            "ExtraLarge",
        ].includes(raw.subtitleSize)
            ? raw.subtitleSize
            : "System",
        subtitleBackground: ["System", "None", "Shadow", "Box"].includes(
            raw.subtitleBackground,
        )
            ? raw.subtitleBackground
            : "System",
        segmentModes: Object.fromEntries(
            SEGMENT_TYPES.map((k) => [
                k,
                ["Ask", "Automatic", "Off"].includes(raw.segmentModes?.[k])
                    ? raw.segmentModes[k]
                    : "Ask",
            ]),
        ),
        maxStreamingBitrate:
            bitrateMbps == null ? 200000000 : bitrateMbps * 1000000,
        passthroughEnabled: passthrough,
    };
}
const languages: Record<string, string> = {
    en: "eng",
    es: "spa",
    fr: "fra",
    de: "deu",
    ja: "jpn",
    zh: "zho",
    ko: "kor",
    pt: "por",
    it: "ita",
    ru: "rus",
    ar: "ara",
    hi: "hin",
    sq: "sqi",
    hy: "hye",
    eu: "eus",
    my: "mya",
    cs: "ces",
    nl: "nld",
    ka: "kat",
    el: "ell",
    is: "isl",
    mk: "mkd",
    mi: "mri",
    ms: "msa",
    fa: "fas",
    ro: "ron",
    sk: "slk",
    bo: "bod",
    cy: "cym",
    alb: "sqi",
    arm: "hye",
    baq: "eus",
    bur: "mya",
    chi: "zho",
    cze: "ces",
    dut: "nld",
    fre: "fra",
    geo: "kat",
    ger: "deu",
    gre: "ell",
    ice: "isl",
    mac: "mkd",
    mao: "mri",
    may: "msa",
    per: "fas",
    rum: "ron",
    slo: "slk",
    tib: "bod",
    wel: "cym",
};
// ISO 639-1→639-2 terminology projection from java.util.Locale.getISOLanguages / getISO3Language,
// the same API as Android StreamDefaults. Bibliographic aliases apply only to captions.
const ISO_LANGUAGE: Record<string, string> = Object.fromEntries(
    "aa:aar ab:abk ae:ave af:afr ak:aka am:amh an:arg ar:ara as:asm av:ava ay:aym az:aze ba:bak be:bel bg:bul bh:bih bi:bis bm:bam bn:ben bo:bod br:bre bs:bos ca:cat ce:che ch:cha co:cos cr:cre cs:ces cu:chu cv:chv cy:cym da:dan de:deu dv:div dz:dzo ee:ewe el:ell en:eng eo:epo es:spa et:est eu:eus fa:fas ff:ful fi:fin fj:fij fo:fao fr:fra fy:fry ga:gle gd:gla gl:glg gn:grn gu:guj gv:glv ha:hau he:heb hi:hin ho:hmo hr:hrv ht:hat hu:hun hy:hye hz:her ia:ina id:ind ie:ile ig:ibo ii:iii ik:ipk in:ind io:ido is:isl it:ita iu:iku iw:heb ja:jpn ji:yid jv:jav ka:kat kg:kon ki:kik kj:kua kk:kaz kl:kal km:khm kn:kan ko:kor kr:kau ks:kas ku:kur kv:kom kw:cor ky:kir la:lat lb:ltz lg:lug li:lim ln:lin lo:lao lt:lit lu:lub lv:lav mg:mlg mh:mah mi:mri mk:mkd ml:mal mn:mon mo:mol mr:mar ms:msa mt:mlt my:mya na:nau nb:nob nd:nde ne:nep ng:ndo nl:nld nn:nno no:nor nr:nbl nv:nav ny:nya oc:oci oj:oji om:orm or:ori os:oss pa:pan pi:pli pl:pol ps:pus pt:por qu:que rm:roh rn:run ro:ron ru:rus rw:kin sa:san sc:srd sd:snd se:sme sg:sag si:sin sk:slk sl:slv sm:smo sn:sna so:som sq:sqi sr:srp ss:ssw st:sot su:sun sv:swe sw:swa ta:tam te:tel tg:tgk th:tha ti:tir tk:tuk tl:tgl tn:tsn to:ton tr:tur ts:tso tt:tat tw:twi ty:tah ug:uig uk:ukr ur:urd uz:uzb ve:ven vi:vie vo:vol wa:wln wo:wol xh:xho yi:yid yo:yor za:zha zh:zho zu:zul"
        .split(" ")
        .map((pair) => pair.split(":")),
);
export function languageKey(
    value: string | undefined | null,
    captionAliases = true,
): string | null {
    const key = (value ?? "")
        .trim()
        .toLowerCase()
        .replaceAll("_", "-")
        .split("-")[0];
    return !key || key === "und"
        ? null
        : (ISO_LANGUAGE[key] ??
              (captionAliases ? languages[key] : undefined) ??
              key);
}
export { audioTrackIndex } from "./audio-track-selection";

export function defaultStream(
    streams: any[],
    type: string,
    serverIndex?: number | null,
    preferredLanguage = "",
): number {
    if (type === "Subtitle") return serverIndex ?? -1;
    if (serverIndex != null && serverIndex >= 0) return serverIndex;
    const list = streams.filter((s) => s.Type === type),
        language = languageKey(preferredLanguage, false);
    return (
        (
            list.find((s) => s.IsDefault) ||
            list.find(
                (s) => language && languageKey(s.Language, false) === language,
            ) ||
            list[0]
        )?.Index ?? -1
    );
}
export function captionLanguage(
    enabled: boolean,
    configuration: any,
    tvLanguage: string,
): string | null {
    if (
        !enabled ||
        !configuration ||
        configuration.SubtitleMode?.toLowerCase() === "none"
    )
        return null;
    return configuration.SubtitleLanguagePreference?.trim()
        ? configuration.SubtitleLanguagePreference
        : tvLanguage;
}
const TEXT_CAPTION_CODECS = new Set([
    "subrip",
    "srt",
    "ass",
    "ssa",
    "webvtt",
    "vtt",
    "ttml",
    "mov_text",
    "tx3g",
    "text",
    "smi",
    "sami",
]);
export function captionIndex(
    source: any,
    preferredLanguage: string,
): number | null {
    const serverIndex = source.DefaultSubtitleStreamIndex;
    if (
        serverIndex === -1 ||
        (serverIndex >= 0 &&
            (source.MediaStreams ?? []).some(
                (stream: any) =>
                    stream.Type === "Subtitle" && stream.Index === serverIndex,
            ))
    )
        return serverIndex;
    const key = languageKey(preferredLanguage);
    if (!key) return null;
    return (
        (source.MediaStreams ?? [])
            .filter(
                (s: any) =>
                    s.Type === "Subtitle" && languageKey(s.Language) === key,
            )
            .sort(
                (a: any, b: any) =>
                    Number(!!a.IsForced) - Number(!!b.IsForced) ||
                    Number(!!b.IsHearingImpaired) -
                        Number(!!a.IsHearingImpaired) ||
                    Number(
                        !!b.IsTextSubtitleStream ||
                            TEXT_CAPTION_CODECS.has(b.Codec?.toLowerCase()),
                    ) -
                        Number(
                            !!a.IsTextSubtitleStream ||
                                TEXT_CAPTION_CODECS.has(a.Codec?.toLowerCase()),
                        ) ||
                    Number(!!b.IsDefault) - Number(!!a.IsDefault) ||
                    a.Index - b.Index,
            )[0]?.Index ?? null
    );
}
export function userConfiguration(
    fields: Record<string, unknown>,
    change?: { name: string; value: string } | null,
) {
    const updated = { ...fields };
    if (
        change &&
        [
            "AudioLanguagePreference",
            "SubtitleLanguagePreference",
            "SubtitleMode",
        ].includes(change.name)
    )
        updated[change.name] = change.value;
    return {
        audioLanguage: updated.AudioLanguagePreference ?? "",
        subtitleLanguage: updated.SubtitleLanguagePreference ?? "",
        subtitleMode: updated.SubtitleMode ?? "Default",
        fields: updated,
    };
}
export function endPosition(positionMs: number, durationMs: number) {
    const bounded = Math.max(
        0,
        durationMs > 0 ? Math.min(positionMs, durationMs) : positionMs,
    );
    return {
        bounded,
        completed:
            durationMs > 0 &&
            durationMs <= 86400000 &&
            durationMs - bounded >= 0 &&
            durationMs - bounded <= 1000
                ? durationMs
                : bounded,
    };
}
export function validSegment(s: SegmentSpan) {
    const start = s.StartTicks / 10000,
        end = s.EndTicks / 10000;
    return (
        SEGMENT_TYPES.includes(s.Type as any) &&
        Number.isFinite(start) &&
        Number.isFinite(end) &&
        start >= 0 &&
        end > start &&
        end <= 86400000 &&
        end - start <=
            (["Outro", "Commercial"].includes(s.Type) ? 1800000 : 600000)
    );
}
export function activeSegment(
    segments: Segment[],
    positionMs: number,
    modes: SegmentModes = {},
): Segment | null {
    return (
        segments
            .filter(
                (s) =>
                    validSegment(s) &&
                    modes[s.Type] !== "Off" &&
                    positionMs >= s.StartTicks / 10000 &&
                    positionMs < s.EndTicks / 10000,
            )
            .sort((a, b) => a.StartTicks - b.StartTicks)[0] ?? null
    );
}
export function gridVerticalMove(
    index: number,
    columns: number,
    count: number,
    down: boolean,
    loadingMore: boolean,
): number | null {
    if (columns <= 0 || index < 0 || index >= count) return null;
    if (!down) return index >= columns ? index - columns : null;
    const last = count - 1;
    if (index + columns <= last) return index + columns;
    if (loadingMore) return null;
    return Math.floor(last / columns) > Math.floor(index / columns)
        ? last
        : null;
}
export function nextCountdown(
    wallSeconds: number,
    creditsCountdown: boolean,
    mediaLeftMs: number,
    speed: number,
    autoPlay: boolean,
    ended: boolean,
    suspended: boolean,
): number | null {
    if (!autoPlay || (suspended && !ended)) return null;
    if (mediaLeftMs <= 0 || speed <= 0) return wallSeconds;
    const toEnd = Math.ceil(mediaLeftMs / speed / 1000);
    return creditsCountdown ? Math.min(wallSeconds, toEnd) : toEnd;
}
/**
 * PLAY-18: whether moving on to the next item completes the one being left.
 * Only from the next card's window (`triggerMs`) or after the physical end; an
 * earlier Next is an ordinary stop at the real position, and the server's own
 * resume rules decide whether it counts as played.
 */
export function nextAdvanceCompletes(
    positionMs: number,
    triggerMs: number | null,
    ended: boolean,
): boolean {
    return ended || (triggerMs !== null && positionMs >= triggerMs);
}
/** The most of an item a next card without credits may sit over: a tenth. */
export const NEXT_CARD_MAX_SHARE_PERCENT = 10;
/**
 * When the next card appears. With `earlyNext` (post-credits "Next episode") at
 * the credits, or for the last 10 s without them; without it (KeepScenes) for
 * the last 30 s, credits or not. Either lead without credits is capped at a
 * tenth of the item, so an 81 s clip gets 8.1 s of card, not 30.
 */
export function nextTrigger(
    durationMs: number,
    segments: SegmentSpan[],
    earlyNext = true,
): number | null {
    if (durationMs <= 0) return null;
    if (earlyNext) {
        const outro = segments
            .filter(
                (s) =>
                    s.Type === "Outro" &&
                    validSegment(s) &&
                    s.StartTicks / 10000 < durationMs,
            )
            .sort((a, b) => a.StartTicks - b.StartTicks)[0];
        if (outro) return outro.StartTicks / 10000;
    }
    const lead = Math.min(
        earlyNext ? 10000 : 30000,
        Math.floor((durationMs * NEXT_CARD_MAX_SHARE_PERCENT) / 100),
    );
    return durationMs - lead;
}
/**
 * PLAY-17: what the next card does at a moment. It comes with the credits,
 * without a countdown, wherever the server knows them, so going on needs no
 * waiting and a scene after them isn't lost. It is gone while the story goes on
 * between or after credits, and once put away; either way it is back with the
 * countdown. Two episodes in one file have credits in the middle too, and the
 * story goes on after those: only the last ones count.
 */
export function nextCard(
    positionMs: number,
    durationMs: number,
    segments: SegmentSpan[],
    earlyNext = true,
    putAway = false,
): "none" | "quiet" | "counting" {
    const counting = nextTrigger(durationMs, segments, earlyNext);
    if (counting === null) return "none";
    if (positionMs >= counting) return "counting";
    const credits = segments
        .filter(
            (s) =>
                s.Type === "Outro" &&
                validSegment(s) &&
                s.StartTicks / 10000 < durationMs,
        )
        .sort((a, b) => b.StartTicks - a.StartTicks)[0];
    return !putAway &&
        credits &&
        positionMs >= credits.StartTicks / 10000 &&
        positionMs < credits.EndTicks / 10000
        ? "quiet"
        : "none";
}
/**
 * PLAY-18: whether going on to the next title at this moment completes this
 * one: exactly while its card is due, put away or not, or after the physical
 * end. A scene after the credits is an ordinary stop with its place.
 */
export function nextCompletes(
    positionMs: number,
    durationMs: number,
    segments: SegmentSpan[],
    earlyNext = true,
    ended = false,
): boolean {
    return (
        ended ||
        nextCard(positionMs, durationMs, segments, earlyNext) !== "none"
    );
}
/**
 * The next card's summary line, or null. Importers leave ids in overviews
 * ("vid:v0f044gc0000cuf107fog65gu7mvlelg", alone or before the real summary):
 * every id-like word is left out, and the whole line when no letter is left.
 * Real words with digits stay ("COVID-19", "S01E02", "Blade Runner 2049").
 */
export function nextCardOverview(
    overview: string | null | undefined,
): string | null {
    const words = overview
        ?.trim()
        .split(/\s+/)
        .filter((w) => w !== "");
    if (!words) return null;
    const text = trimChars(
        words.filter((w) => !isOverviewId(w)).join(" "),
        OVERVIEW_EDGE_MARKS,
        true,
    );
    return /\p{L}/u.test(text) ? text : null;
}

const OVERVIEW_EDGE_MARKS = "-–—|·•:;,";
const OVERVIEW_KEYED_ID = /^[A-Za-z][A-Za-z0-9+.-]*:\S*\d\S*$/;
const OVERVIEW_LONG_TOKEN = /^[A-Za-z0-9_-]{16,}$/;

function trimChars(text: string, chars: string, whitespace = false): string {
    const strip = (c: string) =>
        chars.includes(c) || (whitespace && /\s/.test(c));
    const cs = Array.from(text);
    let a = 0,
        b = cs.length;
    while (a < b && strip(cs[a])) a++;
    while (b > a && strip(cs[b - 1])) b--;
    return cs.slice(a, b).join("");
}

/**
 * An id, not a word: a colon-prefixed key with a digit after it, or a token of
 * 16+ letters, digits, `-` and `_` mixing letters and digits with digits a
 * quarter or more of it. Brackets and trailing punctuation don't count.
 */
export function isOverviewId(word: string): boolean {
    const core = trimChars(word, "()[]{}\"'<>,.;!?");
    if (core === "") return false;
    if (OVERVIEW_KEYED_ID.test(core)) return true;
    if (!OVERVIEW_LONG_TOKEN.test(core)) return false;
    const digits = (core.match(/\p{Nd}/gu) ?? []).length;
    const letters = (core.match(/\p{L}/gu) ?? []).length;
    return letters > 0 && digits > 0 && digits * 4 >= digits + letters;
}
export function nextAdjacency(item: any, items: any[]): any | null {
    if (item.Type !== "Episode" || !item.SeriesId?.trim()) return null;
    const index = items.findIndex((s) => s.Id === item.Id);
    if (index < 0) return null;
    const next = items[index + 1];
    return next?.Type === "Episode" && next.Id !== item.Id ? next : null;
}

function queryUrl(
    server: string,
    path: string,
    query: Record<string, unknown> = {},
) {
    const u = new URL(resolve(server, path));
    for (const [k, v] of Object.entries(query))
        if (v != null) u.searchParams.append(k, String(v));
    return u.href;
}
/**
 * ACCESS-01: public image GET cannot authorize the children in a dynamic container collage.
 * Jellyfin's CollectionImageProvider builds an unfiltered child collage only for locked BoxSets
 * (LockData === true), never for unlocked ones (LockData === false), so a BoxSet shows its artwork
 * only when the server explicitly reports LockData === false (locked or missing fails closed).
 */
export function artworkWithheld(item: {
    Type?: string;
    CollectionType?: string | null;
    LockData?: boolean | null;
}): boolean {
    return (
        [
            "CollectionFolder",
            "UserView",
            "Folder",
            "Playlist",
            "Genre",
            "MusicGenre",
            "Studio",
        ].includes(item.Type ?? "") ||
        (item.Type === "BoxSet" && item.LockData !== false) ||
        (typeof item.CollectionType === "string" &&
            item.CollectionType.trim() !== "")
    );
}
export function includesBoxSet(includeItemTypes?: string | null): boolean {
    return (includeItemTypes ?? "")
        .split(",")
        .some((part) => part.trim().toLowerCase() === "boxset");
}
export function imageUrl(
    server: string,
    item: any,
    width: number,
    height?: number | null,
    wide = false,
): string | null {
    if (artworkWithheld(item)) return null;
    const own = (type: string) =>
        item.ImageTags?.[type]?.trim()
            ? { id: item.Id, type, tag: item.ImageTags[type] }
            : null;
    const backdrop = () =>
        item.BackdropImageTags?.[0]?.trim()
            ? { id: item.Id, type: "Backdrop", tag: item.BackdropImageTags[0] }
            : item.ParentBackdropItemId &&
                item.ParentBackdropImageTags?.[0]?.trim()
              ? {
                    id: item.ParentBackdropItemId,
                    type: "Backdrop",
                    tag: item.ParentBackdropImageTags[0],
                }
              : null;
    const parentThumb = () =>
        item.ParentThumbItemId && item.ParentThumbImageTag?.trim()
            ? {
                  id: item.ParentThumbItemId,
                  type: "Thumb",
                  tag: item.ParentThumbImageTag,
              }
            : null;
    const image =
        wide || item.Type === "Episode"
            ? own("Thumb") ||
              (item.Type === "Episode" ? own("Primary") : null) ||
              backdrop() ||
              parentThumb() ||
              own("Primary")
            : own("Primary") ||
              (item.AlbumId?.trim() && item.AlbumPrimaryImageTag?.trim()
                  ? {
                        id: item.AlbumId,
                        type: "Primary",
                        tag: item.AlbumPrimaryImageTag,
                    }
                  : null) ||
              (item.SeriesId && item.SeriesPrimaryImageTag?.trim()
                  ? {
                        id: item.SeriesId,
                        type: "Primary",
                        tag: item.SeriesPrimaryImageTag,
                    }
                  : null) ||
              backdrop() ||
              own("Thumb");
    return image
        ? queryUrl(server, `Items/${encode(image.id)}/Images/${image.type}`, {
              tag: image.tag,
              maxWidth: Math.max(1, width),
              maxHeight: height == null ? null : Math.max(1, height),
              quality: 85,
          })
        : null;
}
export const chapterImageUrl = (
    server: string,
    itemId: string,
    index: number,
    tag: string,
) =>
    queryUrl(server, `Items/${encode(itemId)}/Images/Chapter/${index}`, {
        tag,
        maxWidth: 320,
    });
export const trickplaySheetUrl = (
    server: string,
    itemId: string,
    mediaSourceId: string,
    width: number,
    sheet: number,
) =>
    queryUrl(
        server,
        `Videos/${encode(itemId)}/Trickplay/${width}/${sheet}.jpg`,
        { mediaSourceId },
    );
export type ParityContext = {
    server: { url: string };
    identity: { deviceId: string; deviceName: string; version: string };
    account: { userId: string; token: string; deviceId?: string | null };
};
export function contextAuthorization(c: ParityContext) {
    return authorization(
        c.account.deviceId ?? c.identity.deviceId,
        c.account.token,
        c.identity.deviceName,
        c.identity.version,
    );
}
export type ProtocolDecision = {
    itemId: string;
    source: any;
    method: string;
    url: string;
    headers: Record<string, string>;
    playSessionId: string | null;
    transcodeReasons: string[];
};
export function protocolDecision(
    context: ParityContext,
    itemId: string,
    response: any,
    mediaSourceId?: string | null,
): ProtocolDecision | { unplayable: string } {
    if (response.ErrorCode != null) return { unplayable: "SERVER_REFUSED" };
    let sources = response.MediaSources ?? [];
    if (mediaSourceId != null) {
        sources = sources.filter((s: any) => s.Id === mediaSourceId);
        if (!sources.length) return { unplayable: "SOURCE_NOT_FOUND" };
    }
    const source = sources.find(
        (s: any) =>
            s.SupportsDirectPlay ||
            s.SupportsDirectStream ||
            s.TranscodingUrl?.trim(),
    );
    if (!source) return { unplayable: "NO_COMPATIBLE_SOURCE" };
    const method = source.SupportsDirectPlay
            ? "DirectPlay"
            : source.SupportsDirectStream
              ? "DirectStream"
              : "Transcode",
        session = response.PlaySessionId ?? null;
    let url: string;
    if (method !== "Transcode") {
        const q = [
            ["static", "true"],
            ...(source.Id != null ? [["mediaSourceId", source.Id]] : []),
            ...(session != null ? [["playSessionId", session]] : []),
            ...(source.ETag != null ? [["tag", source.ETag]] : []),
        ];
        url = resolve(
            context.server.url,
            `Videos/${encode(itemId)}/stream?` +
                q.map(([k, v]) => k + "=" + encode(v)).join("&"),
        );
    } else
        url = resolve(context.server.url, stripApiKey(source.TranscodingUrl));
    if (!sameOrigin(context.server.url, url))
        return { unplayable: "UNSAFE_STREAM_URL" };
    const headers: Record<string, string> = {};
    for (const [k, v] of Object.entries(source.RequiredHttpHeaders ?? {}))
        if (
            v != null &&
            ![
                "authorization",
                "apikey",
                "api_key",
                "x-emby-token",
                "x-mediabrowser-token",
            ].includes(k.toLowerCase())
        )
            headers[k] = String(v);
    headers.Authorization = contextAuthorization(context);
    const reasons =
        method === "Transcode"
            ? (parameter(new URL(url), "TranscodeReasons") ?? "")
                  .split(",")
                  .map((s) => s.trim())
                  .filter(Boolean)
            : [];
    return {
        itemId,
        source,
        method,
        url,
        headers,
        playSessionId: session,
        transcodeReasons: reasons,
    };
}
export function decisionProjection(
    d: ProtocolDecision | { unplayable: string },
) {
    return "unplayable" in d
        ? d
        : {
              method: d.method,
              mediaSourceId: d.source.Id ?? null,
              url: d.url,
              headers: d.headers,
              playSessionId: d.playSessionId,
              transcodeReasons: d.transcodeReasons,
          };
}
function parameter(u: URL, name: string): string | null {
    return (
        [...u.searchParams.entries()].find(
            ([k]) => k.toLowerCase() === name.toLowerCase(),
        )?.[1] ?? null
    );
}
function removeParameters(u: URL, names: string[]) {
    for (const k of [...u.searchParams.keys()])
        if (names.some((n) => n.toLowerCase() === k.toLowerCase()))
            u.searchParams.delete(k);
}
export function seekRequired(d: ProtocolDecision) {
    const s = d.source;
    if (
        d.method !== "Transcode" ||
        s.IsInfiniteStream ||
        s.LiveStreamId != null ||
        !(s.RunTimeTicks > 0) ||
        s.TranscodingSubProtocol?.toLowerCase() !== "hls" ||
        s.TranscodingContainer?.toLowerCase() !== "ts"
    )
        return false;
    try {
        const u = new URL(d.url);
        if (
            !u.pathname.toLowerCase().endsWith("/master.m3u8") ||
            parameter(u, "VideoCodec")?.toLowerCase() === "copy"
        )
            return false;
        const video = (s.MediaStreams ?? []).find(
                (x: any) => x.Type === "Video",
            ),
            rate = video?.RealFrameRate ?? video?.AverageFrameRate,
            cap = Number(
                parameter(u, "Framerate") ?? parameter(u, "MaxFramerate"),
            );
        return (
            Number.isFinite(rate) &&
            Number.isFinite(cap) &&
            rate > 30 &&
            cap > 0 &&
            cap + 0.001 < rate
        );
    } catch {
        return false;
    }
}
export function seekStart(d: ProtocolDecision, targetMs: number) {
    return Math.max(
        0,
        Math.min(
            targetMs,
            Math.max(
                0,
                Math.trunc((d.source.RunTimeTicks ?? 0) / 10000) - 5000,
            ),
        ),
    );
}
export function audioEncodes(d: ProtocolDecision) {
    try {
        const u = new URL(d.url),
            streams = (d.source.MediaStreams ?? []).filter(
                (s: any) => s.Type === "Audio",
            ),
            raw = parameter(u, "AudioStreamIndex"),
            index =
                raw != null && /^-?\d+$/.test(raw)
                    ? Number(raw)
                    : d.source.DefaultAudioStreamIndex;
        if (!streams.length || index === -1) return true;
        const audio =
            index != null
                ? streams.find((s: any) => s.Index === index)
                : streams[0];
        if (!audio) return false;
        const targets = parameter(u, "AudioCodec")
            ?.split(",")
            .map((s) => s.trim().toLowerCase());
        if (targets?.includes("copy")) return false;
        if (
            parameter(u, "AllowAudioStreamCopy")?.toLowerCase() === "false" ||
            parameter(u, "EnableAutoStreamCopy")?.toLowerCase() === "false" ||
            d.transcodeReasons.includes("AudioChannelsNotSupported")
        )
            return true;
        const codec = audio.Codec?.trim().toLowerCase();
        if (!codec || !targets?.length || targets.some((s) => !s)) return false;
        if (!targets.includes(codec)) return true;
        if (audio.Channels == null) return false;
        const limit = [
            codec + "-audiochannels",
            "MaxAudioChannels",
            "AudioChannels",
            "TranscodingMaxAudioChannels",
        ]
            .map((n) => parameter(u, n))
            .find((v) => v != null && /^-?\d+$/.test(v));
        return limit != null && audio.Channels > Number(limit);
    } catch {
        return false;
    }
}
export function seekUrl(d: ProtocolDecision, startMs: number) {
    const u = new URL(stripApiKey(d.url)),
        subtitle = parameter(u, "SubtitleMethod") ?? "External",
        encodes = audioEncodes(d);
    u.pathname =
        u.pathname.slice(0, u.pathname.lastIndexOf("/")) + "/stream.ts";
    removeParameters(u, [
        "StartTimeTicks",
        "Static",
        "CopyTimestamps",
        "SubtitleMethod",
        ...(encodes ? ["AllowAudioStreamCopy"] : []),
    ]);
    u.searchParams.append(
        "StartTimeTicks",
        String(Math.max(startMs, 0) * 10000),
    );
    u.searchParams.append("Static", "false");
    u.searchParams.append("CopyTimestamps", "false");
    if (encodes) u.searchParams.append("AllowAudioStreamCopy", "false");
    u.searchParams.append("SubtitleMethod", subtitle);
    return u.href;
}
export function preserveVideo(
    d: ProtocolDecision,
    subtitleIndex?: number | null,
): ProtocolDecision | { unplayable: string } {
    if (d.method !== "Transcode") return d;
    const selected = subtitleIndex ?? d.source.DefaultSubtitleStreamIndex ?? -1,
        u = new URL(d.url);
    if (
        selected >= 0 &&
        ((d.source.MediaStreams ?? []).some(
            (s: any) =>
                s.Type === "Subtitle" &&
                s.Index === selected &&
                s.DeliveryMethod === "Encode",
        ) ||
            [...u.searchParams.entries()].some(
                ([k, v]) =>
                    k.toLowerCase() === "subtitlemethod" &&
                    v.toLowerCase() === "encode",
            ))
    )
        return { unplayable: "NO_COMPATIBLE_SOURCE" };
    removeParameters(u, ["VideoCodec", "AllowVideoStreamCopy"]);
    u.searchParams.append("VideoCodec", "copy");
    u.searchParams.append("AllowVideoStreamCopy", "true");
    return { ...d, url: u.href };
}
export function urlProjection(value: string) {
    const u = new URL(value);
    return {
        scheme: u.protocol.slice(0, -1),
        host: u.hostname,
        port: Number(u.port) || (u.protocol === "https:" ? 443 : 80),
        path: u.pathname,
        query: Object.fromEntries(
            [...new Set(u.searchParams.keys())].map((k) => [
                k,
                u.searchParams.getAll(k),
            ]),
        ),
    };
}
export function playbackRequest(
    userId: string,
    deviceProfile: any,
    options: any = {},
    maxStreamingBitrate = 200000000,
) {
    return {
        UserId: userId,
        DeviceProfile: deviceProfile,
        MaxStreamingBitrate: maxStreamingBitrate,
        StartTimeTicks: (options.startMs ?? 0) * 10000,
        ...(options.mediaSourceId != null
            ? { MediaSourceId: options.mediaSourceId }
            : {}),
        ...(options.audioStreamIndex != null
            ? { AudioStreamIndex: options.audioStreamIndex }
            : {}),
        ...(options.subtitleStreamIndex != null
            ? { SubtitleStreamIndex: options.subtitleStreamIndex }
            : {}),
        EnableDirectPlay: options.enableDirectPlay ?? true,
        EnableDirectStream: options.enableDirectStream ?? true,
        EnableTranscoding: true,
        AutoOpenLiveStream: false,
        AlwaysBurnInSubtitleWhenTranscoding: false,
        AllowVideoStreamCopy: options.allowVideoStreamCopy ?? true,
        AllowAudioStreamCopy: options.allowAudioStreamCopy ?? true,
    };
}

const CARD_FIELDS =
        "Overview,Genres,PrimaryImageAspectRatio,ChildCount,RecursiveItemCount,MediaSourceCount",
    RESUME_CARD_FIELDS = `${CARD_FIELDS},Trickplay`,
    SEARCH_FIELDS =
        "PrimaryImageAspectRatio,ProductionYear,Overview,Genres,ChildCount,RecursiveItemCount,MediaSourceCount";
export class ParityCatalogClient {
    constructor(
        public context: ParityContext,
        private transport: typeof fetch = fetch,
    ) {}
    async request(
        path: string,
        query: Record<string, unknown> = {},
        method = "GET",
        body?: unknown,
        includeUser = true,
    ): Promise<any> {
        const url = queryUrl(this.context.server.url, path, {
            ...(includeUser ? { userId: this.context.account.userId } : {}),
            ...query,
        });
        if (!sameOrigin(this.context.server.url, url))
            throw new ClientError(
                "UNSAFE_STREAM_URL",
                "The request is outside this server.",
            );
        let r: Response;
        try {
            r = await this.transport(url, {
                ...networkOptions(url),
                method,
                headers: {
                    Authorization: contextAuthorization(this.context),
                    ...(body != null
                        ? { "Content-Type": "application/json" }
                        : {}),
                },
                ...(body != null ? { body: JSON.stringify(body) } : {}),
                signal: AbortSignal.timeout(30000),
            });
        } catch {
            throw new ClientError(
                "NETWORK",
                "Could not reach the server. Check your connection and try again.",
            );
        }
        if (!r.ok)
            throw new ClientError(
                r.status === 401 ? "EXPIRED" : "SERVER",
                r.status === 401
                    ? "Your session has expired. Sign in again."
                    : `The server could not complete the request (${r.status}).`,
            );
        if (r.status === 204) return {};
        try {
            return await r.json();
        } catch {
            throw new ClientError(
                "INVALID_RESPONSE",
                "The server returned an unreadable response.",
            );
        }
    }
    views() {
        return this.request("UserViews", {
            fields: CARD_FIELDS,
            includeHidden: "true",
        });
    }
    displayPreferences() {
        return this.request("DisplayPreferences/usersettings", {
            client: "pictureshow",
        });
    }
    saveDisplayPreferences(document: Record<string, unknown>) {
        return this.request(
            "DisplayPreferences/usersettings",
            { client: "pictureshow" },
            "POST",
            document,
        );
    }
    async facets(parentId: string) {
        await this.request(`Items/${encode(parentId)}`);
        return this.request("Items/Filters", { parentId });
    }
    async namedItems(kind: string, parentId = "", term = "", startIndex = 0) {
        if (parentId.trim()) {
            await this.request(`Items/${encode(parentId)}`);
        }
        if (
            !["Genres", "Studios", "Persons", "BoxSet", "Playlist"].includes(
                kind,
            )
        ) {
            throw new Error(`Unsupported namedItems kind: ${kind}`);
        }
        const path = kind === "BoxSet" || kind === "Playlist" ? "Items" : kind;
        return this.request(path, {
            ...(parentId.trim() ? { parentId } : {}),
            ...(term.trim() ? { searchTerm: term } : {}),
            startIndex: Math.max(0, startIndex),
            limit: 60,
            recursive: true,
            ...(path === "Items" ? { includeItemTypes: kind } : {}),
            ...(kind === "BoxSet" ? { fields: "Settings" } : {}),
            sortBy: "SortName",
        });
    }
    screensaverItems() {
        return this.request("Items", {
            includeItemTypes: "Movie,Series",
            recursive: true,
            imageTypes: "Backdrop",
            sortBy: "Random",
            limit: 40,
            fields: "OfficialRating",
        });
    }
    parentalRatings() {
        return this.request("Localization/ParentalRatings");
    }
    resume() {
        return this.request("UserItems/Resume", {
            mediaTypes: "Video",
            limit: 24,
            fields: RESUME_CARD_FIELDS,
        });
    }
    nextUp(seriesId?: string) {
        return this.request("Shows/NextUp", {
            limit: 24,
            fields: RESUME_CARD_FIELDS,
            seriesId,
        });
    }
    async latest(parentId: string) {
        const page = await this.items({
            parentId,
            recursive: true,
            includeItemTypes: "Movie,Series",
            sortBy: "DateCreated",
            descending: true,
            limit: 24,
        });
        return page.Items ?? [];
    }
    items(q: any = {}) {
        const limit = Math.max(1, Math.min(q.limit ?? 60, 200));
        return this.request(
            "Items",
            q.ids?.length
                ? {
                      ids: q.ids.join(","),
                      limit,
                      enableUserData: true,
                      fields: "ChildCount,RecursiveItemCount",
                  }
                : {
                      parentId: q.parentId ?? "library",
                      recursive: q.recursive ?? false,
                      includeItemTypes: q.includeItemTypes,
                      sortBy: q.sortBy ?? "SortName",
                      sortOrder: q.descending ? "Descending" : "Ascending",
                      startIndex: Math.max(0, q.startIndex ?? 0),
                      limit,
                      enableTotalRecordCount: true,
                      fields: includesBoxSet(q.includeItemTypes)
                          ? `${CARD_FIELDS},Settings`
                          : CARD_FIELDS,
                  },
        );
    }
    async item(id: string) {
        const detail = await this.request(`Items/${encode(id)}`);
        if (
            ![
                "Movie",
                "Episode",
                "Video",
                "Series",
                "Season",
                "BoxSet",
                "Playlist",
                "Folder",
                "CollectionFolder",
            ].includes(detail.Type)
        )
            return detail;
        const batch = await this.request("Items", { ids: id });
        const projection = batch.Items?.find((x: any) => x.Id === id);
        if (!projection)
            throw new ClientError(
                "INVALID_RESPONSE",
                "The server returned an incomplete response.",
            );
        return {
            ...detail,
            UserData: projection.UserData,
            ...(projection.ChildCount !== undefined
                ? { ChildCount: projection.ChildCount }
                : {}),
            ...(projection.RecursiveItemCount !== undefined
                ? { RecursiveItemCount: projection.RecursiveItemCount }
                : {}),
        };
    }
    async configuration() {
        const result = await this.request(
            `Users/${encode(this.context.account.userId)}`,
            {},
            "GET",
            undefined,
            false,
        );
        return result.Configuration ?? {};
    }
    saveConfiguration(configuration: any) {
        return this.request("Users/Configuration", {}, "POST", configuration);
    }

    seasons(seriesId: string) {
        return this.request(`Shows/${encode(seriesId)}/Seasons`, {
            fields: CARD_FIELDS,
        });
    }
    episodes(seriesId: string, seasonId: string) {
        return this.request(`Shows/${encode(seriesId)}/Episodes`, {
            seasonId,
            fields: RESUME_CARD_FIELDS,
        });
    }
    /** `at` is when the viewer marked it (CAT-06): without it another device can't tell which is newer, the mark or a place it holds. */
    played(id: string, value: boolean, at?: string) {
        return this.request(
            `UserPlayedItems/${encode(id)}`,
            value && at ? { datePlayed: at } : {},
            value ? "POST" : "DELETE",
        );
    }
    favorite(id: string, value: boolean) {
        return this.request(
            `UserFavoriteItems/${encode(id)}`,
            {},
            value ? "POST" : "DELETE",
        );
    }
    search(kind: string, query: string) {
        const request = searchRequest(kind, query);
        if (request.query.searchTerm.length < 2)
            return Promise.resolve({ Items: [] });
        return this.request(request.path, request.query);
    }
    personItems(personId: string, startIndex = 0, limit = 60) {
        return this.request("Items", {
            personIds: personId,
            recursive: true,
            includeItemTypes: "Movie,Series,Episode",
            sortBy: "ProductionYear,SortName",
            sortOrder: "Descending",
            startIndex: Math.max(0, startIndex),
            limit: Math.max(1, Math.min(limit, 200)),
            enableTotalRecordCount: true,
            fields: SEARCH_FIELDS,
        });
    }
    async adjacent(item: any) {
        if (item.Type !== "Episode" || !item.SeriesId?.trim()) return null;
        const result = await this.request(
            `Shows/${encode(item.SeriesId)}/Episodes`,
            {
                adjacentTo: item.Id,
                isMissing: false,
                enableUserData: true,
                fields: "Overview",
            },
        );
        return nextAdjacency(item, result.Items ?? []);
    }
    stopEncoding(playSessionId: string) {
        return this.request(
            "Videos/ActiveEncodings",
            {
                deviceId:
                    this.context.account.deviceId ??
                    this.context.identity.deviceId,
                playSessionId,
            },
            "DELETE",
            undefined,
            false,
        );
    }
    report(event: "Start" | "Progress" | "Stopped", body: any) {
        return this.request(
            "Sessions/Playing" + (event === "Start" ? "" : "/" + event),
            {},
            "POST",
            body,
            false,
        );
    }
    async prepare(
        itemId: string,
        profile: any,
        options: any = {},
        maxStreamingBitrate = 200000000,
    ) {
        const body = playbackRequest(
            this.context.account.userId,
            profile,
            options,
            maxStreamingBitrate,
        );
        let response = await this.request(
            `Items/${encode(itemId)}/PlaybackInfo`,
            {},
            "POST",
            body,
            false,
        );
        let sourceId = options.mediaSourceId;
        if (
            !response.ErrorCode &&
            sourceId == null &&
            (options.audioStreamIndex != null ||
                options.subtitleStreamIndex != null)
        ) {
            const preferred =
                response.MediaSources?.find(
                    (s: any) =>
                        s.SupportsDirectPlay ||
                        s.SupportsDirectStream ||
                        s.TranscodingUrl?.trim(),
                ) ?? response.MediaSources?.[0];
            if (preferred?.Id?.trim()) {
                sourceId = preferred.Id;
                response = await this.request(
                    `Items/${encode(itemId)}/PlaybackInfo`,
                    {},
                    "POST",
                    { ...body, MediaSourceId: sourceId },
                    false,
                );
            }
        }
        const decision = protocolDecision(
            this.context,
            itemId,
            response,
            sourceId,
        );
        return options.requireVideoStreamCopy && !("unplayable" in decision)
            ? preserveVideo(decision, options.subtitleStreamIndex)
            : decision;
    }
}
