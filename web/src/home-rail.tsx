/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
import React, {
    useEffect,
    useRef,
    useState,
    useSyncExternalStore,
} from "react";
import { ClientError, Jellyfin, type Item } from "@pictureshow/core";
import { viewerLibraries } from "./home-data";
import { liveTvOffered, railIcon, type LiveInfo } from "../core/src/shell";
const paths: Record<string, string> = {
    movies: "M3 6h18v14H3z M3 10h18 M7 6l3 4 M13 6l3 4",
    shows: "M3 5h18v13H3z M8 21h8",
    videos: "M3 5h18v14H3z M10 9l5 3-5 3z",
    music: "M9 17V6l10-2v11 M9 17a3 2 0 1 1-3-2h3 M19 15a3 2 0 1 1-3-2h3",
    collection: "M3 8h14v13H3z M7 4h14v13",
    playlist: "M3 6h14 M3 11h11 M3 16h7 M16 13l5 3-5 3z",
    photos: "M3 5h18v14H3z M3 17l5-5 4 3 3-5 6 7",
    books: "M3 5q5-2 9 1 5-3 9-1v14q-5-2-9 1-5-3-9-1z M12 6v14",
    "live-tv": "M3 7h18v13H3z M8 2l4 5 5-5",
    folder: "M3 6h6l2 3h10v11H3z",
};
const knownLiveOffer = new WeakMap<Jellyfin, boolean>();
async function readLiveOffer(client: Jellyfin) {
    try {
        const info = await client.request<LiveInfo>("LiveTv/Info");
        if (!info || !Array.isArray(info.Services))
            return knownLiveOffer.get(client) ?? false;
        const available = liveTvOffered(info, client.account!.user.Id);
        knownLiveOffer.set(client, available);
        return available;
    } catch (error) {
        if (
            error instanceof ClientError &&
            (error.status === 401 || error.status === 403)
        )
            knownLiveOffer.set(client, false);
        return knownLiveOffer.get(client) ?? false;
    }
}
// The width where shell.css turns the bar into a side bar with the libraries in it.
const railWidth = "(min-width: 1000px) and (min-height: 481px)";
export function useSideRail() {
    return useSyncExternalStore(
        (changed) => {
            const query = matchMedia(railWidth);
            query.addEventListener("change", changed);
            return () => query.removeEventListener("change", changed);
        },
        () => matchMedia(railWidth).matches,
    );
}
export function RailLibraries({
    client,
    open,
    onLiveTv,
    current,
}: {
    client: Jellyfin;
    open: (id: string) => void;
    onLiveTv?: () => void;
    /** The library (or "live-tv") the page on screen is in. */
    current?: string;
}) {
    const [libraries, setLibraries] = useState<Item[]>([]),
        [offered, setOffered] = useState(
            () => !!onLiveTv && !!knownLiveOffer.get(client),
        ),
        [edges, setEdges] = useState({ top: false, bottom: false });
    const ref = useRef<HTMLDivElement>(null);
    useEffect(() => {
        let live = true;
        const views = viewerLibraries(client).catch(() => []);
        void views.then((items) => {
            if (live) setLibraries(items);
        });
        const tuners = readLiveOffer(client);
        if (onLiveTv)
            void tuners.then((available) => {
                if (live) setOffered(available);
            });
        else
            void Promise.all([views, tuners]).then(([items, available]) => {
                if (live)
                    setOffered(
                        available &&
                            items.some((i) => i.CollectionType === "livetv"),
                    );
            });
        return () => {
            live = false;
        };
    }, [client, !!onLiveTv]);
    useEffect(() => {
        const node = ref.current;
        if (!node) return;
        const measure = () =>
            setEdges({
                top: node.scrollTop > 2,
                bottom:
                    node.scrollTop + node.clientHeight < node.scrollHeight - 2,
            });
        const ro = new ResizeObserver(measure);
        ro.observe(node);
        measure();
        node.addEventListener("scroll", measure, { passive: true });
        return () => {
            ro.disconnect();
            node.removeEventListener("scroll", measure);
        };
    }, [libraries, offered]);
    return (
        <div
            className="rail-libraries"
            ref={ref}
            data-top={edges.top}
            data-bottom={edges.bottom}
        >
            {offered && (
                <button
                    data-focus="rail-live-tv"
                    aria-current={current === "live-tv" ? "page" : undefined}
                    onClick={
                        onLiveTv ??
                        (() => {
                            const v = libraries.find(
                                (i) => i.CollectionType === "livetv",
                            );
                            if (v) open(v.Id);
                        })
                    }
                >
                    <svg
                        className="navigation-icon"
                        aria-hidden="true"
                        viewBox="0 0 24 24"
                    >
                        <path d={paths["live-tv"]} />
                    </svg>
                    <span>Live TV</span>
                </button>
            )}
            {libraries
                .filter((i) => i.CollectionType !== "livetv")
                .map((i) => (
                    <button
                        type="button"
                        key={i.Id}
                        data-focus={"rail-library:" + i.Id}
                        aria-current={current === i.Id ? "page" : undefined}
                        onClick={() => open(i.Id)}
                        title={i.Name}
                    >
                        <svg
                            className="navigation-icon"
                            aria-hidden="true"
                            viewBox="0 0 24 24"
                        >
                            <path
                                d={paths[railIcon(i.CollectionType, i.Name)]}
                            />
                        </svg>
                        <span>{i.Name}</span>
                    </button>
                ))}
        </div>
    );
}
