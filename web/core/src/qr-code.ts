/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
// Quick Connect, matching QrCode.kt. QR Model 2, byte mode, correction level M.
// Each row gives the data capacity, correction bytes per block, block count
// and alignment centers. The longer blocks come last when lengths differ.
const versions: [number, number, number, number[]][] = [
    [16, 10, 1, []],
    [28, 16, 1, [6, 18]],
    [44, 26, 1, [6, 22]],
    [64, 18, 2, [6, 26]],
    [86, 24, 2, [6, 30]],
    [108, 16, 4, [6, 34]],
    [124, 18, 4, [6, 22, 38]],
    [154, 22, 4, [6, 24, 42]],
    [182, 22, 5, [6, 26, 46]],
    [216, 26, 5, [6, 28, 50]],
];

function codewords(payload: Uint8Array, version: number) {
    const [capacity, degree, count] = versions[version - 1];
    const bytes = new Uint8Array(capacity);
    let at = 0;
    function append(value: number, n: number) {
        for (let shift = n - 1; shift >= 0; shift--, at++) {
            bytes[at >> 3] |= ((value >>> shift) & 1) << (7 - (at & 7));
        }
    }
    append(4, 4);
    append(payload.length, version === 10 ? 16 : 8);
    for (const byte of payload) append(byte, 8);
    append(0, 4);
    for (let pad = 0; at < capacity * 8; pad++)
        append(pad % 2 ? 0x11 : 0xec, 8);

    const generator = [1];
    let root = 1;
    for (let i = 0; i < degree; i++) {
        generator.push(0);
        for (let j = i + 1; j > 0; j--)
            generator[j] ^= multiply(generator[j - 1], root);
        root = multiply(root, 2);
    }
    const data: Uint8Array[] = [];
    const corrections: Uint8Array[] = [];
    let offset = 0;
    for (let block = 0; block < count; block++) {
        const length =
            Math.floor(capacity / count) +
            Number(block >= count - (capacity % count));
        const source = bytes.subarray(offset, offset + length);
        offset += length;
        const remainder = new Uint8Array(degree);
        for (const byte of source) {
            const factor = byte ^ remainder[0];
            for (let j = 0; j < degree; j++) {
                remainder[j] =
                    (remainder[j + 1] ?? 0) ^
                    multiply(generator[j + 1], factor);
            }
        }
        data.push(source);
        corrections.push(remainder);
    }
    const out: number[] = [];
    for (const blocks of [data, corrections]) {
        for (let column = 0; column < blocks[count - 1].length; column++)
            for (const block of blocks)
                if (column < block.length) out.push(block[column]);
    }
    return out;
}

// Reed-Solomon field multiplication for the QR primitive polynomial.
function multiply(x: number, y: number) {
    let result = 0;
    while (y) {
        if (y & 1) result ^= x;
        x <<= 1;
        if (x & 256) x ^= 0x11d;
        y >>>= 1;
    }
    return result;
}

const masks: ((x: number, y: number) => number)[] = [
    (x, y) => (x + y) % 2,
    (_, y) => y % 2,
    (x) => x % 3,
    (x, y) => (x + y) % 3,
    (x, y) => (Math.floor(y / 2) + Math.floor(x / 3)) % 2,
    (x, y) => ((x * y) % 2) + ((x * y) % 3),
    (x, y) => (((x * y) % 2) + ((x * y) % 3)) % 2,
    (x, y) => (((x + y) % 2) + ((x * y) % 3)) % 2,
];

function protectedBits(value: number, length: number, polynomial: number) {
    let rest = value;
    for (let i = 0; i < length; i++)
        rest = (rest << 1) ^ ((rest >>> (length - 1)) * polynomial);
    return (value << length) | rest;
}

type Matrix = boolean[][];
function matrix(size: number): Matrix {
    return Array.from({ length: size }, () => Array<boolean>(size).fill(false));
}

function format(
    size: number,
    mask: number,
    set: (x: number, y: number, dark: boolean) => void,
) {
    const bits = protectedBits(mask, 10, 0x537) ^ 0x5412;
    for (let i = 0; i < 15; i++) {
        const dark = Boolean(bits & (1 << i));
        // The first copy wraps the upper left finder and skips the timing lines.
        if (i < 8) set(8, i < 6 ? i : i + 1, dark);
        else set(i === 8 ? 7 : 14 - i, 8, dark);
        if (i < 8) set(size - 1 - i, 8, dark);
        else set(8, size - 15 + i, dark);
    }
    set(8, size - 8, true);
}

function patterns(version: number, base: Matrix, fixed: Matrix) {
    const size = base.length;
    function set(x: number, y: number, dark: boolean) {
        if (x < 0 || x >= size || y < 0 || y >= size) return;
        base[y][x] = dark;
        fixed[y][x] = true;
    }
    function target(cx: number, cy: number, finder: boolean) {
        const radius = finder ? 4 : 2;
        for (let y = -radius; y <= radius; y++)
            for (let x = -radius; x <= radius; x++) {
                const distance = Math.max(Math.abs(x), Math.abs(y));
                set(
                    cx + x,
                    cy + y,
                    finder ? distance !== 2 && distance !== 4 : distance !== 1,
                );
            }
    }
    target(3, 3, true);
    target(size - 4, 3, true);
    target(3, size - 4, true);
    for (let i = 8; i < size - 8; i++) {
        set(i, 6, i % 2 === 0);
        set(6, i, i % 2 === 0);
    }
    const centers = versions[version - 1][3];
    for (const x of centers)
        for (const y of centers) {
            if (
                (x === 6 && (y === 6 || y === size - 7)) ||
                (y === 6 && x === size - 7)
            )
                continue;
            target(x, y, false);
        }
    format(size, 0, set);
    if (version >= 7) {
        const bits = protectedBits(version, 12, 0x1f25);
        for (let i = 0; i < 18; i++) {
            const x = size - 11 + (i % 3),
                y = Math.floor(i / 3);
            const dark = Boolean(bits & (1 << i));
            set(x, y, dark);
            set(y, x, dark);
        }
    }
}

// Score long runs, finder-like sequences, solid squares and uneven coverage.
function linePenalty(line: boolean[]) {
    let score = 0,
        run = 0,
        bits = 0;
    for (let i = 0; i < line.length; i++) {
        run = line[i] === line[i - 1] ? run + 1 : 1;
        if (run >= 5) score += run === 5 ? 3 : 1;
        bits = ((bits << 1) | Number(line[i])) & 0x7ff;
        if (i >= 10 && (bits === 0b10111010000 || bits === 0b00001011101))
            score += 40;
    }
    return score;
}

function penalty(grid: Matrix) {
    const size = grid.length;
    let score = 0,
        dark = 0;
    for (let y = 0; y < size; y++) {
        score += linePenalty(grid[y]) + linePenalty(grid.map((row) => row[y]));
        for (let x = 0; x < size; x++) {
            const cell = grid[y][x];
            if (cell) dark++;
            if (
                x &&
                y &&
                cell === grid[y][x - 1] &&
                cell === grid[y - 1][x] &&
                cell === grid[y - 1][x - 1]
            )
                score += 3;
        }
    }
    const total = size * size;
    return score + 10 * Math.floor(Math.abs(dark * 20 - total * 10) / total);
}

/** Dark modules by row and column. The renderer adds the four-module quiet zone. */
export function encodeQrCode(value: string): boolean[][] | null {
    const payload = new TextEncoder().encode(value);
    if (!payload.length) return null;
    const version =
        versions.findIndex(
            ([capacity], i) => payload.length <= capacity - (i === 9 ? 3 : 2),
        ) + 1;
    if (!version) return null;
    const words = codewords(payload, version);
    const size = 17 + 4 * version;
    const base = matrix(size),
        fixed = matrix(size);
    patterns(version, base, fixed);

    let bit = 0,
        up = true;
    for (let right = size - 1; right >= 1; right -= 2) {
        if (right === 6) right--;
        for (let step = 0; step < size; step++) {
            const y = up ? size - 1 - step : step;
            for (let x = right; x >= right - 1; x--) {
                if (fixed[y][x]) continue;
                base[y][x] = Boolean(
                    (words[bit >> 3] ?? 0) & (1 << (7 - (bit & 7))),
                );
                bit++;
            }
        }
        up = !up;
    }
    let best = base,
        lowest = Infinity;
    masks.forEach((mask, index) => {
        const candidate = base.map((row, y) =>
            row.map((cell, x) =>
                !fixed[y][x] && mask(x, y) === 0 ? !cell : cell,
            ),
        );
        format(size, index, (x, y, dark) => {
            candidate[y][x] = dark;
        });
        const score = penalty(candidate);
        if (score < lowest) {
            best = candidate;
            lowest = score;
        }
    });
    return best;
}
