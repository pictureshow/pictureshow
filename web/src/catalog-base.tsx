/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
import { useEffect, useLayoutEffect, useRef, useState } from "react";
import {
    Jellyfin,
    ClientError,
    encode,
    fetchPicture,
    resumeLabel,
    tr,
    trIn,
    trn,
    type Item,
} from "@pictureshow/core";
import { artworkWithheld } from "@pictureshow/core/parity";
import { missing } from "../core/src/discovery";
import { type FamilyItem } from "../core/src/detail-family";
import { emptyContainer } from "../core/src/catalog-presentation";
import { subscribeCompletion } from "./completion-intents";
import { PLACED } from "./page-focus";
export function useCompletionPresentation(client: Jellyfin) {
    const [, changed] = useState(0);
    useEffect(
        () => subscribeCompletion(client, () => changed((value) => value + 1)),
        [client],
    );
}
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
          /** PLAY-62: from the viewer's own place, asked for as the player opens; `start` is what the page knows. */
          resume?: boolean;
          queue?: PlayQueue;
      };
/** What a Play or Shuffle goes on to (BROWSE-06). */
export type PlayQueue = {
    ids: string[];
    index: number;
    /** The long list these titles begin, while the rest is read (playing-list.ts). */
    list?: string;
    titles: Item[];
    name: string;
    /** The page's row of each title, when a row started it: Back stands on the one reached. */
    keys?: string[];
};
export type CatalogItem = FamilyItem & {
    ImageBlurHashes?: Record<string, Record<string, string>>;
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
    MediaSourceCount?: number;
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
export type ItemPage = { Items: CatalogItem[]; TotalRecordCount?: number };
export type Props = {
    client: Jellyfin;
    navigate: (route: CatalogDestination) => void;
    onError: (error: unknown) => void;
};
export const CARD_FIELDS =
    "Overview,Genres,PrimaryImageAspectRatio,ChildCount,RecursiveItemCount,MediaSourceCount";
export const SEARCH_FIELDS =
    "PrimaryImageAspectRatio,ProductionYear,Overview,Genres,ChildCount,RecursiveItemCount,MediaSourceCount";
export const containers = new Set([
    "CollectionFolder",
    "UserView",
    "Folder",
    "PhotoAlbum",
    "BoxSet",
    "Playlist",
]);
export const playable = (item: Item) =>
    ["Movie", "Episode", "Video"].includes(item.Type) && !missing(item);
export const accountKey = (client: Jellyfin) =>
    `${client.server.id}:${client.account!.user.Id}`;
export const reportFailureText = () =>
    tr(
        "Playback progress could not be saved. Retry saving progress to continue.",
    );
export const errorText = (error: unknown) =>
    error instanceof Error
        ? error.message
        : tr("The server could not complete the request. Try again.");
export const userPath = (client: Jellyfin, path: string) =>
    path +
    (path.includes("?") ? "&" : "?") +
    "userId=" +
    encode(client.account!.user.Id);
export const query = (
    values: Record<string, string | number | boolean | undefined>,
) =>
    new URLSearchParams(
        Object.entries(values)
            .filter(([, v]) => v !== undefined)
            .map(([k, v]) => [k, String(v)]),
    ).toString();
export function catalog<T>(client: Jellyfin, path: string) {
    return client.catalog<T>(path);
}
export function notifyExpired(
    client: Jellyfin,
    error: unknown,
    onError: Props["onError"],
) {
    if (error instanceof ClientError && error.kind === "EXPIRED")
        onError(error);
}
export function unique(items: CatalogItem[]) {
    return [...new Map(items.map((item) => [item.Id, item])).values()];
}
export const isLibraryView = (item: Item) =>
    ["CollectionFolder", "UserView"].includes(item.Type);
export const isLiveTvView = (item: Item) =>
    isLibraryView(item) && item.CollectionType === "livetv";
export function libraryLabel(item: Item) {
    if (["CollectionFolder", "UserView"].includes(item.Type)) {
        switch (item.CollectionType ?? "") {
            case "movies":
                return tr("Movies");
            case "tvshows":
                // For translators: series on television, a heading over them.
                return tr("Shows");
            case "boxsets":
                return tr("Collections");
            case "playlists":
                return tr("Playlists");
            case "homevideos":
                return tr("Videos");
            case "livetv":
                return tr("Live TV");
            default:
                return tr("Library");
        }
    }
    switch (item.Type) {
        case "BoxSet":
            return tr("Collection");
        case "Folder":
        case "PhotoAlbum":
            return tr("Folder");
        case "Playlist":
            return tr("Playlist");
        case "Series":
            // For translators: what one title is: a single show, not a list of them.
            return trIn("one title", "Series");
        case "Season":
            return tr("Season");
        case "Movie":
            return tr("Movie");
        case "Episode":
            return tr("Episode");
        case "Video":
            return tr("Video");
        case "Person":
            return tr("Person");
        default:
            return tr("Title");
    }
}
export function isEmptyContainer(item: CatalogItem) {
    return emptyContainer(item);
}
export function watched(item: CatalogItem) {
    return !isEmptyContainer(item) && item.UserData?.Played === true;
}
export function itemState(item: CatalogItem, includeResume = true) {
    const parts: string[] = [];
    if (watched(item)) parts.push(tr("Watched"));
    if (item.UserData?.IsFavorite) parts.push(trIn("title", "Favorite"));
    if (includeResume && (item.UserData?.PlaybackPositionTicks ?? 0) > 0)
        parts.push(resumeLabel(item.UserData!.PlaybackPositionTicks!));
    const unplayed = item.UserData?.UnplayedItemCount;
    if (unplayed !== undefined && !playable(item) && unplayed > 0)
        parts.push(trn(unplayed, "{n} unplayed", "{n} unplayed"));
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
            fetchPicture(client.account!, path, {
                signal: controller.signal,
            })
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
export const viewPositions = new Map<
    string,
    { y: number; shelves: Record<string, number> }
>();
/** The first page after the app is loaded is the one a reload left. */
let firstPage = true;
export function useScrollMemory(key: string, ready: boolean) {
    const root = useRef<HTMLDivElement>(null),
        restored = useRef(false),
        // Where the viewer stood, while the page is still too short to stand there again.
        waiting = useRef<number>(undefined);
    const storageKey = `pictureshow.catalog-scroll:${key}`;
    useLayoutEffect(() => {
        if (!ready || restored.current) return;
        restored.current = true;
        const reloaded = firstPage;
        firstPage = false;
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
        const { y } = previous,
            node = document.documentElement;
        window.scrollTo(0, y);
        if (!reloaded || y <= 0) return;
        window.dispatchEvent(new Event(PLACED));
        if (window.scrollY >= y - 2) return;
        // After a reload the rows come in one after the other: go on down as the page grows, until the viewer moves.
        waiting.current = y;
        const grown = new ResizeObserver(() => {
                window.scrollTo(0, y);
                if (window.scrollY >= y - 2) end();
            }),
            moves = ["wheel", "touchstart", "pointerdown", "keydown"],
            end = () => {
                waiting.current = undefined;
                grown.disconnect();
                clearTimeout(late);
                for (const move of moves)
                    window.removeEventListener(move, end, true);
            },
            late = setTimeout(end, 10_000);
        grown.observe(root.current ?? node);
        for (const move of moves) window.addEventListener(move, end, true);
        return end;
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
            const value = { y: waiting.current ?? window.scrollY, shelves };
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
export function RetryNotice({
    error,
    retry,
    busy = false,
    label,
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
                {busy ? tr("Retrying…") : (label ?? tr("Retry"))}
            </button>
        </div>
    );
}
