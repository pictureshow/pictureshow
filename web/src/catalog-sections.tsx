/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
import { Waiting } from "./waiting";
import { Icon } from "./icons";
import React, { useEffect, useRef, useState } from "react";
import {
    tr,
    trIn,
    type Account,
    type Jellyfin,
    type Row,
} from "@pictureshow/core";
import { Cards, type CatalogItem, type CatalogDestination } from "./catalog";
import { HomeHero } from "./home";
import { personalRows, type PersonalRow } from "./personal-rows";
import { useHomePreferences } from "./home-store";
import { voiceQuery } from "../core/src/catalog-search";
import { catalogFields, missing } from "../core/src/discovery";
import { nextUpParameters } from "../core/src/viewer-settings";
import { nextUpBesideResume } from "../core/src/home";
import { readPreferences } from "./settings";
import { accountKey } from "./accounts";
import { suggested } from "./recent-searches";
import {
    onWatchingChanged,
    WATCHING_CHANGED,
    type WatchingChange,
} from "./watching";
type Props = {
    client: Jellyfin;
    navigate: (r: CatalogDestination) => void;
    onError: (e: unknown) => void;
};
type Page = { Items: CatalogItem[] };
/** The view each library is on while it can be gone back to; a library opened afresh starts where the setting says. */
const memo = new Map<string, { tab: string; genre?: string }>();
/** Recommended as it was left, so going back finds the same rows in the same places while it asks again. */
const shelves = new Map<string, Row[]>();
const withoutTitle = (rows: Row[], out: CatalogItem) =>
    rows
        .map((r) =>
            // Not shown: stable row key suffix.
            r.key.endsWith(":Continue watching")
                ? { ...r, items: r.items.filter((i) => i.Id !== out.Id) }
                : r,
        )
        .filter((r) => r.items.length);
onWatchingChanged(({ item, out }) => {
    if (out)
        for (const [key, rows] of shelves)
            shelves.set(key, withoutTitle(rows, item));
});
/** Opening a library, as opposed to going back to it (SET-28, "Open libraries on"). */
export function openedAfresh(id: string) {
    for (const kept of [memo, shelves])
        for (const key of kept.keys())
            if (JSON.parse(key)[2] === id) kept.delete(key);
    try {
        for (const key of Object.keys(sessionStorage))
            if (
                key.startsWith(lastTabs) &&
                JSON.parse(key.slice(lastTabs.length))[2] === id
            )
                sessionStorage.removeItem(key);
    } catch {}
}
const lastTabs = "pictureshow.library-tab:";
const lastTabKey = (key: string) => lastTabs + key;
/** Signing out or removing someone takes along where they left each library. */
export function forgetLibraryTabs(account: Account) {
    const own = JSON.stringify([account.server.id, account.user.Id]).slice(
        0,
        -1,
    );
    for (const kept of [memo, shelves])
        for (const key of kept.keys())
            if (key.startsWith(own)) kept.delete(key);
    try {
        for (const store of [localStorage, sessionStorage])
            for (const key of Object.keys(store))
                if (key.startsWith(lastTabs + own)) store.removeItem(key);
    } catch {
        /* A browser that can't remove them couldn't save them either. */
    }
}
/** The view a library was left on in this window, also after a reload. */
function tabNow(key: string): { tab: string; genre?: string } | undefined {
    const kept = memo.get(key);
    if (kept) return kept;
    try {
        const saved = JSON.parse(
            sessionStorage.getItem(lastTabKey(key)) ?? "null",
        );
        if (typeof saved?.tab === "string") return saved;
    } catch {}
}
function firstTab(key: string) {
    const { libraryOpens } = readPreferences();
    if (libraryOpens === "All") return "Library";
    try {
        const last = localStorage.getItem(lastTabKey(key));
        if (libraryOpens === "LastUsed" && last) return last;
    } catch {}
    return "Recommended";
}
function scope(client: Jellyfin, id: string) {
    return JSON.stringify([client.server.id, client.account!.user.Id, id]);
}
function scoped(path: string, params: Record<string, string>) {
    return path + "?" + new URLSearchParams(params);
}
function libraryTabLabel(tab: string): string {
    switch (tab) {
        case "Recommended":
            return tr("Recommended");
        case "Library":
            // For translators: a tab with every title of a library, beside Recommended, Collections and Genres.
            return trIn("titles", "All");
        case "Collections":
            return tr("Collections");
        case "Genres":
            return tr("Genres");
        default:
            return tab;
    }
}
export function libraryTabs(
    type: string | undefined,
    collections?: number,
    genres?: number,
) {
    return ["movies", "tvshows"].includes(type ?? "")
        ? [
              "Recommended",
              "Library",
              ...(collections ? ["Collections"] : []),
              ...(genres ? ["Genres"] : []),
          ]
        : [];
}
export function suggestionItems(
    suggested: CatalogItem[],
    popular: CatalogItem[],
    next: CatalogItem[],
    limit = 16,
) {
    const ids = new Set<string>(),
        names = new Set<string>();
    function pick(input: CatalogItem[], fallback: boolean) {
        return input
            .filter((i) => {
                if (
                    missing(i) ||
                    ids.has(i.Id) ||
                    (!fallback && i.UserData?.Played)
                )
                    return false;
                const name = JSON.stringify([
                    i.Type,
                    i.Name.trim().toLowerCase(),
                ]);
                if (!fallback && names.has(name)) return false;
                ids.add(i.Id);
                names.add(name);
                return true;
            })
            .slice(0, Math.max(0, limit));
    }
    const wanted = pick([...suggested, ...popular], false);
    return wanted.length ? wanted : pick(next, true);
}
type Suggested = { upNext?: CatalogItem[]; ideas?: CatalogItem[] };
export function SearchSuggestions({ client, navigate, onError }: Props) {
    const { prefs } = useHomePreferences(client, onError);
    // Not there yet, or what stood here when the viewer was last on this page.
    const kept = suggested.get(accountKey(client.account!)) as
        Suggested | undefined;
    const [upNext, setUpNext] = useState(kept?.upNext),
        [ideas, setIdeas] = useState(kept?.ideas),
        [failed, setFailed] = useState(false),
        [attempt, retry] = useState(0);
    useEffect(() => {
        let live = true;
        const key = accountKey(client.account!),
            keep = (part: Partial<Suggested>) =>
                suggested.set(key, {
                    ...(suggested.get(key) as Suggested | undefined),
                    ...part,
                }),
            next = client
                .catalog<Page>(
                    scoped("Shows/NextUp", {
                        limit: "24",
                        ...nextUpParameters(prefs.nextUp),
                    }),
                )
                .then(({ Items: c = [] }) => {
                    if (!live) return;
                    const items = c
                        .filter(
                            (i, at) =>
                                !missing(i) &&
                                // HOME-32: out of Continue watching is out of this row too.
                                !Object.hasOwn(
                                    prefs.putAway,
                                    i.SeriesId ?? "",
                                ) &&
                                !prefs.hiddenSeries.includes(
                                    i.SeriesId ?? "",
                                ) &&
                                c.findIndex((j) => j.Id === i.Id) === at,
                        )
                        .slice(0, 12);
                    keep({ upNext: items });
                    setUpNext(items);
                }),
            picks = [
                client.catalog<Page>(
                    scoped("Items/Suggestions", {
                        type: "Movie,Series",
                        limit: "16",
                        fields: catalogFields,
                    }),
                ),
                client.catalog<Page>(
                    "Items?recursive=true&includeItemTypes=Movie,Series&isPlayed=false&sortBy=CommunityRating,DateCreated&sortOrder=Descending&limit=16",
                ),
            ],
            found = Promise.allSettled(picks).then((rs) => {
                if (!live || rs.every((r) => r.status === "rejected")) return;
                const [a, b] = rs.map((r) =>
                        r.status === "fulfilled" ? (r.value.Items ?? []) : [],
                    ),
                    items = suggestionItems(a, b, []);
                keep({ ideas: items });
                // The server picks others each time. Those on screen stay; the new ones are for the next visit.
                setIdeas((shown) => (shown?.length ? shown : items));
            });
        void Promise.allSettled([next, found, ...picks]).then((rs) => {
            if (!live) return;
            setUpNext((v) => v ?? []);
            setIdeas((v) => v ?? []);
            setFailed(
                [rs[0], ...rs.slice(2)].every((r) => r.status === "rejected"),
            );
        });
        return () => {
            live = false;
        };
    }, [
        client,
        attempt,
        prefs.nextUp.days,
        prefs.nextUp.rewatches,
        prefs.putAway,
        prefs.hiddenSeries,
    ]);
    const rows = [
        {
            key: "search:upnext",
            title: tr("Next up"),
            items: upNext,
            shape: "wide" as const,
        },
        {
            key: "search:suggested",
            title: tr("Suggested for you"),
            items: ideas,
            shape: "poster" as const,
        },
    ];
    return (
        <>
            {rows.map(({ items, shape, ...r }) =>
                items ? (
                    !!items.length && (
                        <Cards
                            key={r.key}
                            row={{ ...r, items }}
                            client={client}
                            navigate={navigate}
                            onError={onError}
                        />
                    )
                ) : (
                    <Waiting key={r.key} as="row" shape={shape}>
                        {tr("Loading titles…")}
                    </Waiting>
                ),
            )}
            {failed && (
                <button onClick={() => retry((v) => v + 1)}>
                    {tr("Retry suggestions")}
                </button>
            )}
        </>
    );
}
type Speech = {
    start(): void;
    abort(): void;
    onresult:
        | ((e: {
              results: ArrayLike<ArrayLike<{ transcript: string }>>;
          }) => void)
        | null;
    onerror: ((e: { error: string }) => void) | null;
    onend: (() => void) | null;
};
export function SearchMicrophone({
    onQuery,
}: {
    onQuery: (value: string) => void;
}) {
    const w = window as Window & {
        SpeechRecognition?: new () => Speech;
        webkitSpeechRecognition?: new () => Speech;
    };
    const ctor = w.SpeechRecognition ?? w.webkitSpeechRecognition;
    const ref = useRef<Speech | null>(null),
        [active, setActive] = useState(false),
        [message, setMessage] = useState("");
    useEffect(
        () => () => {
            if (ref.current) {
                ref.current.onresult = null;
                ref.current.onerror = null;
                ref.current.onend = null;
                ref.current.abort();
            }
        },
        [],
    );
    if (!ctor || !window.isSecureContext) return null;
    return (
        <>
            <button
                type="button"
                aria-label={active ? tr("Stop listening") : tr("Voice search")}
                title={active ? tr("Stop listening") : tr("Voice search")}
                aria-pressed={active}
                onClick={() => {
                    if (ref.current) {
                        ref.current.abort();
                        return;
                    }
                    const speech = new ctor();
                    ref.current = speech;
                    setMessage("");
                    speech.onresult = (e) => {
                        const v = voiceQuery(
                            Array.from(e.results).flatMap((row) =>
                                Array.from(row, (r) => r.transcript),
                            ),
                        );
                        if (v) onQuery(v);
                    };
                    speech.onerror = (e) => {
                        if (e.error !== "aborted")
                            setMessage(
                                e.error === "not-allowed"
                                    ? tr(
                                          "Microphone access was denied. Type your search.",
                                      )
                                    : tr(
                                          "Voice search is unavailable. Type your search.",
                                      ),
                            );
                    };
                    speech.onend = () => {
                        ref.current = null;
                        setActive(false);
                    };
                    try {
                        speech.start();
                        setActive(true);
                    } catch {
                        ref.current = null;
                        setMessage(
                            tr(
                                "Voice search is unavailable. Type your search.",
                            ),
                        );
                    }
                }}
            >
                <Icon name="mic" />
            </button>
            {message && <span role="status">{message}</span>}
        </>
    );
}
export function LibrarySections({
    client,
    parent,
    navigate,
    onError,
    renderGrid,
}: Props & {
    parent: CatalogItem;
    renderGrid: (genre?: string) => React.ReactNode;
}) {
    const { prefs, ready } = useHomePreferences(client, onError);
    const key = scope(client, parent.Id),
        enabled =
            ["CollectionFolder", "UserView"].includes(parent.Type) &&
            ["movies", "tvshows"].includes(parent.CollectionType ?? "");
    const [featured, feature] = useState<CatalogItem>();
    const [tab, setTab] = useState(() => tabNow(key)?.tab ?? firstTab(key)),
        [genre, setGenre] = useState(() => tabNow(key)?.genre),
        [collections, setCollections] = useState<CatalogItem[]>([]),
        [genres, setGenres] = useState<CatalogItem[]>([]),
        [rows, setRows] = useState<Row[]>(() => shelves.get(key) ?? []),
        [error, setError] = useState(false),
        [busy, setBusy] = useState(false),
        [attempt, retry] = useState(0);
    const type = parent.CollectionType === "movies" ? "Movie" : "Series";
    useEffect(() => {
        if (!enabled) return;
        let live = true;
        const load = (path: string, params: Record<string, string>) =>
            client
                .catalog<Page>(scoped(path, { parentId: parent.Id, ...params }))
                .then((v) => v.Items ?? []);
        Promise.allSettled([
            load("Items", {
                recursive: "true",
                includeItemTypes: "BoxSet",
                sortBy: "SortName",
                limit: "200",
                fields: "Settings",
            }),
            load("Genres", {
                includeItemTypes: type,
                sortBy: "SortName",
                limit: "500",
            }),
        ]).then(([a, b]) => {
            if (!live) return;
            const sets = a.status === "fulfilled" ? a.value : [],
                kinds = b.status === "fulfilled" ? b.value : [];
            setCollections(sets);
            setGenres(kinds);
            // Where it was left may be gone by now, or not answer today.
            setTab((t) =>
                libraryTabs(
                    parent.CollectionType,
                    sets.length,
                    kinds.length,
                ).includes(t)
                    ? t
                    : "Recommended",
            );
        });
        return () => {
            live = false;
        };
    }, [key, enabled, type, client]);
    useEffect(() => {
        if (!enabled || tab !== "Recommended") return;
        let live = true;
        setBusy(true);
        setError(false);
        const left = shelves.get(key);
        setRows(left ?? []);
        feature(undefined);
        const row = async (
            id: string,
            title: string,
            params: Record<string, string>,
        ) => ({
            title,
            key: "lib:" + parent.Id + ":" + id,
            items:
                (
                    await client.catalog<Page>(
                        scoped("Items", {
                            parentId: parent.Id,
                            recursive: "true",
                            includeItemTypes: type,
                            limit: "16",
                            fields: catalogFields,
                            ...params,
                        }),
                    )
                ).Items ?? [],
        });
        const progress = async (path: string, id: string, title: string) => {
            const data = await client.catalog<Page>(
                scoped(path, {
                    parentId: parent.Id,
                    limit: "16",
                    fields: catalogFields,
                    ...(path === "UserItems/Resume"
                        ? { mediaTypes: "Video" }
                        : nextUpParameters(prefs.nextUp)),
                }),
            );
            return [
                {
                    title,
                    key: "lib:" + parent.Id + ":" + id,
                    items: (data.Items ?? []).filter(
                        (i) =>
                            i.Type ===
                                (type === "Movie" ? "Movie" : "Episode") &&
                            !missing(i),
                    ),
                },
            ];
        };
        const going = progress(
            "UserItems/Resume",
            // Not shown: stable row key.
            "Continue watching",
            tr("Continue watching"),
        );
        const reads: Promise<Row[]>[] = [
            going,
            ...(type === "Series"
                ? [
                      // A show stands in one of the two rows, not in both (BROWSE-08).
                      progress(
                          "Shows/NextUp",
                          // Not shown: stable row key.
                          "Next up",
                          tr("Next up"),
                      ).then(async ([r]) => {
                          const [resumed] = await going.catch(() => []);
                          return [
                              {
                                  ...r,
                                  items: nextUpBesideResume(
                                      resumed?.items ?? [],
                                      r.items,
                                  ),
                              },
                          ];
                      }),
                  ]
                : []),
            row(
                // Not shown: stable row key.
                "Recently added",
                tr("Recently added"),
                {
                    sortBy: "DateCreated",
                    sortOrder: "Descending",
                },
            ).then((r) => [r]),
            row(
                // Not shown: stable row key.
                "Recently released",
                tr("Recently released"),
                {
                    sortBy: "PremiereDate",
                    sortOrder: "Descending",
                },
            ).then((r) => [r]),
            row(
                // Not shown: stable row key.
                "Top rated unwatched",
                tr("Top rated unwatched"),
                {
                    sortBy: "CommunityRating",
                    sortOrder: "Descending",
                    isPlayed: "false",
                },
            ).then((r) => [r]),
            row(
                // Not shown: stable row key.
                "Favorites",
                tr("Favorites"),
                { isFavorite: "true", sortBy: "SortName" },
            ).then((r) => [r]),
        ];
        for (const source of personalRows(client, prefs, parent))
            reads.push(source.load());
        // Top to bottom: a row waits for those above it, so nothing on screen moves and the keys start on the first.
        void (async () => {
            const settled = reads.map((read) =>
                read.then(
                    (result) => result,
                    () => undefined,
                ),
            );
            const shown: Row[] = [];
            let failed = false;
            for (const read of settled) {
                const result = await read;
                if (!live) return;
                if (!result) {
                    failed = true;
                    setError(true);
                    continue;
                }
                shown.push(...result.filter((r) => r.items.length));
                if (!left) setRows([...shown]);
            }
            if (!failed) {
                shelves.set(key, shown);
                setRows(shown);
            }
            setBusy(false);
        })();
        return () => {
            live = false;
        };
    }, [key, enabled, type, tab, attempt, client, prefs]);
    useEffect(() => {
        const moved = (event: Event) => {
            const { item, out } = (event as CustomEvent<WatchingChange>).detail;
            if (out) setRows((r) => withoutTitle(r, item));
            retry((n) => n + 1);
        };
        window.addEventListener(WATCHING_CHANGED, moved);
        return () => window.removeEventListener(WATCHING_CHANGED, moved);
    }, []);
    // Genres opens on one, not on an empty page.
    useEffect(() => {
        if (tab === "Genres" && !genre && genres.length)
            choose("Genres", genres[0].Name);
    }, [tab, genre, genres]);
    if (!enabled) return <>{renderGrid()}</>;
    function choose(next: string, g?: string) {
        const now = { tab: next, genre: g };
        memo.set(key, now);
        try {
            sessionStorage.setItem(lastTabKey(key), JSON.stringify(now));
        } catch {}
        try {
            localStorage.setItem(lastTabKey(key), next);
        } catch {}
        setTab(next);
        setGenre(g);
    }
    const tabs = libraryTabs(
        parent.CollectionType,
        collections.length,
        genres.length,
    );
    return (
        <>
            <div className="catalog-tabs" aria-label={tr("Library views")}>
                {tabs.map((t) => (
                    <button
                        key={t}
                        data-focus={"library-tab:" + t}
                        aria-pressed={tab === t}
                        onClick={() => choose(t)}
                    >
                        {libraryTabLabel(t)}
                    </button>
                ))}
            </div>
            {!ready ? (
                <Waiting>{tr("Loading library…")}</Waiting>
            ) : tab === "Library" ? (
                renderGrid()
            ) : tab === "Collections" ? (
                <Cards
                    client={client}
                    navigate={navigate}
                    onError={onError}
                    grid
                    row={{
                        key: "collections:" + parent.Id,
                        title: tr("Collections"),
                        items: collections,
                    }}
                />
            ) : tab === "Genres" ? (
                <>
                    <div
                        className="catalog-tabs"
                        aria-label={tr("Choose a genre")}
                    >
                        {genres.map((g) => (
                            <button
                                key={g.Id}
                                data-focus={"genre:" + g.Id}
                                aria-pressed={g.Name === genre}
                                onClick={() => choose("Genres", g.Name)}
                            >
                                {g.Name}
                            </button>
                        ))}
                    </div>
                    {genre && (
                        <React.Fragment key={genre}>
                            {renderGrid(genre)}
                        </React.Fragment>
                    )}
                </>
            ) : (
                <>
                    {rows.length > 0 && (
                        <div className="library-feature">
                            <HomeHero
                                client={client}
                                item={featured ?? rows[0].items[0]}
                                showLogo
                                showClock={false}
                                navigate={navigate}
                                onError={onError}
                            />
                        </div>
                    )}
                    {rows.map((r) => (
                        <Cards
                            key={r.key}
                            onCardFocus={(item) =>
                                feature(
                                    (r as PersonalRow).heroTitles?.[item.Id] ??
                                        item,
                                )
                            }
                            row={r}
                            captions={(r as PersonalRow).captions}
                            onChanged={() => retry((n) => n + 1)}
                            client={client}
                            navigate={navigate}
                            onError={onError}
                        />
                    ))}
                    {busy && !shelves.has(key) && (
                        <Waiting as="row">
                            {tr("Loading recommendations…")}
                        </Waiting>
                    )}
                    {error && (
                        <button onClick={() => retry((n) => n + 1)}>
                            {tr("Retry recommendations")}
                        </button>
                    )}
                    {!busy && !error && !rows.length && (
                        <p>{tr("No recommendations yet.")}</p>
                    )}
                </>
            )}
        </>
    );
}
