/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
import React, { useState, useEffect } from "react";
import { Jellyfin, tr } from "@pictureshow/core";
import {
    homePinKey,
    homeEditorPinLabel,
    editableHomeKeys,
    moveHomeRow,
    resetHomeLayout,
    retryHomeSaveOnOpen,
    homePinPickerSupport,
    nextUpSeriesHint,
    type HomePin,
    type HomePinKind,
} from "../core/src/home-editor";
import {
    optionalHomeRows,
    isHomeRowVisible,
    toggleHomeRowVisibility,
} from "../core/src/personal-discovery";
import type { HomeItem } from "../core/src/home";
import { cachedHome, viewerLibraries } from "./home-data";
import { useHomePreferences } from "./home-store";
import { Sheet } from "./sheet";

const PIN_KINDS: readonly HomePinKind[] = [
    "COLLECTION",
    "PLAYLIST",
    "FAVORITES",
    "GENRE",
    "STUDIO",
];
function pinKindLabel(kind: HomePinKind): string {
    switch (kind) {
        case "COLLECTION":
            return tr("Collection");
        case "PLAYLIST":
            return tr("Playlist");
        case "FAVORITES":
            return tr("Favorites");
        case "GENRE":
            return tr("Genre");
        case "STUDIO":
            return tr("Studio");
    }
}
function pinPickerTitle(kind: HomePinKind): string {
    switch (kind) {
        case "COLLECTION":
            return tr("Pin a collection");
        case "PLAYLIST":
            return tr("Pin a playlist");
        case "FAVORITES":
            return tr("Pin favorites");
        case "GENRE":
            return tr("Pin a genre");
        case "STUDIO":
            return tr("Pin a studio");
    }
}
function PinPicker({
    client,
    kind,
    pins,
    add,
}: {
    client: Jellyfin;
    kind: HomePinKind;
    pins: HomePin[];
    add: (p: HomePin) => void;
}) {
    const [term, search] = useState(""),
        [offset, page] = useState(0),
        [choices, set] = useState<HomeItem[] | null>(),
        [attempt, retry] = useState(0);
    const named = kind === "GENRE" || kind === "STUDIO";
    useEffect(() => {
        let live = true;
        const timer = setTimeout(() => {
            const query = new URLSearchParams({
                recursive: "true",
                includeItemTypes: named
                    ? "Movie,Series"
                    : kind === "PLAYLIST"
                      ? "Playlist"
                      : "BoxSet",
                sortBy: "SortName",
                limit: "30",
                startIndex: String(offset),
                searchTerm: term.trim(),
            });
            client
                .catalog<{ Items: HomeItem[] }>(
                    (kind === "GENRE"
                        ? "Genres"
                        : kind === "STUDIO"
                          ? "Studios"
                          : "Items") +
                        "?" +
                        query,
                )
                .then(
                    (r) => {
                        if (live) set(r.Items ?? null);
                    },
                    () => {
                        if (live) set(null);
                    },
                );
        }, 250);
        return () => {
            live = false;
            clearTimeout(timer);
        };
    }, [client, kind, offset, term, attempt]);
    return (
        <>
            <input
                aria-label={tr("Search")}
                placeholder={tr("Search")}
                value={term}
                onChange={(e) => {
                    set(undefined);
                    page(0);
                    search(e.target.value);
                }}
            />
            {choices === undefined ? (
                <p role="status">{tr("Searching…")}</p>
            ) : choices === null ? (
                <button
                    onClick={() => {
                        set(undefined);
                        retry(attempt + 1);
                    }}
                >
                    {tr("Try again")}
                </button>
            ) : !choices.length ? (
                <p>{tr("No matches")}</p>
            ) : (
                choices.map((i) => {
                    const pin = { kind, value: named ? i.Name : i.Id },
                        pinned = pins.some(
                            (p) => homePinKey(p) === homePinKey(pin),
                        );
                    return (
                        <button
                            key={i.Id}
                            className="ps-choice"
                            disabled={pinned}
                            onClick={() => add(pin)}
                        >
                            {i.Name}
                            <span>
                                {homePinPickerSupport(pinned, i.ChildCount) ??
                                    // For translators: a button: pin this row to the Home page.
                                    tr("Pin")}
                            </span>
                        </button>
                    );
                })
            )}
            <div className="ps-options">
                {offset > 0 && (
                    <button
                        onClick={() => {
                            set(undefined);
                            page(offset - 30);
                        }}
                    >
                        {tr("Previous")}
                    </button>
                )}
                {choices?.length === 30 && (
                    <button
                        onClick={() => {
                            set(undefined);
                            page(offset + 30);
                        }}
                    >
                        {tr("Next")}
                    </button>
                )}
            </div>
        </>
    );
}

export function EditHome({
    client,
    close,
}: {
    client: Jellyfin;
    close: () => void;
}) {
    const {
        prefs: p,
        change,
        saving,
        retry,
        retrySave,
        status,
        ready,
    } = useHomePreferences(client);
    const [picker, pick] = useState<HomePinKind>(),
        [reset, confirm] = useState(false),
        [libs, setLibs] = useState<HomeItem[]>([]);
    const [moving, move] = useState<string>(),
        [draft, order] = useState<string[]>();
    const raw = cachedHome(client)?.raw ?? [];
    useEffect(() => {
        viewerLibraries(client).then(setLibs, () => {});
    }, [client]);
    useEffect(() => {
        if (retryHomeSaveOnOpen(ready, retrySave, saving)) retry();
    }, [ready]);
    const titles = new Map<string, string>([
        ["watching", tr("Continue watching")],
        ["resume", tr("Continue watching")],
        ["nextup", tr("Next up")],
    ]);
    for (const row of raw)
        if (row.key.startsWith("latest:")) titles.set(row.key, row.title);
    titles.set("libraries", tr("Libraries"));
    for (const pin of p.pins)
        titles.set(homePinKey(pin), homeEditorPinLabel(pin, raw));
    for (const [id, name] of optionalHomeRows()) titles.set(id, name);
    const keys = editableHomeKeys([...titles.keys()], {
        ...p,
        order: draft ?? p.order,
    });
    const add = (pin: HomePin) => {
        change((prev) => ({ ...prev, pins: [...prev.pins, pin] }));
        pick(undefined);
    };
    const series = new Map(
        raw
            .find((r) => r.key === "nextup")
            ?.items.flatMap((i) =>
                i.SeriesId ? [[i.SeriesId, i.SeriesName] as const] : [],
            ),
    );
    const drop = () => {
        if (draft) change((prev) => ({ ...prev, order: draft }));
        move(undefined);
        order(undefined);
    };
    return (
        <Sheet
            title={picker ? pinPickerTitle(picker) : tr("Edit Home")}
            close={() => (picker ? pick(undefined) : moving ? drop() : close())}
        >
            {picker ? (
                <PinPicker {...{ client, kind: picker, pins: p.pins, add }} />
            ) : (
                <>
                    {status && (
                        <p role="status">
                            {status}{" "}
                            {retrySave && !saving && (
                                <button onClick={retry}>{tr("Retry")}</button>
                            )}
                        </p>
                    )}
                    <h3>{tr("Rows")}</h3>
                    {keys.map((id) => {
                        const visible = isHomeRowVisible(id, p),
                            active = moving === id;
                        const step = (delta: number) =>
                            order(
                                moveHomeRow(draft ?? p.order, keys, id, delta),
                            );
                        return (
                            // Not shown: CSS class names.
                            <div className="ps-line home-row-line" key={id}>
                                <button
                                    disabled={!!moving}
                                    aria-pressed={visible}
                                    onClick={() =>
                                        change((prev) =>
                                            toggleHomeRowVisibility(prev, id),
                                        )
                                    }
                                >
                                    {titles.get(id)}
                                    <small>
                                        {visible ? tr("Shown") : tr("Hidden")}
                                    </small>
                                </button>
                                {id.startsWith("pin:") && !moving && (
                                    <button
                                        onClick={() =>
                                            change((prev) => ({
                                                ...prev,
                                                pins: prev.pins.filter(
                                                    (pin) =>
                                                        homePinKey(pin) !== id,
                                                ),
                                                hidden: prev.hidden.filter(
                                                    (x) => x !== id,
                                                ),
                                                order: prev.order.filter(
                                                    (x) => x !== id,
                                                ),
                                            }))
                                        }
                                    >
                                        {tr("Unpin")}
                                    </button>
                                )}
                                <button
                                    disabled={!!moving && !active}
                                    aria-label={
                                        active
                                            ? tr("Drop {title}", {
                                                  title: titles.get(id) ?? "",
                                              })
                                            : tr("Move {title}", {
                                                  title: titles.get(id) ?? "",
                                              })
                                    }
                                    onKeyDown={(e) => {
                                        if (
                                            active &&
                                            ["ArrowUp", "ArrowDown"].includes(
                                                e.key,
                                            )
                                        ) {
                                            e.preventDefault();
                                            step(e.key === "ArrowUp" ? -1 : 1);
                                        }
                                    }}
                                    onClick={() => (active ? drop() : move(id))}
                                >
                                    {active
                                        ? // For translators: a button: place the Home row being moved here.
                                          tr("Drop")
                                        : // For translators: a button: pick up a Home row to change its order.
                                          tr("Move")}
                                </button>
                                {active && (
                                    <>
                                        <button
                                            aria-label={tr("Move up")}
                                            onClick={() => step(-1)}
                                        >
                                            ↑
                                        </button>
                                        <button
                                            aria-label={tr("Move down")}
                                            onClick={() => step(1)}
                                        >
                                            ↓
                                        </button>
                                    </>
                                )}
                            </div>
                        );
                    })}
                    <h3>{tr("Pin a row")}</h3>
                    <div className="ps-options">
                        {PIN_KINDS.map((kind) => (
                            <button
                                key={kind}
                                disabled={
                                    kind === "FAVORITES" &&
                                    p.pins.some((pin) => pin.kind === kind)
                                }
                                onClick={() =>
                                    kind === "FAVORITES"
                                        ? add({ kind })
                                        : pick(kind)
                                }
                            >
                                {pinKindLabel(kind)}
                            </button>
                        ))}
                    </div>
                    <label className="ps-line">
                        {tr("Open the app on")}
                        <select
                            value={p.landing}
                            onChange={(e) => {
                                const landing = e.target.value;
                                change((prev) => ({ ...prev, landing }));
                            }}
                        >
                            <option value="home">{tr("Home")}</option>
                            <option value="libraries">{tr("Libraries")}</option>
                            {libs.map((l) => (
                                <option key={l.Id} value={"library:" + l.Id}>
                                    {l.Name}
                                </option>
                            ))}
                        </select>
                    </label>
                    <button
                        className="ps-choice"
                        aria-pressed={p.mergeWatching}
                        onClick={() =>
                            change((prev) => ({
                                ...prev,
                                mergeWatching: !prev.mergeWatching,
                            }))
                        }
                    >
                        {tr("Combine Continue watching and Next up")}
                        <span className="switch-face">
                            {p.mergeWatching ? tr("On") : tr("Off")}
                        </span>
                    </button>
                    {!!(series.size || p.hiddenSeries.length) && (
                        <h3>{tr("Next up")}</h3>
                    )}
                    {[...series].map(([id, name]) => (
                        <button
                            key={id}
                            className="ps-choice"
                            onClick={() =>
                                change((prev) => ({
                                    ...prev,
                                    hiddenSeries: prev.hiddenSeries.includes(id)
                                        ? prev.hiddenSeries.filter(
                                              (x) => x !== id,
                                          )
                                        : [...prev.hiddenSeries, id],
                                }))
                            }
                        >
                            {name}
                            <span>
                                {nextUpSeriesHint(!p.hiddenSeries.includes(id))}
                            </span>
                        </button>
                    ))}
                    {!!p.hiddenSeries.length && (
                        <button
                            onClick={() =>
                                change((prev) => ({
                                    ...prev,
                                    hiddenSeries: [],
                                }))
                            }
                        >
                            {tr("Restore all series")}
                        </button>
                    )}
                    <div className="ps-options">
                        {reset ? (
                            <>
                                <p>
                                    {tr(
                                        "Restore the default rows, Next up and start page?",
                                    )}
                                </p>
                                <button
                                    onClick={() => {
                                        change((prev) =>
                                            resetHomeLayout(prev, true),
                                        );
                                        confirm(false);
                                    }}
                                >
                                    {tr("Restore defaults")}
                                </button>
                                <button onClick={() => confirm(false)}>
                                    {tr("Cancel")}
                                </button>
                            </>
                        ) : (
                            <button onClick={() => confirm(true)}>
                                {tr("Reset Home")}
                            </button>
                        )}
                    </div>
                </>
            )}
        </Sheet>
    );
}
