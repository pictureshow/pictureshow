/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
// AUTH-01/02 on web: joining without typing where the app stands beside a Jellyfin.
import { expect, test, type Page } from "@playwright/test";
import { fixture } from "./fixtures";

const info = {
        Id: "server",
        ServerName: "Evening Cinema",
        Version: "10.11.0",
        ProductName: "Jellyfin Server",
    },
    code = (page: Page) => page.getByText("123456", { exact: true });
/** The app on a host of its own; `at` is where a Jellyfin answers there. */
async function served(page: Page, at?: string, host = "films.home.arpa") {
    const f = await fixture(page),
        asked: { path: string; headers: Record<string, string> }[] = [];
    await page.route(`http://${host}/**`, async (route) => {
        const request = route.request(),
            path = new URL(request.url()).pathname;
        if (path.endsWith("/System/Info/Public")) {
            asked.push({ path, headers: await request.allHeaders() });
            // Elsewhere the host gives the app's own page, as many do.
            return path === `${at}/System/Info/Public`
                ? route.fulfill({ json: info })
                : route.fulfill({
                      contentType: "text/html",
                      body: "<!doctype html>",
                  });
        }
        if (at !== undefined && path === `${at}/QuickConnect/Enabled`)
            return route.fulfill({ json: true });
        if (at !== undefined && path === `${at}/QuickConnect/Initiate`)
            return route.fulfill({ json: { Code: "123456", Secret: "s" } });
        if (at !== undefined && path === `${at}/QuickConnect/Connect`)
            return route.fulfill({ json: { Authenticated: false } });
        if (at !== undefined && path === `${at}/Users/Public`)
            return route.fulfill({ json: [] });
        // A test can be over before the last of the app's files is through.
        try {
            const answer = await page.request.get(
                "http://127.0.0.1:4174" + path,
            );
            await route.fulfill({
                contentType: answer.headers()["content-type"],
                body: await answer.body(),
            });
        } catch {}
    });
    await page.goto(`http://${host}/`);
    return Object.assign(f, { asked });
}

test("an app beside its Jellyfin offers it, and two clicks reach the code", async ({
    page,
}) => {
    const f = await served(page, "/jellyfin", "films.example"),
        mine = page.getByRole("button", { name: /Evening Cinema/ });
    await expect(mine).toBeFocused();
    await expect(page.getByLabel("Server address")).toHaveCount(0);
    expect(f.asked.map((r) => r.path)).toEqual([
        "/System/Info/Public",
        "/jellyfin/System/Info/Public",
    ]);
    for (const { headers } of f.asked) {
        expect(headers.authorization).toBeUndefined();
        expect(headers.cookie).toBeUndefined();
    }
    await page.keyboard.press("Enter");
    // Nobody typed this address, and it isn't one at home (AUTH-29).
    await expect(code(page)).toHaveCount(0);
    await page.getByRole("button", { name: "Connect", exact: true }).click();
    await expect(code(page)).toBeVisible();
    await page.getByRole("button", { name: "Use a password" }).click();
    await expect(page.getByLabel("Username")).toBeFocused();
    // Back to the code, then out.
    await page.getByRole("button", { name: "Use a code" }).click();
    await expect(code(page)).toBeVisible();
});

test("no Jellyfin beside the app: the address field is there at once", async ({
    page,
}) => {
    await served(page);
    await expect(page.getByLabel("Server address")).toBeFocused();
    await expect(page.getByText("Your server", { exact: true })).toHaveCount(0);
});

test("Back from a code that came by itself leaves sign-in; a server without codes shows the form", async ({
    page,
}) => {
    await served(page, "");
    await page.getByRole("button", { name: /Evening Cinema/ }).click();
    await expect(code(page)).toBeVisible();
    await page.keyboard.press("Escape");
    await expect(page.locator(".welcome")).toBeVisible();
    await page.route("**/QuickConnect/Enabled", (r) =>
        r.fulfill({ json: false }),
    );
    await page
        .getByRole("button", { name: /Evening Cinema/ })
        .first()
        .click();
    await expect(page.getByLabel("Username")).toBeFocused();
});
