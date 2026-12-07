/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
export function heldSeekStep(heldMs: number, durationMs: number) {
    const tier =
        heldMs < 1500
            ? 10000
            : heldMs < 3000
              ? 30000
              : heldMs < 5000
                ? 60000
                : 120000;
    return durationMs > 0
        ? Math.min(tier, Math.max(10000, Math.floor(durationMs / 20)))
        : tier;
}
export function allowRepeat(repeats: number, last: number | null, now: number) {
    return repeats <= 0 || last === null || now < last || now - last >= 100;
}
export function playerBack(
    controls: boolean,
    hiddenAt: number | null,
    now: number,
) {
    if (controls) return "HideControls";
    return hiddenAt !== null && now >= hiddenAt && now - hiddenAt <= 3000
        ? "ShowControls"
        : "Exit";
}
export class BackPressGate {
    private path: "Key" | "System" | null = null;
    private last = 0;
    admit(path: "Key" | "System", now: number) {
        if (
            this.path &&
            this.path !== path &&
            now >= this.last &&
            now - this.last <= 250
        ) {
            this.path = null;
            return false;
        }
        this.path = path;
        this.last = now;
        return true;
    }
}

export const restoreLastControl = (hiddenAt: number | null, now: number) =>
    hiddenAt !== null && now >= hiddenAt && now - hiddenAt <= 30_000;
