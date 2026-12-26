/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
import { expect, test, type BrowserContext, type Page } from "@playwright/test";

// AUTH-25: in another network another machine can have the saved address; it must not get the viewer's sign-in.
test("a sign-in for a plain http address stays here when another server answers there", async ({
    page,
}) => {
    const home = "http://192.0.2.7:8096",
        headers = {
            "access-control-allow-origin": "*",
            "access-control-allow-headers": "*",
        },
        server = {
            id: "server-1",
            name: "Home",
            url: home,
            version: "10.11.0",
        };
    let answers = server.id,
        asked = 0,
        given = 0;
    await page.routeWebSocket(/192\.0\.2\.7/, () => void given++);
    await page.route(home + "/**", (route) => {
        const request = route.request();
        if (request.method() === "OPTIONS")
            return route.fulfill({ status: 204, headers });
        if (!request.url().endsWith("/System/Info/Public")) {
            if (request.headers().authorization?.includes("Token=")) given++;
            return route.fulfill({ headers, json: { Items: [] } });
        }
        asked++;
        expect(request.headers().authorization ?? "").not.toContain("Token=");
        return route.fulfill({
            headers,
            json: {
                Id: answers,
                ServerName: "Home",
                ProductName: "Jellyfin Server",
                Version: server.version,
            },
        });
    });
    await page.addInitScript((server) => {
        if (localStorage.getItem("pictureshow.accounts.v1")) return;
        localStorage.setItem(
            "pictureshow.accounts.v1",
            JSON.stringify({
                version: 1,
                accounts: [
                    {
                        server,
                        user: { Id: "viewer", Name: "Sam" },
                        accessToken: "secret",
                        deviceId: "device",
                    },
                ],
                servers: [server],
                current: `${server.id}:viewer`,
            }),
        );
    }, server);
    await page.goto("/");
    await expect.poll(() => given).toBeGreaterThan(2);
    await page.waitForLoadState("networkidle");
    // Everyone who waits shares the one question.
    expect(asked).toBe(1);

    answers = "somebody-else";
    await page.evaluate(() => dispatchEvent(new Event("online")));
    given = 0;
    await page.locator('[data-root="libraries"]:visible').first().click();
    await expect.poll(() => asked).toBeGreaterThan(1);
    await page.reload();
    await expect(page.getByRole("alert").first()).toContainText(
        "Another server is using your server's address on this network.",
    );
    expect(given).toBe(0);
    expect(
        await page.evaluate(() =>
            localStorage.getItem("pictureshow.accounts.v1"),
        ),
    ).toContain("secret");

    // Set up anew, it is a server like any other new one.
    await page.getByRole("button", { name: "Add this server" }).click();
    await expect(page.locator("main")).toContainText("Sign in");
    expect(given).toBe(0);
});

const home = "http://192.0.2.7:8096",
    server = { id: "server-1", name: "Home", url: home, version: "10.11.0" },
    sam = { Id: "viewer", Name: "Sam" };
/** A server at the plain address; `answers` says which, `asked` keeps what it was sent. */
async function machine(page: Page | BrowserContext) {
    const it = { answers: server.id, asked: [] as string[] },
        headers = {
            "access-control-allow-origin": "*",
            "access-control-allow-headers": "*",
        };
    await page.route(home + "/**", (route) => {
        const request = route.request(),
            path = new URL(request.url()).pathname;
        if (request.method() === "OPTIONS")
            return route.fulfill({ status: 204, headers });
        if (path === "/System/Info/Public")
            return route.fulfill({
                headers,
                json: {
                    Id: it.answers,
                    ServerName: "Home",
                    ProductName: "Jellyfin Server",
                    Version: server.version,
                },
            });
        it.asked.push(path + " " + (request.headers().authorization ?? ""));
        return route.fulfill({
            headers,
            json:
                path === "/QuickConnect/Enabled"
                    ? true
                    : path === "/QuickConnect/Initiate"
                      ? { Code: "123456", Secret: "quick" }
                      : path === "/QuickConnect/Connect"
                        ? { Authenticated: false }
                        : path === "/Users/AuthenticateByName"
                          ? {
                                User: sam,
                                AccessToken: "new",
                                ServerId: it.answers,
                            }
                          : { Items: [] },
        });
    });
    return it;
}
const save = (saved: object) =>
    localStorage.getItem("pictureshow.accounts.v1") ??
    localStorage.setItem("pictureshow.accounts.v1", JSON.stringify(saved));

// A password a browser fills in looks like one somebody typed.
test("from a saved card, a password and Quick Connect's secret go only to that card's server", async ({
    page,
}) => {
    const it = await machine(page);
    await page.addInitScript(save, {
        version: 1,
        accounts: [],
        left: [{ server, user: sam }],
        servers: [server],
    });
    await page.goto("/");
    await page.getByRole("button", { name: /Sam/ }).first().click();
    await page.getByText("123456").first().waitFor();
    await page
        .getByRole("button", { name: "Use a password", exact: true })
        .click();
    const password = page.locator("#password");
    await password.fill("secret");
    it.answers = "somebody-else";
    it.asked.length = 0;
    await page.evaluate(() => dispatchEvent(new Event("online")));
    await password.press("Enter");
    await expect(page.getByRole("alert").first()).toContainText(
        "Another server is using your server's address on this network.",
    );
    await expect(password).toHaveValue("");
    await expect(
        page.getByRole("button", { name: "Add this server" }),
    ).toBeVisible();
    // The code page again: the kept secret stays here too.
    await page.reload();
    await page.getByRole("button", { name: /Sam/ }).first().click();
    await expect(page.getByRole("alert").first()).toContainText(
        "Another server is using",
    );
    // Somebody's picture is public; the server is asked for it without a word about them.
    expect(it.asked.filter((x) => !x.includes("/Images/"))).toEqual([]);
});

test("a second tab follows a sign-out, and never brings a sign-in back or loses a new one", async ({
    context,
}) => {
    const it = await machine(context);
    const person = (id: string, accessToken: string) => ({
        server,
        user: { Id: id, Name: id },
        accessToken,
        deviceId: "device-" + id,
    });
    await context.addInitScript(save, {
        version: 1,
        accounts: [person("Sam", "sams-old"), person("Ida", "idas")],
        servers: [server],
        current: "server-1:Sam",
    });
    const a = await context.newPage(),
        b = await context.newPage(),
        saved = () =>
            a.evaluate(
                () => localStorage.getItem("pictureshow.accounts.v1") ?? "",
            ),
        write = (from: string, to: string) =>
            a.evaluate(
                ([from, to]) =>
                    localStorage.setItem(
                        "pictureshow.accounts.v1",
                        localStorage
                            .getItem("pictureshow.accounts.v1")!
                            .replace(from, to),
                    ),
                [from, to],
            );
    for (const page of [a, b]) {
        await page.goto("/");
        await expect(page.locator(".rail-account")).toHaveAttribute(
            "title",
            /^Sam/,
        );
    }
    it.asked.length = 0;
    // Signed out and in again in one tab: the other goes on with the new sign-in.
    await write("sams-old", "sams-new");
    await expect
        .poll(() => it.asked.some((x) => x.includes("sams-new")))
        .toBe(true);
    await a.locator('[data-focus="rail-account"]').click();
    await a.locator('[data-focus="accounts:sign-out"]').click();
    await expect(b.getByText("Who's watching?")).toBeVisible();
    await b.getByRole("button", { name: /Ida/ }).first().click();
    await expect(b.locator(".rail-account")).toHaveAttribute("title", /^Ida/);
    expect(await saved()).not.toContain("sams-");
    expect(await saved()).toContain("idas");
});
