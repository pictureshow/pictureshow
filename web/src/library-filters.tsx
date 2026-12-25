/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
// BROWSE-01/02/10: the library Filters sheet, the same rows in the same order as Android. Choices
// come from the viewer's own library (ACCESS-01: the parent is read first, so a denied library
// offers none), and one the server has no list for isn't shown.
import { Icon } from "./icons";
import React, { useEffect, useId, useRef, useState } from "react";
import { spatialKey } from "./navigation";
import { encode, type Jellyfin } from "@pictureshow/core";
import {
    RESOLUTIONS,
    WATCH_STATES,
    constraintKeys,
    filterLanguages,
    filterResultLabel,
    normalizeFilters,
    watchState,
    withWatchState,
    type FilterLanguage,
    type LanguageFacet,
    type LibraryFilters,
    type Resolution,
} from "./library-browse";

type Facets = {
    Genres?: string[];
    Years?: number[];
    OfficialRatings?: string[];
    Tags?: string[];
};
type Languages = {
    AudioLanguages?: LanguageFacet[];
    SubtitleLanguages?: LanguageFacet[];
};
type Named = { Id: string; Name: string };
type Pick = "Studio" | "Tag" | "Person";

const message = (error: unknown) =>
    error instanceof Error
        ? error.message
        : "The server could not complete the request. Try again.";

/** A long list opens in the same sheet: found by name, one chosen. */
function Picker({
    client,
    parentId,
    kind,
    tags,
    chosen,
    choose,
    back,
}: {
    client: Jellyfin;
    parentId: string;
    kind: Pick;
    tags: string[];
    chosen?: Named;
    choose: (value?: Named) => void;
    back: () => void;
}) {
    const name = useId(),
        [term, setTerm] = useState(""),
        [found, setFound] = useState<Named[]>(),
        [error, setError] = useState(""),
        [attempt, setAttempt] = useState(0);
    useEffect(() => {
        const wanted = term.trim();
        setError("");
        if (kind === "Tag") {
            setFound(
                tags
                    .filter((t) =>
                        t.toLowerCase().includes(wanted.toLowerCase()),
                    )
                    .slice(0, 60)
                    .map((t) => ({ Id: t, Name: t })),
            );
            return;
        }
        let live = true;
        setFound(undefined);
        const timer = setTimeout(
            () => {
                (async () => {
                    // Metadata routes can list a denied parent; the item read authorizes it.
                    await client.catalog(`Items/${encode(parentId)}`);
                    return client.catalog<{ Items?: Named[] }>(
                        `${kind === "Person" ? "Persons" : "Studios"}?${new URLSearchParams(
                            {
                                parentId,
                                limit: "60",
                                ...(wanted ? { searchTerm: wanted } : {}),
                            },
                        )}`,
                    );
                })()
                    .then((page) => live && setFound(page.Items ?? []))
                    .catch((e) => live && setError(message(e)));
            },
            wanted ? 300 : 0,
        );
        return () => {
            live = false;
            clearTimeout(timer);
        };
    }, [term, kind, parentId, attempt]);
    // The chosen one stays listed and checked when it is outside the results.
    const same = (a: Named, b?: Named) =>
        !!b && (kind === "Person" ? a.Id === b.Id : a.Name === b.Name);
    const choices = [
        ...(chosen && !found?.some((v) => same(v, chosen)) ? [chosen] : []),
        ...(found ?? []),
    ];
    return (
        <>
            <div className="sheet-top library-filter-pick-top">
                <button
                    type="button"
                    className="sheet-close"
                    aria-label="Back to filters"
                    title="Back"
                    onClick={back}
                >
                    <Icon name="back" />
                </button>
                <h2>{kind}</h2>
            </div>
            <div className="library-filter-people">
                <input
                    aria-label={"Find a " + kind.toLowerCase()}
                    placeholder={"Find a " + kind.toLowerCase()}
                    type="search"
                    autoFocus
                    value={term}
                    onChange={(e) => setTerm(e.target.value)}
                    onKeyDown={(e) => {
                        // Enter searches here; it never applies the form.
                        if (e.key === "Enter") e.preventDefault();
                    }}
                />
                <div
                    role="radiogroup"
                    aria-label={kind}
                    onKeyDown={(e) => {
                        if (e.key !== "Enter") return;
                        e.preventDefault();
                        (e.target as HTMLElement).click();
                    }}
                >
                    {[undefined, ...choices].map((value) => (
                        <label key={value?.Id ?? "any"}>
                            <input
                                type="radio"
                                name={name}
                                checked={value ? same(value, chosen) : !chosen}
                                onChange={() => choose(value)}
                                onClick={() => {
                                    if (value ? same(value, chosen) : !chosen)
                                        back();
                                }}
                            />
                            {value?.Name ?? "Any"}
                        </label>
                    ))}
                </div>
                {!found && !error && <p role="status">Loading choices…</p>}
                {found && !found.length && term.trim() && (
                    <p>Nothing matches “{term.trim()}”.</p>
                )}
                {error && (
                    <div role="alert">
                        <p>Choices couldn't load. {error}</p>
                        <button
                            type="button"
                            onClick={() => setAttempt((a) => a + 1)}
                        >
                            Retry
                        </button>
                    </div>
                )}
            </div>
        </>
    );
}

export function FilterDialog({
    client,
    parentId,
    collectionType,
    value,
    count,
    onApply,
    onClose,
}: {
    client: Jellyfin;
    parentId: string;
    collectionType?: string | null;
    value: LibraryFilters;
    /** How many titles these choices leave. */
    count: (filters: LibraryFilters) => Promise<number | undefined>;
    onApply: (filters: LibraryFilters) => void;
    onClose: () => void;
}) {
    const ref = useRef<HTMLDialogElement>(null),
        id = useId(),
        [draft, setDraft] = useState<LibraryFilters>(value),
        [facets, setFacets] = useState<Facets>(),
        [languages, setLanguages] = useState<Languages>({}),
        [error, setError] = useState(""),
        [attempt, setAttempt] = useState(0),
        [matching, setMatching] = useState<number>(),
        [pick, setPick] = useState<Pick>(),
        opener = useRef<Pick>(undefined),
        shows = collectionType === "tvshows";
    useEffect(() => {
        const dialog = ref.current;
        if (dialog && !dialog.open) dialog.showModal();
        // The browser would choose the close button.
        dialog?.querySelector("select")?.focus();
    }, []);
    useEffect(() => {
        let live = true;
        setFacets(undefined);
        setError("");
        (async () => {
            await client.catalog(`Items/${encode(parentId)}`);
            return client.catalog<Facets>(
                `Items/Filters?parentId=${encode(parentId)}`,
            );
        })()
            .then((value) => live && setFacets(value))
            .catch((e) => live && setError(message(e)));
        // A server that can't list languages answers with none, and those rows stay away.
        client
            .catalog<Languages>(
                "Items/Filters2?" +
                    new URLSearchParams({
                        parentId,
                        recursive: "true",
                        ...(collectionType === "movies"
                            ? { includeItemTypes: "Movie" }
                            : shows
                              ? { includeItemTypes: "Series" }
                              : {}),
                    }),
            )
            .then((value) => live && setLanguages(value ?? {}))
            .catch(() => {});
        return () => {
            live = false;
        };
    }, [parentId, attempt]);
    // The button says what it will show, before it is pressed.
    const wanted = normalizeFilters(draft),
        asked = JSON.stringify({ ...wanted, personName: undefined });
    useEffect(() => {
        let live = true;
        const timer = setTimeout(
            () =>
                count(wanted).then(
                    (n) => live && setMatching(n),
                    () => live && setMatching(undefined),
                ),
            200,
        );
        return () => {
            live = false;
            clearTimeout(timer);
        };
    }, [asked]);
    useEffect(() => {
        if (pick) opener.current = pick;
        else if (opener.current)
            ref.current
                ?.querySelector<HTMLElement>(`[data-pick="${opener.current}"]`)
                ?.focus();
    }, [pick]);
    const set = (patch: LibraryFilters) =>
        setDraft((current) => ({ ...current, ...patch }));
    const years = [...new Set(facets?.Years ?? [])].sort((a, b) => b - a),
        decades = [...new Set(years.map((y) => Math.floor(y / 10) * 10))];
    const row = (
        label: string,
        chosen: string,
        options: React.ReactNode,
        change: (value: string) => void,
        extra: { disabled?: boolean; autoFocus?: boolean } = {},
    ) => {
        const at = id + label.replaceAll(" ", "-");
        return (
            <div className="library-filter-row">
                <label htmlFor={at}>{label}</label>
                <select
                    id={at}
                    value={chosen}
                    onChange={(e) => change(e.target.value)}
                    {...extra}
                >
                    {options}
                </select>
            </div>
        );
    };
    /** "Any" and the server's list; what is chosen stays listed when the list lacks it. */
    const anyOf = (list: string[], chosen?: string | null) => (
        <>
            <option value="">Any</option>
            {[
                ...new Set([
                    ...(chosen && !list.includes(chosen) ? [chosen] : []),
                    ...list,
                ]),
            ].map((v) => (
                <option key={v}>{v}</option>
            ))}
        </>
    );
    const toggle = (
        label: string,
        on: boolean,
        change: (v: boolean) => void,
    ) => (
        <label className="library-filter-row">
            <span>{label}</span>
            <input
                type="checkbox"
                role="switch"
                className="switch"
                checked={on}
                onChange={(e) => change(e.target.checked)}
            />
        </label>
    );
    const picker = (kind: Pick, chosen?: string | null) => (
        <button
            type="button"
            className="library-filter-row"
            data-pick={kind}
            onClick={() => setPick(kind)}
        >
            {kind}
            <span>{chosen ?? "Any"}</span>
            <Icon name="chevron-right" />
        </button>
    );
    const language = (
        label: string,
        list: LanguageFacet[] | undefined,
        chosen: FilterLanguage | null | undefined,
        change: (v: FilterLanguage | null) => void,
    ) => {
        const all = filterLanguages(list ?? []);
        if (!all.length && !chosen) return null;
        return row(
            label,
            chosen?.name ?? "",
            anyOf(
                all.map((l) => l.name),
                chosen?.name,
            ),
            (name) => change(all.find((l) => l.name === name) ?? null),
        );
    };
    const waiting = { disabled: !facets };
    return (
        <dialog
            ref={ref}
            className="library-filters"
            onKeyDown={(e) => {
                if (!e.defaultPrevented)
                    spatialKey(e.nativeEvent, () =>
                        pick ? setPick(undefined) : ref.current?.close(),
                    );
            }}
            onCancel={(e) => {
                if (!pick) return;
                e.preventDefault();
                setPick(undefined);
            }}
            aria-labelledby={`${id}-title`}
            onClose={onClose}
            onClick={(e) => {
                if (e.target === ref.current) ref.current?.close();
            }}
        >
            <form
                method="dialog"
                onSubmit={(e) => {
                    e.preventDefault();
                    onApply(normalizeFilters(draft));
                    ref.current?.close();
                }}
            >
                {pick && (
                    <Picker
                        client={client}
                        parentId={parentId}
                        kind={pick}
                        tags={[...new Set(facets?.Tags ?? [])].sort((a, b) =>
                            a.localeCompare(b),
                        )}
                        chosen={
                            pick === "Person"
                                ? draft.personId
                                    ? {
                                          Id: draft.personId,
                                          Name:
                                              draft.personName ??
                                              "Selected person",
                                      }
                                    : undefined
                                : pick === "Studio"
                                  ? draft.studio
                                      ? { Id: draft.studio, Name: draft.studio }
                                      : undefined
                                  : draft.tag
                                    ? { Id: draft.tag, Name: draft.tag }
                                    : undefined
                        }
                        choose={(v) => {
                            set(
                                pick === "Person"
                                    ? {
                                          personId: v?.Id ?? null,
                                          personName: v?.Name ?? null,
                                      }
                                    : pick === "Studio"
                                      ? { studio: v?.Name ?? null }
                                      : { tag: v?.Name ?? null },
                            );
                            setPick(undefined);
                        }}
                        back={() => setPick(undefined)}
                    />
                )}
                <div className="sheet-top" hidden={!!pick}>
                    <h2 id={`${id}-title`}>Filters</h2>
                    <button
                        type="button"
                        className="sheet-close sheet-done"
                        aria-label="Cancel"
                        title="Close"
                        onClick={() => ref.current?.close()}
                    >
                        <Icon name="close" />
                    </button>
                </div>
                <div
                    className="library-filter-fields"
                    data-lines
                    hidden={!!pick}
                >
                    {error && (
                        <div className="library-filter-error" role="alert">
                            <p>Choices couldn't load. {error}</p>
                            <button
                                type="button"
                                onClick={() => setAttempt((a) => a + 1)}
                            >
                                Retry
                            </button>
                        </div>
                    )}
                    {row(
                        "Watched or not",
                        watchState(draft),
                        WATCH_STATES.map(([key, label]) => (
                            <option key={key} value={key}>
                                {label}
                            </option>
                        )),
                        (key) => setDraft((d) => withWatchState(d, key)),
                        { autoFocus: true },
                    )}
                    {toggle("Favorites", !!draft.favorite, (favorite) =>
                        set({ favorite }),
                    )}
                    {shows &&
                        row(
                            "Still being made",
                            draft.status ?? "",
                            <>
                                <option value="">Any</option>
                                <option value="Continuing">
                                    Still running
                                </option>
                                <option value="Ended">Ended</option>
                            </>,
                            (v) =>
                                set({
                                    status:
                                        (v as "Continuing" | "Ended") || null,
                                }),
                        )}
                    {row(
                        "Genre",
                        draft.genre ?? "",
                        anyOf(facets?.Genres ?? [], draft.genre),
                        (v) => set({ genre: v || null }),
                        waiting,
                    )}
                    {picker("Studio", draft.studio)}
                    {(!!facets?.Tags?.length || !!draft.tag) &&
                        picker("Tag", draft.tag)}
                    {row(
                        "Year",
                        draft.year != null ? String(draft.year) : "",
                        <>
                            <option value="">Any</option>
                            {draft.year != null &&
                                !years.includes(draft.year) && (
                                    <option>{draft.year}</option>
                                )}
                            {decades.map((decade) => (
                                <optgroup key={decade} label={`${decade}s`}>
                                    {years
                                        .filter(
                                            (y) =>
                                                Math.floor(y / 10) * 10 ===
                                                decade,
                                        )
                                        .map((y) => (
                                            <option key={y}>{y}</option>
                                        ))}
                                </optgroup>
                            ))}
                        </>,
                        (v) => set({ year: v ? Number(v) : null }),
                        waiting,
                    )}
                    {row(
                        "Age rating",
                        draft.officialRating ?? "",
                        anyOf(
                            facets?.OfficialRatings ?? [],
                            draft.officialRating,
                        ),
                        (v) => set({ officialRating: v || null }),
                        waiting,
                    )}
                    {row(
                        "Picture quality",
                        draft.resolution ?? "ANY",
                        RESOLUTIONS.filter(
                            (r) =>
                                !shows ||
                                ["ANY", "HD", "UHD"].includes(r.value),
                        ).map((r) => (
                            <option key={r.value} value={r.value}>
                                {shows && r.value === "HD"
                                    ? "HD or better"
                                    : r.summary}
                            </option>
                        )),
                        (v) => set({ resolution: v as Resolution }),
                    )}
                    {language(
                        "Audio language",
                        languages.AudioLanguages,
                        draft.audio,
                        (audio) => set({ audio }),
                    )}
                    {language(
                        "Subtitle language",
                        languages.SubtitleLanguages,
                        draft.subtitles,
                        (subtitles) => set({ subtitles }),
                    )}
                    {toggle("Has subtitles", !!draft.hasSubtitles, (v) =>
                        set({ hasSubtitles: v }),
                    )}
                    {toggle("Has a trailer", !!draft.hasTrailer, (v) =>
                        set({ hasTrailer: v }),
                    )}
                    {toggle("Has extras", !!draft.hasExtras, (v) =>
                        set({ hasExtras: v }),
                    )}
                    {picker(
                        "Person",
                        draft.personId
                            ? (draft.personName ?? "Selected person")
                            : null,
                    )}
                </div>
                <div
                    className="library-filter-actions action-row"
                    hidden={!!pick}
                >
                    <button type="submit" className="primary">
                        {filterResultLabel(
                            matching,
                            collectionType,
                            constraintKeys(draft).length > 0,
                        )}
                    </button>
                    <button type="button" onClick={() => setDraft({})}>
                        Clear all
                    </button>
                </div>
            </form>
        </dialog>
    );
}
