/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
import { ClientError, Jellyfin, encode, type Account } from "@pictureshow/core";
import {
    aliasesFor,
    duplicateIds,
    homeRows,
    type HomeItem,
    type Evidence,
    type HomePrefs,
    type HomeRow,
} from "../core/src/home";
import { catalogAccountRevision } from "./detail-reads";

const fields =
    "Overview,Genres,PrimaryImageAspectRatio,ChildCount,RecursiveItemCount,Settings";
type Page = { Items: HomeItem[] };
type Config = {
    LatestItemsExcludes?: string[];
    MyMediaExcludes?: string[];
    HidePlayedInLatest?: boolean;
};
export type HomeData = {
    rows: HomeRow[];
    errors: string[];
    earlier: boolean;
    settled: boolean;
    resumeIds: Set<string>;
};
type Cache = { revision: number; raw: HomeRow[]; data: HomeData };
const cache = new WeakMap<Jellyfin, Cache>();
export const cachedHome = (client: Jellyfin) => cache.get(client)?.data;
const showDates = new WeakMap<Account, Record<string, string>>();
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
                title: "Latest in " + v.Name,
                items: (latest[v.Id] ?? []).filter(
                    (i) => !config?.HidePlayedInLatest || !i.UserData?.Played,
                ),
            })),
        {
            key: "libraries",
            title: "Libraries",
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
async function dateNextEpisodes(
    client: Jellyfin,
    next: HomeItem[],
    dates: Record<string, string>,
) {
    const missing = new Map<string, string>();
    const account = JSON.stringify([
        client.server.url,
        client.account!.user.Id,
    ]);
    const storageKey = (id: string) =>
        "pictureshow.home.showWatched:" + account + ":" + id;
    for (const item of next) {
        if (
            (item.Type && item.Type !== "Episode") ||
            !item.SeriesId?.trim() ||
            (item.UserData?.PlaybackPositionTicks ?? 0) > 0 ||
            dates[item.Id] ||
            missing.has(item.Id)
        )
            continue;
        try {
            const cached = sessionStorage.getItem(storageKey(item.Id));
            if (cached) {
                dates[item.Id] = cached;
                continue;
            }
        } catch {
            /* The in-memory cache still covers Home refreshes. */
        }
        if (missing.size < 24) missing.set(item.Id, item.SeriesId);
    }
    await Promise.all(
        [...missing].map(async ([id, series]) => {
            const page = await client
                .catalog<Page>(
                    "Items?parentId=" +
                        encode(series) +
                        "&includeItemTypes=Episode&recursive=true&sortBy=DatePlayed&sortOrder=Descending&limit=1" +
                        "&fields=&enableUserData=true&enableImages=false&enableTotalRecordCount=false",
                    1200,
                )
                .catch(() => undefined);
            const date = page?.Items?.[0]?.UserData?.LastPlayedDate?.trim();
            if (date) {
                dates[id] = date;
                try {
                    sessionStorage.setItem(storageKey(id), date);
                } catch {
                    /* Storage is optional. */
                }
            }
        }),
    );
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
/** Every read owns its slot. Only a connection failure can keep a prior slot. */
export async function streamHome(
    client: Jellyfin,
    prefs: HomePrefs,
    retry: boolean,
    live: () => boolean,
    publish: (data: HomeData) => void,
) {
    const previous = cache.get(client),
        revision = catalogAccountRevision(client);
    if (
        !retry &&
        previous?.revision === revision &&
        !previous.data.errors.length &&
        previous.data.settled
    ) {
        publish(previous.data);
        return;
    }
    const config = (client.account?.user as { Configuration?: Config })
        ?.Configuration;
    const raw = new Map<string, HomeRow>();
    const pending = new Set(["resume", "nextup", "libraries"]);
    const errors: string[] = [];
    const account = client.account!;
    const showWatched =
        showDates.get(account) ??
        (Object.create(null) as Record<string, string>);
    showDates.set(account, showWatched);
    let earlier = false,
        evidence: Evidence = { showWatched },
        finished = false;
    const watchedLabels = new Map<string, string>();
    let libraryRows: HomeRow[] = [
        { key: "libraries", title: "Libraries", items: [], library: true },
    ];
    const sources = () =>
        [
            { key: "resume", title: "Continue watching", items: [] },
            { key: "nextup", title: "Next up", items: [] },
            ...libraryRows,
        ].map((r) => raw.get(r.key) ?? r);
    const emit = () => {
        if (!live()) return;
        const rawRows = sources();
        const fresh = homeRows(rawRows, prefs, evidence, [...pending]);
        // A return refresh holds the laid-out cards until all their sources resolve.
        if (previous && pending.size && !finished) return;
        const rows = fresh.map((r) => ({
            ...r,
            items: r.items.map((i) =>
                watchedLabels.has(i.Id)
                    ? { ...i, LibraryName: watchedLabels.get(i.Id) }
                    : i,
            ),
        }));
        const data = {
            rows,
            errors: [...errors],
            earlier,
            settled: finished,
            resumeIds: new Set(raw.get("resume")?.items.map((i) => i.Id)),
        };
        publish(data);
        if (
            (finished || rows.length) &&
            revision === catalogAccountRevision(client)
        )
            cache.set(client, { revision, raw: rawRows, data });
    };
    async function read(
        key: string,
        title: string,
        get: () => Promise<HomeItem[]>,
        onSuccess?: (items: HomeItem[]) => void,
    ) {
        try {
            const items = await get();
            if (!live()) return;
            if (!Array.isArray(items))
                throw new Error("The server returned an unreadable row.");
            raw.set(key, { key, title, items });
            onSuccess?.(items);
        } catch (error) {
            if (!live()) return;
            if (error instanceof ClientError && error.kind === "EXPIRED")
                throw error;
            const retained = previous?.raw.find((r) => r.key === key);
            if (
                error instanceof ClientError &&
                error.kind === "NETWORK" &&
                retained?.items.length
            ) {
                earlier = true;
                raw.set(key, retained);
                if (key === "libraries") {
                    libraryRows = previous!.raw.filter(
                        (r) =>
                            r.key.startsWith("latest:") ||
                            r.key === "libraries",
                    );
                    for (const r of libraryRows) raw.set(r.key, r);
                }
            }
            errors.push(
                title +
                    ": " +
                    (error instanceof ClientError && error.status === 403
                        ? "You don’t have access to this library."
                        : error instanceof Error
                          ? error.message
                          : "Could not load."),
            );
        } finally {
            pending.delete(key);
            emit();
        }
    }
    const resumed = read("resume", "Continue watching", () =>
        client
            .catalog<Page>(
                "UserItems/Resume?mediaTypes=Video&limit=24&fields=" +
                    encode(fields + ",Trickplay"),
            )
            .then((p) => p.Items),
    );
    const next = read("nextup", "Next up", async () => {
        const { Items } = await client.catalog<Page>(
            "Shows/NextUp?limit=24&fields=" + encode(fields + ",Trickplay"),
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
        "Libraries",
        () => viewerLibraries(client, retry),
        (libs) => {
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
    await Promise.all([libraryRead, evidenceRead]);
    if (!live()) return;
    finished = true;
    emit();
    const all = sources(),
        duplicates = [...duplicateIds(all)];
    // Latest rows already carry a library identity. Only resolve ambiguous unlabelled copies.
    for (const row of all.filter((r) => r.key.startsWith("latest:"))) {
        const library = row.title.slice("Latest in ".length);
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
