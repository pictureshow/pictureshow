/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
import React, { useEffect, useRef, useState } from "react";
import { encode, type Jellyfin } from "@pictureshow/core";
import { artworkWithheld } from "@pictureshow/core/parity";
import { Icon } from "./icons";
import { PrivateImage, type CatalogItem } from "./catalog";

export function playlistArt(items: CatalogItem[]) {
    const tiles: { itemId: string; kind: string; tag: string }[] = [];
    for (const item of items) {
        if (artworkWithheld(item)) continue;
        let id = item.Id,
            kind = "Primary",
            tag = item.ImageTags?.Primary;
        if (
            item.Type === "Episode" &&
            item.SeriesId &&
            item.SeriesPrimaryImageTag?.trim()
        ) {
            id = item.SeriesId;
            tag = item.SeriesPrimaryImageTag;
        } else if (!tag?.trim()) {
            kind = "Thumb";
            tag = item.ImageTags?.Thumb;
        }
        if (!tag?.trim()) {
            kind = "Backdrop";
            tag = item.BackdropImageTags?.[0];
        }
        if (!tag?.trim()) continue;
        if (
            tiles.some(
                (t) => t.itemId === id && t.kind === kind && t.tag === tag,
            )
        )
            continue;
        tiles.push({ itemId: id, kind, tag });
        if (tiles.length === 4) break;
    }
    return tiles;
}
/** CAT-20: the read a library's tile takes its picture from (core `libraryArtQuery`); null keeps the glyph. */
export function libraryArtQuery(library: CatalogItem) {
    if (library.Type !== "CollectionFolder" && library.Type !== "UserView")
        return null;
    const kinds: Record<string, [string, string]> = {
        movies: ["Movie", "DateCreated"],
        // A show counts as new when it last got an episode.
        tvshows: ["Series", "DateLastContentAdded"],
        music: ["MusicAlbum", "DateCreated"],
        boxsets: ["BoxSet", "DateCreated"],
        homevideos: ["Movie,Video,MusicVideo", "DateCreated"],
        musicvideos: ["Movie,Video,MusicVideo", "DateCreated"],
        books: ["Book", "DateCreated"],
        "": ["Movie,Series", "DateCreated"],
    };
    const kind = kinds[library.CollectionType?.trim() ?? ""];
    return kind ? { types: kind[0], sortBy: kind[1] } : null;
}
/**
 * CAT-20: the first backdrop among a library's newest titles, or the first two different covers (core `libraryArt`). The
 * server's own library picture can be built from titles this viewer may not see, so it is never asked for (ACCESS-01).
 */
export function libraryArt(titles: CatalogItem[]) {
    const shown = titles.filter((title) => !artworkWithheld(title));
    const wide = shown.find((title) => title.BackdropImageTags?.[0]?.trim());
    if (wide)
        return [
            {
                itemId: wide.Id,
                kind: "Backdrop",
                tag: wide.BackdropImageTags![0],
            },
        ];
    const tiles: ReturnType<typeof playlistArt> = [];
    for (const title of shown) {
        const tag = title.ImageTags?.Primary;
        if (!tag?.trim() || tiles.some((tile) => tile.tag === tag)) continue;
        tiles.push({ itemId: title.Id, kind: "Primary", tag });
        if (tiles.length === 2) break;
    }
    return tiles;
}
const slots = 3;
let active = 0;
const pending = new Set<() => void>();
function schedule() {
    while (active < slots && pending.size) {
        const next = pending.values().next().value!;
        pending.delete(next);
        active++;
        next();
    }
}
export function PlaylistArt({ client, id }: { client: Jellyfin; id: string }) {
    return (
        <CollageArt
            client={client}
            path={
                "Playlists/" +
                encode(id) +
                "/Items?startIndex=0&limit=24&fields=PrimaryImageAspectRatio&enableImageTypes=Primary,Backdrop,Thumb&imageTypeLimit=1&enableUserData=false&enableTotalRecordCount=false"
            }
            pick={playlistArt}
            width={240}
            empty={<Icon name="playlist" />}
        />
    );
}
/** A library's tile (CAT-20): `empty` is the glyph it shows until its picture comes, and when nothing inside has one. */
export function LibraryArt({
    client,
    library,
    empty,
}: {
    client: Jellyfin;
    library: CatalogItem;
    empty: React.ReactNode;
}) {
    const query = libraryArtQuery(library);
    if (!query)
        return (
            <span
                aria-hidden="true"
                // Not shown: CSS class names.
                className="playlist-collage tiles-0"
            >
                {empty}
            </span>
        );
    return (
        <CollageArt
            client={client}
            path={
                "Items?parentId=" +
                encode(library.Id) +
                `&recursive=true&includeItemTypes=${query.types}&sortBy=${query.sortBy}&sortOrder=Descending&limit=12&fields=Settings&enableImageTypes=Primary,Backdrop&imageTypeLimit=1&enableUserData=false&enableTotalRecordCount=false`
            }
            pick={libraryArt}
            width={640}
            empty={empty}
        />
    );
}
function CollageArt({
    client,
    path,
    pick,
    width,
    empty,
}: {
    client: Jellyfin;
    path: string;
    pick: (items: CatalogItem[]) => ReturnType<typeof playlistArt>;
    width: number;
    empty: React.ReactNode;
}) {
    const ref = useRef<HTMLSpanElement>(null),
        [tiles, setTiles] = useState<ReturnType<typeof playlistArt>>([]);
    useEffect(() => {
        let live = true;
        setTiles([]);
        const load = () => {
            client
                .catalog<{ Items: CatalogItem[] }>(path)
                .then((p) => {
                    if (live) setTiles(pick(p.Items ?? []));
                })
                .catch(() => {})
                .finally(() => {
                    active--;
                    schedule();
                });
        };
        function start() {
            if (live) {
                pending.add(load);
                schedule();
            }
        }
        const observer =
            typeof IntersectionObserver === "undefined"
                ? null
                : new IntersectionObserver(
                      (entries) => {
                          if (entries.some((e) => e.isIntersecting)) {
                              observer?.disconnect();
                              start();
                          }
                      },
                      { rootMargin: "160px" },
                  );
        if (observer && ref.current) observer.observe(ref.current);
        else start();
        return () => {
            live = false;
            pending.delete(load);
            observer?.disconnect();
        };
    }, [client, path, pick, client.account!.accessToken]);
    return (
        <span
            ref={ref}
            aria-hidden="true"
            // Not shown: CSS class names.
            className={"playlist-collage tiles-" + tiles.length}
        >
            {tiles.length
                ? tiles.map((t) => (
                      <PrivateImage
                          key={t.itemId + t.tag}
                          client={client}
                          path={`Items/${encode(t.itemId)}/Images/${t.kind}?tag=${encode(t.tag)}&maxWidth=${width}&quality=80`}
                      />
                  ))
                : empty}
        </span>
    );
}
