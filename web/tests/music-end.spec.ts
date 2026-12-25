/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
import { execFileSync } from "node:child_process";
import { mkdirSync, readFileSync, unlinkSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { expect, test } from "@playwright/test";
import { fixture, signIn } from "./fixtures";

const headers = { "access-control-allow-origin": "*" },
    LONG = 7 * 60,
    SHORT = 20;
const song = (seconds: number, name: string) => {
    const dir = join(tmpdir(), "pictureshow-web-media");
    mkdirSync(dir, { recursive: true });
    const file = join(dir, `${name}-${process.pid}.flac`);
    // Silence, then noise, so that a place guessed from the file's size is minutes off.
    execFileSync("ffmpeg", [
        ..."-v error -y -f lavfi -i".split(" "),
        `aevalsrc='gte(t,${seconds / 2})*0.05*(random(0)*2-1)':s=22050:d=${seconds}`,
        file,
    ]);
    const bytes = readFileSync(file);
    unlinkSync(file);
    return bytes;
};
test("a long FLAC jumped to near its end ends on time, and the next song starts", async ({
    page,
    browserName,
}) => {
    // Without a sound device Firefox's audio clock stands still, and the test machines have none.
    test.skip(browserName === "firefox", "no sound device");
    test.slow();
    const files: Record<string, Buffer> = {
        long: song(LONG, "long"),
        after: song(SHORT, "after"),
    };
    const track = (Id: string, Name: string, seconds: number) => ({
            Id,
            Name,
            Type: "Audio",
            MediaType: "Audio",
            RunTimeTicks: seconds * 1e7,
            Artists: ["The Testers"],
        }),
        tracks = [
            track("long", "The Long One", LONG),
            track("after", "The Next One", SHORT),
        ];
    await fixture(page);
    await page.route("https://jellyfin.example/**", async (route) => {
        const url = new URL(route.request().url()),
            p = url.pathname,
            id = p.split("/")[2];
        if (route.request().method() === "OPTIONS") return route.fallback();
        if (p === "/Items/series")
            return route.fulfill({
                headers,
                json: {
                    Id: "series",
                    Name: "Album",
                    Type: "MusicAlbum",
                    UserData: {},
                },
            });
        if (
            p === "/Items" &&
            url.search.includes("series") &&
            !url.searchParams.has("ids")
        )
            return route.fulfill({
                headers,
                json: { Items: tracks, TotalRecordCount: 2 },
            });
        if (files[id] && p.endsWith("/PlaybackInfo"))
            return route.fulfill({
                headers,
                json: {
                    PlaySessionId: id,
                    MediaSources: [
                        {
                            Id: id,
                            Container: "flac",
                            SupportsDirectPlay: true,
                            MediaStreams: [
                                { Index: 0, Type: "Audio", Codec: "flac" },
                            ],
                        },
                    ],
                },
            });
        if (p.startsWith("/Audio/") && files[id])
            return route.fulfill({
                headers,
                contentType: "audio/flac",
                body: files[id],
            });
        return route.fallback();
    });
    await signIn(page);
    await page.locator('[data-focus$=":series"]').first().click();
    await page.getByRole("button", { name: "Play", exact: true }).click();
    const place = page.getByRole("slider", { name: "Song position" });
    await expect
        .poll(async () => Number(await place.inputValue()), { timeout: 20000 })
        .toBeGreaterThan(0.5);
    // Cleared and put back, the next song is still the next one.
    await page.getByRole("button", { name: "Up next" }).click();
    await page.getByRole("button", { name: "Clear up next" }).click();
    await expect(page.getByText("Cleared 1 song")).toBeVisible();
    await page.getByRole("button", { name: "Undo Clear" }).click();
    await expect(page.locator(".queue-line")).toHaveCount(2);
    await page.keyboard.press("Escape");
    const jump = (to: number) =>
        place.evaluate((el: HTMLInputElement, to) => {
            // As a finger does it; React hears the event, not the value.
            Object.getOwnPropertyDescriptor(
                HTMLInputElement.prototype,
                "value",
            )!.set!.call(el, String(to));
            el.dispatchEvent(new Event("input", { bubbles: true }));
        }, to);
    // GitHub's WebKit sometimes can't open so long a FLAC at all, or takes its length for another. Then the app asks for a
    // converted one, which this server hasn't got, and there is no jump to look at.
    test.skip(
        browserName === "webkit" &&
            (Number(await place.getAttribute("max")) !== LONG ||
                !(await page
                    .getByRole("heading", { name: "The Long One" })
                    .isVisible()) ||
                !(await page
                    .getByRole("button", { name: "Pause", exact: true })
                    .isVisible())),
        "this WebKit didn't open the file",
    );
    await jump(LONG - 8);
    const jumped = Date.now();
    await expect(
        page.getByRole("heading", { name: "The Next One" }),
    ).toBeVisible({ timeout: 20000 });
    const took = (Date.now() - jumped) / 1000;
    expect(took).toBeGreaterThan(7.5);
    expect(took).toBeLessThan(10.5);
    await expect
        .poll(async () => Number(await place.inputValue()))
        .toBeGreaterThan(1);
    // Played out, it stands at its first song, paused, and Play starts it over.
    await jump(SHORT - 2);
    await expect(
        page.getByRole("heading", { name: "The Long One" }),
    ).toBeVisible({ timeout: 10000 });
    expect(Number(await place.inputValue())).toBe(0);
    await page.waitForTimeout(1500);
    expect(Number(await place.inputValue())).toBe(0);
    await page
        .getByRole("dialog", { name: "Now playing" })
        .getByRole("button", { name: "Play", exact: true })
        .click();
    await expect
        .poll(async () => Number(await place.inputValue()), { timeout: 20000 })
        .toBeGreaterThan(0.5);
});
