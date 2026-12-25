/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
// PLAY-62: whatever button starts a title, it goes on from where the viewer really is.
import { expect, test, type Page } from "@playwright/test";
import {
    episode,
    fixture,
    isHomeLatest,
    movie,
    series,
    signIn,
} from "./fixtures";

const headers = { "access-control-allow-origin": "*" };
/** A film of five minutes, left at 0:10; `stops` decides what becomes of a Stop report. */
async function household(page: Page) {
    const f = await fixture(page),
        server = {
            place: 10e7,
            played: false,
            date: undefined as string | undefined,
            stops: async () => true,
        },
        film = () => ({
            ...movie,
            RunTimeTicks: 300e7,
            UserData: {
                PlaybackPositionTicks: server.place,
                Played: server.played,
                LastPlayedDate: server.date,
            },
        }),
        set = { Id: "set", Name: "The Set", Type: "BoxSet", ChildCount: 2 };
    await page.route("https://jellyfin.example/**", async (route) => {
        const u = new URL(route.request().url()),
            p = u.pathname,
            json = (body: unknown) => route.fulfill({ headers, json: body });
        if (route.request().method() === "OPTIONS") return route.fallback();
        if (p === "/UserItems/movie/UserData") {
            if (route.request().method() === "POST") {
                if (!(await server.stops()))
                    return route.fulfill({ status: 500, headers });
                const sent = route.request().postDataJSON();
                server.place = sent.PlaybackPositionTicks ?? server.place;
                server.played = sent.Played ?? server.played;
                server.date = sent.LastPlayedDate ?? server.date;
            }
            return json(film().UserData);
        }
        if (p === "/Sessions/Playing") server.date = new Date().toISOString();
        if (p === "/Items/movie") return json(film());
        if (p === "/Items/set") return json(set);
        if (p === "/UserItems/Resume") return json({ Items: [film()] });
        if (p === "/Shows/NextUp" && !u.searchParams.get("seriesId"))
            return json({ Items: [] });
        if (isHomeLatest(u)) return json({ Items: [set, series] });
        if (p === "/Items" && u.searchParams.get("ids") === "movie")
            return json({ Items: [film()] });
        if (p === "/Items" && u.searchParams.get("ids") === "set")
            return json({ Items: [set] });
        if (p === "/Items" && u.searchParams.get("parentId") === "set")
            return json({ Items: [film(), episode], TotalRecordCount: 2 });
        if (p === "/Sessions/Playing/Stopped") {
            const { PositionTicks } = route.request().postDataJSON();
            if (!(await server.stops()))
                return route.fulfill({ status: 500, headers });
            server.place = PositionTicks;
        }
        return route.fallback();
    });
    await signIn(page);
    return Object.assign(f, { server });
}
const resume = (page: Page) => page.locator('[data-focus="hero:play"]');
const started = (f: { reports: { path: string }[] }) =>
    f.reports.filter((r) => r.path === "/Sessions/Playing").length;
/** Watches on to about half a minute and leaves. */
async function watchOn(page: Page, f: Parameters<typeof started>[0]) {
    const before = started(f);
    await resume(page).click();
    await expect.poll(() => started(f)).toBe(before + 1);
    await page.locator("video").focus();
    await page.keyboard.press("ArrowRight");
    await page.waitForTimeout(300);
    await page.keyboard.press("ArrowRight");
    await expect
        .poll(() =>
            page
                .locator("video")
                .evaluate((v: HTMLVideoElement) => v.currentTime),
        )
        .toBeGreaterThan(28);
    await expect(async () => {
        if (await page.locator(".player").count())
            await page.keyboard.press("Escape");
        await expect(resume(page)).toBeVisible({ timeout: 700 });
        await expect(page.locator(".player")).toHaveCount(0);
    }).toPass();
}

test("Resume on Home goes on from a stop the server is still saving", async ({
    page,
}) => {
    const f = await household(page);
    let save!: () => void;
    const saving = new Promise<void>((done) => (save = done));
    f.server.stops = async () => {
        await saving;
        return true;
    };
    await watchOn(page, f);
    await resume(page).click();
    await expect.poll(() => f.negotiations.length).toBe(2);
    expect(f.negotiations[1].StartTimeTicks).toBeGreaterThan(28e7);
    save();
});

test("Resume on Home goes on from a stop the server refused, and Home can send it again", async ({
    page,
}) => {
    const f = await household(page);
    let refuses = true;
    f.server.stops = async () => !refuses;
    await watchOn(page, f);
    const retry = page.getByRole("button", { name: "Retry saving progress" });
    await expect(retry).toBeVisible();
    await resume(page).click();
    await expect.poll(() => f.negotiations.length).toBe(2);
    expect(f.negotiations[1].StartTimeTicks).toBeGreaterThan(28e7);
    // Left before its picture moved: the place is the first stop's still.
    await expect(async () => {
        if (await page.locator(".player").count())
            await page.keyboard.press("Escape");
        await expect(retry).toBeVisible({ timeout: 700 });
    }).toPass();
    expect(f.server.place).toBe(10e7);
    // Home offers it by itself as it reads; the button is for when that was refused too.
    await page.waitForTimeout(2000);
    refuses = false;
    await retry.click();
    await expect.poll(() => f.server.place).toBeGreaterThan(28e7);
    await expect(retry).toHaveCount(0);
});

test("a place the server refused outlives the tab, and is sent when the app is open again", async ({
    page,
}) => {
    const f = await household(page);
    let refuses = true;
    f.server.stops = async () => !refuses;
    await watchOn(page, f);
    const retry = page.getByRole("button", { name: "Retry saving progress" });
    await expect(retry).toBeVisible();
    await page.reload();
    await expect(retry).toBeVisible({ timeout: 15000 });
    expect(f.server.place).toBe(10e7);
    const asked = f.negotiations.length;
    await resume(page).click();
    await expect.poll(() => f.negotiations.length).toBe(asked + 1);
    expect(f.negotiations[asked].StartTimeTicks).toBeGreaterThan(28e7);
    refuses = false;
    await page.goto("/");
    await expect.poll(() => f.server.place).toBeGreaterThan(28e7);
    await expect(retry).toHaveCount(0);
});

test("a film watched before keeps the place the server refused", async ({
    page,
}) => {
    const f = await household(page);
    // Jellyfin leaves the mark on through the whole second viewing.
    f.server.played = true;
    f.server.stops = async () => false;
    await watchOn(page, f);
    await expect(
        page.getByRole("button", { name: "Retry saving progress" }),
    ).toBeVisible();
    await resume(page).click();
    await expect.poll(() => f.negotiations.length).toBe(2);
    expect(f.negotiations[1].StartTimeTicks).toBeGreaterThan(28e7);
});

test("Resume on Home asks for the place: another screen may have gone on", async ({
    page,
}) => {
    const f = await household(page);
    await expect(resume(page)).toBeVisible();
    f.server.place = 20e7;
    await resume(page).click();
    await expect.poll(() => f.negotiations.length).toBe(1);
    expect(f.negotiations[0].StartTimeTicks).toBe(20e7);
});

test("a reload before the server said where a film stands doesn't open it at the card's older place", async ({
    page,
}) => {
    const f = await household(page);
    await expect(resume(page)).toBeVisible();
    f.server.place = 25e7;
    let asked = false,
        holds = true;
    await page.route("https://jellyfin.example/Items/movie?*", (route) => {
        if (route.request().method() !== "GET" || !holds)
            return route.fallback();
        asked = true;
    });
    await resume(page).click();
    await expect.poll(() => asked).toBe(true);
    holds = false;
    await page.reload();
    await expect.poll(() => f.negotiations.length).toBe(1);
    expect(f.negotiations[0].StartTimeTicks).toBe(25e7);
});

test("a stop the server refused gives way on Home to a newer place from another screen", async ({
    page,
}) => {
    const f = await household(page);
    let refuses = true;
    f.server.stops = async () => !refuses;
    await watchOn(page, f);
    const retry = page.getByRole("button", { name: "Retry saving progress" }),
        hero = page.locator(".home-hero");
    await expect(retry).toBeVisible();
    await expect(hero).toContainText(/[45]m\sleft/);
    refuses = false;
    f.server.place = 200e7;
    f.server.date = new Date(Date.now() + 60_000).toISOString();
    // Home reads again whenever somebody comes back to it.
    const nav = page.getByRole("navigation", { name: "Main navigation" });
    await nav.getByRole("button", { name: "Libraries", exact: true }).click();
    await nav.getByRole("button", { name: "Home", exact: true }).click();
    await expect(hero).toContainText(/[12]m\sleft/, { timeout: 15000 });
    await expect(retry).toHaveCount(0);
    expect(f.server.place).toBe(200e7);
});

const playOnCard = (page: Page, id: string) =>
    page
        .locator(`[data-focus$=":${id}"]`)
        .last()
        .locator("xpath=..")
        .locator(".card-play")
        // It shows under a mouse; what it starts is the matter here.
        .dispatchEvent("click");

test("Play on a collection's card goes on with its first film", async ({
    page,
}) => {
    const f = await household(page);
    await playOnCard(page, "set");
    await expect.poll(() => f.negotiations.length).toBe(1);
    expect(f.negotiations[0].StartTimeTicks).toBe(10e7);
});

test("a slow Play never opens the player over another page", async ({
    page,
}) => {
    const f = await household(page);
    let answer!: () => void, asked!: () => void;
    const held = new Promise<void>((done) => (answer = done)),
        entered = new Promise<void>((done) => (asked = done));
    await page.route(/\/Shows\/NextUp\?.*seriesId=series/, async (route) => {
        asked();
        await held;
        await route.fallback();
    });
    await playOnCard(page, "series");
    await entered;
    await page
        .getByRole("navigation", { name: "Main navigation" })
        .getByRole("button", { name: "Libraries", exact: true })
        .click();
    answer();
    await page.waitForTimeout(1000);
    await expect(page.locator(".player")).toHaveCount(0);
    expect(f.negotiations).toEqual([]);
});

test("Try again on the opening screen asks the server anew", async ({
    page,
}) => {
    const f = await household(page);
    let asked = 0;
    await page.route(/\/Items\/movie\/PlaybackInfo/, async (route) => {
        if (route.request().method() !== "POST" || ++asked > 1)
            return route.fallback();
        // The first one hangs.
    });
    await resume(page).click();
    await page
        .getByRole("button", { name: "Try again" })
        .click({ timeout: 25000 });
    await expect.poll(() => f.negotiations.length).toBe(1);
    expect(f.negotiations[0].StartTimeTicks).toBe(10e7);
});

test("Play on a library goes on with its first film", async ({ page }) => {
    await page.addInitScript(() =>
        localStorage.setItem(
            "pictureshow.preferences",
            JSON.stringify({ libraryOpens: "All" }),
        ),
    );
    const f = await household(page);
    const films = {
        Id: "library",
        Name: "Films",
        Type: "CollectionFolder",
        CollectionType: "movies",
        ChildCount: 1,
    };
    await page.route(
        (u) =>
            u.pathname === "/Items/library" ||
            (u.pathname === "/Items" &&
                u.searchParams.get("ids") === "library"),
        (route) =>
            route.request().method() === "OPTIONS"
                ? route.fallback()
                : route.fulfill({
                      headers,
                      json: route.request().url().includes("ids=")
                          ? { Items: [films] }
                          : films,
                  }),
    );
    await page.route(
        (u) =>
            u.pathname === "/Items" &&
            !u.searchParams.has("ids") &&
            u.searchParams.get("parentId") === "library",
        (route) =>
            route.request().method() === "OPTIONS"
                ? route.fallback()
                : route.fulfill({
                      headers,
                      json: {
                          Items: [
                              {
                                  ...movie,
                                  RunTimeTicks: 300e7,
                                  UserData: { PlaybackPositionTicks: 10e7 },
                              },
                          ],
                          TotalRecordCount: 1,
                      },
                  }),
    );
    await page
        .getByRole("navigation", { name: "Main navigation" })
        .getByRole("button", { name: "Libraries", exact: true })
        .click();
    await page.locator('[data-focus="libraries:library"]').click();
    await page.locator('[data-focus="queue-play"]').click();
    await expect.poll(() => f.negotiations.length).toBe(1);
    expect(f.negotiations[0].StartTimeTicks).toBe(10e7);
});

test("only a mark the server took drops a place it refused, and a whole show asks first", async ({
    page,
}) => {
    const f = await household(page);
    f.server.stops = async () => false;
    await watchOn(page, f);
    const kept = page.getByRole("button", { name: "Retry saving progress" }),
        menu = page.locator("dialog[open]"),
        marks: string[] = [];
    let takes = false;
    await page.route(/\/User(Played|Favorite)Items\//, (route) => {
        if (route.request().method() === "OPTIONS") return route.fallback();
        const at = new URL(route.request().url());
        // Another device can tell which is newer only when the mark says when.
        expect(
            Math.abs(
                Date.parse(at.searchParams.get("datePlayed")!) - Date.now(),
            ),
        ).toBeLessThan(60_000);
        marks.push(at.pathname);
        return takes
            ? route.fulfill({
                  headers,
                  json: { Played: true, PlaybackPositionTicks: 0 },
              })
            : route.fulfill({ status: 500, headers });
    });
    const open = async (id: string) => {
        await page.locator(`[data-focus$=":${id}"]:visible`).last().focus();
        await page.keyboard.press("Shift+F10");
    };
    await open("movie");
    await menu.getByRole("button", { name: "Mark watched" }).click();
    await expect.poll(() => marks.length).toBe(1);
    await expect(menu.getByRole("status")).toBeVisible();
    await page.keyboard.press("Escape");
    await expect(kept).toBeVisible();
    takes = true;
    await open("movie");
    await menu.getByRole("button", { name: "Mark watched" }).click();
    await expect(kept).toHaveCount(0);
    await page.keyboard.press("Escape");
    marks.length = 0;
    await open("series");
    await menu.getByRole("button", { name: "Mark watched" }).click();
    await expect(menu).toContainText(/episodes? watched\?/);
    expect(marks).toEqual([]);
    await menu.getByRole("button", { name: "Mark watched" }).click();
    await expect.poll(() => marks).toEqual(["/UserPlayedItems/series"]);
    // On the show's own page too; Cancel marks nothing.
    await page.keyboard.press("Escape");
    marks.length = 0;
    await page.locator('[data-focus$=":series"]:visible').last().focus();
    await page.keyboard.press("Enter");
    const mark = page.locator(".catalog-detail-page").getByRole("button", {
        name: /^Mark watched/,
    });
    await mark.click();
    await expect(menu).toContainText(/episodes? watched\?/);
    await menu.getByRole("button", { name: "Cancel" }).click();
    await expect(mark).toBeFocused();
    expect(marks).toEqual([]);
    await mark.click();
    await menu.getByRole("button", { name: "Mark watched" }).click();
    await expect.poll(() => marks).toEqual(["/UserPlayedItems/series"]);
});
