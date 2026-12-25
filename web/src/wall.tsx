/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
// Behind the server and sign-in pages: posters, far back and slowly drifting (AUTH-01). Before a server is known they
// are our own set; after that, posters this browser has shown from that server.
import React, { useEffect, useState } from "react";
import { encode, type Account, type Server } from "@pictureshow/core";
import { accountKey } from "./accounts";
import type { CatalogItem } from "./catalog-base";
import { publicPicture } from "./person";
import { needsPin } from "./profile";

/** Our own set, the same on every platform. */
const OURS = Object.values(
    import.meta.glob<string>("../../spec/design/signin-wall/*.webp", {
        eager: true,
        query: "?url",
        import: "default",
    }),
);
const MOST = 12,
    KEY = "pictureshow.wall:";
type Poster = { id: string; tag: string };

function read(key: string): Poster[] {
    try {
        const value = JSON.parse(localStorage.getItem(KEY + key) ?? "[]");
        return Array.isArray(value)
            ? value.filter((p) => p?.id && p.tag).slice(0, MOST)
            : [];
    } catch {
        return [];
    }
}
/** Home leaves a few of its posters for the next time somebody signs in on the same server. */
export function rememberPosters(account: Account, items: CatalogItem[]) {
    const posters = new Map<string, Poster>();
    for (const { Id, Type, ImageTags } of items)
        // Not shown: Jellyfin item types.
        if (["Movie", "Series"].includes(Type) && ImageTags?.Primary)
            posters.set(Id, { id: Id, tag: ImageTags.Primary });
    if (posters.size < MOST) return;
    try {
        localStorage.setItem(
            KEY + accountKey(account),
            JSON.stringify([...posters.values()].slice(0, MOST)),
        );
    } catch {
        /* Only a decoration. */
    }
}
/** They go with the person, like everything else of theirs. */
export function forgetPosters(account: Account) {
    try {
        localStorage.removeItem(KEY + accountKey(account));
    } catch {
        /* Nothing was kept. */
    }
}

export function Wall({
    server,
    accounts = [],
}: {
    server?: Server;
    accounts?: Account[];
}) {
    const [failed, setFailed] = useState(false),
        [idle, setIdle] = useState(false),
        theirs = server
            ? accounts
                  // Behind a PIN, what somebody has is theirs to show.
                  .filter(
                      (a) => a.server.id === server.id && !needsPin(a, true),
                  )
                  .map((a) => read(accountKey(a)))
                  .find((p) => p.length)
            : undefined,
        asks = theirs
            ?.map(
                (p) =>
                    `${server!.url.replace(/\/$/, "")}/Items/${encode(p.id)}/Images/Primary?tag=${encode(p.tag)}&maxWidth=320&quality=80`,
            )
            .join("\n"),
        [whole, setWhole] = useState<string[]>([]),
        posters = asks ? whole : OURS;
    // The fields come first; the posters when there is nothing else to do.
    useEffect(() => {
        const start = setTimeout(() => setIdle(true), 200);
        return () => clearTimeout(start);
    }, []);
    useEffect(() => {
        if (!idle || !asks) return;
        let live = true,
            urls: string[] = [];
        void Promise.all(
            asks.split("\n").map((url) => publicPicture(url).catch(() => {})),
        ).then((pictures) => {
            if (!live) return;
            urls = pictures.flatMap((p) => (p ? [URL.createObjectURL(p)] : []));
            setWhole(urls);
        });
        return () => {
            live = false;
            urls.forEach((url) => URL.revokeObjectURL(url));
        };
    }, [idle, asks]);
    return (
        <div className="wall" aria-hidden="true">
            {idle && posters.length > 0 && !failed && (
                <div>
                    {[...Array(60).keys()].map((n) => (
                        <img
                            key={n}
                            // Neighbours differ along the rows and down the columns.
                            src={
                                posters[
                                    ((n % 10) + Math.floor(n / 10) * 7) %
                                        posters.length
                                ]
                            }
                            alt=""
                            decoding="async"
                            loading="lazy"
                            fetchPriority="low"
                            onError={() => setFailed(true)}
                        />
                    ))}
                </div>
            )}
        </div>
    );
}
