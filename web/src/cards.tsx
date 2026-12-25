/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
import React, { useLayoutEffect, useEffect, useRef, useState } from "react";
import { tr, type Item, type Row } from "@pictureshow/core";
import {
    episodeTitle,
    episodeMarker,
    missingLabel,
} from "../core/src/detail-family";
import { Icon, type IconName } from "./icons";
import { LibraryArt, PlaylistArt } from "./playlist-art";
import { PhotoViewer } from "./catalog-discovery";
import {
    cardBadge,
    cardProgress,
    cardCaption,
    spokenLength,
} from "../core/src/catalog-presentation";
import { homeCardCaption, homeSubtitle } from "../core/src/home";
import { playTitle, playsFromCard } from "./play-title";
import { hasCardMenu, openCardMenu, useCardHold } from "./card-menu";
import { ResumeFrame } from "./home-art";
import { projectCompletion } from "./completion-intents";
import {
    useCompletionPresentation,
    isLibraryView,
    libraryLabel,
    itemState,
    imagePath,
    PrivateImage,
    type CatalogItem,
    type Props,
} from "./catalog-base";
/** What stands where a picture is missing. Never the Play mark: that is a button. */
function glyph(item: CatalogItem): IconName {
    if (item.Type === "Person") return "person";
    if (item.Type === "BoxSet") return "collections";
    if (["MusicAlbum", "MusicArtist", "Audio"].includes(item.Type))
        return "music";
    return (
        (
            {
                boxsets: "collections",
                livetv: "live-tv",
                tvshows: "shows",
                playlists: "playlist",
                music: "music",
                photos: "photos",
                homevideos: "photos",
                books: "books",
            } as Record<string, IconName>
        )[item.CollectionType ?? ""] ??
        (["Series", "Season", "Episode"].includes(item.Type)
            ? "shows"
            : "movies")
    );
}
const cardOf = (e: React.SyntheticEvent<HTMLElement>) =>
    e.currentTarget.closest("li")!.querySelector<HTMLElement>(".catalog-card")!;
export function Cards({
    row,
    client,
    navigate,
    onError,
    grid = false,
    wide = false,
    onOpen,
    home,
    photoOrder,
    onSelect,
    onCardFocus,
    captions,
    standsOn,
    onChanged,
    all,
}: Props & {
    row: Row;
    grid?: boolean;
    /** Wide pictures instead of posters. */
    wide?: boolean;
    onOpen?: () => void;
    home?: {
        captions?: Record<string, string>;
        resumeIds: Set<string>;
        afterFirst?: React.ReactNode;
        select: (item: CatalogItem) => void;
        /** Above the shelf the keyboard is on, so hidden behind the hero's words. */
        passed?: boolean;
        openRow?: () => void;
    };
    photoOrder?: { parentId: string; sort: string; descending: boolean };
    onSelect?: (i: CatalogItem) => void;
    onCardFocus?: (i: CatalogItem) => void;
    captions?: Record<string, string>;
    /** The card the row opens on, when that isn't its first. */
    standsOn?: string;
    /** A card's menu changed its title. */
    onChanged?: (i: CatalogItem) => void;
    /** After the last card: the way to the rest. */
    all?: { label: string; open: () => void };
}) {
    const [photo, setPhoto] = useState<CatalogItem>();
    // A row's pictures and names come first; what the mouse finds on them follows in a quiet moment.
    const [over, showOver] = useState(false);
    useEffect(() => {
        if (!window.requestIdleCallback) {
            const later = setTimeout(() => showOver(true), 200);
            return () => clearTimeout(later);
        }
        const idle = requestIdleCallback(() => showOver(true), {
            timeout: 1000,
        });
        return () => cancelIdleCallback(idle);
    }, []);
    const [lastFocus, setLastFocus] = useState<string>();
    const tabId =
        [lastFocus, standsOn].find((id) =>
            row.items.some((i) => i.Id === id),
        ) ?? row.items[0]?.Id;
    const opener = useRef<HTMLButtonElement | null>(null);
    // What a card's menu changed stands until the page reads the title again.
    const [own, setOwn] = useState(new Map<Item, CatalogItem>());
    const list = useRef<HTMLUListElement>(null),
        stood = useRef(false);
    useLayoutEffect(() => {
        const shelf = list.current,
            card = standsOn && shelf?.querySelector(`[data-stands]`);
        if (stood.current || !shelf || !card) return;
        stood.current = true;
        const place = card.getBoundingClientRect(),
            room = shelf.getBoundingClientRect();
        if (place.right > room.right || place.left < room.left)
            shelf.scrollLeft +=
                place.left + place.width / 2 - room.left - room.width / 2;
    }, [standsOn, row.items]);
    const holding = useCardHold();
    function openMenu(raw: Item, item: CatalogItem, card: HTMLElement) {
        openCardMenu({
            item,
            card,
            inWatching:
                ["watching", "resume"].includes(row.key) ||
                /^lib:.*:Continue watching$/.test(row.key),
            changed: (next) => {
                setOwn((was) => new Map(was).set(raw, next));
                onChanged?.(next);
            },
        });
    }

    useCompletionPresentation(client);
    return (
        <section
            className={`catalog-shelf${["resume", "next", "watching", "nextup", "search:upnext", "search:EPISODES"].includes(row.key) ? " catalog-resume-shelf" : ""}${row.key === "libraries" ? " catalog-library-shelf" : ""}${home?.passed ? " home-passed" : ""}`}
            aria-labelledby={`catalog-${row.key}`}
        >
            <h2 id={`catalog-${row.key}`}>
                {home?.openRow ? (
                    <button
                        data-focus={`row:${row.key}`}
                        // Not shown: CSS class names.
                        className="home-row-link row-link"
                        onClick={home.openRow}
                    >
                        {row.title}
                        <Icon name="chevron-right" />
                    </button>
                ) : (
                    row.title
                )}
            </h2>
            <ul
                ref={list}
                className={
                    (grid ? "catalog-grid" : "catalog-cards") +
                    (row.key.startsWith("episodes:") ? " episode-rows" : "")
                }
                data-shelf={row.key}
            >
                {(row.items as CatalogItem[]).map((raw, index) => {
                    const item = projectCompletion(client, own.get(raw) ?? raw);
                    // A library's own art is wide; its name says what it holds.
                    const view = isLibraryView(item),
                        resumeRow =
                            [
                                "resume",
                                "watching",
                                "nextup",
                                "search:upnext",
                            ].includes(row.key) ||
                            /^lib:.*:Continue watching$/.test(row.key);
                    const art = imagePath(
                            item,
                            resumeRow ? 640 : 480,
                            wide || item.Type === "Episode" || resumeRow,
                        ),
                        state = itemState(item);
                    const caption = homeCardCaption(
                        /^lib:.*:Continue watching$/.test(row.key)
                            ? "rec:resume"
                            : row.key,
                        item,
                        (home?.captions ?? captions)?.[item.Id],
                    );
                    const shape =
                            item.Type === "Person"
                                ? "person"
                                : wide ||
                                    view ||
                                    resumeRow ||
                                    item.Type === "Episode"
                                  ? "wide"
                                  : [
                                          "MusicAlbum",
                                          "Audio",
                                          "Playlist",
                                      ].includes(item.Type)
                                    ? "square"
                                    : "poster",
                        plays = !onSelect && playsFromCard(item);
                    const subtitle =
                        item.Type === "Episode" && !captions?.[item.Id]
                            ? [
                                  home?.captions?.[item.Id] ??
                                      episodeMarker(item),
                                  item.SeriesName?.trim(),
                                  home && item.LibraryName,
                              ]
                                  .filter(Boolean)
                                  .join(" · ")
                            : home &&
                                resumeRow &&
                                !view &&
                                item.Type !== "Episode"
                              ? // What is left of a started film; a next one keeps its place in the show.
                                caption
                                  ? homeSubtitle(
                                        item,
                                        caption,
                                        item.LibraryName,
                                    )
                                  : cardCaption(item)
                              : ((home && !view
                                    ? homeSubtitle(
                                          item,
                                          caption ?? undefined,
                                          item.LibraryName,
                                      ) || undefined
                                    : caption) ??
                                (view
                                    ? undefined
                                    : item.Type === "Episode"
                                      ? `${item.SeriesName ?? ""} ${episodeMarker(item) ?? ""}`.trim()
                                      : item.Type === "Person"
                                        ? (item.Role ??
                                          (row.key.startsWith("people:")
                                              ? ""
                                              : tr("Person")))
                                        : [
                                              item.ProductionYear ??
                                                  libraryLabel(item),
                                              item.LibraryName,
                                          ]
                                              .filter(
                                                  (part) =>
                                                      part != null &&
                                                      part !== "",
                                              )
                                              .join(" · ")));
                    const unavailable = missingLabel(item);
                    const visibleState = caption
                        ? itemState(item, false)
                        : [...state];
                    if (unavailable) {
                        state.push(unavailable);
                        visibleState.push(unavailable);
                    }
                    const badge = cardBadge(item),
                        fraction = cardProgress(item);
                    const family =
                        row.key === "watching"
                            ? home?.resumeIds.has(item.Id)
                                ? "resume"
                                : "next"
                            : row.key === "nextup"
                              ? "next"
                              : row.key;
                    const menu = hasCardMenu(item);
                    const card = (
                        <li
                            key={item.Id}
                            data-shape={shape}
                            data-stands={item.Id === standsOn || undefined}
                        >
                            <button
                                type="button"
                                tabIndex={grid || item.Id === tabId ? 0 : -1}
                                className="catalog-card"
                                data-autofocus={index === 0 || undefined}
                                data-focus={`${family}:${item.Id}`}
                                aria-label={[
                                    [
                                        episodeTitle(item),
                                        subtitle && spokenLength(subtitle),
                                    ]
                                        .filter(Boolean)
                                        .join(" "),
                                    ...state,
                                ]
                                    .filter(Boolean)
                                    .join(", ")}
                                onKeyDown={(event) => {
                                    if (
                                        !grid &&
                                        // Home's row ends lead to the rail and to the heading link.
                                        !home &&
                                        ((index === 0 &&
                                            event.key === "ArrowLeft") ||
                                            (index === row.items.length - 1 &&
                                                event.key === "ArrowRight"))
                                    ) {
                                        event.preventDefault();
                                        event.stopPropagation();
                                        return;
                                    }
                                    const search =
                                        event.key === "ArrowUp" &&
                                        event.currentTarget.closest(
                                            ".catalog-search",
                                        );
                                    // Up from the first shelf: the types, the recent searches, then the field.
                                    if (
                                        search &&
                                        search.querySelector(
                                            ".catalog-shelf",
                                        ) ===
                                            event.currentTarget.closest(
                                                ".catalog-shelf",
                                            )
                                    ) {
                                        event.preventDefault();
                                        event.stopPropagation();
                                        search
                                            .querySelector<HTMLElement>(
                                                // Not shown: CSS selector.
                                                ".search-types [aria-pressed='true'], .catalog-recent button",
                                            )
                                            ?.focus();
                                        if (
                                            document.activeElement ===
                                            event.currentTarget
                                        )
                                            document
                                                .getElementById(
                                                    "catalog-search-field",
                                                )
                                                ?.focus();
                                    }
                                }}
                                onFocus={() => {
                                    home?.select(item);
                                    setLastFocus(item.Id);
                                    onCardFocus?.(item);
                                }}
                                {...(menu
                                    ? holding.hold((card) =>
                                          openMenu(raw, item, card),
                                      )
                                    : {})}
                                onClick={(e) => {
                                    if (holding.held()) return;
                                    onOpen?.();
                                    if (item.Type === "Photo") {
                                        opener.current = e.currentTarget;
                                        setPhoto(item);
                                        return;
                                    }
                                    if (onSelect) {
                                        onSelect(item);
                                        return;
                                    }
                                    navigate({ kind: "detail", id: item.Id });
                                }}
                            >
                                <span
                                    className={
                                        "catalog-art" +
                                        (shape === "person"
                                            ? " catalog-face"
                                            : "")
                                    }
                                >
                                    {item.Type === "Playlist" ? (
                                        <PlaylistArt
                                            client={client}
                                            id={item.Id}
                                        />
                                    ) : art ? (
                                        <PrivateImage
                                            client={client}
                                            path={art}
                                            lazy
                                        />
                                    ) : (
                                        <LibraryArt
                                            client={client}
                                            library={item}
                                            empty={<Icon name={glyph(item)} />}
                                        />
                                    )}
                                    {(row.key === "watching" ||
                                        row.key === "resume" ||
                                        row.key === "nextup" ||
                                        item.Type === "Episode") && (
                                        <ResumeFrame
                                            client={client}
                                            item={item}
                                        />
                                    )}
                                    {fraction != null && (
                                        <progress
                                            aria-hidden="true"
                                            max={1}
                                            value={fraction}
                                        />
                                    )}
                                    {badge && (
                                        <span
                                            className="catalog-badges"
                                            data-watched={
                                                badge === "watched" || undefined
                                            }
                                            aria-hidden="true"
                                        >
                                            {badge === "watched" ? (
                                                <Icon name="check" />
                                            ) : (
                                                badge
                                            )}
                                        </span>
                                    )}
                                </span>
                                <span
                                    className="catalog-card-title"
                                    data-number={
                                        row.key.startsWith("episodes:")
                                            ? item.IndexNumber
                                            : undefined
                                    }
                                >
                                    {episodeTitle(item)}
                                </span>{" "}
                                {subtitle != null && subtitle !== "" && (
                                    <span className="catalog-muted">
                                        {subtitle}
                                    </span>
                                )}
                                {row.key.startsWith("episodes:") &&
                                    item.Overview && (
                                        <span
                                            className="card-overview"
                                            aria-hidden="true"
                                        >
                                            {item.Overview}
                                        </span>
                                    )}
                                {/* What is left of it already says it is started. */}
                                {visibleState.length > 0 && (
                                    <span
                                        className="catalog-card-state"
                                        data-missing={
                                            !!unavailable || undefined
                                        }
                                        aria-hidden="true"
                                    >
                                        {visibleState.join(" · ")}
                                    </span>
                                )}
                            </button>
                            {over && (menu || plays) && (
                                <div
                                    className="card-over"
                                    data-started={fraction != null || undefined}
                                    onContextMenu={(e) => {
                                        if (!menu) return;
                                        e.preventDefault();
                                        openMenu(raw, item, cardOf(e));
                                    }}
                                >
                                    {plays && (
                                        // The mouse's short way; everyone else has Play on the page and in More.
                                        <button
                                            type="button"
                                            className="card-play"
                                            aria-hidden="true"
                                            title={tr("Play {name}", {
                                                name: item.Name,
                                            })}
                                            tabIndex={-1}
                                            onClick={(e) => {
                                                // Back comes to the card.
                                                cardOf(e).focus({
                                                    preventScroll: true,
                                                });
                                                onOpen?.();
                                                void playTitle(
                                                    client,
                                                    item,
                                                    navigate,
                                                ).then((played) => {
                                                    if (!played)
                                                        navigate({
                                                            kind: "detail",
                                                            id: item.Id,
                                                        });
                                                }, onError);
                                            }}
                                        >
                                            <Icon name="play" />
                                        </button>
                                    )}
                                    {menu && (
                                        <button
                                            type="button"
                                            className="card-more"
                                            aria-label={tr("More options")}
                                            aria-description={episodeTitle(
                                                item,
                                            )}
                                            aria-haspopup="dialog"
                                            title={tr("More options")}
                                            tabIndex={
                                                item.Id === lastFocus ? 0 : -1
                                            }
                                            onClick={(e) =>
                                                openMenu(raw, item, cardOf(e))
                                            }
                                        >
                                            <Icon name="more" />
                                        </button>
                                    )}
                                </div>
                            )}
                        </li>
                    );
                    return index === 0 && home?.afterFirst
                        ? [card, home.afterFirst]
                        : card;
                })}
                {all && (
                    <li data-shape={wide ? "wide" : "poster"}>
                        <button
                            // Not shown: CSS class names.
                            className="catalog-card catalog-all"
                            data-focus={`all:${row.key}`}
                            onClick={all.open}
                        >
                            <span className="catalog-art">{all.label}</span>
                        </button>
                    </li>
                )}
            </ul>
            {photo && (
                <PhotoViewer
                    client={client}
                    items={row.items}
                    selected={photo}
                    parentId={photoOrder?.parentId}
                    sort={photoOrder?.sort ?? "SortName"}
                    descending={photoOrder?.descending ?? false}
                    onClose={() => {
                        setPhoto(undefined);
                        opener.current?.focus();
                    }}
                />
            )}
        </section>
    );
}
