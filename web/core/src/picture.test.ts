/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
import { afterEach, expect, test, vi } from "vitest";
import { fetchPicture, type Account } from "./index";

const whole = [0xff, 0xd8, 1, 2, 3, 0xff, 0xd9],
    account = {
        server: { url: "https://media.example.test" },
        user: { Id: "u" },
        token: "t",
        deviceId: "d",
    } as unknown as Account;
afterEach(() => vi.unstubAllGlobals());
async function answers(...bodies: number[][]) {
    const asked: string[] = [];
    vi.stubGlobal("fetch", async (request: Request) => {
        asked.push(request.cache);
        return new Response(new Uint8Array(bodies[asked.length - 1]));
    });
    const blob = await fetchPicture(account, "Items/a/Images/Primary");
    return { asked, size: blob.size };
}
test("a picture that came half written is asked for once more, past the cache", async () => {
    for (const cut of [[], whole.slice(0, 5)])
        expect(await answers(cut, whole)).toEqual({
            asked: [expect.not.stringMatching("reload"), "reload"],
            size: whole.length,
        });
    // No loop when it stays like that.
    expect((await answers([], [], whole)).asked).toHaveLength(2);
});
test("a whole one is asked for once", async () => {
    expect((await answers(whole)).asked).toHaveLength(1);
    // A WebP says its length in its head.
    const webp = [...Buffer.from("RIFF\x06\0\0\0WEBPxx", "latin1")];
    expect((await answers(webp)).asked).toHaveLength(1);
    expect((await answers(webp.slice(0, 13), webp)).asked).toHaveLength(2);
});
