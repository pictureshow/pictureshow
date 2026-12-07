/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
import React, { useEffect, useRef } from "react";
import { Jellyfin, encode, fetchMedia } from "@pictureshow/core";
import { decodePlaceholder } from "../core/src/blurhash";
import {
    resumeFrame,
    type PresentationItem,
} from "../core/src/catalog-presentation";

export function ArtPlaceholder({ hash }: { hash?: string }) {
    const ref = useRef<HTMLCanvasElement>(null);
    useEffect(() => {
        const canvas = ref.current,
            ctx = canvas?.getContext("2d");
        if (!ctx || !canvas) return;
        ctx.clearRect(0, 0, canvas.width, canvas.height);
        if (!hash) return;
        const { pixels } = decodePlaceholder(hash, canvas.width, canvas.height);
        if (!pixels) return;
        const img = ctx.createImageData(canvas.width, canvas.height);
        pixels.forEach((v, i) =>
            img.data.set([v >> 16, (v >> 8) & 255, v & 255, 255], i * 4),
        );
        ctx.putImageData(img, 0, 0);
    }, [hash]);
    return (
        <canvas
            aria-hidden="true"
            className="home-placeholder"
            ref={ref}
            width={20}
            height={12}
        />
    );
}

// Read the JPEG's frame size before allocating its decoded pixels.
function jpegSize(bytes: Uint8Array) {
    if (bytes[0] !== 255 || bytes[1] !== 216) return null;
    for (let pos = 2; pos + 8 < bytes.length;) {
        if (bytes[pos++] !== 255) return null;
        while (bytes[pos] === 255) pos++;
        const marker = bytes[pos++],
            length = bytes[pos] * 256 + bytes[pos + 1];
        if (marker === 217 || marker === 218 || length < 2) return null;
        if ([192, 193, 194].includes(marker))
            return {
                width: bytes[pos + 5] * 256 + bytes[pos + 6],
                height: bytes[pos + 3] * 256 + bytes[pos + 4],
            };
        pos += length;
    }
    return null;
}
const jobs: Array<() => Promise<void>> = [];
let running = 0;
function dispatch() {
    while (running < 2 && jobs.length) {
        const job = jobs.shift()!;
        running++;
        void job()
            .catch(() => {})
            .finally(() => {
                running--;
                dispatch();
            });
    }
}
export function ResumeFrame({
    client,
    item,
}: {
    client: Jellyfin;
    item: PresentationItem;
}) {
    const canvas = useRef<HTMLCanvasElement>(null);
    const target = resumeFrame(item);
    const path =
        target &&
        "Videos/" +
            encode(item.Id) +
            "/Trickplay/" +
            target.width +
            "/" +
            target.sheet +
            ".jpg?mediaSourceId=" +
            encode(target.sourceId);
    const col = target?.column,
        row = target?.row,
        info = target?.info;
    useEffect(() => {
        const node = canvas.current;
        if (!node || !path || !info || col == null || row == null) return;
        node.hidden = true;
        if (
            info.Width * info.Height * info.TileWidth * info.TileHeight >
            20_000_000
        )
            return;
        let active: AbortController | undefined,
            queued: (() => Promise<void>) | undefined,
            shown = false;
        const cancel = () => {
            active?.abort();
            active = undefined;
            if (queued && jobs.includes(queued))
                jobs.splice(jobs.indexOf(queued), 1);
            queued = undefined;
        };
        const observe = new IntersectionObserver((entries) => {
            if (!entries.some((e) => e.isIntersecting)) {
                cancel();
                return;
            }
            if (shown || active) return;
            const controller = new AbortController();
            active = controller;
            queued = async () => {
                if (controller.signal.aborted) return;
                const response = await fetchMedia(client.account!, path, {
                    signal: controller.signal,
                });
                const maxBytes = 8 * 1024 * 1024;
                if (Number(response.headers.get("Content-Length")) > maxBytes)
                    return;
                const reader = response.body?.getReader();
                if (!reader) return;
                const chunks: ArrayBuffer[] = [];
                let bytes = 0;
                while (true) {
                    const { done, value } = await reader.read();
                    if (done) break;
                    bytes += value.byteLength;
                    if (bytes > maxBytes) {
                        await reader.cancel();
                        return;
                    }
                    chunks.push(value.slice().buffer);
                }
                const blob = new Blob(chunks, { type: "image/jpeg" });
                const size = jpegSize(
                    new Uint8Array(await blob.slice(0, 65536).arrayBuffer()),
                );
                if (
                    !size ||
                    size.width !== info.Width * info.TileWidth ||
                    size.height > info.Height * info.TileHeight ||
                    size.height < (row + 1) * info.Height ||
                    controller.signal.aborted
                )
                    return;
                const url = URL.createObjectURL(blob);
                try {
                    const img = new Image();
                    img.src = url;
                    await img.decode();
                    if (
                        controller.signal.aborted ||
                        img.naturalWidth !== size.width ||
                        img.naturalHeight !== size.height
                    )
                        return;
                    node.width = info.Width;
                    node.height = info.Height;
                    node.getContext("2d")?.drawImage(
                        img,
                        col * info.Width,
                        row * info.Height,
                        info.Width,
                        info.Height,
                        0,
                        0,
                        node.width,
                        node.height,
                    );
                    node.hidden = false;
                    shown = true;
                } finally {
                    URL.revokeObjectURL(url);
                }
            };
            jobs.push(queued);
            dispatch();
        });
        observe.observe(node.parentElement!);
        return () => {
            observe.disconnect();
            cancel();
            node.hidden = true;
        };
    }, [
        client,
        path,
        col,
        row,
        info?.Height,
        info?.Width,
        info?.TileWidth,
        info?.TileHeight,
    ]);
    return target ? (
        <canvas className="home-frame" ref={canvas} hidden aria-hidden="true" />
    ) : null;
}

/** Hold the previous decoded frame through a quick change. Slow artwork gets its own placeholder. */
export function HeroBackdrop({
    client,
    path,
    hash,
}: {
    client: Jellyfin;
    path: string;
    hash?: string;
}) {
    const [layers, setLayers] = React.useState<{
        front?: string;
        back?: string;
    }>({});
    const visible = useRef<string | undefined>(undefined),
        urls = useRef(new Set<string>());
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
            if (!controller.signal.aborted) {
                visible.current = undefined;
                setLayers({});
                clean();
            }
        }, 700);
        async function load() {
            const response = await fetchMedia(client.account!, path, {
                signal: controller.signal,
            });
            const blob = await response.blob();
            if (controller.signal.aborted) return;
            const url = URL.createObjectURL(blob);
            urls.current.add(url);
            const image = new Image();
            image.src = url;
            try {
                await image.decode();
            } catch {
                urls.current.delete(url);
                URL.revokeObjectURL(url);
                return;
            }
            if (controller.signal.aborted) {
                urls.current.delete(url);
                URL.revokeObjectURL(url);
                return;
            }
            clearTimeout(slow);
            const previous = visible.current;
            visible.current = url;
            setLayers({ front: url, back: previous });
            fade = setTimeout(() => {
                setLayers({ front: url });
                clean(url);
            }, 230);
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
    return (
        <div className="home-backdrop">
            {!layers.front && <ArtPlaceholder hash={hash} />}
            {layers.back && <img key={layers.back} alt="" src={layers.back} />}
            {layers.front && (
                <img
                    className="home-backdrop-current"
                    key={layers.front}
                    alt=""
                    src={layers.front}
                />
            )}
        </div>
    );
}
