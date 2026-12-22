/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
import { expect, test } from "@playwright/test";
import { fixture, signIn, episode, movie } from "./fixtures";

const headers = {
    "access-control-allow-origin": "*",
    "access-control-allow-methods": "GET,POST,OPTIONS",
    "access-control-allow-headers": "authorization,content-type,range",
};
test("opening an episode maps a remembered language to the new source before starting reports", async ({
    page,
}) => {
    const f = await fixture(page);
    const source = episode.MediaSources[0];
    await page.route("https://jellyfin.example/Items?**", (route) => {
        const query = new URL(route.request().url()).searchParams;
        if (query.get("sortBy") !== "DatePlayed") return route.fallback();
        expect(query.get("userId")).toBe("viewer");
        expect(query.get("parentId")).toBe("series");
        return route.fulfill({
            headers,
            json: {
                Items: [
                    {
                        ...episode,
                        Id: "preceding",
                        UserData: { LastPlayedDate: "2026-01-01T18:00:00Z" },
                        MediaSources: [
                            {
                                ...source,
                                DefaultAudioStreamIndex: 8,
                                MediaStreams: [
                                    {
                                        Type: "Audio",
                                        Language: "eng",
                                        Index: 7,
                                    },
                                    {
                                        Type: "Audio",
                                        Language: "spa",
                                        Index: 8,
                                    },
                                ],
                            },
                        ],
                    },
                ],
            },
        });
    });
    await signIn(page);
    await page.locator('[data-focus="next:episode"]').click();
    await page
        .getByRole("button", { name: "Resume from 0:10", exact: true })
        .click();
    await expect
        .poll(() =>
            f.reports
                .filter((r) => r.path.endsWith("/Playing"))
                .map((r) => r.body.AudioStreamIndex),
        )
        .toEqual([2]);
    expect(f.negotiations[0].AudioStreamIndex).toBeUndefined();
    expect(f.negotiations.at(-1).AudioStreamIndex).toBe(2);
});

test("a downloaded subtitle reopens the same movie with remapped audio and retains the playback rate", async ({
    page,
}) => {
    const f = await fixture(page);
    const original = movie.MediaSources[0];
    let added = false,
        writes = 0;
    const refreshed = {
        ...original,
        DefaultAudioStreamIndex: 2,
        MediaStreams: [
            {
                Type: "Subtitle",
                Index: 0,
                Language: "spa",
                IsExternal: true,
                Codec: "subrip",
                IsTextSubtitleStream: true,
            },
            ...original.MediaStreams.map((s) => ({ ...s, Index: s.Index + 1 })),
        ],
    };
    await page.route(
        "https://jellyfin.example/Items/movie/RemoteSearch/Subtitles/**",
        (route) => {
            if (route.request().method() === "OPTIONS")
                return route.fulfill({ status: 204, headers });
            if (route.request().method() === "POST") {
                writes++;
                added = true;
                return route.fulfill({ status: 204, headers });
            }
            return route.fulfill({
                headers,
                json: [
                    {
                        Id: "provider-result",
                        Name: "Spanish captions",
                        ThreeLetterISOLanguageName: "spa",
                        Format: "srt",
                    },
                ],
            });
        },
    );
    await page.route("https://jellyfin.example/Items/movie?**", (route) =>
        added
            ? route.fulfill({
                  headers,
                  json: { ...movie, MediaSources: [refreshed] },
              })
            : route.fallback(),
    );
    await page.route(
        "https://jellyfin.example/Items/movie/PlaybackInfo",
        (route) => {
            if (!added || route.request().method() !== "POST")
                return route.fallback();
            const body = route.request().postDataJSON();
            f.negotiations.push(body);
            return route.fulfill({
                headers,
                json: {
                    PlaySessionId: "after",
                    MediaSources: [
                        {
                            ...refreshed,
                            SupportsDirectPlay: true,
                            TranscodingUrl:
                                "/Videos/movie/master.m3u8?ApiKey=server-token",
                        },
                    ],
                },
            });
        },
    );
    await signIn(page);
    await page.locator('[data-focus="resume:movie"]').click();
    await page
        .getByRole("button", { name: "Resume from 0:10", exact: true })
        .click();
    await expect
        .poll(() =>
            page
                .locator("video")
                .evaluate((v: HTMLVideoElement) => v.readyState),
        )
        .toBeGreaterThanOrEqual(2);
    await page.getByRole("button", { name: "Options", exact: true }).click();
    await page.getByRole("button", { name: /Speed, 1/ }).click();
    await page.getByRole("radio", { name: "1.25×", exact: true }).click();
    await page
        .getByRole("button", { name: "Audio & subtitles", exact: true })
        .click();
    await page.getByRole("button", { name: "Find subtitles" }).click();
    await page.getByRole("button", { name: /Spanish captions/ }).click();
    await expect.poll(() => f.negotiations.at(-1)?.SubtitleStreamIndex).toBe(0);
    expect(writes).toBe(1);
    expect(f.negotiations.at(-1)?.AudioStreamIndex).toBe(2);
    expect(f.negotiations.at(-1)?.StartTimeTicks).toBeGreaterThan(0);
    await expect
        .poll(() =>
            page
                .locator("video")
                .evaluate((v: HTMLVideoElement) => v.playbackRate),
        )
        .toBe(1.25);
});
