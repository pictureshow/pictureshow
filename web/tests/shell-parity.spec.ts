/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
import { test, expect } from "@playwright/test";
import axe from "axe-core";
import {
    fixture,
    signIn,
    movie,
    signedInAs,
    openSettings,
    openGroup,
    openAccounts,
    withPassword,
} from "./fixtures";
async function scan(page: any) {
    await page.addScriptTag({ content: axe.source });
    const violations = await page.evaluate(
        async () =>
            await (window as any).axe.run(document, {
                runOnly: {
                    type: "tag",
                    values: ["wcag2a", "wcag2aa", "wcag21a", "wcag21aa"],
                },
            }),
    );
    expect(violations.violations).toEqual([]);
}
test("saved accounts isolate device identities, Cancel restores opener, and local removal works offline", async ({
    page,
}) => {
    await fixture(page);
    await signIn(page);
    await openAccounts(page);
    await page
        .getByRole("button", { name: "Add someone on Evening Cinema" })
        .click();
    await page.route(
        "https://jellyfin.example/Users/AuthenticateByName",
        (route) =>
            route.fulfill({
                contentType: "application/json",
                headers: { "access-control-allow-origin": "*" },
                body: JSON.stringify({
                    User: { Id: "guest", Name: "Guest" },
                    ServerId: "server",
                    AccessToken: "guest-token",
                }),
            }),
    );
    await withPassword(page);
    await page.getByLabel("Username").fill("Guest");
    await page.getByLabel("Password", { exact: true }).fill("password");
    await page.getByRole("button", { name: "Sign in", exact: true }).click();
    await expect(
        page.locator(signedInAs, { hasText: /^Guest · / }),
    ).toHaveCount(1);
    const state = await page.evaluate(() =>
        JSON.parse(localStorage.getItem("pictureshow.accounts.v1")!),
    );
    expect(state.accounts).toHaveLength(2);
    expect(new Set(state.accounts.map((a: any) => a.deviceId)).size).toBe(2);
    await openAccounts(page);
    await page
        .getByText("Manage saved sign-ins on Evening Cinema", { exact: true })
        .click();
    const remove = page.getByRole("button", {
        name: "Remove Viewer",
        exact: true,
    });
    await remove.click();
    await expect(
        page.getByRole("button", { name: "Cancel", exact: true }),
    ).toBeFocused();
    await page.keyboard.press("ArrowRight");
    await expect(
        page.getByRole("button", { name: "Remove", exact: true }),
    ).toBeFocused();
    await page.keyboard.press("ArrowLeft");
    await expect(
        page.getByRole("button", { name: "Cancel", exact: true }),
    ).toBeFocused();
    await page.keyboard.press("Escape");
    await expect(remove).toBeFocused();
    await page.route("https://jellyfin.example/Sessions/Logout", (route) =>
        route.abort("failed"),
    );
    await remove.click();
    await page.getByRole("button", { name: "Remove", exact: true }).click();
    await expect(remove).toHaveCount(0);
    const saved = await page.evaluate(() =>
        JSON.parse(localStorage.getItem("pictureshow.accounts.v1")!),
    );
    expect(saved.accounts.map((a: any) => a.user.Id)).toEqual(["guest"]);
    await scan(page);
});
test("settings preserve unknown server fields and rejected desired writes can retry", async ({
    page,
}) => {
    await fixture(page);
    let config: any = {
            AudioLanguagePreference: "eng",
            SubtitleMode: "Default",
            FuturePreference: { retained: true },
        },
        writes: any[] = [],
        fail = true;
    await page.route("https://jellyfin.example/Users/viewer", (route) =>
        route.fulfill({
            contentType: "application/json",
            headers: { "access-control-allow-origin": "*" },
            body: JSON.stringify({ Configuration: config }),
        }),
    );
    await page.route(
        "https://jellyfin.example/Users/Configuration?**",
        (route) => {
            const b = route.request().postDataJSON();
            writes.push(b);
            if (fail) {
                fail = false;
                return route.fulfill({
                    status: 503,
                    headers: { "access-control-allow-origin": "*" },
                    body: "Try again",
                });
            }
            config = b;
            return route.fulfill({
                status: 204,
                headers: { "access-control-allow-origin": "*" },
            });
        },
    );
    await signIn(page);
    await openSettings(page, "Playback");
    await expect(
        page.getByRole("combobox", { name: "Credits", exact: true }),
    ).toHaveValue("Ask");
    await page
        .getByRole("combobox", { name: "At home", exact: true })
        .selectOption("10");
    await openGroup(page, "Subtitles & languages");
    await page
        .getByRole("combobox", { name: "Subtitle size", exact: true })
        .selectOption("Large");
    await page
        .getByRole("combobox", { name: "Spoken language", exact: true })
        .selectOption("spa");
    await expect(
        page.getByRole("button", { name: "Retry preferences" }),
    ).toBeVisible();
    await expect(
        page.getByRole("combobox", { name: "Spoken language", exact: true }),
    ).toHaveValue("eng");
    await page.getByRole("button", { name: "Retry preferences" }).click();
    await expect(
        page.getByRole("combobox", { name: "Spoken language", exact: true }),
    ).toHaveValue("spa");
    expect(writes[1]).toEqual({
        ...writes[0],
        FuturePreference: { retained: true },
    });
    await scan(page);
    await page.reload();
    // Reload restores the safe Settings route; its desktop navigation is the rail.
    await expect(
        page.getByRole("heading", { name: "Settings", exact: true }),
    ).toBeVisible();
    await expect(
        page.getByRole("combobox", { name: "Subtitle size", exact: true }),
    ).toHaveValue("Large");
    await openGroup(page, "Playback");
    await expect(
        page.getByRole("combobox", {
            name: "At home",
            exact: true,
        }),
    ).toHaveValue("10");
});
test("Settings reads the server language settings, and a failed read says so with its own Retry", async ({
    page,
}) => {
    await fixture(page);
    await signIn(page);
    // The shared fixture answers the user's configuration, so a healthy Settings
    // shows its server-saved language choices and no error.
    await openSettings(page, "Subtitles & languages");
    await expect(
        page.getByRole("combobox", { name: "Spoken language", exact: true }),
    ).toHaveValue("");
    await expect(page.getByRole("alert")).toHaveCount(0);
    await page.goBack();
    await expect(page.locator(".home-hero")).toBeVisible();
    let fail = true;
    await page.route("https://jellyfin.example/Users/viewer", (route) =>
        fail
            ? route.fulfill({
                  status: 503,
                  headers: { "access-control-allow-origin": "*" },
                  body: "Try again",
              })
            : route.fallback(),
    );
    await page
        .getByRole("navigation", { name: "Main navigation" })
        .getByRole("button", { name: "Settings", exact: true })
        .click();
    // SET-09: the failure replaces the Loading label; it never claims to still load.
    await expect(
        page.getByText("Your language settings could not be loaded."),
    ).toBeVisible();
    await expect(page.getByText("Loading your language settings…")).toHaveCount(
        0,
    );
    fail = false;
    await page.getByRole("button", { name: "Retry loading languages" }).click();
    await expect(
        page.getByRole("combobox", { name: "Spoken language", exact: true }),
    ).toHaveValue("");
    await expect(
        page.getByText("Your language settings could not be loaded."),
    ).toHaveCount(0);
});
test("an error that renders above Settings' landing focus keeps that focus fully on screen", async ({
    page,
}) => {
    await fixture(page);
    await signIn(page);
    // A 1280x700 window at 130% zoom: the first setting lands near the bottom of
    // the window, so the error banner's height is enough to push it off screen.
    await page.setViewportSize({ width: 985, height: 540 });
    let release!: () => void;
    const held = new Promise<void>((r) => (release = r));
    await page.route("https://jellyfin.example/Users/viewer", async (route) => {
        await held;
        await route.fulfill({
            status: 503,
            headers: { "access-control-allow-origin": "*" },
            body: "Try again",
        });
    });
    await page
        .getByRole("navigation", { name: "Main navigation" })
        .getByRole("button", { name: "Settings", exact: true })
        .click();
    await expect(
        page.getByRole("heading", { name: "Settings", exact: true }),
    ).toBeFocused();
    const heading = page.getByRole("heading", {
        name: "Settings",
        exact: true,
    });
    // Make the landing heading just fit. A banner taller than this remaining
    // gap really would push it out without the landing-focus layout guard.
    const bounds = (await heading.boundingBox())!;
    await page.setViewportSize({
        width: 985,
        height: Math.ceil(bounds.y + bounds.height + 8),
    });
    await expect(heading).toBeInViewport({ ratio: 1 });
    // The failed read now inserts the app's error banner above the page.
    release();
    await expect(page.getByRole("alert")).toBeVisible();
    // The banner did push the page down, and focus stayed fully in view anyway.
    const pushed = await page.evaluate(() => scrollY);
    expect(pushed).toBeGreaterThan(0);
    await expect(heading).toBeFocused();
    await expect(heading).toBeInViewport({ ratio: 1 });
});
test("once the viewer scrolls Settings, a late error does not pull the page back to focus", async ({
    page,
}) => {
    await fixture(page);
    await signIn(page);
    await page.setViewportSize({ width: 985, height: 615 });
    let release!: () => void;
    const held = new Promise<void>((r) => (release = r));
    await page.route("https://jellyfin.example/Users/viewer", async (route) => {
        await held;
        await route.fulfill({
            status: 503,
            headers: { "access-control-allow-origin": "*" },
            body: "Try again",
        });
    });
    await page
        .getByRole("navigation", { name: "Main navigation" })
        .getByRole("button", { name: "Settings", exact: true })
        .click();
    await expect(
        page.getByRole("heading", { name: "Settings", exact: true }),
    ).toBeFocused();
    await openGroup(page, "Playback");
    const select = page.getByLabel("At home", { exact: true });
    await select.focus();
    await expect(select).toBeFocused();
    await page.mouse.move(400, 400);
    await page.mouse.wheel(0, 900);
    await expect.poll(() => page.evaluate(() => scrollY)).toBeGreaterThan(500);
    await expect(select).not.toBeInViewport();
    const scrolled = await page.evaluate(() => scrollY);
    release();
    await expect(page.locator("div.error")).toBeVisible();
    await expect(select).toBeFocused();
    // The viewer's place is kept: no jump back up to the focused select.
    await expect(select).not.toBeInViewport();
    expect(await page.evaluate(() => scrollY)).toBeGreaterThanOrEqual(scrolled);
});
test("About, all bundled license text, device JSON and unavailable support are reachable and readable", async ({
    page,
}) => {
    await fixture(page);
    await signIn(page);
    await openSettings(page, "Help & about");
    await page.getByRole("button", { name: /^About Pictureshow/ }).click();
    await expect(
        page.getByText("Web 0.1.0 · MPL-2.0 · Legitimate LLC"),
    ).toBeVisible();
    await page
        .getByRole("button", { name: "Open-source licenses", exact: true })
        .click();
    await expect(page.getByText("7 bundled dependencies")).toBeVisible();
    const hls = page.locator('[data-focus="license:3"]');
    await hls.click();
    await expect(
        page.getByRole("heading", { name: "hls.js", exact: true }),
    ).toBeVisible();
    await expect(page.locator(".license-text").last()).toBeVisible();
    await scan(page);
    await page.keyboard.press("Escape");
    await expect(hls).toBeFocused();
    await page.keyboard.press("Escape");
    // Back goes through the browser's history, which answers later, so wait for each step before the next press.
    await expect(
        page.getByRole("button", { name: "Open-source licenses", exact: true }),
    ).toBeVisible();
    await page.keyboard.press("Escape");
    await page
        .getByRole("button", {
            name: "What this browser can play",
            exact: true,
        })
        .click();
    await page.getByText("Technical details").click();
    await page
        .getByRole("button", { name: "View device profile JSON" })
        .click();
    await expect(page.locator("pre").first()).toContainText("Pictureshow Web");
    await page.keyboard.press("Escape");
    await page
        .getByRole("button", { name: "Support Pictureshow", exact: true })
        .click();
    await expect(
        page.getByRole("heading", {
            name: "You can't become a supporter in the web app yet",
        }),
    ).toBeFocused();
    await expect(
        page.getByRole("button", { name: /Become a supporter/ }),
    ).toHaveCount(0);
    await scan(page);
});
test("phone bottom tabs, touch password visibility and persistence survive resize and reload", async ({
    page,
}) => {
    await page.setViewportSize({ width: 390, height: 844 });
    await fixture(page);
    await page.goto("/");
    await page.getByLabel("Server address").fill("https://jellyfin.example");
    await page.keyboard.press("Enter");
    await withPassword(page);
    await page.getByLabel("Password", { exact: true }).fill("private");
    await page
        .getByRole("button", { name: "Show password", exact: true })
        .click();
    await expect(page.getByLabel("Password", { exact: true })).toHaveAttribute(
        "type",
        "text",
    );
    await page
        .getByRole("button", { name: "Hide password", exact: true })
        .click();
    await page.getByLabel("Username").fill("Viewer");
    await page.getByRole("button", { name: "Sign in", exact: true }).click();
    await page
        .getByRole("navigation", { name: "Main navigation" })
        .getByRole("button", { name: "Libraries", exact: true })
        .click();
    await expect(
        page.getByRole("heading", { name: "Libraries", exact: true }),
    ).toBeVisible();
    await page.setViewportSize({ width: 844, height: 390 });
    await expect(
        page.getByRole("heading", { name: "Libraries", exact: true }),
    ).toBeVisible();
    await page.setViewportSize({ width: 390, height: 844 });
    await scan(page);
    await page.reload();
    await expect(
        page.getByRole("heading", { name: "Libraries", exact: true }),
    ).toBeVisible();
});

test("returning detail stays visible and queues the offered favorite until final reporting finishes", async ({
    page,
}) => {
    const f = await fixture(page);
    let release!: () => void;
    const held = new Promise<void>((r) => (release = r));
    let favorites = 0,
        acknowledged = false;
    await page.route("https://jellyfin.example/Items?**", (route) =>
        route.fulfill({
            contentType: "application/json",
            headers: { "access-control-allow-origin": "*" },
            body: JSON.stringify({
                Items: [
                    {
                        ...movie,
                        UserData: {
                            PlaybackPositionTicks: acknowledged ? 20e7 : 10e7,
                        },
                    },
                ],
            }),
        }),
    );
    await page.route(
        "https://jellyfin.example/Sessions/Playing/Stopped",
        async (route) => {
            await held;
            acknowledged = true;
            await route.fulfill({
                status: 204,
                headers: { "access-control-allow-origin": "*" },
            });
        },
    );
    await page.route(
        "https://jellyfin.example/UserFavoriteItems/movie?**",
        async (route) => {
            favorites++;
            await route.fulfill({
                contentType: "application/json",
                headers: { "access-control-allow-origin": "*" },
                body: JSON.stringify({
                    IsFavorite: true,
                    PlaybackPositionTicks: 10e7,
                }),
            });
        },
    );
    await signIn(page);
    await page.locator('[data-focus="resume:movie"]').click();
    await page.getByRole("button", { name: "Resume from 0:10" }).click();
    await expect
        .poll(() => f.reports.some((r) => r.path === "/Sessions/Playing"))
        .toBe(true);
    await page.getByRole("button", { name: "Stop and go back" }).click();
    await expect(
        page.getByRole("heading", { name: "The Test Picture", exact: true }),
    ).toBeVisible();
    await expect(
        page.getByText(/^(Item loaded\. )?Saving progress…$/),
    ).toBeVisible();
    const favorite = page.locator('[data-focus="favorite"]');
    await favorite.focus();
    await page.keyboard.press("Enter");
    expect(favorites).toBe(0);
    release();
    await expect.poll(() => favorites).toBe(1);
    await expect(
        page.getByRole("button", { name: "Resume from 0:20", exact: true }),
    ).toBeVisible();
    await expect(
        page.getByText(/^(Item loaded\. )?Saving progress…$/),
    ).toHaveCount(0);
    await expect(page.locator("video")).toHaveCount(0);
});

test("failed final report retries its exact viewing snapshot before fresh actions release", async ({
    page,
}) => {
    await fixture(page);
    let attempts: any[] = [];
    const saved: any[] = [];
    await page.route(/\/UserItems\/movie\/UserData/, async (route) => {
        if (route.request().method() === "POST")
            saved.push(route.request().postDataJSON());
        await route.fallback();
    });
    await page.route(
        "https://jellyfin.example/Sessions/Playing/Stopped",
        (route) => {
            attempts.push(route.request().postDataJSON());
            // Both of the player's own attempts fail.
            return route.fulfill({
                status: attempts.length <= 2 ? 503 : 204,
                headers: { "access-control-allow-origin": "*" },
                body: attempts.length <= 2 ? "Unavailable" : undefined,
            });
        },
    );
    await signIn(page);
    await page.locator('[data-focus="resume:movie"]').click();
    await page.getByRole("button", { name: "Resume from 0:10" }).click();
    await expect
        .poll(() =>
            page
                .locator("video")
                .evaluate((v: HTMLVideoElement) => v.currentTime),
        )
        .toBeGreaterThan(10.8);
    await page.getByRole("button", { name: "Stop and go back" }).click();
    const retry = page.getByRole("button", {
        name: "Retry saving progress",
        exact: true,
    });
    await expect(retry).toBeVisible();
    // A report error guards commands; a press is accepted as pending (CAT-13).
    await expect(page.locator('[data-focus="play"]')).toHaveAttribute(
        "data-state",
        "pending",
    );
    await expect(page.locator('[data-focus="play"]')).toHaveAttribute(
        "aria-disabled",
        "false",
    );
    await retry.click();
    await expect.poll(() => saved).toHaveLength(1);
    // Eleven seconds of a whole film: the server keeps no place for that, whichever way it is told.
    expect(saved[0].PlaybackPositionTicks).toBe(0);
    expect(attempts).toHaveLength(2);
    expect(attempts[1]).toEqual(attempts[0]);
    await expect(page.locator('[data-focus="play"]')).toHaveAttribute(
        "data-state",
        "ready",
    );
});

test("native browser Back restores catalog focus and unwinds player controls before stopping", async ({
    page,
}) => {
    const f = await fixture(page);
    await signIn(page);
    const card = page.locator('[data-focus="resume:movie"]');
    await card.click();
    await expect(
        page.getByRole("heading", { name: "The Test Picture", exact: true }),
    ).toBeVisible();
    await page.goBack();
    await expect(card).toBeFocused();
    await page.goForward();
    await expect(
        page.getByRole("button", { name: "Resume from 0:10" }),
    ).toBeVisible();
    await page.getByRole("button", { name: "Resume from 0:10" }).click();
    await expect
        .poll(() => f.reports.some((r) => r.path === "/Sessions/Playing"))
        .toBe(true);
    await page
        .getByRole("button", { name: "Audio & subtitles", exact: true })
        .click();
    await page.goBack();
    await expect(page.getByRole("dialog")).toBeHidden();
    await expect(page.locator("video")).toBeFocused();
    await page.goBack();
    await expect(
        page.getByRole("button", { name: "Stop and go back" }),
    ).toBeHidden();
    await expect(page.locator("video")).toBeVisible();
    await page.goBack();
    await expect(
        page.getByRole("button", { name: /Resume from/ }),
    ).toBeVisible();
    await expect
        .poll(() => f.reports.filter((r) => r.path.endsWith("/Stopped")).length)
        .toBe(1);
});

test("external playback entry resolves current-account detail and bounded position, while malformed links recover", async ({
    page,
}) => {
    const observed = await fixture(page);
    await signIn(page);
    let release!: () => void, entered!: () => void;
    const gate = new Promise<void>((resolve) => (release = resolve)),
        requested = new Promise<void>((resolve) => (entered = resolve));
    await page.route(
        "https://jellyfin.example/Items/movie?**",
        async (route) => {
            entered();
            await gate;
            await route.fallback();
        },
    );
    await page.goto("/#item=movie&positionMs=20000");
    await requested;
    // A queued hash notification after URL consumption must not cancel its held read.
    await expect.poll(() => page.evaluate(() => location.hash)).toBe("");
    await page.evaluate(() =>
        window.dispatchEvent(new HashChangeEvent("hashchange")),
    );
    await page.waitForTimeout(50);
    release();
    await expect(page.locator("video")).toBeVisible();
    await expect.poll(() => observed.negotiations.length).toBeGreaterThan(0);
    expect(observed.negotiations.at(-1).StartTimeTicks).toBe(20e7);
    await page
        .getByRole("button", { name: "Stop and go back", exact: true })
        .click();
    await expect(
        page.getByRole("heading", { name: movie.Name, exact: true }),
    ).toBeVisible();
    await page.goto("/#item=..%2Fforeign&positionMs=-1");
    await expect(page.getByRole("alert")).toContainText(
        "playback link is invalid",
    );
    await expect(page.locator("video")).toHaveCount(0);
});

test("a transient saved-account read failure keeps the sign-in and retries hydration", async ({
    page,
}) => {
    await fixture(page);
    await signIn(page);
    await page.addInitScript(() => {
        const read = Storage.prototype.getItem;
        let first = true;
        Storage.prototype.getItem = function (key: string) {
            if (key === "pictureshow.accounts.v1" && first) {
                first = false;
                throw Error("Temporary storage unavailable");
            }
            return read.call(this, key);
        };
    });
    await page.reload();
    await expect(
        page.getByRole("button", { name: "Retry saved sign-ins" }),
    ).toBeVisible();
    await page.getByRole("button", { name: "Retry saved sign-ins" }).click();
    await expect(
        page.locator(signedInAs, { hasText: /^Viewer · / }),
    ).toHaveCount(1);
    expect(
        await page.evaluate(
            () =>
                JSON.parse(localStorage.getItem("pictureshow.accounts.v1")!)
                    .accounts.length,
        ),
    ).toBe(1);
});

test("an upgraded session sign-in commits persistently before a fresh browser tab reopens it", async ({
    page,
    context,
}) => {
    await fixture(page);
    await signIn(page);
    const oldIdentity = await page.evaluate(() => {
        const old = JSON.parse(
            localStorage.getItem("pictureshow.accounts.v1")!,
        );
        sessionStorage.setItem(
            "pictureshow.account",
            JSON.stringify(old.accounts[0]),
        );
        localStorage.removeItem("pictureshow.accounts.v1");
        return old.accounts[0].deviceId;
    });
    await page.reload();
    await expect(
        page.locator(signedInAs, { hasText: /^Viewer · / }),
    ).toHaveCount(1);
    expect(
        await page.evaluate(() =>
            sessionStorage.getItem("pictureshow.account"),
        ),
    ).toBe(null);
    const reopened = await context.newPage();
    await fixture(reopened);
    await reopened.goto("/");
    await expect(
        reopened.locator(signedInAs, { hasText: /^Viewer · / }),
    ).toHaveCount(1);
    expect(
        await reopened.evaluate(
            () =>
                JSON.parse(localStorage.getItem("pictureshow.accounts.v1")!)
                    .accounts[0].deviceId,
        ),
    ).toBe(oldIdentity);
    await reopened.close();
});

test("a saved PIN gates reload and failed attempts survive another reload", async ({
    page,
}) => {
    await fixture(page);
    await signIn(page);
    await page.locator('[data-root="settings"]:visible').first().click();
    await page.getByRole("button", { name: /Set a PIN/ }).click();
    const digits = async (pin: string) => {
        for (const digit of pin) await page.keyboard.press(digit);
        await expect(
            page.getByRole("button", { name: "OK", exact: true }),
        ).toBeFocused();
        await page.keyboard.press("Enter");
    };
    await digits("2397");
    await expect(page.getByText("Confirm your PIN")).toBeVisible();
    await digits("2397");
    await expect(page.getByText("Change profile PIN")).toBeVisible();
    await page.reload();
    await expect(page.getByText("Enter your PIN")).toBeVisible();
    await expect(page.locator(".settings-page,.home-page,video")).toHaveCount(
        0,
    );
    await digits("1234");
    await expect(page.getByText(/Incorrect PIN/)).toBeVisible();
    await page.reload();
    await expect(page.getByText("Enter your PIN")).toBeVisible();
    const failures = () =>
        page.evaluate(
            () =>
                JSON.parse(
                    localStorage.getItem(
                        Object.keys(localStorage).find((k) =>
                            k.startsWith("pictureshow.pin."),
                        )!,
                    )!,
                ).failures,
        );
    expect(await failures()).toBe(1);
    await digits("2397");
    await expect(page.locator(".settings-page")).toBeVisible();
    expect(await failures()).toBe(0);
});

test("a PIN typed without a pause loses no digit", async ({ page }) => {
    await fixture(page);
    await signIn(page);
    await page.locator('[data-root="settings"]:visible').first().click();
    await page.getByRole("button", { name: /Set a PIN/ }).click();
    await expect(page.getByText("Choose a PIN")).toBeVisible();
    // Every key within one frame, for both rounds.
    await page.evaluate(async () => {
        const typed = ["2", "3", "9", "7", "Enter"];
        for (const key of [...typed, ...typed]) {
            (document.activeElement ?? document.body).dispatchEvent(
                new KeyboardEvent("keydown", {
                    key,
                    bubbles: true,
                    cancelable: true,
                }),
            );
            // A task of its own, as every key has, and no frame between two.
            await new Promise((done) => {
                const { port1, port2 } = new MessageChannel();
                port1.onmessage = done;
                port2.postMessage(0);
            });
        }
    });
    await expect(
        page.getByRole("button", { name: /Ask when Pictureshow/ }),
    ).toBeVisible();
});

test("letting a device in takes the PIN, and again after five minutes away", async ({
    page,
}) => {
    await page.clock.install();
    await fixture(page);
    await signIn(page);
    await page.locator('[data-root="settings"]:visible').first().click();
    // Each digit is waited for: with the clock held still a slow page is slower.
    const digits = async (pin: string) => {
            for (let n = 0; n < pin.length; n++) {
                await expect(
                    page.getByLabel(n === 1 ? "1 digit entered" : `${n} digits entered`, { exact: true }),
                ).toBeVisible();
                await page.keyboard.press(pin[n]);
            }
            await page.getByRole("button", { name: "OK", exact: true }).click();
        },
        away = async (minutes: string) => {
            const show = (hidden: boolean) =>
                page.evaluate((hidden) => {
                    Object.defineProperty(document, "hidden", {
                        configurable: true,
                        value: hidden,
                    });
                    document.dispatchEvent(new Event("visibilitychange"));
                }, hidden);
            await show(true);
            await page.clock.fastForward(minutes);
            await show(false);
        },
        pin = page.getByText("Enter your PIN"),
        code = page.getByLabel("Quick Connect code");
    await page.getByRole("button", { name: /Set a PIN/ }).click();
    await digits("2397");
    await expect(page.getByText("Confirm your PIN")).toBeVisible();
    await digits("2397");
    // Not asked for at the start, so only this page guards itself.
    await page.getByRole("button", { name: /Ask when Pictureshow/ }).click();
    await expect(pin).toBeVisible();
    await digits("2397");
    await expect(
        page.getByRole("button", { name: /Ask when Pictureshow opens\s*Off/ }),
    ).toBeVisible();
    await page.getByRole("button", { name: /Approve a sign-in/ }).click();
    await expect(pin).toBeVisible();
    await expect(code).toHaveCount(0);
    await digits("2397");
    await expect(code).toBeVisible();
    await away("04:00");
    await expect(code).toBeVisible();
    await away("05:00");
    await expect(pin).toBeVisible();
    await expect(code).toHaveCount(0);
});
