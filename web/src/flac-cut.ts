/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
// A long FLAC is played from its file by the browser, and a jump in it is a guess from its size where it has no table
// of places: the clock says one second and another is heard, so the end is cut off or comes late. FLAC is a row of
// frames that each say which sample they begin with, so a jump plays a file that begins with the right one instead.

/** CRC-8 (x^8 + x^2 + x + 1), which closes the header of a frame. */
function crc8(bytes: Uint8Array, from: number, to: number) {
    let crc = 0;
    for (let i = from; i < to; i++) {
        crc ^= bytes[i];
        for (let bit = 0; bit < 8; bit++)
            crc = ((crc << 1) ^ (crc & 0x80 ? 7 : 0)) & 0xff;
    }
    return crc;
}
type Stream = {
    /** Where the frames begin in the file. */
    start: number;
    info: Uint8Array;
    rate: number;
    channels: number;
    blockSize: number;
    maxFrame: number;
    samples: number;
};
async function bytesOf(file: Blob, from: number, length: number) {
    return new Uint8Array(await file.slice(from, from + length).arrayBuffer());
}
async function readStream(file: Blob): Promise<Stream | undefined> {
    const mark = await bytesOf(file, 0, 4);
    if (String.fromCharCode(...mark) !== "fLaC") return;
    let at = 4,
        info: Uint8Array | undefined;
    for (let blocks = 0; blocks < 200; blocks++) {
        const head = await bytesOf(file, at, 4);
        if (head.length < 4) return;
        const length = (head[1] << 16) | (head[2] << 8) | head[3];
        if ((head[0] & 0x7f) === 0) info = await bytesOf(file, at + 4, length);
        at += 4 + length;
        if (head[0] & 0x80) break;
    }
    if (!info || info.length < 34) return;
    const stream = {
        start: at,
        info,
        blockSize: (info[2] << 8) | info[3],
        maxFrame: (info[7] << 16) | (info[8] << 8) | info[9],
        rate: (info[10] << 12) | (info[11] << 4) | (info[12] >> 4),
        channels: ((info[12] >> 1) & 7) + 1,
        samples:
            (info[13] & 15) * 2 ** 32 +
            (((info[14] << 24) |
                (info[15] << 16) |
                (info[16] << 8) |
                info[17]) >>>
                0),
    };
    return stream.rate && stream.samples ? stream : undefined;
}
/** The first sample of the frame whose header stands at `i`; undefined when none does. */
function frameAt(b: Uint8Array, i: number, stream: Stream) {
    if (b[i] !== 0xff || (b[i + 1] & 0xfe) !== 0xf8) return;
    const size = b[i + 2] >> 4,
        rate = b[i + 2] & 15,
        channel = b[i + 3] >> 4;
    if (
        !size ||
        rate === 15 ||
        channel > 10 ||
        (channel < 8 ? channel + 1 : 2) !== stream.channels ||
        ((b[i + 3] >> 1) & 7) === 3 ||
        b[i + 3] & 1
    )
        return;
    // The number is written as UTF-8 writes a character.
    let at = i + 4,
        number = b[at++],
        more = 0;
    if (number >= 0x80) {
        while (more < 7 && number & (0x80 >> more)) more++;
        if (more < 2) return;
        number = more >= 7 ? 0 : number & (0x7f >> more);
        for (more--; more > 0; more--) {
            if ((b[at] & 0xc0) !== 0x80) return;
            number = number * 64 + (b[at++] & 0x3f);
        }
    }
    at += size === 6 ? 1 : size === 7 ? 2 : 0;
    at += rate === 12 ? 1 : rate > 12 ? 2 : 0;
    if (at >= b.length || crc8(b, i, at) !== b[at]) return;
    const sample = b[i + 1] & 1 ? number : number * stream.blockSize;
    return sample < stream.samples ? sample : undefined;
}
/**
 * The same song from `seconds` on, as a FLAC of its own, and the second it really begins with. Undefined for anything
 * that isn't a FLAC this can read.
 */
export async function flacFrom(
    file: Blob,
    seconds: number,
): Promise<{ file: Blob; from: number } | undefined> {
    const stream = await readStream(file);
    if (!stream) return;
    const wanted = Math.min(
            Math.max(0, Math.floor(seconds * stream.rate)),
            stream.samples - 1,
        ),
        // A frame and the header after it.
        reach = (stream.maxFrame || 65_536) + 32;
    /** The first frame that begins at or after `from`. */
    const next = async (from: number) => {
        const bytes = await bytesOf(file, from, reach);
        for (let i = 0; i < bytes.length - 6; i++) {
            const sample = frameAt(bytes, i, stream);
            if (sample !== undefined) return { at: from + i, sample };
        }
    };
    let low = await next(stream.start),
        high = file.size;
    if (!low || low.at !== stream.start) return;
    while (high > low.at + 1) {
        const middle = Math.floor((low.at + 1 + high) / 2),
            frame = await next(middle);
        if (frame && frame.sample <= wanted && frame.at > low.at) low = frame;
        else high = middle;
    }
    const info = stream.info.slice(0, 34),
        left = stream.samples - low.sample;
    info[13] = (info[13] & 0xf0) | Math.floor(left / 2 ** 32);
    new DataView(info.buffer).setUint32(14, left >>> 0);
    // The sum of the whole song's sound, which this no longer is; none means it isn't checked.
    info.fill(0, 18);
    return {
        file: new Blob(
            [
                new Uint8Array([0x66, 0x4c, 0x61, 0x43, 0x80, 0, 0, 34]),
                info,
                file.slice(low.at),
            ],
            { type: "audio/flac" },
        ),
        from: low.sample / stream.rate,
    };
}
