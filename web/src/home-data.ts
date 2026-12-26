/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
import { nextUpParameters, nextUpRule } from "../core/src/viewer-settings";
import { ClientError, Jellyfin, encode, tr } from "@pictureshow/core";
import {
    aliasesFor,
    duplicateIds,
    homeRows,
    showsWatchedAgain,
    type HomeItem,
    type Evidence,
    type HomeRow,
} from "../core/src/home";
import {
    clearShowDates,
    dateNextEpisodes,
    showDatesFor,
} from "./home-show-dates";
import {
    homeEditorPinLabel,
    homePinKey,
    homePinQuery,
    type HomePin,
    type HomePreferences,
} from "../core/src/home-editor";
import { filterParameters } from "./library-browse";
import { personalRows, type PersonalRow } from "./personal-rows";
import { catalogAccountRevision } from "./detail-reads";
import { changeHomePreferences } from "./home-store";
import { goneFromWatching, onWatchingChanged } from "./watching";
import { rowsAfter } from "./home-after";
import { offerRefused, playedSince } from "./last-stop";

const fields =
    "Overview,Genres,PrimaryImageAspectRatio,ChildCount,RecursiveItemCount,MediaSourceCount,Settings";
type Page = { Items: HomeItem[] };
type Config = {
    LatestItemsExcludes?: string[];
    MyMediaExcludes?: string[];
    HidePlayedInLatest?: boolean;
};
export type HomeData = {
    rows: HomeRow[];
    raw: HomeRow[];
    unreachable: boolean;
    heroTitles: Record<string, HomeItem>;
    errors: string[];
    earlier: boolean;
    settled: boolean;
    resumeIds: Set<string>;
};
type Cache = {
    /** As the server gave it. */
    data: HomeData;
    /** When its reads began (performance.now()). */
    readAt: number;
    layOut: (raw: HomeRow[], more?: Evidence) => HomeRow[];
    libraryNames: Map<string, string>;
};
const cache = new WeakMap<Jellyfin, Cache>();
/** The server's answer with what was watched here since it was asked. */
function upToDate(client: Jellyfin, { data, readAt, layOut }: Cache): HomeData {
    const played = playedSince(client, readAt);
    if (!played.length) return data;
    const { raw, ...more } = rowsAfter(data.raw, played);
    return {
        ...data,
        raw,
        rows: layOut(raw, more),
        resumeIds: resumeIds(raw),
    };
}
const resumeIds = (raw: HomeRow[]) =>
    new Set(raw.find((r) => r.key === "resume")?.items.map((i) => i.Id));
export const cachedHome = (client: Jellyfin) => {
    const kept = cache.get(client);
    return kept && upToDate(client, kept);
};
/** HOME-32: a title taken out leaves the kept Home too, so going back to it doesn't flash the card. */
export function withoutWatching(data: HomeData, out: HomeItem): HomeData {
    const without = (rows: HomeRow[]) =>
        rows.map((r) =>
            ["watching", "resume", "nextup"].includes(r.key)
                ? {
                      ...r,
                      items: r.items.filter((i) => !goneFromWatching(i, out)),
                  }
                : r,
        );
    return {
        ...data,
        rows: without(data.rows).filter((r) => r.items.length),
        // An empty one stays: what is watched next goes there.
        raw: without(data.raw),
    };
}
onWatchingChanged(({ client, item, out }) => {
    const kept = cache.get(client);
    if (out && kept)
        cache.set(client, { ...kept, data: withoutWatching(kept.data, item) });
});
const views = new WeakMap<Jellyfin, Promise<HomeItem[]>>();
export function viewerLibraries(client: Jellyfin, refresh = false) {
    if (refresh) views.delete(client);
    let read = views.get(client);
    if (!read) {
        read = client
            .catalog<Page>(
                "UserViews?includeHidden=true&fields=" + encode(fields),
            )
            .then((p) => p.Items);
        views.set(client, read);
        read.catch(() => {
            if (views.get(client) === read) views.delete(client);
        });
    }
    return read;
}
export function rowDestination(key: string) {
    if (key === "libraries") return "libraries";
    return key.startsWith("latest:") && key.length > 7
        ? "library:" + key.slice(7)
        : null;
}
export function applyConfig(
    libraries: HomeItem[],
    latest: Record<string, HomeItem[]>,
    config?: Config,
): HomeRow[] {
    return [
        ...libraries
            .filter(
                (v) =>
                    ["movies", "tvshows"].includes(v.CollectionType ?? "") &&
                    !config?.LatestItemsExcludes?.includes(v.Id),
            )
            .map((v) => ({
                key: "latest:" + v.Id,
                title: tr("Latest in {library}", { library: v.Name }),
                items: (latest[v.Id] ?? []).filter(
                    (i) => !config?.HidePlayedInLatest || !i.UserData?.Played,
                ),
            })),
        {
            key: "libraries",
            title: tr("Libraries"),
            library: true,
            items: libraries.filter(
                (v) => !config?.MyMediaExcludes?.includes(v.Id),
            ),
        },
    ];
}
async function supplemental<T>(read: Promise<T>, fallback: T) {
    let timer: ReturnType<typeof setTimeout> | undefined;
    try {
        return await Promise.race([
            read.catch(() => fallback),
            new Promise<T>((res) => {
                timer = setTimeout(() => res(fallback), 850);
            }),
        ]);
    } finally {
        clearTimeout(timer);
    }
}
async function evidenceFor(
    client: Jellyfin,
    resume: HomeItem[],
    next: HomeItem[],
    live: () => boolean,
): Promise<Evidence> {
    const names = new Map<string, Set<string>>();
    for (const i of [...resume, ...next])
        if (i.Type === "Episode" && i.SeriesId && i.SeriesName?.trim()) {
            const name = i.SeriesName.trim().toLowerCase(),
                group = names.get(name) ?? new Set();
            group.add(i.SeriesId);
            names.set(name, group);
        }
    const ids = [
        ...new Set(
            [...names.values()]
                .filter((g) => g.size > 1)
                .flatMap((g) => [...g]),
        ),
    ].slice(0, 24);
    const series = ids.length
        ? await supplemental(
              client
                  .catalog<Page>(
                      "Items?ids=" +
                          encode(ids.join(",")) +
                          "&fields=ProviderIds&limit=" +
                          ids.length,
                  )
                  .then((p) => p.Items),
              [],
          )
        : [];
    const aliases = aliasesFor(series);
    const resumed = new Set(
        resume
            .filter((i) => i.SeriesId && i.UserData?.LastPlayedDate)
            .map((i) => aliases.get(i.SeriesId!) ?? i.SeriesId),
    );
    const candidates = next.filter(
        (i) =>
            i.SeriesId &&
            resumed.has(aliases.get(i.SeriesId) ?? i.SeriesId) &&
            !i.UserData?.PlaybackPositionTicks &&
            i.ParentIndexNumber! > 0 &&
            i.IndexNumber! > 1 &&
            !resume.some((r) => r.Id === i.Id),
    );
    const sources = [...new Set(candidates.map((i) => i.SeriesId!))].slice(
        0,
        4,
    );
    const history = live()
        ? (
              await Promise.all(
                  sources.map((id) =>
                      supplemental(
                          client
                              .catalog<Page>(
                                  "Items?parentId=" +
                                      encode(id) +
                                      "&includeItemTypes=Episode&recursive=true&sortBy=DatePlayed&sortOrder=Descending&limit=12",
                              )
                              .then((p) => p.Items),
                          [],
                      ),
                  ),
              )
          ).flat()
        : [];
    return { series, history };
}
async function pinnedRow(client: Jellyfin, pin: HomePin): Promise<HomeRow[]> {
    const query = homePinQuery(pin);
    const container = pin.kind === "COLLECTION" || pin.kind === "PLAYLIST";
    let title = pin.kind === "FAVORITES" ? tr("Favorites") : pin.value;
    if (container) {
        if (!query.parentId) return [];
        const record = await client.catalog<HomeItem>(
            "Items/" + encode(query.parentId),
        );
        if (record.Id !== query.parentId) return [];
        title = record.Name;
    }
    if (!title?.trim()) return [];
    const params = new URLSearchParams({
        ...(query.parentId ? { parentId: query.parentId } : {}),
        ...(query.includeItemTypes
            ? { includeItemTypes: query.includeItemTypes }
            : {}),
        recursive: String(query.recursive),
        limit: String(query.limit),
        fields,
        ...filterParameters(query.filters),
    });
    // Not shown: Jellyfin API path.
    const { Items } = await client.catalog<Page>("Items?" + params);
    return Items.length ? [{ key: homePinKey(pin), title, items: Items }] : [];
}

/** Every read owns its slot. Only a connection failure can keep a prior slot. */
export async function streamHome(
    client: Jellyfin,
    prefs: HomePreferences,
    retry: boolean,
    live: () => boolean,
    publish: (data: HomeData) => void,
) {
    const previous = cache.get(client),
        began = performance.now(),
        revision = catalogAccountRevision(client);
    const config = (client.account?.user as { Configuration?: Config })
        ?.Configuration;
    const pins = new Map(
        (prefs.pins ?? []).map((pin) => [homePinKey(pin), pin]),
    );
    const extra = [
        ...Array.from(pins, ([key, pin]) => ({
            key,
            title: homeEditorPinLabel(pin, []),
            load: () => pinnedRow(client, pin),
        })),
        ...personalRows(client, prefs),
    ];
    const raw = new Map<string, PersonalRow>();
    const pending = new Set([
        "resume",
        "nextup",
        "libraries",
        ...extra.map((r) => r.key),
    ]);
    const errors: string[] = [];
    if (retry) clearShowDates(client);
    const showWatched = showDatesFor(client);
    let earlier = false,
        unreachable = false,
        evidence: Evidence = { showWatched },
        finished = false;
    const watchedLabels = new Map<string, string>();
    const libraryNames = new Map<string, string>(previous?.libraryNames);
    let libraryRows: HomeRow[] = [
        { key: "libraries", title: tr("Libraries"), items: [], library: true },
    ];
    const sources = (): PersonalRow[] =>
        [
            { key: "resume", title: tr("Continue watching"), items: [] },
            { key: "nextup", title: tr("Next up"), items: [] },
            ...libraryRows,
            ...extra.map(({ key, title }) => ({ key, title, items: [] })),
        ].map((r) => raw.get(r.key) ?? r);
    const emit = () => {
        if (!live()) return;
        const rawRows = sources();
        // An explicitly placed Latest row can precede Continue watching before
        // UserViews resolves. Hold its slot until we know which libraries exist.
        const waiting = [...pending];
        if (pending.has("libraries"))
            waiting.push(
                ...(prefs.order ?? []).filter((k) => k.startsWith("latest:")),
            );
        const layOut: Cache["layOut"] = (rows, more) =>
                homeRows(
                    rows,
                    prefs,
                    {
                        ...evidence,
                        showWatched: {
                            ...evidence.showWatched,
                            ...more?.showWatched,
                        },
                        history: [
                            ...(evidence.history ?? []),
                            ...(more?.history ?? []),
                        ],
                    },
                    waiting,
                ).map((r) => ({
                    ...r,
                    items: r.items.map((i) =>
                        watchedLabels.has(i.Id)
                            ? { ...i, LibraryName: watchedLabels.get(i.Id) }
                            : i,
                    ),
                })),
            rows = layOut(rawRows);
        // A return refresh holds the laid-out cards until all their sources resolve.
        if (previous?.data.settled && !finished) return;
        if (
            previous &&
            !finished &&
            previous.data.rows.some((r) => !rows.some((f) => f.key === r.key))
        )
            return;
        const data = {
            rows,
            raw: rawRows,
            unreachable,
            heroTitles: raw.get("personal:people")?.heroTitles ?? {},
            errors: [...errors],
            earlier,
            settled: finished,
            resumeIds: resumeIds(rawRows),
        };
        // Rows kept from an earlier read are as old as that one.
        const now: Cache = {
            data,
            readAt: earlier && previous ? previous.readAt : began,
            layOut,
            libraryNames,
        };
        publish(upToDate(client, now));
        if (
            (finished || rows.length) &&
            revision === catalogAccountRevision(client)
        )
            cache.set(client, now);
    };
    async function read(
        key: string,
        title: string,
        get: () => Promise<HomeItem[] | PersonalRow>,
        onSuccess?: (items: HomeItem[]) => void,
    ) {
        try {
            const result = await get();
            const row = Array.isArray(result)
                ? { key, title, items: result }
                : result;
            const { items } = row;
            if (!live()) return;
            if (!Array.isArray(items))
                throw new Error(tr("The server returned an unreadable row."));
            raw.set(key, row);
            onSuccess?.(items);
        } catch (error) {
            if (!live()) return;
            if (error instanceof ClientError && error.kind === "EXPIRED")
                throw error;
            const retained = previous?.data.raw.find((r) => r.key === key);
            const offline =
                error instanceof ClientError && error.kind === "NETWORK";
            if (offline) unreachable = true;
            if (
                offline &&
                retained &&
                (retained.items.length || key === "libraries")
            ) {
                earlier = true;
                raw.set(key, retained);
                if (key === "libraries") {
                    libraryRows = previous!.data.raw.filter(
                        (r) =>
                            r.key.startsWith("latest:") ||
                            r.key === "libraries",
                    );
                    for (const r of libraryRows) raw.set(r.key, r);
                }
            }
            errors.push(
                tr("{row}: {reason}", {
                    row: title,
                    reason:
                        error instanceof ClientError && error.status === 403
                            ? tr("You don’t have access to this library.")
                            : error instanceof Error
                              ? error.message
                              : tr("Could not load."),
                }),
            );
        } finally {
            pending.delete(key);
            emit();
        }
    }
    const resumed = read(
        "resume",
        tr("Continue watching"),
        () =>
            client
                .catalog<Page>(
                    "UserItems/Resume?mediaTypes=Video&limit=24&fields=" +
                        encode(fields + ",Trickplay"),
                )
                .then((p) => p.Items),
        () => offerRefused(client),
    );
    const next = read("nextup", tr("Next up"), async () => {
        const { Items } = await client.catalog<Page>(
            "Shows/NextUp?" +
                new URLSearchParams({
                    limit: "24",
                    fields: fields + ",Trickplay",
                    ...nextUpParameters(nextUpRule(prefs.nextUp)),
                }),
        );
        if (live() && Array.isArray(Items))
            await dateNextEpisodes(client, Items, showWatched);
        return Items;
    });
    const evidenceRead = Promise.all([resumed, next]).then(async () => {
        if (!live() || prefs.mergeWatching === false) return;
        const refined = await evidenceFor(
            client,
            raw.get("resume")?.items ?? [],
            raw.get("nextup")?.items ?? [],
            live,
        );
        evidence = { ...refined, showWatched };
        emit();
    });
    let latestReads: Promise<void>[] = [];
    const libraryRead = read(
        "libraries",
        tr("Libraries"),
        () => viewerLibraries(client, retry || !!previous),
        (libs) => {
            libraryNames.clear();
            for (const v of libs) libraryNames.set(v.Id, v.Name);
            libraryRows = applyConfig(libs, {}, config);
            raw.set("libraries", libraryRows.at(-1)!);
            latestReads = libraryRows
                .filter((r) => r.key.startsWith("latest:"))
                .map((row) => {
                    pending.add(row.key);
                    return read(row.key, row.title, async () => {
                        const items = await client.latest<HomeItem>(
                            row.key.slice(7),
                            fields,
                        );
                        return items.filter(
                            (i) =>
                                !config?.HidePlayedInLatest ||
                                !i.UserData?.Played,
                        );
                    });
                });
        },
    ).then(() => Promise.all(latestReads));
    const extraReads = extra.map(({ key, title, load }) =>
        read(key, title, async () => (await load())[0] ?? []),
    );
    await Promise.all([libraryRead, evidenceRead, ...extraReads]);
    if (!live()) return;
    finished = true;
    emit();
    if (!errors.length) {
        // HOME-32: a show watched again is an ordinary show from then on.
        const back = showsWatchedAgain(sources(), prefs, evidence);
        if (back.length)
            void changeHomePreferences(client, (p) => ({
                ...p,
                putAway: Object.fromEntries(
                    Object.entries(p.putAway).filter(
                        ([show]) => !back.includes(show),
                    ),
                ),
            })).catch(() => {});
    }
    const all = sources(),
        duplicates = [...duplicateIds(all)];
    // Latest rows already carry a library identity. Only resolve ambiguous unlabelled copies.
    for (const row of all.filter((r) => r.key.startsWith("latest:"))) {
        const library = libraryNames.get(row.key.slice("latest:".length));
        if (!library) continue;
        for (const i of row.items)
            if (duplicates.includes(i.Id)) watchedLabels.set(i.Id, library);
    }
    const remaining = duplicates.filter((id) => !watchedLabels.has(id));
    const lookup = async () => {
        while (live() && remaining.length) {
            const id = remaining.shift()!;
            const ancestors = await supplemental(
                client.catalog<HomeItem[]>(
                    "Items/" + encode(id) + "/Ancestors",
                ),
                [],
            );
            const name =
                Array.isArray(ancestors) &&
                ancestors.find((i) => i.Type === "CollectionFolder")?.Name;
            if (name) watchedLabels.set(id, name);
        }
    };
    if (duplicates.length) {
        await Promise.all(
            Array.from({ length: Math.min(3, remaining.length) }, lookup),
        );
        emit();
    }
}
