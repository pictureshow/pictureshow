/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
import { test, expect } from "@playwright/test";
import { episode, fixture, isHomeLatest, movie, signIn } from "./fixtures";

test("Continue watching shares a show date across copies, reuses it on reload, and reads it again after a watch change or refresh", async ({
    page,
}) => {
    await fixture(page);
    let dateReads = 0,
        played = true,
        failLatest = false;
    const next = { ...episode, Id: "next", UserData: {}, IndexNumber: 2 };
    const copy = { ...next, Id: "copy" };
    let nextEpisodes = [next, copy];
    const headers = { "access-control-allow-origin": "*" };
    await page.route(
        (url) => url.pathname === "/UserPlayedItems/" + episode.Id,
        (route) => {
            expect(route.request().method()).toBe("DELETE");
            played = false;
            return route.fulfill({ json: { Played: played }, headers });
        },
    );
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
                items = nextEpisodes;
            } else if (isHomeLatest(url)) {
                if (failLatest) return route.fulfill({ status: 503, headers });
                items = [episode];
            } else if (url.searchParams.get("ids") === episode.Id) {
                items = [{ ...episode, UserData: { Played: played } }];
            } else if (
                url.searchParams.get("sortBy") === "DatePlayed" &&
                // An episode's page reads the show's last ten for the tracks they were watched with.
                url.searchParams.get("fields") !== "MediaSources"
            ) {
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
                            LastPlayedDate: played
                                ? "2026-12-16T21:00:00.1234568Z"
                                : "2026-12-16T21:00:00.1234566Z",
                        },
                    },
                ];
            } else {
                return route.fallback();
            }
            return route.fulfill({
                json: { Items: items },
                headers,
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
    const cards = page.locator('[data-shelf="watching"] [data-focus]');
    await signIn(page);
    await expect(page.locator("html")).toHaveAttribute(
        "data-first-watching",
        "next:next,resume:movie",
    );
    expect(dateReads).toBe(1);

    // The other library copy was dated by the same read and survives a browser reload.
    nextEpisodes = [copy];
    await page.reload();
    await expect(page.locator("html")).toHaveAttribute(
        "data-first-watching",
        "next:copy,resume:movie",
    );
    expect(dateReads).toBe(1);

    // Unwatching the previous episode changes the show's date, but not its next episode ID.
    const previous = page.locator('[data-focus="latest:library:episode"]');
    await previous.click();
    const watched = page.locator('[data-focus="watched"]');
    await expect(watched).toHaveAttribute("aria-pressed", "true");
    await page.keyboard.press("Escape");
    await expect(cards.first()).toHaveAttribute("data-focus", "next:copy");
    expect(dateReads).toBe(1);
    await previous.click();
    await watched.click();
    await expect(watched).toHaveAttribute("aria-pressed", "false");
    failLatest = true;
    await page.keyboard.press("Escape");
    await expect(cards.first()).toHaveAttribute("data-focus", "resume:movie");
    expect(dateReads).toBe(2);

    failLatest = false;
    await page.getByRole("button", { name: "Retry", exact: true }).click();
    await expect(page.getByRole("alert")).toHaveCount(0);
    expect(dateReads).toBe(3);
    await page.reload();
    await expect(page.locator("html")).toHaveAttribute(
        "data-first-watching",
        "resume:movie,next:copy",
    );
    expect(dateReads).toBe(3);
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

test("Left walks a scrolled Home row back to its first card before it opens the rail", async ({
    page,
}) => {
    await page.setViewportSize({ width: 1350, height: 900 });
    await fixture(page);
    const headers = { "access-control-allow-origin": "*" };
    await page.route("https://jellyfin.example/UserViews**", (route) =>
        route.fulfill({
            headers,
            json: {
                // Enough libraries that rail buttons sit level with the first row.
                Items: Array.from({ length: 10 }, (_, index) => ({
                    Id: `library-${index}`,
                    Name: `Films ${index + 1}`,
                    Type: "CollectionFolder",
                    CollectionType: "movies",
                })),
            },
        }),
    );
    await page.route("https://jellyfin.example/UserItems/Resume?**", (route) =>
        route.fulfill({
            headers,
            json: {
                Items: Array.from({ length: 8 }, (_, index) => ({
                    ...movie,
                    Id: `movie-${index}`,
                    Name: `Picture ${index + 1}`,
                })),
            },
        }),
    );
    await signIn(page);
    const cards = page.locator('[data-shelf="watching"] .catalog-card');
    await expect(cards).toHaveCount(9);
    await expect(page.locator(".rail-libraries button").last()).toBeVisible();
    await cards.first().focus();
    for (let index = 1; index < 9; index++) {
        await page.keyboard.press("ArrowRight");
        await expect(cards.nth(index)).toBeFocused();
    }
    for (let index = 7; index >= 0; index--) {
        await page.keyboard.press("ArrowLeft");
        await expect(cards.nth(index)).toBeFocused();
    }
    await page.keyboard.press("ArrowLeft");
    await expect(
        page.locator('.root-navigation [data-root="home"]'),
    ).toBeFocused();
});

test("Up and Down on Home go from card to card, and a row's heading link leads only into its own row", async ({
    page,
}) => {
    await page.setViewportSize({ width: 1350, height: 900 });
    await fixture(page);
    await signIn(page);
    const resume = page.locator('[data-focus="resume:movie"]'),
        next = page.locator('[data-focus="next:episode"]'),
        latest = page.locator('[data-focus="latest:library:movie"]'),
        last = page.locator('[data-focus="latest:library:series"]'),
        link = page.locator('[data-focus="row:latest:library"]');
    const press = async (key: string, target: typeof link) => {
        await page.keyboard.press(key);
        await expect(target).toBeFocused();
    };
    await expect(resume).toBeFocused();
    await expect(last).toBeVisible();
    // A row is entered at its first card, then at the card it was left on, as on TV.
    await press("ArrowDown", latest);
    await press("ArrowRight", last);
    await press("ArrowUp", resume);
    await press("ArrowRight", next);
    await press("ArrowDown", last);
    await press("ArrowUp", next);
    await press("ArrowDown", last);
    // The heading link is one step past the last card, and never leads to another row.
    await press("ArrowRight", link);
    await press("ArrowRight", last);
    await press("ArrowRight", link);
    await press("ArrowDown", last);
    await press("ArrowLeft", latest);
    await press("Shift+Tab", link);
    await press("ArrowUp", next);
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

test("a title that was started says what is left of it, and one that wasn't how long it is", async ({
    page,
}) => {
    await fixture(page);
    const headers = { "access-control-allow-origin": "*" };
    let position = 600e7;
    await page.route(
        (url) => url.pathname === "/UserItems/Resume",
        (route) =>
            route.fulfill({
                headers,
                json: {
                    Items: [
                        {
                            ...movie,
                            RunTimeTicks: 5400e7,
                            UserData: { PlaybackPositionTicks: position },
                        },
                    ],
                },
            }),
    );
    await signIn(page);
    const facts = page.locator(".home-facts");
    await expect(facts).toContainText("1h 20m left");
    await expect(facts).not.toContainText("1h 30m");
    position = 0;
    await page.reload();
    await expect(facts).toContainText("1h 30m");
    await expect(facts).not.toContainText("left");
});
