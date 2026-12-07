/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
import { test, expect } from "@playwright/test";
import { fixture, isHomeLatest, signIn } from "./fixtures";

test("Continue watching receives focus while Latest is held; rail Back restores the exact card", async ({
    page,
}) => {
    await page.setViewportSize({ width: 1440, height: 900 });
    await fixture(page);
    let release!: () => void;
    const hold = new Promise<void>((r) => {
        release = r;
    });
    await page.route("https://jellyfin.example/Items?**", async (route) => {
        if (isHomeLatest(new URL(route.request().url()))) await hold;
        await route.fallback();
    });
    try {
        await signIn(page);
        const resume = page.locator('[data-focus="resume:movie"]'),
            next = page.locator('[data-focus="next:episode"]');
        await expect(resume).toBeFocused();
        await expect(page.locator('[data-shelf="watching"]')).toContainText(
            "A Quiet Morning",
        );
        await page.keyboard.press("ArrowRight");
        await expect(next).toBeFocused();
        release();
        await expect(
            page.locator('[data-focus="latest:library:movie"]'),
        ).toBeVisible();
        await expect(next).toBeFocused();
        await page.keyboard.press("ArrowUp");
        await expect(
            page.locator('.root-navigation [data-root="search"]'),
        ).toBeFocused();
        await page.keyboard.press("Escape");
        await expect(next).toBeFocused();
        await expect(next).toBeInViewport({ ratio: 1 });
    } finally {
        release();
    }
});
