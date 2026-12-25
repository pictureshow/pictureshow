import { expect, test, type Page } from "@playwright/test";
import { episode, fixture, movie, openMovieCard, signIn } from "./fixtures";

// The server keeps the place a viewer had, whichever way a player that shows no picture is left.
const PLACE = 10e7; // the fixture's titles were left at 0:10
type Fixture = Awaited<ReturnType<typeof fixture>>;
const headers = { "access-control-allow-origin": "*" };

const reports = (f: Fixture, path: string) =>
    f.reports.filter((r) => r.path === path);
/** No report at all is fine too: the server then knows the place it already had. */
function kept(f: Fixture) {
    for (const { path, body } of f.reports)
        // A conversion kept alive says nothing of a place.
        if (!path.endsWith("/Ping"))
            expect(body.PositionTicks, path).toBeGreaterThanOrEqual(PLACE);
    // The server keeps no place from a stop that says playback failed.
    if (reports(f, "/Sessions/Playing").length)
        expect(
            reports(f, "/Sessions/Playing/Stopped").map((r) => r.body.Failed),
        ).not.toContain(true);
}
async function openMovie(page: Page) {
    await signIn(page);
    await openMovieCard(page);
    await page.getByRole("button", { name: "Resume from 0:10" }).click();
    await expect(page.locator("video")).toBeVisible();
}
async function pickTrack(page: Page, name: RegExp) {
    await page.mouse.move(300, 300);
    await page.mouse.move(320, 320);
    await page
        .getByRole("button", { name: "Audio & subtitles", exact: true })
        .click();
    await page.getByRole("radio", { name }).click();
}
const pickSpanish = (page: Page) => pickTrack(page, /^Spanish/);
async function pickQuality(page: Page) {
    await page.mouse.move(300, 300);
    await page.mouse.move(320, 320);
    await page.getByRole("button", { name: "Options", exact: true }).click();
    await page.getByRole("button", { name: "Quality", exact: true }).click();
    await page.getByRole("radio", { name: /^4 Mbps/ }).click();
}
/** The stream is asked for and never comes, until it is let go. */
async function holdStream(page: Page, address: RegExp) {
    let entered!: () => void;
    const asked = new Promise<void>((done) => (entered = done));
    await page.route(address, () => entered());
    return asked;
}
const ORIGINAL = /\/Videos\/movie\/stream/,
    CONVERTED = /\/Videos\/movie\/master\.m3u8/;

/** Players without a picture. The track change needs the server to convert, so it opens a second stream. */
const unseen: Record<string, (page: Page, f: Fixture) => Promise<void>> = {
    "a title still opening": async (page) => {
        const asked = holdStream(page, ORIGINAL);
        await openMovie(page);
        await asked;
    },
    "a title whose audio was changed while it opened": async (page) => {
        void holdStream(page, CONVERTED);
        const asked = holdStream(page, ORIGINAL);
        await openMovie(page);
        await asked;
        await pickSpanish(page);
    },
    "a title whose subtitles were changed while it opened": async (page) => {
        const asked = holdStream(page, ORIGINAL);
        await openMovie(page);
        await asked;
        await pickTrack(page, /^English captions/);
    },
    "a track still opening": async (page, f) => {
        const asked = holdStream(page, CONVERTED);
        await openMovie(page);
        await expect.poll(() => reports(f, "/Sessions/Playing").length).toBe(1);
        await pickSpanish(page);
        await asked;
    },
    "a track that couldn't open": async (page, f) => {
        await page.route(CONVERTED, (route) =>
            route.fulfill({ status: 404, headers }),
        );
        await openMovie(page);
        await expect.poll(() => reports(f, "/Sessions/Playing").length).toBe(1);
        await pickSpanish(page);
        await expect(
            page.getByRole("button", { name: "Try again" }),
        ).toBeVisible();
        // The player's clock runs on for a moment, as it does while someone reads the message.
        await page.waitForTimeout(1500);
    },
};
const titlePage = (page: Page) =>
    page.getByRole("button", { name: /^Resume from 0:1\d/ });
/** Back closes the controls first, so it can take two. */
async function until(page: Page, press: () => Promise<unknown>) {
    await expect(async () => {
        if (!(await titlePage(page).isVisible())) await press();
        await expect(titlePage(page)).toBeVisible({ timeout: 700 });
    }).toPass();
}
const ways: Record<string, (page: Page) => Promise<unknown>> = {
    "the browser's Back": (page) => until(page, () => page.goBack()),
    Escape: (page) => until(page, () => page.keyboard.press("Escape")),
    // Another address reaches the player as this event too.
    "closing the tab": (page) =>
        page.evaluate(() =>
            dispatchEvent(
                new PageTransitionEvent("pagehide", { persisted: false }),
            ),
        ),
};
for (const [player, open] of Object.entries(unseen))
    for (const [way, leave] of Object.entries(ways))
        test(`${player}, left by ${way}, keeps its place`, async ({ page }) => {
            const f = await fixture(page);
            await open(page, f);
            await leave(page);
            // A viewing the server knows about is ended there too.
            if (reports(f, "/Sessions/Playing").length)
                await expect
                    .poll(() => reports(f, "/Sessions/Playing/Stopped").length)
                    .toBe(1);
            else await page.waitForTimeout(400);
            kept(f);
        });

const changes: Record<string, (page: Page) => Promise<void>> = {
    audio: pickSpanish,
    subtitles: (page) => pickTrack(page, /^English captions/),
    quality: pickQuality,
};
for (const [what, change] of Object.entries(changes))
    test(`${what} changed while a title opens, then opened from the same place`, async ({
        page,
    }) => {
        const f = await fixture(page);
        let release!: () => void, entered!: () => void;
        const gate = new Promise<void>((done) => (release = done)),
            asked = new Promise<void>((done) => (entered = done));
        await page.route(ORIGINAL, async (route) => {
            entered();
            await gate;
            await route.fallback().catch(() => {});
        });
        await openMovie(page);
        await asked;
        await change(page);
        release();
        await expect.poll(() => reports(f, "/Sessions/Playing").length).toBe(1);
        // Text subtitles are laid over the stream that was already asked for.
        expect(f.negotiations).toHaveLength(what === "subtitles" ? 1 : 2);
        for (const asked of f.negotiations)
            expect(asked.StartTimeTicks).toBe(PLACE);
        await page.waitForTimeout(1200);
        kept(f);
    });

test("another version picked before the first one's picture came opens at its own place", async ({
    page,
}) => {
    const f = await fixture(page),
        larger = { ...movie.MediaSources[0], Id: "larger", Name: "Larger" },
        places: Record<string, number> = { movie: PLACE, larger: 12e7 },
        asked: any[] = [];
    for (const id of ["movie", "larger"])
        await page.route(`https://jellyfin.example/Items/${id}?**`, (route) =>
            route.fulfill({
                headers,
                json: {
                    ...movie,
                    Id: id,
                    MediaSources: [
                        {
                            ...movie.MediaSources[0],
                            Id: "movie",
                            Name: "Small",
                        },
                        larger,
                    ],
                    UserData: { PlaybackPositionTicks: places[id] },
                },
            }),
        );
    await page.route(
        "https://jellyfin.example/Items/movie/PlaybackInfo",
        async (route) => {
            if (route.request().method() !== "POST") return route.fallback();
            asked.push(route.request().postDataJSON());
            await route.fulfill({
                headers,
                json: {
                    PlaySessionId: "version",
                    MediaSources: [
                        {
                            ...larger,
                            Id: asked.at(-1).MediaSourceId,
                            SupportsDirectPlay: true,
                        },
                    ],
                },
            });
        },
    );
    const stream = holdStream(page, ORIGINAL);
    await openMovie(page);
    await stream;
    await until(page, () => page.keyboard.press("Escape"));
    await page.locator(".play-choice").click();
    await page
        .getByRole("dialog", { name: "What to play" })
        .getByRole("radio", { name: /Larger/ })
        .click();
    await page.keyboard.press("Escape");
    await page.getByRole("button", { name: "Resume from 0:12" }).click();
    await expect.poll(() => asked.length).toBe(2);
    expect(asked.map((a) => [a.MediaSourceId, a.StartTimeTicks])).toEqual([
        ["movie", PLACE],
        ["larger", 12e7],
    ]);
    await until(page, () => page.keyboard.press("Escape"));
    expect(f.reports).toEqual([]);
});

for (const failure of [
    "the server refuses it",
    "the server never sends it",
    "a track can't open",
])
    test(`Retry goes on from the same place after ${failure}`, async ({
        page,
    }) => {
        if (failure === "the server never sends it") await page.clock.install();
        const f = await fixture(page);
        let broken = true;
        if (failure === "the server refuses it") {
            await page.route(
                "https://jellyfin.example/Items/movie/PlaybackInfo",
                (route) =>
                    broken && route.request().method() === "POST"
                        ? route.fulfill({ status: 500, headers })
                        : route.fallback(),
            );
            await openMovie(page);
        } else if (failure === "a track can't open") {
            await page.route(CONVERTED, (route) =>
                broken
                    ? route.fulfill({ status: 404, headers })
                    : route.fallback(),
            );
            await openMovie(page);
            await expect
                .poll(() => reports(f, "/Sessions/Playing").length)
                .toBe(1);
            await pickSpanish(page);
        } else {
            const asked = holdStream(page, ORIGINAL);
            await openMovie(page);
            await asked;
            await page.clock.runFor(47000);
        }
        const retry = page.getByRole("button", { name: "Try again" });
        await expect(retry).toBeVisible();
        if (failure === "the server never sends it")
            await page.clock.runFor(2000);
        else await page.waitForTimeout(1500);
        broken = false;
        const asked = f.negotiations.length;
        // The button stays where it is as the pointer comes for it.
        const at = (await retry.boundingBox())!;
        await page.mouse.move(at.x + 20, at.y + 20);
        await page.waitForTimeout(100);
        expect(await retry.boundingBox()).toEqual(at);
        await retry.click();
        await expect.poll(() => f.negotiations.length).toBeGreaterThan(asked);
        expect(f.negotiations.at(-1).StartTimeTicks).toBeGreaterThanOrEqual(
            PLACE,
        );
        kept(f);
    });

test("a file cut off before the viewer's place is tried once more and never counts as watched", async ({
    page,
}) => {
    const f = await fixture(page);
    const place = 100e7,
        watched: string[] = [];
    // The film is 400 seconds long; the file the server has stops after 40.
    const film = {
        ...movie,
        RunTimeTicks: 400e7,
        UserData: { PlaybackPositionTicks: place },
    };
    await page.route(
        (url) =>
            url.pathname === "/Items/movie" ||
            (url.pathname === "/Items" &&
                url.searchParams.get("ids") === "movie"),
        (route) =>
            route.fulfill({
                headers,
                json: route.request().url().includes("ids=")
                    ? { Items: [film] }
                    : film,
            }),
    );
    await page.route("https://jellyfin.example/UserPlayedItems/**", (route) => {
        watched.push(route.request().method());
        return route.fulfill({ headers, json: {} });
    });
    await signIn(page);
    await openMovieCard(page);
    await page.getByRole("button", { name: "Resume from 1:40" }).click();
    // It is opened twice first, which a busy machine takes its time over.
    await expect(page.getByRole("button", { name: "Try again" })).toBeVisible({
        timeout: 20000,
    });
    expect(
        f.negotiations.map((n) => [n.EnableDirectPlay, n.StartTimeTicks]),
    ).toEqual([
        [true, place],
        [false, place],
    ]);
    // The browser can say the file ended once it was given up. That finishes nothing.
    await page
        .locator("video")
        .evaluate((v) => v.dispatchEvent(new Event("ended")));
    await page.waitForTimeout(300);
    await expect(page.getByRole("button", { name: "Try again" })).toBeVisible();
    await page.getByRole("button", { name: "Back to details" }).click();
    await expect
        .poll(() => reports(f, "/Sessions/Playing/Stopped").length)
        .toBe(1);
    // Failed: the server ends the session and changes nothing about the title.
    expect(f.reports.map((r) => [r.path, r.body.Failed])).toEqual([
        ["/Sessions/Playing/Stopped", true],
    ]);
    expect(watched).toEqual([]);
});

test("Next while an episode is still opening leaves that episode's place alone", async ({
    page,
}) => {
    const f = await fixture(page);
    await page.route(
        (url) => url.pathname === "/Shows/series/Episodes",
        (route) =>
            route.fulfill({
                headers,
                json: {
                    Items: [
                        episode,
                        {
                            ...episode,
                            Id: "after",
                            Name: "After",
                            IndexNumber: 2,
                        },
                    ],
                },
            }),
    );
    const asked = holdStream(page, /\/Videos\/episode\/stream/);
    await signIn(page);
    await page.locator('[data-focus="next:episode"]').click();
    await page.getByRole("button", { name: "Resume from 0:10" }).click();
    await asked;
    await page.mouse.move(300, 300);
    await page.mouse.move(320, 320);
    const writes: string[] = [];
    page.on("request", (r) => {
        if (r.method() !== "GET") writes.push(new URL(r.url()).pathname);
    });
    // Next stands clear of what the wait says, on a laptop and on a phone.
    for (const width of [1280, 390]) {
        await page.setViewportSize({ width, height: 800 });
        // The controls hide by themselves; wake them for every look.
        await expect(async () => {
            await page.mouse.move(100, 200);
            await page.mouse.move(120, 220);
            const [wait, button] = await Promise.all(
                [".player-wait", ".next-button"].map((what) =>
                    page.locator(what).boundingBox({ timeout: 1000 }),
                ),
            );
            expect(
                button!.x >= wait!.x + wait!.width ||
                    button!.y >= wait!.y + wait!.height,
            ).toBe(true);
            expect(button!.x + button!.width).toBeLessThanOrEqual(width);
            expect(button!.y + button!.height).toBeLessThanOrEqual(800);
        }).toPass({ timeout: 15000 });
    }
    await page.mouse.move(300, 300);
    await page.mouse.move(320, 320);
    const next = page.waitForRequest((r) => /\/Items\/after/.test(r.url()));
    await page.getByRole("button", { name: /^Next/ }).first().click();
    await next;
    await page.waitForTimeout(700);
    expect(writes.filter((w) => /PlayedItems|UserData/.test(w))).toEqual([]);
    expect(f.reports.filter((r) => r.body.ItemId === "episode")).toEqual([]);
});

/** Players that have a picture and never played it. */
const still: Record<string, (page: Page) => Promise<void>> = {
    "a title the browser wouldn't start": async (page) => {
        await page.addInitScript(() => {
            HTMLMediaElement.prototype.play = () =>
                Promise.reject(new DOMException("", "NotAllowedError"));
        });
        await openMovie(page);
    },
    "a title the browser put to sleep while it opened": async (page) => {
        const release = await openLate(page);
        await page.evaluate(() => {
            Object.defineProperty(document, "hidden", { get: () => true });
            document.dispatchEvent(new Event("visibilitychange"));
            document.dispatchEvent(new Event("freeze"));
        });
        release();
    },
    "a title paused while it opened": async (page) => {
        const release = await openLate(page);
        await page.keyboard.press("k");
        release();
    },
};
/** A title whose stream is on its way until it is released. */
async function openLate(page: Page) {
    let release!: () => void, entered!: () => void;
    const gate = new Promise<void>((done) => (release = done)),
        asked = new Promise<void>((done) => (entered = done));
    await page.route(ORIGINAL, async (route) => {
        entered();
        await gate;
        await route.fallback().catch(() => {});
    });
    await openMovie(page);
    await asked;
    return release;
}
for (const [name, open] of Object.entries(still))
    test(`${name} keeps its place, and nobody hears it played`, async ({
        page,
    }) => {
        const f = await fixture(page),
            video = page.locator("video"),
            state = () =>
                video.evaluate((v: HTMLVideoElement) => [
                    v.readyState > 1,
                    v.paused,
                    v.seeking,
                ]);
        await open(page);
        await expect.poll(state).toEqual([true, true, false]);
        await page.waitForTimeout(1500);
        // Looking for another place while nothing plays is no viewing either.
        await page.keyboard.press("l");
        await page.waitForTimeout(1500);
        expect(await state()).toEqual([true, true, false]);
        await page.mouse.move(300, 300);
        await page.mouse.move(320, 320);
        await page.getByRole("button", { name: "Stop and go back" }).click();
        await expect(video).toHaveCount(0);
        await page.waitForTimeout(500);
        expect(f.reports.map((r) => r.path)).toEqual([]);
    });

test("a conversion that waits to be played is kept, and says nothing of the viewer", async ({
    page,
}) => {
    await page.addInitScript(() => {
        HTMLMediaElement.prototype.play = () =>
            Promise.reject(new DOMException("", "NotAllowedError"));
    });
    const f = await fixture(page);
    // Nothing of this title plays as it is.
    await page.addInitScript(() => {
        HTMLMediaElement.prototype.canPlayType = () => "";
    });
    await openMovie(page);
    await expect
        .poll(() => reports(f, "/Sessions/Playing/Ping").length, {
            timeout: 20000,
        })
        .toBe(1);
    expect(f.reports.map((r) => r.path)).toEqual(["/Sessions/Playing/Ping"]);
});

/** Where the film is now, which only moves while it plays. */
const clock = (page: Page) =>
    page.locator("video").evaluate((v: HTMLVideoElement) => v.currentTime);
const feedback = (page: Page) => page.locator(".playback-feedback");

test("lost reports never come over the film, the next one goes out, and Stop is sent twice", async ({
    page,
}) => {
    const f = await fixture(page),
        tried: string[] = [];
    let connected = false;
    await page.route("https://jellyfin.example/Sessions/Playing**", (route) => {
        const path = new URL(route.request().url()).pathname;
        tried.push(path);
        return connected ? route.fallback() : route.abort();
    });
    await openMovie(page);
    await expect
        .poll(() => tried)
        .toEqual(
            expect.arrayContaining([
                "/Sessions/Playing",
                "/Sessions/Playing/Progress",
            ]),
        );
    const at = await clock(page);
    await page.mouse.move(300, 300);
    await page.mouse.move(320, 320);
    await expect.poll(() => clock(page)).toBeGreaterThan(at + 1);
    await expect(feedback(page)).toHaveText("");
    await expect(page.locator(".player-messages button")).toHaveCount(0);
    connected = true;
    await expect
        .poll(() => reports(f, "/Sessions/Playing/Progress").length, {
            timeout: 20000,
        })
        .toBeGreaterThan(0);
    await page.mouse.move(300, 300);
    await page.mouse.move(320, 320);
    connected = false;
    await page.getByRole("button", { name: "Stop and go back" }).click();
    await expect.poll(() => tried.at(-1)).toBe("/Sessions/Playing/Stopped");
    connected = true;
    await expect
        .poll(() => reports(f, "/Sessions/Playing/Stopped").length)
        .toBe(1);
    await expect(
        page.getByRole("button", { name: "Retry saving progress" }),
    ).toHaveCount(0);
    kept(f);
});

/** A conversion that breaks off after sixteen of its forty seconds. Safari's own player calls both of these the end. */
const PIECES = 8;
const piece = (address: string) => +/segment(\d+)\.ts/.exec(address)![1];
const breaks: Record<string, (page: Page) => Promise<unknown>> = {
    "whose server is gone": (page) =>
        page.route(/segment\d+\.ts/, (route) =>
            piece(route.request().url()) < PIECES
                ? route.fallback()
                : route.abort("connectionrefused"),
        ),
    "whose list ends early": (page) =>
        page.route(CONVERTED, (route) =>
            route.fulfill({
                headers,
                contentType: "application/vnd.apple.mpegurl",
                body: [
                    "#EXTM3U",
                    "#EXT-X-VERSION:3",
                    "#EXT-X-TARGETDURATION:2",
                    "#EXT-X-MEDIA-SEQUENCE:0",
                    ...Array.from(
                        { length: PIECES },
                        (_, n) =>
                            `#EXTINF:2.000000,\nsegment${n}.ts?ApiKey=viewer-only-token`,
                    ),
                    "#EXT-X-ENDLIST",
                    "",
                ].join("\n"),
            }),
        ),
};
for (const [how, breakOff] of Object.entries(breaks))
    test(`an episode ${how} stops where it played to: not watched, and nothing follows`, async ({
        page,
    }) => {
        test.slow();
        const f = await fixture(page),
            asked: { id: string; ticks: number }[] = [],
            watched: string[] = [],
            first = {
                ...movie,
                Id: "episode",
                Name: "A Quiet Morning",
                Type: "Episode",
                SeriesId: "series",
                SeriesName: "Open Frames",
                ParentIndexNumber: 1,
                IndexNumber: 1,
            },
            second = {
                ...first,
                Id: "episode2",
                Name: "The Next Morning",
                IndexNumber: 2,
            };
        await page.route(/\/Shows\/series\/Episodes\?/, (route) =>
            route.fulfill({ headers, json: { Items: [first, second] } }),
        );
        await page.route(/\/Items\/episode2\?/, (route) =>
            route.fulfill({ headers, json: second }),
        );
        await page.route(/\/UserPlayedItems\//, (route) => {
            watched.push(route.request().method());
            return route.fulfill({ headers, json: { Played: true } });
        });
        await page.route(/\/Items\/\w+\/PlaybackInfo/, (route) => {
            const url = route.request().url();
            asked.push({
                id: /Items\/(\w+)\//.exec(url)![1],
                ticks: route.request().postDataJSON().StartTimeTicks,
            });
            return route.fulfill({
                headers,
                json: {
                    PlaySessionId: `play-${asked.length}`,
                    MediaSources: [
                        {
                            ...movie.MediaSources[0],
                            RunTimeTicks: 40e7,
                            SupportsDirectPlay: false,
                            TranscodingUrl:
                                "/Videos/movie/master.m3u8?ApiKey=server-token",
                        },
                    ],
                },
            });
        });
        await breakOff(page);
        await signIn(page);
        await page.locator('[data-focus="next:episode"]').click();
        await page
            .getByRole("button", { name: /^(Play|Resume)/ })
            .first()
            .click();
        await expect(
            page.getByText("The video stopped loading. Try again, or go back."),
        ).toBeVisible({ timeout: 90000 });
        await expect(page.locator(".next-episode")).toHaveCount(0);
        // Play has nothing to finish either.
        await page.keyboard.press("k");
        await page.waitForTimeout(500);
        expect(watched).toEqual([]);
        // Asked for again three times where it stood, in case the connection was at fault.
        expect(asked).toHaveLength(4);
        await page.getByRole("button", { name: "Try again" }).click();
        await expect.poll(() => asked.length).toBeGreaterThan(4);
        for (const again of asked.slice(1)) {
            expect(again.id).toBe("episode");
            expect(again.ticks).toBeGreaterThan(15e7);
            expect(again.ticks).toBeLessThan(17e7);
        }
        await page.mouse.move(300, 300);
        await page.mouse.move(320, 320);
        await page.getByRole("button", { name: "Stop and go back" }).click();
        await expect
            .poll(() =>
                Math.round(
                    (reports(f, "/Sessions/Playing/Stopped").at(-1)?.body
                        .PositionTicks ?? 0) / 1e7,
                ),
            )
            .toBe(16);
        expect(watched).toEqual([]);
    });
