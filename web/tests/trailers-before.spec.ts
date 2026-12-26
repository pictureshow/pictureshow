/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
import { expect, test } from "@playwright/test";
import { fixture, movie, openMovieCard, signIn } from "./fixtures";

// PLAY-36: the server hears nothing of a trailer, and of the film only once the film itself plays.
test("trailers before a film are never told as watched", async ({ page }) => {
    const { reports } = await fixture(page),
        cors = { "access-control-allow-origin": "*" },
        trailer = {
            ...movie,
            Id: "trailer",
            Type: "Trailer",
            Name: "Coming Soon",
            UserData: {},
        };
    let asked = 0;
    await page.route("https://jellyfin.example/Items/**", (r) => {
        if (r.request().method() !== "GET") return r.fallback();
        const path = new URL(r.request().url()).pathname;
        if (path === "/Items/movie/Intros") {
            asked++;
            return r.fulfill({ headers: cors, json: { Items: [trailer] } });
        }
        if (path === "/Items/trailer")
            return r.fulfill({ headers: cors, json: trailer });
        return r.fallback();
    });
    await signIn(page);
    await openMovieCard(page);
    const trailers = page.getByRole("dialog", { name: "Coming Soon" }),
        at = () =>
            trailers.locator("video").evaluate((v) => {
                return (v as HTMLVideoElement).currentTime;
            }),
        begin = page.getByRole("button", { name: "Play from start" });

    await begin.click();
    await expect.poll(at, { timeout: 15000 }).toBeGreaterThan(0.5);
    await page.keyboard.press("Escape");
    await expect(begin).toBeVisible();
    expect(reports).toEqual([]);

    await begin.click();
    await expect.poll(at, { timeout: 15000 }).toBeGreaterThan(0.5);
    expect(reports).toEqual([]);
    await trailers.getByRole("button", { name: "Skip to the film" }).click();
    await expect.poll(() => reports.length, { timeout: 15000 }).toBeTruthy();
    expect(reports[0].path).toBe("/Sessions/Playing");
    expect(reports[0].body.PositionTicks).toBeLessThan(3e7);
    expect(new Set(reports.map((r) => r.body.ItemId))).toEqual(
        new Set(["movie"]),
    );
    expect(asked).toBe(2);
});
