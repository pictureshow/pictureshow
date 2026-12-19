/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
import React, { useState, useEffect, useLayoutEffect, useRef } from "react";
import { flushSync } from "react-dom";
import { Jellyfin, encode } from "@pictureshow/core";
import {
    heroArt,
    heroFacts,
    homeSummary,
    showHeroFacts,
    type ArtRef,
} from "../core/src/catalog-presentation";
import { episodeTitle } from "../core/src/detail-family";
import { homeNotice, type HomeItem, type HomePrefs } from "../core/src/home";
import {
    Cards,
    PrivateImage,
    useScrollMemory,
    RetryNotice,
    type CatalogDestination,
} from "./catalog";
import { cachedHome, streamHome, rowDestination } from "./home-data";
import { HeroBackdrop } from "./home-art";
import "./home.css";

// The wide layout, whose hero stays on screen; the same query as in home.css.
const walks = () =>
    matchMedia("(min-width: 1000px) and (min-height: 481px)").matches;
const time = (ms: number) =>
    new Date(ms).toLocaleTimeString(undefined, {
        hour: "numeric",
        minute: "2-digit",
    });
const artPath = (a: ArtRef, width: number) =>
    "Items/" +
    encode(a.itemId) +
    "/Images/" +
    a.type +
    "?tag=" +
    encode(a.tag) +
    "&maxWidth=" +
    width +
    "&quality=85";
function HomeHero({ client, item }: { client: Jellyfin; item?: HomeItem }) {
    const [clock, setClock] = useState(Date.now);
    useEffect(() => {
        const timer = setInterval(() => setClock(Date.now()), 30000);
        return () => clearInterval(timer);
    }, []);
    const art = item && heroArt(item),
        facts = item && heroFacts(item, clock),
        summary = item && homeSummary(item);
    const [logoKey, setLogoKey] = useState<string>();
    const backdrop = art?.backdrop,
        logo = art?.logo,
        key = logo && artPath(logo, 480);
    const series = item?.Type === "Episode" ? item.SeriesName : null;
    return (
        <div className="home-hero" aria-label="Featured title">
            {backdrop && (
                <HeroBackdrop
                    client={client}
                    path={artPath(backdrop, 1280)}
                    hash={
                        item?.ImageBlurHashes?.[backdrop.type]?.[backdrop.tag]
                    }
                />
            )}
            <div className="home-hero-copy">
                {key && (
                    <div className="home-logo">
                        <PrivateImage
                            key={key}
                            client={client}
                            path={key}
                            onLoad={() => setLogoKey(key)}
                        />
                    </div>
                )}
                {item && (
                    <h2
                        aria-label={["Featured title", series, item.Name]
                            .filter(Boolean)
                            .join(", ")}
                        className={
                            key && key === logoKey ? "sr-only" : "home-title"
                        }
                    >
                        {series ?? item.Name}
                    </h2>
                )}
                {item && series && (
                    <div className="home-episode" aria-hidden="true">
                        {episodeTitle(item)}
                    </div>
                )}
                {item && facts && showHeroFacts(item, clock) && (
                    <p className="home-facts">
                        {[
                            facts.episodeCode,
                            facts.year,
                            facts.runtime,
                            facts.officialRating,
                            facts.communityRating
                                ? "★ " + facts.communityRating.toFixed(1)
                                : null,
                            facts.endsAtEpochMillis
                                ? "Ends at " + time(facts.endsAtEpochMillis)
                                : null,
                        ]
                            .filter(Boolean)
                            .join(" · ")}
                    </p>
                )}
                {summary && <p className="home-summary">{summary}</p>}
            </div>
            <time
                className="home-clock"
                dateTime={new Date(clock).toISOString()}
            >
                {time(clock)}
            </time>
        </div>
    );
}
export function Home({
    client,
    label = client.server.name,
    navigate,
    onError,
    onSwitchUser,
    onSignOut,
}: {
    client: Jellyfin;
    label?: string;
    navigate: (route: CatalogDestination) => void;
    onError: (err: unknown) => void;
    onSwitchUser?: () => void;
    onSignOut?: () => void;
}) {
    const [data, setData] = useState(() => cachedHome(client)),
        [attempt, setAttempt] = useState(0),
        [busy, setBusy] = useState(true);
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
    const [prefs] = useState<HomePrefs>(() => {
        try {
            return (
                JSON.parse(
                    localStorage.getItem("pictureshow.home.v1:" + key) ?? "{}",
                ) ?? {}
            );
        } catch {
            return {};
        }
    });
    useEffect(() => {
        let live = true;
        setBusy(true);
        void streamHome(
            client,
            prefs,
            attempt > 0,
            () => live,
            (d) => {
                if (live) {
                    setData(d);
                    setBusy(!d.settled);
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
    }, [client, prefs, attempt]);
    const hero =
        data?.rows.flatMap((r) => r.items).find((i) => i.Id === settledFocus) ??
        data?.rows[0]?.items[0];
    const heldIndex = data?.rows.findIndex((r) => r.key === heldRow) ?? -1;
    return (
        <div
            ref={ref}
            className="catalog-page home-page"
            data-held={heldIndex >= 0 || undefined}
            onFocus={(e) => {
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
            <HomeHero client={client} item={hero} />
            {!data?.rows.length && busy && (
                <p role="status">Loading your library…</p>
            )}
            {data?.rows.map((row, index) => {
                const destination = rowDestination(row.key);
                return (
                    <Cards
                        key={row.key}
                        row={row}
                        client={client}
                        navigate={navigate}
                        onError={onError}
                        home={{
                            captions: row.captions,
                            resumeIds: data.resumeIds,
                            passed: index < heldIndex,
                            select: (item) => setFocused(item.Id),
                            openRow: destination
                                ? () =>
                                      navigate(
                                          destination === "libraries"
                                              ? { kind: "libraries" }
                                              : {
                                                    kind: "detail",
                                                    id: destination.slice(8),
                                                },
                                      )
                                : undefined,
                        }}
                    />
                );
            })}
            {data?.settled && !data.rows.length && !data.errors.length && (
                <div className="catalog-empty">
                    <h2>Your library is empty.</h2>
                    <p>Add media to your Jellyfin server, then refresh.</p>
                    <button
                        aria-disabled={busy}
                        onClick={() => {
                            if (!busy) setAttempt((a) => a + 1);
                        }}
                    >
                        Refresh
                    </button>
                </div>
            )}
            {!!data?.errors.length && (
                <RetryNotice
                    error={
                        homeNotice(
                            data.earlier,
                            "Some rows could not load. " +
                                data.errors.join(" "),
                            !!data.rows.length,
                            false,
                            label,
                        ).text ?? ""
                    }
                    retry={() => setAttempt((a) => a + 1)}
                    busy={busy}
                />
            )}
            <div className="catalog-account-actions">
                {onSwitchUser && (
                    <button data-focus="switch-user" onClick={onSwitchUser}>
                        Switch user
                    </button>
                )}
                {onSignOut && (
                    <button data-focus="sign-out" onClick={onSignOut}>
                        Sign out
                    </button>
                )}
            </div>
        </div>
    );
}
