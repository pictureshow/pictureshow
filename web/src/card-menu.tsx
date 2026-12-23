/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
// CAT-40: the short menu of a title's card. One for the whole app, beside the pages: what it
// changes may take its own card, or the whole row, off the page behind it.
import React, { useEffect, useRef, useState } from "react";
import { flushSync } from "react-dom";
import {
    ClientError,
    encode,
    resumeStartMs,
    type Jellyfin,
} from "@pictureshow/core";
import type { CatalogDestination, CatalogItem } from "./catalog";
import { emptyContainer } from "../core/src/catalog-presentation";
import { episodeTitle } from "../core/src/detail-family";
import { missing } from "../core/src/discovery";
import { recordPlayedChoice } from "./completion-intents";
import { invalidateCatalogAccount } from "./detail-reads";
import { Sheet } from "./sheet";
import {
    putBackInWatching,
    removedNote,
    takeOutOfWatching,
    watchingChanged,
} from "./watching";

type Request = {
    item: CatalogItem;
    /** Its card stands in Continue watching, so it can be taken out of there. */
    inWatching: boolean;
    card: HTMLElement;
    /** The page behind takes the title as it is now, once the menu is gone. */
    changed: (item: CatalogItem) => void;
    /** What Play does where a card's place in its list matters. */
    play?: () => void;
};
let show: ((request: Request) => void) | undefined;
export const openCardMenu = (request: Request) => show?.(request);
export const hasCardMenu = (item: CatalogItem) =>
    ["Movie", "Episode", "Video", "Series", "Season"].includes(item.Type);

/** A right click, the menu key and a held finger all ask for a card's menu. */
export function useCardHold() {
    const press = useRef<{ x: number; y: number; timer: number }>(undefined),
        opened = useRef(0);
    const lift = () => {
        clearTimeout(press.current?.timer);
        press.current = undefined;
    };
    useEffect(() => lift, []);
    return {
        hold: (open: (card: HTMLElement) => void) => ({
            onContextMenu(e: React.MouseEvent<HTMLElement>) {
                e.preventDefault();
                lift();
                open(e.currentTarget);
            },
            // The menu key, and Shift+F10 where the system makes no menu press of it (a Mac).
            onKeyDownCapture(e: React.KeyboardEvent<HTMLElement>) {
                if (e.key !== "ContextMenu" && !(e.shiftKey && e.key === "F10"))
                    return;
                e.preventDefault();
                if (!e.repeat) open(e.currentTarget);
            },
            // Safari on a phone tells a page nothing of a long press.
            onPointerDown(e: React.PointerEvent<HTMLElement>) {
                lift();
                if (e.pointerType !== "touch") return;
                const card = e.currentTarget;
                press.current = {
                    x: e.clientX,
                    y: e.clientY,
                    timer: window.setTimeout(() => {
                        opened.current = Date.now();
                        open(card);
                    }, 500),
                };
            },
            onPointerMove(e: React.PointerEvent<HTMLElement>) {
                const at = press.current;
                if (at && Math.hypot(e.clientX - at.x, e.clientY - at.y) > 10)
                    lift();
            },
            onPointerUp: lift,
            onPointerCancel: lift,
        }),
        /** The finger that held the card lifts: that click isn't a press of its own. */
        held() {
            const own = Date.now() - opened.current < 1500;
            opened.current = 0;
            return own;
        },
    };
}

export function CardMenuHost({
    client,
    navigate,
    page,
}: {
    client: Jellyfin;
    navigate: (route: CatalogDestination) => void;
    /** The page showing; another one closes the menu. */
    page: unknown;
}) {
    const [request, setRequest] = useState<Request & { key: number }>(),
        count = useRef(0);
    useEffect(() => {
        show = (next) => setRequest({ ...next, key: ++count.current });
        return () => {
            show = undefined;
        };
    }, []);
    useEffect(() => setRequest(undefined), [page, client]);
    // Letting go of the menu key asks for a menu again, now of the open one.
    useEffect(() => {
        if (!request) return;
        const none = (e: Event) => {
            if ((e.target as Element).closest?.("dialog")) e.preventDefault();
        };
        document.addEventListener("contextmenu", none, true);
        return () => document.removeEventListener("contextmenu", none, true);
    }, [request]);
    return request ? (
        <CardMenu
            key={request.key}
            client={client}
            request={request}
            navigate={navigate}
            gone={() => setRequest(undefined)}
        />
    ) : null;
}

function CardMenu({
    client,
    request,
    navigate,
    gone,
}: {
    client: Jellyfin;
    request: Request;
    navigate: (route: CatalogDestination) => void;
    gone: () => void;
}) {
    const [item, setItem] = useState(request.item),
        [note, setNote] = useState(""),
        [out, setOut] = useState(false);
    const busy = useRef(false),
        dirty = useRef(false),
        moved = useRef(false);
    const container = ["Series", "Season"].includes(item.Type),
        absent = missing(item) || emptyContainer(item);
    function close() {
        const { card } = request,
            list = card.closest("[data-shelf]"),
            cards = () => [
                ...(list?.querySelectorAll<HTMLElement>(".catalog-card") ?? []),
            ],
            at = cards().indexOf(card);
        flushSync(gone);
        card.focus({ preventScroll: true });
        if (dirty.current) request.changed(item);
        if (moved.current) watchingChanged(client, item, out);
        // Its card may have left the row: the next one takes its place, also for the keys.
        requestAnimationFrame(() => {
            if (card.isConnected || document.activeElement !== document.body)
                return;
            const left = cards();
            (left[Math.min(at, left.length - 1)] ??
                document.querySelector<HTMLElement>(
                    "#main :is(.catalog-card, .title-row)",
                ))?.focus({ preventScroll: true });
        });
    }
    const start = (title: CatalogItem) => {
        close();
        if (request.play) request.play();
        else
            navigate({
                kind: "player",
                item: title,
                start:
                    resumeStartMs(title.UserData?.PlaybackPositionTicks ?? 0) /
                    1000,
            });
    };
    /** One change at a time: a second press while the server answers would undo the first. */
    async function task(run: () => Promise<void>) {
        if (busy.current) return;
        busy.current = true;
        setNote("");
        try {
            await run();
        } catch (e) {
            setNote(
                e instanceof ClientError && e.status === 403
                    ? "Your account can't change this on the server."
                    : e instanceof Error
                      ? e.message
                      : "The server didn't answer. Try again.",
            );
        } finally {
            busy.current = false;
        }
    }
    const mark = (kind: "UserPlayedItems" | "UserFavoriteItems", on: boolean) =>
        void task(async () => {
            if (kind === "UserPlayedItems") recordPlayedChoice(client, item.Id);
            const state = await client.request<CatalogItem["UserData"]>(
                `${kind}/${encode(item.Id)}?userId=${encode(client.account!.user.Id)}`,
                undefined,
                on ? "POST" : "DELETE",
            );
            invalidateCatalogAccount(client);
            dirty.current = true;
            setItem((i) => ({ ...i, UserData: { ...i.UserData, ...state } }));
        });
    async function playShow() {
        type Page = { Items: CatalogItem[] };
        const read = (path: string, values: Record<string, string>) =>
            client
                .catalog<Page>(path + "?" + new URLSearchParams(values))
                .then((p) => p.Items.filter((i) => !missing(i)));
        const next = await read("Shows/NextUp", {
            seriesId: item.Id,
            limit: "1",
        }).catch(() => []);
        const all = next.length
            ? next
            : await read("Items", {
                  parentId: item.Id,
                  includeItemTypes: "Episode",
                  recursive: "true",
                  sortBy: "ParentIndexNumber,IndexNumber",
                  limit: "100",
              });
        const first =
            all.find((e) => (e.ParentIndexNumber ?? 0) > 0) ?? all[0];
        if (first) start(next[0] ?? first);
        else setNote("There are no episodes to play.");
    }
    const row = (label: string, onClick: () => void, first = false) => (
        <button
            className="ps-choice"
            data-first={first || undefined}
            onClick={onClick}
        >
            {label}
        </button>
    );
    const plays = item.Type !== "Season" && !absent,
        watched = item.UserData?.Played === true && !emptyContainer(item),
        favorite = !!item.UserData?.IsFavorite;
    return (
        <Sheet title={episodeTitle(item)} close={close}>
            {plays &&
                row(
                    (item.UserData?.PlaybackPositionTicks ?? 0) > 0 &&
                        !container
                        ? "Resume"
                        : "Play",
                    () =>
                        item.Type === "Series"
                            ? void task(playShow)
                            : start(item),
                    true,
                )}
            {row(
                "Open",
                () => {
                    close();
                    navigate({ kind: "detail", id: item.Id });
                },
                !plays,
            )}
            {!absent &&
                row(watched ? "Mark unwatched" : "Mark watched", () =>
                    mark("UserPlayedItems", !watched),
                )}
            {row(favorite ? "Remove from favorites" : "Add to favorites", () =>
                mark("UserFavoriteItems", !favorite),
            )}
            {request.inWatching &&
                row(
                    out
                        ? "Put back in Continue watching"
                        : "Remove from Continue watching",
                    () =>
                        void task(async () => {
                            const after = out
                                ? await putBackInWatching(client, item)
                                : await takeOutOfWatching(client, item);
                            moved.current = true;
                            setItem(after);
                            setOut(!out);
                            if (!out) setNote(removedNote(item));
                        }),
                )}
            {note && <p role="status">{note}</p>}
        </Sheet>
    );
}
