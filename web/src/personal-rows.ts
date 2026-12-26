/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
import { nextUpParameters, nextUpRule } from "../core/src/viewer-settings";
import { ClientError, encode, tr, type Jellyfin } from "@pictureshow/core";
import type { HomeItem, HomeRow } from "../core/src/home";
import type { HomePreferences } from "../core/src/home-editor";
import {
    optionalHomeRows,
    becauseYouWatchedRow,
    continueSeriesIds,
    continueSeriesItems,
    isHomeRowVisible,
    movieRecommendationRows,
    topCastFromHistory,
    topGenresFromHistory,
    unwatchedGenrePicks,
    type MovieRecommendation,
    type PersonalDiscoveryItem as Title,
} from "../core/src/personal-discovery";
import { filterParameters } from "./library-browse";

export type PersonalRow = HomeRow & { heroTitles?: Record<string, HomeItem> };
type Source = {
    key: string;
    title: string;
    load: () => Promise<PersonalRow[]>;
};

const fields =
    "Overview,Genres,PrimaryImageAspectRatio,ChildCount,RecursiveItemCount,MediaSourceCount,Settings";

/** One set of lazy reads per refresh. Home requests nothing for disabled sources.
 * The library uses the same reads scoped to its own parent and media type. */
export function personalRows(
    client: Jellyfin,
    prefs: HomePreferences,
    library?: HomeItem,
): Source[] {
    const tv = library ? library.CollectionType === "tvshows" : undefined;
    const types = tv == null ? "Movie,Series" : tv ? "Series" : "Movie";
    const parent = library ? "&parentId=" + encode(library.Id) : "";
    const count = library ? 2 : 1;
    const pending = new Map<string, Promise<Title[]>>();
    function page(path: string) {
        let read = pending.get(path);
        if (!read) {
            read = client
                .catalog<{ Items: Title[] }>(path)
                .then((p) => p.Items);
            pending.set(path, read);
        }
        return read;
    }
    const resume = () =>
        page("UserItems/Resume?mediaTypes=Video&limit=24" + parent);
    const next = () =>
        page(
            "Shows/NextUp?" +
                new URLSearchParams({
                    limit: "24",
                    ...nextUpParameters(nextUpRule(prefs.nextUp)),
                }) +
                parent,
        );
    const history = (type: string, limit: number, favorites = false) =>
        page(
            "Items?recursive=true&includeItemTypes=" +
                encode(type) +
                parent +
                (favorites
                    ? "&filters=IsFavorite&sortBy=DateCreated"
                    : "&filters=IsPlayed&sortBy=DatePlayed") +
                "&sortOrder=Descending&limit=" +
                limit +
                "&fields=" +
                encode(fields + ",People"),
        );
    async function hydrate(ids: string[]) {
        if (!ids.length) return [];
        const items = await page(
            "Items?ids=" +
                encode(ids.join(",")) +
                "&limit=" +
                ids.length +
                "&fields=" +
                encode(fields + ",People"),
        );
        const byId = new Map(items.map((i) => [i.Id, i]));
        return ids.flatMap((id) => byId.get(id) ?? []);
    }
    async function historyWithPeople() {
        const [movies, episodes, favorites, active, upcoming] =
            await Promise.all([
                tv ? [] : history("Movie", 16),
                tv === false ? [] : history("Episode", 24),
                history(types, 12, true),
                resume(),
                tv === false ? [] : next(),
            ]);
        const ids = [
            ...active.filter((i) => !tv && i.Type === "Movie").map((i) => i.Id),
            ...[...episodes, ...active, ...upcoming].flatMap((i) =>
                tv !== false && i.SeriesId ? [i.SeriesId] : [],
            ),
        ];
        const titles = await hydrate([...new Set(ids)].slice(0, 16));
        return {
            items: [...movies, ...titles, ...favorites],
            exclude: new Set(
                active.flatMap((i) =>
                    i.SeriesId ? [i.Id, i.SeriesId] : [i.Id],
                ),
            ),
        };
    }
    let shared: ReturnType<typeof historyWithPeople> | undefined;
    const viewer = () => (shared ??= historyWithPeople());

    async function similar(key: string, series: boolean) {
        const type = series ? "Series" : "Movie";
        const [played, active, favorites, upcoming] = await Promise.all([
            history(series ? "Episode" : type, series ? 20 : 6),
            resume(),
            history(type, 6, true),
            series ? next() : [],
        ]);
        const shows = (items: Title[]) =>
            items.flatMap((i) =>
                i.SeriesId && i.SeriesName
                    ? [{ Id: i.SeriesId, Name: i.SeriesName, Type: "Series" }]
                    : [],
            );
        const seeds = series
            ? [
                  ...shows(played),
                  ...shows(active),
                  ...favorites,
                  ...shows(upcoming),
              ]
            : [
                  ...active.filter((i) => i.Type === type),
                  ...played,
                  ...favorites,
              ];
        const seen = new Set<string>(),
            used = new Set<string>();
        const unique = seeds
            .filter((i) => !seen.has(i.Id) && seen.add(i.Id))
            .slice(0, count);
        const choices = await Promise.all(
            unique.map((seed) =>
                page(
                    "Items/" +
                        encode(seed.Id) +
                        "/Similar?limit=24&fields=" +
                        encode(fields),
                ),
            ),
        );
        const rows: HomeRow[] = [];
        unique.forEach((seed, index) => {
            const row = becauseYouWatchedRow(
                library ? key + ":" + index : key,
                seed,
                choices[index].filter(
                    (i) => i.Type === type && !used.has(i.Id),
                ),
                favorites.some((item) => item === seed),
            );
            if (row) {
                rows.push(row);
                if (series) row.items.forEach((i) => used.add(i.Id));
            }
        });
        return rows;
    }
    async function because(key: string) {
        if (!tv) {
            const recs = await client
                .catalog<MovieRecommendation[]>(
                    "Movies/Recommendations?categoryLimit=" +
                        (count + 2) +
                        "&itemLimit=12&fields=" +
                        encode(fields) +
                        parent,
                )
                .catch((err) => {
                    // Some versions do not offer recommendations. Use viewer seeds there too.
                    if (
                        !(err instanceof ClientError) ||
                        err.kind === "EXPIRED" ||
                        err.kind === "NETWORK"
                    )
                        throw err;
                    return [];
                });
            const rows = movieRecommendationRows(recs, key, count);
            if (rows.length) return rows;
            const fallback = await similar(key, false);
            if (fallback.length || library) return fallback;
        }
        return similar(key, true);
    }
    async function genres(key: string) {
        const { items, exclude } = await viewer();
        const names = topGenresFromHistory(items, count);
        const choices = await Promise.all(
            names.map((genre) =>
                page(
                    "Items?recursive=true&includeItemTypes=" +
                        encode(types) +
                        parent +
                        "&sortBy=CommunityRating,DateCreated&sortOrder=Descending&limit=20&fields=" +
                        encode(fields) +
                        "&" +
                        new URLSearchParams(
                            filterParameters({ genre, unwatched: true }),
                        ),
                ),
            ),
        );
        return names.flatMap((genre, index) => {
            const picks = unwatchedGenrePicks(choices[index], exclude);
            picks.forEach((i) => exclude.add(i.Id));
            return picks.length
                ? [
                      {
                          key: library ? key + ":" + index : key,
                          title: tr("Unwatched in {genre}", { genre }),
                          items: picks,
                      },
                  ]
                : [];
        });
    }
    async function continuing(key: string, title: string) {
        const [upcoming, played, active] = await Promise.all([
            page(
                "Shows/NextUp?nextUpDateCutoff=1970-01-01T00%3A00%3A00Z&enableResumable=false&limit=30" +
                    parent,
            ),
            history("Episode", 30),
            resume(),
        ]);
        const ids = continueSeriesIds(
            upcoming,
            played,
            active,
            prefs.hiddenSeries,
        );
        const items = continueSeriesItems(
            await hydrate(ids),
            active.flatMap((i) => i.SeriesId ?? []),
        );
        return items.length ? [{ key, title, items }] : [];
    }
    async function cast(key: string, title: string) {
        const { people, captions, heroTitles } = topCastFromHistory(
            (await viewer()).items,
        );
        return people.length
            ? [{ key, title, items: people, captions, heroTitles }]
            : [];
    }
    const readers: Record<
        string,
        (key: string, title: string) => Promise<PersonalRow[]>
    > = {
        "personal:because-you-watched": because,
        "personal:top-genres": genres,
        "personal:continue-series": continuing,
        "personal:people": cast,
    };
    return optionalHomeRows()
        .filter(([key]) =>
            library
                ? tv || key !== "personal:continue-series"
                : isHomeRowVisible(key, prefs),
        )
        .map(([key, title]) => ({
            key,
            title,
            load: () => readers[key](key, title),
        }));
}
