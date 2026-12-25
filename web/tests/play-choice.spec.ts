import { expect, test, type Page } from "@playwright/test";
import { episode, fixture, movie, signIn } from "./fixtures";

const headers = {
    "access-control-allow-origin": "*",
    "access-control-allow-headers": "*",
    "content-type": "application/json",
};
const small = { ...movie.MediaSources[0], Id: "source", Name: "Small" },
    // The same film again, larger, with its tracks numbered otherwise.
    large = {
        ...small,
        Id: "large",
        Name: "Large",
        MediaStreams: small.MediaStreams.map((s) =>
            s.Type === "Video"
                ? { ...s, Width: 3840, Height: 2160 }
                : { ...s, Index: s.Index + 4 },
        ),
        DefaultAudioStreamIndex: 5,
    };

/** One title with these files, and what the player asked the server for. */
async function title(
    page: Page,
    item: typeof movie,
    sources: () => any[],
    unplayable: (body: any) => boolean = () => false,
) {
    const f = await fixture(page),
        asked: any[] = [];
    await page.route(`https://jellyfin.example/Items/${item.Id}?**`, (route) =>
        route.fulfill({
            headers,
            body: JSON.stringify({ ...item, MediaSources: sources() }),
        }),
    );
    await page.route(
        `https://jellyfin.example/Items/${item.Id}/PlaybackInfo`,
        (route) => {
            if (route.request().method() !== "POST") return route.fallback();
            const body = route.request().postDataJSON();
            asked.push(body);
            if (unplayable(body))
                return route.fulfill({ status: 500, headers });
            return route.fulfill({
                headers,
                body: JSON.stringify({
                    PlaySessionId: "chosen",
                    MediaSources: [
                        {
                            ...(sources().find(
                                (s) => s.Id === body.MediaSourceId,
                            ) ?? sources()[0]),
                            SupportsDirectPlay: body.EnableDirectPlay,
                            TranscodingUrl:
                                "/Videos/movie/master.m3u8?ApiKey=server-token",
                        },
                    ],
                }),
            });
        },
    );
    return { ...f, asked };
}
type Title = Awaited<ReturnType<typeof title>>;
const line = (page: Page) => page.locator(".play-choice"),
    play = (page: Page) => page.locator('[data-focus="play"]'),
    sheet = (page: Page) => page.getByRole("dialog", { name: "What to play" });
async function openMovie(page: Page) {
    await signIn(page);
    await page.locator('[data-focus="resume:movie"]').click();
    await expect(line(page)).toBeVisible();
}
async function pick(page: Page, ...rows: RegExp[]) {
    await line(page).click();
    for (const name of rows)
        await sheet(page).getByRole("radio", { name }).click();
    await page.keyboard.press("Escape");
}
/** The start report of the newest viewing, which says whose choice each track is. */
const start = (f: Title) =>
    f.reports.filter((r) => r.path === "/Sessions/Playing").at(-1)?.body;
const progress = (f: Title) =>
    f.reports.filter((r) => r.path === "/Sessions/Playing/Progress").at(-1)
        ?.body;
async function started(page: Page, f: Title) {
    await play(page).click();
    await expect.poll(() => start(f)).toBeTruthy();
}
async function pickInPlayer(page: Page, name: RegExp | string) {
    await page.mouse.move(300, 300);
    await page.mouse.move(320, 320);
    await page
        .getByRole("button", { name: "Audio & subtitles", exact: true })
        .click();
    await page
        .getByRole("radio", { name, exact: typeof name === "string" })
        .first()
        .click();
}
const clock = (page: Page) =>
    page.locator("video").evaluate((v: HTMLVideoElement) => v.currentTime);
async function playsOn(page: Page, seconds: number) {
    const from = await clock(page);
    await expect
        .poll(() => clock(page), { timeout: 20000 })
        .toBeGreaterThan(from + seconds);
}
async function leave(page: Page) {
    await expect(async () => {
        await page.keyboard.press("Escape");
        await expect(line(page)).toBeVisible({ timeout: 500 });
    }).toPass();
}

test("what was picked before playing opens, after a reload too, until the usual is picked again", async ({
    page,
}) => {
    const f = await title(page, movie, () => [small, large]);
    await openMovie(page);
    await expect(line(page)).toContainText("English");
    await pick(page, /^4K/, /^Spanish/);
    await expect(line(page)).toHaveAccessibleName(
        /4K · Spanish · Subtitles off/,
    );
    await page.reload();
    await expect(line(page)).toHaveAccessibleName(
        /4K · Spanish · Subtitles off/,
    );
    await started(page, f);
    expect(f.asked[0]).toMatchObject({
        MediaSourceId: "large",
        AudioStreamIndex: 6,
        SubtitleStreamIndex: -1,
    });
    // Only the audio was picked. The subtitles play as shown and stay out of the server's memory.
    expect(start(f).AudioStreamIndex).toBe(6);
    expect(start(f)).not.toHaveProperty("SubtitleStreamIndex");
    // The usual again is no choice at all: the server's own rules are back.
    await leave(page);
    await pick(page, /^(?!4K).*H/, /^English · AAC/);
    f.asked.length = 0;
    await play(page).click();
    await expect.poll(() => f.asked.length).toBeGreaterThan(0);
    expect(f.asked[0].MediaSourceId).toBe("source");
    expect(f.asked[0]).not.toHaveProperty("AudioStreamIndex");
});

test("asking a silent server again keeps the picked version and tracks", async ({
    page,
}) => {
    // The clock below is the page's own; this one of the browser's isn't.
    await page.addInitScript(() => {
        AbortSignal.timeout = (ms) => {
            const stop = new AbortController();
            setTimeout(
                () => stop.abort(new DOMException("Timed out", "TimeoutError")),
                ms,
            );
            return stop.signal;
        };
    });
    await page.clock.install();
    const f = await title(page, movie, () => [small, large]);
    await openMovie(page);
    await pick(page, /^4K/, /^Spanish/);
    let asked = 0;
    await page.route(/\/Items\/movie\/PlaybackInfo/, (route) => {
        // The first one hangs.
        if (route.request().method() === "POST" && ++asked === 1) return;
        return route.fallback();
    });
    await play(page).click();
    await expect.poll(() => asked).toBe(1);
    await page.clock.runFor(32000);
    await expect.poll(() => f.asked.length).toBe(1);
    expect(f.asked[0]).toMatchObject({
        MediaSourceId: "large",
        AudioStreamIndex: 6,
        SubtitleStreamIndex: -1,
    });
});

test("a picked version alone makes neither track the viewer's, until the selected one is tapped in the player", async ({
    page,
}) => {
    const f = await title(page, movie, () => [small, large]);
    await openMovie(page);
    await pick(page, /^4K/);
    await started(page, f);
    expect(f.asked[0].MediaSourceId).toBe("large");
    expect(start(f)).not.toHaveProperty("AudioStreamIndex");
    expect(start(f)).not.toHaveProperty("SubtitleStreamIndex");
    await pickInPlayer(page, /^English · AAC/);
    await expect.poll(() => progress(f)?.AudioStreamIndex).toBe(5);
    expect(progress(f)).not.toHaveProperty("SubtitleStreamIndex");
});

test("an episode's own pick wins over the track carried from the show", async ({
    page,
}) => {
    const f = await title(page, episode, () => [small]);
    // The last episode was watched in Spanish.
    await page.route(
        (url) =>
            url.pathname === "/Items" &&
            url.searchParams.get("sortBy") === "DatePlayed" &&
            url.searchParams.get("parentId") === "series",
        (route) =>
            route.fulfill({
                headers,
                body: JSON.stringify({
                    Items: [
                        {
                            ...episode,
                            Id: "before",
                            UserData: {
                                LastPlayedDate: "2026-12-01T00:00:00Z",
                            },
                            MediaSources: [
                                { ...small, DefaultAudioStreamIndex: 2 },
                            ],
                        },
                    ],
                }),
            }),
    );
    await signIn(page);
    await page.locator('[data-focus$=":episode"]').first().click();
    await expect(line(page)).toContainText("Spanish");
    await pick(page, /^English · AAC/);
    await expect(line(page)).toContainText("English");
    await started(page, f);
    // The carried track would arrive after the first request, so what starts is what counts.
    expect(start(f).AudioStreamIndex).toBe(1);
});

/** The first listed file is another version than the title's own, with a place of its own at 0:20. */
async function anotherPlace(page: Page, answers: (time: number) => boolean) {
    const f = await title(page, movie, () => [
        large,
        { ...small, Id: "movie" },
    ]);
    let reads = 0;
    await page.route(
        (url) => url.pathname === "/Items/large",
        (route) =>
            route.request().method() === "OPTIONS"
                ? route.fallback()
                : answers(++reads)
                  ? route.fulfill({
                        headers,
                        body: JSON.stringify({
                            ...movie,
                            Id: "large",
                            UserData: { PlaybackPositionTicks: 20e7 },
                        }),
                    })
                  : route.fulfill({ status: 500, headers }),
    );
    return f;
}
test("a resume starts at the place of the version that plays, though nobody picked it", async ({
    page,
}) => {
    // The page couldn't read that place and shows the title's own.
    const f = await anotherPlace(page, (time) => time > 1);
    await openMovie(page);
    await expect(play(page)).toHaveAccessibleName("Resume from 0:10");
    await started(page, f);
    expect(f.asked[0]).toMatchObject({
        MediaSourceId: "large",
        StartTimeTicks: 20e7,
    });
});
test("a resume keeps the place the page showed when it can't be read again", async ({
    page,
}) => {
    const f = await anotherPlace(page, (time) => time === 1);
    await openMovie(page);
    await expect(play(page)).toHaveAccessibleName("Resume from 0:20");
    await started(page, f);
    expect(f.asked[0].StartTimeTicks).toBe(20e7);
});

test("a version without an ID is not offered, and never saved", async ({
    page,
}) => {
    await title(page, movie, () => [small, { ...large, Id: undefined }]);
    await openMovie(page);
    await line(page).click();
    await expect(sheet(page).getByRole("radiogroup")).toHaveCount(2);
    await expect(
        sheet(page).getByRole("radiogroup", { name: "Version" }),
    ).toHaveCount(0);
});

test("a track changed in the player replaces the pick once it has played, and one that can't play doesn't", async ({
    page,
}) => {
    let broken = false;
    const f = await title(
        page,
        movie,
        () => [small],
        (body) => broken && body.AudioStreamIndex === 1,
    );
    await openMovie(page);
    await pick(page, /^English captions|SRT/);
    await expect(line(page)).toHaveAccessibleName(/English · Subtitles on/);
    await started(page, f);
    await playsOn(page, 0.5);
    await pickInPlayer(page, /^Spanish/);
    await expect.poll(() => f.asked.at(-1).AudioStreamIndex).toBe(2);
    await playsOn(page, 1.5);
    await leave(page);
    await expect(line(page)).toHaveAccessibleName(/Spanish · Subtitles on/);
    broken = true;
    await play(page).click();
    await expect.poll(() => f.asked.at(-1).AudioStreamIndex).toBe(2);
    await playsOn(page, 0.5);
    await pickInPlayer(page, /^English · AAC/);
    await expect.poll(() => f.asked.at(-1).AudioStreamIndex).toBe(1);
    await leave(page);
    await expect(line(page)).toHaveAccessibleName(/Spanish · Subtitles on/);
});

test("subtitles that never arrive leave the film and its reports alone, and aren't remembered", async ({
    page,
}) => {
    const f = await title(page, movie, () => [small]);
    let there = false;
    await page.route(/\/Subtitles\//, (route) =>
        there ? route.fallback() : route.fulfill({ status: 404, headers }),
    );
    await openMovie(page);
    await pick(page, /^Spanish/);
    await expect(line(page)).toHaveAccessibleName(/Spanish · Subtitles off/);
    await started(page, f);
    await playsOn(page, 0.5);
    await pickInPlayer(page, /^English captions|SRT/);
    const missing = page
        .locator(".playback-feedback")
        .filter({ hasText: "These subtitles didn't arrive from the server." });
    await expect(missing).toBeVisible();
    // Said once, and gone again while the film plays and is reported on.
    await playsOn(page, 7);
    await expect(missing).toHaveCount(0);
    const told = f.reports.length;
    await expect
        .poll(() => f.reports.length, { timeout: 15000 })
        .toBeGreaterThan(told);
    await expect(missing).toHaveCount(0);
    await leave(page);
    expect(f.reports.filter((r) => r.body?.SubtitleStreamIndex >= 0)).toEqual(
        [],
    );
    await expect(line(page)).toHaveAccessibleName(/Spanish · Subtitles off/);
    // Once they do arrive, they are this title's choice like any other.
    there = true;
    await play(page).click();
    await playsOn(page, 0.5);
    await pickInPlayer(page, /^English captions|SRT/);
    await playsOn(page, 1.5);
    await leave(page);
    expect(f.reports.some((r) => r.body?.SubtitleStreamIndex === 3)).toBe(true);
    await expect(line(page)).toHaveAccessibleName(/Spanish · Subtitles on/);
});

test("a subtitle downloaded in the player replaces an older pick", async ({
    page,
}) => {
    let added = false;
    const refreshed = {
        ...small,
        DefaultAudioStreamIndex: 2,
        MediaStreams: [
            {
                Type: "Subtitle",
                Index: 0,
                Language: "fra",
                IsExternal: true,
                Codec: "subrip",
                IsTextSubtitleStream: true,
            },
            ...small.MediaStreams.map((s) => ({ ...s, Index: s.Index + 1 })),
        ],
    };
    const f = await title(page, movie, () => [added ? refreshed : small]);
    await page.route(
        "https://jellyfin.example/Items/movie/RemoteSearch/Subtitles/**",
        (route) => {
            if (route.request().method() === "GET")
                return route.fulfill({
                    headers,
                    body: JSON.stringify([
                        {
                            Id: "result",
                            Name: "French captions",
                            ThreeLetterISOLanguageName: "fra",
                            Format: "srt",
                        },
                    ]),
                });
            added ||= route.request().method() === "POST";
            return route.fulfill({ status: 204, headers });
        },
    );
    await openMovie(page);
    await pick(page, /^Spanish/);
    await expect(line(page)).toHaveAccessibleName(/Spanish · Subtitles off/);
    await started(page, f);
    await playsOn(page, 0.5);
    await page.mouse.move(300, 300);
    await page.mouse.move(320, 320);
    await page
        .getByRole("button", { name: "Audio & subtitles", exact: true })
        .click();
    await page.getByRole("button", { name: "Find subtitles" }).click();
    await page.getByRole("button", { name: /French captions/ }).click();
    await expect.poll(() => f.asked.at(-1).SubtitleStreamIndex).toBe(0);
    await playsOn(page, 1.5);
    await leave(page);
    await expect(line(page)).toHaveAccessibleName(/Spanish · French subtitles/);
});
