/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
import { reachLead, type ServerReach } from "./server-reach";
import { episodeMarker, type PresentationItem } from "./catalog-presentation";
import { timeLeft } from "./detail-family";
import { sentences, tr, trIn } from "./words";
export type HomeItem = PresentationItem & {
    ProviderIds?: Record<string, string>;
    IndexNumberEnd?: number;
    LibraryName?: string;
    UserData?: PresentationItem["UserData"] & { LastPlayedDate?: string };
};
export type HomeRow = {
    key: string;
    title: string;
    items: HomeItem[];
    captions?: Record<string, string>;
    library?: boolean;
};
export type HomePrefs = {
    order?: string[];
    hidden?: string[];
    mergeWatching?: boolean;
    hiddenSeries?: string[];
    optionalRows?: string[];
    /** HOME-32: shows taken out of Continue watching, by id, with when each had last been watched by then. */
    putAway?: Record<string, string>;
};
export type Evidence = {
    series?: HomeItem[];
    history?: HomeItem[];
    showWatched?: Record<string, string>;
};
const seriesId = (i: HomeItem) =>
    (!i.Type || i.Type === "Episode") && i.SeriesId?.trim()
        ? i.SeriesId
        : undefined;
const started = (i: HomeItem) => (i.UserData?.PlaybackPositionTicks ?? 0) > 0;
function instant(value?: string) {
    if (typeof value !== "string") return undefined;
    const parts =
        /^(\d{4}-\d\d-\d\dT\d\d:\d\d:\d\d)(?:\.(\d{1,9}))?(Z|[+-]\d\d:\d\d)$/i.exec(
            value.trim(),
        );
    if (!parts) return undefined;
    const millis = Date.parse(parts[1] + parts[3]);
    if (!Number.isFinite(millis)) return undefined;
    // Jellyfin records seven fractional digits. Date.parse alone drops the last four.
    return (
        BigInt(millis) * 1_000_000n + BigInt((parts[2] ?? "").padEnd(9, "0"))
    );
}
const date = (i: HomeItem) => instant(i.UserData?.LastPlayedDate);
const newer = (a: bigint | undefined, b: bigint | undefined) =>
    a !== undefined && b !== undefined && a > b;
const norm = (s?: string) => s?.trim().replace(/\s+/g, " ").toLowerCase();
export function aliasesFor(records: HomeItem[]) {
    const providers = ["tvdb", "imdb", "tmdb"];
    const recordsById = new Map(
        records
            .filter((s) => s.Type === "Series")
            .map((s) => [
                s.Id,
                Object.fromEntries(
                    Object.entries(s.ProviderIds ?? {})
                        .map(([k, v]) => [k.toLowerCase(), v])
                        .filter(
                            ([k, v]) =>
                                providers.includes(k) &&
                                (k === "imdb"
                                    ? /^tt[0-9]+$/
                                    : /^[1-9][0-9]*$/
                                ).test(v),
                        ),
                ),
            ]),
    );
    const aliases = new Map<string, string>();
    for (const p of providers) {
        const groups = new Map<string, string[]>();
        for (const [id, ids] of recordsById) {
            if (!ids[p] || aliases.has(id)) continue;
            const group = groups.get(ids[p]) ?? [];
            group.push(id);
            groups.set(ids[p], group);
        }
        for (const [value, group] of groups) {
            if (
                group.length < 2 ||
                providers.some(
                    (k) =>
                        new Set(
                            group
                                .map((id) => recordsById.get(id)![k])
                                .filter(Boolean),
                        ).size > 1,
                )
            )
                continue;
            for (const id of group) aliases.set(id, p + ":" + value);
        }
    }
    return aliases;
}
function supersedes(resume: HomeItem, next: HomeItem, history: HomeItem[]) {
    if (resume.Id === next.Id) return false;
    if (started(next)) return newer(date(next), date(resume));
    if (!(next.ParentIndexNumber! > 0 && next.IndexNumber! > 1)) return false;
    const matches = history.filter(
        (i) =>
            seriesId(i) === seriesId(next) &&
            i.ParentIndexNumber === next.ParentIndexNumber &&
            (i.IndexNumberEnd ?? i.IndexNumber) === next.IndexNumber! - 1 &&
            i.UserData?.Played &&
            !started(i),
    );
    if (matches.length !== 1) return false;
    const previous = matches[0];
    return (
        previous.Id !== resume.Id &&
        !(
            previous.ParentIndexNumber === resume.ParentIndexNumber &&
            previous.IndexNumber === resume.IndexNumber
        ) &&
        newer(date(previous), date(resume))
    );
}
function latest(
    items: HomeItem[],
    key: (i: HomeItem) => string | undefined,
    preferStarted = false,
) {
    const winners = new Map<string, number>();
    items.forEach((item, index) => {
        const id = key(item);
        if (!id) return;
        const prev = winners.get(id);
        if (
            prev === undefined ||
            (preferStarted && started(item) !== started(items[prev])
                ? started(item)
                : newer(date(item), date(items[prev])))
        )
            winners.set(id, index);
    });
    return items.filter((i, ix) => !key(i) || winners.get(key(i)!) === ix);
}
function mergeByActivity(
    row: HomeItem[],
    joining: HomeItem[],
    activity = date,
) {
    const combined = [...row];
    const dates = new Map([...row, ...joining].map((i) => [i.Id, activity(i)]));
    const undated: HomeItem[] = [];
    for (const item of joining) {
        const at = dates.get(item.Id);
        if (at === undefined) {
            undated.push(item);
            continue;
        }
        const before = combined.findIndex((i) => newer(at, dates.get(i.Id)));
        combined.splice(before < 0 ? combined.length : before, 0, item);
    }
    return combined.concat(undated);
}
export function rowVisible(key: string, prefs: HomePrefs) {
    const optional = [
        "personal:because-you-watched",
        "personal:top-genres",
        "personal:continue-series",
        "personal:people",
    ].includes(key);
    return (
        !prefs.hidden?.includes(key) &&
        (!optional || !!prefs.optionalRows?.includes(key))
    );
}
export function homeRowSlot(key: string, order: string[]) {
    const saved = [...new Set(order)];
    const pos = (s: string) => {
        const index = saved.indexOf(s);
        return index < 0 ? Infinity : index * 2;
    };
    if (saved.includes(key)) return pos(key);
    if (key === "watching") return Math.min(pos("resume"), pos("nextup"));
    if (key === "resume" || key === "nextup")
        return pos("watching") + Number(key === "nextup");
    return Infinity;
}
export function nextCaption(item: HomeItem): string {
    return [
        // For translators: on the card of the episode that comes next: "Next · S1 E2".
        trIn("next episode", "Next"),
        item.Type === "Episode" ? episodeMarker(item) : null,
    ]
        .filter(Boolean)
        .join(" · ");
}
/** HOME-32: out until something of the show is watched after it was put away. Both dates are the server's. */
function isPutAway(i: HomeItem, prefs: HomePrefs, evidence: Evidence) {
    const id = seriesId(i);
    if (!id || !Object.hasOwn(prefs.putAway ?? {}, id)) return false;
    const own = date(i),
        show = started(i) ? undefined : instant(evidence.showWatched?.[i.Id]),
        watched = own === undefined || newer(show, own) ? (show ?? own) : own;
    if (watched === undefined) return true;
    const since = instant(prefs.putAway![id]);
    return since !== undefined && watched <= since;
}
/** The put-away shows something has been watched of since, which Home then forgets. */
export function showsWatchedAgain(
    rows: HomeRow[],
    prefs: HomePrefs,
    evidence: Evidence,
) {
    return [
        ...new Set(
            rows
                .filter((r) => ["resume", "nextup"].includes(r.key))
                .flatMap((r) => r.items)
                .filter((i) => !isPutAway(i, prefs, evidence))
                .map((i) => seriesId(i) ?? "")
                .filter((id) => Object.hasOwn(prefs.putAway ?? {}, id)),
        ),
    ];
}
/** What "Remove from Continue watching" writes; watched, the play count and the favorite are never part of it. */
export function watchingRemoval(
    item: HomeItem,
    showLastWatched?: string,
): { positionTicks?: number; seriesId?: string; lastWatched?: string } {
    const series = seriesId(item);
    let newest = "";
    for (const text of [item.UserData?.LastPlayedDate, showLastWatched]) {
        const at = instant(text);
        if (at !== undefined && (!newest || newer(at, instant(newest))))
            newest = text!.trim();
    }
    return {
        ...(started(item) ? { positionTicks: 0 } : {}),
        ...(series ? { seriesId: series, lastWatched: newest } : {}),
    };
}
/**
 * HOME-32: whether a title was finished between being taken out and now: it is watched, and newly so. A start moves the
 * date and the count but not the mark, so one stopped in its first moments isn't finished.
 */
export function watchedSince(
    before: HomeItem["UserData"],
    now: HomeItem["UserData"],
) {
    const date = (data: HomeItem["UserData"]) =>
            Date.parse(data?.LastPlayedDate ?? ""),
        then = date(before),
        latest = date(now);
    return (
        now?.Played === true &&
        (!before?.Played ||
            (now.PlayCount ?? 0) > (before.PlayCount ?? 0) ||
            (!Number.isNaN(latest) && !(latest <= then)))
    );
}
/** HOME-33: the words that stand where a card's year does: the row's own, else what is left of a started film. */
export function homeCardCaption(
    row: string,
    item: HomeItem,
    caption?: string | null,
) {
    return (
        caption ??
        (["watching", "resume", "rec:resume"].includes(row) &&
        ["Movie", "Video", "MusicVideo"].includes(item.Type)
            ? timeLeft(item)
            : null)
    );
}
/** HOME-03 where the two rows stand apart: Next up without the shows Continue watching already has. */
export function nextUpBesideResume<T extends HomeItem>(resume: T[], next: T[]) {
    const resumed = latest(resume, seriesId);
    return next.filter((n) => {
        if (resume.some((r) => r.Id === n.Id)) return false;
        const own =
            seriesId(n) && resumed.find((r) => seriesId(r) === seriesId(n));
        return !own || supersedes(own, n, []);
    });
}
export function homeRows(
    rows: HomeRow[],
    prefs: HomePrefs = {},
    evidence: Evidence = {},
    pending: string[] = [],
) {
    const merged = prefs.mergeWatching !== false;
    const displayedKey = (key: string) =>
        merged && ["resume", "nextup"].includes(key) ? "watching" : key;
    const order = prefs.order ?? [];
    const sourceOrder = [
        ...new Set([
            ...(merged ? ["watching"] : []),
            ...rows.map((r) => displayedKey(r.key)),
        ]),
    ];
    const compare = (a: string, b: string) =>
        homeRowSlot(a, order) - homeRowSlot(b, order) ||
        sourceOrder.indexOf(a) - sourceOrder.indexOf(b);
    const waiting = pending
        .map(displayedKey)
        .filter((k) => rowVisible(k, prefs))
        .sort(compare)[0];
    const visible = rows.filter((r) => !pending.includes(r.key));
    const next = (visible.find((r) => r.key === "nextup")?.items ?? []).filter(
        (i) =>
            !prefs.hiddenSeries?.includes(i.SeriesId ?? "") &&
            !isPutAway(i, prefs, evidence),
    );
    const going = (visible.find((r) => r.key === "resume")?.items ?? []).filter(
        (i) => !isPutAway(i, prefs, evidence),
    );
    let result: HomeRow[];
    if (merged) {
        const aliases = aliasesFor(evidence.series ?? []);
        const key = (i: HomeItem) =>
            aliases.get(seriesId(i) ?? "") ?? seriesId(i);
        const upcoming = latest(next, key, true);
        const resume = latest(going, key).filter((i) => {
            const n = key(i) && upcoming.find((other) => key(other) === key(i));
            return !n || !supersedes(i, n, evidence.history ?? []);
        });
        const candidates = upcoming.filter(
            (n) =>
                !resume.some(
                    (i) => i.Id === n.Id || (!!key(n) && key(i) === key(n)),
                ),
        );
        const inProgress = mergeByActivity(resume, candidates.filter(started));
        const unstarted = candidates.filter((i) => !started(i));
        const unstartedIds = new Set(unstarted.map((i) => i.Id));
        const combined = mergeByActivity(inProgress, unstarted, (i) => {
            const own = date(i);
            if (!unstartedIds.has(i.Id)) return own;
            const show = instant(evidence.showWatched?.[i.Id]);
            return own === undefined || newer(show, own) ? show : own;
        });
        const captions = Object.fromEntries(
            unstarted.map((i) => [i.Id, nextCaption(i)]),
        );
        const seen = new Set<string>();
        const items = combined.filter((i) => !seen.has(i.Id) && seen.add(i.Id));
        result = [
            {
                key: "watching",
                title: tr("Continue watching"),
                items,
                captions,
            },
            ...visible.filter((r) => r.key !== "resume" && r.key !== "nextup"),
        ];
    } else
        result = visible.map((r) =>
            r.key === "nextup"
                ? { ...r, items: next }
                : r.key === "resume"
                  ? { ...r, items: going }
                  : r,
        );
    return result
        .filter(
            (r) =>
                r.items.length &&
                rowVisible(r.key, prefs) &&
                (!waiting || compare(r.key, waiting) < 0),
        )
        .sort((a, b) => compare(a.key, b.key));
}
export function duplicateIds(rows: HomeRow[]) {
    const groups = new Map<string, HomeItem[]>();
    for (const row of rows.filter((r) => !r.library && r.key !== "libraries"))
        for (const i of row.items) {
            const episode = i.Type === "Episode",
                name = norm(episode ? i.SeriesName : i.Name);
            if (!name || (episode && !i.SeriesId)) continue;
            const key = JSON.stringify([
                i.Type,
                name,
                episode ? null : i.ProductionYear,
            ]);
            const group = groups.get(key) ?? [];
            group.push(i);
            groups.set(key, group);
        }
    const result = new Set<string>();
    for (const group of groups.values()) {
        if (
            new Set(
                group.map((i) => (i.Type === "Episode" ? i.SeriesId : i.Id)),
            ).size > 1
        )
            group.forEach((i) => result.add(i.Id));
    }
    return result;
}
export function homeSubtitle(
    item: HomeItem,
    caption?: string,
    library?: string,
) {
    return (
        (item.Type === "Episode"
            ? [caption ?? episodeMarker(item), item.SeriesName?.trim(), library]
            : [caption, library]
        )
            .filter(Boolean)
            .join(" · ") || null
    );
}

/** A name nobody chose (a container's id, Jellyfin's own default) reads "your server". */
export function spokenServerName(name?: string | null) {
    const trimmed = name?.trim() ?? "";
    const id = trimmed.replaceAll("-", "");
    // Not shown: English server-name fallback; shown sentences use reachLead.
    if (!trimmed) return "the server";
    return /^[0-9a-f]{12,}$/i.test(id) && /\d/.test(id)
        ? // Not shown: English server-name fallback; shown sentences use reachLead.
          "your server"
        : trimmed;
}
export function homeNotice(
    unreachable: boolean,
    error: string | null,
    hasContent: boolean,
    hasDownloads: boolean,
    serverName?: string,
    /** Why it is out of reach, once that is known. */
    reach?: ServerReach | null,
    // Not shown: the device's English name, which picks the sentence (server-reach.ts).
    device = "this device",
) {
    const notice = (kind: string, text: string, watchDownloads = false) => ({
        kind,
        text,
        watchDownloads,
        retry: true,
    });
    if (unreachable && hasContent)
        return notice(
            "ShowingEarlier",
            sentences([
                reachLead(reach ?? "Unreachable", device, serverName),
                tr("Showing what was loaded earlier."),
            ]),
            hasDownloads,
        );
    if (unreachable && hasDownloads)
        return notice(
            "DownloadsFirst",
            !reach || reach === "Unreachable"
                ? tr("Could not reach the server. Your downloads still play.")
                : sentences([
                      reachLead(reach, device, serverName),
                      tr("Your downloads still play."),
                  ]),
            true,
        );
    if (unreachable && reach)
        return notice("Error", reachLead(reach, device, serverName));
    if (error != null) return notice("Error", error);
    return { kind: "None", text: null, watchDownloads: false, retry: false };
}
