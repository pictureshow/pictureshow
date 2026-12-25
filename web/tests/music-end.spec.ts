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
) {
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
}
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
