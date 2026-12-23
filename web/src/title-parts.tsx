/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
// What a title page is drawn from: the picture behind, the title's logo, its actions, its story.
import React, { useEffect, useRef, useState } from "react";
import { encode, type Jellyfin } from "@pictureshow/core";
import {
    heroArt,
    spokenLength,
    type ArtRef,
} from "../core/src/catalog-presentation";
import { PrivateImage, type CatalogItem } from "./catalog";
import { HeroBackdrop } from "./home-art";
import { Icon, type IconName } from "./icons";

const imageOf = (art: ArtRef, width: number) =>
    `Items/${encode(art.itemId)}/Images/${art.type}?tag=${encode(art.tag)}&maxWidth=${width}&quality=85`;
export const titleArt = (item: CatalogItem) => heroArt(item);

export const clockTime = (at: number) =>
    new Date(at).toLocaleTimeString([], { hour: "numeric", minute: "2-digit" });
export const endsAtLabel = (at: number) => "Ends at " + clockTime(at);
/** The time now, for lines that move on while a page stays open. */
export function useClock() {
    const [clock, setClock] = useState(Date.now);
    useEffect(() => {
        const timer = setInterval(() => setClock(Date.now()), 30000);
        return () => clearInterval(timer);
    }, []);
    return clock;
}

/** Words with a length in them: written "2h 8m", read out as "2 hours 8 minutes". */
export function Lengths({ children }: { children: string }) {
    const spoken = spokenLength(children);
    if (spoken === children) return <>{children}</>;
    return (
        <>
            <span aria-hidden="true">{children}</span>
            <span className="sr-only">{spoken}</span>
        </>
    );
}

/** The title's picture, across the top of the page and behind its words. */
export function TitleBackdrop({
    client,
    item,
    art,
}: {
    client: Jellyfin;
    item: CatalogItem;
    art: ArtRef;
}) {
    const [width] = useState(() =>
        innerWidth * devicePixelRatio > 1300 ? 1920 : 1280,
    );
    return (
        <div className="title-backdrop" aria-hidden="true">
            <HeroBackdrop
                client={client}
                path={imageOf(art, width)}
                hash={
                    (
                        item as {
                            ImageBlurHashes?: Record<
                                string,
                                Record<string, string>
                            >;
                        }
                    ).ImageBlurHashes?.[art.type]?.[art.tag]
                }
            />
        </div>
    );
}

/** The title's own lettering. `onShown` tells the page its written name can step back. */
export function TitleLogo({
    client,
    art,
    onShown,
}: {
    client: Jellyfin;
    art: ArtRef;
    onShown: (key: string) => void;
}) {
    const path = imageOf(art, 800);
    return (
        <div className="title-logo">
            <PrivateImage
                key={path}
                client={client}
                path={path}
                onLoad={() => onShown(art.tag)}
            />
        </div>
    );
}

/** Inside a round action: its mark over one or two words. A waiting action turns instead. */
export function ActionFace({
    icon,
    busy,
    children,
}: {
    icon: IconName;
    busy?: boolean;
    children: React.ReactNode;
}) {
    return (
        <>
            <span className="action-mark" aria-hidden="true">
                {busy ? (
                    <span className="catalog-requested-spinner" />
                ) : (
                    <Icon name={icon} />
                )}
            </span>
            <span className="action-word">{children}</span>
        </>
    );
}

/** The story: four lines, and the rest a press away. */
export function Overview({ text }: { text?: string | null }) {
    const words = useRef<HTMLParagraphElement>(null),
        [open, setOpen] = useState(false),
        [long, setLong] = useState(false);
    useEffect(() => {
        setOpen(false);
    }, [text]);
    useEffect(() => {
        const node = words.current;
        if (!node || open) return;
        const measure = () =>
            setLong(node.scrollHeight > node.clientHeight + 2);
        measure();
        const watch = new ResizeObserver(measure);
        watch.observe(node);
        return () => watch.disconnect();
    }, [text, open]);
    if (!text?.trim()) return null;
    return (
        <div className="title-overview">
            <p
                ref={words}
                className="catalog-overview"
                data-clamped={open ? undefined : ""}
                // The cut words open where they are clicked; the keys have More. Selecting text isn't a click.
                onClick={() => {
                    if (long && !open && getSelection()?.isCollapsed !== false)
                        setOpen(true);
                }}
            >
                {text}
            </p>
            {(long || open) && (
                <button
                    className="text-button"
                    data-focus="overview-more"
                    aria-expanded={open}
                    onClick={() => setOpen(!open)}
                >
                    {open ? "Less" : "More"}
                </button>
            )}
        </div>
    );
}
