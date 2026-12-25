/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
import React, { useEffect, useState } from "react";
import {
    counted,
    tr,
    trIn,
    trn,
    type Jellyfin,
    type Item,
} from "@pictureshow/core";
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
    type SeerrStatus,
} from "../core/src/seerr";
import { Icon } from "./icons";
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
type Result = { title: SeerrTitle; status?: SeerrStatus };
type BrowseView = "trending" | "search" | "mine";
const BROWSE_VIEWS: readonly BrowseView[] = ["trending", "search", "mine"];
function browseViewLabel(view: BrowseView): string {
    if (view === "trending") return tr("Trending");
    if (view === "search")
        // For translators: tab to search for titles to request.
        return tr("Search");
    return tr("My requests");
}
const label = (title: SeerrTitle) =>
    title.title || title.name || tr("Untitled");
function statusLabel(status: SeerrStatus): string {
    switch (status) {
        case "UNKNOWN":
            // For translators: status of a title or request in Seerr when its status is unknown.
            return tr("Unknown");
        case "PENDING":
            // For translators: status of a Seerr request waiting for approval.
            return tr("Pending");
        case "PROCESSING":
            // For translators: status of a Seerr request currently being downloaded or processed.
            return tr("Processing");
        case "PARTIAL":
            // For translators: status of a series in Seerr when only some seasons are available.
            return tr("Partial");
        case "AVAILABLE":
            return tr("Available");
        case "BLOCKED":
            return tr("Blocked");
        case "DELETED":
            // For translators: status of a title in Seerr that was deleted from the library.
            return tr("Deleted");
        case "APPROVED":
            return tr("Approved");
        case "DECLINED":
            return tr("Declined");
        case "FAILED":
            return tr("Failed");
        case "COMPLETED":
            // For translators: status of a Seerr request that has been completed.
            return trIn("a request", "Completed");
    }
}
const failure = (e: unknown) =>
    e instanceof Error ? e.message : tr("Could not reach the request server.");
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
                                t.mediaType === "movie"
                                    ? tr("Movie")
                                    : trIn("one title", "Series"),
                                statusLabel(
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
    if (!data) return <p role="status">{error || tr("Loading title…")}</p>;
    const tv = data.mediaType === "tv",
        taken = seerrTakenSeasons(data),
        selectable = seerrSelectableSeasons(data);
    return (
        <>
            <button onClick={done}>‹ {tr("Back")}</button>
            <h2>{label(data)}</h2>
            <p>{data.overview}</p>
            {sent ? (
                <p role="status">
                    {tr("Request sent. Check My requests for updates.")}
                </p>
            ) : (
                <>
                    {tv &&
                        data.seasons
                            ?.filter((s) => s.seasonNumber > 0)
                            .map((s) => {
                                const n = s.seasonNumber;
                                const episodes = s.episodeCount ?? 0;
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
                                        {tr("Season {number}", { number: n })} ·{" "}
                                        {trn(
                                            episodes,
                                            "{n} episode",
                                            "{n} episodes",
                                            { n: counted(episodes) },
                                        )}
                                        <span>
                                            {taken[n]
                                                ? statusLabel(taken[n])
                                                : seasons.includes(n)
                                                  ? tr("Selected")
                                                  : // For translators: label on a season row showing it can be selected to request.
                                                    tr("Select")}
                                        </span>
                                    </button>
                                );
                            })}
                    {!seerrCanRequest(
                        api.user?.permissions ?? 0,
                        title.mediaType!,
                    ) ? (
                        <p>{tr("Requests are disabled for this profile.")}</p>
                    ) : !tv && !seerrMovieRequestable(data) ? (
                        <p>
                            {statusLabel(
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
                            {busy
                                ? tr("Requesting…")
                                : // For translators: button that submits a request for the title.
                                  tr("Request")}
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
    const [view, V] = useState<BrowseView>("trending"),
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
                        view === "mine"
                            ? await api.mine(page)
                            : (
                                  await (view === "trending"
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
            view === "search" ? 300 : 0,
        );
        return () => {
            live = false;
            clearTimeout(timer);
        };
    }, [view, query, page, selected, api]);
    return (
        <Sheet
            title={tr("Requests")}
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
                        {BROWSE_VIEWS.map((v) => (
                            <button
                                key={v}
                                aria-pressed={view === v}
                                onClick={() => {
                                    V(v);
                                    P(1);
                                }}
                            >
                                {browseViewLabel(v)}
                            </button>
                        ))}
                    </div>
                    {view === "search" && (
                        <input
                            type="search"
                            aria-label={tr("Search requests")}
                            placeholder={tr("Find a movie or series")}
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
                        <p role="status">{tr("Loading…")}</p>
                    ) : !items.length ? (
                        <p>
                            {view === "mine"
                                ? tr("No requests yet.")
                                : view === "search" && !query
                                  ? tr("Enter a title to search.")
                                  : tr("No titles found.")}
                        </p>
                    ) : (
                        <Posters items={items} choose={S} />
                    )}
                    <div className="ps-options">
                        {page > 1 && (
                            <button onClick={() => P(page - 1)}>
                                {
                                    // For translators: button to go to the previous page of request results.
                                    tr("Previous")
                                }
                            </button>
                        )}
                        {!!items?.length && (
                            <button onClick={() => P(page + 1)}>
                                {
                                    // For translators: button to go to the next page of request results.
                                    tr("Next")
                                }
                            </button>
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
                            {tr("Disconnect Seerr")}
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
                className={settings ? "ps-choice" : "requests-open"}
                onClick={() => O(true)}
            >
                {settings ? (
                    <>
                        {tr("Requests (Seerr)")}
                        <span>
                            {api.user?.displayName ||
                                api.user?.username ||
                                api.user?.jellyfinUsername ||
                                (api.user
                                    ? // For translators: status when Seerr is connected.
                                      tr("Connected")
                                    : tr("Not connected"))}
                        </span>
                    </>
                ) : (
                    <>
                        <Icon className="navigation-icon" name="requests" />
                        <span>{tr("Requests")}</span>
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
                    <Sheet title={tr("Requests (Seerr)")} close={() => O(false)}>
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
                                {tr(
                                    "Use the Seerr address for your Jellyfin server. Sign in only on a server you trust.",
                                )}
                            </p>
                            <label>
                                {tr("Seerr address")}
                                <input
                                    required
                                    name="url"
                                    autoComplete="url"
                                    placeholder="https://…"
                                />
                            </label>
                            <label className="ps-line">
                                {tr("Sign in with")}
                                <select
                                    value={mode}
                                    onChange={(e) =>
                                        M(e.target.value as SeerrMode)
                                    }
                                >
                                    <option value="JELLYFIN">Jellyfin</option>
                                    <option value="API_KEY">
                                        {tr("Seerr API key")}
                                    </option>
                                </select>
                            </label>
                            {mode === "JELLYFIN" && (
                                <label>
                                    {tr("Jellyfin username")}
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
                                    ? tr("Jellyfin password")
                                    : tr("Seerr API key")}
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
                                {busy ? tr("Connecting…") : tr("Connect")}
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
            <h2>{tr("Not in your library")}</h2>
            <Posters items={results.map((title) => ({ title }))} choose={S} />
            {selected && (
                <Sheet title={tr("Requests")} close={() => S(undefined)}>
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
