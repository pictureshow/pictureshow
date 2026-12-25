/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
import { test, expect, type Page } from "@playwright/test";
const server = {
    id: "search-server",
    name: "Search Cinema",
    url: "https://search.example",
    version: "12.0.0",
};
const person = (id: string, name: string) => ({
    server,
    user: { Id: id, Name: name },
    accessToken: "token-" + id,
    deviceId: "device-" + id,
});
const ada = person("ada", "Ada"),
    bo = person("bo", "Bo");
async function open(page: Page) {
    await page.route(server.url + "/**", (route) => {
        const u = new URL(route.request().url()),
            who = (route.request().headers().authorization ?? "").includes(
                "token-bo",
            )
                ? bo
                : ada,
            term = u.searchParams.get("searchTerm"),
            type = u.searchParams.get("includeItemTypes");
        const item = (Id: string, Type: string) => ({
            Items: [{ Id, Type, Name: "Dune " + Type }],
        });
        const body =
            u.pathname === "/System/Info/Public"
                ? {
                      Id: server.id,
                      ServerName: server.name,
                      Version: "12.0.0",
                      ProductName: "Jellyfin Server",
                  }
                : u.pathname === "/Users/Me"
                  ? who.user
                  : term && type?.startsWith("Movie")
                    ? item("film", "Movie")
                    : term && type === "MusicAlbum" && term !== "dune part"
                      ? item("record", "MusicAlbum")
                      : { Items: [] };
        return route.fulfill({
            status: 200,
            headers: {
                "access-control-allow-origin": "*",
                "access-control-allow-headers": "authorization,content-type",
            },
            json: body,
        });
    });
    await page.addInitScript(
        ([value]) => {
            if (!localStorage.getItem("pictureshow.accounts.v1"))
                localStorage.setItem("pictureshow.accounts.v1", value);
        },
        [
            JSON.stringify({
                version: 1,
                accounts: [ada, bo],
                servers: [server],
                current: "search-server:ada",
            }),
        ],
    );
    await page.goto("/");
}
const places = (page: Page) =>
    page.getByRole("navigation", { name: "Main navigation" });
const search = (page: Page) =>
    places(page).getByRole("button", { name: "Search", exact: true }).click();
const recents = (page: Page) =>
    page.getByRole("region", { name: "Recent searches" });
async function look(page: Page, words: string) {
    const field = page.getByRole("searchbox");
    await field.fill(words);
    await field.press("Enter");
    await expect(
        page.locator('[data-focus="search:MOVIES:film"]'),
    ).toBeFocused();
    await field.fill("");
}
async function switchTo(page: Page, name: string) {
    await page.locator('[data-focus="rail-account"]').click();
    await page.getByRole("button", { name: "Continue as " + name }).click();
    await expect(places(page)).toBeVisible();
}

test("one person's searches never show for another, and leave with them", async ({
    page,
}) => {
    await open(page);
    await search(page);
    // The empty box says what it is for; a letter alone finds nothing.
    await expect(page.getByText("Enter at least 2 characters.")).toHaveCount(0);
    await page.getByRole("searchbox").fill("d");
    await expect(
        page.getByText("Enter at least 2 characters.", { exact: true }),
    ).toBeVisible();
    await look(page, "Dune");
    await look(page, "dune part");
    await look(page, "dune");
    // The newest first, each once however it was typed.
    await expect(recents(page).getByRole("button")).toHaveText([
        "Clear",
        "dune",
        "dune part",
    ]);

    await switchTo(page, "Bo");
    await search(page);
    await expect(page.getByRole("searchbox")).toHaveValue("");
    await expect(recents(page)).toHaveCount(0);
    await look(page, "dune part");
    await expect(
        recents(page).getByRole("button", { name: "dune", exact: true }),
    ).toHaveCount(0);

    // Back as Ada: hers are still there. Signing out takes them from this browser, and leaves Bo's.
    await switchTo(page, "Ada");
    await search(page);
    await expect(
        recents(page).getByRole("button", { name: "dune", exact: true }),
    ).toBeVisible();
    await page.getByRole("searchbox").fill("dune messiah");
    await page.locator('[data-focus="rail-account"]').click();
    await page.getByRole("button", { name: "Sign out", exact: true }).click();
    await expect(
        page.getByRole("heading", { name: "Who's watching?" }),
    ).toBeVisible();
    const kept = await page.evaluate(() =>
        [...Object.entries(localStorage), ...Object.entries(sessionStorage)]
            .filter(([key]) => key.startsWith("pictureshow.search"))
            .map(([key, value]) => key + "=" + value),
    );
    expect(kept.filter((line) => line.includes(":ada"))).toEqual([]);
    expect(kept.filter((line) => line.includes(":bo"))).toContain(
        'pictureshow.search:search-server:bo=["dune part"]',
    );
});

test("types narrow the results, hold while typing and let go when there is nothing to choose", async ({
    page,
}) => {
    await open(page);
    await search(page);
    const field = page.getByRole("searchbox"),
        types = page.getByRole("group", { name: "Show" });
    await field.fill("dune");
    await expect(types.getByRole("button")).toHaveText([
        "All",
        "Movies",
        "Music",
    ]);
    await field.press("ArrowDown");
    await expect(types.getByRole("button", { name: "All" })).toBeFocused();
    await page.keyboard.press("ArrowRight");
    await page.keyboard.press("ArrowRight");
    await page.keyboard.press("Enter");
    await expect(page.locator(".catalog-shelf h2")).toHaveText(["Albums"]);
    await page.keyboard.press("ArrowDown");
    const album = page.locator('[data-focus="search:ALBUMS:record"]');
    await expect(album).toBeFocused();
    await page.keyboard.press("ArrowUp");
    await expect(types.getByRole("button", { name: "Music" })).toBeFocused();
    // Only films answer this one, so there is no row and everything shows.
    await field.fill("dune part");
    await expect(page.locator(".catalog-shelf h2")).toHaveText(["Movies"]);
    await expect(types).toHaveCount(0);
    await field.fill("dune");
    await expect(page.locator(".catalog-shelf h2")).toHaveText(["Albums"]);
});
