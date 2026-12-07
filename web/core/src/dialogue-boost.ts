/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
export const dialogueModes = ["Off", "Dialogue", "Night"] as const;
export type DialogueMode = (typeof dialogueModes)[number];
export const ceilingDbtp = -1.5;
export const tunings = {
    Dialogue: {
        threshold: -26,
        knee: 8,
        ratio: 2,
        makeupDb: 3,
        speech: 4,
        bass: -2,
    },
    Night: {
        threshold: -34,
        knee: 10,
        ratio: 4,
        makeupDb: 12,
        speech: 5,
        bass: -5,
    },
};
export function boostAvailability(encoded: boolean, supported: boolean) {
    return !supported ? "Unsupported" : encoded ? "Passthrough" : "Applies";
}
export function compressorGainDb(level: number, t: typeof tunings.Dialogue) {
    const over = level - t.threshold,
        half = t.knee / 2,
        slope = 1 / t.ratio - 1;
    if (over <= -half) return 0;
    if (over >= half) return slope * over;
    return (slope * (over + half) ** 2) / (2 * t.knee);
}
