/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
// BROWSE-06 and BROWSE-12: a video playlist's page and a collection's, and what plays from them.
import React, { useEffect, useRef, useState } from "react";
import {
    encode,
    resumeStartMs,
    type Item,
    type Jellyfin,
} from "@pictureshow/core";
import {
    cardProgress,
    runtimeLabel,
    spokenLength,
} from "../core/src/catalog-presentation";
import {
    episodeMarker,
    episodeTitle,
    missingLabel,
} from "../core/src/detail-family";
import {
    LIST_LIMIT,
    listQueue,
    playsInList,
} from "../core/src/title-lists";
import { hasCardMenu, openCardMenu, useCardHold } from "./card-menu";
import {
    imagePath,
    PrivateImage,
    RetryNotice,
    type CatalogDestination,
    type CatalogItem,
} from "./catalog";
import { useHomePreferences } from "./home-store";
import { Icon } from "./icons";
import { defaultDescending } from "./library-browse";
import { projectCompletion } from "./completion-intents";
import { Lengths } from "./title-parts";

type Page = { Items: CatalogItem[]; TotalRecordCount?: number };
const PAGE = 200,
    MOST = 2000,
    FIELDS =
        "Overview,PrimaryImageAspectRatio,ChildCount,RecursiveItemCount,ProductionYear";
/** A playlist's orders; the first is how its owner made it. */
const ORDERS: [sort: string, label: string][] = [
    ["", "Playlist order"],
    ["SortName", "Title"],
    ["PremiereDate", "Release date"],
    ["Runtime", "Length"],
    ["DateCreated", "Date added"],
];
const read = (client: Jellyfin, values: Record<string, string>) =>
    client.catalog<Page>("Items?" + new URLSearchParams(values));
/** What each list held when it was last on screen, so going back finds it in place. */
const kept = new Map<string, CatalogItem[]>();

export type TitleList = ReturnType<typeof useTitleList>;
/** All titles of a playlist or collection, in its own order until the viewer picks another. */
export function useTitleList(
    client: Jellyfin,
    id: string,
    type: "Playlist" | "BoxSet" | undefined,
    onError: (error: unknown) => void,
) {
    const { prefs, ready, change } = useHomePreferences(client, onError),
        orderKey = id + ":order",
        order = type === "Playlist" ? prefs.libraries[orderKey] : undefined,
        sort = order?.sortBy ?? "",
        descending = !!sort && !!order?.descending,
        key = [client.server.id, client.account!.user.Id, id, sort, descending]
            .map(String)
            .join(":");
    const [state, setState] = useState<{
            key: string;
            titles: CatalogItem[];
            total: number;
            done: boolean;
            error: string;
        }>(),
        [attempt, setAttempt] = useState(0),
        whole = useRef<Promise<CatalogItem[]>>(Promise.resolve([]));
    const waits = type === "Playlist" && !ready;
    useEffect(() => {
        if (!type || waits) return;
        let live = true;
        const before = kept.get(key);
        setState((s) =>
            s?.key === key
                ? { ...s, error: "" }
                : {
                      key,
                      titles: before ?? [],
                      total: before?.length ?? 0,
                      done: !!before,
                      error: "",
                  },
        );
        whole.current = (async () => {
            const titles: CatalogItem[] = [];
            for (;;) {
                const page = await read(client, {
                        parentId: id,
                        // Asked for without an order, the server gives the list's own.
                        ...(sort
                            ? {
                                  sortBy: sort,
                                  sortOrder: descending
                                      ? "Descending"
                                      : "Ascending",
                              }
                            : {}),
                        startIndex: String(titles.length),
                        limit: String(PAGE),
                        enableTotalRecordCount: "true",
                        fields: FIELDS,
                    }),
                    total = page.TotalRecordCount;
                titles.push(...page.Items);
                const done =
                    !page.Items.length ||
                    titles.length >= MOST ||
                    (total === undefined
                        ? page.Items.length < PAGE
                        : titles.length >= total);
                if (live && (done || !before))
                    setState({
                        key,
                        titles: [...titles],
                        total: total ?? titles.length,
                        done,
                        error: "",
                    });
                if (done) {
                    kept.set(key, titles);
                    return titles;
                }
                if (!live) return titles;
            }
        })();
        whole.current.catch((e) => {
            if (!live) return;
            setState((s) => ({
                key,
                titles: s?.titles ?? [],
                total: s?.total ?? 0,
                done: true,
                error:
                    e instanceof Error
                        ? e.message
                        : "The server didn't answer. Try again.",
            }));
        });
        return () => {
            live = false;
        };
    }, [client, key, type, waits, attempt]);
    const now = state?.key === key ? state : undefined;
    return {
        titles: now?.titles ?? [],
        total: now?.total ?? 0,
        done: now?.done ?? false,
        error: now?.error ?? "",
        sort,
        descending,
        /** Its own order isn't a choice to keep: it follows the list when its owner moves things. */
        setOrder: (sortBy: string, down = defaultDescending(sortBy)) =>
            change((p) => {
                const { [orderKey]: _, ...libraries } = p.libraries;
                return {
                    ...p,
                    libraries: sortBy
                        ? { ...libraries, [orderKey]: { sortBy, descending: down } }
                        : libraries,
                };
            }),
        retry: () => setAttempt((n) => n + 1),
        whole: () => whole.current,
    };
}

/** The episodes of a show or season in order, its specials left out unless it has nothing else. */
async function episodesOf(client: Jellyfin, id: string) {
    const { Items } = await read(client, {
            parentId: id,
            includeItemTypes: "Episode",
            recursive: "true",
            isMissing: "false",
            sortBy: "ParentIndexNumber,IndexNumber,SortName",
            sortOrder: "Ascending",
            limit: String(LIST_LIMIT),
            fields: "Overview",
        }),
        regular = Items.filter((e) => e.ParentIndexNumber !== 0);
    return regular.length ? regular : Items;
}
/** What plays from `titles`, with the row each came from. */
async function queueOf(client: Jellyfin, titles: CatalogItem[], from: number) {
    const rows = new Map<Item, number>(),
        open: CatalogItem[] = [];
    for (let i = from; i < titles.length && open.length < LIST_LIMIT; i++)
        for (const title of ["Series", "Season"].includes(titles[i].Type)
            ? await episodesOf(client, titles[i].Id)
            : [titles[i]]) {
            // A title can stand in a list twice; each stands for its own row.
            const own = { ...title };
            rows.set(own, i);
            open.push(own);
        }
    const queue = listQueue(open);
    return { queue, rows: queue.map((t) => rows.get(t)!) };
}
function shuffled<T>(titles: T[]) {
    const mixed = [...titles];
    for (let i = mixed.length - 1; i > 0; i--) {
        const j = Math.floor(Math.random() * (i + 1));
        [mixed[i], mixed[j]] = [mixed[j], mixed[i]];
    }
    return mixed;
}
const rowKey = (place: number, item: Item) => `list:${place}:${item.Id}`;

/** Starts a list: from its first title, from one of its rows, or in no order. */
export async function startList(
    client: Jellyfin,
    parent: CatalogItem,
    titles: CatalogItem[],
    navigate: (route: CatalogDestination) => void,
    how: { row?: number; shuffle?: boolean } = {},
) {
    const list = how.shuffle ? shuffled(titles) : titles,
        { queue, rows } = await queueOf(client, list, how.row ?? 0);
    if (!queue.length) return false;
    navigate({
        kind: "player",
        item: queue[0],
        // A shuffle starts its first title afresh; an order goes on where the viewer left it.
        start: how.shuffle
            ? 0
            : resumeStartMs(queue[0].UserData?.PlaybackPositionTicks ?? 0) /
              1000,
        queue: {
            ids: queue.map((t) => t.Id),
            titles: queue,
            index: 0,
            name: parent.Name,
            // Started from a row, Back stands on the row of the title reached.
            keys:
                how.row === undefined
                    ? undefined
                    : rows.map((place) => rowKey(place, titles[place])),
        },
    });
    return true;
}

export function ListButtons({
    client,
    parent,
    list,
    navigate,
    onError,
    shuffle,
}: {
    client: Jellyfin;
    parent: CatalogItem;
    list: TitleList;
    navigate: (route: CatalogDestination) => void;
    onError: (error: unknown) => void;
    /** A collection's shuffle is the server's: it reaches into every show. */
    shuffle?: () => Promise<boolean>;
}) {
    const [busy, setBusy] = useState<"play" | "shuffle">(),
        [note, setNote] = useState("");
    async function run(kind: "play" | "shuffle") {
        if (busy) return;
        setBusy(kind);
        setNote("");
        try {
            const started =
                kind === "shuffle" && shuffle
                    ? await shuffle()
                    : await startList(
                          client,
                          parent,
                          await list.whole(),
                          navigate,
                          { shuffle: kind === "shuffle" },
                      );
            if (!started) setNote("Nothing here can be played.");
        } catch (e) {
            setNote(
                e instanceof Error
                    ? e.message
                    : "The server didn't answer. Try again.",
            );
            onError(e);
        } finally {
            setBusy(undefined);
        }
    }
    return (
        <>
            <button
                className="primary"
                data-focus="queue-play"
                data-autofocus
                aria-busy={busy === "play" || undefined}
                onClick={() => void run("play")}
            >
                <Icon name="play" />
                <span>{busy === "play" ? "Starting…" : "Play"}</span>
            </button>
            <button
                className="action-tile"
                data-focus="queue-shuffle"
                aria-busy={busy === "shuffle" || undefined}
                onClick={() => void run("shuffle")}
            >
                <span className="action-mark" aria-hidden="true">
                    {busy === "shuffle" ? (
                        <span className="catalog-requested-spinner" />
                    ) : (
                        <Icon name="shuffle" />
                    )}
                </span>
                <span className="action-word">Shuffle</span>
            </button>
            {note && (
                <p role="alert" className="catalog-queue-error">
                    {note}
                </p>
            )}
        </>
    );
}

export function ListOrder({ list }: { list: TitleList }) {
    return (
        <div className="list-order">
            <span className="sort-field">
                <Icon name="sort" />
                <select
                    aria-label="Sort by"
                    title="Sort by"
                    data-focus="list-sort"
                    value={list.sort}
                    onChange={(e) => list.setOrder(e.target.value)}
                >
                    {ORDERS.map(([sort, label]) => (
                        <option key={sort} value={sort}>
                            {label}
                        </option>
                    ))}
                </select>
            </span>
            {list.sort && (
                <button
                    className="tool-button"
                    data-focus="list-direction"
                    aria-label={`Sort ${list.descending ? "descending" : "ascending"}. Change direction`}
                    aria-pressed={list.descending}
                    onClick={() => list.setOrder(list.sort, !list.descending)}
                >
                    <Icon name={list.descending ? "arrow-down" : "arrow-up"} />
                </button>
            )}
        </div>
    );
}

/** A playlist's titles, numbered; a row plays the list from there. */
export function ListRows({
    client,
    parent,
    list,
    navigate,
    onError,
}: {
    client: Jellyfin;
    parent: CatalogItem;
    list: TitleList;
    navigate: (route: CatalogDestination) => void;
    onError: (error: unknown) => void;
}) {
    const [note, setNote] = useState(""),
        [at, setAt] = useState<number>(),
        // What a row's menu changed stands until the list is read again.
        [own, setOwn] = useState(new Map<Item, CatalogItem>()),
        starting = useRef(false),
        holding = useCardHold();
    async function play(place: number) {
        if (starting.current) return;
        starting.current = true;
        setNote("");
        try {
            if (
                !(await startList(
                    client,
                    parent,
                    await list.whole(),
                    navigate,
                    { row: place },
                ))
            )
                setNote("Nothing here can be played.");
        } catch (e) {
            setNote(e instanceof Error ? e.message : "Try again.");
            onError(e);
        } finally {
            starting.current = false;
        }
    }
    return (
        <section className="title-list" aria-label="Titles">
            {note && <p role="alert">{note}</p>}
            {list.error && (
                <RetryNotice error={list.error} retry={list.retry} />
            )}
            <ol>
                {list.titles.map((raw, place) => {
                    const item = projectCompletion(
                            client,
                            own.get(raw) ?? raw,
                        ),
                        art = imagePath(item, 480, true),
                        length = runtimeLabel(item.RunTimeTicks),
                        about =
                            item.Type === "Episode"
                                ? [item.SeriesName, episodeMarker(item)]
                                : [item.ProductionYear],
                        line = [...about, missingLabel(item)]
                            .filter(Boolean)
                            .join(" · "),
                        fraction = cardProgress(item),
                        watched = item.UserData?.Played === true,
                        menu = hasCardMenu(item),
                        open = (card: HTMLElement) =>
                            openCardMenu({
                                item,
                                card,
                                inWatching: false,
                                changed: (next) =>
                                    setOwn((was) =>
                                        new Map(was).set(raw, next),
                                    ),
                                play: () => void play(place),
                            });
                    return (
                        <li key={place + ":" + item.Id}>
                            <button
                                className="title-row"
                                data-focus={rowKey(place, item)}
                                aria-label={[
                                    `${place + 1}. ${episodeTitle(item)}`,
                                    line,
                                    length && spokenLength(length),
                                    watched && "Watched",
                                ]
                                    .filter(Boolean)
                                    .join(", ")}
                                onFocus={() => setAt(place)}
                                {...(menu ? holding.hold(open) : {})}
                                onClick={() => {
                                    if (holding.held()) return;
                                    if (playsInList(item)) void play(place);
                                    else
                                        navigate({
                                            kind: "detail",
                                            id: item.Id,
                                        });
                                }}
                            >
                                <span className="title-row-number">
                                    {place + 1}
                                </span>
                                <span className="title-row-art">
                                    {art && (
                                        <PrivateImage
                                            client={client}
                                            path={art}
                                            lazy
                                        />
                                    )}
                                    {fraction != null && (
                                        <progress
                                            aria-hidden="true"
                                            max={1}
                                            value={fraction}
                                        />
                                    )}
                                    {watched && (
                                        <span
                                            className="catalog-badges"
                                            aria-hidden="true"
                                        >
                                            ✓
                                        </span>
                                    )}
                                </span>
                                <span className="title-row-words">
                                    <span className="title-row-name">
                                        {episodeTitle(item)}
                                    </span>
                                    {line && <small>{line}</small>}
                                </span>
                                <span className="title-row-length">
                                    <Lengths>{length ?? ""}</Lengths>
                                </span>
                            </button>
                            {menu && (
                                <button
                                    className="card-more"
                                    aria-label="More options"
                                    aria-description={episodeTitle(item)}
                                    aria-haspopup="dialog"
                                    title="More options"
                                    tabIndex={at === place ? 0 : -1}
                                    onClick={(e) =>
                                        open(
                                            e.currentTarget
                                                .previousElementSibling as HTMLElement,
                                        )
                                    }
                                >
                                    <Icon name="more" />
                                </button>
                            )}
                        </li>
                    );
                })}
            </ol>
            {!list.done && <p role="status">Loading titles…</p>}
        </section>
    );
}
