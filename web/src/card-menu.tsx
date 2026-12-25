/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
// CAT-40: the short menu of a title's card. One for the whole app, beside the pages: what it
// changes may take its own card, or the whole row, off the page behind it.
import React, { useEffect, useRef, useState } from "react";
import { flushSync } from "react-dom";
import { ClientError, encode, tr, type Jellyfin } from "@pictureshow/core";
import type { CatalogDestination, CatalogItem } from "./catalog";
import { emptyContainer } from "../core/src/catalog-presentation";
import { episodeTitle } from "../core/src/detail-family";
import { missing } from "../core/src/discovery";
import { recordPlayedChoice } from "./completion-intents";
import { invalidateCatalogAccount } from "./detail-reads";
import { forgetStop, resumeRoute, stopsAnswered } from "./last-stop";
import { playTitle } from "./play-title";
import { Sheet } from "./sheet";
import { WholeShow } from "./whole-show";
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
        [asking, setAsking] = useState(false),
        [out, setOut] = useState(false);
    const busy = useRef(false),
        dirty = useRef(false),
        moved = useRef(false),
        shut = useRef(false);
    const container = ["Series", "Season"].includes(item.Type),
        absent = missing(item) || emptyContainer(item);
    function close() {
        const { card } = request,
            list = card.closest("[data-shelf]"),
            cards = () => [
                ...(list?.querySelectorAll<HTMLElement>(".catalog-card") ?? []),
            ],
            at = cards().indexOf(card);
        shut.current = true;
        flushSync(gone);
        card.focus({ preventScroll: true });
        if (dirty.current) request.changed(item);
        if (moved.current) watchingChanged(client, item, out);
        // Its card may have left the row: the next one takes its place, also for the keys.
        requestAnimationFrame(() => {
            if (card.isConnected || document.activeElement !== document.body)
                return;
            const left = cards();
            (
                left[Math.min(at, left.length - 1)] ??
                document.querySelector<HTMLElement>(
                    "#main :is(.catalog-card, .title-row)",
                )
            )?.focus({ preventScroll: true });
        });
    }
    const start = (title: CatalogItem) => {
        close();
        if (request.play) request.play();
        else navigate(resumeRoute(client, title));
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
                    ? tr("Your account can't change this on the server.")
                    : e instanceof Error
                      ? e.message
                      : tr("The server didn't answer. Try again."),
            );
        } finally {
            busy.current = false;
        }
    }
    const mark = (kind: "UserPlayedItems" | "UserFavoriteItems", on: boolean) =>
        void task(async () => {
            if (kind === "UserPlayedItems") {
                recordPlayedChoice(client, item.Id);
                // A stop still on its way would undo the mark.
                await stopsAnswered(client, item.Id);
            }
            // OFF-08: when it was marked, so another device can tell which is newer.
            const at =
                on && kind === "UserPlayedItems"
                    ? `&datePlayed=${encode(new Date().toISOString())}`
                    : "";
            const state = await client.request<CatalogItem["UserData"]>(
                `${kind}/${encode(item.Id)}?userId=${encode(client.account!.user.Id)}${at}`,
                undefined,
                on ? "POST" : "DELETE",
            );
            if (kind === "UserPlayedItems") forgetStop(client, item.Id);
            invalidateCatalogAccount(client);
            dirty.current = true;
            setItem((i) => ({ ...i, UserData: { ...i.UserData, ...state } }));
        });
    /** A show goes on where it was left. */
    async function playShow() {
        if (
            !(await playTitle(client, item, (route) => {
                // Closed meanwhile: the viewer thought better of it.
                if (shut.current) return;
                close();
                navigate(route);
            }))
        )
            setNote(tr("There are no episodes to play."));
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
    if (asking)
        return (
            <WholeShow
                show={item}
                watched={!watched}
                close={() => setAsking(false)}
                sure={() => mark("UserPlayedItems", !watched)}
            />
        );
    return (
        <Sheet title={episodeTitle(item)} close={close}>
            {plays &&
                row(
                    (item.UserData?.PlaybackPositionTicks ?? 0) > 0 &&
                        !container
                        ? // For translators: a button that goes on with a film or episode where the viewer stopped.
                          tr("Resume")
                        : // For translators: the button that starts a film or episode.
                          tr("Play"),
                    () =>
                        item.Type === "Series"
                            ? void task(playShow)
                            : start(item),
                    true,
                )}
            {row(
                // For translators: a button: open the page of this title.
                tr("Open"),
                () => {
                    close();
                    navigate({ kind: "detail", id: item.Id });
                },
                !plays,
            )}
            {!absent &&
                row(
                    watched ? tr("Mark unwatched") : tr("Mark watched"),
                    () =>
                        item.Type === "Series"
                            ? setAsking(true)
                            : mark("UserPlayedItems", !watched),
                )}
            {row(
                favorite
                    ? tr("Remove from favorites")
                    : tr("Add to favorites"),
                () => mark("UserFavoriteItems", !favorite),
            )}
            {request.inWatching &&
                row(
                    out
                        ? tr("Put back in Continue watching")
                        : tr("Remove from Continue watching"),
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
