/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */

// PLAY-63. Keep Kotlin Float rounding for geometry (including bar row boundaries).
// Luma statistics and row shares use double precision.
const f = Math.fround;

export class PictureBand {
    constructor(readonly top: number, readonly bottom: number) {
        this.top = f(top);
        this.bottom = f(bottom);
    }

    get height(): number { return f(this.bottom - this.top); }
    aspect(frameAspect: number): number { return f(f(frameAspect) / this.height); }
}

export class LumaFrame {
    constructor(readonly width: number, readonly height: number, readonly luma: ArrayLike<number>) {
        if (!Number.isInteger(width) || !Number.isInteger(height) ||
            width <= 0 || height <= 0 || luma.length !== width * height) {
            throw new Error("luma must hold width x height values");
        }
    }

    get(x: number, y: number): number { return this.luma[y * this.width + x]; }
}

function spread(frame: LumaFrame, y: number): number {
    let sum = 0, squares = 0;
    for (let x = 0; x < frame.width; x++) {
        const value = frame.get(x, y);
        sum += value;
        squares += value * value;
    }
    const mean = sum / frame.width;
    return Math.sqrt(Math.max(0, squares / frame.width - mean * mean));
}

function rowMean(frame: LumaFrame, y: number): number {
    let sum = 0;
    for (let x = 0; x < frame.width; x++) sum += frame.get(x, y);
    return sum / frame.width;
}

function rowChange(before: LumaFrame, after: LumaFrame, y: number): number {
    let sum = 0;
    for (let x = 0; x < after.width; x++) sum += Math.abs(after.get(x, y) - before.get(x, y));
    return sum;
}

// Each row can peak in a different pair of consecutive frames.
function rowMotion(frames: readonly LumaFrame[]): Float64Array {
    const result = new Float64Array(frames[0].height);
    for (let i = 1; i < frames.length; i++) {
        for (let y = 0; y < result.length; y++) {
            const sum = rowChange(frames[i - 1], frames[i], y);
            result[y] = Math.max(result[y], sum / frames[i].width);
        }
    }
    return result;
}

// For the picture itself, take the peak mean across the entire region.
function motion(frames: readonly LumaFrame[], from: number, until: number): number {
    if (until <= from) return 0;
    let most = 0;
    for (let i = 1; i < frames.length; i++) {
        let sum = 0;
        for (let y = from; y < until; y++) sum += rowChange(frames[i - 1], frames[i], y);
        most = Math.max(most, sum / ((until - from) * frames[i].width));
    }
    return most;
}

function outsideRows(top: number, bottom: number, height: number): number[] {
    const rows: number[] = [];
    for (let y = 0; y < top - 1; y++) rows.push(y);
    for (let y = bottom + 1; y < height; y++) rows.push(y);
    return rows;
}

const standardAspects = [f(16 / 9), f(4 / 3)];

export const PictureBandRules = {
    SAMPLE_WIDTH: 72,
    FLAT_SPREAD: 6,
    EDGE_STEP: 16,
    EDGE_SHARE: 0.8,
    FILLER_MAX: 48,
    MIN_ASPECT: 1.25,
    MAX_ASPECT: 2.5,
    MAX_PLAIN_INSIDE: 0.15,
    MIN_MOTION: 2,
    MAX_MOVING_OUTSIDE: 0.1,
    MIN_MOVING_GONE: 0.5,
    MAX_FRAME_ASPECT: f(0.9),
    SNAP: f(0.05),

    appliesTo(frameAspect: number): boolean {
        const a = f(frameAspect);
        return Number.isFinite(a) && a > f(0.2) && a < this.MAX_FRAME_ASPECT;
    },

    sampleHeight(frameAspect: number): number {
        const width = this.SAMPLE_WIDTH;
        return Math.max(width, Math.min(width * 4, Math.round(f(width / f(frameAspect)))));
    },

    find(frames: readonly LumaFrame[], frameAspect: number): PictureBand | null {
        frameAspect = f(frameAspect);
        if (frames.length < 2 || !this.appliesTo(frameAspect)) return null;
        const { width, height } = frames[0];
        if (frames.some(frame => frame.width !== width || frame.height !== height) ||
            height < 16 || width < 8) return null;

        const plain = Array.from({ length: height }, (_, y) =>
            frames.every(frame => spread(frame, y) < this.FLAT_SPREAD));
        const dark = plain.map((flat, y) =>
            flat && frames.every(frame => rowMean(frame, y) <= this.FILLER_MAX));
        const edgeShare = new Float64Array(height);
        for (let y = 1; y < height; y++) {
            let count = 0;
            for (let x = 0; x < width; x++) {
                if (frames.some(frame => Math.abs(frame.get(x, y) - frame.get(x, y - 1)) >= this.EDGE_STEP)) count++;
            }
            edgeShare[y] = count / width;
        }
        const moving = rowMotion(frames);
        const tops: number[] = [], bottoms: number[] = [];
        // Ignore the row immediately beside an edge, which may be blurred.
        for (let y = 2; y < height - 1; y++) {
            if (edgeShare[y] < this.EDGE_SHARE) continue;
            if (dark[y - 2] && !plain[y + 1]) tops.push(y);
            if (dark[y + 1] && !plain[y - 2]) bottoms.push(y);
        }
        let best: [number, number] | null = null;
        for (const top of tops) {
            for (const bottom of bottoms) {
                const rows = bottom - top;
                if (rows < Math.max(4, Math.floor(height / 10))) continue;
                if (best && rows <= best[1] - best[0]) continue;
                const aspect = f(f(frameAspect * height) / rows);
                if (aspect < this.MIN_ASPECT || aspect > this.MAX_ASPECT) continue;
                const inside = plain.slice(top + 1, bottom - 1);
                if (inside.filter(Boolean).length / Math.max(1, inside.length) > this.MAX_PLAIN_INSIDE) continue;
                if (motion(frames, top + 1, bottom - 1) < this.MIN_MOTION) continue;
                const outside = outsideRows(top, bottom, height);
                const count = outside.filter(y => moving[y] >= this.MIN_MOTION).length;
                if (count / Math.max(1, outside.length) > this.MAX_MOVING_OUTSIDE) continue;
                best = [top, bottom];
            }
        }
        return best ? this.snap(new PictureBand(best[0] / height, best[1] / height), frameAspect) : null;
    },

    barsGone(frames: readonly LumaFrame[], band: PictureBand): boolean {
        if (frames.length < 2) return false;
        const pair = frames.slice(-2);
        const newest = pair[1];
        const { height, width } = newest;
        if (pair[0].height !== height || pair[0].width !== width) return false;
        const top = Math.trunc(f(band.top * height));
        const bottom = Math.ceil(f(band.bottom * height));
        const moving = rowMotion(pair);
        const outside = outsideRows(top, bottom, height);
        if (!outside.length) return false;
        const picture = outside.filter(y =>
            moving[y] >= this.MIN_MOTION &&
            !(spread(newest, y) < this.FLAT_SPREAD && rowMean(newest, y) <= this.FILLER_MAX));
        return picture.length / outside.length >= this.MIN_MOVING_GONE;
    },

    snap(band: PictureBand, frameAspect: number): PictureBand {
        const aspect = band.aspect(frameAspect);
        const standard = standardAspects.find(a => f(Math.abs(f(aspect - a)) / a) <= this.SNAP);
        if (!standard) return band;
        const height = f(f(frameAspect) / standard);
        const centre = f(band.top + band.bottom) / 2;
        const top = Math.max(0, Math.min(f(centre - height / 2), f(1 - height)));
        return new PictureBand(top, top + height);
    },
} as const;

export class PictureBandWatch {
    static readonly WINDOW = 5;
    static readonly MIN_FRAMES = 3;
    static readonly AGREE = 2;
    static readonly NEAR = f(0.02);
    static readonly SAMPLE_EVERY_MS = 500;
    static readonly SAMPLE_SETTLED_MS = 2_000;
    static readonly QUICK_SAMPLES = 16;

    private readonly window: LumaFrame[] = [];
    private candidate: PictureBand | null = null;
    private candidateSeen = 0;
    private goneSeen = 0;
    private sampleCount = 0;
    private current: PictureBand | null = null;

    constructor(readonly frameAspect: number) {
        this.frameAspect = f(frameAspect);
    }

    get samples(): number { return this.sampleCount; }
    get band(): PictureBand | null { return this.current; }
    get applies(): boolean { return PictureBandRules.appliesTo(this.frameAspect); }

    offer(frame: LumaFrame): PictureBand | null {
        if (!this.applies) return null;
        const first = this.window[0];
        if (first && (first.width !== frame.width || first.height !== frame.height)) {
            this.window.length = 0;
        }
        let most = 0;
        for (let i = 0; i < frame.luma.length; i++) most = Math.max(most, frame.luma[i]);
        if (most <= PictureBandRules.FILLER_MAX) return this.current;
        this.sampleCount++;
        this.window.push(frame);
        while (this.window.length > PictureBandWatch.WINDOW) this.window.shift();
        if (this.window.length < PictureBandWatch.MIN_FRAMES) return this.current;

        const found = PictureBandRules.find(this.window, this.frameAspect);
        if (found) {
            this.goneSeen = 0;
            const same = this.candidate && this.near(this.candidate, found);
            this.candidateSeen = same ? this.candidateSeen + 1 : 1;
            this.candidate = found;
            if (this.candidateSeen >= PictureBandWatch.AGREE && (!this.current || !this.near(this.current, found))) {
                this.current = found;
            }
        } else {
            this.candidateSeen = 0;
            this.candidate = null;
            if (this.current && PictureBandRules.barsGone(this.window, this.current)) {
                this.goneSeen++;
                if (this.goneSeen >= PictureBandWatch.AGREE) {
                    this.current = null;
                    this.goneSeen = 0;
                }
            } else {
                this.goneSeen = 0;
            }
        }
        return this.current;
    }

    private near(a: PictureBand, b: PictureBand): boolean {
        return Math.abs(f(a.top - b.top)) <= PictureBandWatch.NEAR &&
            Math.abs(f(a.bottom - b.bottom)) <= PictureBandWatch.NEAR;
    }
}

/** Whole decoded frame [left, top, width, height] as focus moves to the band. */
/** How far past the band a zoom goes, so a half-row edge error or a soft edge row never shows as a dark line (PLAY-63). */
export const PICTURE_ZOOM_OVERSCAN = f(1.025);

export function pictureZoomFrame(
    containerWidth: number,
    containerHeight: number,
    frameWidth: number,
    frameHeight: number,
    band: PictureBand | null,
    progress: number,
): [number, number, number, number] {
    const cw = f(containerWidth), ch = f(containerHeight);
    const fw = f(frameWidth), fh = f(frameHeight);
    if (cw <= 0 || ch <= 0 || fw <= 0 || fh <= 0) return [0, 0, cw, ch];
    const fit = Math.min(f(cw / fw), f(ch / fh));
    const p = band ? Math.max(0, Math.min(1, f(progress))) : 0;
    const zoom = band ? f(Math.min(f(cw / fw), f(ch / f(fh * band.height))) * PICTURE_ZOOM_OVERSCAN) : fit;
    const scale = f(fit + f(f(zoom - fit) * p));
    const width = f(fw * scale), height = f(fh * scale);
    const centre = band ? f(band.top + band.bottom) / 2 : 0.5;
    const focus = f(0.5 + f(f(centre - 0.5) * p));
    return [f((cw - width) / 2), f(ch / 2 - f(focus * height)), width, height];
}

/** Which way a phone holds the player for a picture (TOUCH-10). */
export type PictureOrientation = "portrait" | "landscape";

/**
 * TOUCH-10 with PLAY-63: the shape the viewer sees decides. A frame of
 * `frameAspect` (displayed width / height) narrower than square plays upright;
 * one zoomed to its wide `band` plays as the band does. Whole frame on a zoomed
 * clip (`zoomed` false) is the tall frame again. Null while the shape is unknown.
 */
export function pictureOrientation(
    frameAspect: number | null | undefined,
    band: PictureBand | null,
    zoomed: boolean,
): PictureOrientation | null {
    if (frameAspect == null || !Number.isFinite(frameAspect) || frameAspect <= 0) return null;
    const shown = zoomed && band && band.height > 0 ? band.aspect(frameAspect) : f(frameAspect);
    return shown < 1 ? "portrait" : "landscape";
}

/**
 * The shape a frame shows at, width over height: `width` x `height` stored
 * pixels of `pixelRatio` (width / height of one pixel), turned by
 * `rotationDegrees` for display. A quarter turn either way (90, 270, -90) swaps
 * the sides, so a phone's upright clip stored as 1920x1080 with a 90 tag is
 * tall. Null when the size isn't known.
 */
export function frameDisplayAspect(
    width: number | null | undefined,
    height: number | null | undefined,
    pixelRatio = 1,
    rotationDegrees: number | null | undefined = 0,
): number | null {
    if (width == null || height == null || width <= 0 || height <= 0) return null;
    const ratio = Number.isFinite(pixelRatio) && pixelRatio > 0 ? f(pixelRatio) : 1;
    const stored = f(f(width * ratio) / height);
    const turned = ((((rotationDegrees ?? 0) % 360) + 360) % 360);
    return turned === 90 || turned === 270 ? f(1 / stored) : stored;
}
