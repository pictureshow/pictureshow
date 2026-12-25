/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
// A song's file as it comes in: what is there can sound while the rest is on its way (MUS-07).
import { ClientError, fetchMedia, type Account } from "@pictureshow/core";
import { unanswered } from "../core/src/playback-start";

/** No word from the server for so long, and the line counts as lost. How long the whole file takes doesn't matter. */
const SILENCE_MS = 30_000,
    TRIES = 5,
    /** Between two tries, longer each time. */
    PAUSES_MS = [1500, 3000, 6000];
const lost = (err: unknown) =>
    !(err instanceof ClientError) ||
    unanswered(err.kind === "NETWORK", err.status ?? null);

/**
 * Reads the whole file; `arrived` hears of every piece. A line that breaks, or a proxy that finds no server behind it, is
 * asked again from where it stood: for as long as there is sound to play (`plays`), and a few times after that.
 */
export async function readSong(
    account: Account,
    path: string,
    signal: AbortSignal,
    arrived?: (pieces: BlobPart[], bytes: number, of: number) => void,
    most = Infinity,
    plays?: () => boolean,
): Promise<Blob | undefined> {
    let pieces: BlobPart[] = [],
        bytes = 0,
        of = 0,
        type = "",
        /** The furthest it ever came: from a server that begins again each time, only more than that is progress. */
        furthest = 0,
        pauses = 0,
        misses = 0;
    for (;;) {
        let again = false;
        const quiet = new AbortController(),
            hush = () => quiet.abort();
        let timer = setTimeout(hush, SILENCE_MS);
        try {
            const response = await fetchMedia(account, path, {
                patient: true,
                signal: AbortSignal.any([signal, quiet.signal]),
                ...(bytes && { headers: { Range: `bytes=${bytes}-` } }),
            });
            if (response.status !== 206) {
                again = bytes > 0;
                pieces = [];
                bytes = 0;
                of = Number(response.headers.get("content-length"));
                type = response.headers.get("content-type") ?? "";
            }
            if (of > most) {
                quiet.abort();
                return;
            }
            const reader = response.body!.getReader();
            for (;;) {
                const { done, value } = await reader.read();
                clearTimeout(timer);
                if (done && of && bytes < of) throw new Error("Cut short.");
                if (done) return new Blob(pieces, { type });
                timer = setTimeout(hush, SILENCE_MS);
                pieces.push(value);
                bytes += value.length;
                if (bytes > furthest) {
                    furthest = bytes;
                    pauses = misses = 0;
                }
                arrived?.(pieces, bytes, of);
            }
        } catch (err) {
            if (signal.aborted) throw err;
            // It broke after the last of it.
            if (of && bytes >= of) return new Blob(pieces, { type });
            if (!lost(err)) throw err;
            if (again || !plays?.()) misses++;
            if (!furthest || misses >= TRIES)
                throw new ClientError(
                    "NETWORK",
                    "The song could not be loaded.",
                );
            const pause = PAUSES_MS[Math.min(pauses++, PAUSES_MS.length - 1)];
            await new Promise((done) => setTimeout(done, pause));
            if (signal.aborted) throw err;
        } finally {
            clearTimeout(timer);
        }
    }
}

/**
 * The second up to which a buffer made from the beginning of a file can be trusted. Some browsers make it as long as the
 * whole song and leave the rest silent, and the last frames are cut short.
 */
export function soundUntil(buffer: AudioBuffer) {
    const sound = buffer.getChannelData(0);
    let last = sound.length;
    while (last && !sound[last - 1]) last--;
    return last / buffer.sampleRate - 0.25;
}
