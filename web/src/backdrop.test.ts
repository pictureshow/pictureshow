/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
import { describe, expect, it } from "vitest";
import { contrast, luminance, shadeNeeded } from "./backdrop";
import { logoSize, measureLetters } from "./title-logo";

const page: [number, number, number] = [16, 18, 27],
    white: [number, number, number] = [245, 246, 250],
    fill = (...rgb: number[]) =>
        Array.from({ length: 100 }, () => [...rgb, 255]).flat();

describe("words over a picture", () => {
    it("darkens a dark picture as little as it may", () => {
        expect(shadeNeeded(fill(10, 10, 10), page, white)).toBe(0.3);
    });
    it("darkens a bright one until the words can be read, and no further", () => {
        const share = shadeNeeded(fill(200, 200, 200), page, white),
            behind = (s: number) =>
                luminance(
                    ...(page.map((c) => 200 * (1 - s) + c * s) as typeof page),
                );
        expect(share).toBeGreaterThan(0.3);
        expect(
            contrast(behind(share), luminance(...white)),
        ).toBeGreaterThanOrEqual(4.5);
        expect(
            contrast(behind(share - 0.02), luminance(...white)),
        ).toBeLessThan(4.5);
    });
    it("goes by the brightest fiftieth, not the average", () => {
        const mostlyDark = [
            ...fill(0, 0, 0).slice(0, 392),
            ...fill(255, 255, 255).slice(0, 8),
        ];
        expect(shadeNeeded(mostlyDark, page, white)).toBeGreaterThan(0.5);
    });
});

describe("a title's own letters", () => {
    it("gives a wide logo and a tall one the same area, inside the limits", () => {
        const fit = { area: 40000, width: 560, height: 220 },
            wide = logoSize(4, fit),
            tall = logoSize(1, fit);
        expect(wide.width * wide.height).toBeCloseTo(40000);
        expect(tall.width * tall.height).toBeCloseTo(40000);
        expect(logoSize(20, fit).width).toBe(560);
        expect(logoSize(0.2, fit).height).toBeCloseTo(220);
    });
    it("measures them inside their empty edges", () => {
        const pixels = new Array(10 * 10 * 4).fill(0);
        for (const [x, y] of [
            [3, 4],
            [6, 5],
        ])
            pixels.splice(4 * (y * 10 + x), 4, 255, 255, 255, 255);
        const found = measureLetters(pixels, 10, 10);
        expect(found).toMatchObject({
            left: 0.3,
            top: 0.4,
            width: 0.4,
            height: 0.2,
        });
        expect(found!.bright).toBeCloseTo(1);
        expect(measureLetters(new Array(400).fill(0), 10, 10)).toBeUndefined();
    });
});
