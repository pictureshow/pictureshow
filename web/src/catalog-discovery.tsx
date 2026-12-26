/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
import React, { useEffect, useRef, useState } from "react";
import { encode, tr, trn, type Jellyfin } from "@pictureshow/core";
import { artworkWithheld } from "@pictureshow/core/parity";
import {
    Cards,
    PrivateImage,
    type CatalogItem,
    type CatalogDestination,
} from "./catalog";
import {
    chapterArt,
    chapterBackdrop,
    chapterCards,
    chapterTile,
    chapterTimesOnly,
} from "../core/src/detail-family";
import {
    discoveryReads,
    discoveryRequest,
    extraLabel,
    extras,
    photoPath,
    photoRequest,
    photoStep,
    similarItems,
    placeholderTint,
    secondBackdrop,
    trailerChoices,
    missing,
} from "../core/src/discovery";
import { runtimeLabel } from "../core/src/catalog-presentation";
import { Icon } from "./icons";
import { usePhotoZoom } from "./photo-zoom";
import { Lengths } from "./title-parts";
type Props = {
    client: Jellyfin;
    item: CatalogItem;
    navigate: (r: CatalogDestination) => void;
    onError: (e: unknown) => void;
    ready: boolean;
};
/** A chapter's still, else the preview picture at its time, else the title's own picture. */
export function ChapterArt({
    client,
    item,
    index,
}: {
    client: Jellyfin;
    item: CatalogItem;
    index: number;
}) {
    // A sheet of preview pictures is large, and a film has dozens of chapters: only those near the screen.
    const place = useRef<HTMLSpanElement>(null),
        [near, setNear] = useState(false);
    useEffect(() => {
        if (!place.current) return;
        const watch = new IntersectionObserver(
            (entries) => {
                if (!entries.some((e) => e.isIntersecting)) return;
                watch.disconnect();
                setNear(true);
            },
            { rootMargin: "160px" },
        );
        watch.observe(place.current);
        return () => watch.disconnect();
    }, []);
    const tile = chapterTile(item, index),
        back = chapterBackdrop(item);
    let path: string | undefined;
    let style: React.CSSProperties | undefined;
    if (!artworkWithheld(item) && !chapterTimesOnly(item)) {
        if (chapterArt(item, index) === "ChapterImage")
            path = `Items/${encode(item.Id)}/Images/Chapter/${index}?tag=${encode(item.Chapters![index].ImageTag!)}&maxWidth=320`;
        else if (tile) {
            path = `Videos/${encode(item.Id)}/Trickplay/${tile.size}/${tile.page}.jpg?mediaSourceId=${encode(tile.id)}`;
            // The frame keeps its own shape and fills the tile from its middle, so a
            // 4:3 picture never shows a slice of the frame below it.
            const set = Object.values(item.Trickplay?.[tile.id] ?? {}).find(
                    (t) => t.Width === tile.size,
                ),
                tall = set ? (set.Height / set.Width) * (16 / 9) : 1,
                wide = Math.max(1, 1 / tall),
                high = Math.max(1, tall);
            style = {
                width: tile.cols * wide * 100 + "%",
                height: tile.rows * high * 100 + "%",
                left: (0.5 - (tile.col + 0.5) * wide) * 100 + "%",
                top: (0.5 - (tile.row + 0.5) * high) * 100 + "%",
                clipPath: `inset(${(100 * tile.row) / tile.rows}% ${100 - (100 * (tile.col + 1)) / tile.cols}% ${100 - (100 * (tile.row + 1)) / tile.rows}% ${(100 * tile.col) / tile.cols}%)`,
            };
        } else if (back)
            path = `Items/${encode(back.itemId)}/Images/Backdrop?tag=${encode(back.tag)}&maxWidth=320`;
    }
    return path ? (
        <span className="chapter-art" ref={place}>
            <span style={style}>
                {near && <PrivateImage client={client} path={path} />}
            </span>
        </span>
    ) : null;
}
export function Chapters({ client, item, navigate, ready }: Props) {
    const cards = chapterCards(item.Chapters ?? []);
    if (!cards.length || missing(item)) return null;
    return (
        <section aria-label={tr("Chapters")}>
            <h2>
                {
                    // For translators: the parts a film is divided into.
                    tr("Chapters")
                }
            </h2>
            <div className="chapter-strip">
                {cards.map((c) => (
                    <button
                        key={c.index}
                        data-focus={"chapter:" + c.index}
                        disabled={!ready}
                        onClick={() =>
                            navigate({
                                kind: "player",
                                item,
                                start: c.startTicks / 1e7,
                            })
                        }
                    >
                        <ChapterArt
                            client={client}
                            item={item}
                            index={c.index}
                        />
                        {c.name}
                        <small>{c.start}</small>
                    </button>
                ))}
            </div>
        </section>
    );
}
/**
 * A trailer's picture: a file on the server has its own; an online one shows the title's second backdrop, else a tint.
 * The play mark stands in the middle of each (CAT-30a).
 */
function TrailerArt({
    client,
    item,
    file,
}: Pick<Props, "client" | "item"> & { file?: CatalogItem }) {
    const own = file?.ImageTags?.Primary?.trim(),
        second = secondBackdrop(item);
    const path = artworkWithheld(item)
        ? undefined
        : file
          ? own &&
            `Items/${encode(file.Id)}/Images/Primary?tag=${encode(own)}&maxWidth=640&quality=85`
          : second &&
            `Items/${encode(item.Id)}/Images/Backdrop/1?tag=${encode(second)}&maxWidth=640&quality=85`;
    return (
        <span
            // Not shown: CSS class names.
            className="chapter-art trailer-art"
            aria-hidden="true"
            style={{ backgroundImage: placeholderTint(item.Id) }}
        >
            {path && <PrivateImage client={client} path={path} lazy />}
            <Icon name="play" />
        </span>
    );
}
export function DiscoveryRows({
    client,
    item,
    navigate,
    onError,
    ready,
}: Props) {
    const [state, setState] = useState<{
            local: CatalogItem[];
            extra: CatalogItem[];
            similar: CatalogItem[];
            failed: boolean;
        }>(),
        [attempt, retry] = useState(0);
    useEffect(() => {
        let live = true;
        const reads = discoveryReads(item.Type);
        setState(undefined);
        async function get(kind: keyof typeof reads): Promise<CatalogItem[]> {
            if (!reads[kind]) return [];
            const r = discoveryRequest(kind, item.Id),
                p = new URLSearchParams(r.query).toString();
            const result = await client.catalog<
                CatalogItem[] | { Items: CatalogItem[] }
            >(r.path + (p ? "?" + p : ""));
            return Array.isArray(result) ? result : (result.Items ?? []);
        }
        Promise.allSettled([
            get("trailers"),
            get("extras"),
            get("similar"),
        ]).then((results) => {
            if (!live) return;
            const rows = results.map((r) =>
                r.status === "fulfilled" ? r.value : [],
            );
            setState({
                local: rows[0],
                extra: extras(rows[1]),
                similar: similarItems(item, rows[2]),
                failed: results.some((r) => r.status === "rejected"),
            });
        });
        return () => {
            live = false;
        };
    }, [client, item.Id, item.Type, attempt]);
    const trailers = trailerChoices(
        state?.local ?? [],
        item.RemoteTrailers ?? [],
    );
    return (
        <>
            {!!trailers.length && (
                <section id="title-trailers">
                    <h2>{tr("Trailers")}</h2>
                    <div className="chapter-strip">
                        {trailers.map((t) => {
                            if (t.url) {
                                return (
                                    <a
                                        key={t.key}
                                        data-focus={t.key}
                                        href={t.url}
                                        target="_blank"
                                        // Not shown: HTML link relation.
                                        rel="noopener noreferrer"
                                    >
                                        <TrailerArt
                                            client={client}
                                            item={item}
                                        />
                                        {t.title}
                                    </a>
                                );
                            }
                            return (
                                <button
                                    key={t.key}
                                    disabled={!ready}
                                    data-focus={t.key}
                                    onClick={() => {
                                        const media = state?.local.find(
                                            (i) => i.Id === t.itemId,
                                        );
                                        if (media)
                                            navigate({
                                                kind: "player",
                                                item: media,
                                                start: 0,
                                            });
                                    }}
                                >
                                    <TrailerArt
                                        client={client}
                                        item={item}
                                        file={state?.local.find(
                                            (i) => i.Id === t.itemId,
                                        )}
                                    />
                                    {t.title}
                                </button>
                            );
                        })}
                    </div>
                </section>
            )}
            {state?.extra.length ? (
                <section>
                    <h2>
                        {
                            // For translators: a heading: deleted scenes, interviews and other videos that come with a film.
                            tr("Extras")
                        }
                    </h2>
                    <div className="chapter-strip">
                        {state.extra.map((e) => (
                            <button
                                key={e.Id}
                                data-focus={"extra:" + e.Id}
                                disabled={!ready}
                                onClick={() =>
                                    navigate({
                                        kind: "player",
                                        item: e,
                                        start: 0,
                                    })
                                }
                            >
                                {e.Name !== "Untitled"
                                    ? e.Name
                                    : extraLabel(e.ExtraType)}
                                <small>
                                    <Lengths>
                                        {[
                                            e.Name !== "Untitled" &&
                                                extraLabel(e.ExtraType),
                                            runtimeLabel(e.RunTimeTicks),
                                        ]
                                            .filter(Boolean)
                                            .join(" · ")}
                                    </Lengths>
                                </small>
                            </button>
                        ))}
                    </div>
                </section>
            ) : null}
            {state?.similar.length ? (
                <Cards
                    row={{
                        key: "similar:" + item.Id,
                        title: tr("More like this"),
                        items: state.similar,
                    }}
                    client={client}
                    navigate={navigate}
                    onError={onError}
                />
            ) : null}
            {state?.failed && (
                <p role="status">
                    {tr("Some related titles could not be loaded.")}{" "}
                    <button onClick={() => retry((n) => n + 1)}>
                        {tr("Retry related titles")}
                    </button>
                </p>
            )}
        </>
    );
}
export function PhotoViewer({
    client,
    items,
    selected,
    parentId,
    sort,
    descending,
    onClose,
}: {
    client: Jellyfin;
    items: CatalogItem[];
    selected: CatalogItem;
    parentId?: string;
    sort: string;
    descending: boolean;
    onClose: () => void;
}) {
    const [photos, setPhotos] = useState(
            items.filter((i) => i.Type === "Photo"),
        ),
        [id, setId] = useState(selected.Id),
        [seconds, setSeconds] = useState(5),
        [running, setRunning] = useState(false);
    const dialog = useRef<HTMLDialogElement>(null),
        stage = useRef<HTMLDivElement>(null),
        photo = useRef<HTMLDivElement>(null);
    useEffect(() => {
        dialog.current?.showModal();
    }, []);
    useEffect(() => {
        if (!parentId) return;
        let live = true;
        const r = photoRequest(parentId, sort, descending);
        client
            .catalog<{ Items: CatalogItem[] }>(
                r.path + "?" + new URLSearchParams(r.query),
            )
            .then((v) => {
                if (live && v.Items.some((i) => i.Id === selected.Id))
                    setPhotos(v.Items.filter((i) => i.Type === "Photo"));
            })
            .catch(() => {});
        return () => {
            live = false;
        };
    }, [client, parentId, sort, descending, selected.Id]);
    const index = photos.findIndex((i) => i.Id === id),
        item = photos[index] ?? selected;
    const move = (forward: boolean, auto = false) => {
        if (!auto) setRunning(false);
        const n = photoStep(index, photos.length, forward, auto);
        if (n !== null) setId(photos[n].Id);
    };
    const closer = usePhotoZoom(stage, photo, item.Id, move),
        [sharper, setSharper] = useState("");
    useEffect(() => {
        if (closer) setSharper(item.Id);
        // Only what is looked at closely, not the photo turned to from there.
    }, [closer]);
    useEffect(() => {
        // Nobody wants the photo they are looking at closely turned away.
        if (!running || closer) return;
        const t = setTimeout(() => move(true, true), seconds * 1000);
        return () => clearTimeout(t);
    }, [running, closer, index, photos, seconds]);
    const sized = (times: number) =>
            artworkWithheld(item)
                ? null
                : photoPath(
                      item,
                      Math.round(innerWidth * devicePixelRatio * times),
                      Math.round(innerHeight * devicePixelRatio * times),
                  ),
        path = sized(1);
    return (
        <dialog
            ref={dialog}
            className="photo-viewer"
            aria-label={tr("Photo viewer")}
            onClose={onClose}
            onKeyDown={(e) => {
                if (e.key === "ArrowRight" || e.key === "ArrowLeft") {
                    e.stopPropagation();
                    e.preventDefault();
                    move(e.key === "ArrowRight");
                }
            }}
        >
            <div
                className="photo-stage"
                ref={stage}
                data-closer={closer ? "" : undefined}
            >
                <div ref={photo}>
                    {path ? (
                        <PrivateImage
                            key={item.Id}
                            client={client}
                            path={path}
                            alt={item.Name}
                        />
                    ) : (
                        <p>{tr("Photo unavailable")}</p>
                    )}
                    {path && sharper === item.Id && (
                        <PrivateImage
                            key={item.Id + ":sharper"}
                            className="photo-sharper"
                            client={client}
                            path={sized(2.5)!}
                        />
                    )}
                </div>
            </div>
            <div className="photo-actions">
                <h2 aria-live={running ? "off" : "polite"}>
                    {item.Name}{" "}
                    <small>
                        {
                            // For translators: which photo of how many: "3 of 27".
                            tr("{n} of {total}", {
                                n: Math.max(1, index + 1),
                                total: photos.length,
                            })
                        }
                    </small>
                </h2>
                <button disabled={index <= 0} onClick={() => move(false)}>
                    {tr("Previous")}
                </button>
                <button
                    disabled={index >= photos.length - 1}
                    onClick={() => move(true)}
                >
                    {tr("Next")}
                </button>
                {photos.length > 1 && (
                    <>
                        <button onClick={() => setRunning(!running)}>
                            {running
                                ? tr("Pause slideshow")
                                : tr("Start slideshow")}
                        </button>
                        <select
                            aria-label={tr("Slideshow speed")}
                            value={seconds}
                            onChange={(e) => setSeconds(Number(e.target.value))}
                        >
                            {[3, 5, 10, 20].map((n) => (
                                <option key={n} value={n}>
                                    {trn(n, "{n} second", "{n} seconds")}
                                </option>
                            ))}
                        </select>
                    </>
                )}
                <button autoFocus onClick={() => dialog.current?.close()}>
                    {tr("Close")}
                </button>
            </div>
        </dialog>
    );
}
