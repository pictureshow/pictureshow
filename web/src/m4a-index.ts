/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
// An M4A often has its index (moov) behind the sound (mdat), and no part of it can be read without. The index is asked for
// on its own then and put in front, and the beginning of such a song sounds like that of any other.

const LONGEST_INDEX = 8 * 1024 * 1024;
type Box = { type: string; at: number; head: number; size: number };

function boxAt(view: DataView, at: number): Box | undefined {
    if (at + 8 > view.byteLength) return;
    const type = String.fromCharCode(
        ...[4, 5, 6, 7].map((i) => view.getUint8(at + i)),
    );
    let size = view.getUint32(at),
        head = 8;
    if (size === 1) {
        if (at + 16 > view.byteLength) return;
        size = view.getUint32(at + 8) * 2 ** 32 + view.getUint32(at + 12);
        head = 16;
    }
    return size >= head ? { type, at, head, size } : undefined;
}
const viewOf = (bytes: Uint8Array) =>
    new DataView(bytes.buffer, bytes.byteOffset, bytes.byteLength);

/**
 * Where the index begins in a file that starts like this, and where the box before all others (ftyp) ends; null when it
 * isn't such a file, undefined while too little of it is here to say.
 */
export function indexBehind(
    start: Uint8Array,
): { at: number; ftyp: number } | null | undefined {
    const view = viewOf(start),
        ftyp = boxAt(view, 0);
    if (!ftyp) return start.length < 16 ? undefined : null;
    if (ftyp.type !== "ftyp") return null;
    let sound = false;
    for (let at = ftyp.size; ;) {
        // The sound reaches past what is here: what follows it is the index, or nothing this can use.
        if (at >= start.length && sound) return { at, ftyp: ftyp.size };
        const box = boxAt(view, at);
        if (!box) return at + 16 > start.length ? undefined : null;
        if (box.type === "moov") return null;
        sound ||= box.type === "mdat";
        at += box.size;
    }
}

/** The index out of the end of the file, for a file it stands in front of: its places in the file lie further on by that. */
export function indexInFront(end: Uint8Array): Uint8Array | undefined {
    const view = viewOf(end);
    let moov: Box | undefined;
    for (let at = 0; (moov = boxAt(view, at)); at += moov.size)
        if (moov.type === "moov") break;
    if (!moov || moov.size > LONGEST_INDEX || moov.at + moov.size > end.length)
        return;
    const index = end.slice(moov.at, moov.at + moov.size),
        inside = viewOf(index);
    (function move(from: number, to: number) {
        for (let at = from, box; at < to; at += box.size) {
            box = boxAt(inside, at);
            if (!box) return;
            const table = at + box.head;
            if (["trak", "mdia", "minf", "stbl"].includes(box.type))
                move(table, at + box.size);
            else if (box.type === "stco")
                for (let n = inside.getUint32(table + 4); n > 0; n--) {
                    const place = table + 4 + n * 4;
                    inside.setUint32(
                        place,
                        inside.getUint32(place) + index.length,
                    );
                }
            else if (box.type === "co64")
                for (let n = inside.getUint32(table + 4); n > 0; n--) {
                    const place = table + n * 8;
                    inside.setBigUint64(
                        place,
                        inside.getBigUint64(place) + BigInt(index.length),
                    );
                }
        }
    })(moov.head, index.length);
    return index;
}
