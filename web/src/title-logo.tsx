/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
// A title's name on its page: its own letters where it has some that can be read here, else its name in Fraunces.
import React, { useEffect, useState, useSyncExternalStore } from "react";
import { encode, fetchPicture, type Jellyfin } from "@pictureshow/core";
import type { ArtRef } from "../core/src/catalog-presentation";
import { contrast, lookColour, luminance } from "./backdrop";

type Letters = {
    url: string;
    /** The picture, and the part of it that isn't empty. */
    width: number;
    height: number;
    crop: { x: number; y: number; width: number; height: number };
    /** How bright its letters are on average: 0 is black. */
    bright: number;
};
/** Area first, then the box it may not leave: a wide logo and a tall one weigh the same. */
const FIT = {
    touch: { area: 14000, width: 280, height: 96 },
    wide: { area: 32000, width: 440, height: 130 },
};
export function logoSize(
    ratio: number,
    { area, width, height }: typeof FIT.wide,
) {
    const w = Math.min(Math.sqrt(area * ratio), width, height * ratio);
    return { width: w, height: w / ratio };
}
/** What an image holds inside its empty edges, and how bright that is. */
export function measureLetters(
    pixels: ArrayLike<number>,
    width: number,
    height: number,
) {
    let left = width,
        top = height,
        right = -1,
        bottom = -1,
        light = 0,
        weight = 0;
    for (let y = 0; y < height; y++)
        for (let x = 0; x < width; x++) {
            const i = 4 * (y * width + x),
                alpha = pixels[i + 3];
            if (alpha < 24) continue;
            left = Math.min(left, x);
            right = Math.max(right, x);
            top = Math.min(top, y);
            bottom = Math.max(bottom, y);
            light += alpha * luminance(pixels[i], pixels[i + 1], pixels[i + 2]);
            weight += alpha;
        }
    if (right < 0) return undefined;
    return {
        left: left / width,
        top: top / height,
        width: (right - left + 1) / width,
        height: (bottom - top + 1) / height,
        bright: light / weight,
    };
}
const known = new WeakMap<
    Jellyfin,
    Map<string, Promise<Letters | undefined>>
>();
function letters(client: Jellyfin, path: string) {
    let mine = known.get(client);
    if (!mine) known.set(client, (mine = new Map()));
    let found = mine.get(path);
    if (!found) {
        found = read(client, path).catch(() => {
            mine.delete(path);
            return undefined;
        });
        mine.set(path, found);
    }
    return found;
}
async function read(client: Jellyfin, path: string) {
    const blob = await fetchPicture(client.account!, path, {
            signal: AbortSignal.timeout(20000),
        }),
        url = URL.createObjectURL(blob),
        image = new Image();
    image.src = url;
    await image.decode();
    const { naturalWidth: width, naturalHeight: height } = image,
        small = Math.min(1, 320 / width),
        canvas = document.createElement("canvas");
    canvas.width = Math.max(1, Math.round(width * small));
    canvas.height = Math.max(1, Math.round(height * small));
    const ctx = canvas.getContext("2d", { willReadFrequently: true })!;
    ctx.drawImage(image, 0, 0, canvas.width, canvas.height);
    const own = measureLetters(
        ctx.getImageData(0, 0, canvas.width, canvas.height).data,
        canvas.width,
        canvas.height,
    );
    if (!own) return undefined;
    return {
        url,
        width,
        height,
        bright: own.bright,
        crop: {
            x: own.left * width,
            y: own.top * height,
            width: own.width * width,
            height: own.height * height,
        },
    };
}
const narrow = "(max-width: 599px)";
function useNarrow() {
    return useSyncExternalStore(
        (changed) => {
            const query = matchMedia(narrow);
            query.addEventListener("change", changed);
            return () => query.removeEventListener("change", changed);
        },
        () => matchMedia(narrow).matches,
    );
}
function useTheme() {
    return useSyncExternalStore(
        (changed) => {
            const seen = new MutationObserver(changed);
            seen.observe(document.documentElement, {
                attributeFilter: ["data-theme"],
            });
            return () => seen.disconnect();
        },
        () => document.documentElement.dataset.theme,
    );
}

export function TitleName({
    client,
    logo,
    name,
    level = 1,
    label,
}: {
    client: Jellyfin;
    logo?: ArtRef | null;
    name: string;
    level?: 1 | 2;
    /** What a reader hears instead of the name alone. */
    label?: string;
}) {
    const path =
            logo &&
            `Items/${encode(logo.itemId)}/Images/${logo.type}?tag=${encode(logo.tag)}&maxWidth=800&quality=90`,
        [found, setFound] = useState<{ path: string; own?: Letters }>(),
        phone = useNarrow();
    useTheme();
    useEffect(() => {
        if (!path) return;
        let live = true;
        // A logo that takes its time leaves the name standing.
        const late = setTimeout(
            () => live && setFound((f) => (f?.path === path ? f : { path })),
            1500,
        );
        void letters(client, path).then((own) => {
            if (live) setFound({ path, own });
        });
        return () => {
            live = false;
            clearTimeout(late);
        };
    }, [client, path]);
    const mine = path && found?.path === path ? found : undefined,
        own =
            mine?.own &&
            contrast(mine.own.bright, luminance(...lookColour("--page"))) >= 3
                ? mine.own
                : undefined,
        Heading = level === 1 ? "h1" : "h2";
    if (!own)
        return (
            <Heading
                className="title-name"
                aria-label={label}
                data-waiting={(path && !mine) || undefined}
            >
                {name}
            </Heading>
        );
    const ratio = own.crop.width / own.crop.height,
        size = logoSize(ratio, phone ? FIT.touch : FIT.wide);
    return (
        <>
            <Heading className="sr-only" aria-label={label}>
                {name}
            </Heading>
            <span
                className="title-logo"
                aria-hidden="true"
                style={{ width: size.width / 16 + "rem", aspectRatio: ratio }}
            >
                <img
                    src={own.url}
                    alt=""
                    style={{
                        width: (100 * own.width) / own.crop.width + "%",
                        left: (-100 * own.crop.x) / own.crop.width + "%",
                        top: (-100 * own.crop.y) / own.crop.height + "%",
                    }}
                />
            </span>
        </>
    );
}
