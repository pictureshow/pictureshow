/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
import { encode, Jellyfin, tr, trn } from "@pictureshow/core";
import { PrivateImage } from "./catalog-base";
import { Waiting } from "./waiting";
import React, { useCallback, useEffect, useRef, useState } from "react";
import { includesBoxSet } from "@pictureshow/core/parity";
import { filmography } from "../core/src/detail-family";
import { Icon } from "./icons";
import { useLastInput } from "./last-input";

import {
    JUMP_LETTERS,
    QUEUE_LIMIT,
    collectionPlayScope,
    constraintKeys,
    constraintLabel,
    filterParameters,
    filteredEmptyLabel,
    letterJump,
    libraryBrowseScope,
    normalizeFilters,
    sortDirectionLabel,
    titleCountLabel,
    gridMove,
    sortNamesParameters,
    sortLabels,
    sortHasDirection,
    defaultDescending,
    gridPosition,
    gridSortLabel,
    showLetterRail,
    withoutConstraint,
    type LibraryFilters,
} from "./library-browse";
import { pageInFront } from "./front";
import { useHomePreferences } from "./home-store";
import { resumeRoute } from "./last-stop";
import { FilterDialog } from "./library-filters";
import { LibraryViewButton, libraryLook } from "./library-view";
import type { LibraryDisplay } from "../core/src/home-editor";
import {
    CARD_FIELDS,
    SEARCH_FIELDS,
    playable,
    accountKey,
    errorText,
    query,
    catalog,
    notifyExpired,
    unique,
    isLibraryView,
    RetryNotice,
    type CatalogItem,
    type ItemPage,
    type Props,
} from "./catalog-base";
import { Cards } from "./cards";
function emptyContainerLabel(item: CatalogItem): string {
    if (item.Type === "CollectionFolder" || item.Type === "UserView")
        return tr("This library is empty.");
    switch (item.Type) {
        case "BoxSet":
            return tr("This collection is empty.");
        case "Folder":
        case "PhotoAlbum":
            return tr("This folder is empty.");
        case "Playlist":
            return tr("This playlist is empty.");
        case "Series":
            return tr("This series is empty.");
        case "Season":
            return tr("This season is empty.");
        case "Movie":
            return tr("This movie is empty.");
        case "Episode":
            return tr("This episode is empty.");
        case "Video":
            return tr("This video is empty.");
        case "Person":
            return tr("This person is empty.");
        default:
            return tr("This title is empty.");
    }
}
const PAGE_SIZE = 60;
const SORTS = Object.keys(sortLabels);
type BrowseState = {
    items: CatalogItem[];
    start: number;
    total?: number;
    done: boolean;
    sort: string;
    descending: boolean;
    filters: LibraryFilters;
};
const browseCache = new Map<string, BrowseState>();
function rememberedBrowse(key: string): BrowseState | undefined {
    const cached = browseCache.get(key);
    if (cached) return cached;
    try {
        const value = JSON.parse(
            sessionStorage.getItem(`pictureshow.browse:${key}`) ?? "null",
        );
        if (
            value &&
            SORTS.includes(value.sort) &&
            typeof value.descending === "boolean" &&
            Number.isSafeInteger(value.start) &&
            value.start >= 0
        )
            return {
                items: [],
                done: false,
                sort: value.sort,
                descending: value.descending,
                start: value.start,
                filters:
                    value.filters && typeof value.filters === "object"
                        ? normalizeFilters(value.filters)
                        : {},
            };
    } catch {}
    return;
}
/** The /Items query a library, collection or folder lists (BROWSE-01, 04). */
function browseQuery(
    parent: CatalogItem,
    sort: string,
    descending: boolean,
    filters: LibraryFilters,
) {
    const library = isLibraryView(parent);
    const scope = library
        ? libraryBrowseScope(parent.CollectionType)
        : { recursive: false };
    return {
        parentId: parent.Id,
        recursive: scope.recursive,
        includeItemTypes: scope.includeItemTypes,
        sortBy: sort,
        sortOrder: descending ? "Descending" : "Ascending",
        ...(library
            ? filterParameters(filters, parent.CollectionType === "tvshows")
            : {}),
    };
}
/** BROWSE-06: Play or Shuffle queues the page's titles in its order or at random. */
export async function startQueue(
    client: Jellyfin,
    parent: CatalogItem,
    navigate: Props["navigate"],
    shuffle: boolean,
    sort: string,
    descending: boolean,
    filters: LibraryFilters,
) {
    const scope = collectionPlayScope(parent.Type, parent.CollectionType),
        inFront = pageInFront();
    if (!scope) return false;
    const page = await catalog<ItemPage>(
        client,
        "Items?" +
            query({
                parentId: parent.Id,
                recursive: scope.recursive,
                includeItemTypes: scope.includeItemTypes,
                isMissing: false,
                sortBy: shuffle ? "Random" : sort,
                sortOrder: descending && !shuffle ? "Descending" : "Ascending",
                limit: QUEUE_LIMIT,
                fields: "Overview",
                ...(scope.filtered
                    ? filterParameters(
                          filters,
                          parent.CollectionType === "tvshows",
                      )
                    : {}),
            }),
    );
    const items = page.Items.filter(playable);
    if (!inFront()) return true;
    if (!items.length) return false;
    navigate({
        ...resumeRoute(client, items[0]),
        ...(shuffle && { start: 0, resume: false }),
        queue: {
            ids: items.map((i) => i.Id),
            titles: items,
            index: 0,
            name: parent.Name,
        },
    });
    return true;
}
/** BROWSE-13: one title that fits the filters, by chance; one not seen yet, unless the filters say something about that. */
async function anyTitle(
    client: Jellyfin,
    parent: CatalogItem,
    filters: LibraryFilters,
) {
    const ask = async (unseen: boolean) =>
        (
            await catalog<ItemPage>(
                client,
                "Items?" +
                    query({
                        ...browseQuery(parent, "Random", false, filters),
                        limit: 1,
                        enableTotalRecordCount: false,
                        ...(unseen && { isPlayed: false }),
                    }),
            )
        ).Items[0];
    const chosen = filters.watched || filters.unwatched || filters.inProgress;
    return (!chosen && (await ask(true))) || (await ask(false));
}
function SurpriseButton({
    client,
    parent,
    navigate,
    onError,
    filters,
    say,
}: Props & {
    parent: CatalogItem;
    filters: LibraryFilters;
    say: (words: string) => void;
}) {
    const [busy, setBusy] = useState(false);
    async function choose() {
        if (busy) return;
        const inFront = pageInFront();
        setBusy(true);
        say("");
        try {
            const item = await anyTitle(client, parent, filters);
            if (!inFront()) return;
            if (item) navigate({ kind: "detail", id: item.Id });
            else say(tr("No titles match these filters"));
        } catch (e) {
            say(errorText(e));
            notifyExpired(client, e, onError);
        } finally {
            setBusy(false);
        }
    }
    return (
        <button
            // Not shown: CSS class names.
            className="tool-button only-icon"
            data-focus="library-surprise"
            // For translators: a button that opens the page of a film or show picked by chance.
            aria-label={tr("Surprise me")}
            title={tr("Surprise me")}
            aria-busy={busy || undefined}
            onClick={() => void choose()}
        >
            <Icon name="die" />
        </button>
    );
}
function QueueButtons({
    client,
    parent,
    navigate,
    onError,
    sort,
    descending,
    filters,
    autofocus = false,
}: Props & {
    parent: CatalogItem;
    sort: string;
    descending: boolean;
    filters: LibraryFilters;
    autofocus?: boolean;
}) {
    const [busy, setBusy] = useState<"play" | "shuffle">(),
        [error, setError] = useState("");
    if (!collectionPlayScope(parent.Type, parent.CollectionType)) return null;
    async function run(kind: "play" | "shuffle") {
        if (busy) return;
        setBusy(kind);
        setError("");
        try {
            if (
                !(await startQueue(
                    client,
                    parent,
                    navigate,
                    kind === "shuffle",
                    sort,
                    descending,
                    filters,
                ))
            )
                setError(tr("Nothing here can be played."));
        } catch (e) {
            setError(errorText(e));
            notifyExpired(client, e, onError);
        } finally {
            setBusy(undefined);
        }
    }
    return (
        <div className="catalog-queue-actions">
            <button
                className="primary"
                data-focus="queue-play"
                data-autofocus={autofocus || undefined}
                aria-busy={busy === "play" || undefined}
                onClick={() => void run("play")}
            >
                <Icon name="play" />
                <span>{busy === "play" ? tr("Starting…") : tr("Play")}</span>
            </button>
            <button
                data-focus="queue-shuffle"
                aria-busy={busy === "shuffle" || undefined}
                onClick={() => void run("shuffle")}
            >
                <Icon name="shuffle" />
                <span>
                    {busy === "shuffle" ? tr("Shuffling…") : tr("Shuffle")}
                </span>
            </button>
            {error && (
                <p role="alert" className="catalog-queue-error">
                    {error}
                </p>
            )}
        </div>
    );
}
export function BrowseGrid({
    client,
    parent,
    navigate,
    onError,
    person = false,
    initialGenre,
    kind,
}: Props & {
    parent: CatalogItem;
    person?: boolean;
    initialGenre?: string;
    /** Only a collection's titles of these types. */
    kind?: { key: string; types: string };
}) {
    const { prefs, change } = useHomePreferences(client, onError),
        input = useLastInput();
    const saved = prefs.libraries[parent.Id];
    const saveDisplay = (next: LibraryDisplay) =>
        change((prev) => ({
            ...prev,
            libraries: {
                ...prev.libraries,
                [parent.Id]: { ...prev.libraries[parent.Id], ...next },
            },
        }));
    const key =
            `${accountKey(client)}:${parent.Id}` +
            (initialGenre ? ":" + initialGenre : "") +
            (kind ? ":" + kind.key : ""),
        [focusedIndex, setFocusedIndex] = useState(-1),
        moveVersion = useRef(0),
        container = useRef<HTMLElement>(null),
        remembered = rememberedBrowse(key),
        library = !person && isLibraryView(parent),
        look = library || kind ? libraryLook(saved) : undefined,
        [sort, setSort] = useState(
            remembered?.sort ?? saved?.sortBy ?? "SortName",
        ),
        [descending, setDescending] = useState(
            remembered?.descending ?? saved?.descending ?? person,
        ),
        [filters, setFilters] = useState<LibraryFilters>(
            library
                ? (remembered?.filters ??
                      (initialGenre ? { genre: initialGenre } : {}))
                : {},
        ),
        [state, setState] = useState<BrowseState>(
            remembered ?? {
                items: [],
                start: 0,
                done: false,
                sort,
                descending,
                filters,
            },
        ),
        [busy, setBusy] = useState(false),
        [error, setError] = useState(""),
        [retry, setRetry] = useState(0),
        [filtering, setFiltering] = useState(false),
        [surprise, setSurprise] = useState(""),
        [names, setNames] = useState<{ ids: string[]; sortNames: string[] }>(),
        [letter, setLetter] = useState<string>(),
        [railFocus, setRailFocus] = useState<string>();
    const generation = useRef(0),
        busyRef = useRef(false),
        inflight = useRef<Promise<void>>(Promise.resolve()),
        stateRef = useRef(state),
        sentinel = useRef<HTMLDivElement>(null),
        filterButton = useRef<HTMLButtonElement>(null),
        alive = useRef(true),
        pendingSort = useRef(false),
        firstLoad = useRef(true);
    stateRef.current = state;
    const keys = constraintKeys(filters);
    useEffect(() => {
        alive.current = true;
        return () => {
            alive.current = false;
            generation.current++;
        };
    }, [key]);
    const load = useCallback(
        (reset = false, restoreCount = 0, want = 0): Promise<void> => {
            if (busyRef.current && !reset) return inflight.current;
            const run = async () => {
                const gen = reset ? ++generation.current : generation.current,
                    previous = reset
                        ? {
                              items: [],
                              start: 0,
                              done: false,
                              sort,
                              descending,
                              filters,
                          }
                        : stateRef.current;
                if (previous.done && !reset) return;
                busyRef.current = true;
                setBusy(true);
                setError("");
                const browse = person
                    ? null
                    : {
                          ...browseQuery(parent, sort, descending, filters),
                          ...(kind ? { includeItemTypes: kind.types } : {}),
                      };
                const path =
                    "Items?" +
                    query(
                        person
                            ? {
                                  personIds: parent.Id,
                                  recursive: true,
                                  includeItemTypes: "Movie,Series,Episode",
                                  sortBy: "ProductionYear,SortName",
                                  sortOrder: "Descending",
                                  startIndex: previous.start,
                                  limit: PAGE_SIZE,
                                  enableTotalRecordCount: true,
                                  fields: SEARCH_FIELDS,
                              }
                            : {
                                  ...browse!,
                                  startIndex: previous.start,
                                  // A letter jump fetches through its title at once.
                                  limit: Math.max(PAGE_SIZE, want),
                                  enableTotalRecordCount: true,
                                  fields: includesBoxSet(
                                      browse!.includeItemTypes,
                                  )
                                      ? `${CARD_FIELDS},Settings`
                                      : CARD_FIELDS,
                              },
                    );
                try {
                    let page = await catalog<ItemPage>(client, path);
                    let received = page.Items.length;
                    const restored = [...page.Items];
                    while (
                        reset &&
                        received < restoreCount &&
                        page.Items.length > 0 &&
                        (page.TotalRecordCount === undefined ||
                            received < page.TotalRecordCount)
                    ) {
                        if (!alive.current || gen !== generation.current)
                            return;
                        const nextPath = new URLSearchParams(path.slice(6));
                        nextPath.set("startIndex", String(received));
                        page = await catalog<ItemPage>(
                            client,
                            "Items?" + nextPath.toString(),
                        );
                        received += page.Items.length;
                        restored.push(...page.Items);
                    }
                    if (!alive.current || gen !== generation.current) return;
                    const value = {
                        items: unique([...previous.items, ...restored]),
                        start: previous.start + received,
                        total: page.TotalRecordCount,
                        done:
                            page.TotalRecordCount !== undefined
                                ? previous.start + received >=
                                  page.TotalRecordCount
                                : page.Items.length < Math.max(PAGE_SIZE, want),
                        sort,
                        descending,
                        filters,
                    };
                    browseCache.set(key, value);
                    try {
                        sessionStorage.setItem(
                            `pictureshow.browse:${key}`,
                            JSON.stringify({
                                sort,
                                descending,
                                start: value.start,
                                filters,
                            }),
                        );
                    } catch {}
                    stateRef.current = value;
                    setState(value);
                } catch (error) {
                    if (alive.current && gen === generation.current) {
                        setError(errorText(error));
                        notifyExpired(client, error, onError);
                    }
                } finally {
                    if (alive.current && gen === generation.current) {
                        busyRef.current = false;
                        setBusy(false);
                    }
                }
            };
            inflight.current = run();
            return inflight.current;
        },
        [
            key,
            sort,
            descending,
            JSON.stringify(filters),
            client.account!.accessToken,
        ],
    );
    useEffect(() => {
        const count =
            firstLoad.current && !pendingSort.current
                ? (remembered?.start ?? 0)
                : 0;
        firstLoad.current = false;
        pendingSort.current = false;
        void load(true, count);
    }, [load]);
    // BROWSE-05: the rail needs every title's sort name, in the grid's order.
    const railShown = !person && sort === "SortName";
    useEffect(() => {
        setNames(undefined);
        if (!railShown) return;
        let live = true;
        catalog<ItemPage>(
            client,
            "Items?" +
                query(
                    sortNamesParameters(
                        parent.Id,
                        library
                            ? libraryBrowseScope(parent.CollectionType)
                                  .includeItemTypes
                            : kind?.types,
                        library &&
                            libraryBrowseScope(parent.CollectionType).recursive,
                        sort,
                        descending,
                        library ? filters : {},
                        parent.CollectionType === "tvshows",
                    ),
                ),
        )
            .then((page) => {
                if (live)
                    setNames({
                        ids: page.Items.map((i) => i.Id),
                        sortNames: page.Items.map(
                            (i) =>
                                (i as CatalogItem & { SortName?: string })
                                    .SortName ?? i.Name,
                        ),
                    });
            })
            .catch(() => {});
        return () => {
            live = false;
        };
    }, [railShown, load]);
    useEffect(() => {
        if (retry) void load();
    }, [retry]);
    useEffect(() => {
        const el = sentinel.current;
        if (!el || !globalThis.IntersectionObserver) return;
        const observer = new IntersectionObserver(
            (entries) => {
                if (
                    entries.some((entry) => entry.isIntersecting) &&
                    !stateRef.current.done &&
                    !busyRef.current &&
                    !error
                )
                    void load();
            },
            { rootMargin: "500px" },
        );
        observer.observe(el);
        return () => observer.disconnect();
    }, [load, state.items.length, error]);
    function restart(
        next: string,
        direction: boolean,
        nextFilters: LibraryFilters,
    ) {
        pendingSort.current = true;
        setSort(next);
        setDescending(direction);
        setFilters(nextFilters);
        setLetter(undefined);
        setState({
            items: [],
            start: 0,
            done: false,
            sort: next,
            descending: direction,
            filters: nextFilters,
        });
    }
    const updateSort = (next: string, direction = defaultDescending(next)) => {
        restart(next, direction, filters);
        if (library) saveDisplay({ sortBy: next, descending: direction });
    };
    const updateFilters = (next: LibraryFilters) =>
        restart(sort, descending, normalizeFilters(next));
    async function jump(target: string) {
        if (!names) return;
        const { index } = letterJump(names.sortNames, target);
        if (index < 0) return;
        setLetter(target);
        await inflight.current;
        const have = stateRef.current.items.length;
        if (have <= index && !stateRef.current.done)
            await load(false, 0, index + 1 - stateRef.current.start + 12);
        const wanted = `grid:${parent.Id}:${names.ids[index]}`;
        for (let frame = 0; frame < 30; frame++) {
            await new Promise((r) => requestAnimationFrame(r));
            const card = document.querySelector<HTMLElement>(
                `[data-focus="${CSS.escape(wanted)}"]`,
            );
            if (card) {
                card.focus({ preventScroll: true });
                card.scrollIntoView({ block: "center" });
                return;
            }
        }
    }
    const available = names
        ? letterJump(names.sortNames, "#").available
        : undefined;
    // One tab stop: the letter last focused, else the current one, else the first.
    const railStop =
        [railFocus, letter].find((l) => l && available?.includes(l)) ??
        available?.[0];
    function railKey(e: React.KeyboardEvent<HTMLElement>) {
        if (!available) return;
        const at = available.indexOf(
            (e.target as HTMLElement).dataset.focus?.slice(7) ?? "",
        );
        // Down the side of the page the letters take Up and Down, and Left goes back to the posters.
        const upright =
            e.currentTarget.clientHeight > e.currentTarget.clientWidth;
        const to =
            e.key === (upright ? "ArrowDown" : "ArrowRight")
                ? available[Math.min(at + 1, available.length - 1)]
                : e.key === (upright ? "ArrowUp" : "ArrowLeft")
                  ? available[Math.max(at - 1, 0)]
                  : e.key === "Home"
                    ? available[0]
                    : e.key === "End"
                      ? available.at(-1)
                      : undefined;
        if (!to || at < 0) return;
        // Arrows move between letters that hold titles, not across the page.
        e.preventDefault();
        e.stopPropagation();
        e.currentTarget
            .querySelector<HTMLElement>(
                `[data-focus="letter:${CSS.escape(to)}"]`,
            )
            ?.focus();
    }
    function moveInGrid(event: React.KeyboardEvent<HTMLElement>) {
        const version = ++moveVersion.current;
        const pressed = event.target as HTMLElement;
        const grid = pressed.closest<HTMLElement>(".catalog-grid");
        if (!grid || !["ArrowUp", "ArrowDown"].includes(event.key)) return;
        const cards = () =>
            Array.from(
                grid.querySelectorAll<HTMLButtonElement>(".catalog-card"),
            );
        const list = cards(),
            index = list.indexOf(pressed as HTMLButtonElement),
            columns =
                getComputedStyle(grid).gridTemplateColumns.split(/\s+/).length;
        const down = event.key === "ArrowDown";
        const result = gridMove(
            index,
            columns,
            list.length,
            down,
            !stateRef.current.done && !error,
            !!error,
        );
        if (
            result.outcome === "above" &&
            !container.current?.querySelector("[data-focus=library-sort]")
        )
            return;
        event.preventDefault();
        event.stopPropagation();
        function land(move: ReturnType<typeof gridMove>) {
            if (move.outcome === "card") cards()[move.index!]?.focus();
            else if (move.outcome === "above")
                container.current
                    ?.querySelector<HTMLElement>("[data-focus=library-sort]")
                    ?.focus();
            else if (move.outcome === "page-retry")
                container.current
                    // Not shown: CSS selector.
                    ?.querySelector<HTMLElement>(".catalog-error button")
                    ?.focus();
        }
        if (result.outcome !== "hold") {
            land(result);
            return;
        }
        let landed = false;
        const finish = () =>
            requestAnimationFrame(() => {
                if (
                    landed ||
                    version !== moveVersion.current ||
                    document.activeElement !== pressed ||
                    !grid.isConnected
                )
                    return;
                landed = true;
                land(
                    gridMove(
                        index,
                        columns,
                        cards().length,
                        true,
                        false,
                        !!container.current?.querySelector(
                            // Not shown: CSS selector.
                            ".catalog-error button",
                        ),
                    ),
                );
            });
        const timeout = setTimeout(finish, 1500);
        void load().finally(() => {
            clearTimeout(timeout);
            finish();
        });
    }
    const filtered = keys.length > 0;
    const count = state.total ?? state.items.length,
        exact = state.total !== undefined || state.done,
        // A handful of titles leaves most of the page empty: a picture of one of them fills it.
        few =
            library && state.done && !filtered && state.items.length <= 6
                ? state.items.find((i) => i.BackdropImageTags?.length)
                : undefined;
    return (
        <section
            className={
                look === "list"
                    ? // Not shown: CSS class names.
                      "catalog-browser catalog-list"
                    : "catalog-browser"
            }
            data-look={look}
            data-size={saved?.size}
            ref={container}
            onKeyDown={moveInGrid}
            onFocusCapture={() => {
                moveVersion.current++;
            }}
        >
            {!person && (
                <div className="catalog-browse-heading">
                    {(library || kind) && (
                        <p className="catalog-count">
                            {focusedIndex >= 0 && input === "keyboard" ? (
                                <span
                                    className="grid-position"
                                    aria-live="polite"
                                >
                                    <span className="sr-only">
                                        {gridSortLabel(sort, descending)} ·{" "}
                                    </span>
                                    {gridPosition(focusedIndex, count)}
                                    {exact ? "" : "+"}
                                </span>
                            ) : (
                                state.items.length > 0 && (
                                    <span aria-hidden="true">
                                        {titleCountLabel(count, exact)}
                                    </span>
                                )
                            )}
                        </p>
                    )}
                    <div className="catalog-sort">
                        <span className="sort-field">
                            <Icon name="sort" />
                            <select
                                id={`sort-${parent.Id}`}
                                aria-label={tr("Sort by")}
                                title={tr("Sort by")}
                                // Not the landing focus: Down on a closed select changes its
                                // value in Chrome on Windows and Linux. The first poster lands.
                                data-focus="library-sort"
                                value={sort}
                                onChange={(event) =>
                                    updateSort(event.target.value)
                                }
                            >
                                {SORTS.map((v) => (
                                    <option key={v} value={v}>
                                        {sortLabels[v]}
                                    </option>
                                ))}
                            </select>
                        </span>
                        {sortHasDirection(sort) && (
                            <button
                                // Not shown: CSS class names.
                                className="tool-button only-icon"
                                data-focus="library-direction"
                                aria-label={
                                    descending
                                        ? tr(
                                              "Sort descending. Change direction",
                                          )
                                        : tr("Sort ascending. Change direction")
                                }
                                title={sortDirectionLabel(descending)}
                                aria-pressed={descending}
                                onClick={() => updateSort(sort, !descending)}
                            >
                                <Icon
                                    name={
                                        descending ? "arrow-down" : "arrow-up"
                                    }
                                />
                            </button>
                        )}
                        {library && (
                            <button
                                ref={filterButton}
                                data-focus="library-filters"
                                className={`tool-button${filtered ? " catalog-filter-on" : ""}`}
                                aria-haspopup="dialog"
                                title={tr("Filter")}
                                aria-label={
                                    filtered
                                        ? trn(
                                              keys.length,
                                              "Filter, {n} on",
                                              "Filter, {n} on",
                                          )
                                        : tr("Filter")
                                }
                                onClick={() => setFiltering(true)}
                            >
                                <Icon name="filter" />
                                <span>
                                    {filtered
                                        ? trn(
                                              keys.length,
                                              "Filter · {n}",
                                              "Filter · {n}",
                                          )
                                        : tr("Filter")}
                                </span>
                            </button>
                        )}
                        {(library || kind) && (
                            <LibraryViewButton
                                view={saved}
                                change={(next) =>
                                    saveDisplay({
                                        sortBy: sort,
                                        descending,
                                        ...next,
                                    })
                                }
                            />
                        )}
                        {library &&
                            !(state.done && !state.items.length) &&
                            // Not shown: Jellyfin's names for kinds of library.
                            ["movies", "tvshows"].includes(
                                parent.CollectionType ?? "",
                            ) && (
                                <SurpriseButton
                                    client={client}
                                    parent={parent}
                                    navigate={navigate}
                                    onError={onError}
                                    filters={filters}
                                    say={setSurprise}
                                />
                            )}
                    </div>
                    {library && (
                        <QueueButtons
                            client={client}
                            parent={parent}
                            navigate={navigate}
                            onError={onError}
                            sort={sort}
                            descending={descending}
                            filters={filters}
                        />
                    )}
                </div>
            )}
            {surprise && <p role="alert">{surprise}</p>}
            {filtered && (
                <ul
                    className="catalog-filter-chips"
                    aria-label={tr("Active filters")}
                >
                    {keys.map((k) => {
                        const label = constraintLabel(filters, k);
                        return (
                            <li key={k}>
                                <button
                                    data-focus={`filter-chip:${k}`}
                                    aria-label={tr("Remove {filter}", {
                                        filter: label,
                                    })}
                                    onClick={() =>
                                        updateFilters(
                                            withoutConstraint(filters, k),
                                        )
                                    }
                                >
                                    {label} <span aria-hidden="true">×</span>
                                </button>
                            </li>
                        );
                    })}
                    <li>
                        <button
                            data-focus="filter-clear"
                            className="catalog-filter-clear"
                            onClick={() => updateFilters({})}
                        >
                            {tr("Clear filters")}
                        </button>
                    </li>
                </ul>
            )}
            {railShown &&
                available &&
                showLetterRail(sort, available, names?.sortNames.length) && (
                    <nav
                        className="catalog-letter-rail"
                        aria-label={tr("Jump to letter")}
                        onKeyDown={railKey}
                    >
                        {JUMP_LETTERS.map((l) => {
                            const on = available.includes(l);
                            return (
                                <button
                                    key={l}
                                    data-focus={`letter:${l}`}
                                    disabled={!on}
                                    tabIndex={l === railStop ? 0 : -1}
                                    aria-label={
                                        l === "#"
                                            ? tr(
                                                  "Jump to titles starting with a number or symbol",
                                              )
                                            : tr("Jump to {letter}", {
                                                  letter: l,
                                              })
                                    }
                                    aria-current={letter === l || undefined}
                                    onFocus={() => setRailFocus(l)}
                                    onClick={() => void jump(l)}
                                >
                                    {l}
                                </button>
                            );
                        })}
                    </nav>
                )}
            {person &&
                filmography(state.items).map((r) => (
                    <Cards
                        key={r.title}
                        client={client}
                        row={{
                            key: "filmography:" + parent.Id + ":" + r.title,
                            title: r.title,
                            items: r.items,
                        }}
                        captions={r.captions}
                        navigate={navigate}
                        onError={onError}
                    />
                ))}
            {few && (
                <PrivateImage
                    client={client}
                    path={`Items/${encode(few.Id)}/Images/Backdrop?tag=${encode(few.BackdropImageTags![0])}&maxWidth=1920&quality=80`}
                    className="few-picture"
                />
            )}
            {!person && state.items.length > 0 && (
                <Cards
                    row={{
                        key: `grid:${parent.Id}`,
                        title: person
                            ? tr("Movies and shows")
                            : titleCountLabel(count, exact),
                        items: state.items,
                    }}
                    grid
                    wide={look === "wide"}
                    onCardFocus={(i) =>
                        setFocusedIndex(
                            state.items.findIndex((v) => v.Id === i.Id),
                        )
                    }
                    photoOrder={
                        Object.keys(filters).length
                            ? undefined
                            : { parentId: parent.Id, sort, descending }
                    }
                    client={client}
                    navigate={navigate}
                    onError={onError}
                />
            )}
            {busy &&
                (state.items.length ? (
                    <p role="status" className="sr-only">
                        {tr("Loading more titles…")}
                    </p>
                ) : (
                    <Waiting>{tr("Loading titles…")}</Waiting>
                ))}
            {!busy && !error && state.done && !state.items.length && (
                <div className="catalog-empty">
                    {filtered ? (
                        <>
                            <p>{filteredEmptyLabel(parent.CollectionType)}</p>
                            <button
                                data-autofocus
                                onClick={() => updateFilters({})}
                            >
                                {tr("Clear filters")}
                            </button>
                        </>
                    ) : (
                        <>
                            <p>
                                {person
                                    ? tr(
                                          "No linked movies or shows are available.",
                                      )
                                    : emptyContainerLabel(parent)}
                            </p>
                            <button onClick={() => void load(true)}>
                                {tr("Refresh")}
                            </button>
                        </>
                    )}
                </div>
            )}
            {error && (
                <RetryNotice
                    error={error}
                    retry={() => setRetry((value) => value + 1)}
                    busy={busy}
                />
            )}
            <div ref={sentinel}>
                {!state.done && !error && (
                    <button
                        className="catalog-load-more"
                        aria-disabled={busy}
                        onClick={() => {
                            if (!busy) void load();
                        }}
                    >
                        {tr("Load more titles")}
                    </button>
                )}
            </div>
            {filtering && (
                <FilterDialog
                    client={client}
                    parentId={parent.Id}
                    collectionType={parent.CollectionType}
                    count={(draft) =>
                        catalog<ItemPage>(
                            client,
                            "Items?" +
                                query({
                                    ...browseQuery(
                                        parent,
                                        sort,
                                        descending,
                                        draft,
                                    ),
                                    limit: 0,
                                    enableTotalRecordCount: true,
                                }),
                        ).then((page) => page.TotalRecordCount)
                    }
                    value={filters}
                    onApply={updateFilters}
                    onClose={() => {
                        setFiltering(false);
                        requestAnimationFrame(() => {
                            // Restore only while focus is unclaimed after the dialog closes.
                            if (
                                !document.activeElement ||
                                document.activeElement === document.body
                            )
                                filterButton.current?.focus();
                        });
                    }}
                />
            )}
        </section>
    );
}
