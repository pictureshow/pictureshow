/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
import { expect, test } from "@playwright/test";
import { fixture, signIn } from "./fixtures";

// LIVE-04: one tuner may be all there is. The channel before is let go before the next one is asked for, and one that
// is left while the server still opens it is let go as well: a tuner that stays open is found out only by the next viewer.
test("a channel's tuner is let go before the next, and on leaving", async ({
    page,
}) => {
    await fixture(page);
    const cors = { "access-control-allow-origin": "*" },
        live = {
            Id: "broadcast",
            Name: "Live TV",
            Type: "CollectionFolder",
            CollectionType: "livetv",
        },
        channel = (n: number) => ({
            Id: "c" + n,
            Name: "Channel " + "ABC"[n - 1],
            ChannelNumber: String(n),
        }),
        said: string[] = [];
    let slow: Promise<unknown> = Promise.resolve();
    await page.route("https://jellyfin.example/**", async (route) => {
        const req = route.request(),
            url = new URL(req.url()),
            path = url.pathname,
            send = (json: unknown) => route.fulfill({ headers: cors, json });
        if (req.method() === "OPTIONS") return route.fallback();
        if (path === "/UserViews" || url.searchParams.get("ids") === live.Id)
            return send({ Items: [live] });
        if (path === "/Items/" + live.Id) return send(live);
        if (path === "/Users/viewer")
            return send({ Policy: { EnableLiveTvAccess: true } });
        if (path === "/LiveTv/Info")
            return send({ IsEnabled: true, Services: [{ Tuners: ["one"] }] });
        if (path === "/LiveTv/Channels")
            return send({ Items: [1, 2, 3].map(channel) });
        if (path === "/LiveTv/Programs") return send({ Items: [] });
        const asked = /^\/Items\/(c\d)\/PlaybackInfo$/.exec(path)?.[1];
        if (asked)
            return send({
                PlaySessionId: "play",
                MediaSources: [
                    { Id: asked, RequiresOpening: true, OpenToken: asked },
                ],
            });
        if (path === "/LiveStreams/Open") {
            const id = req.postDataJSON().ItemId;
            said.push("open " + id);
            await slow;
            return send({
                MediaSource: {
                    Id: id,
                    LiveStreamId: id,
                    RequiresClosing: true,
                    MediaStreams: [],
                    DirectStreamUrl: "/Videos/movie/stream?static=true",
                },
            });
        }
        if (path === "/LiveStreams/Close") {
            said.push("close " + url.searchParams.get("liveStreamId"));
            return route.fulfill({ status: 204, headers: cors });
        }
        return route.fallback();
    });
    await signIn(page);
    await page.locator('[data-focus="libraries:broadcast"]').click();
    const open = page.locator('[data-live-channel="c1"]');
    await open.click();
    await expect.poll(() => said).toEqual(["open c1"]);
    await page.keyboard.press("PageUp");
    await page.keyboard.press("PageUp");
    await expect.poll(() => said).toEqual(["open c1", "close c1", "open c3"]);

    let opened = () => {};
    slow = new Promise<void>((done) => (opened = done));
    await page.keyboard.press("PageUp");
    await expect.poll(() => said.at(-1)).toBe("open c1");
    await page.getByRole("button", { name: "Stop and go back" }).click();
    await expect(open).toBeVisible();
    opened();
    await expect
        .poll(() => said.slice(3))
        .toEqual(["close c3", "open c1", "close c1"]);
});
