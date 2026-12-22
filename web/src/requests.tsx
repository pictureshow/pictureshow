/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
import React, { useEffect, useState } from "react";
import { type Jellyfin, type Item } from "@pictureshow/core";
import { RequestsClient } from "./seerr-client";
import {
    seerrCanRequest,
    seerrPosterUrl,
    seerrMediaStatus,
    seerrTakenSeasons,
    seerrSelectableSeasons,
    seerrSearchOffers,
    seerrMovieRequestable,
    type SeerrTitle,
    type SeerrMode,
} from "../core/src/seerr";
import { Sheet } from "./sheet";

const sessions = new WeakMap<
    Jellyfin,
    { api: RequestsClient; load: Promise<void> }
>();
function useRequests(client: Jellyfin) {
    let service = sessions.get(client);
    if (!service) {
        const api = new RequestsClient(client);
        service = { api, load: api.ready() };
        sessions.set(client, service);
    }
    const [ready, R] = useState(false),
        [, render] = useState(0);
    useEffect(() => {
        let live = true;
        const refresh = () => render((v) => v + 1);
        service.load.then(
            () => {
                if (live) R(true);
            },
            () => {
                if (live) R(true);
            },
        );
        window.addEventListener("requests-changed", refresh);
        return () => {
            live = false;
            window.removeEventListener("requests-changed", refresh);
        };
    }, [service]);
    return { api: service.api, ready };
}
const refresh = () => window.dispatchEvent(new Event("requests-changed"));
type Result = { title: SeerrTitle; status?: string };
const label = (title: SeerrTitle) => title.title || title.name || "Untitled";
const readable = (s: string) =>
    s.charAt(0) + s.slice(1).replaceAll("_", " ").toLowerCase();
const failure = (e: unknown) =>
    e instanceof Error ? e.message : "Could not reach the request server.";
function Posters({
    items,
    choose,
}: {
    items: Result[];
    choose: (t: SeerrTitle) => void;
}) {
    return (
        <div className="request-grid">
            {items.map(({ title: t, status }, i) => {
                const url = seerrPosterUrl(t.posterPath);
                return (
                    <button key={i} onClick={() => choose(t)}>
                        {url ? (
                            <img
                                alt=""
                                loading="lazy"
                                referrerPolicy="no-referrer"
                                crossOrigin="anonymous"
                                src={url}
                            />
                        ) : (
                            <span className="request-placeholder">▣</span>
                        )}
                        <strong>{label(t)}</strong>
                        <small>
                            {[
                                (t.releaseDate || t.firstAirDate)?.slice(0, 4),
                                t.mediaType === "movie" ? "Movie" : "Series",
                                readable(
                                    status ??
                                        seerrMediaStatus(
                                            t.mediaInfo?.status ?? 1,
                                        ),
                                ),
                            ]
                                .filter(Boolean)
                                .join(" · ")}
                        </small>
                    </button>
                );
            })}
        </div>
    );
}
function RequestForm({
    api,
    title,
    done,
}: {
    api: RequestsClient;
    title: SeerrTitle;
    done: () => void;
}) {
    const [data, D] = useState<SeerrTitle>(),
        [seasons, S] = useState<number[]>([]),
        [error, E] = useState(""),
        [busy, B] = useState(false),
        [sent, ok] = useState(false);
    useEffect(() => {
        let live = true;
        api.detail(title.mediaType!, title.id).then(
            (t) => {
                if (live) D(t);
            },
            (e) => {
                if (live) E(failure(e));
            },
        );
        return () => {
            live = false;
        };
    }, [api, title]);
    if (!data) return <p role="status">{error || "Loading title…"}</p>;
    const tv = data.mediaType === "tv",
        taken = seerrTakenSeasons(data),
        selectable = seerrSelectableSeasons(data);
    return (
        <>
            <button onClick={done}>‹ Back</button>
            <h2>{label(data)}</h2>
            <p>{data.overview}</p>
            {sent ? (
                <p role="status">
                    Request sent. Check My requests for updates.
                </p>
            ) : (
                <>
                    {tv &&
                        data.seasons
                            ?.filter((s) => s.seasonNumber > 0)
                            .map((s) => {
                                const n = s.seasonNumber;
                                return (
                                    <button
                                        className="ps-choice"
                                        key={n}
                                        disabled={
                                            busy || !selectable.includes(n)
                                        }
                                        aria-pressed={seasons.includes(n)}
                                        onClick={() =>
                                            S(
                                                seasons.includes(n)
                                                    ? seasons.filter(
                                                          (i) => i !== n,
                                                      )
                                                    : [...seasons, n],
                                            )
                                        }
                                    >
                                        Season {n} · {s.episodeCount ?? 0}{" "}
                                        episodes
                                        <span>
                                            {taken[n]
                                                ? readable(taken[n])
                                                : seasons.includes(n)
                                                  ? "Selected"
                                                  : "Select"}
                                        </span>
                                    </button>
                                );
                            })}
                    {!seerrCanRequest(
                        api.user?.permissions ?? 0,
                        title.mediaType!,
                    ) ? (
                        <p>Requests are disabled for this profile.</p>
                    ) : !tv && !seerrMovieRequestable(data) ? (
                        <p>
                            {readable(
                                seerrMediaStatus(data.mediaInfo?.status ?? 1),
                            )}
                        </p>
                    ) : (
                        <button
                            className="primary"
                            disabled={busy || (tv && !seasons.length)}
                            onClick={async () => {
                                B(true);
                                E("");
                                try {
                                    await api.request(data, seasons);
                                    ok(true);
                                } catch (e) {
                                    E(failure(e));
                                } finally {
                                    B(false);
                                }
                            }}
                        >
                            {busy ? "Requesting…" : "Request"}
                        </button>
                    )}
                    {error && <p role="alert">{error}</p>}
                </>
            )}
        </>
    );
}
function Browse({
    api,
    close,
    manage = false,
}: {
    api: RequestsClient;
    close: () => void;
    manage?: boolean;
}) {
    const [view, V] = useState("Trending"),
        [query, Q] = useState(""),
        [page, P] = useState(1),
        [items, I] = useState<Result[]>(),
        [error, E] = useState(""),
        [selected, S] = useState<SeerrTitle>();
    useEffect(() => {
        if (selected) return;
        let live = true;
        I(undefined);
        E("");
        const timer = setTimeout(
            async () => {
                try {
                    const result =
                        view === "My requests"
                            ? await api.mine(page)
                            : (
                                  await (view === "Trending"
                                      ? api.trending(page)
                                      : query.trim()
                                        ? api.search(query.trim(), page)
                                        : Promise.resolve([]))
                              )
                                  .filter(
                                      (t) =>
                                          t.mediaType === "tv" ||
                                          t.mediaType === "movie",
                                  )
                                  .map((title) => ({ title }));
                    if (live) I(result);
                } catch (e) {
                    if (live) E(failure(e));
                }
            },
            view === "Search" ? 300 : 0,
        );
        return () => {
            live = false;
            clearTimeout(timer);
        };
    }, [view, query, page, selected, api]);
    return (
        <Sheet
            title="Requests"
            close={() => (selected ? S(undefined) : close())}
        >
            {selected ? (
                <RequestForm
                    api={api}
                    title={selected}
                    done={() => S(undefined)}
                />
            ) : (
                <>
                    <div className="ps-options">
                        {["Trending", "Search", "My requests"].map((v) => (
                            <button
                                key={v}
                                aria-pressed={view === v}
                                onClick={() => {
                                    V(v);
                                    P(1);
                                }}
                            >
                                {v}
                            </button>
                        ))}
                    </div>
                    {view === "Search" && (
                        <input
                            type="search"
                            aria-label="Search requests"
                            placeholder="Find a movie or series"
                            value={query}
                            onChange={(e) => {
                                Q(e.target.value);
                                P(1);
                            }}
                        />
                    )}
                    {error ? (
                        <p role="alert">{error}</p>
                    ) : !items ? (
                        <p role="status">Loading…</p>
                    ) : !items.length ? (
                        <p>
                            {view === "My requests"
                                ? "No requests yet."
                                : view === "Search" && !query
                                  ? "Enter a title to search."
                                  : "No titles found."}
                        </p>
                    ) : (
                        <Posters items={items} choose={S} />
                    )}
                    <div className="ps-options">
                        {page > 1 && (
                            <button onClick={() => P(page - 1)}>
                                Previous
                            </button>
                        )}
                        {!!items?.length && (
                            <button onClick={() => P(page + 1)}>Next</button>
                        )}
                    </div>
                    {manage && (
                        <button
                            onClick={async () => {
                                try {
                                    await api.disconnect();
                                    refresh();
                                    close();
                                } catch (e) {
                                    E(failure(e));
                                }
                            }}
                        >
                            Disconnect Seerr
                        </button>
                    )}
                </>
            )}
        </Sheet>
    );
}
export function Requests({
    client,
    settings = false,
}: {
    client: Jellyfin;
    settings?: boolean;
}) {
    const { api, ready } = useRequests(client);
    const [open, O] = useState(false),
        [mode, M] = useState<SeerrMode>("JELLYFIN"),
        [busy, B] = useState(false),
        [error, E] = useState("");
    if (!settings && !api.user) return null;
    return (
        <>
            <button
                disabled={!ready}
                className={settings ? "ps-choice" : "request-tab"}
                onClick={() => O(true)}
            >
                {settings ? (
                    <>
                        Requests (Seerr)
                        <span>
                            {api.user?.displayName ||
                                api.user?.username ||
                                api.user?.jellyfinUsername ||
                                (api.user ? "Connected" : "Not connected")}
                        </span>
                    </>
                ) : (
                    <>
                        <svg
                            className="navigation-icon"
                            viewBox="0 0 24 24"
                            aria-hidden
                        >
                            <path d="M3 4h18v15H3zM8 11h8m-4-4v8" />
                        </svg>
                        <span>Requests</span>
                    </>
                )}
            </button>
            {open &&
                (api.user ? (
                    <Browse
                        api={api}
                        manage={settings}
                        close={() => O(false)}
                    />
                ) : (
                    <Sheet title="Requests (Seerr)" close={() => O(false)}>
                        <form
                            onSubmit={async (e) => {
                                e.preventDefault();
                                const data = new FormData(e.currentTarget);
                                B(true);
                                E("");
                                try {
                                    await api.connect(
                                        String(data.get("url")),
                                        mode,
                                        String(data.get("user") ?? ""),
                                        String(data.get("secret")),
                                    );
                                    refresh();
                                } catch (e) {
                                    E(failure(e));
                                } finally {
                                    B(false);
                                }
                            }}
                        >
                            <p>
                                Use the Seerr address for your Jellyfin server.
                                Sign in only on a server you trust.
                            </p>
                            <label>
                                Seerr address
                                <input
                                    required
                                    name="url"
                                    autoComplete="url"
                                    placeholder="https://…"
                                />
                            </label>
                            <label className="ps-line">
                                Sign in with
                                <select
                                    value={mode}
                                    onChange={(e) =>
                                        M(e.target.value as SeerrMode)
                                    }
                                >
                                    <option value="JELLYFIN">Jellyfin</option>
                                    <option value="API_KEY">
                                        Seerr API key
                                    </option>
                                </select>
                            </label>
                            {mode === "JELLYFIN" && (
                                <label>
                                    Jellyfin username
                                    <input
                                        name="user"
                                        required
                                        autoComplete="username"
                                        defaultValue={client.account?.user.Name}
                                    />
                                </label>
                            )}
                            <label>
                                {mode === "JELLYFIN"
                                    ? "Jellyfin password"
                                    : "Seerr API key"}
                                <input
                                    type="password"
                                    key={mode}
                                    name="secret"
                                    required
                                    autoComplete="off"
                                />
                            </label>
                            {error && <p role="alert">{error}</p>}
                            <button className="primary" disabled={busy}>
                                {busy ? "Connecting…" : "Connect"}
                            </button>
                        </form>
                    </Sheet>
                ))}
        </>
    );
}
export function MissingTitles({
    client,
    query,
    library,
}: {
    client: Jellyfin;
    query: string;
    library: Item[];
}) {
    const { api } = useRequests(client),
        [titles, T] = useState<SeerrTitle[]>([]),
        [selected, S] = useState<SeerrTitle>();
    useEffect(() => {
        let live = true;
        T([]);
        if (api.user)
            api.search(query, 1).then(
                (r) => {
                    if (live) T(r);
                },
                () => {},
            );
        return () => {
            live = false;
        };
    }, [api.user, query]);
    const results = seerrSearchOffers(
        titles,
        library.map((i) => [i.Name, i.ProductionYear]),
    );
    return !results.length ? null : (
        <section>
            <h2>Not in your library</h2>
            <Posters items={results.map((title) => ({ title }))} choose={S} />
            {selected && (
                <Sheet title="Requests" close={() => S(undefined)}>
                    <RequestForm
                        title={selected}
                        api={api}
                        done={() => S(undefined)}
                    />
                </Sheet>
            )}
        </section>
    );
}
