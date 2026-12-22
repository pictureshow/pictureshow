/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */

export type LayoutRect = {
    left: number;
    top: number;
    right: number;
    bottom: number;
};

export type IntOffset = {
    x: number;
    y: number;
};

function rectWidth(r: LayoutRect): number {
    return r.right - r.left;
}

function rectHeight(r: LayoutRect): number {
    return r.bottom - r.top;
}

function rectOverlaps(a: LayoutRect, b: LayoutRect): boolean {
    return (
        a.right > b.left &&
        b.right > a.left &&
        a.bottom > b.top &&
        b.bottom > a.top
    );
}

function rectIntersect(a: LayoutRect, b: LayoutRect): LayoutRect {
    return {
        left: Math.max(a.left, b.left),
        top: Math.max(a.top, b.top),
        right: Math.min(a.right, b.right),
        bottom: Math.min(a.bottom, b.bottom),
    };
}

function rectInflate(r: LayoutRect, delta: number): LayoutRect {
    return {
        left: r.left - delta,
        top: r.top - delta,
        right: r.right + delta,
        bottom: r.bottom + delta,
    };
}

function clamp(value: number, min: number, max: number): number {
    return Math.max(min, Math.min(max, value));
}

export function touchTransportPlacement(
    width: number,
    height: number,
    panelHeight: number,
    video: LayoutRect,
    blockers: LayoutRect[],
    transportWidth: number,
    transportHeight: number,
    safeArea: LayoutRect = { left: 0, top: 0, right: width, bottom: height },
    clearance = 0,
): IntOffset {
    const bottom = Math.max(0, height - panelHeight);
    const left = clamp(safeArea.left, 0, width);
    const top = clamp(safeArea.top, 0, bottom);
    const viewport: LayoutRect = {
        left,
        top,
        right: clamp(safeArea.right, left, width),
        bottom: clamp(safeArea.bottom, top, bottom),
    };
    const frame = rectOverlaps(video, viewport)
        ? rectIntersect(video, viewport)
        : viewport;
    const preferredX = (frame.left + frame.right) / 2;
    const preferredY = (frame.top + frame.bottom) / 2;
    const halfWidth = transportWidth / 2;
    const halfHeight = transportHeight / 2;
    const pad = Math.max(0, clearance);

    const place = (area: LayoutRect): { x: number; y: number } | null => {
        let free: LayoutRect[] = [area];
        for (const bounds of blockers) {
            const blocker = rectInflate(bounds, pad);
            const next: LayoutRect[] = [];
            for (const room of free) {
                if (!rectOverlaps(room, blocker)) {
                    next.push(room);
                } else {
                    const overlap = rectIntersect(room, blocker);
                    next.push(
                        { left: room.left, top: room.top, right: overlap.left, bottom: room.bottom },
                        { left: overlap.right, top: room.top, right: room.right, bottom: room.bottom },
                        { left: room.left, top: room.top, right: room.right, bottom: overlap.top },
                        { left: room.left, top: overlap.bottom, right: room.right, bottom: room.bottom },
                    );
                }
            }
            free = next.filter(
                (r) =>
                    rectWidth(r) >= transportWidth &&
                    rectHeight(r) >= transportHeight,
            );
        }
        const candidates = free
            .filter(
                (r) =>
                    rectWidth(r) >= transportWidth &&
                    rectHeight(r) >= transportHeight,
            )
            .map((r) => {
                const x = clamp(preferredX, r.left + halfWidth, r.right - halfWidth);
                const minY = r.top + halfHeight;
                const maxY = r.bottom - halfHeight;
                const y =
                    clearance > 0 && (preferredY < minY || preferredY > maxY)
                        ? (r.top + r.bottom) / 2
                        : clamp(preferredY, minY, maxY);
                return { x, y };
            });
        if (!candidates.length) return null;
        let best = candidates[0];
        let bestDist =
            (best.x - preferredX) ** 2 + (best.y - preferredY) ** 2;
        for (let i = 1; i < candidates.length; i++) {
            const c = candidates[i];
            const dist = (c.x - preferredX) ** 2 + (c.y - preferredY) ** 2;
            if (dist < bestDist) {
                best = c;
                bestDist = dist;
            }
        }
        return best;
    };

    const center = place(frame) ?? place(viewport) ?? {
        x: preferredX,
        y: preferredY,
    };
    return {
        x: Math.round(center.x - width / 2),
        y: Math.max(0, Math.round(center.y - halfHeight)),
    };
}
