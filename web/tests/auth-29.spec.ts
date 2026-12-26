/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
import { expect, test } from "@playwright/test";

// AUTH-29: away from home nobody connects without encryption unless they say so.
test("an address that only answers without encryption is asked about first", async ({
    page,
}) => {
    await page.route("https://media.example.test/**", (r) => r.abort());
    await page.route("http://media.example.test/**", (r) => {
        const headers = {
            "access-control-allow-origin": "*",
            "access-control-allow-headers": "*",
        };
        if (r.request().method() === "OPTIONS")
            return r.fulfill({ status: 204, headers });
        return r.request().url().endsWith("/System/Info/Public")
            ? r.fulfill({
                  headers,
                  json: {
                      Id: "server-1",
                      ServerName: "Away",
                      ProductName: "Jellyfin Server",
                      Version: "10.11.0",
                  },
              })
            : r.fulfill({ status: 404, headers });
    });
    const saved = () =>
        page.evaluate(
            () => localStorage.getItem("pictureshow.accounts.v1") ?? "",
        );
    await page.goto("/");
    const address = page.locator("input").first();
    await address.fill("media.example.test");
    await address.press("Enter");
    const asked = page.getByRole("dialog", {
        name: "Connect without encryption?",
    });
    await expect(asked).toContainText(
        "media.example.test doesn't offer a secure connection.",
    );
    await expect(asked.getByRole("button", { name: "Cancel" })).toBeFocused();
    expect(await saved()).not.toContain("http://media.example.test");
    await page.keyboard.press("Enter");
    await expect(asked).toHaveCount(0);
    expect(await saved()).not.toContain("http://media.example.test");

    await address.press("Enter");
    await asked.getByRole("button", { name: "Connect" }).click();
    await expect(page.locator("main")).toContainText("Away");
    expect(await saved()).toContain("http://media.example.test");
});
