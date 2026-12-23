/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
import { test, expect, type Page } from "@playwright/test";
import { fixture, signIn } from "./fixtures";
// TOUCH-02: a navigation press opens that root's top page; the lit item is the
// root the page on screen was opened under; browser Back still returns.
const nav = (page: Page, name: string) =>
    page
        .getByRole("navigation", { name: "Main navigation" })
        .getByRole("button", { name, exact: true });
const lit = (page: Page) =>
    page
        .getByRole("navigation", { name: "Main navigation" })
        .locator('[aria-current="page"]');
const heading = (page: Page, name: string) =>
    page.getByRole("heading", { level: 1, name, exact: true });
// The shared fixture has no library item; serve the Films library itself.
async function withLibrary(page: Page, opens = "All") {
    await page.addInitScript(
        (libraryOpens) =>
            localStorage.setItem(
                "pictureshow.preferences",
                JSON.stringify({ libraryOpens }),
            ),
        opens,
    );
    await fixture(page);
    const library = {
        Id: "library",
        Name: "Films",
        Type: "CollectionFolder",
        CollectionType: "movies",
    };
    await page.route("https://jellyfin.example/Items**", (route) => {
        const u = new URL(route.request().url());
        const body =
            u.pathname === "/Items/library"
                ? library
                : u.pathname === "/Items" &&
                    u.searchParams.get("ids") === "library"
                  ? { Items: [library] }
                  : undefined;
        if (!body) return route.fallback();
        return route.fulfill({
            contentType: "application/json",
            headers: { "access-control-allow-origin": "*" },
            body: JSON.stringify(body),
        });
    });
}
async function openFilmsThenMovie(page: Page) {
    await page.locator('[data-focus="libraries:library"]').click();
    await expect(heading(page, "Films")).toBeVisible();
    await page.locator('[data-focus="grid:library:movie"]').click();
    await expect(heading(page, "The Test Picture")).toBeVisible();
}
test("a navigation press opens the root's top page from anywhere, and Back returns", async ({
    page,
}) => {
    await withLibrary(page);
    await signIn(page);
    await expect(lit(page)).toHaveText("Home");
    await nav(page, "Libraries").click();
    await expect(heading(page, "Libraries")).toBeVisible();
    await openFilmsThenMovie(page);
    // The place you're in: the library's own icon in the side bar, Libraries in the bottom bar.
    await expect(lit(page)).toHaveText("Films");
    await page.setViewportSize({ width: 390, height: 844 });
    await expect(lit(page)).toHaveText("Libraries");
    await page.setViewportSize({ width: 1280, height: 720 });
    // Leaving and coming back does not restore the inner page.
    await nav(page, "Home").click();
    await expect(page.locator(".home-hero")).toBeVisible();
    await nav(page, "Libraries").click();
    await expect(heading(page, "Libraries")).toBeVisible();
    await expect(lit(page)).toHaveText("Libraries");
    // Reselecting the lit root from an inner page returns to its top page.
    await openFilmsThenMovie(page);
    await nav(page, "Libraries").click();
    await expect(heading(page, "Libraries")).toBeVisible();
    await expect(page.getByRole("button", { name: "Back" })).toHaveCount(0);
    await page.goBack();
    await expect(heading(page, "The Test Picture")).toBeVisible();
    await expect(lit(page)).toHaveText("Films");
    await page.goBack();
    await expect(heading(page, "Films")).toBeVisible();
    // Pressing the root already at its top page adds no history entry.
    await nav(page, "Libraries").click();
    await expect(heading(page, "Libraries")).toBeVisible();
    const depth = await page.evaluate(() => history.length);
    await nav(page, "Libraries").click();
    await expect(heading(page, "Libraries")).toBeVisible();
    expect(await page.evaluate(() => history.length)).toBe(depth);
});
test("a library opened from Home is lit while you are in it, and pressing Home returns to Home", async ({
    page,
}) => {
    await withLibrary(page);
    await signIn(page);
    await openFilmsThenMovie(page);
    await expect(lit(page)).toHaveText("Films");
    await nav(page, "Home").click();
    await expect(page.locator(".home-hero")).toBeVisible();
    await expect(lit(page)).toHaveText("Home");
    // The sidebar's Settings button opens Settings, and Settings is lit there.
    await page
        .getByRole("navigation", { name: "Main navigation" })
        .getByRole("button", { name: "Settings", exact: true })
        .click();
    await expect(heading(page, "Settings")).toBeVisible();
    await expect(lit(page)).toHaveText("Settings");
    await page.reload();
    await expect(heading(page, "Settings")).toBeVisible();
    await expect(lit(page)).toHaveText("Settings");
    await page.goBack();
    await expect(page.locator(".home-hero")).toBeVisible();
    await expect(lit(page)).toHaveText("Home");
});
test("one Main navigation landmark is exposed at every width", async ({
    page,
}) => {
    await withLibrary(page);
    await signIn(page);
    for (const width of [390, 800, 1280, 1600]) {
        await page.setViewportSize({ width, height: 800 });
        await expect(
            page.getByRole("navigation", { name: "Main navigation" }),
        ).toHaveCount(1);
    }
});
// W-7: after forward navigation focus is on the new page, never the background.
for (const zoom of [1, 2])
    test(`opening a library or a title by keyboard puts focus on the new page (zoom ${zoom})`, async ({
        browser,
    }) => {
        const context = await browser.newContext(
            zoom === 2
                ? {
                      viewport: { width: 640, height: 400 },
                      deviceScaleFactor: 2,
                  }
                : {},
        );
        const page = await context.newPage();
        await withLibrary(page);
        await signIn(page);
        const focused = () =>
            page.evaluate(() => {
                const a = document.activeElement as HTMLElement | null;
                return !a || a === document.body
                    ? "BODY"
                    : (a.dataset.focus ?? a.tagName.toLowerCase());
            });
        await page.locator('[data-focus="libraries:library"]').focus();
        await page.keyboard.press("Enter");
        await expect(heading(page, "Films")).toBeVisible();
        // Poster first: the library opens on its first title.
        await expect.poll(focused).toBe("grid:library:movie");
        // Library Play and Shuffle are intentional tab stops before the grid.
        await page.keyboard.press("Shift+Tab");
        await expect(page.locator(":focus")).toHaveAttribute(
            "data-focus",
            "queue-shuffle",
        );
        await page.locator('[data-focus="grid:library:movie"]').focus();
        await page.keyboard.press("Enter");
        await expect(heading(page, "The Test Picture")).toBeVisible();
        await expect.poll(focused).toBe("play");
        // At 200% the loaded Play sits lower than the loading one; it is kept on screen.
        await expect(page.locator(":focus")).toBeInViewport();
        await page.keyboard.press("Escape");
        await expect(heading(page, "Films")).toBeVisible();
        await expect.poll(focused).toBe("grid:library:movie");
        // The skip link lands on <main>, and Tab goes on into the page.
        await page.locator("a.skip").focus();
        await page.keyboard.press("Enter");
        await expect.poll(focused).toBe("main");
        await page.keyboard.press("Tab");
        await expect(page.getByRole("button", { name: "Back" })).toBeFocused();
        await context.close();
    });
// Its rows answer in any order: the keys still start on the first, and Back returns to the card that was opened.
test("a library opened on Recommended starts on its first row, however late that answers", async ({
    page,
}) => {
    await withLibrary(page, "Recommended");
    await signIn(page);
    await page.route("https://jellyfin.example/UserItems/Resume**", (route) =>
        setTimeout(() => void route.fallback(), 1200),
    );
    await page.locator('[data-focus="libraries:library"]').focus();
    await page.keyboard.press("Enter");
    await expect(heading(page, "Films")).toBeVisible();
    const focused = page.locator(":focus");
    await expect(focused).toHaveAttribute(
        "data-focus",
        /^lib:library:Continue watching:/,
    );
    await page.keyboard.press("ArrowDown");
    await expect(focused).toHaveAttribute(
        "data-focus",
        /^lib:library:Recently added:/,
    );
    await page.keyboard.press("Enter");
    await expect(heading(page, "The Test Picture")).toBeVisible();
    await page.keyboard.press("Escape");
    await expect(focused).toHaveAttribute(
        "data-focus",
        /^lib:library:Recently added:/,
    );
});
// Down from a newly opened library reaches its posters; it never changes the sort.
// Passes once the library page stops autofocusing the Sort select (catalog.tsx).
test("Down from a newly opened library lands on a poster", async ({ page }) => {
    await withLibrary(page);
    await signIn(page);
    await page.locator('[data-focus="libraries:library"]').focus();
    await page.keyboard.press("Enter");
    await expect(heading(page, "Films")).toBeVisible();
    await expect(
        page.locator('[data-focus="grid:library:movie"]'),
    ).toBeVisible();
    await expect
        .poll(() =>
            page.evaluate(() => document.activeElement !== document.body),
        )
        .toBe(true);
    await page.keyboard.press("ArrowDown");
    await expect(page.locator(":focus")).toHaveAttribute(
        "data-focus",
        /^grid:library:/,
    );
    await expect(page.getByLabel("Sort by", { exact: true })).toHaveValue(
        "SortName",
    );
});

test("a Home tile opens when its artwork arrives during the press", async ({
    page,
}) => {
    await withLibrary(page);
    let release!: () => void;
    const held = new Promise<void>((resolve) => {
        release = resolve;
    });
    await page.route("**/Images/**", async (route) => {
        await held;
        await route.fallback();
    });
    try {
        await signIn(page);
        const tile = page.locator('[data-focus="libraries:library"]');
        await tile.scrollIntoViewIfNeeded();
        await expect(tile.locator(".catalog-placeholder")).toBeVisible();
        await tile.hover();
        await page.mouse.down();
        release();
        await expect(tile.locator("img")).toBeVisible();
        await page.mouse.up();
        await expect(heading(page, "Films")).toBeVisible();
    } finally {
        release();
    }
});

test("a sort chosen here keeps the library's view as another device left it", async ({
    page,
}) => {
    await withLibrary(page);
    const saved: any[] = [];
    await page.route("**/DisplayPreferences/usersettings?**", (route) => {
        const headers = { "access-control-allow-origin": "*" };
        if (route.request().method() === "POST") {
            saved.push(
                JSON.parse(
                    route.request().postDataJSON().CustomPrefs[
                        "pictureshow.home.v1"
                    ],
                ),
            );
            return route.fulfill({ status: 204, headers });
        }
        if (route.request().method() !== "GET") return route.fallback();
        return route.fulfill({
            headers,
            json: {
                Id: "usersettings",
                CustomPrefs: {
                    "pictureshow.home.v1": JSON.stringify({
                        libraries: { library: { wide: true, size: "Large" } },
                    }),
                },
            },
        });
    });
    await signIn(page);
    await page.locator('[data-focus="libraries:library"]').click();
    await expect(
        page.getByRole("button", { name: "View: Wide pictures" }),
    ).toBeVisible();
    await page.getByLabel("Sort by").selectOption("PremiereDate");
    await expect
        .poll(() => saved.at(-1)?.libraries.library)
        .toMatchObject({ sortBy: "PremiereDate", wide: true, size: "Large" });
});
