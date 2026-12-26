import { expect, test, type Page } from "@playwright/test";
import { cutServer } from "./cut-server";
import { fixture, movie, signIn } from "./fixtures";

// PLAY-66: a film that loses its connection comes back by itself, where it was, as what it was.
const LOST =
        /^(Lost the connection\. Reconnecting…|Can't reach .+\. Playback continues when it's back\.)$/,
    GONE = /^Can't reach .+\. Playback continues when it's back\.$/;
const headers = { "access-control-allow-origin": "*" };
type Fixture = Awaited<ReturnType<typeof fixture>>;

const clock = (page: Page) =>
    page.locator("video").evaluate((v: HTMLVideoElement) => v.currentTime);
/** Where the film that is loaded without a gap ends. */
const loadedTo = (page: Page) =>
    page.locator("video").evaluate((v: HTMLVideoElement) => {
        for (let n = 0; n < v.buffered.length; n++)
            if (
                v.buffered.start(n) <= v.currentTime + 0.05 &&
                v.buffered.end(n) >= v.currentTime
            )
                return v.buffered.end(n);
        return v.currentTime;
    });
const feedback = (page: Page) => page.locator(".player-wait");
const middle = async (page: Page, what: string) => {
    const box = (await page.locator(what).boundingBox())!;
    return { x: box.x + box.width / 2, y: box.y + box.height / 2 };
};
const stops = (f: Fixture) =>
    f.reports.filter((r) => r.path.endsWith("/Stopped"));
async function open(page: Page, converted: boolean) {
    const f = await fixture(page),
        watched: string[] = [];
    await page.route(/\/UserPlayedItems\//, (route) => {
        watched.push(route.request().method());
        return route.fulfill({ headers, json: { Played: true } });
    });
    if (converted)
        await page.route(/\/Items\/movie\/PlaybackInfo/, (route) => {
            f.negotiations.push(route.request().postDataJSON());
            return route.fulfill({
                headers,
                json: {
                    PlaySessionId: "play-" + f.negotiations.length,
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
    const server = await cutServer(page);
    // Loaded one by one, so that a loss is felt within the test.
    await page.route(/jellyfin\.example\/.*segment\d+\.ts/, async (route) => {
        await new Promise((done) => setTimeout(done, 1000));
        return route.fallback();
    });
    await signIn(page);
    await page.locator('[data-focus="resume:movie"]').click();
    await page.getByRole("button", { name: "Resume from 0:10" }).click();
    await expect
        .poll(() => clock(page), { timeout: 20000 })
        .toBeGreaterThan(12);
    return { f, server, watched };
}

for (const converted of [false, true])
    for (const how of ["gone", "silent"] as const)
        test(`a ${converted ? "converted film" : "file"} whose server is ${how} plays on when it is back`, async ({
            page,
            browserName,
        }) => {
            test.slow();
            const { f, server, watched } = await open(page, converted),
                asked = f.negotiations.length,
                cutAt = await clock(page),
                loaded = await loadedTo(page);
            server.lose(how);
            await expect(feedback(page)).toHaveText(LOST, { timeout: 60000 });
            const at = await clock(page);
            // What was loaded played on first, also in Firefox, which reports the loss at once.
            expect(at).toBeGreaterThan(cutAt);
            // Linux WebKit can stand still well before the end of what it calls loaded.
            if (browserName !== "webkit")
                expect(at).toBeGreaterThan(loaded - 1);
            // One ring, in the middle of the picture, where the round buttons made room for it.
            await expect(page.locator(".wait-ring")).toHaveCount(1);
            const ring = await middle(page, ".wait-ring"),
                picture = await middle(page, ".player-overlay");
            expect(Math.abs(ring.x - picture.x)).toBeLessThan(2);
            expect(Math.abs(ring.y - picture.y)).toBeLessThan(2);
            await page.waitForTimeout(4000);
            await expect(feedback(page)).toHaveText(GONE, { timeout: 10000 });
            await expect(page.locator(".player-error")).toHaveCount(0);
            expect(f.negotiations).toHaveLength(asked);
            server.back();
            await expect
                .poll(() => clock(page), { timeout: 30000 })
                .toBeGreaterThan(at + 2);
            await expect(feedback(page)).toHaveText("");
            const before = f.negotiations[asked - 1],
                after = f.negotiations.slice(asked);
            expect(after.length).toBeGreaterThan(0);
            for (const again of after) {
                expect(again.StartTimeTicks / 1e7).toBeGreaterThan(at - 1);
                expect(again.StartTimeTicks / 1e7).toBeLessThan(at + 1);
                expect(again.EnableDirectPlay).toBe(before.EnableDirectPlay);
                expect(again.MediaSourceId).toBe("source");
            }
            expect(watched).toEqual([]);
            expect(stops(f)).toEqual([]);
            const left = await clock(page);
            await page.mouse.move(300, 300);
            await page.mouse.move(320, 320);
            await page
                .getByRole("button", { name: "Stop and go back" })
                .click();
            await expect
                .poll(() => stops(f).length, { timeout: 20000 })
                .toBe(1);
            expect(stops(f)[0].body.PositionTicks / 1e7).toBeGreaterThan(
                left - 1,
            );
            server.close();
        });

test("time the server takes to answer doesn't cost the original its ten seconds", async ({
    page,
    browserName,
}) => {
    test.slow();
    const f = await fixture(page),
        film = { ...movie, UserData: { PlaybackPositionTicks: 30e7 } };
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
    const server = await cutServer(page);
    server.slow(14_000);
    await signIn(page);
    await page.locator('[data-focus="resume:movie"]').click();
    await page.getByRole("button", { name: "Resume from 0:30" }).click();
    // Linux WebKit says it is idle while it waits, so there the page can't tell; it doesn't convert either.
    if (browserName !== "webkit")
        await expect(feedback(page)).toHaveText(
            "This is taking a while. The server hasn't sent anything yet.",
            { timeout: 14000 },
        );
    await expect
        .poll(() => clock(page), { timeout: 60000 })
        .toBeGreaterThan(31);
    // Never asked for as a conversion.
    expect(f.negotiations.map((n) => n.EnableDirectPlay)).toEqual([true]);
    server.close();
});

test("a skip while it reconnects moves the place, and Back keeps it", async ({
    page,
}) => {
    test.slow();
    const { f, server, watched } = await open(page, false);
    server.lose();
    await expect(feedback(page)).toHaveText(LOST, { timeout: 60000 });
    const at = await clock(page);
    await page.locator("video").focus();
    await page.keyboard.press("j");
    await page.waitForTimeout(500);
    await expect(feedback(page)).toHaveText(LOST);
    server.back();
    await expect
        .poll(() => (f.negotiations.at(-1).StartTimeTicks ?? 0) / 1e7, {
            timeout: 30000,
        })
        .toBeLessThan(at - 5);
    await expect(feedback(page)).toHaveText("", { timeout: 20000 });
    // It really plays on before the server goes again.
    const place = await clock(page);
    await expect
        .poll(() => clock(page), { timeout: 20000 })
        .toBeGreaterThan(place);
    server.lose();
    await expect(feedback(page)).toHaveText(LOST, { timeout: 60000 });
    const stood = await clock(page);
    expect(stood).toBeGreaterThan(place);
    server.back();
    await page.mouse.move(300, 300);
    await page.mouse.move(320, 320);
    await page.getByRole("button", { name: "Stop and go back" }).click();
    await expect.poll(() => stops(f).length).toBe(1);
    expect(Math.abs(stops(f)[0].body.PositionTicks / 1e7 - stood)).toBeLessThan(
        1,
    );
    expect(stops(f)[0].body.Failed).toBeFalsy();
    expect(watched).toEqual([]);
    server.close();
});

test("a title pressed while the server is away starts when it is back", async ({
    page,
}) => {
    const f = await fixture(page),
        server = await cutServer(page);
    await signIn(page);
    await expect(page.locator('[data-focus="hero:play"]')).toBeVisible();
    server.lose();
    await page.locator('[data-focus="hero:play"]').click();
    await expect(page.locator(".playback-feedback")).toHaveText(
        /^Can't reach .+\. Playback starts when it's back\.$/,
        { timeout: 15000 },
    );
    expect(f.negotiations).toHaveLength(0);
    server.back();
    await expect
        .poll(() => clock(page), { timeout: 30000 })
        .toBeGreaterThan(10.5);
    expect(f.negotiations.map((n) => n.EnableDirectPlay)).toEqual([true]);
    server.close();
});

test("after five minutes the error comes, and the original goes on where it stood once the server is back", async ({
    page,
}) => {
    test.setTimeout(240000);
    await page.clock.install();
    const { f, server, watched } = await open(page, false);
    let pings = 0;
    await page.route(/\/System\/Info\/Public/, (route) => {
        pings++;
        return route.fallback();
    });
    server.lose();
    await expect(feedback(page)).toHaveText(LOST, { timeout: 60000 });
    const at = await clock(page),
        asked = f.negotiations.length;
    pings = 0;
    const error = page.getByRole("button", { name: "Back to details" });
    let seconds = 0;
    while (seconds < 600 && !(await error.isVisible())) {
        await page.clock.runFor(1000);
        seconds++;
    }
    expect(seconds).toBeGreaterThan(270);
    expect(seconds).toBeLessThan(330);
    expect(pings).toBeGreaterThan(25);
    expect(pings).toBeLessThan(32);
    const message = page.locator(".playback-feedback");
    await expect(message).toHaveText(GONE);
    // It says when it is this device that has no network.
    await page.context().setOffline(true);
    await expect(message).toHaveText(
        "This device has no network connection. Playback continues when it's back.",
        { timeout: 20000 },
    );
    await page.context().setOffline(false);
    await expect(message).toHaveText(GONE, { timeout: 20000 });
    expect(f.negotiations).toHaveLength(asked);
    expect(watched).toEqual([]);
    expect(stops(f)).toEqual([]);
    server.back();
    await expect
        .poll(() => clock(page), { timeout: 30000 })
        .toBeGreaterThan(at + 1);
    const again = f.negotiations.at(-1);
    expect(again.EnableDirectPlay).toBe(true);
    expect(Math.abs(again.StartTimeTicks / 1e7 - at)).toBeLessThan(1);
    server.close();
});

test("a converted film the line can't carry is lowered once and plays on; one the line carries never is", async ({
    page,
    browserName,
}) => {
    test.skip(
        browserName === "webkit",
        "Safari's own player tells nobody what arrives",
    );
    test.slow();
    // Pieces of two seconds at 8 Mbps, over a line whose speed the test sets; a lowered film weighs a fifth.
    await page.addInitScript(() => {
        const own = window.fetch.bind(window);
        const line = ((window as any).line = { bits: 100e6 });
        window.fetch = async (input, init) => {
            const url = input instanceof Request ? input.url : String(input);
            const answer = await own(input, init);
            if (!/segment\d+\.ts/.test(url)) return answer;
            const film = new Uint8Array(await answer.arrayBuffer()),
                size = 188 * (url.includes("low=1") ? 2128 : 10640),
                body = new Uint8Array(Math.max(size, film.length));
            body.set(film);
            // Empty transport packets.
            for (let n = film.length; n < body.length; n += 188)
                body.set([0x47, 0x1f, 0xff, 0x10], n);
            let at = 0;
            return new Response(
                new ReadableStream({
                    async pull(control) {
                        const step = 65536;
                        await new Promise((done) =>
                            setTimeout(done, (step * 8000) / line.bits),
                        );
                        control.enqueue(body.slice(at, (at += step)));
                        if (at >= body.length) control.close();
                    },
                }),
                { status: 200, headers: answer.headers },
            );
        };
    });
    const f = await fixture(page);
    // Everything a wait said, however short.
    await page.addInitScript(() => {
        const said = ((window as any).said = [] as string[]);
        new MutationObserver(() => {
            const text = document.querySelector(".player-wait")?.textContent;
            if (text && said.at(-1) !== text) said.push(text);
        }).observe(document, {
            childList: true,
            characterData: true,
            subtree: true,
        });
    });
    await page.route(/\/Items\/movie\/PlaybackInfo/, (route) => {
        const body = route.request().postDataJSON();
        f.negotiations.push(body);
        return route.fulfill({
            headers,
            json: {
                PlaySessionId: "play-" + f.negotiations.length,
                MediaSources: [
                    {
                        ...movie.MediaSources[0],
                        RunTimeTicks: 40e7,
                        SupportsDirectPlay: false,
                        TranscodingUrl: `/Videos/movie/master.m3u8?ApiKey=server-token&VideoCodec=h264&cap=${body.MaxStreamingBitrate}`,
                    },
                ],
            },
        });
    });
    await page.route(/master\.m3u8/, async (route) => {
        const low = route.request().url().includes("cap=3000000");
        await route.fulfill({
            headers,
            contentType: "application/vnd.apple.mpegurl",
            body: [
                "#EXTM3U",
                "#EXT-X-VERSION:3",
                "#EXT-X-TARGETDURATION:2",
                "#EXT-X-MEDIA-SEQUENCE:0",
                ...Array.from(
                    { length: 20 },
                    (_, n) =>
                        `#EXTINF:2.000000,\nsegment${n}.ts?ApiKey=viewer-only-token${low ? "&low=1" : ""}`,
                ),
                "#EXT-X-ENDLIST",
                "",
            ].join("\n"),
        });
    });
    const begin = () =>
        page.getByRole("button", { name: "Play from start" }).click();
    await signIn(page);
    await page.locator('[data-focus="resume:movie"]').click();
    await begin();
    await expect.poll(() => clock(page), { timeout: 30000 }).toBeGreaterThan(8);
    expect(f.negotiations).toHaveLength(1);
    await page.mouse.move(300, 300);
    await page.mouse.move(320, 320);
    await page.getByRole("button", { name: "Stop and go back" }).click();
    // Little more than half of the eight: every two seconds of film take three and a half.
    await page.evaluate(() => ((window as any).line.bits = 4.6e6));
    await begin();
    await expect.poll(() => f.negotiations.length, { timeout: 60000 }).toBe(3);
    expect(f.negotiations[2].MaxStreamingBitrate).toBe(3e6);
    await expect
        .poll(() => page.evaluate(() => (window as any).said))
        .toContain("The connection is slow. Lowering the quality…");
    const from = await clock(page);
    await expect
        .poll(() => clock(page), { timeout: 30000 })
        .toBeGreaterThan(from + 8);
    expect(f.negotiations).toHaveLength(3);
});
