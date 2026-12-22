import { expect, test, type Page } from "@playwright/test";
import { episode, fixture, signIn } from "./fixtures";

// The server keeps the place a viewer had, whichever way a player that shows no picture is left.
const PLACE = 10e7; // the fixture's titles were left at 0:10
type Fixture = Awaited<ReturnType<typeof fixture>>;
const headers = { "access-control-allow-origin": "*" };

const reports = (f: Fixture, path: string) =>
    f.reports.filter((r) => r.path === path);
/** No report at all is fine too: the server then knows the place it already had. */
function kept(f: Fixture) {
    for (const { path, body } of f.reports)
        expect(body.PositionTicks, path).toBeGreaterThanOrEqual(PLACE);
}
async function openMovie(page: Page) {
    await signIn(page);
    await page.locator('[data-focus="resume:movie"]').click();
    await page.getByRole("button", { name: "Resume from 0:10" }).click();
    await expect(page.locator("video")).toBeVisible();
}
async function pickSpanish(page: Page) {
    await page.mouse.move(300, 300);
    await page.mouse.move(320, 320);
    await page
        .getByRole("button", { name: "Audio & subtitles", exact: true })
        .click();
    await page.getByRole("radio", { name: /^Spanish/ }).click();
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
            page.getByRole("button", { name: "Retry playback" }),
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
        const retry = page.getByRole("button", { name: "Retry playback" });
        await expect(retry).toBeVisible();
        if (failure === "the server never sends it")
            await page.clock.runFor(2000);
        else await page.waitForTimeout(1500);
        broken = false;
        const asked = f.negotiations.length;
        await retry.click();
        await expect.poll(() => f.negotiations.length).toBeGreaterThan(asked);
        expect(f.negotiations.at(-1).StartTimeTicks).toBeGreaterThanOrEqual(
            PLACE,
        );
        kept(f);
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
    const next = page.waitForRequest((r) => /\/Items\/after/.test(r.url()));
    await page.getByRole("button", { name: /^Next/ }).first().click();
    await next;
    await page.waitForTimeout(700);
    expect(writes.filter((w) => /PlayedItems|UserData/.test(w))).toEqual([]);
    expect(f.reports.filter((r) => r.body.ItemId === "episode")).toEqual([]);
});
