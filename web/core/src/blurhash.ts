/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
const alphabet =
    "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz#$%*+,-.:;=?@[]^_{|}~";
function base83(value: string) {
    let n = 0;
    for (const c of value) {
        const ix = alphabet.indexOf(c);
        if (ix < 0) return null;
        n = 83 * n + ix;
    }
    return n;
}
const linear = (n: number) => {
    const s = n / 255;
    return s <= 0.04045 ? s / 12.92 : ((s + 0.055) / 1.055) ** 2.4;
};
const srgb = (n: number) => {
    n = Math.max(0, Math.min(1, n));
    return Math.round(
        255 * (n <= 0.0031308 ? n * 12.92 : 1.055 * n ** (1 / 2.4) - 0.055),
    );
};
export function decodePlaceholder(hash: string, width: number, height: number) {
    const empty = { components: null, averageColor: null, pixels: null };
    const size = base83(hash.slice(0, 1));
    if (size === null || hash.length < 6) return empty;
    const cols = (size % 9) + 1,
        rows = Math.floor(size / 9) + 1;
    if (hash.length !== 4 + 2 * cols * rows) return empty;
    const components = [cols, rows],
        dc = base83(hash.slice(2, 6)),
        q = base83(hash.slice(1, 2));
    const averageColor = dc === null ? null : dc & 0xffffff;
    const failed = { components, averageColor, pixels: null };
    if (
        dc === null ||
        q === null ||
        !Number.isInteger(width) ||
        !Number.isInteger(height) ||
        Math.min(width, height) < 1 ||
        Math.max(width, height) > 32
    )
        return failed;
    const colors = [
        [linear((dc >> 16) & 255), linear((dc >> 8) & 255), linear(dc & 255)],
    ];
    const ac = (i: number) =>
        (Math.sign(i - 9) * ((i - 9) / 9) ** 2 * (q + 1)) / 166;
    for (let i = 1; i < rows * cols; i++) {
        const value = base83(hash.slice(4 + 2 * i, 6 + 2 * i));
        if (value === null) return failed;
        colors.push([
            ac(Math.floor(value / 361)),
            ac(Math.floor(value / 19) % 19),
            ac(value % 19),
        ]);
    }
    const cosines = (size: number, components: number) =>
        Array.from({ length: size }, (_, x) =>
            Array.from({ length: components }, (_, i) =>
                Math.cos((Math.PI * x * i) / size),
            ),
        );
    const cosineX = cosines(width, cols),
        cosineY = cosines(height, rows);
    const pixels: number[] = [];
    for (let y = 0; y < height; y++)
        for (let x = 0; x < width; x++) {
            const rgb = [0, 0, 0];
            for (let j = 0; j < rows; j++)
                for (let i = 0; i < cols; i++) {
                    const w = cosineX[x][i] * cosineY[y][j],
                        color = colors[j * cols + i];
                    for (let k = 0; k < 3; k++) rgb[k] += w * color[k];
                }
            pixels.push(
                srgb(rgb[0]) * 65536 + srgb(rgb[1]) * 256 + srgb(rgb[2]),
            );
        }
    return { components, averageColor, pixels };
}
