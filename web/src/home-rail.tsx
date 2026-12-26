/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
import React, {
    useEffect,
    useRef,
    useState,
    useSyncExternalStore,
} from "react";
import { ClientError, Jellyfin, tr, type Item } from "@pictureshow/core";
import { viewerLibraries } from "./home-data";
import { Icon, type IconName } from "./icons";
import { liveTvOffered, railIcon, type LiveInfo } from "../core/src/shell";
const icons: Record<string, IconName> = {
    movies: "movies",
    shows: "shows",
    videos: "play-outline",
    music: "music",
    collection: "collections",
    playlist: "playlist",
    photos: "photos",
    books: "books",
    folder: "folder",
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
// Not shown: a media query.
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
                    title={tr("Live TV")}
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
                    <Icon className="navigation-icon" name="live-tv" />
                    <span>{tr("Live TV")}</span>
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
                        <Icon
                            className="navigation-icon"
                            name={
                                icons[railIcon(i.CollectionType, i.Name)] ??
                                "folder"
                            }
                        />
                        <span>{i.Name}</span>
                    </button>
                ))}
        </div>
    );
}
