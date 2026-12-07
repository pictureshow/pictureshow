/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
import React, { useState, useEffect, useRef } from "react";
import { Jellyfin, encode } from "@pictureshow/core";
import {
    heroArt,
    heroFacts,
    homeSummary,
    showHeroFacts,
    type ArtRef,
} from "../core/src/catalog-presentation";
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
                {series && (!key || logoKey !== key) && (
                    <div className="home-series">{series}</div>
                )}
                {item && (
                    <h2
                        aria-label={["Featured title", series, item.Name]
                            .filter(Boolean)
                            .join(", ")}
                        className={
                            key && key === logoKey && !series
                                ? "sr-only"
                                : "home-title"
                        }
                    >
                        {item.Name}
                    </h2>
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
    onSearch,
    onSettings,
    onSwitchUser,
    onSignOut,
}: {
    client: Jellyfin;
    label?: string;
    navigate: (route: CatalogDestination) => void;
    onError: (err: unknown) => void;
    onSearch?: () => void;
    onSettings?: () => void;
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
    const ref = useScrollMemory("home:" + key, !!data?.rows.length),
        pivot = useRef<HTMLElement | null>(null);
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
    return (
        <div ref={ref} className="catalog-page home-page">
            <div className="catalog-home-heading">
                <div>
                    <p className="catalog-eyebrow catalog-home-account">
                        {[client.account!.user.Name, label]
                            .filter(Boolean)
                            .join(" · ")}
                    </p>
                    <h1>Home</h1>
                </div>
                <nav aria-label="Home actions">
                    <button
                        data-focus="home-search"
                        onClick={
                            onSearch ?? (() => navigate({ kind: "search" }))
                        }
                    >
                        Search
                    </button>
                    {onSettings && (
                        <button data-focus="home-settings" onClick={onSettings}>
                            Settings
                        </button>
                    )}
                </nav>
            </div>
            <HomeHero client={client} item={hero} />
            {!data?.rows.length && busy && (
                <p role="status">Loading your library…</p>
            )}
            {data?.rows.map((row) => {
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
                            select: (item, node) => {
                                setFocused(item.Id);
                                if (
                                    document.documentElement.dataset.input !==
                                        "keyboard" ||
                                    !matchMedia("(min-width:1000px)").matches
                                )
                                    return;
                                const shelf =
                                    node.closest<HTMLElement>(".catalog-shelf");
                                if (shelf && shelf !== pivot.current) {
                                    pivot.current = shelf;
                                    const hero =
                                        ref.current?.querySelector(
                                            ".home-hero",
                                        );
                                    // Place each shelf at the same reading position as the first. Clamp to its measured height.
                                    if (hero && row.key !== data.rows[0].key) {
                                        const top = Math.min(
                                            hero.clientHeight + 16,
                                            Math.max(
                                                0,
                                                innerHeight -
                                                    shelf.getBoundingClientRect()
                                                        .height -
                                                    24,
                                            ),
                                        );
                                        window.scrollBy(
                                            0,
                                            shelf.getBoundingClientRect().top -
                                                top,
                                        );
                                    }
                                }
                            },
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
