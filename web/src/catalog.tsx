import { begun, TitleMenu } from "./title-menu";
import { PlayChoiceLine, usePlayChoice } from "./play-choice";
import { ThemeMusic } from "./theme-music";
import { Devices } from "./devices";
import { MissingTitles } from "./requests";
/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
import { MusicPage } from "./music";
import { FindSubtitles } from "./find-subtitles";
import { LiveTelevision } from "./live-tv";
import React, {
    useCallback,
    useEffect,
    useLayoutEffect,
    useMemo,
    useRef,
    useState,
} from "react";
import {
    Jellyfin,
    ClientError,
    encode,
    fetchMedia,
    progress,
    resumeLabel,
    resumeStartMs,
    episodeLabel,
    type Account,
    type Item,
    type Row,
} from "@pictureshow/core";
import { detailReadyCue } from "@pictureshow/core/rc26";
import {
    artworkWithheld,
    includesBoxSet,
    searchDuplicateLabels,
} from "@pictureshow/core/parity";
import "./catalog.css";
import "./catalog-detail.css";
import { missing } from "../core/src/discovery";
import {
    actionSlots,
    episodeTitle,
    episodeMarker,
    missingLabel,
    playItem,
    primaryLabel,
    timeLeft,
    seriesYears,
    seriesNetwork,
    personFacts,
    filmography,
    credit,
    type FamilyItem,
} from "../core/src/detail-family";
import {
    correctedSearch,
    searchKinds as allKinds,
    narrowedSearch,
    narrowedType,
    searchTypes,
    type SearchType,
    searchGroupOrder,
    searchRequest,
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
import { mediaFacts, creditsChoices, tagline } from "./detail-facts";
import {
    ActionFace,
    Lengths,
    Overview,
    TitleBackdrop,
    TitleLogo,
    endsAtLabel,
    titleArt,
    useClock,
} from "./title-parts";
import { Icon } from "./icons";
import { readPreferences } from "./settings";
import { useLastInput } from "./last-input";
import { LibraryArt, PlaylistArt } from "./playlist-art";
import { presentReturn, ReturnHint, type ReturnStop } from "./return-stop";
import { Chapters, DiscoveryRows, PhotoViewer } from "./catalog-discovery";
import {
    LibrarySections,
    SearchSuggestions,
    SearchMicrophone,
} from "./catalog-sections";
import {
    cardBadge,
    cardProgress,
    cardCaption,
    heroFacts,
    runtimeLabel,
    spokenLength,
    emptyContainer,
} from "../core/src/catalog-presentation";
import { homeCardCaption, homeSubtitle } from "../core/src/home";
import {
    collectionRows,
    kindTypes,
    listCountLabel,
    listLengthLabel,
    seasonPageEpisode,
    seriesNextUp,
} from "../core/src/title-lists";
import { hasCardMenu, openCardMenu, useCardHold } from "./card-menu";
import {
    ListButtons,
    ListOrder,
    ListRows,
    useTitleList,
} from "./title-list";
import { ResumeFrame } from "./home-art";
import {
    projectCompletion,
    completionReadVersion,
    recordPlayedChoice,
    settleCompletionRead,
    subscribeCompletion,
} from "./completion-intents";

function useCompletionPresentation(client: Jellyfin) {
    const [, changed] = useState(0);
    useEffect(
        () => subscribeCompletion(client, () => changed((value) => value + 1)),
        [client],
    );
}
import {
    beginDetailRead,
    publishDetailRead,
    detailReadConfirmedCompletion,
    catalogAccountRevision,
    invalidateCatalogAccount,
} from "./detail-reads";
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
import { useHomePreferences } from "./home-store";
import { useReach } from "./reach";
import { homeNotice } from "../core/src/home";
import { FilterDialog } from "./library-filters";
import { LibraryViewButton, libraryLook } from "./library-view";
import type { LibraryDisplay } from "../core/src/home-editor";

export type CatalogRoute =
    | { kind: "home" }
    | { kind: "libraries" }
    | {
          kind: "detail";
          id: string;
          replaceSeason?: boolean;
          /** One kind of a collection's titles, as a grid (BROWSE-12). */
          only?: string;
      }
    | { kind: "search" };
export type CatalogDestination =
    | CatalogRoute
    | {
          kind: "player";
          item: Item;
          start: number;
          queue?: PlayQueue;
      };
/** What a Play or Shuffle goes on to (BROWSE-06). */
export type PlayQueue = {
    ids: string[];
    index: number;
    titles: Item[];
    name: string;
    /** The page's row of each title, when a row started it: Back stands on the one reached. */
    keys?: string[];
};
export type CatalogItem = FamilyItem & {
    /** Set by Search only when another result would show the same card (CAT-14a). */
    LibraryName?: string;
    Genres?: string[];
    OfficialRating?: string;
    CommunityRating?: number;
    IsFolder?: boolean;
    Role?: string;
    SeasonId?: string;
    ChildCount?: number;
    RecursiveItemCount?: number;
    PremiereDate?: string;
    BackdropImageTags?: string[];
    ParentBackdropItemId?: string;
    ParentBackdropImageTags?: string[];
    ParentThumbItemId?: string;
    ParentThumbImageTag?: string;
    People?: {
        Id: string;
        Name: string;
        Type?: string;
        IsFolder?: boolean;
        Role?: string;
        PrimaryImageTag?: string;
    }[];
    UserData?: NonNullable<Item["UserData"]> & {
        IsFavorite?: boolean;
        UnplayedItemCount?: number;
        PlayCount?: number;
    };
};
type ItemPage = { Items: CatalogItem[]; TotalRecordCount?: number };
type Props = {
    client: Jellyfin;
    navigate: (route: CatalogDestination) => void;
    onError: (error: unknown) => void;
};
const CARD_FIELDS =
    "Overview,Genres,PrimaryImageAspectRatio,ChildCount,RecursiveItemCount";
const SEARCH_FIELDS =
    "PrimaryImageAspectRatio,ProductionYear,Overview,Genres,ChildCount,RecursiveItemCount";
const containers = new Set([
    "CollectionFolder",
    "UserView",
    "Folder",
    "BoxSet",
    "Playlist",
]);
const playable = (item: Item) =>
    ["Movie", "Episode", "Video"].includes(item.Type) && !missing(item);
const accountKey = (client: Jellyfin) =>
    `${client.server.id}:${client.account!.user.Id}`;
const reportFailureMessage =
    "Playback progress could not be saved. Retry saving progress to continue.";
const errorText = (error: unknown) =>
    error instanceof Error
        ? error.message
        : "The server could not complete the request. Try again.";
const userPath = (client: Jellyfin, path: string) =>
    path +
    (path.includes("?") ? "&" : "?") +
    "userId=" +
    encode(client.account!.user.Id);
const query = (values: Record<string, string | number | boolean | undefined>) =>
    new URLSearchParams(
        Object.entries(values)
            .filter(([, v]) => v !== undefined)
            .map(([k, v]) => [k, String(v)]),
    ).toString();
function catalog<T>(client: Jellyfin, path: string) {
    return client.catalog<T>(path);
}
function notifyExpired(
    client: Jellyfin,
    error: unknown,
    onError: Props["onError"],
) {
    if (error instanceof ClientError && error.kind === "EXPIRED")
        onError(error);
}
function unique(items: CatalogItem[]) {
    return [...new Map(items.map((item) => [item.Id, item])).values()];
}
const isLibraryView = (item: Item) =>
    ["CollectionFolder", "UserView"].includes(item.Type);
export const isLiveTvView = (item: Item) =>
    isLibraryView(item) && item.CollectionType === "livetv";
export function libraryLabel(item: Item) {
    if (["CollectionFolder", "UserView"].includes(item.Type))
        return (
            (
                {
                    movies: "Movies",
                    tvshows: "Shows",
                    boxsets: "Collections",
                    playlists: "Playlists",
                    homevideos: "Videos",
                    mixed: "Library",
                    livetv: "Live TV",
                } as Record<string, string>
            )[item.CollectionType ?? ""] ?? "Library"
        );
    return (
        (
            {
                BoxSet: "Collection",
                Folder: "Folder",
                Playlist: "Playlist",
                Series: "Series",
                Season: "Season",
                Movie: "Movie",
                Episode: "Episode",
                Video: "Video",
                Person: "Person",
            } as Record<string, string>
        )[item.Type] ?? "Title"
    );
}
export function isEmptyContainer(item: CatalogItem) {
    return emptyContainer(item);
}
function watched(item: CatalogItem) {
    return !isEmptyContainer(item) && item.UserData?.Played === true;
}
function itemState(item: CatalogItem) {
    const parts: string[] = [];
    if (watched(item)) parts.push("Watched");
    if (item.UserData?.IsFavorite) parts.push("Favorite");
    if ((item.UserData?.PlaybackPositionTicks ?? 0) > 0)
        parts.push(resumeLabel(item.UserData!.PlaybackPositionTicks!));
    const unplayed = item.UserData?.UnplayedItemCount;
    if (unplayed !== undefined && !playable(item) && unplayed > 0)
        parts.push(`${unplayed} unplayed`);
    return parts;
}
export function imagePath(item: CatalogItem, width: number, wide = false) {
    if (artworkWithheld(item)) return undefined;
    const tags = item.ImageTags ?? {};
    if ((wide || item.Type === "Episode") && tags.Thumb)
        return `Items/${encode(item.Id)}/Images/Thumb?tag=${encode(tags.Thumb)}&maxWidth=${width}&quality=85`;
    if ((wide || item.Type === "Episode") && item.BackdropImageTags?.[0])
        return `Items/${encode(item.Id)}/Images/Backdrop?tag=${encode(item.BackdropImageTags[0])}&maxWidth=${width}&quality=85`;
    if (tags.Primary)
        return `Items/${encode(item.Id)}/Images/Primary?tag=${encode(tags.Primary)}&maxWidth=${width}&quality=85`;
    if (item.ParentThumbItemId && item.ParentThumbImageTag)
        return `Items/${encode(item.ParentThumbItemId)}/Images/Thumb?tag=${encode(item.ParentThumbImageTag)}&maxWidth=${width}&quality=85`;
    if (item.ParentBackdropItemId && item.ParentBackdropImageTags?.[0])
        return `Items/${encode(item.ParentBackdropItemId)}/Images/Backdrop?tag=${encode(item.ParentBackdropImageTags[0])}&maxWidth=${width}&quality=85`;
    return undefined;
}
export function PrivateImage({
    client,
    path,
    className,
    alt = "",
    onLoad,
    lazy = false,
}: {
    client: Jellyfin;
    path: string;
    className?: string;
    alt?: string;
    onLoad?: () => void;
    lazy?: boolean;
}) {
    const placeholder = useRef<HTMLSpanElement>(null);
    const [url, setUrl] = useState<string>(),
        [failed, setFailed] = useState(false);
    useEffect(() => {
        let live = true,
            object: string | undefined;
        setUrl(undefined);
        setFailed(false);
        const controller = new AbortController();
        const load = () =>
            fetchMedia(client.account!, path, { signal: controller.signal })
                .then((response) => response.blob())
                .then((blob) => {
                    if (live) {
                        object = URL.createObjectURL(blob);
                        setUrl(object);
                    }
                })
                .catch(() => {
                    if (live) setFailed(true);
                });
        let observer: IntersectionObserver | undefined;
        if (lazy && placeholder.current) {
            observer = new IntersectionObserver(
                (entries) => {
                    if (entries.some((e) => e.isIntersecting)) {
                        observer?.disconnect();
                        void load();
                    }
                },
                { rootMargin: "160px" },
            );
            observer.observe(placeholder.current);
        } else void load();
        return () => {
            live = false;
            observer?.disconnect();
            controller.abort();
            if (object) URL.revokeObjectURL(object);
        };
    }, [client, path, lazy]);
    return url && !failed ? (
        <img
            className={className}
            alt={alt}
            src={url}
            onLoad={onLoad}
            onError={() => setFailed(true)}
        />
    ) : (
        <span
            ref={placeholder}
            className={[className, "catalog-placeholder"]
                .filter(Boolean)
                .join(" ")}
            aria-hidden="true"
        >
            ▧
        </span>
    );
}
const viewPositions = new Map<
    string,
    { y: number; shelves: Record<string, number> }
>();
export function useScrollMemory(key: string, ready: boolean) {
    const root = useRef<HTMLDivElement>(null),
        restored = useRef(false);
    const storageKey = `pictureshow.catalog-scroll:${key}`;
    useLayoutEffect(() => {
        if (!ready || restored.current) return;
        restored.current = true;
        let previous = viewPositions.get(key);
        if (!previous) {
            try {
                previous = JSON.parse(
                    sessionStorage.getItem(storageKey) ?? "null",
                );
            } catch {}
        }
        if (!previous || typeof previous.y !== "number" || !previous.shelves)
            return;
        root.current
            ?.querySelectorAll<HTMLElement>("[data-shelf]")
            .forEach((el) => {
                el.scrollLeft = previous!.shelves[el.dataset.shelf!] ?? 0;
            });
        window.scrollTo(0, previous.y);
    }, [key, ready]);
    useEffect(() => {
        const node = root.current;
        const save = () => {
            const shelves: Record<string, number> = {};
            node?.querySelectorAll<HTMLElement>("[data-shelf]").forEach(
                (el) => {
                    shelves[el.dataset.shelf!] = el.scrollLeft;
                },
            );
            const value = { y: window.scrollY, shelves };
            viewPositions.set(key, value);
            try {
                sessionStorage.setItem(storageKey, JSON.stringify(value));
            } catch {}
        };
        window.addEventListener("scroll", save, { passive: true });
        node?.addEventListener("scroll", save, {
            passive: true,
            capture: true,
        });
        window.addEventListener("pagehide", save);
        return () => {
            save();
            window.removeEventListener("scroll", save);
            node?.removeEventListener("scroll", save, true);
            window.removeEventListener("pagehide", save);
        };
    }, [key]);
    return root;
}
export function Cards({
    row,
    client,
    navigate,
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
                        className="home-row-link"
                        onClick={home.openRow}
                    >
                        {row.title} <span aria-hidden="true">›</span>
                    </button>
                ) : (
                    row.title
                )}
            </h2>
            <ul
                ref={list}
                className={grid ? "catalog-grid" : "catalog-cards"}
                data-shelf={row.key}
            >
                {(row.items as CatalogItem[]).map((raw, index) => {
                    const item = projectCompletion(client, own.get(raw) ?? raw);
                    // A library's own art is wide; its name says what it holds.
                    const view = isLibraryView(item),
                        resumeRow = [
                            "resume",
                            "watching",
                            "nextup",
                            "search:upnext",
                        ].includes(row.key);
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
                    const subtitle =
                        home && resumeRow && !view && item.Type !== "Episode"
                            ? // What is left of a started film; a next one keeps its place in the show.
                              caption
                                ? homeSubtitle(item, caption, item.LibraryName)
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
                                            : "Person"))
                                      : [
                                            item.ProductionYear ??
                                                libraryLabel(item),
                                            item.LibraryName,
                                        ]
                                            .filter(
                                                (part) =>
                                                    part != null && part !== "",
                                            )
                                            .join(" · ")));
                    const unavailable = missingLabel(item);
                    if (unavailable) state.push(unavailable);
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
                            data-stands={item.Id === standsOn || undefined}
                        >
                            <button
                                type="button"
                                tabIndex={grid || item.Id === tabId ? 0 : -1}
                                className="catalog-card"
                                data-autofocus={index === 0 || undefined}
                                data-focus={`${family}:${item.Id}`}
                                onPointerEnter={
                                    home &&
                                    (() => {
                                        if (
                                            document.documentElement.dataset
                                                .input === "mouse"
                                        )
                                            home.select(item);
                                    })
                                }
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
                                    className={`catalog-art ${item.Type === "Person" ? "catalog-face" : wide || item.Type === "Episode" ? "catalog-wide" : view ? "catalog-library-art" : ""}`}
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
                                            // A neutral glyph: ▶ on a card reads as a Play button.
                                            empty={
                                                item.Type === "Person"
                                                    ? "♙"
                                                    : item.Type === "BoxSet" ||
                                                        item.CollectionType ===
                                                            "boxsets"
                                                      ? "▦"
                                                      : item.CollectionType ===
                                                          "livetv"
                                                        ? "▣"
                                                        : item.CollectionType ===
                                                            "tvshows"
                                                          ? "▰"
                                                          : item.CollectionType ===
                                                              "movies"
                                                            ? "▥"
                                                            : item.CollectionType ===
                                                                "playlists"
                                                              ? "☷"
                                                              : item.CollectionType ===
                                                                  "music"
                                                                ? "♫"
                                                                : "◇"
                                            }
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
                                            aria-hidden="true"
                                        >
                                            {badge === "watched" ? "✓" : badge}
                                        </span>
                                    )}
                                </span>
                                <span className="catalog-card-title">
                                    {episodeTitle(item)}
                                </span>{" "}
                                {subtitle != null && subtitle !== "" && (
                                    <span className="catalog-muted">
                                        {subtitle}
                                    </span>
                                )}
                                {/* What is left of it already says it is started. */}
                                {state.some(
                                    (s) =>
                                        !caption || !s.startsWith("Resume"),
                                ) && (
                                    <span
                                        className="catalog-card-state"
                                        data-resume-only={
                                            state.length === 1 &&
                                            (item.UserData
                                                ?.PlaybackPositionTicks ?? 0) >
                                                0
                                                ? ""
                                                : undefined
                                        }
                                        aria-hidden="true"
                                    >
                                        {state
                                            .filter(
                                                (s) =>
                                                    !caption ||
                                                    !s.startsWith("Resume"),
                                            )
                                            .join(" · ")}
                                    </span>
                                )}
                            </button>
                            {menu && (
                                <span
                                    className={`card-more-place${wide || item.Type === "Episode" ? " wide" : ""}`}
                                >
                                    <button
                                        type="button"
                                        className="card-more"
                                        aria-label="More options"
                                        aria-description={episodeTitle(item)}
                                        aria-haspopup="dialog"
                                        title="More options"
                                        tabIndex={
                                            item.Id === lastFocus ? 0 : -1
                                        }
                                        onClick={(e) =>
                                            openMenu(
                                                raw,
                                                item,
                                                e.currentTarget
                                                    .closest("li")!
                                                    .querySelector<HTMLElement>(
                                                        ".catalog-card",
                                                    )!,
                                            )
                                        }
                                    >
                                        <Icon name="more" />
                                    </button>
                                </span>
                            )}
                        </li>
                    );
                    return index === 0 && home?.afterFirst
                        ? [card, home.afterFirst]
                        : card;
                })}
                {all && (
                    <li>
                        <button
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
export function RetryNotice({
    error,
    retry,
    busy = false,
    label = "Retry",
    announce = true,
}: {
    error: string;
    retry: () => void;
    busy?: boolean;
    label?: string;
    announce?: boolean;
}) {
    return (
        <div className="catalog-error" role={announce ? "alert" : undefined}>
            <p>{error}</p>
            <button
                type="button"
                onClick={() => {
                    if (!busy) retry();
                }}
                aria-disabled={busy}
            >
                {busy ? "Retrying…" : label}
            </button>
        </div>
    );
}
export { Home } from "./home";
const libraryCache = new WeakMap<Jellyfin, CatalogItem[]>();
export function Libraries({ client, navigate, onError }: Props) {
    const [items, setItems] = useState<CatalogItem[] | undefined>(() =>
            libraryCache.get(client),
        ),
        [error, setError] = useState(""),
        [attempt, setAttempt] = useState(0);
    const [offline, setOffline] = useState(false),
        [loading, load] = useState(true);
    const pulling = useReach(client, offline, loading, false, () =>
        setAttempt((a) => a + 1),
    );
    useEffect(() => {
        let live = true;
        load(true);
        catalog<ItemPage>(
            client,
            `UserViews?includeHidden=true&fields=${encode(CARD_FIELDS)}`,
        )
            .then((page) => {
                if (live) {
                    libraryCache.set(client, page.Items);
                    setItems(page.Items);
                    setOffline(false);
                    setError("");
                }
            })
            .catch((e) => {
                if (live) {
                    const network =
                        e instanceof ClientError && e.kind === "NETWORK";
                    setOffline(network);
                    if (!network) {
                        libraryCache.delete(client);
                        setItems(undefined);
                    }
                    setError(
                        homeNotice(
                            network,
                            errorText(e),
                            !!items?.length,
                            false,
                            client.server.name,
                        ).text ?? "",
                    );
                    notifyExpired(client, e, onError);
                }
            })
            .finally(() => {
                if (live) load(false);
            });
        return () => {
            live = false;
        };
    }, [client, attempt]);
    const ref = useScrollMemory(`libraries:${accountKey(client)}`, !!items);
    return (
        <div className="catalog-page" ref={ref}>
            <h1 className="libraries-title">Libraries</h1>
            {pulling && <p role="status">Refreshing libraries…</p>}
            {!items && !error && <p role="status">Loading libraries…</p>}
            {error && (
                <RetryNotice
                    error={error}
                    retry={() => setAttempt((value) => value + 1)}
                />
            )}
            {items?.length ? (
                <Cards
                    row={{ key: "libraries", title: "Your libraries", items }}
                    grid
                    client={client}
                    navigate={navigate}
                    onError={onError}
                />
            ) : (
                items && (
                    <div className="catalog-empty">
                        <p>No libraries are available.</p>
                        <button
                            onClick={() => setAttempt((value) => value + 1)}
                        >
                            Refresh
                        </button>
                    </div>
                )
            )}
        </div>
    );
}

type DetailData = {
    item: CatalogItem;
    seasons: CatalogItem[];
    episodes: CatalogItem[];
    next?: CatalogItem;
    completionRead?: number;
};
const detailCache = new Map<string, DetailData>();
const seasonSelections = new Map<string, string>();
const mutations = new Map<string, number>();
function freshBudget<T>(
    operation: Promise<T>,
    signal: AbortSignal,
): Promise<T> {
    return new Promise((resolve, reject) => {
        const timer = window.setTimeout(
            () =>
                reject(
                    new Error(
                        "The server took too long. Retry to load fresh item information.",
                    ),
                ),
            30000,
        );
        const cancel = () => {
            window.clearTimeout(timer);
            reject(new DOMException("Aborted", "AbortError"));
        };
        signal.addEventListener("abort", cancel, { once: true });
        operation.then(resolve, reject).finally(() => {
            clearTimeout(timer);
            signal.removeEventListener("abort", cancel);
        });
    });
}
async function detailData(client: Jellyfin, id: string): Promise<DetailData> {
    const completionRead = completionReadVersion();
    const item = (await client.detail(id)) as CatalogItem;
    let seasons: CatalogItem[] = [],
        episodes: CatalogItem[] = [],
        next: CatalogItem | undefined;
    if (item.Type === "Series") {
        const [seasonPage, episodePage, nextPage] = await Promise.all([
            catalog<ItemPage>(
                client,
                `Shows/${encode(id)}/Seasons?fields=${encode(CARD_FIELDS)}`,
            ),
            catalog<ItemPage>(
                client,
                `Shows/${encode(id)}/Episodes?fields=${encode(CARD_FIELDS + ",Trickplay")}`,
            ),
            catalog<ItemPage>(
                client,
                `Shows/NextUp?seriesId=${encode(id)}&limit=24&fields=${encode(CARD_FIELDS)}`,
            ),
        ]);
        seasons = seasonPage.Items;
        episodes = episodePage.Items;
        next = nextPage.Items.find(playable);
    } else if (item.Type === "Season" && item.SeriesId) {
        const series = encode(item.SeriesId),
            // Without its tabs, or without knowing where the show goes on, a season still plays.
            optional = (path: string) =>
                catalog<ItemPage>(client, path).then(
                    (page) => page.Items,
                    () => [],
                );
        const [episodePage, siblings, following] = await Promise.all([
            catalog<ItemPage>(
                client,
                `Shows/${series}/Episodes?seasonId=${encode(id)}&fields=${encode(CARD_FIELDS + ",Trickplay")}`,
            ),
            optional(
                `Shows/${series}/Seasons?fields=${encode(CARD_FIELDS)}`,
            ),
            optional(
                `Shows/NextUp?seriesId=${series}&limit=24&fields=${encode(CARD_FIELDS)}`,
            ),
        ]);
        episodes = episodePage.Items;
        seasons = siblings;
        next = following.find(playable);
    }
    return { item, seasons, episodes, next, completionRead };
}
function detailPlay(data: DetailData): CatalogItem | undefined {
    return (
        playItem(data.item, data.next ? [data.next] : [], data.episodes) ??
        undefined
    );
}
type PendingAction =
    | { kind: "play" }
    | { kind: "restart" }
    /** `on` is the title it changes: a season's page changes its episode (CAT-06b). */
    | { kind: "watched" | "favorite"; desired: boolean; on?: string };
function sameAction(a: PendingAction, b: PendingAction) {
    return (
        a.kind === b.kind &&
        (!("desired" in a) ||
            ("desired" in b && a.desired === b.desired && a.on === b.on))
    );
}
/** What a page's buttons are about: a season's episode, else the title itself. */
const pageSubject = (data: DetailData, shown: string | undefined) =>
    seasonPageEpisode(
        data.item,
        data.episodes,
        shown,
        data.next ? [data.next] : [],
    ) ?? data.item;
/** A season opened afresh stands where the viewer is, not on the card rested on last time. */
export function forgetSeasonPlace(id: string) {
    for (const key of seasonSelections.keys())
        if (key.endsWith(":" + id)) seasonSelections.delete(key);
}
/** The player went on to another episode of a season's page: Back finds that one there. */
export function reachedInSeason(client: Jellyfin, page: string, item: Item) {
    if ((item as CatalogItem).SeasonId === page)
        seasonSelections.set(`${accountKey(client)}:${page}`, item.Id);
}
/** The page already names the show: "S1 E3 · 11m". */
const episodeCaptions = (episodes: CatalogItem[]) =>
    Object.fromEntries(
        episodes.map((episode) => [
            episode.Id,
            [episodeMarker(episode), runtimeLabel(episode.RunTimeTicks)]
                .filter(Boolean)
                .join(" · "),
        ]),
    );
export function Detail({
    client,
    id,
    navigate,
    onError,
    reportBarrier,
    returnStop,
    retryReport,
    onBack,
    finished,
    only,
}: Props & {
    id: string;
    only?: string;
    reportBarrier?: Promise<void>;
    /** Where the player that returned here stopped; shown until its report and a read after it are in. */
    returnStop?: ReturnStop;
    retryReport?: () => Promise<void>;
    onBack?: () => void;
    /** Name of the title that just played to its end and returned here. */
    finished?: string;
}) {
    useCompletionPresentation(client);
    const clock = useClock();
    const cacheKey = `${accountKey(client)}:${id}`,
        initial = detailCache.get(cacheKey);
    const [data, setData] = useState<DetailData | undefined>(initial),
        [header, setHeader] = useState<CatalogItem | undefined>(initial?.item),
        [loading, setLoading] = useState(true),
        [readError, setReadError] = useState(""),
        [writeError, setWriteError] = useState(""),
        [reportError, setReportError] = useState(""),
        [savingReport, setSavingReport] = useState(!!reportBarrier),
        [attempt, setAttempt] = useState(0),
        [writing, setWriting] = useState(false),
        [pendingMessage, setPendingMessage] = useState(""),
        [season, setSeason] = useState<string>(),
        [hasTrailer, setHasTrailer] = useState(false),
        [episodeId, setEpisodeId] = useState(seasonSelections.get(cacheKey)),
        episodeRef = useRef<string | undefined>(seasonSelections.get(cacheKey)),
        [feedback, setFeedback] = useState(""),
        [focusedAction, setFocusedAction] = useState<string>(),
        [graceElapsed, setGraceElapsed] = useState(false),
        [logoShown, setLogoShown] = useState<string>(),
        // Created once per visit, only while the stop report is still on its way.
        [hint, setHint] = useState(() =>
            returnStop && reportBarrier && !returnStop.settled
                ? new ReturnHint(returnStop.id, returnStop.stop)
                : undefined,
        );
    const hintRef = useRef(hint);
    hintRef.current = hint;
    const dataRef = useRef(data),
        readyRef = useRef(false),
        queue = useRef<{ action: PendingAction; expires: number }[]>([]),
        alive = useRef(true),
        readGen = useRef(0),
        writePending = useRef<PendingAction | undefined>(undefined),
        processing = useRef(false),
        openingPlayback = useRef(false),
        retryRef = useRef<HTMLButtonElement>(null),
        reportRetryRef = useRef<HTMLButtonElement>(null),
        primaryRef = useRef<HTMLButtonElement>(null),
        favoriteRef = useRef<HTMLButtonElement>(null),
        statusRef = useRef<HTMLDivElement>(null),
        lastWrite = useRef<PendingAction | undefined>(undefined),
        externalPlay = useRef<() => void>(() => {}),
        heldFocus = useRef<string | undefined>(undefined),
        heldElement = useRef<HTMLElement | null>(null),
        requestedCue = useRef<string | undefined>(undefined),
        presentedCompletion = useRef(false),
        latestRead = useRef(0),
        requestExpired = useRef(false),
        cueTimer = useRef<ReturnType<typeof setTimeout> | undefined>(undefined),
        cuePending = useRef<
            | {
                  text: string;
                  expires: number;
                  kind: "ready" | "request" | "failure";
              }
            | undefined
        >(undefined);
    dataRef.current = data;
    const reportReady = useRef(!reportBarrier),
        retryReportRef = useRef(retryReport),
        reportRetryRunning = useRef(false),
        barrierIdentity = useRef(reportBarrier),
        clearReportErrorOnRead = useRef(false);
    retryReportRef.current = retryReport;
    barrierIdentity.current = reportBarrier;
    const notify = useCallback(
        (error: unknown) => notifyExpired(client, error, onError),
        [client.account!.accessToken],
    );
    useEffect(() => {
        alive.current = true;
        return () => {
            alive.current = false;
            queue.current = [];
            heldFocus.current = undefined;
            heldElement.current = null;
            cuePending.current = undefined;
            clearTimeout(cueTimer.current);
            readGen.current++;
        };
    }, [cacheKey]);
    function flushCue() {
        clearTimeout(cueTimer.current);
        const pending = cuePending.current;
        if (!pending || !alive.current) return;
        if (
            Date.now() >= pending.expires ||
            document.visibilityState !== "visible"
        ) {
            cuePending.current = undefined;
            return;
        }
        setFeedback(pending.text);
        cuePending.current = undefined;
    }
    function cue(text: string, kind: "ready" | "request" | "failure") {
        clearTimeout(cueTimer.current);
        setFeedback("");
        cuePending.current = { text, kind, expires: Date.now() + 30000 };
        cueTimer.current = setTimeout(flushCue, 180);
    }
    function cancelReady() {
        heldFocus.current = undefined;
        heldElement.current = null;
        if (cuePending.current?.kind === "ready") {
            cuePending.current = undefined;
            clearTimeout(cueTimer.current);
        }
        setFeedback("");
    }
    useEffect(() => {
        const clearReaderVisit = () => {
            if (document.visibilityState === "visible") return;
            heldFocus.current = undefined;
            heldElement.current = null;
            cuePending.current = undefined;
            clearTimeout(cueTimer.current);
            setFeedback("");
        };
        document.addEventListener("visibilitychange", clearReaderVisit);
        return () =>
            document.removeEventListener("visibilitychange", clearReaderVisit);
    }, [cacheKey]);
    function publishReportOutcome(error?: unknown) {
        // Pre-ack detail data cannot authorize a resume/next target. Invalidate
        // synchronously before scheduling the authoritative post-report read.
        readyRef.current = false;
        readGen.current++;
        reportReady.current = error === undefined || !retryReportRef.current;
        setSavingReport(false);
        if (
            error === undefined &&
            detailReadConfirmedCompletion(client, id, latestRead.current)
        ) {
            // That read already is the server's answer after the report.
            hintRef.current?.end();
            setHint(undefined);
            setReportError("");
            setLoading(false);
            return;
        }
        setLoading(true);
        clearReportErrorOnRead.current = error === undefined;
        if (error !== undefined) {
            cancelReady();
            cue(reportFailureMessage, "failure");
            setReportError(reportFailureMessage);
        }
        setAttempt((value) => value + 1);
    }
    async function retrySavingProgress() {
        const retry = retryReportRef.current;
        if (
            !retry ||
            reportRetryRunning.current ||
            clearReportErrorOnRead.current
        )
            return;
        const owner = barrierIdentity.current;
        reportRetryRunning.current = true;
        readyRef.current = false;
        reportReady.current = false;
        setSavingReport(true);
        try {
            await retry();
            hintRef.current?.reportLanded();
            if (alive.current && barrierIdentity.current === owner)
                publishReportOutcome();
        } catch (error) {
            if (alive.current && barrierIdentity.current === owner)
                publishReportOutcome(error);
        } finally {
            reportRetryRunning.current = false;
        }
    }
    useEffect(() => {
        reportReady.current = !reportBarrier;
        clearReportErrorOnRead.current = false;
        if (reportBarrier) readyRef.current = false;
        setSavingReport(!!reportBarrier);
        setReportError("");
        let live = true;
        reportBarrier
            ?.then(() => {
                hintRef.current?.reportLanded();
                if (live) publishReportOutcome();
            })
            .catch((error) => {
                // A failed report never landed: the hint keeps the stop over
                // what the server still says until a retry lands it.
                // A report failure is separate from a watched/favorite write. Read
                // current server data now, but guard commands until explicit report
                // retry succeeds when the player supplied a snapshot retry callback.
                if (live) publishReportOutcome(error);
            });
        return () => {
            live = false;
        };
    }, [reportBarrier]);
    useEffect(() => {
        const gen = ++readGen.current,
            ticket = beginDetailRead(),
            controller = new AbortController(),
            revision = mutations.get(cacheKey) ?? 0,
            afterReport = hintRef.current?.readStarted() ?? true;
        let live = true;
        readyRef.current = false;
        setLoading(true);
        setGraceElapsed(false);
        cancelReady();
        const grace = setTimeout(() => {
            if (live) setGraceElapsed(true);
        }, 1500);
        freshBudget(detailData(client, id), controller.signal)
            .then((value) => {
                if (!live || gen !== readGen.current) return;
                if ((mutations.get(cacheKey) ?? 0) !== revision) {
                    setAttempt((v) => v + 1);
                    return;
                }
                for (const raw of [
                    value.item,
                    ...value.seasons,
                    ...value.episodes,
                    ...(value.next ? [value.next] : []),
                ])
                    settleCompletionRead(client, raw, value.completionRead);
                detailCache.set(cacheKey, value);
                dataRef.current = value;
                setData(value);
                const shownHint = hintRef.current;
                if (shownHint) {
                    shownHint.readLanded(afterReport);
                    if (!shownHint.active) setHint(undefined);
                }
                setHeader((old) => old ?? value.item);
                setSeason((old) =>
                    value.item.Type === "Season"
                        ? value.item.Id
                        : old && value.seasons.some((s) => s.Id === old)
                          ? old
                          : value.seasons[0]?.Id,
                );
                const hadRetryFocus =
                    document.activeElement === retryRef.current ||
                    document.activeElement === reportRetryRef.current;
                if (clearReportErrorOnRead.current) {
                    setReportError("");
                    clearReportErrorOnRead.current = false;
                }
                setReadError("");
                setLoading(false);
                latestRead.current = ticket;
                publishDetailRead(client, value.item, ticket);
                if (hadRetryFocus)
                    requestAnimationFrame(() => {
                        const active = document.activeElement;
                        if (
                            alive.current &&
                            (active === document.body ||
                                active === retryRef.current ||
                                active === reportRetryRef.current)
                        )
                            (detailPlay(value)
                                ? primaryRef.current
                                : favoriteRef.current
                            )?.focus();
                    });
            })
            .catch((error) => {
                if (
                    !live ||
                    gen !== readGen.current ||
                    error?.name === "AbortError"
                )
                    return;
                setLoading(false);
                cancelReady();
                requestExpired.current ||= queue.current.length > 0;
                queue.current = [];
                requestedCue.current = undefined;
                setPendingMessage("");
                const reason = errorText(error);
                setReadError(reason);
                if (
                    error instanceof ClientError &&
                    ["FORBIDDEN", "NOT_FOUND", "EXPIRED"].includes(error.kind)
                ) {
                    detailCache.delete(cacheKey);
                    seasonSelections.delete(cacheKey);
                    dataRef.current = undefined;
                    setData(undefined);
                    setHeader(undefined);
                }
                cue(
                    `Loading failed. ${reason} Retry is available.${requestExpired.current ? " The previous request expired and will not run." : ""}`,
                    "failure",
                );
                notify(error);
            });
        return () => {
            live = false;
            clearTimeout(grace);
            controller.abort();
        };
    }, [cacheKey, client.account!.accessToken, attempt]);
    const ready =
        !!data &&
        !loading &&
        !readError &&
        !savingReport &&
        reportReady.current;
    readyRef.current = ready;
    // An authoritative read failure refuses detail commands (CAT-11) unless the
    // returning report barrier will still schedule a fresh read (CAT-09/13).
    const refusing = !!readError && !savingReport;
    // Accessibility state follows behavior: a pending slot accepts and queues
    // the press, so it is not aria-disabled; only a refusing slot is.
    function slotState(unavailable: boolean) {
        const state =
            unavailable || refusing
                ? "unavailable"
                : ready
                  ? "ready"
                  : "pending";
        return {
            "data-state": state,
            "aria-disabled": state === "unavailable",
            "aria-description":
                state === "pending"
                    ? "Runs when this item is ready"
                    : undefined,
        } as const;
    }
    const selected = focusedAction;
    useLayoutEffect(() => {
        let active = document.activeElement as HTMLElement | null;
        if (
            ready &&
            heldFocus.current &&
            heldElement.current &&
            !heldElement.current.isConnected &&
            active === document.body
        ) {
            const replacement = document.querySelector<HTMLElement>(
                `.catalog-page [data-focus="${heldFocus.current}"]`,
            );
            replacement?.focus();
            active = document.activeElement as HTMLElement | null;
        }
        const action = active?.dataset.focus;
        const sameHeld = action && action === heldFocus.current;
        const usable =
            ready &&
            active?.dataset.state === "ready" &&
            !active?.hasAttribute("disabled");
        if (
            !ready &&
            graceElapsed &&
            !readError &&
            queue.current.length === 0 &&
            action &&
            ["play", "watched", "favorite", "restart"].includes(action)
        ) {
            heldFocus.current = action;
            heldElement.current = active;
        } else if (
            ready &&
            sameHeld &&
            usable &&
            document.visibilityState === "visible"
        ) {
            heldFocus.current = undefined;
            cue(
                detailReadyCue(
                    active?.getAttribute("aria-label") ??
                        active?.textContent ??
                        "",
                ),
                "ready",
            );
        } else if (action !== heldFocus.current) heldFocus.current = undefined;
    }, [ready, selected, graceElapsed, readError]);
    function detailFocus(event: React.FocusEvent) {
        const action = (event.target as HTMLElement).dataset.focus;
        if (action !== focusedAction) {
            // Ordinary focus owns the next speech. A failure/acceptance waits
            // behind it; a Ready for the previous action is discarded.
            if (cuePending.current?.kind === "ready") cancelReady();
            else {
                setFeedback("");
                if (cuePending.current) {
                    clearTimeout(cueTimer.current);
                    cueTimer.current = setTimeout(flushCue, 180);
                }
            }
            requestedCue.current = undefined;
            setFocusedAction(action);
        }
    }
    function retryDetail() {
        if (loading) return;
        requestedCue.current = undefined;
        requestExpired.current = false;
        cuePending.current = undefined;
        clearTimeout(cueTimer.current);
        setFeedback("");
        setAttempt((value) => value + 1);
    }
    /** Something outside this page's own buttons changed a title on it. */
    function reread() {
        mutations.set(cacheKey, (mutations.get(cacheKey) ?? 0) + 1);
        readyRef.current = false;
        setLoading(true);
        setAttempt((value) => value + 1);
    }
    const process = useCallback(async () => {
        if (processing.current || !readyRef.current || !alive.current) return;
        processing.current = true;
        try {
            while (queue.current.length && readyRef.current && alive.current) {
                const pending = queue.current.shift()!;
                if (pending.expires < Date.now()) {
                    requestExpired.current = true;
                    setPendingMessage(
                        "The previous request expired and will not run. Choose it again.",
                    );
                    continue;
                }
                const current = dataRef.current;
                if (!current) break;
                const action = pending.action;
                requestedCue.current = undefined;
                setFeedback("");
                setPendingMessage("");
                if (action.kind === "play" || action.kind === "restart") {
                    const target =
                        current.item.Type === "Season"
                            ? pageSubject(current, episodeRef.current)
                            : detailPlay(current);
                    if (!target || target.Type === "Season") {
                        setPendingMessage(
                            ["Series", "Season"].includes(current.item.Type)
                                ? "No episodes are available."
                                : current.item.Type === "Person"
                                  ? "Choose a movie or show from this person's filmography to play."
                                  : "Choose a title from this collection to play.",
                        );
                        requestAnimationFrame(() => {
                            if (alive.current)
                                (
                                    favoriteRef.current ??
                                    document.querySelector<HTMLElement>(
                                        ".catalog-detail-page .catalog-card",
                                    )
                                )?.focus();
                        });
                        continue;
                    }
                    openingPlayback.current = true;
                    readyRef.current = false;
                    queue.current = [];
                    navigate({
                        kind: "player",
                        item: target,
                        start:
                            action.kind === "restart"
                                ? 0
                                : resumeStartMs(
                                      (target.Id === current.item.Id
                                          ? chosenTicks.current
                                          : undefined) ??
                                          target.UserData
                                              ?.PlaybackPositionTicks ??
                                          0,
                                  ) / 1000,
                    });
                    return;
                }
                const subject = !action.on
                    ? pageSubject(current, episodeRef.current)
                    : (current.episodes.find((e) => e.Id === action.on) ??
                      current.item);
                if (
                    current.item.Type === "Person" ||
                    (action.kind === "watched" &&
                        (isEmptyContainer(current.item) ||
                            (["Series", "Season"].includes(current.item.Type) &&
                                !current.episodes.length)))
                ) {
                    setPendingMessage(
                        current.item.Type === "Person"
                            ? "That action is unavailable for a person. Choose a movie or show from the filmography."
                            : "An empty collection cannot be marked watched.",
                    );
                    requestAnimationFrame(() => {
                        if (alive.current)
                            (
                                favoriteRef.current ??
                                document.querySelector<HTMLElement>(
                                    ".catalog-detail-page .catalog-card",
                                )
                            )?.focus();
                    });
                    continue;
                }
                const accepted =
                    action.kind === "watched"
                        ? watched(subject)
                        : !!subject.UserData?.IsFavorite;
                if (accepted === action.desired) continue;
                lastWrite.current = action;
                writePending.current = action;
                setWriting(true);
                setWriteError("");
                try {
                    const response = await client.request<
                        CatalogItem["UserData"]
                    >(
                        userPath(
                            client,
                            `${action.kind === "watched" ? "UserPlayedItems" : "UserFavoriteItems"}/${encode(subject.Id)}`,
                        ),
                        undefined,
                        action.desired ? "POST" : "DELETE",
                    );
                    invalidateCatalogAccount(client);
                    if (!alive.current) return;
                    mutations.set(cacheKey, (mutations.get(cacheKey) ?? 0) + 1);
                    // The viewer's own choice replaces a stop shown from the player.
                    if (hintRef.current?.id === subject.Id) {
                        hintRef.current.end();
                        setHint(undefined);
                    }
                    const take = (item: CatalogItem) =>
                        item.Id === subject.Id
                            ? {
                                  ...item,
                                  UserData: { ...item.UserData, ...response },
                              }
                            : item;
                    const next = {
                        ...current,
                        item: take(current.item),
                        episodes: current.episodes.map(take),
                    };
                    // Accept the returned authoritative state, never invent parent counts.
                    detailCache.set(cacheKey, next);
                    dataRef.current = next;
                    setData(next);
                    writePending.current = undefined;
                    lastWrite.current = undefined;
                    // Fresh dependent reads can alter resume/Next up; commands wait for them.
                    readyRef.current = false;
                    setAttempt((value) => value + 1);
                } catch (error) {
                    if (!alive.current) return;
                    // Like Android's consumer, a failed write does not cancel the presses
                    // queued behind it (CAT-09: distinct requests serialize): queued
                    // Watched/Favorite changes still run against the unchanged item.
                    // A queued Play does not start over an unsaved change; it says so
                    // instead of vanishing.
                    const playQueued = queue.current.some(
                        (p) =>
                            p.action.kind === "play" ||
                            p.action.kind === "restart",
                    );
                    queue.current = queue.current.filter(
                        (p) =>
                            p.action.kind !== "play" &&
                            p.action.kind !== "restart",
                    );
                    requestedCue.current = undefined;
                    setPendingMessage("");
                    const failure =
                        errorText(error) +
                        (playQueued
                            ? " Play did not start. Choose it again."
                            : "");
                    setWriteError(failure);
                    cancelReady();
                    cue(
                        `Change failed. ${failure} Retry saving is available.`,
                        "failure",
                    );
                    notify(error);
                } finally {
                    if (alive.current) {
                        setWriting(false);
                        writePending.current = undefined;
                    }
                }
            }
        } finally {
            processing.current = false;
        }
    }, [cacheKey, id, client.account!.accessToken, navigate]);
    useEffect(() => {
        if (ready) void process();
    }, [ready, data, process]);
    useEffect(() => {
        if (!queue.current.length) return;
        const timer = window.setInterval(() => {
            const before = queue.current.length;
            queue.current = queue.current.filter((p) => p.expires > Date.now());
            if (before !== queue.current.length) {
                requestedCue.current = undefined;
                requestExpired.current = true;
                cancelReady();
                setPendingMessage(
                    "The previous request expired and will not run. Choose it again.",
                );
            }
        }, 1000);
        return () => clearInterval(timer);
    }, [pendingMessage, loading, savingReport]);
    function offer(asked: PendingAction) {
        // The episode a season's page is on now, whatever it is on when the press runs.
        const action: PendingAction =
            "desired" in asked && !asked.on && dataRef.current
                ? {
                      ...asked,
                      on: pageSubject(dataRef.current, episodeRef.current).Id,
                  }
                : asked;
        // A press during "Saving…" is not dropped: like Android's queueReadyMutation it
        // joins the same ordered queue (CAT-09: distinct requests serialize, duplicates
        // deduplicate) and runs against the state the save returns.
        if (!alive.current || openingPlayback.current || refusing) return;
        if (queue.current.some((p) => sameAction(p.action, action))) return;
        if (queue.current.length >= 32) {
            setPendingMessage(
                "Too many actions are waiting. Wait for this item, or go back.",
            );
            return;
        }
        queue.current.push({ action, expires: Date.now() + 30000 });
        if (action.kind === "watched") {
            const on = action.on ?? id;
            recordPlayedChoice(client, on);
            // The one just marked stays on the page, so a second press takes it back.
            if (dataRef.current?.item.Type === "Season" && on !== id) {
                seasonSelections.set(cacheKey, on);
                episodeRef.current = on;
                setEpisodeId(on);
            }
        }
        if (writePending.current && readyRef.current) {
            requestedCue.current = action.kind;
            setPendingMessage(
                `${action.kind === "play" ? "Play" : action.kind === "restart" ? "Play from start" : action.kind === "watched" ? "Watched change" : "Favorite change"} requested. It runs after the current change saves.`,
            );
            cue(
                action.kind === "play"
                    ? "Play requested"
                    : action.kind === "restart"
                      ? "Start requested"
                      : `${action.kind === "watched" ? "Watched" : "Favorite"} change requested`,
                "request",
            );
        }
        if (!readyRef.current) {
            cancelReady();
            requestedCue.current = action.kind;
            cue(
                action.kind === "play"
                    ? "Play requested"
                    : action.kind === "restart"
                      ? "Start requested"
                      : `${action.kind === "watched" ? "Watched" : "Favorite"} change requested`,
                "request",
            );
            setPendingMessage(
                action.kind === "play"
                    ? "Play requested. Waiting for fresh item information…"
                    : action.kind === "restart"
                      ? "Play from start requested. Waiting for fresh item information…"
                      : `${action.kind === "watched" ? "Watched" : "Favorite"} change requested. Waiting for fresh item information…`,
            );
        }
        void process();
    }
    function queuedActionName(kind: PendingAction["kind"]) {
        if (!queue.current.some((p) => p.action.kind === kind))
            return undefined;
        const noun =
            kind === "play"
                ? "Play"
                : kind === "restart"
                  ? "Start"
                  : kind === "watched"
                    ? "Watched"
                    : "Favorite";
        return `${noun} already requested`;
    }
    // A held button keeps its own label on screen; "… when ready" is only
    // in what a reader hears (its accessible name), as on Android.
    function pendingName(kind: PendingAction["kind"], normal: string) {
        return (
            queuedActionName(kind) ??
            (!readyRef.current && graceElapsed && !readError
                ? `${normal} when ready`
                : normal)
        );
    }
    // A press queued behind the read keeps the button's label; a small
    // spinner shows it is on its way, and "already requested" is only in the
    // accessible name (pendingName), as on Android.
    function actionLabel(kind: PendingAction["kind"], normal: string) {
        if (!queuedActionName(kind)) return normal;
        return (
            <span className="catalog-requested-label">
                <span
                    className="catalog-requested-spinner"
                    aria-hidden="true"
                />
                {normal}
            </span>
        );
    }
    const readRecovery = readError ? (
        <div className="catalog-error" aria-live="off">
            <p>
                {loading ? (
                    <>
                        Loading item. Please wait.
                        <small className="catalog-previous-reason">
                            Previous attempt: {readError}
                        </small>
                    </>
                ) : (
                    readError
                )}
            </p>
            <button
                data-focus="detail-retry"
                aria-description={
                    requestExpired.current
                        ? "The previous request expired and will not run"
                        : undefined
                }
                ref={retryRef}
                aria-disabled={loading}
                onClick={retryDetail}
            >
                {loading ? "Retrying…" : "Retry"}
            </button>
        </div>
    ) : null;
    const reportRecovery = reportError ? (
        <div className="catalog-error" aria-live="off">
            <p>{reportError}</p>
            {retryReport ? (
                <button
                    ref={reportRetryRef}
                    onClick={() => void retrySavingProgress()}
                    aria-disabled={
                        savingReport || clearReportErrorOnRead.current
                    }
                >
                    {savingReport
                        ? "Saving progress…"
                        : clearReportErrorOnRead.current
                          ? "Loading item…"
                          : "Retry saving progress"}
                </button>
            ) : (
                <button
                    onClick={() => {
                        if (!loading) {
                            readyRef.current = false;
                            setLoading(true);
                            setAttempt((value) => value + 1);
                        }
                    }}
                    aria-disabled={loading}
                >
                    Reload item information
                </button>
            )}
        </div>
    ) : null;
    const feedbackNode = (
        <div
            className="catalog-reader-feedback"
            data-detail-feedback
            aria-live="polite"
            aria-atomic="true"
        >
            {feedback}
        </div>
    );
    externalPlay.current = () => offer({ kind: "play" });
    useEffect(() => {
        const session = navigator.mediaSession;
        if (!session) return;
        try {
            session.setActionHandler("play", () => externalPlay.current());
        } catch {}
        return () => {
            try {
                session.setActionHandler("play", null);
            } catch {}
        };
    }, [cacheKey]);
    function detailInput(event: React.KeyboardEvent) {
        if (["MediaPlay", "MediaPlayPause"].includes(event.key)) {
            event.preventDefault();
            event.stopPropagation();
            if (!event.repeat) offer({ kind: "play" });
        } else if (
            ["Escape", "Backspace"].includes(event.key) &&
            !(event.target instanceof HTMLInputElement)
        )
            queue.current = [];
    }
    function actionKey(event: React.KeyboardEvent) {
        if (event.repeat && ["Enter", " "].includes(event.key)) {
            event.preventDefault();
            event.stopPropagation();
        }
    }
    const shown = header ?? data?.item,
        listType =
            shown?.Type === "BoxSet"
                ? ("BoxSet" as const)
                : shown?.Type === "Playlist" &&
                    (shown as { MediaType?: string }).MediaType !== "Audio"
                  ? ("Playlist" as const)
                  : undefined,
        titleList = useTitleList(client, id, only ? undefined : listType, notify),
        root = useScrollMemory(
            `detail:${cacheKey}${only ? ":" + only : ""}`,
            !!data && (!listType || !!only || titleList.titles.length > 0),
        ),
        // What the page shows: on a return from the player, the stop it just
        // reported stands over the data until the server's answer is in.
        view = useMemo(() => data && presentReturn(data, hint), [data, hint]),
        choice = usePlayChoice(client, view?.item, ready);
    const chosenTicks = useRef<number>(undefined);
    chosenTicks.current = choice?.ticks;
    if (!shown)
        return (
            <div
                className="catalog-page title-page catalog-loading-detail"
                ref={root}
                onKeyDown={detailInput}
                onFocusCapture={detailFocus}
            >
                {feedbackNode}
                {readRecovery}
                {reportRecovery}
                <div className="catalog-loading-slots">
                    <h1
                        className={
                            readError || reportError ? undefined : "sr-only"
                        }
                    >
                        {readError && !loading
                            ? "Item unavailable"
                            : "Loading item"}
                    </h1>
                    <div
                        className="catalog-detail-actions"
                        onKeyDown={actionKey}
                    >
                        <button
                            ref={primaryRef}
                            className="primary"
                            data-focus="play"
                            aria-label={pendingName("play", "Play")}
                            data-autofocus
                            {...slotState(false)}
                            onClick={() => offer({ kind: "play" })}
                        >
                            {!queuedActionName("play") && <Icon name="play" />}
                            {actionLabel("play", "Play")}
                        </button>
                        {!finished && (
                            // A finished viewing leaves no resume position (W-20).
                            <button
                                className="restart-button"
                                data-focus="restart"
                                aria-label={pendingName(
                                    "restart",
                                    "Play from start",
                                )}
                                {...slotState(false)}
                                onClick={() => offer({ kind: "restart" })}
                            >
                                {!queuedActionName("restart") && (
                                    <Icon name="restart" />
                                )}
                                {actionLabel("restart", "Play from start")}
                            </button>
                        )}
                        <button
                            ref={favoriteRef}
                            className="action-tile"
                            data-focus="favorite"
                            aria-label={pendingName("favorite", "Favorite")}
                            {...slotState(false)}
                            onClick={() =>
                                offer({ kind: "favorite", desired: true })
                            }
                        >
                            <ActionFace
                                icon="heart-outline"
                                busy={!!queuedActionName("favorite")}
                            >
                                Favorite
                            </ActionFace>
                        </button>
                        <button
                            className="action-tile"
                            data-focus="watched"
                            aria-label={pendingName("watched", "Watched")}
                            {...slotState(false)}
                            onClick={() =>
                                offer({ kind: "watched", desired: true })
                            }
                        >
                            <ActionFace
                                icon="watched-outline"
                                busy={!!queuedActionName("watched")}
                            >
                                Watched
                            </ActionFace>
                        </button>
                    </div>
                </div>
                {!readError && !reportError && !writeError && (
                    <p aria-live="off">
                        {pendingMessage ||
                            (savingReport
                                ? "Saving progress…"
                                : "Loading item…")}
                    </p>
                )}
            </div>
        );
    if (
        shown.CollectionType === "music" ||
        ["MusicAlbum", "MusicArtist", "MusicGenre", "Audio"].includes(
            shown.Type,
        ) ||
        (shown.Type === "Playlist" &&
            (shown as { MediaType?: string }).MediaType === "Audio")
    )
        return <MusicPage item={shown} navigate={navigate} />;
    if (isLiveTvView(shown))
        return (
            <LiveTelevision
                client={client}
                onError={onError}
                openRecording={(item) =>
                    navigate({
                        kind: "player",
                        item,
                        start:
                            (item.UserData?.PlaybackPositionTicks ?? 0) / 1e7,
                    })
                }
            />
        );
    const kind = only ? kindTypes(only) : undefined;
    if (kind)
        return (
            <div
                className="catalog-page catalog-detail-page catalog-library-page"
                ref={root}
            >
                <section className="catalog-detail-hero">
                    <div className="catalog-detail-copy">
                        <p className="title-series">{shown.Name}</p>
                        <h1>{kind.title}</h1>
                    </div>
                </section>
                <BrowseGrid
                    client={client}
                    parent={shown}
                    kind={{ key: only!, types: kind.types.join(",") }}
                    navigate={navigate}
                    onError={onError}
                />
            </div>
        );
    const current = projectCompletion(client, view?.item ?? shown),
        shownEpisode =
            view && shown.Type === "Season"
                ? seasonPageEpisode(
                      view.item,
                      view.episodes,
                      episodeId,
                      view.next ? [view.next] : [],
                  )
                : null,
        // What Favorite and Mark watched act on, and whose state they show.
        subject = shownEpisode
            ? projectCompletion(client, shownEpisode)
            : current,
        opens = view
            ? shown.Type === "Season"
                ? (shownEpisode ?? undefined)
                : detailPlay(view)
            : undefined,
        // The chosen version goes on from a place of its own.
        target =
            opens && opens.Id === shown.Id && choice?.ticks !== undefined
                ? {
                      ...opens,
                      UserData: {
                          ...opens.UserData,
                          PlaybackPositionTicks: choice.ticks,
                          PlayedPercentage: undefined,
                      },
                  }
                : opens,
        isContainer = ["Series", "Season"].includes(shown.Type),
        // Past the specials, and anything the library doesn't have.
        firstEpisode = view?.episodes
            .filter((e) => (e.ParentIndexNumber ?? 0) > 0 && playable(e))
            .sort(
                (a, b) =>
                    a.ParentIndexNumber! - b.ParentIndexNumber! ||
                    (a.IndexNumber ?? 0) - (b.IndexNumber ?? 0),
            )[0],
        isLibrary = ["CollectionFolder", "Folder", "UserView"].includes(
            shown.Type,
        ),
        empty =
            (listType
                ? titleList.done &&
                  !titleList.error &&
                  !titleList.titles.length
                : isEmptyContainer(current)) ||
            (isContainer && view && !view.episodes.length),
        canMark = shown.Type !== "Person" && !empty,
        look = readPreferences(),
        ownPicture = titleArt(shown),
        // A collection without a picture of its own has its first title's.
        lent =
            listType === "BoxSet" && !ownPicture.backdrop
                ? titleList.titles.find((t) => titleArt(t).backdrop)
                : undefined,
        picture = lent ? titleArt(lent) : ownPicture,
        plain = isLibrary || ["Person", "Playlist"].includes(shown.Type),
        backdrop = plain || !look.showArtwork ? null : picture.backdrop,
        logo =
            plain || !look.showLogo || shown.Type === "BoxSet"
                ? null
                : picture.logo,
        // The page's own name steps back only for a logo that spells it.
        logoNames =
            !!logo &&
            logoShown === logo.tag &&
            !["Episode", "Season"].includes(shown.Type),
        art = imagePath(shown, 900, shown.Type === "Episode"),
        primary = primaryLabel(shown, target, !!finished),
        // With the page's data on screen (a return shows the reported stop),
        // a held page shows what it knows; presses still wait for the read.
        known = ready || !!view,
        remainingTime =
            known && target && !isContainer ? timeLeft(target) : undefined,
        headerItem = shown.Type === "Season" && target ? target : shown,
        // From the freshest place in the title, as the Home hero counts it.
        endsAt = heroFacts(
            {
                ...headerItem,
                UserData: (target?.Id === headerItem.Id ? target : headerItem)
                    .UserData,
            },
            clock,
        ).endsAtEpochMillis,
        facts = mediaFacts(headerItem.MediaSources?.[0], navigator.language),
        credits = creditsChoices(shown.People ?? [])[0],
        slots = actionSlots({
            itemType: shown.Type,
            isMissing: missing(shown),
            hasProgress: (target?.UserData?.PlaybackPositionTicks ?? 0) > 0,
            hasTrailer,
            canShuffle: view?.episodes.some(playable),
            pending: !ready,
            playsAgain: !!finished,
        }),
        seriesContext =
            shown.SeriesName ??
            (shown.Type === "Season"
                ? view?.episodes.find((e) => e.SeriesName)?.SeriesName
                : undefined),
        acceptedWatched = watched(subject),
        acceptedFavorite = !!subject.UserData?.IsFavorite;
    // A failed completion restores its own known raw value even while report
    // recovery holds commands. Unrelated cached controls retain neutral state
    // until their current read succeeds.
    if (current !== (view?.item ?? shown)) presentedCompletion.current = true;
    const episodes =
        view?.episodes.filter(
            (item) =>
                !season ||
                shown.Type !== "Series" ||
                item.SeasonId === season ||
                view.seasons.find((s) => s.Id === season)?.IndexNumber ==
                    null ||
                item.ParentIndexNumber ===
                    view.seasons.find((s) => s.Id === season)?.IndexNumber,
        ) ?? [];
    const detailStatus = (!readError || savingReport) &&
        !reportError &&
        !writeError &&
        (!ready || pendingMessage) && (
            <div
                // The page is already on screen here, so the wait is told to
                // screen readers only: a pill saying "Waiting for fresh item
                // information" read as unfinished (Android shows a spinner in
                // the pressed button and nothing else).
                className="catalog-detail-status sr-only"
                aria-live="off"
                ref={statusRef}
            >
                {pendingMessage ||
                    (savingReport
                        ? loading || readError
                            ? "Saving progress…"
                            : "Item loaded. Saving progress…"
                        : loading
                          ? isContainer
                              ? "Loading episodes…"
                              : "Loading item…"
                          : "")}
            </div>
        );
    return (
        <div
            className={`catalog-page catalog-detail-page${isLibrary ? " catalog-library-page" : " title-page"}${backdrop ? " title-pictured" : ""}${shown.Type === "Person" ? " catalog-person-page" : ""}${shown.Type === "Episode" ? " catalog-episode-page" : ""}${listType === "Playlist" ? " list-page" : ""}`}
            ref={root}
            onKeyDown={detailInput}
            onFocusCapture={detailFocus}
        >
            {feedbackNode}
            {readRecovery}
            {reportRecovery}
            {detailStatus}
            <article aria-label={shown.Name}>
                <section className="catalog-detail-hero">
                    {backdrop && (
                        <TitleBackdrop
                            client={client}
                            item={shown}
                            art={backdrop}
                        />
                    )}
                    <div className="catalog-detail-copy">
                {shown.Type === "Season" && view && view.seasons.length > 1 && (
                    <nav aria-label="Seasons" className="catalog-season-chips season-tabs">
                        {view.seasons.map((v) => (
                            <button
                                key={v.Id}
                                data-focus={"season-tab:" + v.Id}
                                aria-current={v.Id === id ? "page" : undefined}
                                onClick={() => {
                                    if (v.Id !== id && ready)
                                        navigate({
                                            kind: "detail",
                                            id: v.Id,
                                            replaceSeason: true,
                                        });
                                }}
                            >
                                {v.Name}
                            </button>
                        ))}
                    </nav>
                )}
                        {listType === "Playlist" && (
                            <span className="list-art">
                                <PlaylistArt client={client} id={id} />
                            </span>
                        )}
                        {logo && (
                            <TitleLogo
                                client={client}
                                art={logo}
                                onShown={setLogoShown}
                            />
                        )}
                        {seriesContext &&
                            ["Episode", "Season"].includes(shown.Type) && (
                                <p
                                    className={
                                        logo && logoShown === logo.tag
                                            ? "sr-only"
                                            : "title-series"
                                    }
                                >
                                    {seriesContext}
                                </p>
                            )}
                        <h1
                            className={
                                [
                                    // The seasons' own row says which one this is.
                                    (logoNames ||
                                        (shown.Type === "Season" &&
                                            (view?.seasons.length ?? 0) > 1)) &&
                                        "sr-only",
                                    ["Episode", "Season"].includes(
                                        shown.Type,
                                    ) && "title-part",
                                ]
                                    .filter(Boolean)
                                    .join(" ") || undefined
                            }
                        >
                            {episodeTitle(shown)}
                        </h1>
                        {shown.Type === "Season" && target && (
                            <h2>
                                {[episodeMarker(target), episodeTitle(target)]
                                    .filter(Boolean)
                                    .join(" · ")}
                            </h2>
                        )}
                        <p className="catalog-metadata">
                            <Lengths>
                                {[
                                    shown.Type === "Episode"
                                        ? episodeMarker(shown)
                                        : undefined,
                                    shown.Type === "Person"
                                        ? personFacts(shown)
                                        : listType
                                          ? titleList.titles.length > 0 &&
                                            listCountLabel(
                                                titleList.titles,
                                                titleList.total,
                                            )
                                          : seriesYears(headerItem),
                                    listType === "Playlist" &&
                                        titleList.done &&
                                        listLengthLabel(
                                            titleList.titles.reduce(
                                                (n, t) =>
                                                    n + (t.RunTimeTicks ?? 0),
                                                0,
                                            ),
                                        ),
                                    shown.Type === "Series"
                                        ? seriesNetwork(shown)
                                        : undefined,
                                    listType !== "Playlist" &&
                                        (headerItem.OfficialRating ??
                                            shown.OfficialRating),
                                    typeof headerItem.CommunityRating ===
                                    "number"
                                        ? `★ ${headerItem.CommunityRating.toFixed(1)}`
                                        : undefined,
                                    !listType &&
                                        runtimeLabel(headerItem.RunTimeTicks),
                                    !listType && endsAt && endsAtLabel(endsAt),
                                ]
                                    .filter(Boolean)
                                    .join(" · ")}
                            </Lengths>
                        </p>
                        {missing(shown) && <p>{missingLabel(shown)}</p>}
                        {finished && (
                            // Visible twin of the app's polite "Finished" (PLAY-18 end).
                            <p className="catalog-finished">
                                <strong>Finished.</strong> You watched{" "}
                                {finished} to the end.
                            </p>
                        )}
                        {shown.Type !== "Person" && !isLibrary && (
                            <div
                                className="catalog-detail-actions"
                                onKeyDown={actionKey}
                            >
                                {listType && !empty && (
                                    <ListButtons
                                        client={client}
                                        parent={current}
                                        list={titleList}
                                        navigate={navigate}
                                        onError={notify}
                                        shuffle={
                                            listType === "BoxSet"
                                                ? () =>
                                                      startQueue(
                                                          client,
                                                          current,
                                                          navigate,
                                                          true,
                                                          "",
                                                          false,
                                                          {},
                                                      )
                                                : undefined
                                        }
                                    />
                                )}
                                {(playable(shown) || isContainer) && (
                                    <button
                                        ref={primaryRef}
                                        className="primary"
                                        data-focus="play"
                                        aria-label={
                                            ready
                                                ? (queuedActionName("play") ??
                                                  (remainingTime
                                                      ? primary
                                                      : undefined))
                                                : pendingName("play", "Play")
                                        }
                                        aria-describedby={
                                            ready && remainingTime
                                                ? "detail-primary-time-left"
                                                : undefined
                                        }
                                        data-autofocus
                                        {...slotState(!target && !loading)}
                                        disabled={!target && !loading}
                                        onClick={() => offer({ kind: "play" })}
                                    >
                                        {known && !queuedActionName("play") ? (
                                            <>
                                                <Icon name="play" />
                                                <span>{primary}</span>
                                                {remainingTime && (
                                                    <small id="detail-primary-time-left">
                                                        <Lengths>
                                                            {remainingTime}
                                                        </Lengths>
                                                    </small>
                                                )}
                                                {target &&
                                                    (target.UserData
                                                        ?.PlaybackPositionTicks ??
                                                        0) > 0 && (
                                                        <progress
                                                            aria-hidden="true"
                                                            max={1}
                                                            value={progress(
                                                                target,
                                                            )}
                                                        />
                                                    )}
                                            </>
                                        ) : (
                                            actionLabel("play", "Play")
                                        )}
                                    </button>
                                )}
                                {(playable(shown) || isContainer) &&
                                    (target?.UserData?.PlaybackPositionTicks ??
                                        0) > 0 &&
                                    !initial && (
                                        <button
                                            className="restart-button"
                                            data-focus="restart"
                                            aria-label={
                                                ready
                                                    ? queuedActionName(
                                                          "restart",
                                                      )
                                                    : pendingName(
                                                          "restart",
                                                          "Play from start",
                                                      )
                                            }
                                            {...slotState(false)}
                                            onClick={() =>
                                                offer({ kind: "restart" })
                                            }
                                        >
                                            {!queuedActionName("restart") && (
                                                <Icon name="restart" />
                                            )}
                                            {ready
                                                ? "Play from start"
                                                : actionLabel(
                                                      "restart",
                                                      "Play from start",
                                                  )}
                                        </button>
                                    )}
                                {(playable(shown) || isContainer) &&
                                    initial &&
                                    (target?.UserData?.PlaybackPositionTicks ??
                                        0) > 0 && (
                                        <button
                                            className="restart-button"
                                            data-focus="restart"
                                            aria-label={
                                                ready
                                                    ? queuedActionName(
                                                          "restart",
                                                      )
                                                    : pendingName(
                                                          "restart",
                                                          "Play from start",
                                                      )
                                            }
                                            {...slotState(!target && !loading)}
                                            disabled={!target && !loading}
                                            onClick={() =>
                                                offer({ kind: "restart" })
                                            }
                                        >
                                            {!queuedActionName("restart") && (
                                                <Icon name="restart" />
                                            )}
                                            {ready
                                                ? "Play from start"
                                                : actionLabel(
                                                      "restart",
                                                      "Play from start",
                                                  )}
                                        </button>
                                    )}
                                <button
                                    ref={favoriteRef}
                                    className="action-tile"
                                    data-focus="favorite"
                                    aria-label={
                                        ready
                                            ? (queuedActionName("favorite") ??
                                              (writing &&
                                              writePending.current?.kind ===
                                                  "favorite"
                                                  ? undefined
                                                  : acceptedFavorite
                                                    ? "Remove favorite"
                                                    : "Add favorite"))
                                            : pendingName(
                                                  "favorite",
                                                  "Favorite",
                                              )
                                    }
                                    aria-pressed={
                                        ready ? acceptedFavorite : undefined
                                    }
                                    {...slotState(false)}
                                    onClick={() =>
                                        offer({
                                            kind: "favorite",
                                            desired: !acceptedFavorite,
                                        })
                                    }
                                >
                                    <ActionFace
                                        icon={
                                            known && acceptedFavorite
                                                ? "heart"
                                                : "heart-outline"
                                        }
                                        busy={
                                            !!queuedActionName("favorite") ||
                                            (writing &&
                                                writePending.current?.kind ===
                                                    "favorite")
                                        }
                                    >
                                        {writing &&
                                        writePending.current?.kind ===
                                            "favorite" ? (
                                            <>
                                                Saving
                                                <span className="sr-only">
                                                    {" "}
                                                    favorite
                                                </span>
                                                …
                                            </>
                                        ) : (
                                            "Favorite"
                                        )}
                                    </ActionFace>
                                </button>
                                {playable(shown) && (
                                    <FindSubtitles
                                        face={{
                                            className: "action-tile",
                                            children: (
                                                <ActionFace icon="cc">
                                                    Subtitles
                                                </ActionFace>
                                            ),
                                        }}
                                        client={client}
                                        item={shown}
                                    />
                                )}
                                {slots.some((s) => s.target === "trailer") && (
                                    <button
                                        className="action-tile"
                                        data-focus="trailer"
                                        onClick={() =>
                                            document
                                                .querySelector<HTMLElement>(
                                                    "#title-trailers button,#title-trailers a",
                                                )
                                                ?.focus()
                                        }
                                    >
                                        <ActionFace icon="movies">
                                            Trailer
                                        </ActionFace>
                                    </button>
                                )}
                                {slots.some((s) => s.target === "shuffle") &&
                                    view && (
                                        <button
                                            className="action-tile"
                                            data-focus="series-shuffle"
                                            onClick={() => {
                                                const es =
                                                    view.episodes.filter(
                                                        playable,
                                                    );
                                                const ep =
                                                    es[
                                                        Math.floor(
                                                            Math.random() *
                                                                es.length,
                                                        )
                                                    ];
                                                navigate({
                                                    kind: "player",
                                                    item: ep,
                                                    start: 0,
                                                });
                                            }}
                                        >
                                            <ActionFace icon="shuffle">
                                                Shuffle
                                            </ActionFace>
                                        </button>
                                    )}
                                {!listType && <button
                                    className="action-tile watched-tile"
                                    data-focus="watched"
                                    aria-label={
                                        ready
                                            ? (queuedActionName("watched") ??
                                              (writing &&
                                              writePending.current?.kind ===
                                                  "watched"
                                                  ? undefined
                                                  : acceptedWatched
                                                    ? "Mark unwatched"
                                                    : "Mark watched"))
                                            : pendingName("watched", "Watched")
                                    }
                                    aria-pressed={
                                        ready ||
                                        (presentedCompletion.current &&
                                            typeof subject.UserData?.Played ===
                                                "boolean")
                                            ? acceptedWatched
                                            : undefined
                                    }
                                    {...slotState(!canMark)}
                                    disabled={!canMark}
                                    onClick={() =>
                                        offer({
                                            kind: "watched",
                                            desired: !acceptedWatched,
                                        })
                                    }
                                >
                                    <ActionFace
                                        icon={
                                            known && acceptedWatched
                                                ? "watched"
                                                : "watched-outline"
                                        }
                                        busy={
                                            !!queuedActionName("watched") ||
                                            (writing &&
                                                writePending.current?.kind ===
                                                    "watched")
                                        }
                                    >
                                        {writing &&
                                        writePending.current?.kind ===
                                            "watched" ? (
                                            <>
                                                Saving
                                                <span className="sr-only">
                                                    {" "}
                                                    watched
                                                </span>
                                                …
                                            </>
                                        ) : acceptedWatched ? (
                                            "Watched"
                                        ) : (
                                            "Mark watched"
                                        )}
                                    </ActionFace>
                                </button>}
                                {target && (
                                    <Devices
                                        id={target.Id}
                                        face={{
                                            className: "action-tile",
                                            children: (
                                                <ActionFace icon="cast">
                                                    Devices
                                                </ActionFace>
                                            ),
                                        }}
                                    />
                                )}
                                {view &&
                                    !missing(shown) &&
                                    [
                                        "Movie",
                                        "Episode",
                                        "Video",
                                        "Series",
                                        ...(empty ? [] : ["Season"]),
                                    ].includes(shown.Type) && (
                                        <TitleMenu
                                            key={shown.Id}
                                            client={client}
                                            item={current}
                                            changed={reread}
                                            season={
                                                shown.Type === "Season"
                                                    ? [
                                                          {
                                                              label: watched(
                                                                  current,
                                                              )
                                                                  ? "Mark season unwatched"
                                                                  : "Mark season watched",
                                                              run: () =>
                                                                  offer({
                                                                      kind: "watched",
                                                                      desired:
                                                                          !watched(
                                                                              current,
                                                                          ),
                                                                      on: id,
                                                                  }),
                                                          },
                                                          {
                                                              label: current
                                                                  .UserData
                                                                  ?.IsFavorite
                                                                  ? "Remove season from favorites"
                                                                  : "Add season to favorites",
                                                              run: () =>
                                                                  offer({
                                                                      kind: "favorite",
                                                                      desired:
                                                                          !current
                                                                              .UserData
                                                                              ?.IsFavorite,
                                                                      on: id,
                                                                  }),
                                                          },
                                                      ]
                                                    : undefined
                                            }
                                            source={
                                                shown.Type === "Season"
                                                    ? undefined
                                                    : (choice?.source ??
                                                      view.item
                                                          .MediaSources?.[0])
                                            }
                                            playAll={
                                                shown.Type === "Series" &&
                                                firstEpisode &&
                                                begun(target, firstEpisode)
                                                    ? () =>
                                                          navigate({
                                                              kind: "player",
                                                              item: firstEpisode,
                                                              start: 0,
                                                          })
                                                    : undefined
                                            }
                                        />
                                    )}
                                {listType === "Playlist" && !empty && (
                                    <ListOrder list={titleList} />
                                )}
                                {choice && (
                                    <div className="play-choice-row">
                                        <PlayChoiceLine choice={choice} />
                                    </div>
                                )}
                            </div>
                        )}
                        {empty && (
                            <p className="catalog-empty">
                                {isContainer
                                    ? "No episodes are available."
                                    : listType === "Playlist"
                                      ? "This playlist is empty."
                                      : "This collection is empty."}
                            </p>
                        )}
                        <div className="title-story" hidden={isLibrary}>
                            {tagline(shown) && (
                                <p className="title-tagline">
                                    {tagline(shown)}
                                </p>
                            )}
                            <Overview text={headerItem.Overview} />
                            {shown.Genres?.length &&
                            listType !== "Playlist" ? (
                                <p className="catalog-genres">
                                    {shown.Genres.join(" · ")}
                                </p>
                            ) : null}
                            {credits && (
                                <p className="title-credits">{credits}</p>
                            )}
                            {/* The line under Play says what plays; the codecs are in File details. */}
                            {facts.spoken && !choice && (
                                <p
                                    className="title-formats"
                                    role="img"
                                    aria-label={facts.spoken}
                                >
                                    {[
                                        ...facts.badges,
                                        facts.audio && facts.audio.text,
                                        facts.subtitle &&
                                            "Subtitles " + facts.subtitle.text,
                                    ]
                                        .filter(Boolean)
                                        .join(" · ")}
                                </p>
                            )}
                        </div>
                    </div>
                    {!isLibrary && !backdrop && art && (
                        <PrivateImage
                            className="catalog-detail-art"
                            client={client}
                            path={art}
                        />
                    )}
                </section>
                {writeError && (
                    <RetryNotice
                        announce={false}
                        error={`Change failed. ${writeError}`}
                        retry={() => {
                            const retry = lastWrite.current;
                            setWriteError("");
                            if (retry) offer(retry);
                        }}
                        busy={writing}
                        label="Retry saving"
                    />
                )}
                {view &&
                    shown.Overview !== view.item.Overview &&
                    view.item.Overview && (
                        <section>
                            <h2>More details</h2>
                            <p>{view.item.Overview}</p>
                        </section>
                    )}
                {view && shown.Type !== "Season" && view.seasons.length > 0 && (
                    <section aria-label="Seasons">
                        <h2>Seasons</h2>
                        <div className="catalog-season-chips">
                            {view.seasons.map((s) => (
                                <button
                                    key={s.Id}
                                    data-focus={`season:${s.Id}`}
                                    aria-pressed={
                                        ready
                                            ? (shown.Type === "Season"
                                                  ? id
                                                  : season) === s.Id
                                            : undefined
                                    }
                                    aria-disabled={!ready}
                                    onKeyDown={actionKey}
                                    aria-label={`Show episodes from ${s.Name}`}
                                    onClick={() => {
                                        if (!readyRef.current) return;
                                        if (shown.Type === "Season") {
                                            if (s.Id !== id)
                                                navigate({
                                                    kind: "detail",
                                                    id: s.Id,
                                                });
                                        } else setSeason(s.Id);
                                    }}
                                >
                                    {s.Name}
                                </button>
                            ))}
                        </div>
                    </section>
                )}
                {shown.Type === "Series" && season && (
                    <button
                        className="text-button"
                        data-focus="season-details"
                        onClick={() => navigate({ kind: "detail", id: season })}
                    >
                        Open{" "}
                        {view?.seasons.find((s) => s.Id === season)?.Name ??
                            "season"}
                    </button>
                )}
                {!!view?.episodes.length && (
                    <Cards
                        row={{
                            key: `episodes:${id}:${season ?? "all"}`,
                            title: (() => {
                                const chosen = view.seasons.find(
                                    (s) => s.Id === season,
                                )?.Name;
                                // On a season's own page its tabs say which.
                                return chosen && shown.Type !== "Season"
                                    ? `${chosen} episodes`
                                    : "Episodes";
                            })(),
                            items: episodes,
                        }}
                        captions={episodeCaptions(episodes)}
                        standsOn={shownEpisode?.Id}
                        onChanged={reread}
                        onCardFocus={
                            shown.Type === "Season"
                                ? (ep) => {
                                      if (playable(ep)) {
                                          seasonSelections.set(cacheKey, ep.Id);
                                          episodeRef.current = ep.Id;
                                          setEpisodeId(ep.Id);
                                      }
                                  }
                                : undefined
                        }
                        onSelect={(ep) => {
                            if (!ready || !playable(ep))
                                navigate({ kind: "detail", id: ep.Id });
                            else
                                navigate({
                                    kind: "player",
                                    item: ep,
                                    start:
                                        resumeStartMs(
                                            ep.UserData
                                                ?.PlaybackPositionTicks ?? 0,
                                        ) / 1000,
                                });
                        }}
                        client={client}
                        navigate={navigate}
                        onError={onError}
                    />
                )}
                {/* A season's own strip has it, and a show's Play already names it (CAT-06a). */}
                {shown.Type === "Series" &&
                    view?.next &&
                    seriesNextUp([view.next], target?.Id).length > 0 && (
                    <Cards
                        onChanged={reread}
                        onSelect={(ep) => {
                            if (ready && playable(ep))
                                navigate({
                                    kind: "player",
                                    item: ep,
                                    start:
                                        resumeStartMs(
                                            ep.UserData
                                                ?.PlaybackPositionTicks ?? 0,
                                        ) / 1000,
                                });
                            else navigate({ kind: "detail", id: ep.Id });
                        }}
                        row={{
                            key: `next:${id}`,
                            title: "Next up",
                            items: [view.next],
                        }}
                        captions={episodeCaptions([view.next])}
                        client={client}
                        navigate={navigate}
                        onError={onError}
                    />
                )}
                {shown.Type === "Season" && target && (
                    <button
                        className="text-button"
                        data-focus="episode-details"
                        onClick={() =>
                            navigate({ kind: "detail", id: target.Id })
                        }
                    >
                        Episode details
                    </button>
                )}
                {current && <ThemeMusic client={client} item={current} />}
                {view && (
                    <Chapters
                        client={client}
                        item={shown}
                        navigate={navigate}
                        onError={onError}
                        ready={ready}
                    />
                )}
                {listType === "Playlist" && !empty && (
                    <ListRows
                        client={client}
                        parent={current}
                        list={titleList}
                        navigate={navigate}
                        onError={notify}
                    />
                )}
                {listType === "BoxSet" && titleList.error && (
                    <RetryNotice
                        error={titleList.error}
                        retry={titleList.retry}
                    />
                )}
                {listType === "BoxSet" &&
                    collectionRows(titleList.titles).map((row) => {
                        const long = row.items.length > 20 && row.key !== "more";
                        return (
                            <Cards
                                key={row.key}
                                row={{
                                    key: `collection:${id}:${row.key}`,
                                    title: row.title,
                                    items: long
                                        ? row.items.slice(0, 20)
                                        : row.items,
                                }}
                                all={
                                    long
                                        ? {
                                              label: `All ${row.items.length}`,
                                              open: () =>
                                                  navigate({
                                                      kind: "detail",
                                                      id,
                                                      only: row.key,
                                                  }),
                                          }
                                        : undefined
                                }
                                client={client}
                                navigate={navigate}
                                onError={onError}
                            />
                        );
                    })}
                {containers.has(shown.Type) && !listType && (
                    <LibrarySections
                        client={client}
                        parent={current}
                        navigate={navigate}
                        onError={onError}
                        renderGrid={(genre) => (
                            <BrowseGrid
                                key={genre ?? "library"}
                                initialGenre={genre}
                                client={client}
                                parent={current}
                                navigate={navigate}
                                onError={onError}
                            />
                        )}
                    />
                )}
                {shown.Type === "Person" && (
                    <BrowseGrid
                        client={client}
                        parent={current}
                        navigate={navigate}
                        onError={onError}
                        person
                    />
                )}
                {!!shown.People?.length && (
                    <Cards
                        row={{
                            key: `people:${id}`,
                            title: "Cast and crew",
                            items: shown.People.map((person) => ({
                                Id: person.Id,
                                Name: person.Name,
                                Type: "Person",
                                Overview: person.Role ?? person.Type,
                                Role: credit(person) ?? undefined,
                                ImageTags: person.PrimaryImageTag
                                    ? { Primary: person.PrimaryImageTag }
                                    : undefined,
                            })),
                        }}
                        client={client}
                        navigate={navigate}
                        onError={onError}
                    />
                )}
                {view && (
                    <DiscoveryRows
                        onTrailers={setHasTrailer}
                        client={client}
                        item={shown}
                        navigate={navigate}
                        onError={onError}
                        ready={ready}
                    />
                )}
            </article>
        </div>
    );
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
async function startQueue(
    client: Jellyfin,
    parent: CatalogItem,
    navigate: Props["navigate"],
    shuffle: boolean,
    sort: string,
    descending: boolean,
    filters: LibraryFilters,
) {
    const scope = collectionPlayScope(parent.Type, parent.CollectionType);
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
    if (!items.length) return false;
    navigate({
        kind: "player",
        item: items[0],
        start: 0,
        queue: {
            ids: items.map((i) => i.Id),
            titles: items,
            index: 0,
            name: parent.Name,
        },
    });
    return true;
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
                setError("Nothing here can be played.");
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
                <span>{busy === "play" ? "Starting…" : "Play"}</span>
            </button>
            <button
                data-focus="queue-shuffle"
                aria-busy={busy === "shuffle" || undefined}
                onClick={() => void run("shuffle")}
            >
                <Icon name="shuffle" />
                <span>{busy === "shuffle" ? "Shuffling…" : "Shuffle"}</span>
            </button>
            {error && (
                <p role="alert" className="catalog-queue-error">
                    {error}
                </p>
            )}
        </div>
    );
}
function BrowseGrid({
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
        exact = state.total !== undefined || state.done;
    return (
        <section
            className={
                look === "list"
                    ? "catalog-browser catalog-list"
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
                                aria-label="Sort by"
                                title="Sort by"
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
                                className="tool-button"
                                data-focus="library-direction"
                                aria-label={`Sort ${descending ? "descending" : "ascending"}. Change direction`}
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
                                title="Filters"
                                aria-label={
                                    filtered
                                        ? `Filters, ${keys.length} on`
                                        : "Filters"
                                }
                                onClick={() => setFiltering(true)}
                            >
                                <Icon name="filter" />
                                {filtered && <span>{keys.length}</span>}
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
            {filtered && (
                <ul
                    className="catalog-filter-chips"
                    aria-label="Active filters"
                >
                    {keys.map((k) => {
                        const label = constraintLabel(filters, k);
                        return (
                            <li key={k}>
                                <button
                                    data-focus={`filter-chip:${k}`}
                                    aria-label={`Remove ${label}`}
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
                            Clear filters
                        </button>
                    </li>
                </ul>
            )}
            {railShown &&
                available &&
                showLetterRail(sort, available, names?.sortNames.length) && (
                    <nav
                        className="catalog-letter-rail"
                        aria-label="Jump to letter"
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
                                            ? "Jump to titles starting with a number or symbol"
                                            : `Jump to ${l}`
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
            {!person && state.items.length > 0 && (
                <Cards
                    row={{
                        key: `grid:${parent.Id}`,
                        title: person
                            ? "Movies and shows"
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
            {busy && (
                <p role="status">
                    Loading {state.items.length ? "more titles" : "titles"}…
                </p>
            )}
            {!busy && !error && state.done && !state.items.length && (
                <div className="catalog-empty">
                    {filtered ? (
                        <>
                            <p>{filteredEmptyLabel(parent.CollectionType)}</p>
                            <button
                                data-autofocus
                                onClick={() => updateFilters({})}
                            >
                                Clear filters
                            </button>
                        </>
                    ) : (
                        <>
                            <p>
                                {person
                                    ? "No linked movies or shows are available."
                                    : parent.Type === "CollectionFolder" ||
                                        parent.Type === "UserView"
                                      ? "This library is empty."
                                      : `This ${libraryLabel(parent).toLowerCase()} is empty.`}
                            </p>
                            <button onClick={() => void load(true)}>
                                Refresh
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
                        Load more titles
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

type SearchState = {
    query: string;
    showingFor?: string;
    rows: Row[];
    errors: string[];
};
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
async function nameLibraries(client: Jellyfin, rows: Row[]) {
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
    await Promise.all(
        same.map(async (item) => {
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
                "The search query could not be restored after reload. Search still works.",
            );
        }
    }, [key, text]);
    useEffect(() => {
        try {
            setRecents(readSearches(key));
        } catch {
            setStorageError(
                "Recent searches could not be loaded. Search still works.",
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
                "Recent searches could not be saved. Search still works.",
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
        async function searchAll(term: string) {
            const results = await Promise.allSettled(
                allKinds.map(async (kind) => {
                    const request = searchRequest(kind.kind, term);
                    const path = request.path + "?" + query(request.query);
                    return {
                        key: `search:${kind.kind}`,
                        title: kind.title,
                        items: unique(
                            (await catalog<ItemPage>(client, path)).Items ?? [],
                        ).slice(0, 24),
                    };
                }),
            );
            if (!current()) return;
            const errors: string[] = [],
                rows: Row[] = [];
            results.forEach((result, index) => {
                if (result.status === "fulfilled") {
                    if (result.value.items.length) rows.push(result.value);
                } else {
                    errors.push(
                        `${allKinds[index].title}: ${errorText(result.reason)}`,
                    );
                    notifyExpired(client, result.reason, onError);
                }
            });
            const order = searchGroupOrder(
                term,
                rows.map((r) => ({
                    type: allKinds.find((k) => "search:" + k.kind === r.key)!
                        .type,
                    names: r.items.map((i) => i.Name),
                })),
            );
            rows.sort(
                (a, b) =>
                    order.indexOf(
                        allKinds.find((k) => "search:" + k.kind === a.key)!
                            .type,
                    ) -
                    order.indexOf(
                        allKinds.find((k) => "search:" + k.kind === b.key)!
                            .type,
                    ),
            );
            return { rows, errors };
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
                    const retry = await searchAll(meant);
                    if (!current()) return;
                    if (retry?.rows.length) {
                        answer = retry;
                        showingFor = meant;
                    }
                }
            }
            await nameLibraries(client, answer.rows);
            if (!current()) return;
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
    const found = data?.query === queryText ? data.rows : [],
        kinds = found.map((row) => row.key.slice("search:".length)),
        types = searchTypes(kinds),
        shown = narrowedType(kinds, type),
        rows = found.filter((_, i) =>
            narrowedSearch(kinds, type).includes(kinds[i]),
        );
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
    return (
        <div className="catalog-page catalog-search" ref={ref}>
            <h1>Search</h1>
            <form
                role="search"
                onSubmit={(event) => {
                    event.preventDefault();
                    if (data?.query === queryText && !busy) {
                        saveRecent(data.showingFor ?? text);
                        document
                            .querySelector<HTMLElement>(
                                ".catalog-search .catalog-card",
                            )
                            ?.focus();
                    } else if (queryText.length >= 2) {
                        pendingSubmit.current = queryText;
                    }
                }}
            >
                <label htmlFor="catalog-search-field" className="sr-only">
                    Search movies, shows, episodes, collections and people
                </label>
                <div className="catalog-search-entry">
                    <Icon name="search" />
                    <input
                        ref={field}
                        id="catalog-search-field"
                        data-focus="search-field"
                        data-autofocus
                        type="search"
                        placeholder="Search your library"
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
                            aria-label="Clear"
                            title="Clear"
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
            {!!types.length && (
                <div className="search-types" role="group" aria-label="Show">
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
                            {entry}
                        </button>
                    ))}
                </div>
            )}
            {queryText.length < 2 ? (
                <>
                    {/* The empty box already says what it is for. */}
                    {!!queryText && (
                        <p className="catalog-empty">
                            Enter at least 2 characters.
                        </p>
                    )}
                    {!!recents.length && (
                        <section
                            className="catalog-recent"
                            aria-label="Recent searches"
                        >
                            <div className="recent-heading">
                                <h2>Recent searches</h2>
                                <button
                                    className="recent-clear"
                                    aria-label="Clear recent searches"
                                    onClick={() => {
                                        try {
                                            clearSearches(key);
                                            setRecents([]);
                                            setStorageError("");
                                            holdField();
                                        } catch {
                                            setStorageError(
                                                "Recent searches could not be cleared. Try again.",
                                            );
                                        }
                                    }}
                                >
                                    Clear
                                </button>
                            </div>
                            <div className="catalog-season-chips">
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
                    {busy && <p role="status">Searching…</p>}
                    {data?.query === queryText && data.showingFor && (
                        <p role="status">
                            No results for “{queryText}”. Showing “
                            {data.showingFor}”.
                        </p>
                    )}
                    {data?.query === queryText &&
                        rows.map((row) => (
                            <Cards
                                key={row.key}
                                row={row}
                                client={client}
                                navigate={navigate}
                                onError={onError}
                                onOpen={() =>
                                    saveRecent(data.showingFor ?? text)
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
                                No results for “{queryText}”. Try another title
                                or person.
                            </p>
                        )}
                    {data?.query === queryText && !!data.errors.length && (
                        <RetryNotice
                            error={`${data.errors.length === allKinds.length ? "Search could not finish." : "Some search groups could not load."} ${data.errors.join(" ")}`}
                            retry={() => setAttempt((value) => value + 1)}
                            busy={busy}
                        />
                    )}
                </>
            )}
        </div>
    );
}
