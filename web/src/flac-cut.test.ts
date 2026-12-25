/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
import { execFileSync, spawnSync } from "node:child_process";
import { mkdtempSync, readFileSync, writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { expect, it } from "vitest";
import { flacFrom } from "./flac-cut";

const run = (...args: string[]) =>
    execFileSync("ffmpeg", ["-v", "error", "-y", ...args]);
// Silence, then noise: a guess from the file's size would be far off.
it.skipIf(spawnSync("ffmpeg", ["-version"]).error)(
    "a song cut anywhere is the same sound from there to its end",
    async () => {
        const dir = mkdtempSync(join(tmpdir(), "flac-")),
            song = join(dir, "song.flac"),
            samples = (file: string) => {
                run("-i", file, "-f", "s16le", file + ".raw");
                return readFileSync(file + ".raw");
            };
        run(
            "-f",
            "lavfi",
            "-i",
            "aevalsrc='gte(t,12)*0.4*(random(0)*2-1)|0.2*sin(900*t*t)':s=44100:d=20",
            song,
        );
        const whole = samples(song),
            file = new Blob([readFileSync(song)]);
        for (const at of [0, 3.7, 12.01, 19.99]) {
            const cut = (await flacFrom(file, at))!,
                part = join(dir, `${at}.flac`);
            writeFileSync(part, new Uint8Array(await cut.file.arrayBuffer()));
            expect(at - cut.from).toBeGreaterThanOrEqual(0);
            expect(at - cut.from).toBeLessThan(0.2);
            const rest = samples(part);
            expect(
                rest.equals(whole.subarray(Math.round(cut.from * 44100) * 4)),
            ).toBe(true);
        }
        expect(await flacFrom(new Blob(["ID3 not one"]), 3)).toBeUndefined();
    },
    // Three seconds of work on an idle machine.
    20000,
);
