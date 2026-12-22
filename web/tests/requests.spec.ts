/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
import { expect, test } from "@playwright/test";
import { fixture, signIn } from "./fixtures";

test("request credentials stay on their server and selected seasons post as the linked viewer", async ({
    page,
}) => {
    await fixture(page);
    const user = {
        id: 8,
        username: "Viewer",
        permissions: 32,
        jellyfinUserId: "viewer",
    };
    const title = {
        mediaType: "tv",
        id: 14,
        name: "Island",
        seasons: [1, 2].map((seasonNumber) => ({
            seasonNumber,
            episodeCount: 6,
        })),
    };
    const sent: unknown[] = [];
    const violations: string[] = [];
    const origin = "https://requests.example";
    page.on("request", (request) => {
        const url = new URL(request.url()),
            headers = request.headers();
        if (url.origin !== origin) {
            if (
                headers["x-api-key"] === "example-key" ||
                headers["x-api-user"] ||
                url.href.includes("example-key")
            )
                violations.push("leaked request headers");
        } else if (request.method() !== "OPTIONS") {
            if (
                headers.authorization ||
                headers["x-emby-token"] ||
                url.href.includes("viewer-only-token")
            )
                violations.push("leaked media token");
            if (
                headers["x-api-key"] !== "example-key" ||
                headers["x-api-user"] !==
                    (url.pathname.endsWith("/user") ? undefined : "8")
            )
                violations.push("viewer mismatch");
        }
    });
    await page.route(origin + "/**", (r) => {
        const path = new URL(r.request().url()).pathname;
        if (path.endsWith("/request") && r.request().method() === "POST")
            sent.push(r.request().postDataJSON());
        return r.fulfill({
            headers: {
                "access-control-allow-origin": "*",
                "access-control-allow-methods": "GET,POST,OPTIONS",
                "access-control-allow-headers":
                    "content-type,x-api-user,x-api-key",
            },
            json: path.endsWith("/user")
                ? { results: [{ id: 1 }, user] }
                : path.endsWith("/auth/me")
                  ? user
                  : path.endsWith("/tv/14")
                    ? title
                    : path.endsWith("/request")
                      ? { id: 22 }
                      : { results: [title] },
        });
    });
    await signIn(page);
    await page.locator('[data-root="settings"]:visible').first().click();
    await page.getByRole("button", { name: /Requests \(Seerr\)/ }).click();
    const dialog = page.locator("dialog[open]");
    await dialog.getByLabel("Seerr address").fill(origin);
    await dialog.getByLabel("Sign in with").selectOption("API_KEY");
    await dialog.locator("[name=secret]").fill("example-key");
    await dialog.getByRole("button", { name: "Connect", exact: true }).click();
    await dialog.getByText("Island").click();
    await dialog.getByText(/Season 2/).click();
    await dialog.getByRole("button", { name: "Request", exact: true }).click();
    await expect(dialog.getByText(/Request sent/)).toBeVisible();
    expect(sent).toEqual([{ mediaType: "tv", mediaId: 14, seasons: [2] }]);
    await page.reload();
    await expect(
        page.getByRole("button", { name: /Requests \(Seerr\).*Viewer/ }),
    ).toBeVisible();
    expect(violations).toEqual([]);
});
