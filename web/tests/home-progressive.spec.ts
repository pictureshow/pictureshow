/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
import { test, expect } from "@playwright/test";
import { episode, fixture, isHomeLatest, movie, signIn } from "./fixtures";

test("Continue watching first shows the dated next episode and reuses its date on reload", async ({
    page,
}) => {
    await fixture(page);
    let dateReads = 0;
    await page.route(
        (url) =>
            ["/UserItems/Resume", "/Shows/NextUp", "/Items"].includes(
                url.pathname,
            ),
        async (route) => {
            const url = new URL(route.request().url());
            let items;
            if (url.pathname === "/UserItems/Resume") {
                items = [
                    {
                        ...movie,
                        UserData: {
                            ...movie.UserData,
                            LastPlayedDate: "2026-12-16T21:00:00.1234567Z",
                        },
                    },
                ];
            } else if (url.pathname === "/Shows/NextUp") {
                items = [{ ...episode, UserData: {}, IndexNumber: 2 }];
            } else if (url.searchParams.get("sortBy") === "DatePlayed") {
                expect(Object.fromEntries(url.searchParams)).toMatchObject({
                    parentId: episode.SeriesId,
                    includeItemTypes: "Episode",
                    recursive: "true",
                    sortOrder: "Descending",
                    limit: "1",
                    enableUserData: "true",
                    fields: "",
                    enableImages: "false",
                    enableTotalRecordCount: "false",
                    userId: "viewer",
                });
                dateReads++;
                items = [
                    {
                        Id: "previous",
                        UserData: {
                            LastPlayedDate: "2026-12-16T21:00:00.1234568Z",
                        },
                    },
                ];
            } else {
                return route.fallback();
            }
            return route.fulfill({
                json: { Items: items },
                headers: { "access-control-allow-origin": "*" },
            });
        },
    );
    await page.addInitScript(() => {
        const observer = new MutationObserver(() => {
            const cards = document.querySelectorAll<HTMLElement>(
                '[data-shelf="watching"] [data-focus]',
            );
            if (cards.length) {
                document.documentElement.dataset.firstWatching = [...cards]
                    .map((card) => card.dataset.focus)
                    .join(",");
                observer.disconnect();
            }
        });
        observer.observe(document, { childList: true, subtree: true });
    });
    const verify = async () => {
        await expect(page.locator("html")).toHaveAttribute(
            "data-first-watching",
            "next:episode,resume:movie",
        );
        await expect(
            page.locator('[data-shelf="watching"] [data-focus]').first(),
        ).toHaveAttribute("data-focus", "next:episode");
        expect(dateReads).toBe(1);
    };
    await signIn(page);
    await verify();
    await page.reload();
    await verify();
});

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

test("wide Home has a full-bleed hero, compact wide cards, and a focus-expanding rail", async ({
    page,
}) => {
    await page.setViewportSize({ width: 1350, height: 900 });
    await fixture(page);
    await page.route("https://jellyfin.example/UserItems/Resume?**", (route) =>
        route.fulfill({
            contentType: "application/json",
            headers: { "access-control-allow-origin": "*" },
            body: JSON.stringify({
                Items: Array.from({ length: 5 }, (_, index) => ({
                    ...movie,
                    Id: `movie-${index}`,
                    Name: `Picture ${index + 1}`,
                    LibraryName: "Movies",
                })),
            }),
        }),
    );
    await page.mouse.move(0, 0);
    await signIn(page);
    await expect(page.locator(".app-header.home-header")).toBeHidden();
    await expect(page.locator(".catalog-home-heading")).toHaveCount(0);
    await expect(page.locator('[data-focus="home-search"]')).toHaveCount(0);
    await expect(page.locator('[data-focus="home-settings"]')).toHaveCount(0);
    await expect(page.locator(".home-row-link").first()).toHaveCSS(
        "border-top-style",
        "none",
    );

    const geometry = await page.evaluate(() => {
        const hero = document
            .querySelector(".home-hero")!
            .getBoundingClientRect();
        const rail = document
            .querySelector(".root-navigation")!
            .getBoundingClientRect();
        const heading = document
            .querySelector(".home-page .catalog-shelf h2")!
            .getBoundingClientRect();
        const list = document
            .querySelector('[data-shelf="watching"]')!
            .getBoundingClientRect();
        const cards = [
            ...document.querySelectorAll(
                '[data-shelf="watching"] > li .catalog-art',
            ),
        ].map((node) => node.getBoundingClientRect());
        const state = document.querySelector(
            ".home-page .catalog-resume-shelf .catalog-card-state",
        )!;
        const progressNode = document.querySelector(
            ".home-page .catalog-resume-shelf progress",
        )!;
        const progress = progressNode.getBoundingClientRect();
        return {
            heroLeft: hero.left,
            heroTop: hero.top,
            heroRight: hero.right,
            railRight: rail.right,
            railWidth: rail.width,
            headingGap: cards[0].top - heading.bottom,
            aspect: cards[0].width / cards[0].height,
            fullCards: cards.filter(
                (card) =>
                    card.left >= list.left - 1 && card.right <= list.right + 1,
            ).length,
            peeks: cards.some(
                (card) => card.left < list.right && card.right > list.right + 1,
            ),
            stateDisplay: getComputedStyle(state).display,
            progressHeight: progress.height,
            progressTrack: getComputedStyle(progressNode).backgroundColor,
        };
    });
    expect(geometry.heroLeft).toBe(geometry.railRight);
    expect(geometry.heroTop).toBe(0);
    expect(geometry.heroRight).toBe(1350);
    expect(geometry.railWidth).toBeLessThanOrEqual(80);
    expect(geometry.headingGap).toBeGreaterThanOrEqual(8);
    expect(geometry.headingGap).toBeLessThanOrEqual(16);
    expect(geometry.aspect).toBeCloseTo(16 / 9, 1);
    expect(geometry.fullCards).toBeGreaterThanOrEqual(4);
    expect(geometry.peeks).toBe(true);
    expect(geometry.stateDisplay).toBe("none");
    expect(geometry.progressHeight).toBeGreaterThanOrEqual(3);
    expect(geometry.progressTrack).toBe("rgba(0, 0, 0, 0.6)");
    await expect(
        page.locator(".home-page .catalog-resume-shelf .catalog-muted").first(),
    ).toHaveText("2026");

    const rail = page.locator(".root-navigation");
    await rail.locator('[data-root="search"]').focus();
    await expect
        .poll(() => rail.evaluate((node) => node.getBoundingClientRect().width))
        .toBeGreaterThan(200);
    await expect(rail.locator('[data-root="search"] > span')).toHaveCSS(
        "opacity",
        "1",
    );
    const railAlignment = await page.evaluate(() => {
        const root = document
            .querySelector('.root-navigation [data-root="home"]')!
            .getBoundingClientRect();
        const library = document
            .querySelector(".rail-libraries button")!
            .getBoundingClientRect();
        return library.left - root.left;
    });
    expect(Math.abs(railAlignment)).toBeLessThanOrEqual(1);
    await page.locator('[data-focus="resume:movie-0"]').focus();
    await expect
        .poll(() => rail.evaluate((node) => node.getBoundingClientRect().width))
        .toBeLessThanOrEqual(80);
    await rail.hover();
    await expect
        .poll(() => rail.evaluate((node) => node.getBoundingClientRect().width))
        .toBeGreaterThan(200);
    await page.mouse.move(1349, 899);
    await expect
        .poll(() => rail.evaluate((node) => node.getBoundingClientRect().width))
        .toBeLessThanOrEqual(80);
});

test("phone Home keeps the wordmark whole and runs the hero edge to edge", async ({
    page,
}) => {
    await page.setViewportSize({ width: 390, height: 844 });
    await fixture(page);
    await signIn(page);
    await page.evaluate(() => window.scrollTo(0, 0));
    await expect(page.locator(".catalog-home-heading")).toHaveCount(0);
    await expect(page.locator(".app-header.home-header")).toBeVisible();
    const geometry = await page.evaluate(() => {
        const header = document
            .querySelector(".app-header.home-header")!
            .getBoundingClientRect();
        const wordmark = document
            .querySelector(".app-header.home-header .wordmark")!
            .getBoundingClientRect();
        const hero = document
            .querySelector(".home-hero")!
            .getBoundingClientRect();
        return {
            headerTop: header.top,
            headerBottom: header.bottom,
            wordmarkTop: wordmark.top,
            wordmarkBottom: wordmark.bottom,
            heroLeft: hero.left,
            heroRight: hero.right,
            heroTop: hero.top,
        };
    });
    expect(geometry.headerTop).toBe(0);
    expect(geometry.wordmarkTop).toBeGreaterThanOrEqual(geometry.headerTop);
    expect(geometry.wordmarkBottom).toBeLessThanOrEqual(geometry.headerBottom);
    expect(geometry.heroLeft).toBe(0);
    expect(geometry.heroRight).toBe(390);
    expect(geometry.heroTop).toBe(0);
});
