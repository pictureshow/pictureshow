/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
// The browser has its own only where the page came over https; many a Pictureshow at home comes over http.
const fraction = (x: number) => ((x - Math.floor(x)) * 2 ** 32) >>> 0,
    primes = (() => {
        const found: number[] = [];
        for (let n = 2; found.length < 64; n++)
            if (found.every((p) => n % p)) found.push(n);
        return found;
    })(),
    K = primes.map((p) => fraction(Math.cbrt(p))),
    START = primes.slice(0, 8).map((p) => fraction(Math.sqrt(p))),
    turn = (x: number, n: number) => (x >>> n) | (x << (32 - n));

export function sha256Hex(text: string) {
    const bytes = new TextEncoder().encode(text),
        padded = new Uint8Array(((bytes.length + 72) >> 6) << 6),
        view = new DataView(padded.buffer),
        w = new Int32Array(64),
        h = Int32Array.from(START);
    padded.set(bytes);
    padded[bytes.length] = 0x80;
    view.setUint32(padded.length - 4, bytes.length * 8);
    for (let at = 0; at < padded.length; at += 64) {
        for (let i = 0; i < 16; i++) w[i] = view.getInt32(at + i * 4);
        for (let i = 16; i < 64; i++) {
            const a = w[i - 15],
                b = w[i - 2];
            w[i] =
                w[i - 16] +
                w[i - 7] +
                (turn(a, 7) ^ turn(a, 18) ^ (a >>> 3)) +
                (turn(b, 17) ^ turn(b, 19) ^ (b >>> 10));
        }
        const v = Int32Array.from(h);
        for (let i = 0; i < 64; i++) {
            const [a, b, c, d, e, f, g, last] = v,
                one =
                    last +
                    (turn(e, 6) ^ turn(e, 11) ^ turn(e, 25)) +
                    ((e & f) ^ (~e & g)) +
                    K[i] +
                    w[i],
                two =
                    (turn(a, 2) ^ turn(a, 13) ^ turn(a, 22)) +
                    ((a & b) ^ (a & c) ^ (b & c));
            v.set([one + two, a, b, c, d + one, e, f, g]);
        }
        for (let i = 0; i < 8; i++) h[i] += v[i];
    }
    return [...h].map((x) => (x >>> 0).toString(16).padStart(8, "0")).join("");
}
