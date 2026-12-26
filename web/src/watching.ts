/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
// HOME-32: taking a started title out of Continue watching, and putting it back.
import {
    ClientError,
    encode,
    tr,
    type Item,
    type Jellyfin,
} from "@pictureshow/core";
import { watchedSince, watchingRemoval, type HomeItem } from "../core/src/home";
import { accountKey } from "./accounts";
import { invalidateCatalogAccount } from "./detail-reads";
import { changeHomePreferences } from "./home-store";
import { forgetStop, stopsAnswered } from "./last-stop";

/** What each title was when this viewer took it out; gone when the page is reloaded. */
const takenOut = new Map<string, HomeItem>();
const keyOf = (client: Jellyfin, id: string) =>
    accountKey(client.account!) + ":" + id;
export const canPutBack = (client: Jellyfin, id: string) =>
    takenOut.has(keyOf(client, id));

export const WATCHING_CHANGED = "pictureshow-watching-changed";
export type WatchingChange = {
    client: Jellyfin;
    item: HomeItem;
    out: boolean;
};
/** For what pages keep to come back to; a page on screen listens for itself. */
export const onWatchingChanged = (listen: (change: WatchingChange) => void) =>
    globalThis.window?.addEventListener(WATCHING_CHANGED, (event) =>
        listen((event as CustomEvent<WatchingChange>).detail),
    );
/** Home and a library drop the card, or show it again, and then read themselves again. */
export function watchingChanged(
    client: Jellyfin,
    item: HomeItem,
    out: boolean,
) {
    window.dispatchEvent(
        new CustomEvent<WatchingChange>(WATCHING_CHANGED, {
            detail: { client, item, out },
        }),
    );
}
/** The place and nothing else: watched, the play count and the favorite stay as they are. */
const savePlace = (client: Jellyfin, id: string, ticks: number) =>
    client.request<Item["UserData"]>(
        `UserItems/${encode(id)}/UserData?userId=${encode(client.account!.user.Id)}`,
        { PlaybackPositionTicks: ticks },
        "POST",
    );
const showOf = (item: Item) =>
    item.Type === "Episode" ? item.SeriesId?.trim() || undefined : undefined;

export async function takeOutOfWatching<T extends HomeItem>(
    client: Jellyfin,
    item: T,
): Promise<T> {
    await stopsAnswered(client, item.Id);
    // The card's copy can be old: what is put back must be the place the server had.
    const before = (await client.detail(item.Id)) as HomeItem,
        show = showOf(item);
    let newest: string | undefined;
    if (show) {
        const { Items } = await client.catalog<{ Items: HomeItem[] }>(
            "Items?" +
                new URLSearchParams({
                    parentId: show,
                    includeItemTypes: "Episode",
                    recursive: "true",
                    sortBy: "DatePlayed",
                    sortOrder: "Descending",
                    limit: "1",
                    fields: "",
                }),
        );
        newest = Items[0]?.UserData?.LastPlayedDate ?? "";
    }
    const removal = watchingRemoval(before, newest);
    // The show first: with only the place forgotten, its next episode would stand where this one was.
    if (removal.seriesId) {
        const id = removal.seriesId;
        const kept = await changeHomePreferences(client, (p) => ({
            ...p,
            putAway: { ...p.putAway, [id]: removal.lastWatched ?? "" },
        }));
        if (!Object.hasOwn(kept.putAway, id))
            throw new ClientError(
                "SERVER",
                tr("Couldn’t remove it. Try again."),
            );
    }
    let after = before.UserData;
    if (removal.positionTicks !== undefined)
        try {
            after = {
                ...after,
                PlaybackPositionTicks: 0,
                PlayedPercentage: undefined,
                ...(await savePlace(client, item.Id, removal.positionTicks)),
            };
        } catch (error) {
            if (removal.seriesId) await bringBack(client, removal.seriesId);
            throw error;
        }
    forgetStop(client, item.Id);
    takenOut.set(keyOf(client, item.Id), before);
    invalidateCatalogAccount(client);
    return { ...item, UserData: after };
}
const bringBack = (client: Jellyfin, show: string) =>
    changeHomePreferences(client, (p) => {
        const { [show]: _, ...putAway } = p.putAway;
        return { ...p, putAway };
    });

/** A title with a newer place, or finished since, here or on another device, stays as it is now. */
export async function putBackInWatching<T extends HomeItem>(
    client: Jellyfin,
    item: T,
): Promise<T> {
    const before = takenOut.get(keyOf(client, item.Id));
    if (!before) return item;
    const now = ((await client.detail(item.Id)) as HomeItem).UserData,
        place = before.UserData?.PlaybackPositionTicks ?? 0;
    let after = now;
    if (
        place > 0 &&
        (now?.PlaybackPositionTicks ?? 0) <= 0 &&
        !watchedSince(before.UserData, now)
    )
        after = {
            ...now,
            PlaybackPositionTicks: place,
            ...(await savePlace(client, item.Id, place)),
        };
    forgetStop(client, item.Id);
    const show = showOf(before);
    if (show) await bringBack(client, show);
    takenOut.delete(keyOf(client, item.Id));
    invalidateCatalogAccount(client);
    return { ...item, UserData: after };
}

/** What a menu says once a title is out. */
export const removedNote = (item: Item) =>
    item.Type === "Episode" && item.SeriesName
        ? tr(
              "Removed from Continue watching. {show} comes back when you watch it again.",
              { show: item.SeriesName },
          )
        : tr("Removed from Continue watching.");

/** Whether a card of Continue watching stands for what was taken out. */
export const goneFromWatching = (card: Item, out: Item) =>
    card.Id === out.Id || (!!showOf(out) && showOf(card) === showOf(out));
