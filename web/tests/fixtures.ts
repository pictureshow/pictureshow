/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
import { expect, type Page } from "@playwright/test";
import { readFileSync } from "node:fs";
import { join } from "node:path";
import { tmpdir } from "node:os";
const media = join(tmpdir(), "pictureshow-web-media");
const user = { Id: "viewer", Name: "Viewer" };
const streams = [
    { Type: "Video", Index: 0, Codec: "h264" },
    {
        Type: "Audio",
        Index: 1,
        Codec: "aac",
        Language: "eng",
        Channels: 2,
        DisplayTitle: "English - AAC - Stereo",
    },
    {
        Type: "Audio",
        Index: 2,
        Codec: "aac",
        Language: "spa",
        Channels: 2,
        DisplayTitle: "Spanish - AAC - Stereo",
    },
    {
        Type: "Subtitle",
        Index: 3,
        Codec: "subrip",
        IsTextSubtitleStream: true,
        Title: "English captions",
        DisplayTitle: "English captions - SUBRIP",
    },
];
const source = {
    Id: "source",
    Container: "mp4",
    DefaultAudioStreamIndex: 1,
    MediaStreams: streams,
};
export const movie = {
    Id: "movie",
    Type: "Movie",
    Name: "The Test Picture",
    Overview: "A short film for your evening.",
    RunTimeTicks: 40e7,
    ProductionYear: 2026,
    ImageTags: { Primary: "art" },
    UserData: { PlaybackPositionTicks: 10e7 },
    MediaSources: [source],
};
export const series = { Id: "series", Name: "Open Frames", Type: "Series" },
    season = {
        Id: "season",
        Name: "Season 1",
        Type: "Season",
        SeriesId: "series",
    },
    episode = {
        ...movie,
        Id: "episode",
        Name: "A Quiet Morning",
        Type: "Episode",
        SeriesId: "series",
        SeriesName: "Open Frames",
        ParentIndexNumber: 1,
        IndexNumber: 1,
    };
export function isHomeLatest(url: URL) {
    return (
        url.pathname === "/Items" &&
        url.searchParams.get("sortBy") === "DateCreated" &&
        url.searchParams.get("includeItemTypes") === "Movie,Series" &&
        url.searchParams.get("limit") === "24"
    );
}
export async function fixture(page: Page) {
    const reports: { path: string; body: any }[] = [],
        negotiations: any[] = [],
        mediaRequests: string[] = [];
    let stoppedAt = 10e7;
    await page.route("https://jellyfin.example/**", async (route) => {
        const req = route.request(),
            u = new URL(req.url()),
            p = u.pathname;
        let body: unknown;
        const headers = {
            "access-control-allow-origin": "*",
            "access-control-allow-methods": "GET,POST,DELETE,OPTIONS",
            "access-control-allow-headers": "authorization,content-type,range",
        };
        if (req.method() === "OPTIONS")
            return route.fulfill({ status: 204, headers });
        if (p === "/System/Info/Public")
            body = {
                Id: "server",
                ServerName: "Evening Cinema",
                Version: "12.0.0",
                ProductName: "Jellyfin Server",
            };
        else if (p === "/QuickConnect/Enabled") body = true;
        else if (p === "/QuickConnect/Initiate")
            body = { Code: "123456", Secret: "private-quick-secret" };
        else if (p === "/QuickConnect/Connect")
            body = { Authenticated: approving.has(page) };
        else if (p.startsWith("/Users/Authenticate"))
            body = {
                User: user,
                ServerId: "server",
                AccessToken: "viewer-only-token",
            };
        else if (p === "/Users/Me") body = user;
        // Settings reads the user's server configuration (SET-06..08) and saves it whole.
        else if (p === "/Users/viewer")
            body = {
                ...user,
                Configuration: {
                    AudioLanguagePreference: "",
                    SubtitleLanguagePreference: "",
                    SubtitleMode: "Default",
                },
            };
        else if (p === "/Users/Configuration")
            return route.fulfill({ status: 204, headers });
        else if (p === "/UserViews")
            body = {
                Items: [
                    {
                        Id: "library",
                        Name: "Films",
                        Type: "CollectionFolder",
                        CollectionType: "movies",
                    },
                ],
            };
        else if (p === "/UserItems/Resume")
            body = {
                Items: [
                    {
                        ...movie,
                        UserData: { PlaybackPositionTicks: stoppedAt },
                    },
                ],
            };
        else if (/^\/UserItems\/[^/]+\/UserData$/.test(p)) {
            const sent = req.method() === "POST" ? req.postDataJSON() : {};
            if (p.includes("/movie/"))
                stoppedAt = sent.PlaybackPositionTicks ?? stoppedAt;
            body = { PlaybackPositionTicks: stoppedAt, Played: false, ...sent };
        } else if (p === "/Shows/NextUp") body = { Items: [episode] };
        else if (isHomeLatest(u)) body = { Items: [movie, series] };
        else if (p === "/Items/movie") body = movie;
        else if (p === "/Items/series") body = series;
        else if (p === "/Items/season") body = season;
        else if (p === "/Items/episode") body = episode;
        else if (p === "/Shows/series/Seasons") body = { Items: [season] };
        else if (p === "/Shows/series/Episodes") body = { Items: [episode] };
        else if (p === "/Items") {
            const id = u.searchParams.get("ids");
            body = {
                Items: id
                    ? [
                          id === "movie"
                              ? {
                                    ...movie,
                                    UserData: {
                                        PlaybackPositionTicks: stoppedAt,
                                    },
                                }
                              : id === "series"
                                ? series
                                : id === "season"
                                  ? season
                                  : episode,
                      ]
                    : [movie, series],
            };
        } else if (p.endsWith("/PlaybackInfo")) {
            const b = req.postDataJSON();
            negotiations.push(b);
            body = {
                PlaySessionId: "play-" + negotiations.length,
                MediaSources: [
                    {
                        ...source,
                        SupportsDirectPlay: b.EnableDirectPlay,
                        TranscodingUrl:
                            "/Videos/movie/master.m3u8?ApiKey=server-token",
                    },
                ],
            };
        } else if (p.startsWith("/Sessions/Playing")) {
            const b = req.postDataJSON();
            reports.push({ path: p, body: b });
            if (p.endsWith("/Stopped")) stoppedAt = b.PositionTicks;
            return route.fulfill({ status: 204, headers });
        } else if (p === "/Videos/ActiveEncodings" || p === "/Sessions/Logout")
            return route.fulfill({ status: 204, headers });
        else if (/^\/Users\/[^/]+\/Images\/Primary$/.test(p)) {
            // A person's own picture is public: no token may go along. This person has none.
            expect(u.searchParams.get("ApiKey")).toBeNull();
            expect(req.headers()["authorization"]).toBeUndefined();
            return route.fulfill({ status: 404, headers });
        } else if (p.includes("/Images/")) {
            expect(u.searchParams.get("ApiKey")).toBe(
                req.headers()["authorization"]?.includes("guest-token")
                    ? "guest-token"
                    : "viewer-only-token",
            );
            mediaRequests.push("image");
            return route.fulfill({
                headers,
                contentType: "image/svg+xml",
                body: '<svg xmlns="http://www.w3.org/2000/svg" width="200" height="300"><rect width="200" height="300" fill="#625071"/></svg>',
            });
        } else if (p.includes("/Subtitles/")) {
            expect(u.searchParams.get("ApiKey")).toBe(
                req.headers()["authorization"]?.includes("guest-token")
                    ? "guest-token"
                    : "viewer-only-token",
            );
            mediaRequests.push("subtitle");
            return route.fulfill({
                headers,
                contentType: "text/vtt",
                body: "WEBVTT\n\n00:00.000 --> 00:40.000\nA caption for the test picture.\n",
            });
        } else if (p.includes("/Videos/")) {
            const hls = p.endsWith(".m3u8"),
                segment = p.endsWith(".ts");
            if (!segment)
                expect(u.searchParams.get("ApiKey")).toBe(
                    req.headers()["authorization"]?.includes("guest-token")
                        ? "guest-token"
                        : "viewer-only-token",
                );
            mediaRequests.push(
                hls ? "manifest" : segment ? "segment" : "direct",
            );
            let file = hls
                ? "master.m3u8"
                : segment
                  ? p.split("/").pop()!
                  : "movie.mp4";
            let bytes = readFileSync(join(media, file));
            if (hls)
                bytes = Buffer.from(
                    bytes
                        .toString()
                        .replace(
                            /segment(\d+)\.ts/g,
                            "segment$1.ts?ApiKey=viewer-only-token",
                        ),
                );
            if (!hls && !segment) {
                const range = req.headers()["range"];
                if (range) {
                    const match = /bytes=(\d+)-(\d*)/.exec(range);
                    if (match) {
                        const start = +match[1],
                            end = match[2]
                                ? Math.min(+match[2], bytes.length - 1)
                                : bytes.length - 1;
                        return route.fulfill({
                            status: 206,
                            headers: {
                                ...headers,
                                "accept-ranges": "bytes",
                                "content-range": `bytes ${start}-${end}/${bytes.length}`,
                            },
                            contentType: "video/mp4",
                            body: bytes.subarray(start, end + 1),
                        });
                    }
                }
            }
            return route.fulfill({
                headers,
                contentType: hls
                    ? "application/vnd.apple.mpegurl"
                    : segment
                      ? "video/mp2t"
                      : "video/mp4",
                body: bytes,
            });
        } else
            return route.fulfill({ status: 404, headers, body: "Not found" });
        return route.fulfill({
            headers,
            contentType: "application/json",
            body: JSON.stringify(body),
        });
    });
    return { reports, negotiations, mediaRequests };
}
export const signedInAs = ".rail-account .rail-account-label";
/** The film's card, wherever Home shows it: on a phone the film at the top has no card in Continue watching. */
export const movieCard = (page: Page) =>
    page.locator('[data-focus$=":movie"]:visible').first();
/** Opens the film's page. The corner: under a mouse, a card's middle plays. */
export const openMovieCard = (page: Page) =>
    movieCard(page).click({ position: { x: 12, y: 12 } });
/** Where somebody approves the code as soon as it is asked for. */
const approving = new WeakSet<Page>();
/** The code comes first; the form is one press away. */
export const withPassword = (page: Page) =>
    page.getByRole("button", { name: "Use a password", exact: true }).click();
export async function signIn(
    page: Page,
    quick = false,
    address = "https://jellyfin.example",
) {
    if (quick) approving.add(page);
    await page.goto("/");
    await page.getByLabel("Server address").fill(address);
    await page.keyboard.press("Enter");
    // A code approved at once can be past this page before anyone sees it.
    if (!quick) {
        await expect(
            page.getByRole("heading", { name: "Sign in", exact: true }),
        ).toBeVisible();
        await withPassword(page);
        await page.getByLabel("Username").fill("Viewer");
        await page.keyboard.press("Tab");
        await page.keyboard.type("password");
        await page.keyboard.press("Enter");
    }
    await expect(page.locator(".rail-account")).toHaveAttribute(
        "title",
        /^Viewer · /,
    );
    // An empty library has the big picture only as a placeholder, gone before anyone need see it.
    await expect(
        page.locator(".home-hero, .catalog-empty").first(),
    ).toBeVisible();
}

/** Opens Settings and, when named, one of its groups. */
export async function openSettings(page: Page, group?: string) {
    await page
        .getByRole("navigation", { name: "Main navigation" })
        .getByRole("button", { name: "Settings", exact: true })
        .click();
    if (group) await openGroup(page, group);
}
/** The page of saved sign-ins, from Settings: Home has no way there while it has rows. */
export async function openAccounts(page: Page) {
    await openSettings(page, "Account");
    await page
        .getByRole("button", { name: "Switch user", exact: true })
        .click();
}
export async function openGroup(page: Page, group: string) {
    await page
        .getByRole("navigation", { name: "Settings sections" })
        .getByRole("button", { name: group, exact: true })
        .click();
}
