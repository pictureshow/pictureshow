/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
import { Waiting } from "./waiting";
import { MissingTitles } from "./requests";
import { useEffect, useRef, useState } from "react";
import {
    Jellyfin,
    sentences,
    tr,
    type Account,
    type Row,
} from "@pictureshow/core";
import { searchDuplicateLabels } from "@pictureshow/core/parity";
import {
    correctedSearch,
    searchKinds as allKinds,
    narrowedSearch,
    narrowedType,
    searchTypes,
    searchTypeLabel,
    type SearchType,
    searchGroupOrder,
    searchRequest,
    searchTogether,
    searchTogetherRequest,
    normalizeSearch,
    searchLibraryName,
} from "../core/src/catalog-search";
import {
    clearSearches,
    readDraft,
    readSearches,
    recordSearch,
    saveDraft,
    searchResults,
} from "./recent-searches";
import { Icon } from "./icons";
import { SearchSuggestions, SearchMicrophone } from "./catalog-sections";

import { sortNamesParameters } from "./library-browse";
import {
    accountKey,
    errorText,
    query,
    catalog,
    notifyExpired,
    unique,
    useScrollMemory,
    RetryNotice,
    type CatalogItem,
    type ItemPage,
    type Props,
} from "./catalog-base";
import { Cards } from "./cards";
type SearchState = {
    query: string;
    showingFor?: string;
    rows: Row[];
    errors: string[];
};
const music = new Set(["MusicAlbum", "MusicArtist", "Audio"]);
/** The rows whose answer comes last. */
const later = new Set(
    allKinds.filter((k) => music.has(k.type)).map((k) => "search:" + k.kind),
);
const searchChoice = new Map<string, SearchType>();
const searchTitles = new WeakMap<Account, Promise<string[]>>();

function libraryTitles(client: Jellyfin) {
    const account = client.account!;
    const cached = searchTitles.get(account);
    if (cached) return cached;
    const parameters = sortNamesParameters(
        undefined,
        "Movie,Series,BoxSet",
        true,
        "SortName",
        false,
        {},
    );
    const read = catalog<ItemPage>(client, "Items?" + query(parameters))
        .then((page) => [
            ...new Set(page.Items.map((item) => item.Name).filter(Boolean)),
        ])
        .catch(() => {
            searchTitles.delete(account);
            return [];
        });
    searchTitles.set(account, read);
    return read;
}

/**
 * Two results that would show the same card get their library named (CAT-14a). Only those are looked up, through the
 * item's ancestors: the library is the CollectionFolder among them. A failed lookup leaves the card as it was.
 */
async function nameLibraries(
    client: Jellyfin,
    rows: Row[],
    /** The titles this search has already asked about. */
    named: Map<CatalogItem, Promise<void>>,
) {
    const same = rows.flatMap((row) =>
        searchDuplicateLabels(
            (row.items as CatalogItem[]).map((item) => ({
                id: item.Id,
                type: item.Type,
                name: item.Name,
                year: item.ProductionYear,
                seriesName: item.SeriesName,
            })),
        ).map((id) => (row.items as CatalogItem[]).find((i) => i.Id === id)!),
    );
    async function name(item: CatalogItem) {
        try {
            const ancestors = await catalog<CatalogItem[]>(
                client,
                `Items/${encodeURIComponent(item.Id)}/Ancestors`,
            );
            const library = searchLibraryName(ancestors, []);
            if (library) item.LibraryName = library;
        } catch {
            // The card stays as it was; search itself succeeded.
        }
    }
    await Promise.all(
        same.map((item) => {
            if (!named.has(item)) named.set(item, name(item));
            return named.get(item);
        }),
    );
}
export function Search({ client, navigate, onError }: Props) {
    const key = accountKey(client),
        saved = searchResults.get(key) as SearchState | undefined,
        [text, setText] = useState(() => saved?.query ?? readDraft(key)),
        [data, setData] = useState<SearchState | undefined>(saved),
        [type, setType] = useState<SearchType>(
            () => searchChoice.get(key) ?? "All",
        ),
        [busy, setBusy] = useState(false),
        [attempt, setAttempt] = useState(0),
        [recents, setRecents] = useState<string[]>([]),
        [storageError, setStorageError] = useState("");
    const generation = useRef(0),
        field = useRef<HTMLInputElement>(null),
        queryText = normalizeSearch(text);
    useEffect(() => {
        try {
            saveDraft(key, text);
        } catch {
            setStorageError(
                tr(
                    "The search query could not be restored after reload. Search still works.",
                ),
            );
        }
    }, [key, text]);
    useEffect(() => {
        try {
            setRecents(readSearches(key));
        } catch {
            setStorageError(
                tr("Recent searches could not be loaded. Search still works."),
            );
        }
    }, [key]);
    function saveRecent(value: string) {
        if (normalizeSearch(value).length < 2) return;
        try {
            setRecents(recordSearch(key, value));
            setStorageError("");
        } catch {
            setStorageError(
                tr("Recent searches could not be saved. Search still works."),
            );
        }
    }
    useEffect(() => {
        const gen = ++generation.current;
        let live = true;
        if (queryText.length < 2) {
            searchResults.delete(key);
            setData(undefined);
            setBusy(false);
            return;
        }
        setBusy(true);
        const current = () => live && gen === generation.current;
        type Kind = (typeof allKinds)[number];
        function arrange(
            term: string,
            kinds: Kind[],
            results: PromiseSettledResult<Row>[],
        ) {
            const errors: string[] = [],
                rows: Row[] = [],
                typeOf = (row: Row) =>
                    allKinds.find((k) => "search:" + k.kind === row.key)!.type;
            results.forEach((result, index) => {
                if (result.status === "rejected")
                    errors.push(
                        tr("{row}: {reason}", {
                            row: kinds[index].title,
                            reason: errorText(result.reason),
                        }),
                    );
                else if (result.value.items.length) rows.push(result.value);
            });
            const order = searchGroupOrder(
                term,
                rows.map((r) => ({
                    type: typeOf(r),
                    names: r.items.map((i) => i.Name),
                })),
            );
            rows.sort(
                (a, b) => order.indexOf(typeOf(a)) - order.indexOf(typeOf(b)),
            );
            return { rows, errors };
        }
        async function searchAll(term: string, showingFor?: string) {
            const ask = async (request: ReturnType<typeof searchRequest>) =>
                    (
                        await catalog<ItemPage>(
                            client,
                            request.path + "?" + query(request.query),
                        )
                    ).Items ?? [],
                together = ask(searchTogetherRequest(term)),
                row = async (
                    kind: Kind,
                    items: Promise<CatalogItem[]>,
                ): Promise<Row> => ({
                    key: `search:${kind.kind}`,
                    title: kind.title,
                    items: unique(await items).slice(0, 24),
                }),
                own = (kind: Kind) => ask(searchRequest(kind.kind, term));
            // Music stands below everything else (CAT-14b) and is asked for behind it: the rest needn't wait for it, and
            // no row moves when it comes.
            const above = allKinds.filter((k) => !music.has(k.type)),
                videos = above.map((kind) =>
                    row(
                        kind,
                        searchTogether.kinds.includes(kind.kind)
                            ? together.then((all) =>
                                  all.length < searchTogether.limit
                                      ? all.filter((i) => i.Type === kind.type)
                                      : own(kind),
                              )
                            : own(kind),
                    ),
                ),
                before =
                    searchChoice.get(key) === "Music"
                        ? Promise.resolve()
                        : Promise.allSettled(videos),
                asked = allKinds.map(
                    (kind) =>
                        videos[above.indexOf(kind)] ??
                        row(
                            kind,
                            before.then(() => (current() ? own(kind) : [])),
                        ),
                );
            const named = new Map<CatalogItem, Promise<void>>();
            let whole = false;
            void Promise.allSettled(videos).then(async (results) => {
                const { rows } = arrange(term, above, results),
                    show = () => {
                        // Films in place of the music that was chosen would only give way to it.
                        if (
                            rows.length &&
                            !whole &&
                            current() &&
                            searchChoice.get(key) !== "Music"
                        )
                            setData((last) => ({
                                query: queryText,
                                showingFor,
                                rows: [
                                    ...rows.map((r) => ({ ...r })),
                                    // The music found before stands until its own answer.
                                    ...(last?.rows ?? []).filter((r) =>
                                        later.has(r.key),
                                    ),
                                ],
                                errors: [],
                            }));
                    };
                show();
                // Which library one of two alike is from is a small question more.
                await nameLibraries(client, rows, named);
                show();
            });
            const results = await Promise.allSettled(asked);
            if (!current()) return;
            for (const result of results)
                if (result.status === "rejected")
                    notifyExpired(client, result.reason, onError);
            const answer = arrange(term, allKinds, results);
            await nameLibraries(client, answer.rows, named);
            whole = true;
            return answer;
        }
        const timer = window.setTimeout(async () => {
            let answer = await searchAll(queryText);
            if (!answer || !current()) return;
            let showingFor: string | undefined;
            if (!answer.rows.length && !answer.errors.length) {
                const titles = await libraryTitles(client);
                if (!current()) return;
                const meant = correctedSearch(queryText, titles);
                if (meant) {
                    const retry = await searchAll(meant, meant);
                    if (!current()) return;
                    if (retry?.rows.length) {
                        answer = retry;
                        showingFor = meant;
                    }
                }
            }
            const value = { query: queryText, showingFor, ...answer };
            searchResults.set(key, value);
            setData(value);
            setBusy(false);
        }, 300);
        return () => {
            live = false;
            clearTimeout(timer);
        };
    }, [queryText, attempt, key, client.account!.accessToken]);
    const ref = useScrollMemory(
        `search:${key}`,
        !!data || queryText.length < 2,
    );
    const firstDown = useRef(false);
    // #104: Enter before the results arrive keeps focus in the query and hands it to the first result once that
    // query's results render; blurring at once dropped focus to the page background.
    const pendingSubmit = useRef<string | null>(null);
    function changeQuery(value: string) {
        pendingSubmit.current = null;
        setText(value);
    }
    /** A remote or keyboard keeps its place in the field; a tap doesn't call the on-screen keyboard back up. */
    function holdField() {
        if (document.documentElement.dataset.input === "keyboard")
            field.current?.focus();
        else field.current?.blur();
    }
    /** A recent search, or words just spoken, are searched at once and lead to what they found. */
    function searchFor(value: string) {
        changeQuery(value);
        pendingSubmit.current = normalizeSearch(value);
        holdField();
    }
    // What was found stands, and opens, until the next answer is there.
    const found = queryText.length >= 2 && data ? data.rows : [],
        kinds = found.map((row) => row.key.slice("search:".length)),
        types = searchTypes(kinds),
        shown = narrowedType(kinds, type),
        /** The search whose first cards stood without the types: these may come with the music and must not push them. */
        roomFor = useRef(""),
        rows = found.filter((_, i) =>
            narrowedSearch(kinds, type).includes(kinds[i]),
        );
    if (busy && data?.query === queryText && found.length && !types.length)
        roomFor.current = queryText;
    useEffect(() => {
        const pending = pendingSubmit.current;
        if (busy || pending === null || data?.query !== pending) return;
        pendingSubmit.current = null;
        saveRecent(data.showingFor ?? pending);
        const frame = requestAnimationFrame(() => {
            const card = document.querySelector<HTMLElement>(
                ".catalog-search .catalog-card",
            );
            const at = document.activeElement;
            if (
                card &&
                (at === field.current || at === document.body) &&
                document.documentElement.dataset.input !== "touch"
            )
                card.focus();
        });
        return () => cancelAnimationFrame(frame);
    }, [data, busy]);
    // A card with the focus may be gone with the next answer: the keys go on in the field.
    const onCard = useRef(false);
    useEffect(() => {
        if (
            onCard.current &&
            document.activeElement === document.body &&
            document.documentElement.dataset.input === "keyboard"
        )
            field.current?.focus();
    }, [data]);
    return (
        <div
            // Not shown: CSS class names.
            className="catalog-page catalog-search"
            ref={ref}
            onFocus={(event) => {
                onCard.current = !!event.target.closest(
                    // Not shown: CSS selector.
                    ".catalog-card, .search-types",
                );
            }}
        >
            <h1>{tr("Search")}</h1>
            <form
                role="search"
                onSubmit={(event) => {
                    event.preventDefault();
                    if (data?.query === queryText && !busy) {
                        saveRecent(data.showingFor ?? text);
                        document
                            .querySelector<HTMLElement>(
                                // Not shown: CSS selector.
                                ".catalog-search .catalog-card",
                            )
                            ?.focus();
                    } else if (queryText.length >= 2) {
                        pendingSubmit.current = queryText;
                    }
                }}
            >
                <label htmlFor="catalog-search-field" className="sr-only">
                    {tr(
                        "Search movies, shows, episodes, collections and people",
                    )}
                </label>
                <div
                    className="catalog-search-entry"
                    data-busy={busy && rows.length ? "" : undefined}
                >
                    <Icon name="search" />
                    <input
                        ref={field}
                        id="catalog-search-field"
                        data-focus="search-field"
                        data-autofocus
                        type="search"
                        placeholder={tr("Films, shows, people, music")}
                        enterKeyHint="search"
                        autoComplete="off"
                        maxLength={200}
                        value={text}
                        // Typing replaces the last query instead of appending to it.
                        onFocus={(event) => event.currentTarget.select()}
                        onChange={(event) => changeQuery(event.target.value)}
                        onKeyDown={(event) => {
                            if (event.key === "ArrowDown") {
                                event.preventDefault();
                                event.stopPropagation();
                                if (!event.repeat) firstDown.current = true;
                            }
                        }}
                        onKeyUp={(event) => {
                            if (event.key === "ArrowDown") {
                                event.preventDefault();
                                event.stopPropagation();
                                if (firstDown.current) {
                                    firstDown.current = false;
                                    // What is right under the field: the recent searches, the types, or the cards.
                                    document
                                        .querySelector<HTMLElement>(
                                            // Not shown: CSS selector.
                                            ".catalog-search :is(.catalog-recent button, .search-types [aria-pressed='true'], .catalog-card)",
                                        )
                                        ?.focus();
                                }
                            }
                        }}
                    />
                    {text && (
                        <button
                            type="button"
                            aria-label={tr("Clear")}
                            title={tr("Clear")}
                            onClick={() => {
                                changeQuery("");
                                field.current?.focus();
                            }}
                        >
                            <Icon name="close" />
                        </button>
                    )}
                    {!text && <SearchMicrophone onQuery={searchFor} />}
                </div>
            </form>
            {storageError && <p role="alert">{storageError}</p>}
            {!types.length && roomFor.current === queryText && (
                <div className="search-types" aria-hidden="true">
                    <span />
                </div>
            )}
            {!!types.length && (
                <div
                    className="search-types"
                    role="group"
                    // For translators: a label for the filter buttons over search results, e.g. All, Movies, Shows.
                    aria-label={tr("Show")}
                >
                    {types.map((entry) => (
                        <button
                            key={entry}
                            type="button"
                            data-focus={"search-type:" + entry}
                            aria-pressed={entry === shown}
                            onClick={() => {
                                searchChoice.set(key, entry);
                                setType(entry);
                            }}
                        >
                            {searchTypeLabel(entry)}
                        </button>
                    ))}
                </div>
            )}
            {queryText.length < 2 ? (
                <>
                    {/* The empty box already says what it is for. */}
                    {!!queryText && (
                        <p className="catalog-empty">
                            {tr("Enter at least 2 characters.")}
                        </p>
                    )}
                    {!!recents.length && (
                        <section
                            className="catalog-recent"
                            aria-label={tr("Recent searches")}
                        >
                            <div className="recent-heading">
                                <h2>{tr("Recent searches")}</h2>
                                <button
                                    className="recent-clear"
                                    aria-label={tr("Clear recent searches")}
                                    onClick={() => {
                                        try {
                                            clearSearches(key);
                                            setRecents([]);
                                            setStorageError("");
                                            holdField();
                                        } catch {
                                            setStorageError(
                                                tr(
                                                    "Recent searches could not be cleared. Try again.",
                                                ),
                                            );
                                        }
                                    }}
                                >
                                    {
                                        // For translators: a button after the recent searches: forget them all.
                                        tr("Clear")
                                    }
                                </button>
                            </div>
                            <div className="recent-rows">
                                {recents.map((term) => (
                                    <button
                                        key={term}
                                        data-focus={"recent:" + term}
                                        onClick={() => searchFor(term)}
                                    >
                                        <Icon name="history" />
                                        {term}
                                    </button>
                                ))}
                            </div>
                        </section>
                    )}
                    {!queryText && (
                        <SearchSuggestions
                            client={client}
                            navigate={navigate}
                            onError={onError}
                        />
                    )}
                </>
            ) : (
                <>
                    {busy &&
                        (rows.length ? (
                            <p role="status" className="sr-only">
                                {tr("Searching…")}
                            </p>
                        ) : (
                            <Waiting as="row">{tr("Searching…")}</Waiting>
                        ))}
                    {data?.showingFor && (
                        <p role="status">
                            {tr(
                                "No results for “{typed}”. Showing “{meant}”.",
                                {
                                    typed: data.query,
                                    meant: data.showingFor,
                                },
                            )}
                        </p>
                    )}
                    {data &&
                        rows.map((row) => (
                            <Cards
                                key={row.key}
                                row={row}
                                client={client}
                                navigate={navigate}
                                onError={onError}
                                onOpen={() =>
                                    saveRecent(
                                        data.showingFor ??
                                            (data.query === queryText
                                                ? text
                                                : data.query),
                                    )
                                }
                            />
                        ))}
                    {!busy && data?.query === queryText && shown === "All" && (
                        <MissingTitles
                            client={client}
                            query={queryText}
                            library={data.rows.flatMap((r) => r.items)}
                        />
                    )}{" "}
                    {!busy &&
                        data?.query === queryText &&
                        !data.rows.length &&
                        !data.errors.length && (
                            <p role="status">
                                {tr(
                                    "No results for “{query}”. Check the spelling, or try an actor's name.",
                                    { query: queryText },
                                )}
                            </p>
                        )}
                    {data?.query === queryText && !!data.errors.length && (
                        <RetryNotice
                            error={sentences([
                                data.errors.length === allKinds.length
                                    ? tr("Search could not finish.")
                                    : tr("Some search groups could not load."),
                                ...data.errors,
                            ])}
                            retry={() => setAttempt((value) => value + 1)}
                            busy={busy}
                        />
                    )}
                </>
            )}
        </div>
    );
}
