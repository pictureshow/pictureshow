/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
import { test, expect, type Page } from "@playwright/test";
import { fixture, signIn, movie } from "./fixtures";
const jsonHeaders = {
    "access-control-allow-origin": "*",
    "content-type": "application/json",
};
async function openMovie(page: Page) {
    await signIn(page);
    await page.locator('[data-focus="resume:movie"]').click();
    await page
        .getByRole("button", { name: "Resume from 0:10", exact: true })
        .click();
    await expect(page.locator("video")).toBeVisible();
    await expect
        .poll(
            () =>
                page
                    .locator("video")
                    .evaluate((v: HTMLVideoElement) => v.readyState),
            { timeout: 20000 },
        )
        .toBeGreaterThanOrEqual(2);
    await expect
        .poll(
            async () =>
                (await page
                    .locator("video")
                    .evaluate((v: HTMLVideoElement) => v.currentTime)) > 10.8 ||
                (await page
                    .getByRole("status")
                    .filter({ hasText: "Press Play" })
                    .count()) > 0,
            { timeout: 20000 },
        )
        .toBe(true);
    if (
        await page.getByRole("status").filter({ hasText: "Press Play" }).count()
    )
        await page.getByRole("button", { name: "Play", exact: true }).click();
    await expect
        .poll(
            () =>
                page
                    .locator("video")
                    .evaluate((v: HTMLVideoElement) => v.currentTime),
            { timeout: 20000 },
        )
        .toBeGreaterThan(10.8);
}
async function pause(page: Page) {
    await expect
        .poll(
            () =>
                page
                    .locator("video")
                    .evaluate((v: HTMLVideoElement) => v.currentTime),
            { timeout: 20000 },
        )
        .toBeGreaterThan(10.8);
    const button = page.getByRole("button", { name: "Pause", exact: true });
    if (await button.isVisible()) await button.click();
    await expect(
        page.getByRole("button", { name: "Play", exact: true }),
    ).toBeVisible();
}

test("player overlay, panel Back priority, audio choices and one viewing across track changes", async ({
    page,
}) => {
    const f = await fixture(page);
    await openMovie(page);
    const bounds = await page.locator("video").boundingBox();
    expect(bounds!.width).toBe(page.viewportSize()!.width);
    expect(bounds!.height).toBe(page.viewportSize()!.height);
    await pause(page);
    await page
        .getByRole("button", { name: "Audio & subtitles", exact: true })
        .click();
    const dialog = page.getByRole("dialog", {
        name: "Audio & subtitles",
        exact: true,
    });
    await expect(dialog).toBeVisible();
    // Off belongs to subtitles only, never to audio.
    await expect(
        dialog
            .getByRole("radiogroup", { name: "Audio tracks" })
            .getByRole("radio", { name: "Off", exact: true }),
    ).toHaveCount(0);
    await expect(
        dialog.getByRole("radio", { name: /English.*AAC/ }),
    ).toBeVisible();
    await page.getByRole("radio", { name: /Spanish/ }).click();
    await expect.poll(() => f.negotiations.at(-1)?.AudioStreamIndex).toBe(2);
    await expect(
        page.getByRole("button", { name: "Play", exact: true }),
    ).toBeVisible();
    const subtitlesButton = page.getByRole("button", {
        name: "Audio & subtitles",
        exact: true,
    });
    await subtitlesButton.focus();
    await subtitlesButton.click();
    await expect(
        page.getByRole("dialog", { name: "Audio & subtitles", exact: true }),
    ).toBeVisible();
    await expect(
        page
            .getByRole("dialog", { name: "Audio & subtitles", exact: true })
            .getByRole("radio", { name: "Off", exact: true }),
    ).toBeVisible();
    await page.keyboard.press("Escape");
    await expect(page.locator("video")).toBeFocused();
    await page.keyboard.press("Escape");
    await expect(
        page.getByRole("button", { name: "Stop and go back" }),
    ).toBeHidden();
    await page.keyboard.press("Enter");
    await expect(
        page.getByRole("button", { name: "Audio & subtitles", exact: true }),
    ).toBeFocused();
    expect(
        f.reports.filter((r) => r.path === "/Sessions/Playing"),
    ).toHaveLength(1);
    expect(f.reports.filter((r) => r.path.endsWith("/Stopped"))).toHaveLength(
        0,
    );
    await page.getByRole("button", { name: "Stop and go back" }).click();
    await expect
        .poll(() => f.reports.filter((r) => r.path.endsWith("/Stopped")).length)
        .toBe(1);
});

test("caption timing changes real cues, sheets trap D-pad focus, and explicit Off survives reopen", async ({
    page,
}) => {
    const f = await fixture(page);
    await openMovie(page);
    await pause(page);
    await page
        .getByRole("button", { name: "Audio & subtitles", exact: true })
        .click();
    await page.getByRole("radio", { name: /English captions/ }).click();
    await expect
        .poll(() =>
            page
                .locator("video")
                .evaluate(
                    (v: HTMLVideoElement) => v.textTracks[0]?.cues?.length ?? 0,
                ),
        )
        .toBeGreaterThan(0);
    const original = await page
        .locator("video")
        .evaluate((v: HTMLVideoElement) => v.textTracks[0].cues![0].startTime);
    await page
        .getByRole("button", { name: "Audio & subtitles", exact: true })
        .click();
    await page.getByRole("button", { name: "Later", exact: true }).click();
    await expect
        .poll(() =>
            page
                .locator("video")
                .evaluate(
                    (v: HTMLVideoElement) => v.textTracks[0].cues![0].startTime,
                ),
        )
        .toBeCloseTo(original + 0.1, 3);
    await page.getByRole("button", { name: "Reset", exact: true }).click();
    await expect
        .poll(() =>
            page
                .locator("video")
                .evaluate(
                    (v: HTMLVideoElement) => v.textTracks[0].cues![0].startTime,
                ),
        )
        .toBeCloseTo(original, 3);
    await page.getByRole("radio", { name: "Off", exact: true }).focus();
    await page.keyboard.press("ArrowDown");
    await expect(
        page.getByRole("radio", { name: /English captions/ }),
    ).toBeFocused();
    await page.keyboard.press("ArrowUp");
    await page.keyboard.press("Enter");
    await expect
        .poll(() => f.reports.at(-1)?.body.SubtitleStreamIndex)
        .toBe(-1);
    await page.getByRole("button", { name: "Stop and go back" }).click();
});

test("chapters and trickplay seek once and return to opener; credible intro exposes one skip action", async ({
    page,
}) => {
    const f = await fixture(page);
    await page.route(
        "https://jellyfin.example/Items/movie?**",
        async (route) => {
            const u = new URL(route.request().url());
            if (u.searchParams.get("fields") === "Chapters,Trickplay")
                return route.fulfill({
                    headers: jsonHeaders,
                    body: JSON.stringify({
                        Chapters: [
                            { Name: "Opening", StartPositionTicks: 0 },
                            { Name: "The middle", StartPositionTicks: 20e7 },
                        ],
                        Trickplay: {
                            source: {
                                "160": {
                                    Width: 160,
                                    Height: 90,
                                    TileWidth: 2,
                                    TileHeight: 2,
                                    ThumbnailCount: 8,
                                    Interval: 5000,
                                },
                            },
                        },
                    }),
                });
            await route.fallback();
        },
    );
    const sheets: string[] = [];
    await page.route(
        "https://jellyfin.example/Videos/movie/Trickplay/**",
        (route) => {
            sheets.push(new URL(route.request().url()).pathname);
            return route.fulfill({
                headers: { "access-control-allow-origin": "*" },
                contentType: "image/svg+xml",
                body: '<svg xmlns="http://www.w3.org/2000/svg" width="320" height="180"><rect width="320" height="180" fill="#625071"/></svg>',
            });
        },
    );
    await page.route(
        "https://jellyfin.example/MediaSegments/movie?**",
        (route) =>
            route.fulfill({
                headers: jsonHeaders,
                body: JSON.stringify({
                    Items: [
                        {
                            Id: "intro",
                            Type: "Intro",
                            StartTicks: 0,
                            EndTicks: 15e7,
                        },
                    ],
                }),
            }),
    );
    await openMovie(page);
    await pause(page);
    await expect(
        page.getByRole("button", { name: "Skip intro", exact: true }),
    ).toBeVisible();
    await page.getByRole("button", { name: "Skip intro", exact: true }).click();
    await expect(
        page.getByRole("button", { name: "Skip intro", exact: true }),
    ).toBeHidden();
    await expect
        .poll(() =>
            page
                .locator("video")
                .evaluate((v: HTMLVideoElement) => v.currentTime),
        )
        .toBeGreaterThanOrEqual(15);
    await page.getByRole("button", { name: "Chapters", exact: true }).click();
    const chapters = page.getByRole("region", { name: "Chapters" });
    await expect(chapters.locator("[aria-current]")).toContainText(
        "Playing now · 0:00",
    );
    await chapters.getByRole("button", { name: "The middle 0:20" }).click();
    await expect(chapters).toHaveCount(0);
    await expect(page.locator("video")).toBeFocused();
    await expect
        .poll(() =>
            page
                .locator("video")
                .evaluate((v: HTMLVideoElement) => v.currentTime),
        )
        .toBeGreaterThanOrEqual(20);
    await page.locator("video").focus();
    await page.keyboard.press("ArrowRight");
    await expect
        .poll(() => sheets.some((path) => path.endsWith("/160/1.jpg")))
        .toBe(true);
    expect(
        f.reports.filter((r) => r.path === "/Sessions/Playing"),
    ).toHaveLength(1);
    await page.getByRole("button", { name: "Stop and go back" }).click();
});

test("paused DirectPlay end waits for explicit Play, then advances to chronological next once", async ({
    page,
}) => {
    await page.addInitScript(() =>
        localStorage.setItem(
            "pictureshow.preferences",
            JSON.stringify({ screenReader: false }),
        ),
    );
    const f = await fixture(page);
    const current = {
            ...movie,
            Id: "episode",
            Name: "A Quiet Morning",
            Type: "Episode",
            SeriesId: "series",
            SeriesName: "Open Frames",
            ParentIndexNumber: 1,
            IndexNumber: 1,
        },
        next = {
            ...current,
            Id: "episode2",
            Name: "The Next Morning",
            IndexNumber: 2,
        };
    let completions = 0;
    await page.route(
        "https://jellyfin.example/Shows/series/Episodes?**",
        (route) =>
            route.fulfill({
                headers: jsonHeaders,
                body: JSON.stringify({ Items: [current, next] }),
            }),
    );
    await page.route(
        "https://jellyfin.example/UserPlayedItems/episode?**",
        (route) => {
            completions++;
            return route.fulfill({
                headers: jsonHeaders,
                body: JSON.stringify({ Played: true }),
            });
        },
    );
    await page.route("https://jellyfin.example/Items/episode2?**", (route) =>
        route.fulfill({ headers: jsonHeaders, body: JSON.stringify(next) }),
    );
    await signIn(page);
    await page.locator('[data-focus="next:episode"]').click();
    await page
        .getByRole("button", { name: /Resume from/, exact: false })
        .click();
    await expect(page.locator("video")).toBeVisible();
    await expect
        .poll(
            () =>
                page
                    .locator("video")
                    .evaluate((v: HTMLVideoElement) => v.readyState),
            { timeout: 20000 },
        )
        .toBeGreaterThanOrEqual(2);
    if (await page.locator("video").evaluate((v: HTMLVideoElement) => v.paused))
        await page.getByRole("button", { name: "Play", exact: true }).click();
    await pause(page);
    await page.locator("video").focus();
    await page.keyboard.press("ArrowRight");
    await page.keyboard.press("ArrowRight");
    await page.keyboard.press("ArrowRight");
    await expect
        .poll(() =>
            page.locator("video").evaluate((v: HTMLVideoElement) => ({
                paused: v.paused,
                seeking: v.seeking,
                ended: v.ended,
                insideFinalFrames:
                    v.currentTime < v.duration &&
                    v.duration - v.currentTime <= 0.5 &&
                    v.readyState >= HTMLMediaElement.HAVE_CURRENT_DATA,
            })),
        )
        .toEqual({
            paused: true,
            seeking: false,
            ended: false,
            insideFinalFrames: true,
        });
    await expect
        .poll(() =>
            f.reports.some(
                (r) =>
                    r.path === "/Sessions/Playing/Progress" &&
                    r.body.IsPaused === true &&
                    r.body.PositionTicks === current.RunTimeTicks,
            ),
        )
        .toBe(true);
    await expect(
        page.getByRole("button", { name: "Play", exact: true }),
    ).toBeVisible();
    expect(completions).toBe(0);
    expect(f.reports.filter((r) => r.path.endsWith("/Stopped"))).toHaveLength(
        0,
    );
    await page.getByRole("button", { name: "Play", exact: true }).click();
    await expect.poll(() => completions, { timeout: 20000 }).toBe(1);
    await expect(
        page.getByRole("heading", { name: /The Next Morning$/ }),
    ).toBeVisible();
    const stopped = f.reports.filter((r) => r.path.endsWith("/Stopped"));
    expect(stopped).toHaveLength(1);
    expect(stopped[0].body.PositionTicks).toBe(current.RunTimeTicks);
    await page.getByRole("button", { name: "Stop and go back" }).click();
});

async function creditsEpisode(
    page: Page,
    automatic: boolean,
    creditsAt = 10,
    id = "episode",
) {
    await page.addInitScript(
        ({ automatic }) =>
            localStorage.setItem(
                "pictureshow.preferences",
                // Next-card trigger rule: the card comes at the credits only under post-credits "Next episode"; KeepScenes waits for the end.
                JSON.stringify({
                    screenReader: !automatic,
                    postCredits: "NextEpisode",
                }),
            ),
        { automatic },
    );
    const f = await fixture(page);
    const current = {
            ...movie,
            Id: id,
            Name: "A Quiet Morning",
            Type: "Episode",
            SeriesId: "series",
            SeriesName: "Open Frames",
            ParentIndexNumber: 1,
            IndexNumber: 1,
        },
        next = {
            ...current,
            Id: "episode2",
            Name: "The Next Morning",
            IndexNumber: 2,
        };
    let completions = 0;
    await page.route(
        "https://jellyfin.example/Shows/series/Episodes?**",
        (route) =>
            route.fulfill({
                headers: jsonHeaders,
                body: JSON.stringify({ Items: [current, next] }),
            }),
    );
    await page.route(
        `https://jellyfin.example/MediaSegments/${id}?**`,
        (route) =>
            route.fulfill({
                headers: jsonHeaders,
                body: JSON.stringify({
                    Items: [
                        {
                            Id: "credits",
                            Type: "Outro",
                            StartTicks: creditsAt * 1e7,
                            EndTicks: 40e7,
                        },
                    ],
                }),
            }),
    );
    await page.route(
        `https://jellyfin.example/UserPlayedItems/${id}?**`,
        (route) => {
            completions++;
            return route.fulfill({
                headers: jsonHeaders,
                body: JSON.stringify({ Played: true }),
            });
        },
    );
    await page.route("https://jellyfin.example/Items/episode2?**", (route) =>
        route.fulfill({ headers: jsonHeaders, body: JSON.stringify(next) }),
    );
    // The strict authoritative detail read uses Items?ids, not only Items/:id.
    await page.route("https://jellyfin.example/Items?**", (route) => {
        if (
            new URL(route.request().url()).searchParams.get("ids") ===
            "episode2"
        )
            return route.fulfill({
                headers: jsonHeaders,
                body: JSON.stringify({ Items: [next] }),
            });
        return route.fallback();
    });
    if (id !== "episode") {
        // The base fixture only knows an episode called "episode".
        await page.route("https://jellyfin.example/Items?**", (route) =>
            new URL(route.request().url()).searchParams.get("ids") === id
                ? route.fulfill({
                      headers: jsonHeaders,
                      json: { Items: [current] },
                  })
                : route.fallback(),
        );
        await page.route("https://jellyfin.example/Shows/NextUp?**", (route) =>
            route.fulfill({ headers: jsonHeaders, json: { Items: [current] } }),
        );
        await page.route(`https://jellyfin.example/Items/${id}?**`, (route) =>
            route.fulfill({ headers: jsonHeaders, json: current }),
        );
    }
    await signIn(page);
    await page.locator(`[data-focus="next:${id}"]`).click();
    await page
        .getByRole("button", { name: "Resume from 0:10", exact: true })
        .click();
    await expect
        .poll(
            async () =>
                (await page
                    .locator("video")
                    .evaluate((v: HTMLVideoElement) => v.currentTime)) > 10.8 ||
                (await page
                    .getByRole("status")
                    .filter({ hasText: "Press Play" })
                    .count()) > 0,
            { timeout: 20000 },
        )
        .toBe(true);
    if (
        await page.getByRole("status").filter({ hasText: "Press Play" }).count()
    )
        await page.getByRole("button", { name: "Play", exact: true }).click();
    await expect
        .poll(
            () =>
                page
                    .locator("video")
                    .evaluate((v: HTMLVideoElement) => v.currentTime),
            { timeout: 20000 },
        )
        .toBeGreaterThan(10.8);
    if (creditsAt <= 10)
        await expect(
            page.getByRole("button", { name: "Play now", exact: true }),
        ).toBeVisible();
    return { ...f, completed: () => completions };
}
test("manual credits continuation completes once before next; reader choice has no countdown", async ({
    page,
}) => {
    const f = await creditsEpisode(page, false);
    await expect(
        page.getByRole("heading", { name: "Next episode", exact: true }),
    ).toBeVisible();
    expect(f.completed()).toBe(0);
    await page.getByRole("button", { name: "Play now", exact: true }).click();
    await expect.poll(f.completed).toBe(1);
    await expect(
        page.getByRole("heading", { name: /The Next Morning$/ }),
    ).toBeVisible();
    expect(
        f.reports.filter(
            (r) =>
                r.path === "/Sessions/Playing" && r.body.ItemId === "episode",
        ),
    ).toHaveLength(1);
    expect(f.reports.filter((r) => r.path.endsWith("/Stopped"))).toHaveLength(
        1,
    );
    await page.getByRole("button", { name: "Stop and go back" }).click();
});
test("credits countdown advances once and suspends while a panel is open", async ({
    page,
}) => {
    const f = await creditsEpisode(page, true);
    await page
        .getByRole("button", { name: "Audio & subtitles", exact: true })
        .click();
    // Keep the native media clock and the countdown on the same wall clock.
    // Fast-forwarding JS alone can create a real WebKit buffering hold.
    await page.waitForTimeout(12000);
    expect(f.completed()).toBe(0);
    await page.getByRole("button", { name: "Done", exact: true }).click();
    if (await page.locator("video").evaluate((v: HTMLVideoElement) => v.paused))
        await page.getByRole("button", { name: "Play", exact: true }).click();
    await expect.poll(f.completed, { timeout: 14000 }).toBe(1);
    await expect(
        page.getByRole("heading", { name: /The Next Morning$/ }),
    ).toBeVisible();
    expect(f.reports.filter((r) => r.path.endsWith("/Stopped"))).toHaveLength(
        1,
    );
    await page.getByRole("button", { name: "Stop and go back" }).click();
});

test("unready HLS reaches bounded failure and Back remains usable", async ({
    page,
}) => {
    await page.clock.install();
    await fixture(page);
    let release!: () => void;
    const gate = new Promise<void>((resolve) => {
        release = resolve;
    });
    await page.route(
        "https://jellyfin.example/Items/movie/PlaybackInfo",
        (route) =>
            route.fulfill({
                headers: jsonHeaders,
                body: JSON.stringify({
                    PlaySessionId: "waiting-session",
                    MediaSources: [
                        {
                            ...movie.MediaSources[0],
                            SupportsDirectPlay: false,
                            TranscodingUrl: "/Videos/movie/master.m3u8",
                        },
                    ],
                }),
            }),
    );
    await page.route(
        "https://jellyfin.example/Videos/movie/master.m3u8?**",
        async (route) => {
            await gate;
            await route.abort().catch(() => {});
        },
    );
    try {
        await signIn(page);
        await page.locator('[data-focus="resume:movie"]').click();
        await page
            .getByRole("button", { name: "Resume from 0:10", exact: true })
            .click();
        await expect(
            page.getByRole("button", { name: "Stop and go back" }),
        ).toBeVisible();
        await page.clock.runFor(46000);
        await expect(
            page.getByRole("button", { name: "Try again", exact: true }),
        ).toBeVisible();
        await page
            .getByRole("button", { name: "Back to details", exact: true })
            .click();
        await expect(
            page.getByRole("heading", {
                name: "The Test Picture",
                exact: true,
            }),
        ).toBeVisible();
    } finally {
        release();
    }
});

for (const outcome of ["answers late", "never answers", "sends no picture"])
    test(`an original from a server that ${outcome}`, async ({ page }) => {
        await page.clock.install();
        const f = await fixture(page);
        let release!: () => void, entered!: () => void;
        const gate = new Promise<void>((resolve) => (release = resolve)),
            asked = new Promise<void>((resolve) => (entered = resolve));
        await page.route(
            /jellyfin\.example\/Videos\/movie\/stream/,
            async (route) => {
                entered();
                await gate;
                await route.fallback().catch(() => {});
            },
        );
        try {
            await signIn(page);
            await page.locator('[data-focus="resume:movie"]').click();
            await page
                .getByRole("button", { name: "Resume from 0:10", exact: true })
                .click();
            await asked;
            if (outcome === "sends no picture") {
                // Data arrives, and the browser never finds out what the file is: the file's own fault, after 45 seconds.
                await page.clock.runFor(15000);
                expect(f.negotiations).toHaveLength(1);
                for (let second = 0; second < 50; second++) {
                    await page
                        .locator("video")
                        .evaluate((v) =>
                            v.dispatchEvent(new Event("progress")),
                        );
                    await page.clock.runFor(1000);
                }
                await expect.poll(() => f.negotiations.length).toBe(2);
                await expect
                    .poll(() =>
                        f.reports.some((r) => r.path === "/Sessions/Playing"),
                    )
                    .toBe(true);
                await page.mouse.move(300, 300);
                await page.mouse.move(320, 320);
                await page
                    .getByRole("button", { name: "Options", exact: true })
                    .click();
                await page
                    .getByRole("button", { name: "Playback info" })
                    .click();
                await expect(
                    page.getByText("The original didn't start in time"),
                ).toBeVisible();
                return;
            }
            await page.clock.runFor(20000);
            await expect(
                page.getByText("The server is slow to answer. Still trying…"),
            ).toBeVisible();
            if (outcome === "never answers") {
                await page.clock.runFor(27000);
                // Asked for once more by itself: what is said and the ways out stay.
                await expect.poll(() => f.negotiations.length).toBe(2);
                await expect(
                    page.getByText("The server is slow to answer."),
                ).toBeVisible();
                await expect(
                    page.getByRole("button", { name: "Try again" }),
                ).toBeVisible();
                await page.clock.runFor(47000);
                await expect(
                    page.getByText("The server hasn't sent any of this title."),
                ).toBeVisible();
                await expect(
                    page.getByRole("button", { name: "Try again" }),
                ).toBeVisible();
            } else {
                release();
                await expect
                    .poll(
                        () =>
                            f.reports.filter(
                                (r) => r.path === "/Sessions/Playing",
                            ).length,
                        { timeout: 15000 },
                    )
                    .toBe(1);
                await expect(
                    page.getByText("The server is slow to answer."),
                ).toHaveCount(0);
            }
            // Sleeping disks are no reason to convert the picture.
            expect(f.negotiations.every((n) => n.EnableDirectPlay)).toBe(true);
            expect(f.negotiations).toHaveLength(
                outcome === "never answers" ? 2 : 1,
            );
        } finally {
            release();
        }
    });

test("Play after a pause during a slow start waits with clocks, and says so when nothing comes", async ({
    page,
}) => {
    await page.clock.install();
    const f = await fixture(page);
    let release!: () => void;
    const gate = new Promise<void>((resolve) => (release = resolve));
    await page.route(
        /jellyfin\.example\/Videos\/movie\/stream/,
        async (route) => {
            await gate;
            await route.abort().catch(() => {});
        },
    );
    try {
        await signIn(page);
        await page.locator('[data-focus="resume:movie"]').click();
        await page
            .getByRole("button", { name: "Resume from 0:10", exact: true })
            .click();
        await expect.poll(() => f.negotiations.length).toBe(1);
        await page.clock.runFor(1000);
        await page.locator("video").focus();
        await page.keyboard.press("Space");
        await page.clock.runFor(47000);
        // Nobody waits during a pause.
        expect(f.negotiations).toHaveLength(1);
        await page.keyboard.press("Space");
        await page.clock.runFor(40000);
        expect(f.negotiations).toHaveLength(1);
        await page.clock.runFor(8000);
        // Asked for once more by itself.
        await expect.poll(() => f.negotiations.length).toBe(2);
        await page.clock.runFor(1000);
        await page.clock.runFor(47000);
        await expect(
            page.getByRole("button", { name: "Try again" }),
        ).toBeVisible();
        await expect(
            page.getByText("The server hasn't sent any of this title."),
        ).toBeVisible();
    } finally {
        release();
    }
});

for (const [status, played] of [
    [503, "stream"],
    [404, "master"],
] as const)
    test(`an original answered with ${status} is ${status === 503 ? "asked for once more" : "converted"}`, async ({
        page,
    }) => {
        const f = await fixture(page);
        let refused = false;
        await page.route(
            /jellyfin\.example\/Videos\/movie\/stream/,
            async (route) => {
                // The player's own question about the first answer gets the same one.
                if (f.negotiations.length < 2) {
                    refused = true;
                    return route.fulfill({
                        status,
                        headers: { "access-control-allow-origin": "*" },
                        contentType: "text/html",
                        body: "<h1>No</h1>",
                    });
                }
                await route.fallback();
            },
        );
        await signIn(page);
        await page.locator('[data-focus="resume:movie"]').click();
        await page
            .getByRole("button", { name: "Resume from 0:10", exact: true })
            .click();
        await expect.poll(() => f.negotiations.length).toBe(2);
        expect(refused).toBe(true);
        expect(f.negotiations[1].EnableDirectPlay).toBe(played === "stream");
        await expect
            .poll(() => f.reports.some((r) => r.path === "/Sessions/Playing"))
            .toBe(true);
    });

test("a conversion that sends nothing gives way to the slow original, once, at the same place", async ({
    page,
}) => {
    await page.clock.install();
    const f = await fixture(page);
    let release!: () => void;
    const gate = new Promise<void>((resolve) => (release = resolve));
    await page.route(
        /jellyfin\.example\/Videos\/movie\/(stream|master)/,
        async (route) => {
            await gate;
            // The conversion never comes at all.
            if (route.request().url().includes("master"))
                return route.abort().catch(() => {});
            await route.fallback().catch(() => {});
        },
    );
    // Data arrives, and the browser doesn't find out what the file is.
    const trickle = async (seconds: number) => {
        for (let second = 0; second < seconds; second++) {
            await page
                .locator("video")
                .evaluate((v) => v.dispatchEvent(new Event("progress")));
            await page.clock.runFor(1000);
        }
    };
    try {
        await signIn(page);
        await page.locator('[data-focus="resume:movie"]').click();
        await page
            .getByRole("button", { name: "Resume from 0:10", exact: true })
            .click();
        await expect.poll(() => f.negotiations.length).toBe(1);
        await page.clock.runFor(1000);
        await trickle(46);
        await expect.poll(() => f.negotiations.length).toBe(2);
        await page.clock.runFor(47000);
        await expect.poll(() => f.negotiations.length).toBe(3);
        expect(f.negotiations.map((n) => n.EnableDirectPlay)).toEqual([
            true,
            false,
            true,
        ]);
        expect(new Set(f.negotiations.map((n) => n.StartTimeTicks)).size).toBe(
            1,
        );
        release();
        await expect
            .poll(
                () =>
                    f.reports.filter((r) => r.path === "/Sessions/Playing")
                        .length,
                { timeout: 15000 },
            )
            .toBe(1);
        expect(f.negotiations).toHaveLength(3);
        // No stop for what never played: the server saw one viewing.
        expect(f.reports.filter((r) => r.path.endsWith("/Stopped"))).toEqual(
            [],
        );
    } finally {
        release();
    }
});

test("a finished episode whose Stop is refused doesn't hold up the next one, and is saved behind it once", async ({
    page,
}) => {
    const f = await creditsEpisode(page, false);
    const bodies: any[] = [],
        saved: any[] = [];
    await page.route(/\/UserItems\/episode\/UserData/, async (route) => {
        if (route.request().method() === "POST")
            saved.push(route.request().postDataJSON());
        if (!saved.length) return route.fallback();
        await route.fulfill({
            headers: jsonHeaders,
            body: JSON.stringify(saved.at(-1)),
        });
    });
    await page.route(
        "https://jellyfin.example/Sessions/Playing/Stopped",
        async (route) => {
            bodies.push(route.request().postDataJSON());
            // Both of the player's own attempts.
            if (bodies.length <= 2)
                return route.fulfill({
                    status: 503,
                    headers: jsonHeaders,
                    body: "{}",
                });
            await route.fallback();
        },
    );
    await page.getByRole("button", { name: "Play now", exact: true }).click();
    await expect(
        page.getByRole("heading", { name: /The Next Morning$/ }),
    ).toBeVisible();
    expect(f.completed()).toBe(0);
    await expect.poll(f.completed, { timeout: 15000 }).toBe(1);
    // The second try saves the place itself: another Stop would count the viewing twice.
    expect(bodies).toHaveLength(2);
    expect(bodies[1]).toEqual(bodies[0]);
    expect(saved).toHaveLength(1);
    await page.getByRole("button", { name: "Stop and go back" }).click();
});

test("an episode left at the credits is watched by its Stop alone: the page may close right then", async ({
    page,
}) => {
    await creditsEpisode(page, false);
    const stop = page.waitForRequest((r) =>
        r.url().endsWith("/Sessions/Playing/Stopped"),
    );
    await page.getByRole("button", { name: "Play now", exact: true }).click();
    // Its whole length, not the eleventh second it was left at.
    expect((await stop).postDataJSON()).toMatchObject({
        ItemId: "episode",
        PositionTicks: movie.RunTimeTicks,
    });
});

test("a jump the browser loses is sent once more", async ({ page }) => {
    await page.addInitScript(() => {
        const time = Object.getOwnPropertyDescriptor(
            HTMLMediaElement.prototype,
            "currentTime",
        )!;
        (window as any).lose = 0;
        Object.defineProperty(HTMLMediaElement.prototype, "currentTime", {
            ...time,
            set(to: number) {
                if ((window as any).lose > 0) (window as any).lose--;
                else time.set!.call(this, to);
            },
        });
    });
    const f = await fixture(page);
    await signIn(page);
    await page.locator('[data-focus="resume:movie"]').click();
    await page
        .getByRole("button", { name: "Resume from 0:10", exact: true })
        .click();
    await pause(page);
    const at = () =>
        page.locator("video").evaluate((v: HTMLVideoElement) => v.currentTime);
    await page.locator("video").focus();
    for (const [presses, from, to] of [
        [1, 20, 25],
        // Past the end: the last picture, not the one before the jump.
        [2, 39, 40],
    ]) {
        for (let n = 1; n < presses; n++)
            await page.keyboard.press("ArrowRight");
        await page.evaluate(() => ((window as any).lose = 1));
        await page.keyboard.press("ArrowRight");
        await expect.poll(at).toBeGreaterThan(from);
        expect(await at()).toBeLessThan(to);
    }
    expect(f.negotiations).toHaveLength(1);
});

test("Next from a remote in the middle of an episode keeps the place", async ({
    page,
}) => {
    // A remote is only heard with the ids a server gives.
    const VIEWER = "a".repeat(32),
        EPISODE = "e".repeat(32);
    let remote: { send: (text: string) => void } | undefined;
    await page.routeWebSocket(/jellyfin\.example\/socket/, (ws) => {
        remote = ws;
    });
    // The later route is asked first, and the helper's fixture comes after this.
    await page.addInitScript((viewer) => {
        const json = Response.prototype.json,
            text = Response.prototype.text;
        const named = (s: string) =>
            s.replaceAll('"Id":"viewer"', `"Id":"${viewer}"`);
        Response.prototype.text = async function () {
            return named(await text.call(this));
        };
        Response.prototype.json = async function () {
            return JSON.parse(named(JSON.stringify(await json.call(this))));
        };
    }, VIEWER);
    const f = await creditsEpisode(page, false, 35, EPISODE);
    await expect.poll(() => !!remote).toBe(true);
    remote!.send(JSON.stringify({ MessageType: "ForceKeepAlive", Data: 60 }));
    remote!.send(
        JSON.stringify({
            MessageType: "Playstate",
            MessageId: "00000000000000000000000000000001",
            Data: { Command: "NextTrack", ControllingUserId: VIEWER },
        }),
    );
    await expect(
        page.getByRole("heading", { name: /The Next Morning$/ }),
    ).toBeVisible();
    const stops = () =>
        f.reports.filter(
            (r) => r.path.endsWith("/Stopped") && r.body.ItemId === EPISODE,
        );
    await expect.poll(() => stops().length).toBe(1);
    expect(stops()[0].body.PositionTicks).toBeGreaterThan(10e7);
    expect(stops()[0].body.PositionTicks).toBeLessThan(35e7);
    expect(f.completed()).toBe(0);
});

test("accepted Stop is not resent when only encoding cleanup fails", async ({
    page,
}) => {
    const f = await creditsEpisode(page, false);
    await page
        .getByRole("button", { name: "Audio & subtitles", exact: true })
        .click();
    await page.getByRole("radio", { name: /Spanish/ }).click();
    await expect.poll(() => f.negotiations.at(-1)?.AudioStreamIndex).toBe(2);
    await expect
        .poll(
            () =>
                page
                    .locator("video")
                    .evaluate((v: HTMLVideoElement) => v.readyState),
            { timeout: 20000 },
        )
        .toBeGreaterThanOrEqual(2);
    // Only a viewing that has played is stopped on the server.
    await expect
        .poll(() => f.reports.some((r) => r.path === "/Sessions/Playing"))
        .toBe(true);
    let deletes = 0;
    await page.route(
        "https://jellyfin.example/Videos/ActiveEncodings?**",
        async (route) => {
            deletes++;
            if (deletes === 1)
                return route.fulfill({
                    status: 503,
                    headers: jsonHeaders,
                    body: "{}",
                });
            await route.fallback();
        },
    );
    await page.getByRole("button", { name: "Play now", exact: true }).click();
    await expect.poll(f.completed, { timeout: 15000 }).toBe(1);
    await expect(
        page.getByRole("heading", { name: /The Next Morning$/ }),
    ).toBeVisible();
    expect(
        f.reports.filter(
            (r) => r.path.endsWith("/Stopped") && r.body.ItemId === "episode",
        ),
    ).toHaveLength(1);
    expect(deletes).toBeGreaterThanOrEqual(2);
    await page.getByRole("button", { name: "Stop and go back" }).click();
});

test("paused replacement composes pending Right Right Left as exactly ten seconds", async ({
    page,
}) => {
    const f = await fixture(page);
    await openMovie(page);
    await pause(page);
    let release!: () => void;
    let entered!: () => void;
    const started = new Promise<void>((resolve) => {
            entered = resolve;
        }),
        gate = new Promise<void>((resolve) => {
            release = resolve;
        });
    let held: any;
    await page.route(
        "https://jellyfin.example/Items/movie/PlaybackInfo",
        async (route) => {
            if (!held) {
                held = route.request().postDataJSON();
                entered();
                await gate;
            }
            await route.fallback();
        },
    );
    try {
        await page
            .getByRole("button", { name: "Audio & subtitles", exact: true })
            .click();
        await page.getByRole("radio", { name: /Spanish/ }).click();
        await started;
        await page.locator("video").focus();
        await page.keyboard.press("ArrowRight");
        await page.keyboard.press("ArrowRight");
        await page.keyboard.press("ArrowLeft");
        release();
        await expect
            .poll(() => f.negotiations.at(-1)?.StartTimeTicks)
            .toBe(held.StartTimeTicks + 10e7);
        await expect(
            page.getByRole("button", { name: "Play", exact: true }),
        ).toBeVisible();
        await expect
            .poll(() =>
                page
                    .locator("video")
                    .evaluate((v: HTMLVideoElement) => v.paused),
            )
            .toBe(true);
        expect(
            f.reports.filter((r) => r.path === "/Sessions/Playing"),
        ).toHaveLength(1);
        expect(
            f.reports.filter((r) => r.path.endsWith("/Stopped")),
        ).toHaveLength(0);
        await page.getByRole("button", { name: "Stop and go back" }).click();
    } finally {
        release();
    }
});

test("Chromium that claims native HLS still plays segmented streams through hls.js", async ({
    page,
    browserName,
}) => {
    test.skip(browserName !== "chromium", "Chromium's built-in HLS only");
    // Chrome 157 answers "maybe" here; its built-in HLS fails at Jellyfin's sub-frame tail.
    await page.addInitScript(() => {
        const own = HTMLMediaElement.prototype.canPlayType;
        HTMLMediaElement.prototype.canPlayType = function (type: string) {
            return /mpegurl/i.test(type) ? "maybe" : own.call(this, type);
        };
    });
    const f = await fixture(page);
    await openMovie(page);
    await pause(page);
    await page
        .getByRole("button", { name: "Audio & subtitles", exact: true })
        .click();
    await page.getByRole("radio", { name: /Spanish/ }).click();
    await expect.poll(() => f.negotiations.at(-1)?.AudioStreamIndex).toBe(2);
    await expect.poll(() => f.mediaRequests.includes("manifest")).toBe(true);
    await expect
        .poll(() =>
            page
                .locator("video")
                .evaluate((v: HTMLVideoElement) =>
                    v.currentSrc.slice(0, v.currentSrc.indexOf(":")),
                ),
        )
        .toBe("blob");
    await page.getByRole("button", { name: "Stop and go back" }).click();
});

test("a playback failure mid-stream has its own two buttons in the middle, and none that can't do anything", async ({
    page,
}) => {
    const f = await fixture(page);
    await openMovie(page);
    const video = page.locator("video");
    if (await video.evaluate((v: HTMLVideoElement) => v.paused))
        await page.getByRole("button", { name: "Play", exact: true }).click();
    await page
        .getByRole("button", { name: "Audio & subtitles", exact: true })
        .click();
    await page.getByRole("radio", { name: /Spanish/ }).click();
    await expect.poll(() => f.negotiations.at(-1)?.AudioStreamIndex).toBe(2);
    await expect
        .poll(() => video.evaluate((v: HTMLVideoElement) => !v.paused))
        .toBe(true);
    await video.evaluate((v: HTMLVideoElement) =>
        v.dispatchEvent(new Event("error")),
    );
    await expect(
        page.getByRole("button", { name: "Try again", exact: true }),
    ).toBeVisible();
    // The decoder's own pause event after the failure must not bring them back.
    await page.waitForTimeout(1000);
    const round = page.getByRole("button", {
        name: /^(Play|Pause|Back \d+ seconds|Forward \d+ seconds)$/,
    });
    await expect(round).toHaveCount(0);
    const retry = page.getByRole("button", { name: "Try again" });
    await expect(retry).toBeFocused();
    await expect(
        page.getByRole("button", { name: "Back to details" }),
    ).toBeVisible();
    await page.keyboard.press("Enter");
    await expect(round).toHaveCount(3);
    await page.getByRole("button", { name: "Stop and go back" }).click();
});

test("paused HLS seek to physical playlist end waits for explicit Play", async ({
    page,
}) => {
    const f = await fixture(page);
    let completed = 0,
        pageCrashed = false;
    page.on("crash", () => {
        pageCrashed = true;
    });
    await page.route(
        "https://jellyfin.example/UserPlayedItems/movie?**",
        (route) => {
            completed++;
            return route.fulfill({
                headers: jsonHeaders,
                body: JSON.stringify({ Played: true }),
            });
        },
    );
    await openMovie(page);
    await pause(page);
    await page
        .getByRole("button", { name: "Audio & subtitles", exact: true })
        .click();
    await page.getByRole("radio", { name: /Spanish/ }).click();
    await expect.poll(() => f.negotiations.at(-1)?.AudioStreamIndex).toBe(2);
    await expect.poll(() => f.mediaRequests.includes("manifest")).toBe(true);
    await expect(page.locator(".player-wait")).toHaveText("");
    await expect(page.locator(".playback-feedback")).toHaveText("");
    await expect
        .poll(
            () =>
                page
                    .locator("video")
                    .evaluate((v: HTMLVideoElement) => v.readyState),
            { timeout: 20000 },
        )
        .toBeGreaterThanOrEqual(2);
    await page.getByRole("slider", { name: "Position", exact: true }).focus();
    await page.keyboard.press("End");
    await expect
        .poll(() =>
            page.locator("video").evaluate((v: HTMLVideoElement) => ({
                paused: v.paused,
                atEnd: Math.abs(v.currentTime - v.duration) < 0.5,
                ready: v.readyState >= HTMLMediaElement.HAVE_CURRENT_DATA,
                seeking: v.seeking,
            })),
        )
        .toEqual({ paused: true, atEnd: true, ready: true, seeking: false });
    expect(completed).toBe(0);
    expect(f.reports.filter((r) => r.path.endsWith("/Stopped"))).toHaveLength(
        0,
    );
    await page.getByRole("button", { name: "Play", exact: true }).click();
    await expect
        .poll(() => ({ completed, pageCrashed }))
        .toEqual({ completed: 1, pageCrashed: false });
    await expect(
        page.getByRole("heading", { name: "The Test Picture", exact: true }),
    ).toBeVisible();
    expect(f.reports.filter((r) => r.path.endsWith("/Stopped"))).toHaveLength(
        1,
    );
});

test("PLAY-29: the keyboard drives the player as soon as it opens", async ({
    page,
}) => {
    await fixture(page);
    await openMovie(page);
    // Focus is on the picture without any click inside the player.
    await expect(page.locator("video")).toBeFocused();
    const paused = () =>
        page.locator("video").evaluate((v: HTMLVideoElement) => v.paused);
    await page.keyboard.press("k");
    await expect.poll(paused).toBe(true);
    await expect(
        page.getByRole("button", { name: "Play", exact: true }),
    ).toBeVisible();
    await page.keyboard.press("k");
    await expect.poll(paused).toBe(false);
    // Focus lost to the page body still reaches the player.
    await page.evaluate(() => (document.activeElement as HTMLElement)?.blur());
    await expect
        .poll(() => page.evaluate(() => document.activeElement?.tagName))
        .toBe("BODY");
    await page.keyboard.press(" ");
    await expect.poll(paused).toBe(true);
    const at = () =>
        page.locator("video").evaluate((v: HTMLVideoElement) => v.currentTime);
    const before = await at();
    await page.keyboard.press("l");
    await expect.poll(at).toBeGreaterThan(before + 5);
    await page.keyboard.press("j");
    await expect.poll(at).toBeLessThan(before + 5);
    await page.keyboard.press("m");
    await expect
        .poll(() =>
            page.locator("video").evaluate((v: HTMLVideoElement) => v.muted),
        )
        .toBe(true);
    await expect(page.getByRole("status").first()).toHaveText("Muted");
    await page.keyboard.press("m");
    await expect
        .poll(() =>
            page.locator("video").evaluate((v: HTMLVideoElement) => v.muted),
        )
        .toBe(false);
    // Space on a focused button presses that button, never also toggles playback.
    await page.keyboard.press("k");
    await expect.poll(paused).toBe(false);
    await page.getByRole("button", { name: "Options", exact: true }).click();
    await page.getByRole("button", { name: /^Speed/ }).focus();
    await page.keyboard.press(" ");
    await expect(page.getByRole("dialog", { name: "Speed" })).toBeVisible();
    expect(await paused()).toBe(false);
    await page.keyboard.press("Escape");
    await expect(page.getByRole("dialog", { name: "Speed" })).toBeHidden();
    await page.keyboard.press("?");
    const sheet = page.getByRole("dialog", { name: "Keyboard shortcuts" });
    await expect(sheet).toBeVisible();
    // One keycap per key: Space, K, ←, →, J, L, F, M, −, +, <, >, Enter, Esc, ?.
    await expect(sheet.locator("kbd")).toHaveCount(15);
    await expect(sheet.locator("dt").first()).toHaveText("Space or K");
    await expect(sheet).toContainText("Full screen");
    await page.keyboard.press("Escape");
    await expect(sheet).toBeHidden();
    await page.getByRole("button", { name: "Options", exact: true }).click();
    const help = page.getByRole("button", {
        name: "Keyboard shortcuts (?)",
        exact: true,
    });
    await expect(help).toBeVisible();
    await page.keyboard.press("Escape");
    await expect(page.getByRole("button", { name: "Pause" })).toHaveAttribute(
        "aria-keyshortcuts",
        "K Space",
    );
    await expect(
        page.getByRole("button", { name: "Back 10 seconds" }),
    ).toHaveAttribute("aria-keyshortcuts", "J ArrowLeft");
    // The speaker button and M are one mute toggle.
    const speaker = page.getByRole("button", { name: "Mute", exact: true });
    await expect(speaker).toHaveAttribute("aria-keyshortcuts", "M");
    await speaker.click();
    await expect(
        page.getByRole("button", { name: "Unmute", exact: true }),
    ).toBeVisible();
    expect(
        await page.locator("video").evaluate((v: HTMLVideoElement) => v.muted),
    ).toBe(true);
    await page.keyboard.press("m");
    await expect(speaker).toBeVisible();
    // F never moves focus.
    await speaker.focus();
    await page.keyboard.press("f");
    await expect(speaker).toBeFocused();
    if (await page.evaluate(() => !!document.fullscreenElement))
        await page.keyboard.press("f");
    // The screen-reader choice lives in Settings only (W-12).
    await page
        .getByRole("button", { name: "Audio & subtitles", exact: true })
        .click();
    const subtitles = page.getByRole("dialog", { name: "Audio & subtitles" });
    await expect(subtitles).toBeVisible();
    await expect(subtitles.getByRole("checkbox")).toHaveCount(0);
    await expect(subtitles).not.toContainText("screen-reader");
    // PLAY-11: no timing controls while subtitles are Off; a text track reads its value.
    if (
        (await subtitles
            .getByRole("radio", { name: "Off", exact: true })
            .getAttribute("aria-checked")) === "true"
    ) {
        await expect(
            subtitles.getByRole("region", { name: "Subtitle timing" }),
        ).toHaveCount(0);
        await subtitles
            .getByRole("radio", { name: /English captions/ })
            .click();
        // Choosing a track closes the sheet; reopen it to read the timing.
        if (!(await subtitles.isVisible()))
            await page
                .getByRole("button", { name: "Audio & subtitles", exact: true })
                .click();
    }
    await expect(subtitles).toContainText("Timing: in sync");
    await expect(subtitles).toContainText(
        "Use Later if captions appear too early.",
    );
    await subtitles.getByRole("button", { name: "Later", exact: true }).click();
    await expect(subtitles).toContainText("Timing: +100 ms (later)");
    await subtitles.getByRole("button", { name: "Reset", exact: true }).click();
    await page.keyboard.press("Escape");
});

test("a narrow desktop window, as at 200% zoom, has no orientation toggle", async ({
    page,
}) => {
    await fixture(page);
    await openMovie(page);
    await page.setViewportSize({ width: 390, height: 844 });
    await expect(
        page.getByRole("button", { name: "Pause", exact: true }),
    ).toBeVisible();
    await expect(
        page.getByRole("button", { name: /^(Landscape|Portrait)$/ }),
    ).toHaveCount(0);
});

test("PLAY-29: controls that hide on their own tell a keyboard viewer how to bring them back (web-kofi F3)", async ({
    page,
}) => {
    // As shipped, and for someone who asked to be asked before the next episode: that is another choice.
    await page.addInitScript(() =>
        localStorage.setItem(
            "pictureshow.preferences",
            JSON.stringify({ screenReader: true }),
        ),
    );
    await fixture(page);
    await openMovie(page);
    await page.locator("video").evaluate((v: HTMLVideoElement) => {
        v.loop = true;
    });
    // A key press makes this a keyboard viewing; then nothing for 10 s.
    await page.keyboard.press("Shift");
    const pause = page.getByRole("button", { name: "Pause", exact: true });
    await expect(pause).toBeHidden({ timeout: 15000 });
    await expect(
        page.locator(".playback-feedback", {
            hasText: "Controls hidden. Press Enter to show them.",
        }),
    ).toBeVisible();
    await page.keyboard.press("Enter");
    await expect(pause).toBeVisible();
});

test("the Volume slider remains keyboard accessible at 200% zoom on a desktop (web-jo N1)", async ({
    page,
}) => {
    await fixture(page);
    await openMovie(page);
    // 1280x800 at 200% zoom leaves a 640x400 CSS viewport with a fine pointer.
    await page.setViewportSize({ width: 640, height: 400 });
    await page.mouse.move(320, 200);
    const volume = page.getByRole("slider", { name: "Volume", exact: true });
    await expect(volume).toBeVisible();
    await volume.focus();
    await page.keyboard.press("ArrowLeft");
    await expect
        .poll(() =>
            page.locator("video").evaluate((v: HTMLVideoElement) => v.volume),
        )
        .toBeLessThan(1);
});

test("phone rotation preserves viewing, pause intent and selected sheet", async ({
    browser,
    browserName,
}, testInfo) => {
    // TOUCH-10's toggle belongs to a touch device that can lock orientation.
    test.skip(
        browserName !== "chromium",
        "orientation lock is Chromium's on Android",
    );
    const context = await browser.newContext({
        hasTouch: true,
        baseURL: testInfo.project.use.baseURL,
    });
    const page = await context.newPage();
    const f = await fixture(page);
    await openMovie(page);
    await pause(page);
    const at = await page
        .locator("video")
        .evaluate((v: HTMLVideoElement) => v.currentTime);
    // TOUCH-10: a portrait tablet at 600 to 650px has the narrow layout but follows the device.
    await page.setViewportSize({ width: 620, height: 900 });
    await expect(
        page.getByRole("button", { name: "Landscape", exact: true }),
    ).toBeHidden();
    await page.setViewportSize({ width: 390, height: 844 });
    await page.getByRole("button", { name: "Options", exact: true }).click();
    await expect(
        page.getByRole("button", { name: "Landscape", exact: true }),
    ).toBeVisible();
    await page.keyboard.press("Escape");
    await page
        .getByRole("button", { name: "Audio & subtitles", exact: true })
        .click();
    await expect(
        page.getByRole("dialog", { name: "Audio & subtitles", exact: true }),
    ).toBeVisible();
    await page.setViewportSize({ width: 844, height: 390 });
    await expect(
        page.getByRole("dialog", { name: "Audio & subtitles", exact: true }),
    ).toBeVisible();
    await page
        .getByRole("button", { name: "Done", exact: true })
        .scrollIntoViewIfNeeded();
    await page.getByRole("button", { name: "Done", exact: true }).click();
    await expect(page.locator("video")).toBeFocused();
    const state = await page
        .locator("video")
        .evaluate((v: HTMLVideoElement) => ({
            paused: v.paused,
            time: v.currentTime,
        }));
    expect(state.paused).toBe(true);
    expect(state.time).toBeCloseTo(at, 0);
    expect(f.negotiations).toHaveLength(1);
    expect(
        f.reports.filter((r) => r.path === "/Sessions/Playing"),
    ).toHaveLength(1);
    expect(f.reports.filter((r) => r.path.endsWith("/Stopped"))).toHaveLength(
        0,
    );
    await page.getByRole("button", { name: "Stop and go back" }).click();
    await context.close();
});

test("native ended event completes once after actual final frames, independently of credits countdown", async ({
    page,
}) => {
    const f = await creditsEpisode(page, false);
    await pause(page);
    await page.getByRole("slider", { name: "Position", exact: true }).focus();
    await page.keyboard.press("End");
    await page
        .getByRole("button", { name: "Back 10 seconds", exact: true })
        .click();
    await page.locator("video").evaluate((video: HTMLVideoElement) => {
        (window as unknown as { nativeEnds: number }).nativeEnds = 0;
        video.addEventListener("ended", () => {
            (window as unknown as { nativeEnds: number }).nativeEnds++;
        });
        video.playbackRate = 16;
    });
    await page.getByRole("button", { name: "Play", exact: true }).click();
    await expect
        .poll(
            () =>
                page.evaluate(
                    () =>
                        (window as unknown as { nativeEnds: number })
                            .nativeEnds,
                ),
            { timeout: 20000 },
        )
        .toBe(1);
    expect(f.completed()).toBe(0);
    await expect(page.getByRole("status")).toContainText("Playback finished");
    // R4-2: the decoder is held at the end, so the transport offers Play, and
    // later pause/timeupdate events must not flip it back to Pause.
    await page.waitForTimeout(2000);
    await expect(
        page
            .locator(".player-controls > .transport")
            .getByRole("button", { name: "Play", exact: true }),
    ).toBeVisible();
    await expect(
        page.getByRole("button", { name: "Pause", exact: true }),
    ).toHaveCount(0);
    await page.getByRole("button", { name: "Play now", exact: true }).click();
    await expect.poll(f.completed).toBe(1);
    await expect(
        page.getByRole("heading", { name: /The Next Morning$/ }),
    ).toBeVisible();
    expect(
        f.reports.filter(
            (r) => r.path.endsWith("/Stopped") && r.body.ItemId === "episode",
        ),
    ).toHaveLength(1);
    await page.getByRole("button", { name: "Stop and go back" }).click();
});

test("a busy page that hears late of a start or a seek still reports it and follows the clock", async ({
    page,
}) => {
    // Hold back what says the picture is there until it has played on for a while, as a page
    // too busy to handle events does.
    await page.addInitScript(() => {
        const late = [
            "loadeddata",
            "canplay",
            "canplaythrough",
            "seeked",
            "playing",
        ];
        const held = new Map<HTMLVideoElement, Set<string>>();
        for (const name of late)
            document.addEventListener(
                name,
                (event) => {
                    const video = event.target;
                    if (
                        !event.isTrusted ||
                        !(video instanceof HTMLVideoElement)
                    )
                        return;
                    event.stopImmediatePropagation();
                    const waiting = held.get(video);
                    if (waiting) {
                        waiting.add(name);
                        return;
                    }
                    const names = new Set([name]);
                    held.set(video, names);
                    const from = video.currentTime;
                    const timer = setInterval(() => {
                        if (video.seeking || video.currentTime < from + 0.8)
                            return;
                        clearInterval(timer);
                        held.delete(video);
                        for (const n of late)
                            if (names.has(n)) video.dispatchEvent(new Event(n));
                    }, 20);
                },
                true,
            );
    });
    const f = await fixture(page);
    await openMovie(page);
    await expect
        .poll(
            () =>
                f.reports.filter((r) => r.path === "/Sessions/Playing").length,
        )
        .toBe(1);
    await expect(page.getByText("Preparing playback…")).toHaveCount(0);
    const clock = () =>
        page
            .locator("#seek")
            .evaluate((input) => Number((input as HTMLInputElement).value));
    await page.keyboard.press("ArrowRight");
    await expect.poll(clock).toBeGreaterThan(19);
    const sought = await clock();
    await expect.poll(clock, { timeout: 10000 }).toBeGreaterThan(sought + 1.5);
});

test("freeze policy pauses and retains the same viewing across a hidden and visible event", async ({
    page,
}) => {
    const f = await fixture(page);
    await openMovie(page);
    if (
        await page
            .locator("video")
            .evaluate((v) => (v as HTMLVideoElement).paused)
    )
        await page.getByRole("button", { name: "Play", exact: true }).click();
    await expect
        .poll(
            () =>
                f.reports.filter((r) => r.path === "/Sessions/Playing").length,
        )
        .toBe(1);
    const decisions = f.negotiations.length;
    // Exercise the visibility policy deterministically. This is not a claim
    // that headless automation reproduced a phone OS suspending its browser.
    await page.evaluate(() => {
        Object.defineProperty(document, "hidden", {
            configurable: true,
            value: true,
        });
        document.dispatchEvent(new Event("visibilitychange"));
        document.dispatchEvent(new Event("freeze"));
    });
    await expect
        .poll(() =>
            page
                .locator("video")
                .evaluate((v) => (v as HTMLVideoElement).paused),
        )
        .toBe(true);
    await expect
        .poll(() =>
            f.reports.some(
                (r) => r.path.endsWith("/Progress") && r.body.IsPaused,
            ),
        )
        .toBe(true);
    await page.evaluate(() => {
        Object.defineProperty(document, "hidden", {
            configurable: true,
            value: false,
        });
        document.dispatchEvent(new Event("visibilitychange"));
    });
    await expect(
        page.getByRole("button", { name: "Play", exact: true }),
    ).toBeVisible();
    expect(f.negotiations.length).toBe(decisions);
    expect(
        f.reports.filter((r) => r.path === "/Sessions/Playing"),
    ).toHaveLength(1);
    expect(f.reports.filter((r) => r.path.endsWith("/Stopped"))).toHaveLength(
        0,
    );
    await page.getByRole("button", { name: "Play", exact: true }).click();
    await expect
        .poll(() =>
            page
                .locator("video")
                .evaluate((v) => !(v as HTMLVideoElement).paused),
        )
        .toBe(true);
    await page
        .getByRole("button", { name: "Stop and go back", exact: true })
        .click();
    await expect
        .poll(() => f.reports.filter((r) => r.path.endsWith("/Stopped")).length)
        .toBe(1);
});

test("rc26 same active track preserves stream and reports only viewer choices", async ({
    page,
}) => {
    const f = await fixture(page);
    await openMovie(page);
    await pause(page);
    const initial = f.reports.find((r) => r.path === "/Sessions/Playing")!.body;
    expect(initial).not.toHaveProperty("AudioStreamIndex");
    expect(initial).not.toHaveProperty("SubtitleStreamIndex");
    const negotiations = f.negotiations.length;
    const source = await page
        .locator("video")
        .evaluate((v: HTMLVideoElement) => v.currentSrc);
    await page
        .getByRole("button", { name: "Audio & subtitles", exact: true })
        .click();
    await page.getByRole("radio", { name: /English · AAC stereo/ }).click();
    await expect.poll(() => f.reports.at(-1)?.body.AudioStreamIndex).toBe(1);
    expect(f.reports.at(-1)?.body).not.toHaveProperty("SubtitleStreamIndex");
    expect(f.negotiations).toHaveLength(negotiations);
    expect(
        await page
            .locator("video")
            .evaluate((v: HTMLVideoElement) => v.currentSrc),
    ).toBe(source);
    await page
        .getByRole("button", { name: "Audio & subtitles", exact: true })
        .click();
    await page.getByRole("radio", { name: "Off", exact: true }).click();
    await expect
        .poll(() => f.reports.at(-1)?.body.SubtitleStreamIndex)
        .toBe(-1);
    expect(f.negotiations).toHaveLength(negotiations);
    await page.getByRole("button", { name: "Stop and go back" }).click();
    await expect
        .poll(() => f.reports.filter((r) => r.path.endsWith("/Stopped")).length)
        .toBe(1);
});

test("rc26 selected external text retries independently, caches Off on, and keeps full-file seek offsets", async ({
    page,
}) => {
    const f = await fixture(page);
    let attempts = 0;
    const paths: string[] = [];
    await page.route(
        "https://jellyfin.example/**/Subtitles/**",
        async (route) => {
            paths.push(new URL(route.request().url()).pathname);
            attempts++;
            if (attempts === 1)
                return route.fulfill({
                    status: 503,
                    headers: jsonHeaders,
                    body: "{}",
                });
            return route.fulfill({
                headers: jsonHeaders,
                contentType: "text/vtt",
                body: "WEBVTT\n\n00:15.000 --> 00:35.000\nRetry caption.\n",
            });
        },
    );
    await openMovie(page);
    expect(attempts).toBe(0);
    const negotiations = f.negotiations.length;
    await page
        .getByRole("button", { name: "Audio & subtitles", exact: true })
        .click();
    await page.getByRole("radio", { name: /English captions/ }).click();
    // One miss that is made good a second later is nobody's business.
    await expect.poll(() => attempts).toBe(1);
    await expect(page.locator(".playback-feedback")).toHaveText("");
    const before = await page
        .locator("video")
        .evaluate((v: HTMLVideoElement) => v.currentTime);
    if (process.env.WEB_F2_EVIDENCE)
        await page.screenshot({
            path: process.env.WEB_F2_EVIDENCE,
            type: "jpeg",
            quality: 50,
        });
    // A same selected pick must preserve the original retry rather than restart its loader.
    await page
        .getByRole("button", { name: "Audio & subtitles", exact: true })
        .click();
    await page.getByRole("radio", { name: /English captions/ }).click();
    await expect.poll(() => attempts).toBe(2);
    await expect
        .poll(() =>
            page
                .locator("video")
                .evaluate(
                    (v: HTMLVideoElement) => v.textTracks[0]?.cues?.length ?? 0,
                ),
        )
        .toBe(1);
    await expect
        .poll(() =>
            page
                .locator("video")
                .evaluate((v: HTMLVideoElement) => v.currentTime),
        )
        .toBeGreaterThan(before);
    expect(f.negotiations).toHaveLength(negotiations);
    await pause(page);
    await page
        .getByRole("button", { name: "Audio & subtitles", exact: true })
        .click();
    await page.getByRole("radio", { name: "Off", exact: true }).click();
    await page
        .getByRole("button", { name: "Audio & subtitles", exact: true })
        .click();
    await page.getByRole("radio", { name: /English captions/ }).click();
    await expect
        .poll(() =>
            page
                .locator("video")
                .evaluate(
                    (v: HTMLVideoElement) => v.textTracks[0]?.cues?.length ?? 0,
                ),
        )
        .toBe(1);
    expect(attempts).toBe(2);
    await page
        .getByRole("button", { name: "Audio & subtitles", exact: true })
        .click();
    await page.getByRole("radio", { name: /Spanish/ }).click();
    await expect.poll(() => f.negotiations.at(-1)?.AudioStreamIndex).toBe(2);
    await expect(page.locator(".player-wait")).toHaveText("");
    await expect(page.locator(".playback-feedback")).toHaveText("");
    await expect
        .poll(() =>
            page
                .locator("video")
                .evaluate(
                    (v: HTMLVideoElement) => v.textTracks[0]?.cues?.length ?? 0,
                ),
        )
        .toBe(1);
    expect(
        await page
            .locator("video")
            .evaluate(
                (v: HTMLVideoElement) => v.textTracks[0].cues![0].startTime,
            ),
    ).toBeCloseTo(15, 2);
    expect(paths.every((p) => /\/Subtitles\/3\/0\/Stream.vtt$/.test(p))).toBe(
        true,
    );
    expect(attempts).toBe(2);
    await page.getByRole("button", { name: "Stop and go back" }).click();
});

test("rc26 malformed selected captions retry and Off cancels optional loading without holding video", async ({
    page,
}) => {
    const f = await fixture(page);
    let attempts = 0;
    await page.route("https://jellyfin.example/**/Subtitles/**", (route) => {
        attempts++;
        return route.fulfill({
            headers: jsonHeaders,
            contentType: "text/vtt",
            body: "WEBVTT\n\nbad timestamp --> wrong timestamp\nmalformed optional captions\n",
        });
    });
    await openMovie(page);
    await page
        .getByRole("button", { name: "Audio & subtitles", exact: true })
        .click();
    await page.getByRole("radio", { name: /English captions/ }).click();
    await expect(page.getByRole("status")).toContainText(
        "These subtitles didn't arrive from the server.",
    );
    await expect.poll(() => attempts).toBe(2);
    await page
        .getByRole("button", { name: "Audio & subtitles", exact: true })
        .click();
    await page.getByRole("radio", { name: "Off", exact: true }).click();
    await page.clock.install();
    await page.clock.runFor(12000);
    expect(attempts).toBe(2);
    expect(f.negotiations).toHaveLength(1);
    expect(
        await page
            .locator("video")
            .evaluate((v: HTMLVideoElement) => v.readyState),
    ).toBeGreaterThanOrEqual(2);
    expect(f.reports.filter((r) => r.path.endsWith("/Stopped"))).toHaveLength(
        0,
    );
    await page.getByRole("button", { name: "Stop and go back" }).click();
});

test("rc26 report diagnostics bind actual status and independent origins without media secrets", async ({
    page,
}) => {
    const f = await fixture(page);
    const lines: string[] = [];
    page.on("console", (event) => {
        if (event.text().startsWith("PictureshowPlayback report"))
            lines.push(event.text());
    });
    await openMovie(page);
    await pause(page);
    await expect
        .poll(() =>
            lines.some(
                (l) =>
                    l.includes("kind=start") &&
                    l.includes(
                        "audio=omitted subtitle=omitted audioOrigin=automatic subtitleOrigin=automatic status=204 failure=none",
                    ),
            ),
        )
        .toBe(true);
    await page
        .getByRole("button", { name: "Audio & subtitles", exact: true })
        .click();
    await page.getByRole("radio", { name: /English · AAC stereo/ }).click();
    await expect
        .poll(() =>
            lines.some(
                (l) =>
                    l.includes("kind=progress") &&
                    l.includes(
                        "audio=1 subtitle=omitted audioOrigin=viewer subtitleOrigin=automatic status=204",
                    ),
            ),
        )
        .toBe(true);
    await page.route(
        "https://jellyfin.example/Sessions/Playing/Progress",
        (route) =>
            route.fulfill({ status: 503, headers: jsonHeaders, body: "{}" }),
    );
    await page
        .getByRole("button", { name: "Audio & subtitles", exact: true })
        .click();
    await page.getByRole("radio", { name: "Off", exact: true }).click();
    await expect
        .poll(() => lines.some((l) => l.includes("status=503 failure=http")))
        .toBe(true);
    await page.getByRole("button", { name: "Stop and go back" }).click();
    await expect
        .poll(() =>
            lines.some(
                (l) =>
                    l.includes("kind=stop") &&
                    l.includes(
                        "audio=omitted subtitle=omitted audioOrigin=viewer subtitleOrigin=viewer status=204",
                    ),
            ),
        )
        .toBe(true);
    for (const line of lines)
        expect(line).not.toMatch(
            /https?:|token|ApiKey|The Test Picture|caption for/,
        );
    const sequences = lines.map((l) => Number(/ seq=(\d+)/.exec(l)![1]));
    expect(sequences).toEqual([...sequences].sort((a, b) => a - b));
    expect(new Set(sequences).size).toBe(sequences.length);
    expect(f.negotiations).toHaveLength(1);
});

test("rc26 pending menu is cancelled by Back and selected entry never pulls later focus back", async ({
    page,
}) => {
    await fixture(page);
    await page.addInitScript(() => {
        const Original = window.Worker;
        window.Worker = class extends Original {
            constructor(...args: ConstructorParameters<typeof Worker>) {
                super(...args);
                const dispatch = this.dispatchEvent.bind(this);
                this.addEventListener("message", (event) => {
                    if ((event as MessageEvent & { delayed?: boolean }).delayed)
                        return;
                    event.stopImmediatePropagation();
                    setTimeout(() => {
                        const delayed = new MessageEvent("message", {
                            data: event.data,
                        }) as MessageEvent & { delayed?: boolean };
                        delayed.delayed = true;
                        (window as any).__trackMenuMessages =
                            ((window as any).__trackMenuMessages ?? 0) + 1;
                        dispatch(delayed);
                    }, 700);
                });
            }
        };
    });
    await signIn(page);
    await page.locator('[data-focus="resume:movie"]').click();
    await page
        .getByRole("button", { name: "Resume from 0:10", exact: true })
        .click();
    await page
        .getByRole("button", { name: "Audio & subtitles", exact: true })
        .click();
    await page.keyboard.press("Escape");
    await expect(
        page.getByRole("dialog", { name: "Audio & subtitles", exact: true }),
    ).toBeHidden();
    await expect
        .poll(() =>
            page
                .locator("video")
                .evaluate((v: HTMLVideoElement) => v.readyState),
        )
        .toBeGreaterThanOrEqual(2);
    await expect
        .poll(() =>
            page.evaluate(() => (window as any).__trackMenuMessages ?? 0),
        )
        .toBe(1);
    await expect(
        page.getByRole("dialog", { name: "Audio & subtitles", exact: true }),
    ).toBeHidden();
    // A complete current menu opens only after this new explicit request.
    await page
        .getByRole("button", { name: "Audio & subtitles", exact: true })
        .click();
    await expect(
        page.getByRole("radio", { name: /English · AAC stereo/ }),
    ).toBeFocused();
    await page.keyboard.press("ArrowDown");
    await expect(page.getByRole("radio", { name: /Spanish/ })).toBeFocused();
    await page.clock.install();
    await page.clock.runFor(8000);
    await expect(page.getByRole("radio", { name: /Spanish/ })).toBeFocused();
    expect(await page.evaluate(() => (window as any).__trackMenuMessages)).toBe(
        1,
    );
    await page.keyboard.press("Escape");
    await page.getByRole("button", { name: "Stop and go back" }).click();
});

test("rc26 relative steps retain target after negotiation until replacement READY", async ({
    page,
}) => {
    const f = await fixture(page);
    await openMovie(page);
    await pause(page);
    await page
        .getByRole("button", { name: "Audio & subtitles", exact: true })
        .click();
    await page.getByRole("radio", { name: /Spanish/ }).click();
    await expect.poll(() => f.negotiations.at(-1)?.AudioStreamIndex).toBe(2);
    await expect(page.locator(".player-wait")).toHaveText("");
    await expect(page.locator(".playback-feedback")).toHaveText("");
    await expect
        .poll(() =>
            page
                .locator("video")
                .evaluate((v: HTMLVideoElement) => v.readyState),
        )
        .toBeGreaterThanOrEqual(2);
    const base = f.negotiations.at(-1)!.StartTimeTicks;
    let release!: () => void, entered!: () => void;
    const gate = new Promise<void>((r) => (release = r)),
        manifest = new Promise<void>((r) => (entered = r));
    await page.route(
        "https://jellyfin.example/Videos/movie/master.m3u8?**",
        async (route) => {
            entered();
            await gate;
            await route.fallback();
        },
    );
    try {
        await page.locator("video").focus();
        await page.keyboard.press("ArrowRight");
        await manifest;
        // Ticks within 1 ms (1e4 ticks): the start position is a float seconds value
        // converted to ticks, and WebKit's clock can leave a few microseconds of
        // rounding (once 30 ticks, 3 µs). A wrong target is off by at least the
        // 0.8 s between presses (8e6 ticks) or a whole 10 s step (1e8), so 1 ms
        // still fails every real error by three orders of magnitude.
        const near = (target: number) => (ticks: number | undefined) =>
            ticks !== undefined && Math.abs(ticks - target) <= 1e4
                ? target
                : ticks;
        // The decoder has the first server response but no metadata/READY acknowledgement.
        await expect
            .poll(() =>
                near(base + 10e7)(f.negotiations.at(-1)?.StartTimeTicks),
            )
            .toBe(base + 10e7);
        await page.waitForTimeout(800);
        await page.keyboard.press("ArrowRight");
        await page.waitForTimeout(800);
        await page.keyboard.press("ArrowRight");
        await page.waitForTimeout(900); // preview timeout cannot erase the pending target
        release();
        const final = Math.min(base + 30e7, 40e7);
        await expect
            .poll(() => near(final)(f.negotiations.at(-1)?.StartTimeTicks))
            .toBe(final);
        try {
            await expect(page.locator(".player-wait")).toHaveText("");
            await expect(page.locator(".playback-feedback")).toHaveText("");
        } catch (error) {
            console.log(
                "Native endpoint READY state",
                await page.locator("video").evaluate((v: HTMLVideoElement) => ({
                    time: v.currentTime,
                    duration: v.duration,
                    paused: v.paused,
                    seeking: v.seeking,
                    readyState: v.readyState,
                    networkState: v.networkState,
                    srcScheme: new URL(v.currentSrc).protocol,
                    nativeHls: v.canPlayType("application/vnd.apple.mpegurl"),
                    buffered: Array.from(
                        { length: v.buffered.length },
                        (_, i) => [v.buffered.start(i), v.buffered.end(i)],
                    ),
                    seekable: Array.from(
                        { length: v.seekable.length },
                        (_, i) => [v.seekable.start(i), v.seekable.end(i)],
                    ),
                })),
            );
            throw error;
        }
        await expect(
            page.getByRole("button", { name: "Play", exact: true }),
        ).toBeVisible();
        expect(
            f.reports.filter((r) => r.path === "/Sessions/Playing"),
        ).toHaveLength(1);
        expect(
            f.reports.filter((r) => r.path.endsWith("/Stopped")),
        ).toHaveLength(0);
        await page.getByRole("button", { name: "Stop and go back" }).click();
    } finally {
        release();
    }
});

test("rc28 automatic captions retain the server text default with source binding and omit automatic reports", async ({
    page,
}) => {
    const f = await fixture(page);
    const source = {
        ...movie.MediaSources[0],
        DefaultSubtitleStreamIndex: 3,
        MediaStreams: [
            ...movie.MediaSources[0].MediaStreams.map((s) =>
                s.Index === 3 ? { ...s, Language: "eng" } : s,
            ),
            {
                Type: "Subtitle",
                Index: 4,
                Codec: "pgssub",
                Language: "eng",
                DisplayTitle: "English image",
            },
        ],
    };
    await page.route("https://jellyfin.example/Items/movie?**", (route) =>
        route.fulfill({
            headers: jsonHeaders,
            body: JSON.stringify({ ...movie, MediaSources: [source] }),
        }),
    );
    await page.route(
        "https://jellyfin.example/Items/movie/PlaybackInfo",
        (route) => {
            const body = route.request().postDataJSON();
            f.negotiations.push(body);
            return route.fulfill({
                headers: jsonHeaders,
                body: JSON.stringify({
                    PlaySessionId: "auto-text",
                    MediaSources: [
                        {
                            ...source,
                            SupportsDirectPlay: body.EnableDirectPlay,
                            TranscodingUrl: "/Videos/movie/master.m3u8",
                        },
                    ],
                }),
            });
        },
    );
    await openMovie(page);
    await pause(page);
    expect(f.negotiations[0]).not.toHaveProperty("SubtitleStreamIndex");
    expect(f.negotiations[0].MediaSourceId).toBe("source");
    const start = f.reports.find((r) => r.path === "/Sessions/Playing")!.body;
    expect(start).not.toHaveProperty("AudioStreamIndex");
    expect(start).not.toHaveProperty("SubtitleStreamIndex");
    await page
        .getByRole("button", { name: "Audio & subtitles", exact: true })
        .click();
    await expect(
        page.getByRole("radio", {
            name: "English · SRT · English captions",
            exact: true,
        }),
    ).toHaveAttribute("aria-checked", "true");
    await page.keyboard.press("Escape");
    await page.getByRole("button", { name: "Stop and go back" }).click();
});

test("rc26 text-codec Encode transitions renegotiate and the chosen audio remains explicit across replacement", async ({
    page,
}) => {
    const f = await fixture(page);
    const source = {
        ...movie.MediaSources[0],
        MediaStreams: movie.MediaSources[0].MediaStreams.map((s) =>
            s.Index === 3 ? { ...s, DeliveryMethod: "Encode" } : s,
        ),
    };
    await page.route("https://jellyfin.example/Items/movie?**", (route) =>
        route.fulfill({
            headers: jsonHeaders,
            body: JSON.stringify({ ...movie, MediaSources: [source] }),
        }),
    );
    await page.route(
        "https://jellyfin.example/Items/movie/PlaybackInfo",
        (route) => {
            const body = route.request().postDataJSON();
            f.negotiations.push(body);
            return route.fulfill({
                headers: jsonHeaders,
                body: JSON.stringify({
                    PlaySessionId: "encode-" + f.negotiations.length,
                    MediaSources: [
                        {
                            ...source,
                            SupportsDirectPlay: body.EnableDirectPlay,
                            TranscodingUrl: "/Videos/movie/master.m3u8",
                        },
                    ],
                }),
            });
        },
    );
    await openMovie(page);
    await pause(page);
    await page
        .getByRole("button", { name: "Audio & subtitles", exact: true })
        .click();
    await expect(
        page
            .getByRole("dialog", { name: "Audio & subtitles", exact: true })
            .getByRole("radiogroup", { name: "Audio tracks" })
            .getByRole("radio", { name: "Off", exact: true }),
    ).toHaveCount(0);
    await page.getByRole("radio", { name: /Spanish/ }).click();
    await expect.poll(() => f.reports.at(-1)?.body.AudioStreamIndex).toBe(2);
    const before = f.negotiations.length;
    await page
        .getByRole("button", { name: "Audio & subtitles", exact: true })
        .click();
    await page.getByRole("radio", { name: /English captions/ }).click();
    await expect.poll(() => f.negotiations.length).toBe(before + 1);
    expect(f.negotiations.at(-1).EnableDirectPlay).toBe(false);
    await expect(page.locator(".player-wait")).toHaveText("");
    await expect(page.locator(".playback-feedback")).toHaveText("");
    await expect.poll(() => f.reports.at(-1)?.body.AudioStreamIndex).toBe(2);
    expect(
        await page.locator("video").evaluate((v: HTMLVideoElement) => v.muted),
    ).toBe(false);
    expect(f.mediaRequests.filter((p) => p === "subtitle")).toHaveLength(0);
    await page
        .getByRole("button", { name: "Audio & subtitles", exact: true })
        .click();
    await page.getByRole("radio", { name: "Off", exact: true }).click();
    await expect.poll(() => f.negotiations.length).toBe(before + 2);
    await expect(page.locator(".player-wait")).toHaveText("");
    await expect(page.locator(".playback-feedback")).toHaveText("");
    await page.getByRole("button", { name: "Stop and go back" }).click();
});

test("rc26 delayed optional subtitle HTTP outlives the A/V deadline without blocking playback", async ({
    page,
}) => {
    const f = await fixture(page);
    let release!: () => void, entered!: () => void;
    const gate = new Promise<void>((resolve) => (release = resolve)),
        requested = new Promise<void>((resolve) => (entered = resolve));
    await page.route(
        "https://jellyfin.example/**/Subtitles/**",
        async (route) => {
            entered();
            await gate;
            await route.abort().catch(() => {});
        },
    );
    try {
        await openMovie(page);
        await page
            .getByRole("button", { name: "Audio & subtitles", exact: true })
            .click();
        await page.getByRole("radio", { name: /English captions/ }).click();
        await requested;
        const before = await page
            .locator("video")
            .evaluate((v: HTMLVideoElement) => v.currentTime);
        await expect
            .poll(() =>
                page
                    .locator("video")
                    .evaluate((v: HTMLVideoElement) => v.currentTime),
            )
            .toBeGreaterThan(before + 0.2);
        await page.clock.install();
        await page.clock.runFor(46000);
        await expect(
            page.getByRole("button", { name: "Try again", exact: true }),
        ).toBeHidden();
        expect(
            await page
                .locator("video")
                .evaluate((v: HTMLVideoElement) => v.readyState),
        ).toBeGreaterThanOrEqual(2);
        expect(f.negotiations).toHaveLength(1);
        expect(
            f.reports.filter((r) => r.path.endsWith("/Stopped")),
        ).toHaveLength(0);
        await page.locator("video").focus();
        await page.keyboard.press("Enter");
        await page
            .getByRole("button", { name: "Audio & subtitles", exact: true })
            .click();
        await page.getByRole("radio", { name: "Off", exact: true }).click();
        await page.getByRole("button", { name: "Stop and go back" }).click();
    } finally {
        release();
    }
});

test("rc26 server-declared text with unknown codec loads converted cues and switches locally", async ({
    page,
}) => {
    const f = await fixture(page);
    const source = {
        ...movie.MediaSources[0],
        MediaStreams: movie.MediaSources[0].MediaStreams.map((s) =>
            s.Index === 3
                ? { ...s, Codec: "future_text", IsTextSubtitleStream: true }
                : s,
        ),
    };
    await page.route("https://jellyfin.example/Items/movie?**", (route) =>
        route.fulfill({
            headers: jsonHeaders,
            body: JSON.stringify({ ...movie, MediaSources: [source] }),
        }),
    );
    await page.route(
        "https://jellyfin.example/Items/movie/PlaybackInfo",
        (route) => {
            const body = route.request().postDataJSON();
            f.negotiations.push(body);
            return route.fulfill({
                headers: jsonHeaders,
                body: JSON.stringify({
                    PlaySessionId: "flagged-text",
                    MediaSources: [
                        {
                            ...source,
                            SupportsDirectPlay: body.EnableDirectPlay,
                            TranscodingUrl: "/Videos/movie/master.m3u8",
                        },
                    ],
                }),
            });
        },
    );
    await openMovie(page);
    await pause(page);
    const before = f.negotiations.length;
    await page
        .getByRole("button", { name: "Audio & subtitles", exact: true })
        .click();
    await page.getByRole("radio", { name: /English.*FUTURE_TEXT/ }).click();
    await expect
        .poll(() =>
            page
                .locator("video")
                .evaluate((v: HTMLVideoElement) =>
                    [...v.textTracks].some(
                        (t) =>
                            t.mode === "showing" && (t.cues?.length ?? 0) > 0,
                    ),
                ),
        )
        .toBe(true);
    expect(f.negotiations).toHaveLength(before);
    await page
        .getByRole("button", { name: "Audio & subtitles", exact: true })
        .click();
    await page.getByRole("radio", { name: "Off", exact: true }).click();
    await expect
        .poll(() => f.reports.at(-1)?.body.SubtitleStreamIndex)
        .toBe(-1);
    expect(f.negotiations).toHaveLength(before);
    await page.getByRole("button", { name: "Stop and go back" }).click();
});

for (const action of ["put to sleep", "background"] as const)
    test(`the next episode doesn't wait for the last one's Stop: ${action}`, async ({
        page,
    }) => {
        const f = await creditsEpisode(page, false);
        let release!: () => void, entered!: () => void;
        const gate = new Promise<void>((resolve) => (release = resolve)),
            stopped = new Promise<void>((resolve) => (entered = resolve));
        await page.route(
            "https://jellyfin.example/Sessions/Playing/Stopped",
            async (route) => {
                if (route.request().postDataJSON().ItemId === "episode") {
                    entered();
                    await gate;
                }
                await route.fallback();
            },
        );
        const video = page.locator("video");
        try {
            await page
                .getByRole("button", { name: "Play now", exact: true })
                .click();
            await stopped;
            await expect(
                page.getByRole("heading", { name: /The Next Morning$/ }),
            ).toBeVisible();
            await page.evaluate((sleeps) => {
                Object.defineProperty(document, "hidden", {
                    configurable: true,
                    value: true,
                });
                document.dispatchEvent(new Event("visibilitychange"));
                if (sleeps) document.dispatchEvent(new Event("freeze"));
            }, action === "put to sleep");
            expect(f.completed()).toBe(0);
            release();
            await expect.poll(f.completed).toBe(1);
            // Nothing plays on by itself on a device that went to sleep.
            if (action === "put to sleep") {
                await page.waitForTimeout(1500);
                expect(
                    await video.evaluate((v: HTMLVideoElement) => v.paused),
                ).toBe(true);
            }
            expect(
                f.reports.filter(
                    (r) =>
                        r.path.endsWith("/Stopped") &&
                        r.body.ItemId === "episode",
                ),
            ).toHaveLength(1);
        } finally {
            release();
        }
    });

test("background countdown opens the next decoder while hidden without a stop latch", async ({
    page,
}) => {
    const stops: string[] = [];
    page.on("console", (m) => {
        const stop = /PictureshowPlayback lifecycle stop=(\S+)/.exec(m.text());
        if (stop) stops.push(stop[1]);
    });
    const f = await creditsEpisode(page, true);
    await page.evaluate(() => {
        Object.defineProperty(document, "hidden", {
            configurable: true,
            value: true,
        });
        document.dispatchEvent(new Event("visibilitychange"));
    });
    // Use real decoder/wall time: changing the JS clock does not advance media.
    await expect.poll(f.completed, { timeout: 20000 }).toBe(1);
    // Hidden alone does not hold automatic next: the successor opens.
    await expect(
        page.getByRole("heading", { name: /The Next Morning$/ }),
    ).toBeVisible();
    const video = page.locator("video"),
        engine = test.info().project.name;
    // Observed per engine (Linux container, 5 runs each): Chromium and Firefox
    // play the hidden successor; WebKit refuses its play() and the app latches
    // browser-play-rejected (one earlier WebKit run played). The swap's own
    // pause must never surface as a browser-pause stop in any engine.
    await expect
        .poll(
            async () =>
                stops.length > 0 ||
                (await video.evaluate(
                    (v: HTMLVideoElement) => !v.paused && v.currentTime > 0.2,
                )),
            { timeout: 20000 },
        )
        .toBe(true);
    expect(await page.evaluate(() => document.hidden)).toBe(true);
    expect(
        f.reports.filter(
            (r) => r.path.endsWith("/Stopped") && r.body.ItemId === "episode",
        ),
    ).toHaveLength(1);
    if (engine === "webkit" && stops.length) {
        expect(stops).toEqual(["browser-play-rejected"]);
        await page.evaluate(() => {
            Object.defineProperty(document, "hidden", {
                configurable: true,
                value: false,
            });
            document.dispatchEvent(new Event("visibilitychange"));
        });
        await page.waitForTimeout(300);
        expect(await video.evaluate((v: HTMLVideoElement) => v.paused)).toBe(
            true,
        );
    } else {
        expect(stops).toEqual([]);
        const at = await video.evaluate((v: HTMLVideoElement) => v.currentTime);
        await expect
            .poll(() => video.evaluate((v: HTMLVideoElement) => v.currentTime))
            .toBeGreaterThan(at + 0.2);
        expect(await video.evaluate((v: HTMLVideoElement) => v.paused)).toBe(
            false,
        );
    }
    test.info().annotations.push({
        type: "hidden-successor",
        description: stops.length ? stops.join(",") : "playing",
    });
    await page.getByRole("button", { name: "Stop and go back" }).click();
});
