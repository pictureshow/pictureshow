/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
// TOUCH-10 in the web player: the orientation lock fullscreen allows, owned only
// while fullscreen lasts.
import type { PictureOrientation } from "../core/src/picture-band";

export type OrientationApi = {
    lock?: (value: string) => Promise<void>;
    unlock?: () => void;
};

export class PlayerOrientationLock {
    /** A lock this player took and hasn't given back. */
    owned = false;
    /** The viewer chose a way with the toggle: the picture no longer decides. */
    viewerTurned = false;
    private generation = 0;

    constructor(
        private readonly api: () => OrientationApi | undefined,
        private readonly fullscreen: () => boolean,
    ) {}

    /** Lock to the picture's way; nothing while not fullscreen or after the viewer's own choice. */
    follow(turn: PictureOrientation | null): Promise<boolean> {
        if (!turn || this.viewerTurned) return Promise.resolve(false);
        return this.take(turn);
    }

    /** The viewer's toggle. Throws when the browser refuses, so the caller can say so. */
    async choose(turn: PictureOrientation): Promise<boolean> {
        this.viewerTurned = true;
        const api = this.api();
        if (!api?.lock) throw new Error("orientation lock unavailable");
        const generation = ++this.generation;
        await api.lock(turn);
        return this.claim(generation);
    }

    /** Fullscreen changed; leaving it gives the lock back and voids any lock still pending. */
    fullscreenChanged(active: boolean) {
        if (active) return;
        this.generation++;
        this.release();
    }

    /** Give back a lock this player owns (fullscreen over, the player closing). */
    release() {
        if (!this.owned) return;
        this.owned = false;
        this.api()?.unlock?.();
    }

    private async take(turn: PictureOrientation): Promise<boolean> {
        const api = this.api();
        if (!api?.lock || !this.fullscreen()) return false;
        const generation = ++this.generation;
        try {
            await api.lock(turn);
        } catch {
            return false;
        }
        return this.claim(generation);
    }

    /**
     * A lock that resolved after fullscreen ended is given straight back; one a
     * newer request overtook leaves the decision to that request.
     */
    private claim(generation: number): boolean {
        if (!this.fullscreen()) {
            this.owned = false;
            this.api()?.unlock?.();
            return false;
        }
        if (generation !== this.generation) return false;
        this.owned = true;
        return true;
    }
}
