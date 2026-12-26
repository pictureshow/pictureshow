/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
// What a title page is drawn from: the picture behind, the title's logo, its actions, its story.
import React, { useEffect, useRef, useState } from "react";
import { Words, encode, tr } from "@pictureshow/core";
import {
    heroArt,
    spokenLength,
    type ArtRef,
} from "../core/src/catalog-presentation";
import type { CatalogItem } from "./catalog";
import { Icon, type IconName } from "./icons";

/** One of the server's pictures, as wide as it is needed. */
export const imageOf = (art: ArtRef, width: number) =>
    `Items/${encode(art.itemId)}/Images/${art.type}?tag=${encode(art.tag)}&maxWidth=${width}&quality=85`;
/** As wide as this window can show. */
export const pictureWidth = () =>
    innerWidth * Math.min(devicePixelRatio, 2) > 1500 ? 1920 : 1280;
export const titleArt = (item: CatalogItem) => heroArt(item);

export const clockTime = (at: number) =>
    Words.given(
        new Date(at).toLocaleTimeString(Words.locale, {
            hour: "numeric",
            minute: "2-digit",
        }),
    );
export const endsAtLabel = (at: number) =>
    tr("Ends at {time}", { time: clockTime(at) });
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
    const plain = children.replaceAll("\u00a0", " "),
        spoken = spokenLength(plain);
    if (spoken === plain) return <>{children}</>;
    return (
        <>
            <span aria-hidden="true">{children}</span>
            <span className="sr-only">{spoken}</span>
        </>
    );
}

/** A line of facts, broken between them and never inside one: "★ 7.3" stays together, and no line starts with a dot. */
export const factLine = (
    facts: (string | number | null | undefined | false)[],
) =>
    facts
        .filter(Boolean)
        // A long one, such as a birthplace, still has to fit a phone.
        .map((fact) =>
            String(fact).length > 24
                ? fact
                : String(fact).replaceAll(" ", "\u00a0"),
        )
        .join("\u00a0· ");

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

/** The story, in a few lines; a click opens the rest where it stands. All of it is under About too. */
export function Overview({
    text,
    onLong,
}: {
    text?: string | null;
    onLong?: (long: boolean) => void;
}) {
    const words = useRef<HTMLParagraphElement>(null),
        [open, setOpen] = useState(false),
        [long, setLong] = useState(false);
    useEffect(() => {
        setOpen(false);
    }, [text]);
    useEffect(() => {
        const node = words.current;
        if (!node || open) return;
        const measure = () => {
            const cut = node.scrollHeight > node.clientHeight + 2;
            setLong(cut);
            onLong?.(cut);
        };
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
                className={"catalog-overview" + (open ? "" : " clamp")}
                data-long={long || undefined}
                // Selecting text isn't a click.
                onClick={() => {
                    if (long && getSelection()?.isCollapsed !== false)
                        setOpen(!open);
                }}
            >
                {/* An empty line would cost one of the few that show. */}
                {open ? text : text.trim().replace(/\s*\n\s*/g, "\n")}
            </p>
        </div>
    );
}
