/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
// Playing a title from its card or from Home, without opening its page first.
import type { Jellyfin } from "@pictureshow/core";
import { missing } from "../core/src/discovery";
import { emptyContainer } from "../core/src/catalog-presentation";
import type { CatalogDestination, CatalogItem } from "./catalog";
import { onceInFront } from "./front";
import { homePreferences } from "./home-store";
import { resumeRoute, stopsAnswered } from "./last-stop";
import { listToPlay, orderOf, readList, startList } from "./title-list";

type Navigate = (route: CatalogDestination) => void;

/** Whether a card can start playing. Not a person, a genre, a library, or something with nothing in it. */
export const playsFromCard = (item: CatalogItem) =>
    ["Movie", "Episode", "Video", "MusicVideo", "Series", "Season"].includes(
        item.Type,
    )
        ? !missing(item) && !emptyContainer(item)
        : ["BoxSet", "Playlist"].includes(item.Type) &&
          (item as { MediaType?: string }).MediaType !== "Audio" &&
          !emptyContainer(item) &&
          item.ChildCount !== 0;

/** False when there turned out to be nothing to play. Nothing opens once the viewer has gone to another page. */
export async function playTitle(
    client: Jellyfin,
    item: CatalogItem,
    navigate: Navigate,
) {
    if (["Series", "Season", "BoxSet", "Playlist"].includes(item.Type))
        return onceInFront(item.Id, (still) =>
            playHolder(client, item, (route) => {
                if (still()) navigate(route);
            }),
        );
    navigate(resumeRoute(client, item));
    return true;
}
/** A show goes on where it was left; a list plays as its own page would. */
async function playHolder(
    client: Jellyfin,
    item: CatalogItem,
    navigate: Navigate,
) {
    if (["BoxSet", "Playlist"].includes(item.Type)) {
        const { sort, descending } = orderOf(homePreferences(client), item);
        return startList(
            client,
            item,
            await listToPlay(() => readList(client, item.Id, sort, descending)),
            navigate,
        );
    }
    await stopsAnswered(client, item.Id);
    type Page = { Items: CatalogItem[] };
    const read = (path: string, values: Record<string, string>) =>
            client
                .catalog<Page>(path + "?" + new URLSearchParams(values))
                .then((p) => p.Items.filter((i) => !missing(i))),
        series = item.Type === "Series",
        next = series
            ? await read("Shows/NextUp", {
                  seriesId: item.Id,
                  limit: "1",
              }).catch(() => [])
            : [],
        all = next.length
            ? next
            : await read("Items", {
                  parentId: item.Id,
                  includeItemTypes: "Episode",
                  recursive: "true",
                  sortBy: "ParentIndexNumber,IndexNumber",
                  limit: "100",
              }),
        first = series
            ? (all.find((e) => (e.ParentIndexNumber ?? 0) > 0) ?? all[0])
            : (all.find((e) => !e.UserData?.Played) ?? all[0]);
    const chosen = next[0] ?? first;
    if (chosen) navigate(resumeRoute(client, chosen));
    return !!chosen;
}
