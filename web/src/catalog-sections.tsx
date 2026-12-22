/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
import { Icon } from "./icons";
import React, { useEffect, useRef, useState } from "react";
import { type Jellyfin, type Row } from "@pictureshow/core";
import { Cards, type CatalogItem, type CatalogDestination } from "./catalog";
import { HomeHero } from "./home";
import { personalRows, type PersonalRow } from "./personal-rows";
import { useHomePreferences } from "./home-store";
import { voiceQuery } from "../core/src/catalog-search";
import { catalogFields, missing } from "../core/src/discovery";
type Props = {
    client: Jellyfin;
    navigate: (r: CatalogDestination) => void;
    onError: (e: unknown) => void;
};
type Page = { Items: CatalogItem[] };
const memo = new Map<string, { tab: string; genre?: string }>();
function scope(client: Jellyfin, id: string) {
    return JSON.stringify([client.server.id, client.account!.user.Id, id]);
}
function scoped(path: string, params: Record<string, string>) {
    return path + "?" + new URLSearchParams(params);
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
export function SearchSuggestions({ client, navigate, onError }: Props) {
    const [rows, setRows] = useState<Row[]>([]),
        [failed, setFailed] = useState(false),
        [attempt, retry] = useState(0);
    useEffect(() => {
        let live = true;
        Promise.allSettled([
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
            client.catalog<Page>("Shows/NextUp?limit=24"),
        ]).then((rs) => {
            if (!live) return;
            const [a, b, c] = rs.map((r) =>
                r.status === "fulfilled" ? (r.value.Items ?? []) : [],
            );
            const next = c
                .filter(
                    (i, at) =>
                        !missing(i) && c.findIndex((j) => j.Id === i.Id) === at,
                )
                .slice(0, 12);
            setRows(
                [
                    { key: "search:upnext", title: "Up next", items: next },
                    {
                        key: "search:suggested",
                        title: "Suggested for you",
                        items: suggestionItems(a, b, []),
                    },
                ].filter((r) => r.items.length),
            );
            setFailed(rs.every((r) => r.status === "rejected"));
        });
        return () => {
            live = false;
        };
    }, [client, attempt]);
    return (
        <>
            {rows.map((r) => (
                <Cards
                    key={r.key}
                    row={r}
                    client={client}
                    navigate={navigate}
                    onError={onError}
                />
            ))}
            {failed && (
                <button onClick={() => retry((v) => v + 1)}>
                    Retry suggestions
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
                aria-label={active ? "Stop listening" : "Voice search"}
                title={active ? "Stop listening" : "Voice search"}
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
                                    ? "Microphone access was denied. Type your search."
                                    : "Voice search is unavailable. Type your search.",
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
                            "Voice search is unavailable. Type your search.",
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
    const [tab, setTab] = useState(memo.get(key)?.tab ?? "Library"),
        [genre, setGenre] = useState(memo.get(key)?.genre),
        [collections, setCollections] = useState<CatalogItem[]>([]),
        [genres, setGenres] = useState<CatalogItem[]>([]),
        [rows, setRows] = useState<Row[]>([]),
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
            if (live) {
                setCollections(a.status === "fulfilled" ? a.value : []);
                setGenres(b.status === "fulfilled" ? b.value : []);
            }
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
        setRows([]);
        feature(undefined);
        const row = async (title: string, params: Record<string, string>) => ({
            title,
            key: "lib:" + parent.Id + ":" + title,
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
        const progress = async (path: string, title: string) => {
            const data = await client.catalog<Page>(
                scoped(path, {
                    parentId: parent.Id,
                    limit: "16",
                    fields: catalogFields,
                    ...(path === "UserItems/Resume"
                        ? { mediaTypes: "Video" }
                        : {}),
                }),
            );
            return [
                {
                    title,
                    key: "lib:" + parent.Id + ":" + title,
                    items: (data.Items ?? []).filter(
                        (i) =>
                            i.Type ===
                                (type === "Movie" ? "Movie" : "Episode") &&
                            !missing(i),
                    ),
                },
            ];
        };
        const reads: Promise<Row[]>[] = [
            progress("UserItems/Resume", "Continue watching"),
            ...(type === "Series" ? [progress("Shows/NextUp", "Next up")] : []),
            row("Recently added", {
                sortBy: "DateCreated",
                sortOrder: "Descending",
            }).then((r) => [r]),
            row("Recently released", {
                sortBy: "PremiereDate",
                sortOrder: "Descending",
            }).then((r) => [r]),
            row("Top rated unwatched", {
                sortBy: "CommunityRating",
                sortOrder: "Descending",
                isPlayed: "false",
            }).then((r) => [r]),
            row("Favorites", { isFavorite: "true", sortBy: "SortName" }).then(
                (r) => [r],
            ),
        ];
        for (const source of personalRows(client, prefs, parent))
            reads.push(source.load());
        const grouped: Row[][] = [];
        let remaining = reads.length;
        reads.forEach((promise, index) =>
            promise
                .then((result) => {
                    if (live) {
                        grouped[index] = result;
                        setRows(grouped.flat().filter((r) => r.items.length));
                    }
                })
                .catch(() => {
                    if (live) setError(true);
                })
                .finally(() => {
                    if (live && --remaining === 0) setBusy(false);
                }),
        );
        return () => {
            live = false;
        };
    }, [key, enabled, type, tab, attempt, client, prefs]);
    // Genres opens on one, not on an empty page.
    useEffect(() => {
        if (tab === "Genres" && !genre && genres.length)
            choose("Genres", genres[0].Name);
    }, [tab, genre, genres]);
    if (!enabled) return <>{renderGrid()}</>;
    function choose(next: string, g?: string) {
        memo.set(key, { tab: next, genre: g });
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
            <div className="catalog-tabs" aria-label="Library views">
                {tabs.map((t) => (
                    <button
                        key={t}
                        data-focus={"library-tab:" + t}
                        aria-pressed={tab === t}
                        onClick={() => choose(t)}
                    >
                        {t === "Library" ? "All" : t}
                    </button>
                ))}
            </div>
            {!ready ? (
                <p role="status">Loading library…</p>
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
                        title: "Collections",
                        items: collections,
                    }}
                />
            ) : tab === "Genres" ? (
                <>
                    <div className="catalog-tabs" aria-label="Choose a genre">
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
                            client={client}
                            navigate={navigate}
                            onError={onError}
                        />
                    ))}
                    {busy && <p role="status">Loading recommendations…</p>}
                    {error && (
                        <button onClick={() => retry((n) => n + 1)}>
                            Retry recommendations
                        </button>
                    )}
                    {!busy && !error && !rows.length && (
                        <p>No recommendations yet.</p>
                    )}
                </>
            )}
        </>
    );
}
