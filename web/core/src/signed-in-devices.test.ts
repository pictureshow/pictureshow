/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
import { createHash } from "node:crypto";
import { expect, it } from "vitest";
import { ClientError, type Jellyfin } from "./index";
import { sha256Hex } from "./sha256";
import {
    cleanName,
    downloadsDevice,
    removeDevice,
    withDownloads,
    type SignedInDevice,
} from "./signed-in-devices";

const device = (id: string, name: string, day = 1): SignedInDevice => ({
    id,
    name,
    app: "Pictureshow",
    user: "sam",
    userId: "aa1",
    lastHere: `2026-12-${day}T10:00:00Z`,
});

it("hashes as everybody else does", () => {
    for (const text of [
        "",
        "abc",
        "phone\0s\0aa1",
        "é".repeat(55),
        "x".repeat(200),
    ])
        expect(sha256Hex(text)).toBe(
            createHash("sha256").update(text).digest("hex"),
        );
});

// AUTH-24: a key left behind would let whoever was removed go on fetching films; one of a namesake is not theirs to lose.
it("a device and its downloads are one", () => {
    const key = downloadsDevice("phone", "s", "aa1"),
        list = withDownloads(
            [
                device(key, "iPhone", 24),
                device("pixel", "Pixel 9", 22),
                device("old", "iPhone", 21),
                device("phone", "iPhone", 20),
                device("pictureshow-dl-1", "Pixel 9", 19),
                device("pictureshow-dl-2", "TV", 18),
                device("tv", "TV", 17),
                device("other-tv", "TV", 16),
            ],
            "s",
        );
    expect(list.map((d) => d.id)).toEqual([
        "phone",
        "pixel",
        "old",
        "pictureshow-dl-1",
        "pictureshow-dl-2",
        "tv",
        "other-tv",
    ]);
    expect(list[0].lastHere).toBe("2026-12-24T10:00:00Z");
});

function server(answer: (method: string, id: string) => number) {
    const asked: string[] = [];
    return {
        asked,
        server: { id: "s" },
        request: async (path: string, _body: unknown, method = "GET") => {
            const url = new URL(path, "http://s"),
                id = url.searchParams.get("id") ?? "",
                status = answer(method, id);
            asked.push(`${method} ${url.pathname} ${id}`);
            if (status >= 400)
                throw new ClientError("SERVER", "", undefined, status);
        },
    };
}
it("removing a device removes its downloads' sign-ins too", async () => {
    const s = server(() => 204),
        downloads = downloadsDevice("3", "s", "aa1");
    await removeDevice(s as unknown as Jellyfin, device("3", "Phone"));
    expect(s.asked).toEqual([
        "DELETE /Devices " + downloads,
        "DELETE /Devices 3",
    ]);
    s.asked.length = 0;
    await removeDevice(s as unknown as Jellyfin, device(downloads, "Phone"));
    expect(s.asked).toEqual(["DELETE /Devices " + downloads]);
});
// Most have no sign-in of their own for downloads. Jellyfin 12 answers 400 for one that isn't there, as a proxy may for any.
it("removing holds only when it is gone", async () => {
    const remove = (there: string[]) =>
        removeDevice(
            server((method, id) =>
                method !== "DELETE"
                    ? there.includes(id)
                        ? 200
                        : 404
                    : id === "3" && !there.length
                      ? 204
                      : 400,
            ) as unknown as Jellyfin,
            device("3", "Phone"),
        );
    await expect(remove([])).resolves.toBeUndefined();
    await expect(remove(["3"])).rejects.toBeInstanceOf(ClientError);
});

// A name goes into a question, where line breaks and marks that turn the writing around could say something else.
it("a name is one line", () => {
    expect(cleanName("Pixel\n9 \u202Eis yours")).toBe("Pixel9 is yours");
    expect(cleanName(" \u200B")).toBe("");
});
