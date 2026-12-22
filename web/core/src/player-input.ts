/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
/** `baseMs` is the viewer's own skip (SET-25): the first step, and the least a held one goes. */
export function heldSeekStep(
    heldMs: number,
    durationMs: number,
    baseMs = 10000,
) {
    const tier =
        heldMs < 1500
            ? baseMs
            : heldMs < 3000
              ? Math.max(baseMs, 30000)
              : heldMs < 5000
                ? Math.max(baseMs, 60000)
                : 120000;
    return durationMs > 0
        ? Math.min(tier, Math.max(baseMs, Math.floor(durationMs / 20)))
        : tier;
}
export function allowRepeat(repeats: number, last: number | null, now: number) {
    return repeats <= 0 || last === null || now < last || now - last >= 100;
}
/** PLAY-05: Back with the controls up hides them; with them down it leaves. */
export function playerBack(controls: boolean) {
    return controls ? "HideControls" : "Exit";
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
