/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
// PLAY-67: what else there is to play from here, over the foot of the running picture.
import React, { useEffect, useLayoutEffect, useRef, useState } from "react";
import { encode, tr, type Item, type Jellyfin } from "@pictureshow/core";
import {
    cardProgress,
    resumeFrame,
    runtimeLabel,
} from "../core/src/catalog-presentation";
import {
    chapterCards,
    episodeMarker,
    episodeTitle,
    type FamilyItem,
} from "../core/src/detail-family";
import { missing } from "../core/src/discovery";
import { imagePath, PrivateImage, type CatalogItem } from "./catalog";
import { ChapterArt } from "./catalog-discovery";
import { ResumeFrame } from "./home-art";
import { Icon } from "./icons";

export type StripKind = "Titles" | "Episodes" | "Chapters";
type Card = {
    key: string;
    name: string;
    line: string;
    now: boolean;
    art: React.ReactNode;
    choose: () => void;
};

export function PlayerStrip({
    client,
    kind,
    playing,
    position,
    list,
    choose,
    seek,
    close,
}: {
    client: Jellyfin;
    kind: StripKind;
    /** With its chapters and preview pictures. */
    playing: Item;
    position: number;
    list?: { name: string; titles: Item[]; index: number };
    /** Another title, from where the viewer left it; `index` is its place in the list. */
    choose: (item: Item, index?: number) => void;
    seek: (seconds: number) => void;
    /** `picked` leaves the keys on the picture, where they seek. */
    close: (picked?: boolean) => void;
}) {
    const shelf = useRef<HTMLUListElement>(null),
        [season, setSeason] = useState<Item[]>([playing]),
        [failed, setFailed] = useState(false);
    useEffect(() => {
        if (kind !== "Episodes") return;
        let live = true;
        client
            .catalog<{ Items: Item[] }>(
                `Shows/${encode(playing.SeriesId!)}/Episodes?seasonId=${encode((playing as CatalogItem).SeasonId!)}&enableUserData=true&fields=Trickplay`,
            )
            .then(
                ({ Items }) => {
                    const own = Items.filter((i) => !missing(i));
                    if (live && own.some((i) => i.Id === playing.Id))
                        setSeason(own);
                },
                () => live && setFailed(true),
            );
        return () => {
            live = false;
        };
    }, [client, kind, playing.Id]);
    const titleArt = (item: Item) => {
        const art = imagePath(item as CatalogItem, 400, true),
            fraction = cardProgress(item as CatalogItem);
        return (
            <>
                {art && <PrivateImage client={client} path={art} lazy />}
                {resumeFrame(item as CatalogItem) && (
                    <ResumeFrame client={client} item={item as CatalogItem} />
                )}
                {fraction != null && (
                    <progress aria-hidden="true" max={1} value={fraction} />
                )}
                {item.UserData?.Played && (
                    <span className="strip-watched" aria-hidden="true">
                        ✓
                    </span>
                )}
            </>
        );
    };
    let heading: string, cards: Card[];
    if (kind === "Chapters") {
        const chapters = chapterCards(
                ((playing as FamilyItem).Chapters ?? []) as never,
            ),
            now = chapters.reduce(
                (n, c, i) => (c.startTicks / 1e7 <= position ? i : n),
                0,
            );
        heading = tr("Chapters");
        cards = chapters.map((c, i) => ({
            key: "chapter:" + i,
            name: c.name,
            line: i === now ? tr("Playing now") + " · " + c.start : c.start,
            now: i === now,
            art: (
                <ChapterArt
                    client={client}
                    item={playing as CatalogItem}
                    index={i}
                />
            ),
            choose: () => {
                close(true);
                seek(c.startTicks / 1e7);
            },
        }));
    } else {
        const titles = kind === "Titles" ? list!.titles : season,
            now =
                kind === "Titles"
                    ? list!.index
                    : titles.findIndex((t) => t.Id === playing.Id),
            number = playing.ParentIndexNumber;
        heading =
            kind === "Titles"
                ? list!.name.trim() || tr("In this list")
                : number == null
                  ? tr("Episodes")
                  : number === 0
                    ? tr("Specials")
                    : tr("Season {n}", { n: number });
        cards = titles.map((t, i) => {
            const facts =
                kind === "Episodes"
                    ? [
                          episodeMarker(t),
                          i !== now && runtimeLabel(t.RunTimeTicks),
                      ]
                    : i === now
                      ? []
                      : t.Type === "Episode"
                        ? [t.SeriesName, episodeMarker(t)]
                        : [t.ProductionYear, runtimeLabel(t.RunTimeTicks)];
            return {
                key: `${i}:${t.Id}`,
                name: episodeTitle(t),
                line: [i === now && tr("Playing now"), ...facts]
                    .filter(Boolean)
                    .join(" · "),
                now: i === now,
                art: titleArt(t),
                choose: () =>
                    t.Id === playing.Id
                        ? close()
                        : choose(t, kind === "Titles" ? i : undefined),
            };
        });
    }
    // It opens on the one playing, with the one before it in view; the season arrives around it.
    const moved = useRef(false);
    useLayoutEffect(() => {
        const row = shelf.current,
            card = row?.querySelector<HTMLElement>("[aria-current]");
        if (!row || !card || moved.current) return;
        row.scrollLeft +=
            card.getBoundingClientRect().left -
            row.getBoundingClientRect().left -
            card.offsetWidth * 0.75;
        card.focus({ preventScroll: true });
    }, [cards.length]);
    // A mouse's wheel turns the row; it has nowhere else to go here.
    useEffect(() => {
        const row = shelf.current;
        if (!row) return;
        const wheel = (e: WheelEvent) => {
            if (Math.abs(e.deltaY) <= Math.abs(e.deltaX)) return;
            e.preventDefault();
            moved.current = true;
            row.scrollLeft +=
                e.deltaY *
                (e.deltaMode ? 40 : 1) *
                (getComputedStyle(row).direction === "rtl" ? -1 : 1);
        };
        row.addEventListener("wheel", wheel, { passive: false });
        return () => row.removeEventListener("wheel", wheel);
    }, []);
    return (
        <section
            className="player-strip"
            aria-label={heading}
            onClick={(e) => e.stopPropagation()}
            onKeyDown={(e) => {
                if (!e.key.startsWith("Arrow")) return;
                e.preventDefault();
                e.stopPropagation();
                if (e.key === "ArrowUp") {
                    if (!e.repeat) close();
                    return;
                }
                if (e.key === "ArrowDown") return;
                moved.current = true;
                const all = [
                        ...shelf.current!.querySelectorAll<HTMLElement>(
                            "button",
                        ),
                    ],
                    rtl = getComputedStyle(shelf.current!).direction === "rtl",
                    at = all.indexOf(document.activeElement as HTMLElement),
                    to = all[
                        at < 0
                            ? 0
                            : at + ((e.key === "ArrowRight") !== rtl ? 1 : -1)
                    ];
                to?.focus({ preventScroll: true });
                to?.scrollIntoView({ block: "nearest", inline: "center" });
            }}
        >
            <div className="strip-top">
                <h2>{heading}</h2>
                <button
                    className="icon-control"
                    aria-label={tr("Close")}
                    title={tr("Close")}
                    onClick={() => close()}
                >
                    <Icon name="close" />
                </button>
            </div>
            {failed && (
                <p role="status">{tr("Couldn't load the other episodes.")}</p>
            )}
            <ul ref={shelf}>
                {cards.map((c) => (
                    <li key={c.key}>
                        <button
                            className="strip-card"
                            aria-current={c.now ? "true" : undefined}
                            tabIndex={c.now ? 0 : -1}
                            onClick={c.choose}
                        >
                            <span className="strip-art">{c.art}</span>
                            <span className="strip-name">{c.name}</span>
                            <small>{c.line}</small>
                        </button>
                    </li>
                ))}
            </ul>
        </section>
    );
}
