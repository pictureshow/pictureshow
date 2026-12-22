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
async function title(page: Page, item: typeof movie, sources: any[]) {
    const f = await fixture(page),
        asked: any[] = [];
    await page.route(`https://jellyfin.example/Items/${item.Id}?**`, (route) =>
        route.fulfill({
            headers,
            body: JSON.stringify({ ...item, MediaSources: sources }),
        }),
    );
    await page.route(
        `https://jellyfin.example/Items/${item.Id}/PlaybackInfo`,
        (route) => {
            if (route.request().method() !== "POST") return route.fallback();
            const body = route.request().postDataJSON();
            asked.push(body);
            return route.fulfill({
                headers,
                body: JSON.stringify({
                    PlaySessionId: "chosen",
                    MediaSources: [
                        {
                            ...sources.find((s) => s.Id === body.MediaSourceId),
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
const line = (page: Page) => page.locator(".play-choice");
const play = (page: Page) =>
    page.getByRole("button", { name: /^(Resume from|Play)/ }).first();

test("what was picked before playing opens, after a reload too, until the usual is picked again", async ({
    page,
}) => {
    const f = await title(page, movie, [small, large]);
    await signIn(page);
    await page.locator('[data-focus="resume:movie"]').click();
    await expect(line(page)).toContainText("English");
    await line(page).click();
    const sheet = page.getByRole("dialog", { name: "What to play" });
    await sheet.getByRole("radio", { name: /^4K/ }).click();
    await sheet.getByRole("radio", { name: /^Spanish/ }).click();
    await page.keyboard.press("Escape");
    await expect(line(page)).toHaveText(/^4K · Spanish · Subtitles off/);
    await page.reload();
    await expect(line(page)).toHaveText(/^4K · Spanish · Subtitles off/);
    await play(page).click();
    await expect.poll(() => f.asked.length).toBeGreaterThan(0);
    expect(f.asked[0]).toMatchObject({
        MediaSourceId: "large",
        AudioStreamIndex: 6,
        SubtitleStreamIndex: -1,
    });
    // The usual again is no choice at all: the server's own rules are back.
    await expect(page.locator("video")).toBeVisible();
    await expect(async () => {
        await page.keyboard.press("Escape");
        await expect(line(page)).toBeVisible({ timeout: 500 });
    }).toPass();
    await line(page).click();
    await sheet
        .getByRole("radio", { name: /^(?!4K).*H/ })
        .first()
        .click();
    await sheet.getByRole("radio", { name: /^English · AAC/ }).click();
    await page.keyboard.press("Escape");
    f.asked.length = 0;
    await play(page).click();
    await expect.poll(() => f.asked.length).toBeGreaterThan(0);
    expect(f.asked[0].MediaSourceId).toBe("source");
    expect(f.asked[0]).not.toHaveProperty("AudioStreamIndex");
});

test("an episode's own pick wins over the track carried from the show", async ({
    page,
}) => {
    const f = await title(page, episode, [small]);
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
    await line(page).click();
    await page
        .getByRole("dialog", { name: "What to play" })
        .getByRole("radio", { name: /^English · AAC/ })
        .click();
    await page.keyboard.press("Escape");
    await expect(line(page)).toContainText("English");
    await play(page).click();
    // The carried track would arrive after the first request, so what starts is what counts.
    await expect
        .poll(
            () =>
                f.reports.find((r) => r.path === "/Sessions/Playing")?.body
                    .AudioStreamIndex,
        )
        .toBe(1);
});
