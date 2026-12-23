/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
import { test, expect } from "@playwright/test";
import { fixture, signIn } from "./fixtures";
test("DVR reviews provider options, edits a refreshed rule, confirms cancellation and deletes a recording separately", async ({
    page,
}) => {
    await fixture(page);
    const live = {
        Id: "broadcast",
        Name: "Live TV",
        Type: "CollectionFolder",
        CollectionType: "livetv",
    };
    const channel = { Id: "c", Name: "Channel One", ChannelNumber: "1" };
    const now = Date.now();
    const program = {
        Id: "p",
        Name: "Sunday matinée",
        ChannelId: "c",
        ChannelName: "Channel One",
        IsSeries: true,
        StartDate: new Date(now - 60000).toISOString(),
        EndDate: new Date(now + 1800000).toISOString(),
    };
    const recording = {
        Id: "recorded",
        Type: "Movie",
        Name: "Last week's matinée",
        RunTimeTicks: 40e7,
        UserData: { PlaybackPositionTicks: 10e7 },
        CanDelete: true,
        Status: "Completed",
    };
    let rule: Record<string, unknown> | undefined,
        recorded = true;
    const writes: string[] = [];
    await page.route("https://jellyfin.example/**", async (route) => {
        const req = route.request(),
            u = new URL(req.url()),
            path = u.pathname,
            method = req.method();
        const send = (body: unknown, code = 200) =>
            route.fulfill({
                status: code,
                contentType: "application/json",
                headers: { "access-control-allow-origin": "*" },
                body: JSON.stringify(body),
            });
        if (method === "OPTIONS") return route.fallback();
        if (path === "/UserViews") return send({ Items: [live] });
        if (path === "/Items/broadcast") return send(live);
        if (path === "/Items" && u.searchParams.get("ids") === "broadcast")
            return send({ Items: [live] });
        if (path === "/Users/viewer")
            return send({
                Policy: {
                    EnableLiveTvAccess: true,
                    EnableLiveTvManagement: true,
                    EnableContentDeletion: true,
                },
            });
        if (path === "/LiveTv/Info")
            return send({
                IsEnabled: true,
                Services: [{ Tuners: ["receiver"] }],
                EnabledUsers: ["viewer"],
            });
        if (path === "/LiveTv/Channels") return send({ Items: [channel] });
        if (path === "/LiveTv/Channels/c") return send(channel);
        if (path === "/LiveTv/Programs") return send({ Items: [program] });
        if (path === "/LiveTv/Programs/p") return send(program);
        if (path === "/LiveTv/Timers/Defaults")
            return send({
                Priority: 1,
                PrePaddingSeconds: 0,
                PostPaddingSeconds: 35,
                RecordNewOnly: true,
                ProviderExtension: { rev: 1 },
            });
        if (path === "/LiveTv/Timers") return send({ Items: [] });
        if (path === "/LiveTv/SeriesTimers" && method === "POST") {
            writes.push(method + " " + path);
            rule = { ...req.postDataJSON(), Id: "rule", Status: "New" };
            return send({});
        }
        if (path === "/LiveTv/SeriesTimers")
            return send({ Items: rule ? [rule] : [] });
        if (path === "/LiveTv/SeriesTimers/rule") {
            if (method === "POST") {
                writes.push(method + " " + path);
                rule = req.postDataJSON();
            }
            if (method === "DELETE") {
                writes.push(method + " " + path);
                rule = undefined;
            }
            return send(rule ?? {});
        }
        if (path === "/LiveTv/Recordings")
            return send({ Items: recorded ? [recording] : [] });
        if (path === "/Items" && u.searchParams.get("ids") === "recorded")
            return send({ Items: [recording] });
        if (path === "/Items/recorded" && method === "DELETE") {
            writes.push(method + " " + path);
            recorded = false;
            return send({});
        }
        if (
            path === "/LiveTv/Recordings/recorded" ||
            path === "/Items/recorded"
        )
            return send(recording, recorded ? 200 : 404);
        return route.fallback();
    });
    await signIn(page);
    await page.locator('[data-focus="libraries:broadcast"]').click();
    await page.getByRole("button", { name: /Sunday matinée/ }).click();
    await page
        .getByRole("button", { name: "Record series", exact: true })
        .click();
    await page.getByLabel("Start early (seconds)").fill("15");
    expect(writes).toEqual([]);
    await page
        .getByRole("button", { name: "Confirm series recording" })
        .click();
    await expect(
        page.getByText("Recording scheduled.", { exact: true }),
    ).toBeVisible();
    await page.getByRole("button", { name: "Schedules", exact: true }).click();
    await page.getByRole("button", { name: "Edit recording options" }).click();
    const save = page.getByRole("button", { name: "Save recording options" });
    await expect(save).toBeDisabled();
    await expect(
        page.getByText("Applies these options to this series rule."),
    ).toBeVisible();
    await page.getByLabel("Recording priority").fill("7");
    await expect(save).toBeEnabled();
    rule!.ProviderExtension = { rev: 2 };
    await page.getByRole("button", { name: "Save recording options" }).click();
    await expect(
        page.getByText("Recording options saved.", { exact: true }),
    ).toBeVisible();
    expect(rule).toMatchObject({
        Priority: 7,
        PrePaddingSeconds: 15,
        PostPaddingSeconds: 35,
        ProviderExtension: { rev: 2 },
    });
    await page
        .getByRole("button", { name: "Cancel series", exact: true })
        .click();
    await expect(
        page
            .getByRole("dialog")
            .getByRole("button", { name: "Cancel", exact: true }),
    ).toBeFocused();
    await page.getByRole("button", { name: "Confirm cancellation" }).click();
    await expect(
        page.getByText("Schedule cancelled.", { exact: true }),
    ).toBeVisible();
    await page.getByRole("button", { name: "Recordings", exact: true }).click();
    const deletes = page.getByRole("button", {
        name: "Delete recorded file",
        exact: true,
    });
    // A half-watched recording goes on where it was left, not at its end: from the library, then from the menu's Live TV.
    for (const entrance of ["library", "menu"]) {
        if (entrance === "menu") {
            await page
                .getByRole("navigation", { name: "Main navigation" })
                .getByRole("button", { name: "Live TV", exact: true })
                .click();
            await page
                .getByRole("button", { name: "Recordings", exact: true })
                .click();
        }
        const opening = page.waitForRequest(
            (r) =>
                r.url().endsWith("/Items/recorded/PlaybackInfo") &&
                r.method() === "POST",
        );
        await page
            .getByRole("button", { name: /^Last week's matinée/ })
            .click();
        expect((await opening).postDataJSON().StartTimeTicks, entrance).toBe(
            10e7,
        );
        await page.mouse.move(300, 300);
        await page.mouse.move(320, 320);
        await page.getByRole("button", { name: "Stop and go back" }).click();
        await page
            .getByRole("button", { name: "Recordings", exact: true })
            .click();
    }
    await deletes.click();
    await expect(
        page
            .getByRole("dialog")
            .getByRole("button", { name: "Cancel", exact: true }),
    ).toBeFocused();
    expect(recorded).toBe(true);
    await page
        .getByRole("button", { name: "Confirm file deletion", exact: true })
        .click();
    await expect(
        page.getByText("Recording deleted.", { exact: true }),
    ).toBeVisible();
    expect(writes).toEqual([
        "POST /LiveTv/SeriesTimers",
        "POST /LiveTv/SeriesTimers/rule",
        "DELETE /LiveTv/SeriesTimers/rule",
        "DELETE /Items/recorded",
    ]);
});
