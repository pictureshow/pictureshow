/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
import type { Page } from "@playwright/test";
import { createReadStream, readFileSync, statSync } from "node:fs";
import { createServer } from "node:http";
import { join } from "node:path";
import { tmpdir } from "node:os";
import type { Socket } from "node:net";

const media = join(tmpdir(), "pictureshow-web-media");

/**
 * The fixture's film from a real server that can go away mid-film: an answer made by the browser's own test hooks always
 * arrives whole. It sends little more than what is being watched, so that a loss is felt.
 */
export async function cutServer(page: Page) {
    const sockets = new Set<Socket>(),
        asked: string[] = [];
    let state = "up" as "up" | "gone" | "silent",
        slowMs = 0;
    const server = createServer(async (req, res) => {
        const file = new URL(req.url!, "http://x").pathname.split("/").pop()!,
            name = file === "stream" ? "movie.mp4" : file,
            path = join(media, name);
        asked.push(name);
        const silent = () => state === "silent";
        if (silent()) return;
        const headers: Record<string, string | number> = {
            "access-control-allow-origin": "*",
            "accept-ranges": "bytes",
            "content-type": name.endsWith(".m3u8")
                ? "application/vnd.apple.mpegurl"
                : name.endsWith(".ts")
                  ? "video/mp2t"
                  : "video/mp4",
        };
        if (!name.endsWith(".mp4")) {
            const body = readFileSync(path);
            // The list is short, the pieces come one by one.
            if (name.endsWith(".ts"))
                await new Promise((done) => setTimeout(done, 1200));
            if (state !== "up") return;
            return res.writeHead(200, headers).end(body);
        }
        const size = statSync(path).size,
            range = /bytes=(\d+)-(\d*)/.exec(req.headers.range ?? ""),
            from = range ? +range[1] : 0,
            to = range?.[2] ? Math.min(+range[2], size - 1) : size - 1;
        // The beginning comes at once; for any other place the server takes its time to answer.
        if (from > 0 && slowMs)
            await new Promise((done) => setTimeout(done, slowMs));
        if (res.destroyed) return;
        res.writeHead(range ? 206 : 200, {
            ...headers,
            "content-length": to - from + 1,
            ...(range && { "content-range": `bytes ${from}-${to}/${size}` }),
        });
        let sent = 0;
        const began = Date.now(),
            perSecond = (size / 40) * 1.6;
        const stream = createReadStream(path, {
            start: from,
            end: to,
            highWaterMark: 16384,
        });
        res.on("close", () => stream.destroy());
        try {
            for await (const part of stream) {
                while (
                    silent() ||
                    sent > size / 10 + ((Date.now() - began) / 1000) * perSecond
                ) {
                    if (res.destroyed) return;
                    await new Promise((done) => setTimeout(done, 50));
                }
                if (res.destroyed) return;
                res.write(part);
                sent += part.length;
            }
            res.end();
        } catch {}
    });
    server.on("connection", (socket) => {
        if (state === "gone") return void socket.destroy();
        sockets.add(socket);
        socket.on("close", () => sockets.delete(socket));
        socket.on("error", () => {});
    });
    await new Promise<void>((done) => server.listen(0, "127.0.0.1", done));
    const address = `http://127.0.0.1:${(server.address() as { port: number }).port}`;
    // Only what the player opens itself: hls.js asks through fetch, which the hooks answer.
    await page.addInitScript((address) => {
        const own = Object.getOwnPropertyDescriptor(
            HTMLMediaElement.prototype,
            "src",
        )!;
        Object.defineProperty(HTMLMediaElement.prototype, "src", {
            ...own,
            set(value: string) {
                own.set!.call(
                    this,
                    value.replace("https://jellyfin.example", address),
                );
            },
        });
    }, address);
    // The rest of the server goes with it.
    await page.route("https://jellyfin.example/**", async (route) => {
        if (state === "gone") return route.abort("connectionrefused");
        if (state === "silent") {
            await new Promise((done) => setTimeout(done, 60_000));
            return route.abort().catch(() => {});
        }
        return route.fallback();
    });
    return {
        asked,
        lose(how: "gone" | "silent" = "gone") {
            state = how;
            if (how === "gone") for (const socket of sockets) socket.destroy();
        },
        back() {
            state = "up";
            // What hung before is dead; only a new request is answered.
            for (const socket of sockets) socket.destroy();
        },
        /** How long a request for any place but the beginning goes without an answer. */
        slow(ms: number) {
            slowMs = ms;
        },
        close() {
            for (const socket of sockets) socket.destroy();
            server.close();
        },
    };
}
