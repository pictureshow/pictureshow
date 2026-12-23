/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
// PLAY-25 speed, PLAY-26 Playback info, PLAY-27 conversion notice, SET-11 switch.
import { mkdirSync } from "node:fs";
import { join } from "node:path";
import { test, expect, type Page } from "@playwright/test";
import { fixture, signIn, movie, openSettings } from "./fixtures";

const jsonHeaders = {
    "access-control-allow-origin": "*",
    "content-type": "application/json",
};
const TITLE = "Converting this video for this browser";
const REASON =
    "Its video format won't play on this browser, so the server converts it. A 1080p H.264 copy would play as it is.";
const ACTION = {
    mouse: "Click this note for details and fixes.",
    touch: "Tap this note for details and fixes.",
    keyboard: "Press Down, then Options for Playback info.",
};
const LINE = `${REASON} ${ACTION.mouse}`;
const SUMMARY =
    "The server is converting this video because this browser can't play its video format (HEVC).";

/** A 10-bit HEVC MKV no browser path here decodes, so the server converts its video. */
const convertedSource = {
    ...movie.MediaSources[0],
    Container: "mkv",
    Bitrate: 18_400_000,
    TranscodingContainer: "ts",
    MediaStreams: movie.MediaSources[0].MediaStreams.map((s) =>
        s.Type === "Video"
            ? {
                  ...s,
                  Codec: "hevc",
                  BitDepth: 10,
                  Width: 3840,
                  Height: 2160,
                  BitRate: 17_000_000,
              }
            : s,
    ),
};

async function converting(page: Page, reasons: string) {
    const f = await fixture(page);
    await page.route("https://jellyfin.example/Items/movie?**", (route) =>
        route.fulfill({
            headers: jsonHeaders,
            body: JSON.stringify({
                ...movie,
                MediaSources: [convertedSource],
            }),
        }),
    );
    await page.route(
        "https://jellyfin.example/Items/movie/PlaybackInfo",
        (route) => {
            f.negotiations.push(route.request().postDataJSON());
            return route.fulfill({
                headers: jsonHeaders,
                body: JSON.stringify({
                    PlaySessionId: "convert-" + f.negotiations.length,
                    MediaSources: [
                        {
                            ...convertedSource,
                            SupportsDirectPlay: false,
                            TranscodingUrl: `/Videos/movie/master.m3u8?VideoCodec=h264&AudioCodec=aac&TranscodeReasons=${reasons}`,
                        },
                    ],
                }),
            });
        },
    );
    return f;
}

async function play(page: Page) {
    await signIn(page);
    await page.locator('[data-focus="resume:movie"]').click();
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
}

/** Records every distinct text the polite live region is given. */
async function watchAnnouncements(page: Page) {
    await page.addInitScript(() => {
        (window as any).announced = [];
        new MutationObserver(() => {
            const region = document.querySelector(
                '.player [aria-live="polite"].sr-only',
            );
            const text = region?.textContent ?? "";
            const list = (window as any).announced as string[];
            // Each change to a non-empty text is one announcement, even a repeat
            // after the region was cleared.
            if (text && (window as any).lastAnnounced !== text) {
                (window as any).announcedAt ??= Date.now();
                list.push(text);
            }
            (window as any).lastAnnounced = text;
        }).observe(document, {
            subtree: true,
            childList: true,
            characterData: true,
        });
    });
}

async function capture(page: Page, name: string) {
    const directory = process.env.WEB_PANEL_EVIDENCE;
    if (!directory) return;
    const dir = join(directory, test.info().project.name);
    mkdirSync(dir, { recursive: true });
    await page.screenshot({
        path: join(dir, `${name}.jpg`),
        type: "jpeg",
        quality: 80,
    });
}

const notice = (page: Page) => page.locator(".conversion-notice");

test("conversion notice appears once after ready, never takes focus, hides under a panel without a second announcement, and leaves after 10 s", async ({
    page,
}) => {
    await watchAnnouncements(page);
    await converting(page, "VideoCodecNotSupported,AudioCodecNotSupported");
    await play(page);
    await expect(notice(page)).toBeVisible({ timeout: 10000 });
    await expect(notice(page)).toHaveText(TITLE + LINE);
    const shownAt: number = await page.evaluate(
        () => (window as any).announcedAt,
    );
    // Focus stays with the viewer's control; the notice is not focusable.
    expect(
        await page.evaluate(() =>
            document.activeElement?.classList.contains("conversion-notice"),
        ),
    ).toBe(false);
    expect(await notice(page).getAttribute("tabindex")).toBeNull();
    expect(
        await page.locator("video").evaluate((v: HTMLVideoElement) => v.paused),
    ).toBe(false);
    await capture(page, "notice-over-video");
    // A panel hides it; on return it is visible again but not re-announced.
    const speed = page.getByRole("button", { name: "Options", exact: true });
    await speed.focus();
    await page.keyboard.press("Enter");
    await expect(notice(page)).toHaveCount(0);
    await page.keyboard.press("Escape");
    await expect(speed).toBeFocused();
    await expect(notice(page)).toBeVisible();
    const announced: string[] = await page.evaluate(
        () => (window as any).announced,
    );
    expect(announced).toEqual([`${TITLE}. ${LINE}`]);
    // Gone about 10 s after it first appeared, the hidden time included.
    await expect(notice(page)).toHaveCount(0, { timeout: 12000 });
    expect(Date.now() - shownAt).toBeGreaterThan(8500);
    await page.waitForTimeout(1500);
    await expect(notice(page)).toHaveCount(0);
    expect(await page.evaluate(() => (window as any).announced)).toHaveLength(
        1,
    );
    await page.getByRole("button", { name: "Stop and go back" }).click();
});

test("pressing the conversion notice opens Playback info with reasons first, and Back restores the opener", async ({
    page,
}) => {
    await converting(
        page,
        "VideoCodecNotSupported,AudioCodecNotSupported,SomeFutureReason",
    );
    await play(page);
    await expect(notice(page)).toBeVisible({ timeout: 10000 });
    await page.locator("video").focus();
    await notice(page).click();
    const dialog = page.getByRole("dialog", { name: "Playback info" });
    await expect(dialog).toBeVisible();
    const details = dialog.getByRole("region", {
        name: "Playback info details",
    });
    await expect(details).toBeFocused();
    // A plain one-sentence summary comes first, then remedies for this browser;
    // the technical details start collapsed.
    await expect(details.locator("> :first-child")).toHaveText(SUMMARY);
    const project = test.info().project.name;
    const remedies = details.getByRole("region", { name: "What you can do" });
    await expect(remedies).toContainText(
        project === "chromium"
            ? "Use graphics acceleration when available"
            : project === "webkit"
              ? "newer versions of Safari"
              : "Open Pictureshow in Chrome or Edge",
    );
    await expect(remedies).toContainText("Use a Pictureshow app");
    const collapsed = (await details.innerText()).replace(/\s+/g, " ");
    expect(collapsed).not.toMatch(/transcod|chrome:\/\/|Method|Video codec/i);
    expect(collapsed).toContain("Technical details");
    // Down scrolls to Technical details; Enter expands it.
    for (let i = 0; i < 40; i++) {
        if (
            await page.evaluate(
                () =>
                    (document.activeElement as HTMLElement)?.dataset.scroll ===
                    undefined,
            )
        )
            break;
        await page.keyboard.press("ArrowDown");
    }
    const technical = details.locator("summary");
    await expect(technical).toBeFocused();
    await expect(technical).toHaveText("Technical details");
    await page.keyboard.press("Enter");
    await expect(details.locator("details")).toHaveAttribute("open", "");
    const text = (await details.innerText()).replace(/\s+/g, " ");
    // Reasons precede format sections; unknown codes get generic wording, never raw text.
    expect(text.indexOf("Why the server converts")).toBeLessThan(
        text.indexOf("Reported by the server"),
    );
    expect(text).toContain(
        "This browser cannot decode this video format. The server converts the video.",
    );
    expect(text).toContain(
        "The server reported an additional conversion requirement that this client does not recognize.",
    );
    expect(text).not.toContain("SomeFutureReason");
    expect(text).not.toMatch(/https?:|m3u8|ApiKey|token/i);
    expect(text).toContain("Method Transcode");
    expect(text).toContain("Container mkv");
    expect(text).toContain("Video codec hevc");
    expect(text).toContain("Video resolution 3840×2160");
    expect(text).toContain("Bitrate 18.40 Mbps");
    expect(text).toContain("Subtitles Off");
    // The received picture is measured from the decoder, not from server metadata.
    await expect
        .poll(
            async () =>
                (await details.innerText()).match(/Resolution\s+(\S+)/)?.[1],
        )
        .toMatch(/^\d+×\d+$/);
    // Received formats come from the media pipeline or are honestly unreported.
    const received = (await details.innerText()).replace(/\s+/g, " ");
    expect(
        /Video format (H\.264|HEVC|AV1|VP9)/.test(received) ||
            // Unreported formats are said once, in the sentence, not as rows.
            (!received.includes("Video format") &&
                !received.includes("Audio format") &&
                received.includes("does not report the formats it received")),
    ).toBe(true);
    expect(text.includes("chrome://gpu")).toBe(project === "chromium");
    // The countdown, skip and next actions are suppressed while it is open.
    await expect(page.locator(".skip-segment, .next-episode")).toHaveCount(0);
    await capture(page, "playback-info-expanded");
    // Down scrolls the expanded details until the end, then reaches Done.
    for (let i = 0; i < 80; i++) {
        if (
            await page.evaluate(
                () =>
                    !(document.activeElement as HTMLElement)?.closest(
                        "[data-scroll]",
                    ),
            )
        )
            break;
        await page.keyboard.press("ArrowDown");
    }
    await expect(dialog.getByRole("button", { name: "Done" })).toBeFocused();
    expect(
        await details.evaluate(
            (e) => e.scrollTop + e.clientHeight >= e.scrollHeight - 2,
        ),
    ).toBe(true);
    await page.keyboard.press("Escape");
    await expect(page.locator("video")).toBeFocused();
    await page.getByRole("button", { name: "Stop and go back" }).click();
});

test("no conversion notice for direct play, and Playback info says Direct play", async ({
    page,
}) => {
    // Direct play from the default fixture.
    await fixture(page);
    await play(page);
    await page.waitForTimeout(2500);
    await expect(notice(page)).toHaveCount(0);
    await page.getByRole("button", { name: "Options", exact: true }).click();
    await page
        .getByRole("button", { name: "Playback info", exact: true })
        .click();
    const details = page.getByRole("region", { name: "Playback info details" });
    await expect(details.locator("> :first-child")).toHaveText(
        "This browser is playing the file directly, with no conversion.",
    );
    await expect(details).not.toContainText("What you can do");
    await expect(details).toContainText("Direct play");
    await expect(details).not.toContainText("Why the server converts");
    await page.keyboard.press("Escape");
    await page.getByRole("button", { name: "Stop and go back" }).click();
});

test("no conversion notice for a quality cap or audio-only reason", async ({
    page,
}) => {
    await converting(page, "VideoBitrateNotSupported,AudioCodecNotSupported");
    await play(page);
    await page.waitForTimeout(2500);
    await expect(notice(page)).toHaveCount(0);
    await page.getByRole("button", { name: "Options", exact: true }).click();
    await page
        .getByRole("button", { name: "Playback info", exact: true })
        .click();
    const details = page.getByRole("region", { name: "Playback info details" });
    await expect(details.locator("> :first-child")).toHaveText(
        "The server is converting this video to keep it under your 20 Mbps quality limit.",
    );
    await expect(details).toContainText(
        "Raise the limit under Settings › Playback › Quality to play the original.",
    );
    await expect(details).toContainText(
        "Quality is capped at 20 Mbps in Settings. The server lowers the bitrate.",
    );
    await page.keyboard.press("Escape");
    await page.getByRole("button", { name: "Stop and go back" }).click();
});

test("a click anywhere on a setting row's title or help text flips its switch", async ({
    page,
}) => {
    await fixture(page);
    await signIn(page);
    await openSettings(page, "Playback");
    const rows = page.locator(".setting-list .switch-row");
    await expect(rows.first()).toBeVisible();
    expect(await rows.count()).toBeGreaterThanOrEqual(2);
    for (const row of await rows.all()) {
        const toggle = row.getByRole("switch");
        // One switch per row, named by the title only, described by the help text.
        await expect(row.getByRole("switch")).toHaveCount(1);
        await expect(toggle).toHaveAccessibleName(
            (await row.locator(".switch-text").textContent())!,
        );
        await expect(toggle).toHaveAccessibleDescription(
            (await row.locator(".switch-caption").textContent())!,
        );
        expect((await row.boundingBox())!.height).toBeGreaterThanOrEqual(44);
        const start = await toggle.isChecked();
        await row.locator(".switch-text").click();
        await expect(toggle).toBeChecked({ checked: !start });
        await row.locator(".switch-caption").click();
        await expect(toggle).toBeChecked({ checked: start });
        await toggle.click();
        await expect(toggle).toBeChecked({ checked: !start });
        await toggle.click();
        await expect(toggle).toBeChecked({ checked: start });
    }
    await capture(page, "settings-row-target");
});

test("conversion notice switch: settings row defaults On, Off is stored and suppresses only the notice", async ({
    page,
}) => {
    await converting(page, "VideoCodecNotSupported");
    await signIn(page);
    await openSettings(page, "Help & about");
    const toggle = page.getByRole("switch", { name: /Say when a video/ });
    // The label names the setting; the switch carries the state.
    await expect(toggle).toHaveAccessibleName("Say when a video is converted");
    await expect(toggle).toBeChecked();
    const row = page.locator(".switch-row").filter({ has: toggle });
    // One drawn switch component for every boolean setting, with no On/Off text:
    // the thumb and role="switch" carry the state.
    const switches = page.locator(".setting-list").getByRole("switch");
    expect(await switches.count()).toBe(1);
    for (const s of await switches.all()) {
        expect(await s.evaluate((e) => e.className)).toBe("switch");
        const box = (await s.boundingBox())!;
        expect(box.width).toBeGreaterThanOrEqual(44);
        expect(box.height).toBeGreaterThanOrEqual(24);
        expect(await s.evaluate((e) => getComputedStyle(e).appearance)).toBe(
            "none",
        );
    }
    await expect(row).not.toContainText(/\b(On|Off)\b/);
    // The switch sits at the row's end; the label text at its start.
    const [rowBox, switchBox] = [
        (await row.boundingBox())!,
        (await toggle.boundingBox())!,
    ];
    expect(
        Math.abs(rowBox.x + rowBox.width - (switchBox.x + switchBox.width)),
    ).toBeLessThanOrEqual(20);
    const onColor = await toggle.evaluate(
        (e) => getComputedStyle(e).backgroundColor,
    );
    // The help text sits with its own switch and starts where the label text starts.
    const caption = row.locator(".switch-caption");
    const [toggleBox, captionBox] = [
        (await toggle.boundingBox())!,
        (await caption.boundingBox())!,
    ];
    const textStart = (selector: string) =>
        row.evaluate((r, sel) => {
            const host = r.querySelector(sel)!;
            const walker = document.createTreeWalker(
                host,
                NodeFilter.SHOW_TEXT,
            );
            let node: Node | null;
            while ((node = walker.nextNode()))
                if (node.textContent?.trim()) break;
            const range = document.createRange();
            range.selectNodeContents(node!);
            return range.getClientRects()[0].left;
        }, selector);
    expect(
        Math.abs(
            (await textStart(".switch-caption")) -
                (await textStart(".switch-text")),
        ),
    ).toBeLessThanOrEqual(1);
    expect(captionBox.y - (toggleBox.y + toggleBox.height)).toBeLessThan(16);
    await expect(toggle).toHaveAccessibleDescription(
        "A short note when your server has to change a video for this browser, and how to avoid it.",
    );
    await capture(page, "settings-row-on");
    await toggle.click();
    await expect(toggle).toHaveAccessibleName("Say when a video is converted");
    await expect(toggle).not.toBeChecked();
    await expect(row).not.toContainText(/\b(On|Off)\b/);
    // The drawn state changes with it (after its 0.15 s transition).
    await expect
        .poll(() => toggle.evaluate((e) => getComputedStyle(e).backgroundColor))
        .not.toBe(onColor);
    expect(
        await page.evaluate(
            () =>
                JSON.parse(localStorage.getItem("pictureshow.preferences")!)
                    .conversionNotice,
        ),
    ).toBe(false);
    await capture(page, "settings-row-off");
    await page.goBack();
    await page.locator('[data-focus="resume:movie"]').click();
    await page
        .getByRole("button", { name: "Resume from 0:10", exact: true })
        .click();
    await expect
        .poll(
            () =>
                page
                    .locator("video")
                    .evaluate((v: HTMLVideoElement) => v.readyState),
            { timeout: 20000 },
        )
        .toBeGreaterThanOrEqual(2);
    await page.waitForTimeout(3000);
    await expect(notice(page)).toHaveCount(0);
    await capture(page, "notice-off-playing");
    // Playback info still explains the conversion.
    await page.getByRole("button", { name: "Options", exact: true }).click();
    await page
        .getByRole("button", { name: "Playback info", exact: true })
        .click();
    await expect(
        page
            .getByRole("region", { name: "Playback info details" })
            .locator("> :first-child"),
    ).toHaveText(SUMMARY);
    await page.keyboard.press("Escape");
    await page.getByRole("button", { name: "Stop and go back" }).click();
});

test("speed panel opens on the current rate, applies with pitch preserved, survives decoder replacement and resets for the next viewing", async ({
    page,
}) => {
    const f = await fixture(page);
    await play(page);
    await page.getByRole("button", { name: "Options", exact: true }).click();
    const speed = page.getByRole("button", { name: /^Speed, / });
    await expect(speed).toHaveAccessibleName("Speed, 1×");
    await speed.focus();
    await page.keyboard.press("Enter");
    const dialog = page.getByRole("dialog", { name: "Speed" });
    await expect(
        dialog.getByRole("radio", { name: "1× (normal)" }),
    ).toBeFocused();
    await expect(dialog.getByRole("radio")).toHaveCount(7);
    await capture(page, "speed-panel");
    // Keyboard: Down twice from 1× reaches 1.5×, Enter selects and restores the opener.
    await page.keyboard.press("ArrowDown");
    await page.keyboard.press("ArrowDown");
    await expect(dialog.getByRole("radio", { name: "1.5×" })).toBeFocused();
    await page.keyboard.press("Enter");
    await expect(
        page.getByRole("button", { name: "Options", exact: true }),
    ).toBeFocused();
    await page.getByRole("button", { name: "Options", exact: true }).click();
    await expect(speed).toHaveAccessibleName("Speed, 1.5×");
    const rate = () =>
        page.locator("video").evaluate((v: HTMLVideoElement) => ({
            rate: v.playbackRate,
            pitch: (v as any).preservesPitch ?? (v as any).webkitPreservesPitch,
        }));
    expect(await rate()).toEqual({ rate: 1.5, pitch: true });
    // Reopening enters on the active rate.
    await speed.focus();
    await page.keyboard.press("Enter");
    await expect(dialog.getByRole("radio", { name: "1.5×" })).toBeFocused();
    await expect(dialog.getByRole("radio", { name: "1.5×" })).toHaveAttribute(
        "aria-checked",
        "true",
    );
    await page.keyboard.press("Escape");
    // Another audio track renegotiates and replaces the decoder; the speed stays.
    const before = f.negotiations.length;
    await page
        .getByRole("button", { name: "Audio & subtitles", exact: true })
        .click();
    await page.getByRole("radio", { name: /Spanish/ }).click();
    await expect.poll(() => f.negotiations.length).toBeGreaterThan(before);
    await expect
        .poll(
            () =>
                page
                    .locator("video")
                    .evaluate((v: HTMLVideoElement) => v.readyState),
            { timeout: 20000 },
        )
        .toBeGreaterThanOrEqual(2);
    await expect.poll(async () => (await rate()).rate).toBe(1.5);
    await page.getByRole("button", { name: "Options", exact: true }).click();
    await expect(speed).toHaveAccessibleName("Speed, 1.5×");
    // Playback info shows the rate actually in use.
    await page
        .getByRole("button", { name: "Playback info", exact: true })
        .click();
    await expect(
        page.getByRole("region", { name: "Playback info details" }),
    ).toContainText(/Speed\s*1\.5×/);
    await page.keyboard.press("Escape");
    // The next viewing starts at 1×.
    await page.getByRole("button", { name: "Stop and go back" }).click();
    await page
        .getByRole("button", { name: /Resume from|Play/ })
        .first()
        .click();
    await expect(page.locator("video")).toBeVisible();
    await page.getByRole("button", { name: "Options", exact: true }).click();
    await expect(
        page.getByRole("button", { name: /^Speed, / }),
    ).toHaveAccessibleName("Speed, 1×");
    await page.keyboard.press("Escape");
    expect((await rate()).rate).toBe(1);
    await page.getByRole("button", { name: "Stop and go back" }).click();
});

test("a rate the browser refuses is explained and never claimed active", async ({
    page,
}) => {
    await fixture(page);
    await play(page);
    // Simulate an output that cannot change speed: the element keeps 1×.
    await page.locator("video").evaluate((v: HTMLVideoElement) => {
        Object.defineProperty(v, "playbackRate", {
            configurable: true,
            get: () => 1,
            set: () => {},
        });
    });
    await page.getByRole("button", { name: "Options", exact: true }).click();
    await page.getByRole("button", { name: /^Speed, / }).click();
    const dialog = page.getByRole("dialog", { name: "Speed" });
    await dialog.getByRole("radio", { name: "2×" }).click();
    await expect(dialog.getByRole("status")).toHaveText(
        "This browser could not play this video at 2×. Speed stays at 1×.",
    );
    await expect(dialog.getByRole("radio", { name: "2×" })).toHaveAttribute(
        "aria-checked",
        "false",
    );
    await expect(
        dialog.getByRole("radio", { name: "1× (normal)" }),
    ).toHaveAttribute("aria-checked", "true");
    await page.keyboard.press("Escape");
    await page.getByRole("button", { name: "Stop and go back" }).click();
});

/** Resolves a held route when released. */
function gate() {
    let release!: () => void;
    const promise = new Promise<void>((resolve) => (release = resolve));
    return { promise, release };
}

async function chooseSpanish(page: Page) {
    await page
        .getByRole("button", { name: "Audio & subtitles", exact: true })
        .click();
    await page.getByRole("radio", { name: /Spanish/ }).click();
}

async function ready(page: Page) {
    await expect
        .poll(
            () =>
                page
                    .locator("video")
                    .evaluate((v: HTMLVideoElement) => v.readyState),
            { timeout: 20000 },
        )
        .toBeGreaterThanOrEqual(2);
}

test("the notice is announced once per viewing across a seek and a track change that replaces the decoder; the next viewing announces once", async ({
    page,
}) => {
    await watchAnnouncements(page);
    const f = await converting(page, "VideoCodecNotSupported");
    await play(page);
    await expect(notice(page)).toBeVisible({ timeout: 10000 });
    const shownAt = Date.now();
    // A seek while it is up.
    await page.locator("video").focus();
    await page.keyboard.press("ArrowRight");
    await expect(notice(page)).toBeVisible();
    // An audio change while it is up renegotiates and replaces the decoder.
    const before = f.negotiations.length;
    await chooseSpanish(page);
    await expect.poll(() => f.negotiations.length).toBeGreaterThan(before);
    await ready(page);
    if (Date.now() - shownAt < 8000) await expect(notice(page)).toBeVisible();
    await expect(notice(page)).toHaveCount(0, { timeout: 12000 });
    const announced = (): Promise<string[]> =>
        page.evaluate(() => (window as any).announced);
    expect(await announced()).toHaveLength(1);
    // The notice does not come back for the rest of this viewing.
    await page.waitForTimeout(1500);
    await expect(notice(page)).toHaveCount(0);
    // The next viewing announces exactly once more.
    await page.getByRole("button", { name: "Stop and go back" }).click();
    await page
        .getByRole("button", { name: /Resume from|Play/ })
        .first()
        .click();
    await expect(notice(page)).toBeVisible({ timeout: 15000 });
    await page.waitForTimeout(1000);
    expect(await announced()).toHaveLength(2);
    await page.getByRole("button", { name: "Stop and go back" }).click();
});

test("speed returns to 1× with a visible explanation when a replacement stream cannot keep the rate", async ({
    page,
}) => {
    const f = await fixture(page);
    await play(page);
    await page.getByRole("button", { name: "Options", exact: true }).click();
    const speed = page.getByRole("button", { name: /^Speed, / });
    await speed.focus();
    await page.keyboard.press("Enter");
    await page.getByRole("radio", { name: "1.5×" }).click();
    await page.getByRole("button", { name: "Options", exact: true }).click();
    await expect(speed).toHaveAccessibleName("Speed, 1.5×");
    await page.keyboard.press("Escape");
    // From here this decoder cannot change speed: it reports 1× whatever is set.
    await page.locator("video").evaluate((v: HTMLVideoElement) => {
        Object.defineProperty(v, "playbackRate", {
            configurable: true,
            get: () => 1,
            set: () => {},
        });
    });
    const before = f.negotiations.length;
    await chooseSpanish(page);
    await expect.poll(() => f.negotiations.length).toBeGreaterThan(before);
    const reason =
        "Speed went back to 1× because this video couldn't keep up at 1.5×.";
    // Visible in the player without opening Speed.
    const status = page.locator(".playback-feedback");
    await expect(status).toHaveText(`${reason} Choose Speed to try again.`, {
        timeout: 20000,
    });
    await page.getByRole("button", { name: "Options", exact: true }).click();
    await expect(speed).toHaveAccessibleName("Speed, 1×");
    await page.keyboard.press("Escape");
    // R3: a readable card in the right-aligned message column above controls.
    expect(
        await status.evaluate((e) => getComputedStyle(e).backgroundColor),
    ).not.toMatch(/rgba\(0, 0, 0, 0\)|transparent/);
    const transport = page.locator(".player-bar");
    if (await transport.isVisible()) {
        const [card, controls] = [
            (await status.boundingBox())!,
            (await transport.boundingBox())!,
        ];
        expect(card.y + card.height).toBeLessThanOrEqual(controls.y);
        expect(controls.y - (card.y + card.height)).toBeLessThan(40);
        const edge = await page
            .locator(".player-bar")
            .evaluate((e) => parseFloat(getComputedStyle(e).paddingRight));
        expect(
            Math.abs(card.x + card.width - (page.viewportSize()!.width - edge)),
        ).toBeLessThanOrEqual(2);
    }
    await capture(page, "speed-reset");
    await page.setViewportSize({ width: 1280, height: 800 });
    await page.getByRole("button", { name: "Options", exact: true }).click();
    await speed.focus();
    await page.keyboard.press("Enter");
    const dialog = page.getByRole("dialog", { name: "Speed" });
    await expect(dialog.getByRole("status")).toHaveText(
        `${reason} Choose a speed to try again.`,
    );
    // R1: the player's copy steps aside while a panel is open.
    await expect(status).toBeHidden();
    await expect(
        dialog.getByRole("radio", { name: "1× (normal)" }),
    ).toHaveAttribute("aria-checked", "true");
    // R4/PLAY-25: the reset message sits directly under the title, above the
    // speeds, and both it and Done are fully in view without scrolling.
    const message = dialog.getByRole("status");
    const firstRate = dialog.getByRole("radio").first();
    const heading = dialog.getByRole("heading", { name: "Speed" });
    const inView = async () => {
        await expect(message).toBeInViewport({ ratio: 1 });
        await expect(
            dialog.getByRole("button", { name: "Done" }),
        ).toBeInViewport({ ratio: 1 });
        const [h, m, r] = [
            (await heading.boundingBox())!,
            (await message.boundingBox())!,
            (await firstRate.boundingBox())!,
        ];
        expect(m.y).toBeGreaterThanOrEqual(h.y + h.height);
        expect(m.y - (h.y + h.height)).toBeLessThan(32);
        expect(m.y + m.height).toBeLessThanOrEqual(r.y);
        // The message is outside the scrolling body.
        expect(
            await message.evaluate((e) => !e.closest(".player-panel-body")),
        ).toBe(true);
    };
    await inView();
    // A fade above the pinned Done shows that cut content scrolls.
    expect(
        await dialog
            .locator(".player-panel-body")
            .evaluate((e) => getComputedStyle(e, "::after").backgroundImage),
    ).toContain("gradient");
    await capture(page, "speed-reset-panel");
    await page.setViewportSize({ width: 390, height: 844 });
    await inView();
    await capture(page, "speed-reset-panel-390");
    await page.setViewportSize({ width: 1280, height: 800 });
    await page.keyboard.press("Escape");
    await page.getByRole("button", { name: "Stop and go back" }).click();
});

test("Playback info never shows the previous stream while a new negotiation is pending", async ({
    page,
}) => {
    const f = await converting(page, "VideoCodecNotSupported");
    await play(page);
    await expect(notice(page)).toBeVisible({ timeout: 10000 });
    const hold = gate();
    await page.route(
        "https://jellyfin.example/Items/movie/PlaybackInfo",
        async (route) => {
            await hold.promise;
            await route.fallback();
        },
    );
    const before = f.negotiations.length;
    await chooseSpanish(page);
    await page.getByRole("button", { name: "Options", exact: true }).click();
    await page
        .getByRole("button", { name: "Playback info", exact: true })
        .click();
    const details = page.getByRole("region", { name: "Playback info details" });
    await expect(details).toHaveText(
        "Preparing the new stream. Its details appear here when it is ready.",
    );
    // Nothing from the previous decision: no method, codecs or reasons.
    await expect(details).not.toContainText(/Transcode|hevc|mkv|convert/i);
    expect(f.negotiations.length).toBe(before);
    hold.release();
    await expect(details.locator("> :first-child")).toHaveText(SUMMARY, {
        timeout: 20000,
    });
    await page.keyboard.press("Escape");
    await page.getByRole("button", { name: "Stop and go back" }).click();
});

test("after a failed renegotiation Playback info closes and is unavailable, never stuck on Preparing; Retry brings it back", async ({
    page,
}) => {
    const f = await converting(page, "VideoCodecNotSupported");
    await play(page);
    let failing = true;
    const hold = gate();
    await page.route(
        "https://jellyfin.example/Items/movie/PlaybackInfo",
        async (route) => {
            if (!failing) return route.fallback();
            await hold.promise;
            await route.fulfill({
                status: 500,
                headers: jsonHeaders,
                body: "{}",
            });
        },
    );
    await chooseSpanish(page);
    await page.getByRole("button", { name: "Options", exact: true }).click();
    const info = page.getByRole("button", {
        name: "Playback info",
        exact: true,
    });
    await info.click();
    const dialog = page.getByRole("dialog", { name: "Playback info" });
    await expect(dialog).toContainText("Preparing the new stream");
    hold.release();
    // The failure ends the panel (as Android hides it on error) and says what happened.
    await expect(dialog).toBeHidden({ timeout: 30000 });
    await expect(
        page.getByRole("button", { name: "Retry playback" }),
    ).toBeVisible();
    await expect(page.locator(".playback-feedback")).not.toHaveText("");
    await page.getByRole("button", { name: "Options", exact: true }).click();
    await expect(info).toBeDisabled();
    await page.keyboard.press("Escape");
    await expect(page.getByText("Preparing the new stream")).toHaveCount(0);
    // Retry negotiates again; Playback info describes the new stream.
    failing = false;
    const before = f.negotiations.length;
    await page.getByRole("button", { name: "Retry playback" }).click();
    await expect.poll(() => f.negotiations.length).toBeGreaterThan(before);
    await page.getByRole("button", { name: "Options", exact: true }).click();
    await expect(info).toBeEnabled({ timeout: 20000 });
    await info.click();
    await expect(
        page
            .getByRole("region", { name: "Playback info details" })
            .locator("> :first-child"),
    ).toHaveText(SUMMARY, { timeout: 20000 });
    await page.keyboard.press("Escape");
    await page.getByRole("button", { name: "Stop and go back" }).click();
});

test("the notice follows the current decision: a renegotiation that stops converting hides it early, silently, for the rest of the viewing", async ({
    page,
}) => {
    await watchAnnouncements(page);
    const f = await converting(page, "VideoCodecNotSupported");
    await play(page);
    await expect(notice(page)).toBeVisible({ timeout: 10000 });
    const shownAt = Date.now();
    // From now on the server plays the file directly (as when burned-in subtitles
    // are turned off): the reason the notice gives is gone.
    // Removing the converting route leaves the fixture's direct-play answer.
    await page.unroute("https://jellyfin.example/Items/movie/PlaybackInfo");
    const before = f.negotiations.length;
    await chooseSpanish(page);
    await ready(page);
    // Still inside the 10 s window, the notice is gone and does not come back.
    expect(Date.now() - shownAt).toBeLessThan(9000);
    await expect(notice(page)).toHaveCount(0);
    await page.waitForTimeout(Math.max(0, 11000 - (Date.now() - shownAt)));
    await expect(notice(page)).toHaveCount(0);
    expect(await page.evaluate(() => (window as any).announced)).toHaveLength(
        1,
    );
    await expect.poll(() => f.negotiations.length).toBeGreaterThan(before);
    // The controls have hidden by now; a moving mouse brings them back.
    await page.mouse.move(300, 300);
    await page.mouse.move(340, 320);
    await page.getByRole("button", { name: "Stop and go back" }).click();
});

test("input tracking starts at the app shell: arriving by keyboard shows the keyboard line, and pointer type switches it", async ({
    page,
}) => {
    await converting(page, "VideoCodecNotSupported");
    await signIn(page);
    // Keyboard only from the home screen into the player: no key is pressed in the player.
    await page.locator('[data-focus="resume:movie"]').focus();
    await page.keyboard.press("Enter");
    const resume = page.getByRole("button", {
        name: "Resume from 0:10",
        exact: true,
    });
    await resume.focus();
    await page.keyboard.press("Enter");
    await ready(page);
    const pressPlay = page
        .getByRole("status")
        .filter({ hasText: "Press Play" });
    if (await pressPlay.count()) {
        await page.getByRole("button", { name: "Play", exact: true }).focus();
        await page.keyboard.press("Enter");
    }
    const line = notice(page).locator(".conversion-notice-line");
    await expect(line).toHaveText(`${REASON} ${ACTION.keyboard}`, {
        timeout: 10000,
    });
    await capture(page, "notice-keyboard");
    // The pointerdown branch: a touch, then a mouse, each switches the line.
    const pointer = (pointerType: string) =>
        page.evaluate(
            (type) =>
                window.dispatchEvent(
                    new PointerEvent("pointerdown", { pointerType: type }),
                ),
            pointerType,
        );
    await pointer("touch");
    await expect(line).toHaveText(`${REASON} ${ACTION.touch}`);
    await pointer("pen");
    await expect(line).toHaveText(`${REASON} ${ACTION.touch}`);
    await pointer("mouse");
    await expect(line).toHaveText(`${REASON} ${ACTION.mouse}`);
    // A shortcut chord is not navigation.
    await page.keyboard.press("Control+Shift");
    await expect(line).toHaveText(`${REASON} ${ACTION.mouse}`);
    await capture(page, "notice-mouse-after-switch");
});

test.describe("Edge", () => {
    test.use({
        userAgent:
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/141.0.0.0 Safari/537.36 Edg/141.0.0.0",
    });
    test("Edge viewers get Edge's own settings and steps, never the Edge remedy", async ({
        page,
    }) => {
        await converting(page, "VideoCodecNotSupported");
        await play(page);
        await expect(notice(page)).toBeVisible({ timeout: 10000 });
        await notice(page).click();
        const details = page.getByRole("region", {
            name: "Playback info details",
        });
        const remedies = details.getByRole("region", {
            name: "What you can do",
        });
        await expect(remedies).toContainText(
            "Edge's System and performance settings",
        );
        await expect(remedies).not.toContainText("Microsoft Edge");
        await details.locator("summary").click();
        const text = (await details.innerText()).replace(/\s+/g, " ");
        expect(text).toContain("edge://gpu");
        expect(text).toContain("edge://settings/system");
        expect(text).not.toContain("chrome://");
        expect(text).not.toMatch(/Try (Microsoft )?Edge/);
        await capture(page, "playback-info-edge");
        await page.keyboard.press("Escape");
    });
});

test.describe("Chrome on Windows", () => {
    test.use({
        userAgent:
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/141.0.0.0 Safari/537.36",
    });
    test("Chrome on Windows is told Edge plays more formats; the technical steps never repeat it", async ({
        page,
    }) => {
        test.skip(
            test.info().project.name !== "chromium",
            "Client Hints report the real engine and OS outside Chromium",
        );
        await converting(page, "VideoCodecNotSupported");
        await play(page);
        await expect(notice(page)).toBeVisible({ timeout: 10000 });
        await notice(page).click();
        const details = page.getByRole("region", {
            name: "Playback info details",
        });
        await expect(
            details.getByRole("region", { name: "What you can do" }),
        ).toContainText(
            "Try Microsoft Edge, which plays more video formats on Windows.",
        );
        await details.locator("summary").click();
        const steps = details.locator("ol");
        await expect(steps).toContainText("chrome://gpu");
        await expect(steps).not.toContainText("Edge");
        await page.keyboard.press("Escape");
    });
});

test("keyboard: Down then Playback info opens the panel the notice points to", async ({
    page,
}) => {
    await converting(page, "VideoCodecNotSupported");
    await play(page);
    await expect(notice(page)).toBeVisible({ timeout: 10000 });
    await page.locator("video").focus();
    await page.keyboard.press("ArrowDown");
    // The line now speaks to the keyboard.
    await expect(notice(page).locator(".conversion-notice-line")).toHaveText(
        `${REASON} ${ACTION.keyboard}`,
    );
    for (
        let i = 0;
        i < 30 &&
        (await page.evaluate(
            () => document.activeElement?.textContent?.trim() !== "Options",
        ));
        i++
    )
        await page.keyboard.press("Tab");
    await expect(
        page.getByRole("button", { name: "Options", exact: true }),
    ).toBeFocused();
    await page.keyboard.press("Enter");
    for (let i = 0; i < 30; i++) {
        if (
            (await page.evaluate(() =>
                document.activeElement?.getAttribute("aria-label"),
            )) === "Playback info"
        )
            break;
        // The web controls are a Tab row after Down reveals them on Play.
        await page.keyboard.press("Tab");
    }
    const opener = page.getByRole("button", {
        name: "Playback info",
        exact: true,
    });
    await expect(opener).toBeFocused();
    await page.keyboard.press("Enter");
    const dialog = page.getByRole("dialog", { name: "Playback info" });
    await expect(dialog).toBeVisible();
    await expect(
        dialog.getByRole("region", { name: "Playback info details" }),
    ).toBeFocused();
    await page.keyboard.press("Escape");
    await expect(dialog).toBeHidden();
    await expect(
        page.getByRole("button", { name: "Options", exact: true }),
    ).toBeFocused();
    await page.getByRole("button", { name: "Stop and go back" }).click();
});

test("pointer: a click on the backdrop closes a panel and returns to video", async ({
    page,
}) => {
    await fixture(page);
    await play(page);
    await page.getByRole("button", { name: "Options", exact: true }).click();
    const opener = page.getByRole("button", {
        name: "Playback info",
        exact: true,
    });
    await opener.click();
    const dialog = page.getByRole("dialog", { name: "Playback info" });
    await expect(dialog).toBeVisible();
    await page.mouse.click(4, 4);
    await expect(dialog).toBeHidden();
    await expect(page.locator("video")).toBeFocused();
    await page.getByRole("button", { name: "Stop and go back" }).click();
});

test("the conversion notice switch applies the next time the player opens, both ways", async ({
    page,
}) => {
    await converting(page, "VideoCodecNotSupported");
    await signIn(page);
    const settings = async (checked: boolean) => {
        await openSettings(page, "Help & about");
        const toggle = page.getByRole("switch", {
            name: "Say when a video is converted",
        });
        if ((await toggle.isChecked()) !== checked) await toggle.click();
        await expect(toggle).toBeChecked({ checked });
        await page.goBack();
    };
    const open = async () => {
        await page.locator('[data-focus="resume:movie"]').click();
        await page
            .getByRole("button", { name: /^(Resume from|Play)/ })
            .first()
            .click();
        await ready(page);
    };
    await settings(false);
    await open();
    await page.waitForTimeout(3000);
    await expect(notice(page)).toHaveCount(0);
    await page.getByRole("button", { name: "Stop and go back" }).click();
    await page.getByRole("button", { name: "Back" }).click();
    await settings(true);
    await open();
    await expect(notice(page)).toBeVisible({ timeout: 10000 });
    await page.getByRole("button", { name: "Stop and go back" }).click();
});

test.describe("touch", () => {
    test.use({ hasTouch: true, viewport: { width: 390, height: 844 } });
    test("phone width: every setting switch sits at its row's end, clear of its label and help text", async ({
        page,
    }) => {
        await fixture(page);
        await signIn(page);
        await openSettings(page, "Playback");
        const rows = page.locator(".setting-list .switch-row");
        await expect(rows.first()).toBeVisible();
        expect(await rows.count()).toBeGreaterThanOrEqual(2);
        for (const row of await rows.all()) {
            const [r, sw, text, caption] = await Promise.all([
                row.boundingBox(),
                row.getByRole("switch").boundingBox(),
                row.locator(".switch-text").boundingBox(),
                row.locator(".switch-caption").boundingBox(),
            ]);
            expect(
                Math.abs(r!.x + r!.width - (sw!.x + sw!.width)),
            ).toBeLessThanOrEqual(20);
            expect(text!.x + text!.width).toBeLessThanOrEqual(sw!.x);
            expect(caption!.x + caption!.width).toBeLessThanOrEqual(
                r!.x + r!.width,
            );
            expect(r!.x + r!.width).toBeLessThanOrEqual(390);
        }
        await capture(page, "settings-switches-390");
        await page
            .getByRole("switch", { name: "Lower quality when it's slow" })
            .tap();
        await capture(page, "settings-switches-390-off");
    });
    test("phone width: tapping a setting's title or help text flips its switch", async ({
        page,
    }) => {
        await fixture(page);
        await signIn(page);
        await openSettings(page, "Playback");
        const rows = page.locator(".setting-list .switch-row");
        await expect(rows.first()).toBeVisible();
        expect(await rows.count()).toBeGreaterThanOrEqual(2);
        for (const row of await rows.all()) {
            const toggle = row.getByRole("switch");
            const start = await toggle.isChecked();
            await row.locator(".switch-text").tap();
            await expect(toggle).toBeChecked({ checked: !start });
            await row.locator(".switch-caption").tap();
            await expect(toggle).toBeChecked({ checked: start });
        }
        await capture(page, "settings-row-target-390");
    });
    test("tapping the notice opens Playback info, and Done closes it", async ({
        page,
    }) => {
        await converting(page, "VideoCodecNotSupported");
        await signIn(page);
        await page.locator('[data-focus="resume:movie"]').tap();
        await page
            .getByRole("button", { name: "Resume from 0:10", exact: true })
            .tap();
        await ready(page);
        if (
            await page
                .getByRole("status")
                .filter({ hasText: "Press Play" })
                .count()
        )
            await page.getByRole("button", { name: "Play", exact: true }).tap();
        await expect(notice(page)).toBeVisible({ timeout: 10000 });
        await expect(
            notice(page).locator(".conversion-notice-line"),
        ).toHaveText(`${REASON} ${ACTION.touch}`);
        await notice(page).tap();
        const dialog = page.getByRole("dialog", { name: "Playback info" });
        await expect(dialog).toBeVisible();
        // On a phone the plain summary is on screen without scrolling.
        const summary = dialog.locator(".playback-info-summary");
        await expect(summary).toHaveText(SUMMARY);
        await expect(summary).toBeInViewport({ ratio: 1 });
        await dialog.getByRole("button", { name: "Done" }).tap();
        await expect(dialog).toBeHidden();
        await page.getByRole("button", { name: "Stop and go back" }).tap();
    });
});

test("audio delay holds the sound back by what it says, and Reset lets it go", async ({
    page,
    browserName,
}) => {
    // Measuring needs a running sound clock, which the other engines lack on a machine without speakers.
    test.skip(browserName !== "chromium");
    await page.addInitScript(() => {
        const made = window as unknown as Record<string, AudioNode>;
        for (const name of ["createMediaElementSource", "createDelay"]) {
            const proto = AudioContext.prototype as any,
                create = proto[name];
            proto[name] = function (this: AudioContext, ...args: unknown[]) {
                return (made[name] = create.apply(this, args));
            };
        }
    });
    await fixture(page);
    await signIn(page);
    await page.locator('[data-focus="resume:movie"]').click();
    await page.getByRole("button", { name: "Resume from 0:10" }).click();
    const video = page.locator("video");
    await expect
        .poll(() => video.evaluate((v: HTMLVideoElement) => v.currentTime))
        .toBeGreaterThan(10.2);
    await page.mouse.move(300, 300);
    await page.mouse.move(320, 320);
    await page
        .getByRole("button", { name: "Audio & subtitles", exact: true })
        .click();
    const timing = page.getByRole("region", { name: "Audio delay" }),
        press = (name: string) =>
            timing.getByRole("button", { name: `Audio delay, ${name}` });
    await expect(timing).toContainText("Audio delay: in sync");
    await expect(press("earlier")).toBeDisabled();
    // Quick presses, before the sound graph is there.
    for (let n = 0; n < 5; n++) await press("later").click();
    await expect(timing).toContainText("Audio delay: +500 ms (later)");
    /** How long after the player's own sound the viewer hears it, in milliseconds. */
    const heldBack = () =>
        video.evaluate(async (v: HTMLVideoElement) => {
            const made = window as unknown as Record<string, AudioNode>,
                ears = ["createMediaElementSource", "createDelay"].map((n) => {
                    const ear = made[n].context.createAnalyser();
                    ear.fftSize = 256;
                    made[n].connect(ear);
                    return ear;
                }),
                heard = (ear: AnalyserNode) => {
                    const wave = new Float32Array(ear.fftSize);
                    ear.getFloatTimeDomainData(wave);
                    return wave.some((x) => Math.abs(x) > 0.01);
                },
                wait = (ms: number) => new Promise((r) => setTimeout(r, ms));
            // Silence, then sound: when does each ear hear it?
            v.volume = 0;
            await wait(1200);
            v.volume = 1;
            const at = [0, 0];
            for (let n = 0; n < 600 && !at.every(Boolean); n++) {
                ears.forEach((ear, i) => {
                    if (!at[i] && heard(ear)) at[i] = performance.now();
                });
                await wait(5);
            }
            return at.every(Boolean) ? at[1] - at[0] : NaN;
        });
    const held = await heldBack();
    expect(held).toBeGreaterThan(400);
    expect(held).toBeLessThan(650);
    await press("reset").click();
    await expect(timing).toContainText("Audio delay: in sync");
    expect(await heldBack()).toBeLessThan(100);
});

test("a converted video offers the sound tools only where the browser lets them work", async ({
    page,
    browserName,
}) => {
    await converting(page, "VideoCodecNotSupported");
    await play(page);
    await page.mouse.move(300, 300);
    await page.mouse.move(320, 320);
    await page.getByRole("button", { name: "Options", exact: true }).click();
    await page.getByRole("button", { name: /^Dialogue boost/ }).click();
    const boost = page.getByRole("radio", { name: "Clear dialogue" }),
        // Safari keeps a converted stream's sound to itself.
        works = browserName !== "webkit";
    if (works) await expect(boost).toBeEnabled();
    else {
        await expect(boost).toBeDisabled();
        await expect(
            page.getByText(
                "This browser can’t change the sound of this video.",
            ),
        ).toBeVisible();
    }
    await page.keyboard.press("Escape");
    await page.keyboard.press("Escape");
    await page.mouse.move(300, 300);
    await page.mouse.move(320, 320);
    await page
        .getByRole("button", { name: "Audio & subtitles", exact: true })
        .click();
    await expect(page.getByRole("region", { name: "Audio delay" })).toHaveCount(
        works ? 1 : 0,
    );
});
