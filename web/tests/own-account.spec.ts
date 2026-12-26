/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
import { expect, test } from "@playwright/test";
import { fixture, openSettings, signIn, signedInAs } from "./fixtures";

// AUTH-30: a wrong current password changes nothing, is said as such, and nobody is signed out for it.
test("a password is changed only with the current one", async ({ page }) => {
    await fixture(page);
    await page.route("https://jellyfin.example/Users/viewer", (r) =>
        r.request().method() === "GET"
            ? r.fulfill({
                  headers: { "access-control-allow-origin": "*" },
                  json: {
                      Id: "viewer",
                      Name: "Viewer",
                      HasPassword: true,
                      Policy: { EnableUserPreferenceAccess: true },
                      Configuration: {},
                  },
              })
            : r.fallback(),
    );
    let password = "the old one";
    const asked: unknown[] = [];
    await page.route("https://jellyfin.example/Users/Password", (r) => {
        if (r.request().method() === "OPTIONS") return r.fallback();
        const body = r.request().postDataJSON();
        asked.push(body);
        const right = body.CurrentPw === password;
        if (right) password = body.NewPw;
        return r.fulfill({
            status: right ? 204 : 403,
            headers: { "access-control-allow-origin": "*" },
        });
    });
    await signIn(page);
    await openSettings(page, "Account");
    await page.getByRole("button", { name: "Change password" }).click();
    const sheet = page.getByRole("dialog", { name: "Change password" }),
        current = sheet.getByLabel("Current password"),
        next = sheet.getByLabel("New password", { exact: true }),
        again = sheet.getByLabel("New password again"),
        change = sheet.getByRole("button", { name: "Change password" });
    await current.fill("a guess");
    await next.fill("the new one");
    await again.fill("the new two");
    await change.click();
    await expect(sheet.getByRole("alert")).toHaveText(
        "The new passwords aren't the same.",
    );
    expect(asked).toEqual([]);

    await again.fill("the new one");
    await change.click();
    await expect(sheet.getByRole("alert")).toHaveText(
        "That isn't your current password.",
    );
    expect(password).toBe("the old one");
    await expect(page.locator(signedInAs)).toBeAttached();

    await current.fill("the old one");
    await change.click();
    await expect(sheet).toHaveCount(0);
    await expect(page.getByRole("status")).toContainText([
        "Password changed",
    ]);
    expect(password).toBe("the new one");
    expect(
        await page.evaluate(() => JSON.stringify({ ...localStorage })),
    ).not.toContain("the new one");
});
