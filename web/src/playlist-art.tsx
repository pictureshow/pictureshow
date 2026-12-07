/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
import React, { useEffect, useRef, useState } from "react";
import { encode, type Jellyfin } from "@pictureshow/core";
import { artworkWithheld } from "@pictureshow/core/parity";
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
    const ref = useRef<HTMLSpanElement>(null),
        [tiles, setTiles] = useState<ReturnType<typeof playlistArt>>([]);
    useEffect(() => {
        let live = true;
        setTiles([]);
        const load = () => {
            client
                .catalog<{ Items: CatalogItem[] }>(
                    "Playlists/" +
                        encode(id) +
                        "/Items?startIndex=0&limit=24&fields=PrimaryImageAspectRatio&enableImageTypes=Primary,Backdrop,Thumb&imageTypeLimit=1&enableUserData=false&enableTotalRecordCount=false",
                )
                .then((p) => {
                    if (live) setTiles(playlistArt(p.Items ?? []));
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
    }, [client, id, client.account!.accessToken]);
    return (
        <span
            ref={ref}
            aria-hidden="true"
            className={"playlist-collage tiles-" + tiles.length}
        >
            {tiles.length
                ? tiles.map((t) => (
                      <PrivateImage
                          key={t.itemId + t.tag}
                          client={client}
                          path={`Items/${encode(t.itemId)}/Images/${t.kind}?tag=${encode(t.tag)}&maxWidth=240&quality=80`}
                      />
                  ))
                : "☷"}
        </span>
    );
}
