/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
// What a card's menu, a season's page, a list and the player's strip change and play.
import { expect, test, type Page } from "@playwright/test";
import {
    episode,
    fixture,
    isHomeLatest,
    movie,
    series,
    signIn,
} from "./fixtures";

const headers = {
    "access-control-allow-origin": "*",
    "access-control-allow-methods": "GET,POST,DELETE,OPTIONS",
    "access-control-allow-headers": "authorization,content-type,range",
};
type Title = typeof movie & Record<string, any>;
const ep = (n: number, UserData: object): Title => ({
    ...episode,
    Id: "e" + n,
    Name: ["One", "Two", "Three"][n - 1],
    IndexNumber: n,
    SeasonId: "season",
    UserData: UserData as Title["UserData"],
});
const film = (n: number): Title => ({
    ...movie,
    Id: "f" + n,
    Name: ["Alpha", "Beta", "Gamma"][n - 1],
    UserData: { PlaybackPositionTicks: 0 },
});
/** The shared server with its own titles; `writes` is every change it was asked for. */
async function household(page: Page) {
    const base = await fixture(page),
        titles = new Map<string, Title>(
            [
                { ...movie } as Title,
                ep(1, { Played: true, PlaybackPositionTicks: 0 }),
                ep(2, { PlaybackPositionTicks: 10e7 }),
                ep(3, { PlaybackPositionTicks: 0 }),
                film(1),
                film(2),
                film(3),
            ].map((t) => [t.Id, t]),
        ),
        writes: string[] = [],
        opened: string[] = [],
        list = {
            Id: "list",
            Name: "Friday",
            Type: "Playlist",
            MediaType: "Video",
            ChildCount: 3,
        },
        season = {
            Id: "season",
            Name: "Season 1",
            Type: "Season",
            IndexNumber: 1,
            SeriesId: "series",
            SeriesName: "Open Frames",
            UserData: {},
        };
    let prefs: Record<string, any> = { Id: "usersettings", CustomPrefs: {} };
    await page.route("https://jellyfin.example/**", async (route) => {
        const req = route.request(),
            u = new URL(req.url()),
            p = u.pathname,
            json = (body: unknown) =>
                route.fulfill({
                    headers,
                    contentType: "application/json",
                    body: JSON.stringify(body),
                });
        if (req.method() === "OPTIONS") return route.fallback();
        const all = (ids: string[]) => ({
            Items: ids.map((id) => titles.get(id)),
            TotalRecordCount: ids.length,
        });
        const own =
                /^\/(?:Items|UserItems|UserPlayedItems)\/(\w+)(\/\w+)?$/.exec(
                    p,
                ),
            title = own && titles.get(own[1]);
        if (p === "/DisplayPreferences/usersettings") {
            if (req.method() === "GET") return json(prefs);
            prefs = req.postDataJSON();
            return route.fulfill({ status: 204, headers });
        }
        if (own && p.startsWith("/UserPlayedItems/")) {
            writes.push(`${req.method()} watched ${own[1]}`);
            const UserData = {
                Played: req.method() === "POST",
                PlaybackPositionTicks: 0,
            };
            if (title) titles.set(own[1], { ...title, UserData });
            return json(UserData);
        }
        if (title && own[2] === "/UserData" && req.method() === "GET")
            return json(title.UserData ?? {});
        if (title && own[2] === "/UserData") {
            const { PlaybackPositionTicks } = req.postDataJSON();
            writes.push(`place ${own[1]} ${PlaybackPositionTicks}`);
            const UserData = { ...title.UserData, PlaybackPositionTicks };
            titles.set(own[1], { ...title, UserData });
            return json(UserData);
        }
        if (title && own[2] === "/PlaybackInfo") opened.push(own[1]);
        if (p === "/UserItems/Resume")
            return json(
                all(
                    ["movie", "e2"].filter(
                        (id) =>
                            titles.get(id)!.UserData.PlaybackPositionTicks > 0,
                    ),
                ),
            );
        if (p === "/Shows/NextUp") return json(all([]));
        if (isHomeLatest(u))
            return json({ Items: [list, season, titles.get("f1")] });
        if (p === "/Shows/series/Seasons") return json({ Items: [season] });
        if (p === "/Shows/series/Episodes")
            return json(all(["e1", "e2", "e3"]));
        if (p === "/Items" && u.searchParams.get("ids")?.includes(","))
            return json(all(u.searchParams.get("ids")!.split(",")));
        const id = own && !own[2] ? own[1] : u.searchParams.get("ids"),
            one =
                id === "list"
                    ? list
                    : id === "season"
                      ? season
                      : id === "series"
                        ? series
                        : titles.get(id ?? "");
        if (one && (p === "/Items" || own))
            if (p === "/Items") return json({ Items: [one] });
            else if (!own![2]) return json(one);
        if (p === "/Items" && u.searchParams.get("parentId") === "list")
            return json(all(["f1", "f2", "f3"]));
        if (p === "/Items" && u.searchParams.get("parentId") === "series")
            return json(all(["e2"]));
        return route.fallback();
    });
    await signIn(page);
    return { ...base, writes, opened, prefs: () => prefs };
}
const menu = (page: Page) => page.locator("dialog[open]");
const row = (page: Page, name: string) =>
    menu(page).getByRole("button", { name, exact: true });
const watching = (page: Page, id: string) =>
    page.locator(`[data-shelf="watching"] [data-focus$=":${id}"]`);

test("HOME-32: a film leaves Continue watching and comes back to its place; an episode takes its show along", async ({
    page,
}) => {
    const home = await household(page);
    await watching(page, "movie").click({ button: "right" });
    await row(page, "Remove from Continue watching").click();
    await expect.poll(() => home.writes).toEqual(["place movie 0"]);
    // The menu that took it out can put it back.
    await row(page, "Put back in Continue watching").click();
    await expect
        .poll(() => home.writes)
        .toEqual(["place movie 0", "place movie 100000000"]);
    await page.keyboard.press("Escape");
    await expect(watching(page, "movie")).toHaveCount(1);

    await watching(page, "movie").click({ button: "right" });
    await row(page, "Remove from Continue watching").click();
    await expect.poll(() => home.writes.length).toBe(3);
    await page.keyboard.press("Escape");
    await expect(watching(page, "movie")).toHaveCount(0);

    await watching(page, "e2").click({ button: "right" });
    await row(page, "Remove from Continue watching").click();
    await expect.poll(() => home.writes.at(-1)).toBe("place e2 0");
    await page.keyboard.press("Escape");
    await expect(watching(page, "e2")).toHaveCount(0);
    expect(
        JSON.stringify(home.prefs().CustomPrefs["pictureshow.putAway.v1"]),
    ).toContain("series");
});

test("CAT-40: a card's menu opens from its ⋯, a right click and the keyboard, and closes on its card", async ({
    page,
}) => {
    await household(page);
    const card = page.locator('[data-focus="latest:library:f1"]'),
        more = card.locator("xpath=..").getByRole("button", {
            name: "More options",
        });
    await card.hover();
    await page.mouse.move(5, 5);
    await card.hover();
    await expect(more).toHaveCSS("opacity", "1");
    await more.click();
    await expect(menu(page)).toContainText("Alpha");
    await page.keyboard.press("Escape");
    await expect(menu(page)).toHaveCount(0);
    for (const keys of ["Shift+F10", "ContextMenu"]) {
        await card.focus();
        await page.keyboard.press(keys);
        await expect(menu(page), keys).toContainText("Alpha");
        await page.keyboard.press("Escape");
        await expect(menu(page)).toHaveCount(0);
        await expect(card).toBeFocused();
    }
    // Still on Home: nothing was opened or played.
    await expect(page.locator(".home-hero")).toBeVisible();
});

test("CAT-06: a season's page is about the episode the viewer is at", async ({
    page,
}) => {
    const home = await household(page);
    await page.locator('[data-focus="latest:library:season"]').click();
    await expect(page.getByRole("heading", { name: "2. Two" })).toBeVisible();
    await page.locator('[data-focus="watched"]').click();
    await expect.poll(() => home.writes).toEqual(["POST watched e2"]);
    // A second press takes back the same episode's mark, not the next one's.
    await page.locator('[data-focus="watched"]').click();
    await expect
        .poll(() => home.writes)
        .toEqual(["POST watched e2", "DELETE watched e2"]);
    await page.locator('[data-focus="more"]').click();
    await row(page, "Mark season watched").click();
    await expect.poll(() => home.writes.at(-1)).toBe("POST watched season");
});

test("CAT-06: Play on a season's page plays the episode the page is about", async ({
    page,
}) => {
    const home = await household(page);
    await page.locator('[data-focus="latest:library:season"]').click();
    await page.locator('[data-focus="play"]').click();
    await expect.poll(() => home.opened[0]).toBe("e2");
});

test("BROWSE-12 and PLAY-67: a playlist plays on from its row, its strip picks a title, and Back stands on the one reached", async ({
    page,
}) => {
    const home = await household(page);
    await page.locator('[data-focus="latest:library:list"]').click();
    await expect(page.locator(".catalog-metadata")).toContainText("3 movies");
    await page.locator('[data-focus="list:1:f2"]').click();
    await expect.poll(() => home.opened).toContain("f2");
    // Its picture has moved and the server knows, so leaving it must be reported.
    const told = (what: string) =>
        home.reports
            .filter((r) => r.path === "/Sessions/Playing" + what)
            .map((r) => r.body.ItemId);
    await expect.poll(() => told("")).toEqual(["f2"]);
    await page.mouse.move(300, 300);
    await page.mouse.move(320, 320);
    await page.getByRole("button", { name: "Friday", exact: true }).click();
    const strip = page.getByRole("region", { name: "Friday", exact: true });
    await expect(strip.locator("[aria-current]")).toContainText("Beta");
    await expect(strip.locator("[aria-current]")).toBeFocused();
    // Started from its row, the list plays from there.
    await expect(
        strip.getByRole("button", { name: /Alpha|Beta|Gamma/ }),
    ).toHaveCount(2);
    await page.keyboard.press("ArrowUp");
    await expect(strip).toHaveCount(0);
    await expect(
        page.getByRole("button", { name: "Friday", exact: true }),
    ).toBeFocused();
    await page.keyboard.press("ArrowDown");
    await expect(strip).toBeVisible();
    await page.keyboard.press("ArrowRight");
    await page.keyboard.press("Enter");
    await expect(
        page.getByRole("region", { name: "Playing Gamma" }),
    ).toBeVisible();
    // The one left was stopped before the next began.
    await expect.poll(() => told("/Stopped")).toEqual(["f2"]);
    await expect(page.locator("video")).toBeVisible();
    await page.mouse.move(300, 300);
    await page.mouse.move(320, 320);
    await page.getByRole("button", { name: "Stop and go back" }).click();
    await expect(page.locator('[data-focus="list:2:f3"]')).toBeFocused();
});

test("BROWSE-06: a list whose show can't be read at first plays on into it, and never starts another title in its place", async ({
    page,
}) => {
    const f = await household(page);
    let titles: object[] = [film(1), { ...series, Id: "show" }],
        answers = false;
    await page.route(
        (u) =>
            u.pathname === "/Items" &&
            ["list", "show"].includes(u.searchParams.get("parentId") ?? ""),
        (route) => {
            const own =
                new URL(route.request().url()).searchParams.get("parentId") ===
                "list";
            if (route.request().method() === "OPTIONS") return route.fallback();
            return own || answers
                ? route.fulfill({
                      headers,
                      json: {
                          Items: own ? titles : [ep(3, {})],
                          TotalRecordCount: own ? titles.length : 1,
                      },
                  })
                : route.fulfill({ status: 500, headers });
        },
    );
    await page
        .locator('[data-focus$=":list"]')
        .last()
        .click({
            position: { x: 12, y: 12 },
        });
    await page.locator('[data-focus="queue-play"]').click();
    await expect.poll(() => f.opened).toEqual(["f1"]);
    await expect
        .poll(() =>
            page
                .locator("video")
                .evaluate((v: HTMLVideoElement) => v.readyState),
        )
        .toBeGreaterThan(2);
    answers = true;
    await page
        .locator("video")
        .evaluate((v: HTMLVideoElement) => (v.currentTime = v.duration - 0.5));
    await expect.poll(() => f.opened, { timeout: 20000 }).toEqual(["f1", "e3"]);
    // First in the list, and the server can't give it: nothing plays instead.
    await expect(async () => {
        if (await page.locator(".player").count())
            await page.keyboard.press("Escape");
        await expect(page.locator(".player")).toHaveCount(0, { timeout: 500 });
    }).toPass();
    answers = false;
    titles = [{ ...series, Id: "show" }, film(1)];
    await page.reload();
    await page.locator('[data-focus="queue-play"]').click();
    await expect(
        page
            .getByText("Couldn't reach the server to play this. Try again.")
            .first(),
    ).toBeVisible();
    expect(f.opened).toEqual(["f1", "e3"]);
});

test("a reload in the middle of a list opens the player again at its place, with the list", async ({
    page,
}) => {
    const { opened } = await household(page);
    await page
        .locator('[data-focus$=":list"]')
        .last()
        .click({ position: { x: 12, y: 12 } });
    await page.locator('[data-focus="queue-play"]').click();
    const video = page.locator("video"),
        clock = () => video.evaluate((v: HTMLVideoElement) => v.currentTime);
    await expect.poll(clock, { timeout: 20000 }).toBeGreaterThan(0.5);
    const next = async () => {
        await page.mouse.move(300, 300);
        await page.mouse.move(320, 320);
        await page.locator(".next-button").click();
    };
    await next();
    await expect.poll(() => opened.length).toBe(2);
    await expect.poll(clock, { timeout: 20000 }).toBeGreaterThan(0.5);
    await video.evaluate((v: HTMLVideoElement) => (v.currentTime = 20));
    await expect.poll(clock).toBeGreaterThan(20);
    await page.reload();
    await expect.poll(clock, { timeout: 20000 }).toBeGreaterThan(19.5);
    expect(opened.at(-1)).toBe(opened[1]);
    await next();
    await expect.poll(() => opened.length).toBe(4);
    expect(new Set(opened).size).toBe(3);
    // Put aside by the browser and brought back, it plays in this page: nothing waits for a later reload.
    const aside = (type: string) =>
            page.evaluate(
                (type) =>
                    dispatchEvent(
                        new PageTransitionEvent(type, { persisted: true }),
                    ),
                type,
            ),
        note = () =>
            page.evaluate(() => sessionStorage.getItem("pictureshow.playing"));
    await expect.poll(clock, { timeout: 20000 }).toBeGreaterThan(0.5);
    await aside("pagehide");
    expect(await note()).not.toBeNull();
    await aside("pageshow");
    expect(await note()).toBeNull();
    await aside("pagehide");
    // Left on purpose, it stays closed.
    await expect(async () => {
        if (await page.locator(".player").count())
            await page.keyboard.press("Escape");
        await expect(page.locator(".player")).toHaveCount(0, { timeout: 500 });
    }).toPass();
    await page.reload();
    await expect(page.locator('[data-focus="queue-play"]')).toBeVisible();
    await expect(page.locator(".player")).toHaveCount(0);
});
