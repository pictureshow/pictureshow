/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */

export type SeekPreviewMode = "Off" | "Keyframes" | "Exact";

export type PreviewGrid = {
    tileWidth: number;
    tileHeight: number;
};

export type PreviewOptions = {
    keyframeOnly: boolean | null;
    grid: PreviewGrid;
    intervalMs: number;
};

export type PreviewLibrary = {
    id: string;
    name: string;
    collectionType: string | null;
    enabled: boolean;
};

export type PreviewItem = {
    runTimeTicks: number | null;
    videoType: string | null;
    grids: PreviewGrid[];
};

export type PreviewProgress = {
    eligible: number;
    made: number;
    exact: number;
};

export type PreviewSnapshot = {
    epochMs: number;
    done: number;
};

const VIDEO_COLLECTIONS = new Set([
    "movies",
    "tvshows",
    "homevideos",
    "musicvideos",
    "mixed",
]);

const DISC_TYPES = new Set(["iso", "dvd", "bluray"]);

function sameGrid(a: PreviewGrid, b: PreviewGrid): boolean {
    return a.tileWidth === b.tileWidth && a.tileHeight === b.tileHeight;
}

export const SeekPreviewPolicy = {
    JELLYFIN_GRID: { tileWidth: 10, tileHeight: 10 } as PreviewGrid,
    UPGRADE_GRID: { tileWidth: 8, tileHeight: 8 } as PreviewGrid,

    isVideoLibrary(collectionType?: string | null): boolean {
        if (!collectionType || !collectionType.trim()) return true;
        return VIDEO_COLLECTIONS.has(collectionType.toLowerCase());
    },

    mode(options: PreviewOptions, libraries: PreviewLibrary[]): SeekPreviewMode {
        if (!libraries.some((l) => l.enabled && this.isVideoLibrary(l.collectionType))) {
            return "Off";
        }
        return options.keyframeOnly === true ? "Keyframes" : "Exact";
    },

    upgradeGrid(current: PreviewGrid): PreviewGrid {
        return sameGrid(current, this.JELLYFIN_GRID)
            ? { ...this.UPGRADE_GRID }
            : { ...this.JELLYFIN_GRID };
    },

    optionsFor(
        target: SeekPreviewMode,
        current: PreviewOptions,
        currentMode: SeekPreviewMode,
    ): PreviewOptions {
        switch (target) {
            case "Off":
                return { ...current, grid: { ...current.grid } };
            case "Keyframes":
                return current.keyframeOnly === null
                    ? { ...current, grid: { ...current.grid } }
                    : { ...current, keyframeOnly: true, grid: { ...current.grid } };
            case "Exact":
                switch (currentMode) {
                    case "Exact":
                        return { ...current, grid: { ...current.grid } };
                    case "Keyframes":
                        return {
                            ...current,
                            keyframeOnly: false,
                            grid: this.upgradeGrid(current.grid),
                        };
                    case "Off":
                        return {
                            ...current,
                            keyframeOnly: current.keyframeOnly === null ? null : false,
                            grid: { ...current.grid },
                        };
                }
        }
    },

    eligible(item: PreviewItem, intervalMs: number): boolean {
        const ticks = item.runTimeTicks;
        if (ticks == null) return false;
        if (item.videoType && DISC_TYPES.has(item.videoType.toLowerCase())) {
            return false;
        }
        return ticks > 0 && ticks >= intervalMs * 10_000;
    },

    progress(
        items: PreviewItem[],
        options: PreviewOptions,
        mode: SeekPreviewMode,
    ): PreviewProgress {
        const eligibleItems = items.filter((item) =>
            this.eligible(item, options.intervalMs),
        );
        return {
            eligible: eligibleItems.length,
            made: eligibleItems.filter((item) => item.grids.length > 0).length,
            exact:
                mode === "Exact"
                    ? eligibleItems.filter((item) =>
                          item.grids.some((g) => sameGrid(g, options.grid)),
                      ).length
                    : 0,
        };
    },

    percent(done: number, total: number): number | null {
        if (total <= 0) return null;
        const clamped = Math.max(0, Math.min(total, done));
        return Math.floor((clamped * 100) / total);
    },

    done(progress: PreviewProgress, mode: SeekPreviewMode): number {
        return mode === "Exact" ? progress.exact : progress.made;
    },

    keptSnapshot(
        stored: PreviewSnapshot | null,
        storedMode: SeekPreviewMode | null,
        mode: SeekPreviewMode,
        now: PreviewSnapshot,
    ): PreviewSnapshot {
        if (
            stored === null ||
            storedMode !== mode ||
            now.done < stored.done ||
            now.epochMs - stored.epochMs > 14 * 86_400_000
        ) {
            return now;
        }
        return stored;
    },

    daysLeft(
        earlier: PreviewSnapshot | null,
        now: PreviewSnapshot,
        remaining: number,
    ): number | null {
        if (remaining <= 0) return 0;
        if (earlier === null) return null;
        const days = (now.epochMs - earlier.epochMs) / 86_400_000;
        const gained = now.done - earlier.done;
        if (days < 0.75 || gained <= 0) return null;
        return Math.ceil(remaining / (gained / days));
    },
};
