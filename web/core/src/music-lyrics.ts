/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
// MUS-16: song lyrics parsing and active-line selection.
// Translated from core/src/commonMain/kotlin/app/pictureshow/core/music/MusicLyrics.kt.

export type LyricLine = { startMs: number | null; text: string };
export type Lyrics = { synced: boolean; lines: LyricLine[] };
export type ServerLyricLine = { Text?: string | null; Start?: number | null };
export type LyricsResponse = { Lyrics?: ServerLyricLine[] | null };

const TICKS_PER_MS = 10_000;

/** What a lyrics file says about itself, as in `[ar:Artist]`. `[Chorus: Both]` is part of the words and isn't one of these. */
const FILE_TAG =
    /^\[(ti|ar|al|au|lr|by|offset|re|ve|tool|length|la|id|lrclib)\s*:.*\]$/i;

const encodeSegment = (s: string) =>
    encodeURIComponent(s).replace(
        /[!'()*]/g,
        (c) => "%" + c.charCodeAt(0).toString(16).toUpperCase(),
    );

/** MUS-16: Jellyfin's lyrics request path for a song. */
export function lyricsPath(song: string): string {
    return `Audio/${encodeSegment(song)}/Lyrics`;
}

/**
 * MUS-16: turn the server's lyrics answer into timed or plain lines, or null when there are no words.
 * Every non-blank line needs a start time for the song to be synced; an untimed blank does not spoil timed lyrics
 * and is dropped, while a timed blank is kept as a pause. Plain lyrics trim outer blanks and collapse runs to one.
 * The file's own tags are never words: an instrumental's lyrics are often nothing else.
 */
export function parseLyrics(
    response: LyricsResponse | null | undefined,
): Lyrics | null {
    const entries = response?.Lyrics;
    if (!Array.isArray(entries) || entries.length === 0) return null;
    const all: LyricLine[] = entries.map((line) => ({
        startMs:
            typeof line?.Start === "number"
                ? Math.trunc(line.Start / TICKS_PER_MS)
                : null,
        text: typeof line?.Text === "string" ? line.Text.trim() : "",
    }));
    const raw = all.filter((line) => !FILE_TAG.test(line.text));
    if (!raw.some((line) => line.text.length > 0)) return null;
    const synced = raw.every(
        (line) => line.text.length === 0 || line.startMs !== null,
    );
    if (synced) {
        const timed = raw
            .filter((line) => line.startMs !== null)
            .sort((a, b) => a.startMs! - b.startMs!);
        return { synced: true, lines: timed };
    }
    let first = 0;
    while (first < raw.length && raw[first].text.length === 0) first++;
    let last = raw.length - 1;
    while (last >= first && raw[last].text.length === 0) last--;
    const plain: LyricLine[] = [];
    for (let i = first; i <= last; i++) {
        const text = raw[i].text;
        if (
            text.length > 0 ||
            (plain.length > 0 && plain[plain.length - 1].text.length > 0)
        ) {
            plain.push({ startMs: null, text });
        }
    }
    return { synced: false, lines: plain };
}

/**
 * MUS-16: index of the line being sung at positionMs, or -1 before the first line or for plain lyrics.
 * Lines that share a start time lead with the first of them.
 */
export function lyricLineAt(
    starts: readonly (number | null)[],
    positionMs: number,
): number {
    if (starts.length === 0 || starts.some((start) => start === null))
        return -1;
    let found = -1;
    let foundAt = -Infinity;
    for (let i = 0; i < starts.length; i++) {
        const start = starts[i]!;
        if (start > positionMs) break;
        if (found < 0 || start > foundAt) {
            found = i;
            foundAt = start;
        }
    }
    return found;
}
