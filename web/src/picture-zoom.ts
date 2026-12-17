/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
// PLAY-63 in the web player: find a wide picture saved inside a tall frame while
// the video plays, and zoom the video box until that picture fills the screen.
import { useEffect, useReducer, useRef, type RefObject } from "react";
import {
    LumaFrame,
    PictureBand,
    PictureBandRules,
    PictureBandWatch,
    pictureZoomFrame,
} from "../core/src/picture-band";

/** How long the picture takes to zoom in or out. */
export const PICTURE_ZOOM_MS = 450;
/** Copies that fail in a row (a canvas tainted by a stream without CORS, say) before the watch gives up. */
export const PICTURE_COPY_FAILURES = 5;
const SAME_SHAPE = 0.02;

/**
 * PLAY-63 for one viewing: the band the watch has found, and whether the
 * picture is zoomed to it. The viewer's own choice holds for the rest of the
 * viewing; until then the watch decides.
 */
export class PictureZoomState {
    /** Kept after a zoom out, so the control can zoom back in. */
    band: PictureBand | null = null;
    /** Whether the watch currently wants the zoom. */
    automatic = false;
    /** The viewer's choice for this viewing, once they make one. */
    chosen: boolean | null = null;
    watch: PictureBandWatch | null = null;

    get zoomed(): boolean {
        return this.band !== null && (this.chosen ?? this.automatic);
    }
    /** A zoom control belongs in the controls only once a band has been seen. */
    get offered(): boolean {
        return this.band !== null;
    }
    decide(found: PictureBand | null): void {
        if (found) this.band = found;
        this.automatic = found !== null;
    }
    choose(zoom: boolean): void {
        this.chosen = zoom;
    }
    toggle(): void {
        this.choose(!this.zoomed);
    }
    /**
     * A new picture shape (a different video): start over. A quality change
     * rounds the frame to new even sizes, which moves the aspect a little; that
     * is the same picture, so the band and the viewer's choice stay.
     */
    restart(frameAspect: number): void {
        const current = this.watch?.frameAspect;
        if (
            current !== undefined &&
            Math.abs(current - frameAspect) <= current * SAME_SHAPE
        )
            return;
        this.watch = new PictureBandWatch(frameAspect);
        this.band = null;
        this.automatic = false;
    }
    /** No zoom on this path (subtitles burned into the frame): forget the band so no control shows. */
    clear(): void {
        this.watch = null;
        this.band = null;
        this.automatic = false;
    }
}

/** Grey from RGBA with BT.601 weights; the band rules only compare values. */
export function lumaFrame(
    width: number,
    height: number,
    rgba: ArrayLike<number>,
): LumaFrame {
    const luma = new Uint8Array(width * height);
    for (let i = 0, p = 0; i < luma.length; i++, p += 4)
        luma[i] = Math.floor(
            (rgba[p] * 299 + rgba[p + 1] * 587 + rgba[p + 2] * 114) / 1000,
        );
    return new LumaFrame(width, height, luma);
}

/** FastOutSlowIn, cubic-bezier(0.4, 0, 0.2, 1), the curve Android's zoom uses. */
export function fastOutSlowIn(t: number): number {
    if (t <= 0) return 0;
    if (t >= 1) return 1;
    const bez = (a: number, b: number, s: number) =>
        3 * a * s * (1 - s) ** 2 + 3 * b * s * s * (1 - s) + s ** 3;
    let lo = 0,
        hi = 1,
        s = t;
    for (let i = 0; i < 24; i++) {
        s = (lo + hi) / 2;
        if (bez(0.4, 0.2, s) < t) lo = s;
        else hi = s;
    }
    return bez(0, 1, s);
}

export interface PictureZoom {
    offered: boolean;
    zoomed: boolean;
    /** The picture's band once found (TOUCH-10 turns a phone to it while zoomed). */
    band: PictureBand | null;
    toggle(): void;
    /** Where the band sits on screen right now (viewport px), while zoomed; subtitles keep inside it. */
    visibleBand(): { top: number; bottom: number } | null;
}

/**
 * Watches the playing <video> for a band and lays the video box out around it.
 * [enabled] is false where a zoom would cut subtitles off (the server burns
 * them into the frame), so the band is forgotten and no control shows.
 */
export function usePictureZoom(
    video: RefObject<HTMLVideoElement | null>,
    container: RefObject<HTMLElement | null>,
    enabled: boolean,
): PictureZoom {
    const state = useRef(new PictureZoomState()).current;
    const [, render] = useReducer((n: number) => n + 1, 0);
    const progress = useRef(0);
    const size = useRef<[number, number]>([0, 0]);

    // The sampler: a 72-px-wide grey copy of the playing picture, at the watch's pace.
    useEffect(() => {
        if (!enabled) {
            if (state.watch || state.band) {
                state.clear();
                render();
            }
            return;
        }
        const canvas = document.createElement("canvas");
        const context = canvas.getContext("2d", { willReadFrequently: true });
        if (!context) return;
        let failures = 0,
            timer: ReturnType<typeof setTimeout> | undefined,
            stopped = false;
        const schedule = () => {
            const watch = state.watch;
            const quick =
                !watch ||
                (watch.applies &&
                    watch.band === null &&
                    watch.samples < PictureBandWatch.QUICK_SAMPLES);
            timer = setTimeout(
                tick,
                quick
                    ? PictureBandWatch.SAMPLE_EVERY_MS
                    : PictureBandWatch.SAMPLE_SETTLED_MS,
            );
        };
        const tick = () => {
            // Once the viewer has chosen, the choice holds for this viewing.
            if (stopped || state.chosen !== null) return;
            const media = video.current;
            const aspect = media ? media.videoWidth / media.videoHeight : NaN;
            if (!media || !Number.isFinite(aspect) || aspect <= 0)
                return schedule();
            const before = state.band;
            state.restart(aspect);
            if (state.band !== before) render();
            const watch = state.watch!;
            if (
                !watch.applies ||
                media.paused ||
                media.ended ||
                media.seeking ||
                media.readyState < 2 ||
                document.hidden
            )
                return schedule();
            const width = PictureBandRules.SAMPLE_WIDTH,
                height = PictureBandRules.sampleHeight(aspect);
            let pixels: Uint8ClampedArray;
            try {
                if (canvas.width !== width) canvas.width = width;
                if (canvas.height !== height) canvas.height = height;
                context.drawImage(media, 0, 0, width, height);
                pixels = context.getImageData(0, 0, width, height).data;
            } catch {
                // A stream the page may not read (no CORS) never zooms.
                if (++failures >= PICTURE_COPY_FAILURES) {
                    console.info(
                        "PictureshowPlayback picture-zoom copies failing; no zoom for this viewing",
                    );
                    return;
                }
                return schedule();
            }
            failures = 0;
            const found = watch.offer(lumaFrame(width, height, pixels));
            const was = [state.band, state.automatic];
            if (state.chosen === null) state.decide(found);
            if (was[0] !== state.band || was[1] !== state.automatic) render();
            schedule();
        };
        schedule();
        return () => {
            stopped = true;
            if (timer !== undefined) clearTimeout(timer);
        };
    }, [enabled]);

    const band = enabled ? state.band : null;
    const zoomed = enabled && state.zoomed;

    // The layout: the video box moves between the fitted frame and the band
    // filling the screen, 450 ms FastOutSlowIn. Sized (not scaled) so native
    // subtitle cues keep their own size.
    useEffect(() => {
        const media = video.current,
            box = container.current;
        if (!media || !box) return;
        const place = (p: number) => {
            // A quality change empties the element for a moment; keep the last
            // picture size rather than jumping to the whole frame and back.
            if (media.videoWidth && media.videoHeight)
                size.current = [media.videoWidth, media.videoHeight];
            const [w, h] = size.current;
            if (!band || !w || !h) {
                media.style.removeProperty("inset");
                for (const key of ["left", "top", "width", "height"])
                    media.style.removeProperty(key);
                return;
            }
            const [left, top, width, height] = pictureZoomFrame(
                box.clientWidth,
                box.clientHeight,
                w,
                h,
                band,
                p,
            );
            media.style.inset = "auto";
            media.style.left = `${left}px`;
            media.style.top = `${top}px`;
            media.style.width = `${width}px`;
            media.style.height = `${height}px`;
        };
        const target = zoomed ? 1 : 0;
        const from = progress.current;
        let frame: number | undefined;
        if (from === target) place(target);
        else {
            const started = performance.now();
            const step = (now: number) => {
                const t = Math.min(1, (now - started) / PICTURE_ZOOM_MS);
                progress.current = from + (target - from) * fastOutSlowIn(t);
                place(progress.current);
                frame = t < 1 ? requestAnimationFrame(step) : undefined;
            };
            place(from);
            frame = requestAnimationFrame(step);
        }
        const again = () => place(progress.current);
        const observer =
            typeof ResizeObserver === "undefined"
                ? undefined
                : new ResizeObserver(again);
        observer?.observe(box);
        media.addEventListener("resize", again);
        return () => {
            if (frame !== undefined) cancelAnimationFrame(frame);
            observer?.disconnect();
            media.removeEventListener("resize", again);
        };
    }, [band, zoomed]);

    useEffect(
        () => () => {
            const media = video.current;
            if (!media) return;
            for (const key of ["inset", "left", "top", "width", "height"])
                media.style.removeProperty(key);
        },
        [],
    );

    return {
        offered: band !== null,
        zoomed,
        band,
        toggle() {
            state.toggle();
            render();
        },
        visibleBand() {
            const media = video.current,
                box = container.current;
            if (!zoomed || !band || !media || !box) return null;
            const rect = media.getBoundingClientRect(),
                outer = box.getBoundingClientRect();
            return {
                top: Math.max(outer.top, rect.top + band.top * rect.height),
                bottom: Math.min(
                    outer.bottom,
                    rect.top + band.bottom * rect.height,
                ),
            };
        },
    };
}
