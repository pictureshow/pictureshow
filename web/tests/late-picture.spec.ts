/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
import { execFileSync } from "node:child_process";
import { readFileSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { expect, test } from "@playwright/test";
import { fixture, movie, signIn } from "./fixtures";

const media = join(tmpdir(), "pictureshow-web-media"),
    headers = { "access-control-allow-origin": "*" };
// Jellyfin can begin a conversion's picture seconds after its sound; hls.js itself passes over two seconds at most.
test("a converted film whose picture begins three seconds late still plays from the viewer's place", async ({
    page,
}) => {
    const late = join(media, `late-${process.pid}.ts`);
    execFileSync(
        "ffmpeg",
        [
            ..."-v error -y -copyts -i".split(" "),
            `concat:${join(media, "segment5.ts")}|${join(media, "segment6.ts")}`,
            // The pieces' clock is 1.42 seconds ahead of the film's: no picture between 10 and 13 seconds.
            ..."-vf select=gte(t\\,14.42) -c:a copy -c:v libx264 -preset ultrafast -fps_mode passthrough -muxdelay 0 -muxpreload 0".split(
                " ",
            ),
            late,
        ],
        { timeout: 30000 },
    );
    await fixture(page);
    await page.route(/\/Items\/movie\/PlaybackInfo/, (route) =>
        route.fulfill({
            headers,
            json: {
                PlaySessionId: "play",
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
        }),
    );
    await page.route(/segment5\.ts/, (route) =>
        route.fulfill({
            headers,
            contentType: "video/mp2t",
            body: readFileSync(late),
        }),
    );
    await signIn(page);
    await page.locator('[data-focus="resume:movie"]').click();
    await page.getByRole("button", { name: "Resume from 0:10" }).click();
    await expect
        .poll(
            () =>
                page
                    .locator("video")
                    .evaluate((v: HTMLVideoElement) => v.currentTime),
            { timeout: 25000 },
        )
        .toBeGreaterThan(14);
});
