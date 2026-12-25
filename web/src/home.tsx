import { rememberPosters } from "./wall";
import { ListeningCard, ListeningHero, useListeningCard } from "./music";
import { Devices } from "./devices";
/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
import React, { useState, useEffect, useLayoutEffect, useRef } from "react";
import { flushSync } from "react-dom";
import { Jellyfin, decimal, sentences, tr } from "@pictureshow/core";
import {
    heroArt,
    heroFacts,
    homeSummary,
    showHeroFacts,
    type ArtRef,
} from "../core/src/catalog-presentation";
import { episodeTitle, resumeProgress } from "../core/src/detail-family";
import { homeNotice, type HomeItem, type HomePrefs } from "../core/src/home";
import {
    Cards,
    useScrollMemory,
    RetryNotice,
    type CatalogDestination,
    type CatalogItem,
} from "./catalog";
import {
    cachedHome,
    streamHome,
    rowDestination,
    withoutWatching,
} from "./home-data";
import { WATCHING_CHANGED, type WatchingChange } from "./watching";
import { timeLeft } from "../core/src/detail-family";
import { Backdrop } from "./backdrop";
import { Icon } from "./icons";
import { PersonFace } from "./person";
import { onStopSaved } from "./last-stop";
import { playTitle, playsFromCard } from "./play-title";
import { TitleName } from "./title-logo";
import {
    Lengths,
    clockTime,
    factLine,
    imageOf,
    pictureWidth,
    useClock,
} from "./title-parts";
import { EditHome } from "./edit-home";
import { useHomePreferences } from "./home-store";
import { useReach } from "./reach";
import { viewerLibraries } from "./home-data";
import { watchingPlace } from "../core/src/catalog-return";
import { homeLanding } from "../core/src/home-editor";
const landed = new WeakSet<Jellyfin>();

// The wide layout, whose hero stays on screen; the same query as in home.css.
const walks = () =>
    // Not shown: CSS media query.
    matchMedia("(min-width: 1000px) and (min-height: 481px)").matches;
export function HomeHero({
    client,
    item,
    showClock,
    showLogo,
    navigate,
    onError,
}: {
    showClock: boolean;
    showLogo: boolean;
    client: Jellyfin;
    item?: HomeItem;
    navigate: (route: CatalogDestination) => void;
    onError: (err: unknown) => void;
}) {
    const clock = useClock(),
        [width] = useState(pictureWidth),
        [note, setNote] = useState("");
    useEffect(() => setNote(""), [item?.Id]);
    const art = item && heroArt(item),
        facts = item && heroFacts(item, clock),
        summary = item && homeSummary(item),
        // A phone's top is picture or nothing: a poster will do.
        poster =
            innerWidth < 600 && item?.ImageTags?.Primary
                ? {
                      itemId: item.Id,
                      type: "Primary",
                      tag: item.ImageTags.Primary,
                  }
                : null,
        backdrop = (art?.backdrop ?? poster) as ArtRef | null,
        series = item?.Type === "Episode" ? item.SeriesName : null,
        left = item && resumeProgress(item),
        plays = item && playsFromCard(item as CatalogItem);
    return (
        <>
            {backdrop && (
                <Backdrop
                    client={client}
                    path={imageOf(backdrop, width)}
                    hash={
                        item?.ImageBlurHashes?.[backdrop.type]?.[backdrop.tag]
                    }
                    words=".home-hero-copy"
                    corner={showClock}
                />
            )}
            <div className="home-hero" aria-label={tr("Featured title")}>
                {item && (
                    <div className="home-hero-copy">
                        <div className="title-place">
                            <TitleName
                                client={client}
                                logo={showLogo ? art?.logo : undefined}
                                name={series ?? item.Name}
                                level={2}
                                label={[tr("Featured title"), series, item.Name]
                                    .filter(Boolean)
                                    .join(", ")}
                            />
                        </div>
                        {series && (
                            <div
                                // Not shown: CSS class names.
                                className="home-episode catalog-card-title"
                                aria-hidden="true"
                            >
                                {[facts?.episodeCode, episodeTitle(item)]
                                    .filter(Boolean)
                                    .join(" · ")}
                            </div>
                        )}
                        {facts && showHeroFacts(item, clock) && (
                            // Not shown: CSS class names.
                            <p className="home-facts facts">
                                <Lengths>
                                    {factLine([
                                        facts.year,
                                        // A title that was started says what is left of it.
                                        timeLeft(item) ?? facts.runtime,
                                        facts.officialRating,
                                        facts.communityRating
                                            ? `★ ${decimal(facts.communityRating, 1, true)}`
                                            : null,
                                    ])}
                                </Lengths>
                            </p>
                        )}
                        {summary && (
                            // Not shown: CSS class names.
                            <p className="home-summary clamp">{summary}</p>
                        )}
                        <div className="hero-actions">
                            {plays && (
                                <button
                                    className="primary"
                                    data-focus="hero:play"
                                    aria-label={
                                        left
                                            ? tr("Resume {name}", {
                                                  name: item.Name,
                                              })
                                            : tr("Play {name}", {
                                                  name: item.Name,
                                              })
                                    }
                                    onClick={() =>
                                        void playTitle(
                                            client,
                                            item as CatalogItem,
                                            navigate,
                                        ).then((played) => {
                                            if (!played)
                                                setNote(
                                                    tr(
                                                        "There is nothing to play here yet.",
                                                    ),
                                                );
                                        }, onError)
                                    }
                                >
                                    <Icon name="play" />
                                    {left
                                        ? // For translators: a button that goes on with a film or episode where the viewer stopped.
                                          tr("Resume")
                                        : // For translators: the button that starts a film or episode.
                                          tr("Play")}
                                </button>
                            )}
                            <button
                                className={
                                    plays
                                        ? "hero-details"
                                        : // Not shown: CSS class names.
                                          "hero-details primary"
                                }
                                data-focus="hero:details"
                                aria-label={tr("Details of {title}", {
                                    title: item.Name,
                                })}
                                onClick={() =>
                                    navigate({ kind: "detail", id: item.Id })
                                }
                            >
                                <Icon name="info" />
                                {tr("Details")}
                            </button>
                        </div>
                        {note && <p role="status">{note}</p>}
                    </div>
                )}
            </div>
        </>
    );
}
function Clock() {
    const clock = useClock();
    return (
        <time className="home-clock" dateTime={new Date(clock).toISOString()}>
            {clockTime(clock)}
        </time>
    );
}
/** Home's own shapes, until the first row is here. */
function HomeWaiting() {
    return (
        // Not shown: CSS class names.
        <div className="home-waiting waiting" role="status">
            <span className="sr-only">{tr("Loading your library…")}</span>
            <div className="home-hero" aria-hidden="true">
                <div className="home-hero-copy">
                    <div className="title-place">
                        <span className="shape" />
                    </div>
                    <span className="shape" />
                    <span className="shape" />
                    <span className="shape" />
                </div>
            </div>
            {(["wide", "poster"] as const).map((shape) => (
                <div className="catalog-shelf" key={shape} aria-hidden="true">
                    <span
                        // Not shown: CSS class names.
                        className="shape shape-heading"
                    />
                    <ul className="catalog-cards">
                        {[...Array(9).keys()].map((n) => (
                            <li key={n} data-shape={shape}>
                                <span
                                    // Not shown: CSS class names.
                                    className="shape catalog-art"
                                />
                            </li>
                        ))}
                    </ul>
                </div>
            ))}
        </div>
    );
}
export function Home({
    showClock = true,
    showLogo = true,
    client,
    label = client.server.name,
    navigate,
    onError,
    onSwitchUser,
    onSignOut,
}: {
    client: Jellyfin;
    label?: string;
    showClock?: boolean;
    showLogo?: boolean;
    navigate: (route: CatalogDestination) => void;
    onError: (err: unknown) => void;
    onSwitchUser?: () => void;
    onSignOut?: () => void;
}) {
    const [data, setData] = useState(() => cachedHome(client)),
        [attempt, setAttempt] = useState(0),
        [busy, setBusy] = useState(true);
    const listening = useListeningCard();
    const [focused, setFocused] = useState<string>();
    const [settledFocus, setSettledFocus] = useState<string>();
    useEffect(() => {
        const timer = setTimeout(() => setSettledFocus(focused), 250);
        return () => clearTimeout(timer);
    }, [focused]);
    const key = JSON.stringify([client.server.url, client.account!.user.Id]);
    const ref = useScrollMemory("home:" + key, !!data?.rows.length);
    // Keyboard and remote walk as on TV: the focused shelf is held where the first one
    // rests, the hero's words stay above it and the shelves already passed are hidden.
    // Any other scroll lets go, and the words leave with the page like everything else.
    const held = useRef<{ shelf: HTMLElement; top: number } | null>(null);
    const [heldRow, setHeldRow] = useState<string>();
    const hold = (shelf: HTMLElement) => {
        const page = ref.current,
            first = page?.querySelector(".catalog-shelf"),
            card = shelf.querySelector(".catalog-card");
        if (!page || !first || !card) return;
        const top = () => shelf.getBoundingClientRect().top;
        const rest =
            first.getBoundingClientRect().top -
            page.getBoundingClientRect().top;
        // A short window shows the whole card first; its words then scroll away.
        const room =
            innerHeight - (card.getBoundingClientRect().bottom - top()) - 24;
        const fits = room >= rest - 24;
        window.scrollBy(0, top() - Math.max(0, Math.min(rest, room)));
        held.current = fits ? { shelf, top: top() } : null;
        setHeldRow(
            fits
                ? shelf.querySelector<HTMLElement>("[data-shelf]")?.dataset
                      .shelf
                : undefined,
        );
    };
    const rehold = useRef(() => {});
    rehold.current = () => {
        if (!held.current?.shelf.isConnected) return;
        if (walks()) hold(held.current.shelf);
        else {
            // The window left the wide layout: let go without moving the page.
            held.current = null;
            setHeldRow(undefined);
        }
    };
    // Rows that arrive late or a resized window move the held shelf; put it back.
    useLayoutEffect(() => rehold.current(), [data]);
    useEffect(() => {
        const page = ref.current;
        // Flushed at once, so no frame shows a shelf over the words.
        const release = () => {
            if (!held.current) return;
            held.current = null;
            flushSync(() => setHeldRow(undefined));
        };
        const wheel = (e: WheelEvent) => {
            if (!e.ctrlKey && Math.abs(e.deltaY) > Math.abs(e.deltaX))
                release();
        };
        const scroll = () => {
            const h = held.current;
            if (h && Math.abs(h.shelf.getBoundingClientRect().top - h.top) > 2)
                release();
        };
        const resize = () => rehold.current();
        page?.addEventListener("wheel", wheel, { passive: true });
        window.addEventListener("scroll", scroll, { passive: true });
        window.addEventListener("resize", resize);
        return () => {
            page?.removeEventListener("wheel", wheel);
            window.removeEventListener("scroll", scroll);
            window.removeEventListener("resize", resize);
        };
    }, [ref]);
    const { prefs, ready } = useHomePreferences(client, onError);
    const [editing, edit] = useState(false);
    const { pulling, reach } = useReach(
        client,
        !!data?.unreachable,
        busy,
        editing,
        () => setAttempt((a) => a + 1),
    );
    useEffect(() => {
        if (!ready || landed.has(client)) return;
        let live = true;
        const apply = (libs: HomeItem[]) => {
            if (!live || landed.has(client)) return;
            landed.add(client);
            const target = homeLanding(
                true,
                false,
                prefs.landing,
                libs.map((i) => i.Id),
            );
            if (target === "libraries") navigate({ kind: "libraries" });
            else if (target?.startsWith("library:"))
                navigate({ kind: "detail", id: target.slice(8) });
        };
        if (prefs.landing.startsWith("library:"))
            viewerLibraries(client).then(apply, () => apply([]));
        else apply([]);
        return () => {
            live = false;
        };
    }, [client, ready]);
    const along = useRef(false),
        waiting = useRef<typeof data>(undefined);
    const watching = () =>
        ref.current?.querySelector<HTMLElement>(
            '[data-shelf="watching"],[data-shelf="resume"]',
        );
    const previous = useRef(data),
        scrolled = useRef(false);
    function releaseRow() {
        along.current = false;
        scrolled.current = false;
        if (waiting.current) {
            setData(waiting.current);
            waiting.current = undefined;
        }
    }
    // What the player just reported is in: the rows read before it are old.
    useEffect(
        () => onStopSaved(client, () => setAttempt((a) => a + 1)),
        [client],
    );
    // HOME-32: a title taken out leaves at once, also while the viewer is along the row.
    useEffect(() => {
        const moved = (event: Event) => {
            const { item, out } = (event as CustomEvent<WatchingChange>).detail;
            along.current = scrolled.current = false;
            waiting.current = undefined;
            if (out) setData((d) => d && withoutWatching(d, item));
            setAttempt((a) => a + 1);
        };
        window.addEventListener(WATCHING_CHANGED, moved);
        return () => window.removeEventListener(WATCHING_CHANGED, moved);
    }, [client]);
    useLayoutEffect(() => {
        const shelf = watching(),
            old = previous.current;
        previous.current = data;
        if (!shelf || !old || !data) return;
        const past =
            old.rows.find((r) => r.key === shelf.dataset.shelf)?.items ?? [];
        const ids =
            data.rows
                .find((r) => r.key === shelf.dataset.shelf)
                ?.items.map((i) => i.Id) ?? [];
        const index = past.findIndex((i) => i.Id === focused);
        const place = watchingPlace(past[0]?.Id, ids, focused, index, false);
        if (
            place.index < 0 ||
            (focused === "listening" && listening && !place.fromStart)
        )
            return;
        if (place.fromStart) shelf.scrollLeft = 0;
        const returnFocus =
            shelf.contains(document.activeElement) ||
            (index >= 0 && document.activeElement === document.body);
        if (returnFocus && (place.fromStart || !ids.includes(focused ?? ""))) {
            setFocused(ids[place.index]);
            setSettledFocus(ids[place.index]);
            if (document.documentElement.dataset.input === "keyboard")
                shelf
                    .querySelectorAll<HTMLElement>(
                        ".catalog-card:not(.listening-card)",
                    )
                    [place.index]?.focus();
        }
    }, [data]);
    useEffect(() => {
        if (!ready) return;
        let live = true;
        setBusy(true);
        void streamHome(
            client,
            prefs,
            attempt > 0,
            () => live,
            (d) => {
                if (live) {
                    if (
                        (scrolled.current ||
                            (along.current &&
                                watching()?.contains(
                                    document.activeElement,
                                ))) &&
                        d.rows.find((r) => r.key === watching()?.dataset.shelf)
                            ?.items[0]?.Id !==
                            previous.current?.rows.find(
                                (r) => r.key === watching()?.dataset.shelf,
                            )?.items[0]?.Id &&
                        !d.errors.length
                    )
                        waiting.current = d;
                    else {
                        waiting.current = undefined;
                        setData(d);
                    }
                    setBusy(!d.settled);
                    if (d.settled)
                        rememberPosters(
                            client.account!,
                            d.rows
                                .filter((r) => r.key.startsWith("latest"))
                                .flatMap((r) => r.items),
                        );
                }
            },
        ).catch((e) => {
            if (live) {
                onError(e);
                setBusy(false);
            }
        });
        return () => {
            live = false;
        };
    }, [client, prefs, attempt, ready]);
    const first = data?.rows[0]?.items[0],
        hero =
            (settledFocus && data?.heroTitles?.[settledFocus]) ||
            (data?.rows
                .flatMap((r) => r.items)
                .find((i) => i.Id === settledFocus) ??
                first);
    const listeningRow =
        data?.rows.find((r) => r.key === "watching") ??
        data?.rows.find((r) => r.key === "resume");
    const selectSong = () => setFocused("listening");
    const heldIndex = data?.rows.findIndex((r) => r.key === heldRow) ?? -1;
    return (
        <div
            ref={ref}
            // Not shown: CSS class names.
            className="catalog-page home-page"
            data-held={heldIndex >= 0 || undefined}
            data-led={
                (!!first &&
                    hero === first &&
                    ["watching", "resume"].includes(data!.rows[0].key)) ||
                undefined
            }
            onTouchStart={(e) => {
                if (!watching()?.contains(e.target as Node)) releaseRow();
            }}
            onScrollCapture={(e) => {
                const w = watching();
                if (
                    !w ||
                    e.target !== w ||
                    document.documentElement.dataset.input === "keyboard"
                )
                    return;
                if (Math.abs(w.scrollLeft) > 2) scrolled.current = true;
                else releaseRow();
            }}
            onKeyDownCapture={(e) => {
                const w = watching();
                if (e.key.startsWith("Arrow") && w?.contains(e.target as Node))
                    along.current = true;
            }}
            onBlur={(e) => {
                if (
                    watching()?.contains(e.target) &&
                    e.relatedTarget instanceof Node &&
                    !watching()?.contains(e.relatedTarget)
                )
                    releaseRow();
            }}
            onFocus={(e) => {
                const w = watching();
                if (
                    !w?.contains(e.target) ||
                    w.querySelector(".catalog-card") === e.target
                )
                    releaseRow();
                const shelf = e.target.closest<HTMLElement>(".catalog-shelf");
                if (
                    shelf &&
                    shelf !== held.current?.shelf &&
                    !e.target.closest("dialog") &&
                    document.documentElement.dataset.input === "keyboard" &&
                    walks()
                )
                    hold(shelf);
            }}
        >
            {pulling && <p role="status">{tr("Refreshing Home…")}</p>}
            {!!data?.errors.length && (
                <RetryNotice
                    error={
                        homeNotice(
                            data.unreachable,
                            sentences([
                                tr("Some rows could not load."),
                                ...data.errors,
                            ]),
                            !!data.rows.length,
                            false,
                            label,
                            reach,
                        ).text ?? ""
                    }
                    retry={() => setAttempt((a) => a + 1)}
                    busy={busy}
                />
            )}
            <div className="home-tools">
                <Devices
                    face={{
                        // Not shown: CSS class names.
                        className: "round over-picture",
                        children: <Icon name="cast" />,
                    }}
                />
                <button
                    // Not shown: CSS class names.
                    className="round over-picture home-account"
                    aria-label={tr("Accounts")}
                    data-focus="home-account"
                    onClick={onSwitchUser}
                >
                    <PersonFace
                        account={client.account!}
                        className="rail-avatar"
                    />
                </button>
                {showClock && <Clock />}
            </div>
            {editing && <EditHome client={client} close={() => edit(false)} />}
            {listening && settledFocus === "listening" ? (
                <ListeningHero />
            ) : (
                hero && (
                    <HomeHero
                        showClock={showClock}
                        showLogo={showLogo}
                        client={client}
                        item={hero}
                        navigate={navigate}
                        onError={onError}
                    />
                )
            )}
            {!data?.rows.length && busy && <HomeWaiting />}
            {data?.rows.map((row, index) => {
                const destination = rowDestination(row.key);
                return (
                    <React.Fragment key={row.key}>
                        <Cards
                            row={row}
                            client={client}
                            navigate={navigate}
                            onError={onError}
                            onChanged={() => setAttempt((a) => a + 1)}
                            home={{
                                afterFirst:
                                    listening && row === listeningRow ? (
                                        <ListeningCard
                                            key="listening"
                                            select={selectSong}
                                        />
                                    ) : null,
                                captions: row.captions,
                                resumeIds: data.resumeIds,
                                passed: index < heldIndex,
                                // A phone's hero is the first title, whatever a finger touched last.
                                select: (item) => {
                                    if (
                                        walks() ||
                                        document.documentElement.dataset
                                            .input === "keyboard"
                                    )
                                        setFocused(item.Id);
                                },
                                openRow: destination
                                    ? () =>
                                          navigate(
                                              destination === "libraries"
                                                  ? { kind: "libraries" }
                                                  : {
                                                        kind: "detail",
                                                        id: destination.slice(
                                                            8,
                                                        ),
                                                    },
                                          )
                                    : undefined,
                            }}
                        />
                        {!index && listening && !listeningRow && (
                            <ListeningCard standalone select={selectSong} />
                        )}
                    </React.Fragment>
                );
            })}
            {data?.settled && (
                <div className="home-foot">
                    <button
                        className="edit-home"
                        data-focus="edit-home"
                        disabled={!ready}
                        onClick={() => edit(true)}
                    >
                        <Icon name="customize" />
                        {
                            // For translators: a button: choose which rows the Home page has, and their order.
                            tr("Edit Home")
                        }
                    </button>
                </div>
            )}
            {data?.settled && !data.rows.length && !data.errors.length && (
                <div className="catalog-empty">
                    <Icon name="libraries" />
                    <h2>{tr("Your library is empty.")}</h2>
                    <button
                        aria-disabled={busy}
                        onClick={() => {
                            if (!busy) setAttempt((a) => a + 1);
                        }}
                    >
                        {tr("Refresh")}
                    </button>
                </div>
            )}
            {/* The account's own page has these; here they help somebody whose Home stays empty. */}
            {!data?.rows.length && (!busy || !!data?.errors.length) && (
                <div className="catalog-account-actions">
                    {onSwitchUser && (
                        <button data-focus="switch-user" onClick={onSwitchUser}>
                            {tr("Switch user")}
                        </button>
                    )}
                    {onSignOut && (
                        <button data-focus="sign-out" onClick={onSignOut}>
                            {tr("Sign out")}
                        </button>
                    )}
                </div>
            )}
        </div>
    );
}
