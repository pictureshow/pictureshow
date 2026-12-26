/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
// BROWSE-06 and BROWSE-12: a video playlist's page and a collection's, and what plays from them.
import { Waiting } from "./waiting";
import React, { useEffect, useRef, useState } from "react";
import {
    ClientError,
    encode,
    tr,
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
    ListReader,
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
import type { HomePreferences } from "../core/src/home-editor";
import { pageInFront } from "./front";
import { useHomePreferences } from "./home-store";
import { resumeRoute } from "./last-stop";
import { goOnReading, listStartFailed } from "./playing-list";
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
const ORDERS: [sort: string, label: () => string][] = [
    [
        "",
        () =>
            // For translators: the order of a list: as whoever made the playlist put it.
            tr("Playlist order"),
    ],
    [
        "SortName",
        () =>
            // For translators: the order of a list: by the names of the films and shows.
            tr("Title"),
    ],
    ["PremiereDate", () => tr("Release date")],
    [
        "Runtime",
        () =>
            // For translators: the order of a list: by how long each title runs.
            tr("Length"),
    ],
    ["DateCreated", () => tr("Date added")],
];
const read = (client: Jellyfin, values: Record<string, string>) =>
    client.catalog<Page>("Items?" + new URLSearchParams(values));
/** The order a viewer chose for a playlist; a collection always has its own. */
export function orderOf(
    prefs: Required<HomePreferences>,
    { Id, Type }: { Id: string; Type?: string },
) {
    const order =
            Type === "Playlist" ? prefs.libraries[Id + ":order"] : undefined,
        sort = order?.sortBy ?? "";
    return { sort, descending: !!sort && !!order?.descending };
}
/** Every title of a list, in its own order unless `sort` says another; `part` hears of each page as it comes. */
export async function readList(
    client: Jellyfin,
    id: string,
    sort = "",
    descending = false,
    part?: (titles: CatalogItem[], total: number, done: boolean) => boolean,
) {
    const titles: CatalogItem[] = [];
    for (;;) {
        const page = await read(client, {
                parentId: id,
                // Asked for without an order, the server gives the list's own.
                ...(sort
                    ? {
                          sortBy: sort,
                          sortOrder: descending ? "Descending" : "Ascending",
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
        const on = part?.([...titles], total ?? titles.length, done) ?? true;
        if (done || !on) return titles;
    }
}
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
        { sort, descending } = orderOf(prefs, { Id: id, Type: type }),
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
        whole = useRef<Promise<CatalogItem[]>>(Promise.resolve([])),
        reload = useRef(() => whole.current);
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
        reload.current = () => (whole.current = load());
        const load = () =>
            readList(client, id, sort, descending, (titles, total, done) => {
                if (live && (done || !before))
                    setState({ key, titles, total, done, error: "" });
                if (done) kept.set(key, titles);
                return live;
            });
        whole.current = load();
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
                        : tr("The server didn't answer. Try again."),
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
                        ? {
                              ...libraries,
                              [orderKey]: { sortBy, descending: down },
                          }
                        : libraries,
                };
            }),
        retry: () => setAttempt((n) => n + 1),
        whole: () => listToPlay(() => whole.current, reload.current),
    };
}

/** What can play in `titles` from one place on, with the parts of a show, season or collection among them. */
const listReader = (client: Jellyfin, titles: CatalogItem[], from: number) =>
    new ListReader(titles.slice(from), async (title, offset) => {
        const shows = ["Series", "Season"].includes(title.Type);
        try {
            const page = await read(client, {
                parentId: title.Id,
                includeItemTypes: shows ? "Episode" : "Movie,Episode,Video",
                recursive: "true",
                isMissing: "false",
                ...(shows && {
                    sortBy: "ParentIndexNumber,IndexNumber,SortName",
                    sortOrder: "Ascending",
                }),
                startIndex: String(offset),
                limit: String(PAGE),
                enableTotalRecordCount: "true",
                fields: "Overview",
            });
            return {
                items: page.Items,
                total: page.TotalRecordCount ?? offset + page.Items.length,
            };
        } catch {
            return null;
        }
    });
/** What a press says when the server can't give what plays; a sign-in that has ended says so itself. */
const startFailed = (error?: unknown) =>
    error instanceof ClientError && error.kind === "EXPIRED"
        ? error
        : new ClientError("NETWORK", listStartFailed());
/** A whole list for its Play: the server is asked twice before it is given up. */
export const listToPlay = (read: () => Promise<CatalogItem[]>, again = read) =>
    read()
        .catch(again)
        .catch((error) => {
            throw startFailed(error);
        });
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
    const inFront = pageInFront(),
        list = how.shuffle ? shuffled(titles) : titles,
        from = how.row ?? 0,
        reader = listReader(client, list, from),
        queue = listQueue(await reader.read(LIST_LIMIT)),
        // Started from a row, Back stands on the row of the title reached.
        keys =
            how.row === undefined
                ? undefined
                : (some: CatalogItem[]) =>
                      some.map((title) => {
                          const place = from + reader.places.get(title)!;
                          return rowKey(place, titles[place]);
                      });
    if (!inFront()) return true;
    // Another title never starts in place of one the server couldn't give.
    if (reader.failed) throw startFailed();
    if (!queue.length) return false;
    navigate({
        ...resumeRoute(client, queue[0]),
        // A shuffle starts its first title afresh; an order goes on where the viewer left it.
        ...(how.shuffle && { start: 0, resume: false }),
        queue: {
            ids: queue.map((t) => t.Id),
            titles: queue,
            index: 0,
            name: parent.Name,
            keys: keys?.(queue),
            // The list goes on past its first titles, however long a show inside it is.
            list:
                how.shuffle || reader.finished
                    ? undefined
                    : goOnReading(reader, queue, keys),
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
                          {
                              shuffle: kind === "shuffle",
                          },
                      );
            if (!started) setNote(tr("Nothing here can be played."));
        } catch (e) {
            setNote(
                e instanceof Error
                    ? e.message
                    : tr("The server didn't answer. Try again."),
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
                <span>{busy === "play" ? tr("Starting…") : tr("Play")}</span>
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
                <span className="action-word">{tr("Shuffle")}</span>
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
                    aria-label={tr("Sort by")}
                    title={tr("Sort by")}
                    data-focus="list-sort"
                    value={list.sort}
                    onChange={(e) => list.setOrder(e.target.value)}
                >
                    {ORDERS.map(([sort, label]) => (
                        <option key={sort} value={sort}>
                            {label()}
                        </option>
                    ))}
                </select>
            </span>
            {list.sort && (
                <button
                    className="tool-button"
                    data-focus="list-direction"
                    aria-label={
                        list.descending
                            ? tr("Sort descending. Change direction")
                            : tr("Sort ascending. Change direction")
                    }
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
                    {
                        row: place,
                    },
                ))
            )
                setNote(tr("Nothing here can be played."));
        } catch (e) {
            setNote(e instanceof Error ? e.message : tr("Try again."));
            onError(e);
        } finally {
            starting.current = false;
        }
    }
    return (
        <section className="title-list" aria-label={tr("Titles")}>
            {note && <p role="alert">{note}</p>}
            {list.error && (
                <RetryNotice error={list.error} retry={list.retry} />
            )}
            <ol>
                {list.titles.map((raw, place) => {
                    const item = projectCompletion(client, own.get(raw) ?? raw),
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
                                    watched && tr("Watched"),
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
                                    aria-label={tr("More options")}
                                    aria-description={episodeTitle(item)}
                                    aria-haspopup="dialog"
                                    title={tr("More options")}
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
            {!list.done &&
                (list.titles.length ? (
                    <p role="status" className="sr-only">
                        {tr("Loading titles…")}
                    </p>
                ) : (
                    <Waiting as="lines">{tr("Loading titles…")}</Waiting>
                ))}
        </section>
    );
}
