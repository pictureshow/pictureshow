/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
import { execFileSync } from "node:child_process";
import { mkdirSync, readFileSync, unlinkSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { expect, test, type Page } from "@playwright/test";
import { fixture, signIn } from "./fixtures";

const headers = { "access-control-allow-origin": "*" },
    LONG = 7 * 60,
    SHORT = 20;
const song = (seconds: number, name: string, silent = seconds / 2) => {
    const dir = join(tmpdir(), "pictureshow-web-media");
    mkdirSync(dir, { recursive: true });
    const file = join(dir, `${name}-${process.pid}.flac`);
    // Silence, then noise, so that a place guessed from the file's size is minutes off.
    execFileSync("ffmpeg", [
        ..."-v error -y -f lavfi -i".split(" "),
        `aevalsrc='gte(t,${silent})*0.05*(random(0)*2-1)':s=22050:d=${seconds}`,
        file,
    ]);
    const bytes = readFileSync(file);
    unlinkSync(file);
    return bytes;
};
const track = (Id: string, Name: string, seconds: number) => ({
    Id,
    Name,
    Type: "Audio",
    MediaType: "Audio",
    RunTimeTicks: seconds * 1e7,
    Artists: ["The Testers"],
});
/** An album of these songs, playing. */
async function album(
    page: Page,
    tracks: ReturnType<typeof track>[],
    files: Record<string, Buffer>,
    address = "https://jellyfin.example",
) {
    const { route } = page;
    page.route = (url, ...rest) =>
        route.call(
            page,
            typeof url === "string"
                ? url.replace("https://jellyfin.example", address)
                : url,
            ...rest,
        );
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
                json: { Items: tracks, TotalRecordCount: tracks.length },
            });
        const ids = url.searchParams.get("ids")?.split(",");
        if (p === "/Items" && tracks.some((t) => ids?.includes(t.Id)))
            return route.fulfill({
                headers,
                json: { Items: tracks.filter((t) => ids!.includes(t.Id)) },
            });
        if (p.endsWith("/PlaybackInfo") && tracks.some((t) => t.Id === id))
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
        if (p.startsWith("/Audio/") && files[id]) {
            const range = /bytes=(\d+)-(\d*)/.exec(
                    route.request().headers().range ?? "",
                ),
                all = files[id],
                from = Number(range?.[1] ?? 0),
                to = Number(range?.[2] || all.length - 1);
            return route.fulfill({
                status: range ? 206 : 200,
                headers: {
                    ...headers,
                    "accept-ranges": "bytes",
                    ...(range && {
                        "content-range": `bytes ${from}-${to}/${all.length}`,
                    }),
                },
                contentType: "audio/flac",
                body: all.subarray(from, to + 1),
            });
        }
        return route.fallback();
    });
    await signIn(page, false, address);
    await page.locator('[data-focus$=":series"]').first().click();
    await page.getByRole("button", { name: "Play", exact: true }).click();
}
test("behind the PIN no song shows or starts, and its place and queue stay", async ({
    page,
    browserName,
}) => {
    test.skip(browserName === "firefox", "no sound device");
    await page.addInitScript(() => {
        const play = HTMLMediaElement.prototype.play;
        (window as any).plays = 0;
        HTMLMediaElement.prototype.play = function () {
            (window as any).plays++;
            return play.call(this);
        };
        const set = navigator.mediaSession?.setActionHandler;
        (window as any).panel = {};
        if (set)
            navigator.mediaSession.setActionHandler = function (name, does) {
                (window as any).panel[name] = does;
                return set.call(this, name, does);
            };
    });
    await album(
        page,
        [track("one", "The First", 90), track("two", "The Second", 90)],
        { one: song(90, "one"), two: song(90, "two") },
    );
    const place = page.getByRole("slider", { name: "Song position" }),
        at = async () => Number(await place.inputValue()),
        pin = page.getByText("Enter your PIN"),
        digits = async () => {
            await page.keyboard.type("2397");
            await page.keyboard.press("Enter");
        },
        /** Whatever starts a song from outside the page. */
        nothing = async () => {
            await expect(pin).toBeVisible();
            const before = await page.evaluate(() => (window as any).plays);
            for (const key of ["MediaPlayPause", "MediaPlay", "MediaTrackNext"])
                await page.evaluate(
                    (key) =>
                        window.dispatchEvent(
                            new KeyboardEvent("keydown", {
                                key,
                                bubbles: true,
                            }),
                        ),
                    key,
                );
            await page.evaluate(() => {
                const { play, nexttrack } = (window as any).panel;
                play?.({ action: "play" });
                nexttrack?.({ action: "nexttrack" });
            });
            await page.waitForTimeout(500);
            expect(await page.evaluate(() => (window as any).plays)).toBe(
                before,
            );
            expect(
                await page.evaluate(
                    () => navigator.mediaSession?.metadata ?? null,
                ),
            ).toBeNull();
            await expect(page.locator(".music-mini")).toHaveCount(0);
            await expect(place).toHaveCount(0);
            await expect(page.getByText(/The First|The Second/)).toHaveCount(0);
        };
    await expect.poll(at, { timeout: 20000 }).toBeGreaterThan(1);
    await page.keyboard.press("Escape");
    await page.locator('[data-root="settings"]:visible').first().click();
    await page.getByRole("button", { name: /Set a PIN/ }).click();
    await expect(page.getByText("Choose a PIN")).toBeVisible();
    await digits();
    await expect(page.getByText("Confirm your PIN")).toBeVisible();
    await digits();
    await expect(page.getByText("Change profile PIN")).toBeVisible();
    // Between two of the ten-second notes.
    await page.locator(".music-mini button").first().click();
    await expect.poll(at, { timeout: 20000 }).toBeGreaterThan(4);
    const left = await at();
    // Six minutes away.
    await page.evaluate(() => {
        const now = performance.now.bind(performance),
            show = (hidden: boolean) => {
                Object.defineProperty(document, "hidden", {
                    configurable: true,
                    value: hidden,
                });
                document.dispatchEvent(new Event("visibilitychange"));
            };
        show(true);
        performance.now = () => now() + 6 * 60_000;
        show(false);
    });
    await nothing();
    await page.reload();
    await nothing();
    await digits();
    await expect(pin).toHaveCount(0);
    await page.locator(".music-mini button").first().click();
    await expect.poll(at).toBeGreaterThanOrEqual(left - 0.5);
    expect(await at()).toBeLessThan(left + 4);
    await page.getByRole("button", { name: "Up next" }).click();
    await expect(page.locator(".queue-line")).toHaveCount(2);
});

test("a jump back out of the last minutes of a long FLAC doesn't begin the song again", async ({
    page,
    browserName,
}) => {
    test.skip(
        browserName !== "chromium",
        "the others may not open so long a FLAC here",
    );
    await album(page, [track("long", "The Long One", LONG)], {
        long: song(LONG, "back"),
    });
    const place = page.getByRole("slider", { name: "Song position" }),
        at = async () => Number(await place.inputValue()),
        jump = (to: number) =>
            place.evaluate((el: HTMLInputElement, to) => {
                Object.getOwnPropertyDescriptor(
                    HTMLInputElement.prototype,
                    "value",
                )!.set!.call(el, String(to));
                el.dispatchEvent(new Event("input", { bubbles: true }));
            }, to);
    await expect.poll(at, { timeout: 20000 }).toBeGreaterThan(0.5);
    await jump(LONG - 100);
    // The exact rest takes over once all of the file has been read.
    await page.waitForResponse(
        (r) =>
            /\/Audio\/long\//.test(r.url()) &&
            r.request().resourceType() === "fetch",
        { timeout: 20000 },
    );
    await page.waitForTimeout(2500);
    await page.route(/\/Audio\/long\//, async (route) => {
        await new Promise((done) => setTimeout(done, 900));
        await route.fallback();
    });
    await jump(30);
    const seen: number[] = [];
    for (let i = 0; i < 20; i++) {
        seen.push(await at());
        await page.waitForTimeout(150);
    }
    expect(Math.min(...seen)).toBeGreaterThan(29);
    await expect.poll(at, { timeout: 20000 }).toBeGreaterThan(31);
});

test("a long song whose server was gone for a moment goes on where it stood", async ({
    page,
    browserName,
}) => {
    test.skip(browserName === "firefox", "no sound device");
    await page.addInitScript(() => {
        const play = HTMLMediaElement.prototype.play;
        HTMLMediaElement.prototype.play = function () {
            (window as any).sounding = this;
            return play.call(this);
        };
    });
    await album(page, [track("long", "The Long One", LONG)], {
        long: song(LONG, "gone"),
    });
    const place = page.getByRole("slider", { name: "Song position" }),
        at = async () => Number(await place.inputValue());
    await expect.poll(at, { timeout: 20000 }).toBeGreaterThan(3);
    // The next answer takes longer than the clock that tells the place.
    await page.route(/\/Audio\/long\//, async (route) => {
        await new Promise((done) => setTimeout(done, 1200));
        await route.fallback();
    });
    await page.evaluate(() => {
        const audio = (window as any).sounding as HTMLAudioElement;
        Object.defineProperty(audio, "error", {
            configurable: true,
            get: () => ({ code: MediaError.MEDIA_ERR_NETWORK }),
        });
        audio.dispatchEvent(new Event("error"));
        delete (audio as any).error;
    });
    const seen: number[] = [];
    for (let i = 0; i < 25; i++) {
        seen.push(await at());
        await page.waitForTimeout(200);
    }
    expect(Math.min(...seen)).toBeGreaterThan(2.5);
    await expect
        .poll(at, { timeout: 20000 })
        .toBeGreaterThan(Math.max(...seen) + 1);
});

// AUTH-25: whatever makes the player ask for the song's file again, its sign-in is in the address.
test("a long song isn't asked for again where another server has the address", async ({
    page,
    browserName,
}) => {
    test.skip(browserName === "firefox", "no sound device");
    await page.addInitScript(() => {
        const play = HTMLMediaElement.prototype.play;
        HTMLMediaElement.prototype.play = function () {
            (window as any).sounding = this;
            return play.call(this);
        };
    });
    const home = "http://192.0.2.7:8096";
    await album(
        page,
        [track("long", "The Long One", LONG)],
        { long: song(LONG, "stranger") },
        home,
    );
    const place = page.getByRole("slider", { name: "Song position" }),
        at = async () => Number(await place.inputValue());
    await expect.poll(at, { timeout: 20000 }).toBeGreaterThan(3);
    const play = page
        .locator(".music-now")
        .getByRole("button", { name: "Play", exact: true });
    let answers = "somebody-else",
        given = 0;
    await page.route(home + "/**", (route) => {
        const url = route.request().url();
        if (url.endsWith("/System/Info/Public"))
            return route.fulfill({
                headers,
                json: {
                    Id: answers,
                    ServerName: "Cinema",
                    Version: "12.0.0",
                    ProductName: "Jellyfin Server",
                },
            });
        if (answers !== "server" && /\/Audio\/long\//.test(url)) given++;
        return route.fallback();
    });
    const breaksOff = () =>
        page.evaluate(() => {
            dispatchEvent(new Event("online"));
            const audio = (window as any).sounding as HTMLAudioElement;
            Object.defineProperty(audio, "error", {
                configurable: true,
                get: () => ({ code: MediaError.MEDIA_ERR_NETWORK }),
            });
            audio.dispatchEvent(new Event("error"));
            delete (audio as any).error;
        });
    await breaksOff();
    await expect(
        page.getByText("Another server is using your server's address"),
    ).toBeVisible({ timeout: 10000 });
    const left = await at();
    // Play, still there.
    await play.click();
    await page.waitForTimeout(1500);
    expect(given).toBe(0);
    // Home again: the same song, from where it stood.
    answers = "server";
    await page.evaluate(() => dispatchEvent(new Event("online")));
    await play.click();
    await expect.poll(at, { timeout: 20000 }).toBeGreaterThan(left + 1);
    expect(await at()).toBeLessThan(left + 20);
    await expect(page.getByText("The Long One").first()).toBeVisible();
});

test("a long FLAC jumped to near its end ends on time, and the next song starts", async ({
    page,
    browserName,
}) => {
    // Without a sound device Firefox's audio clock stands still, and the test machines have none.
    test.skip(browserName === "firefox", "no sound device");
    test.slow();
    await album(
        page,
        [
            track("long", "The Long One", LONG),
            track("after", "The Next One", SHORT),
        ],
        { long: song(LONG, "long"), after: song(SHORT, "after") },
    );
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

for (const breaks of [false, true])
    test(`a song on a line that is slow${breaks ? " and breaks, with a 503 from the proxy," : ""} sounds while the rest of it comes in, to its end, and the next one follows`, async ({
        page,
        browserName,
    }) => {
        test.skip(browserName === "firefox", "no sound device");
        test.slow();
        // Playwright answers in one piece, so the page itself lets the song in bit by bit, over 12 seconds.
        await page.addInitScript(
            ([file, breaks]) => {
                const real = window.fetch,
                    bytes = Uint8Array.from(atob(file as string), (c) =>
                        c.charCodeAt(0),
                    ),
                    size = Math.ceil(bytes.length / 24),
                    asked: string[] = [];
                window.fetch = (request, init) => {
                    const url =
                        request instanceof Request ? request.url : request;
                    if (!String(url).includes("/Audio/slow/"))
                        return real(request, init);
                    const range =
                        new Request(request, init).headers.get("range") ?? "";
                    asked.push(range);
                    document.documentElement.dataset.asked = asked.join();
                    if (breaks && asked.length === 2)
                        return Promise.resolve(
                            new Response("", { status: 503 }),
                        );
                    let sent = Number(/\d+/.exec(range)?.[0] ?? 0);
                    const until =
                            breaks && asked.length === 1 ? size * 14 : Infinity,
                        body = new ReadableStream({
                            async pull(to) {
                                await new Promise((done) =>
                                    setTimeout(done, 500),
                                );
                                if (sent >= until)
                                    return to.error(new Error("cut"));
                                to.enqueue(bytes.slice(sent, (sent += size)));
                                if (sent < bytes.length) return;
                                to.close();
                                document.documentElement.dataset.songIsHere =
                                    "";
                            },
                        });
                    return Promise.resolve(
                        new Response(body, {
                            status: range ? 206 : 200,
                            headers: {
                                "content-type": "audio/flac",
                                "content-length": String(bytes.length - sent),
                            },
                        }),
                    );
                };
            },
            [song(SHORT, "slow", 0).toString("base64"), breaks] as const,
        );
        await album(
            page,
            [
                track("slow", "A Slow One", SHORT),
                track("after", "The Next One", SHORT),
            ],
            { after: song(SHORT, "after") },
        );
        const place = page.getByRole("slider", { name: "Song position" }),
            at = async () => Number(await place.inputValue());
        await expect.poll(at, { timeout: 20000 }).toBeGreaterThan(0.5);
        await expect(page.locator("html[data-song-is-here]")).toHaveCount(0);
        // From here to its end takes as long as the song has left: nothing is left out or heard twice.
        const left = SHORT - (await at()),
            since = Date.now();
        await expect(
            page.getByRole("heading", { name: "The Next One" }),
        ).toBeVisible({ timeout: 40000 });
        const took = (Date.now() - since) / 1000;
        expect(took).toBeGreaterThan(left - 1);
        expect(took).toBeLessThan(left + 2);
        // Broken once and refused once, then only what was missing.
        await expect(page.locator("html")).toHaveAttribute(
            "data-asked",
            breaks ? /^,(bytes=[1-9]\d+-),\1$/ : "",
        );
    });
