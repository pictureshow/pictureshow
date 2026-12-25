/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
// The picture a page stands on: it fills the window, darkens under the words as much as they need, and under the rows
// as they pass over it.
import React, { useEffect, useLayoutEffect, useRef, useState } from "react";
import { fetchPicture, type Jellyfin } from "@pictureshow/core";
import { ArtPlaceholder } from "./home-art";

const linear = (v: number) =>
    v / 255 <= 0.04045 ? v / 255 / 12.92 : ((v / 255 + 0.055) / 1.055) ** 2.4;
export const luminance = (r: number, g: number, b: number) =>
    0.2126 * linear(r) + 0.7152 * linear(g) + 0.0722 * linear(b);
export const contrast = (a: number, b: number) =>
    (Math.max(a, b) + 0.05) / (Math.min(a, b) + 0.05);
type Colour = [number, number, number];
/** A colour of the look as numbers. */
export function lookColour(name: string): Colour {
    const hex = getComputedStyle(document.documentElement)
        .getPropertyValue(name)
        .trim();
    return [1, 3, 5].map((i) => parseInt(hex.slice(i, i + 2), 16)) as Colour;
}

/**
 * How much of the page's colour the picture needs where the words end, from 0.3 to 0.66 (0.86 on a light page, where a
 * dark picture is further away): the least that holds 4.5 to 1 against the fiftieth of it that is hardest to read on.
 */
export function shadeNeeded(
    pixels: ArrayLike<number>,
    page: Colour,
    text: Colour,
) {
    const words = luminance(...text),
        lightWords = words > 0.5,
        all: { rgb: Colour; at: number }[] = [];
    for (let i = 0; i < pixels.length; i += 4) {
        const rgb: Colour = [pixels[i], pixels[i + 1], pixels[i + 2]];
        all.push({ rgb, at: luminance(...rgb) });
    }
    all.sort((a, b) => (lightWords ? b.at - a.at : a.at - b.at));
    const hard = all.slice(0, Math.max(1, Math.round(all.length / 50))),
        most = lightWords ? 66 : 86;
    for (let a = 30; a < most; a++) {
        const share = a / 100,
            mean =
                hard.reduce(
                    (sum, { rgb }) =>
                        sum +
                        luminance(
                            ...(rgb.map(
                                (c, i) => c * (1 - share) + page[i] * share,
                            ) as Colour),
                        ),
                    0,
                ) / hard.length;
        if (contrast(mean, words) >= 4.5) return share;
    }
    return most / 100;
}

/** The part of the picture behind the words, past `from` of their width, as it lies in the frame (cover, 50% 20%). */
function behind(
    image: HTMLImageElement,
    frame: DOMRect,
    words: DOMRect,
    from: number,
) {
    const scale = Math.max(
            frame.width / image.naturalWidth,
            frame.height / image.naturalHeight,
        ),
        left = (frame.width - image.naturalWidth * scale) * 0.5,
        top = (frame.height - image.naturalHeight * scale) * 0.2,
        x = words.left + words.width * from - frame.left,
        canvas = document.createElement("canvas");
    canvas.width = 80;
    canvas.height = 40;
    const ctx = canvas.getContext("2d", { willReadFrequently: true });
    if (!ctx || words.width < 2 || words.height < 2) return;
    ctx.drawImage(
        image,
        (x - left) / scale,
        (words.top - frame.top - top) / scale,
        (words.width * (1 - from)) / scale,
        words.height / scale,
        0,
        0,
        80,
        40,
    );
    return ctx.getImageData(0, 0, 80, 40).data;
}

/** The previous picture stays until the next is ready, then they cross. A slow one gets its own blurred stand-in. */
export function Backdrop({
    client,
    path,
    hash,
    words,
    corner = false,
}: {
    client: Jellyfin;
    path: string;
    hash?: string;
    /** What stands on the picture, in the page around it. */
    words: string;
    /** The clock stands in the corner. */
    corner?: boolean;
}) {
    const [layers, setLayers] = useState<{ front?: string; back?: string }>({}),
        visible = useRef<string | undefined>(undefined),
        urls = useRef(new Set<string>()),
        root = useRef<HTMLDivElement>(null),
        dim = useRef<HTMLDivElement>(null),
        shown = useRef<HTMLImageElement | undefined>(undefined);
    const shade = useRef(() => {});
    shade.current = () => {
        const frame = root.current,
            image = shown.current,
            box = frame?.parentElement
                ?.closest(".app-content > *")
                ?.querySelector(words);
        if (!frame || !image || !box) return;
        // On a phone only the title stands on the picture, across all of it.
        const place = frame.getBoundingClientRect(),
            title =
                innerWidth < 600 &&
                box.querySelector(
                    ".title-logo, .title-name:not([data-waiting])",
                ),
            at = (title || box).getBoundingClientRect();
        frame.style.setProperty(
            "--words-top",
            (100 * (at.top - place.top)) / place.height + "%",
        );
        frame.style.setProperty(
            "--words-end",
            Math.min(80, (100 * (at.right - place.left)) / place.width) + "%",
        );
        try {
            const pixels = behind(image, place, at, title ? 0 : 0.5);
            if (pixels)
                frame.style.setProperty(
                    "--shade",
                    100 *
                        Math.max(
                            // Letters over a picture that has letters of its own.
                            title && title.className.includes("title-name")
                                ? 0.85
                                : 0,
                            shadeNeeded(
                                pixels,
                                lookColour("--page"),
                                lookColour("--text"),
                            ),
                        ) +
                        "%",
                );
        } catch {
            /* A picture that can't be read keeps the usual shade. */
        }
    };
    useEffect(() => {
        const controller = new AbortController();
        let fade: ReturnType<typeof setTimeout> | undefined;
        const clean = (keep?: string) => {
            for (const url of urls.current)
                if (url !== keep) {
                    URL.revokeObjectURL(url);
                    urls.current.delete(url);
                }
        };
        const slow = setTimeout(() => {
            if (controller.signal.aborted) return;
            const old = visible.current;
            visible.current = undefined;
            setLayers({});
            // Only the old one: the new one may be on its way in.
            if (old) {
                URL.revokeObjectURL(old);
                urls.current.delete(old);
            }
        }, 700);
        async function load() {
            const blob = await fetchPicture(client.account!, path, {
                signal: controller.signal,
            });
            if (controller.signal.aborted) return;
            const url = URL.createObjectURL(blob),
                image = new Image();
            urls.current.add(url);
            image.src = url;
            const ready = await image.decode().then(
                () => true,
                () => false,
            );
            if (!ready || controller.signal.aborted) {
                urls.current.delete(url);
                URL.revokeObjectURL(url);
                return;
            }
            clearTimeout(slow);
            const previous = visible.current;
            visible.current = url;
            shown.current = image;
            shade.current();
            setLayers({ front: url, back: previous });
            fade = setTimeout(() => {
                setLayers({ front: url });
                clean(url);
            }, 420);
        }
        void load().catch(() => {});
        return () => {
            controller.abort();
            clearTimeout(slow);
            clearTimeout(fade);
        };
    }, [client, path]);
    useEffect(
        () => () => {
            for (const url of urls.current) URL.revokeObjectURL(url);
            urls.current.clear();
        },
        [],
    );
    // The theme or the window changed: other colours, or other words over another part of the picture.
    useEffect(() => {
        const again = () => shade.current(),
            theme = new MutationObserver(again);
        theme.observe(document.documentElement, {
            attributeFilter: ["data-theme"],
        });
        window.addEventListener("resize", again);
        // A title's own letters come after its picture.
        const title = root.current?.parentElement
                ?.closest(".app-content > *")
                ?.querySelector(words + " .title-place"),
            named = new MutationObserver(again);
        if (title) named.observe(title, { childList: true });
        return () => {
            theme.disconnect();
            named.disconnect();
            window.removeEventListener("resize", again);
        };
    }, [path]);
    // Rows coming over the picture: it darkens to four fifths by the time they reach the words.
    useLayoutEffect(() => {
        let asked = 0;
        const paint = () => {
            asked = 0;
            const node = dim.current;
            if (node)
                node.style.opacity = String(
                    Math.min(0.8, window.scrollY / (innerHeight * 0.45)),
                );
        };
        const scroll = () => (asked ||= requestAnimationFrame(paint));
        // With the next frame: asking where the page stands now would lay it all out once more.
        scroll();
        window.addEventListener("scroll", scroll, { passive: true });
        return () => {
            window.removeEventListener("scroll", scroll);
            cancelAnimationFrame(asked);
        };
    }, []);
    return (
        <div
            className="backdrop"
            ref={root}
            aria-hidden="true"
            data-corner={corner || undefined}
        >
            {!layers.front && <ArtPlaceholder hash={hash} />}
            {layers.back && <img key={layers.back} alt="" src={layers.back} />}
            {layers.front && (
                <img
                    className="backdrop-current"
                    key={layers.front}
                    alt=""
                    src={layers.front}
                />
            )}
            <div className="backdrop-shades" />
            <div className="backdrop-dim" ref={dim} />
        </div>
    );
}
