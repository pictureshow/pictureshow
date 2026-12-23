/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
// PLAY-26: what the pieces of a stream say about the line as they arrive, and when that lowers automatic quality.
import { automaticQuality } from "../core/src/player-quality";
import * as tuning from "../core/src/playback-tuning";

/** A piece smaller than this (a list, a header, a quiet second) is no evidence either way. */
const SAMPLE_BYTES = 131_072;

export type QualitySample = {
    /** The rate the line is carrying, in bits per second. */
    estimate: number;
    bytes: number;
    nowMs: number;
    /** Where the buffered film ends once the piece is in. */
    bufferedMs: number;
    /** How much film was left just before it came: a whole piece lands at once, so counting it would hide every shortage. */
    aheadMs: number;
    speed: number;
};

/**
 * Lowers at most once per 30 seconds, and only on two substantial pieces that came while the player was short of film,
 * with the shortage unbroken for 10 seconds. The first piece of a viewing only sets the baseline. A cap that wouldn't
 * change the stream (`applies` false) keeps the shortage running, so a slower piece in it can still lower.
 */
export class BandwidthQualityGuard {
    private samples = 0;
    private lastChangeMs: number | undefined;
    private previous: QualitySample | undefined;
    private shortSince: number | undefined;

    /** A paused viewer or a new stream says nothing of the line: the next piece starts a fresh baseline. */
    interrupt() {
        this.previous = undefined;
        this.samples = 0;
        this.shortSince = undefined;
    }

    reduces(
        currentCap: number,
        sample: QualitySample,
        applies: () => boolean,
    ): boolean {
        if (sample.bytes < SAMPLE_BYTES || !(sample.estimate > 0)) return false;
        const before = this.previous;
        this.previous = sample;
        if (!before) return false;
        const cap = automaticQuality(
            sample.estimate,
            undefined,
            currentCap,
        ).cap;
        if (
            !tuning.fallingBehind(
                sample.aheadMs,
                sample.bufferedMs - before.bufferedMs,
                sample.nowMs - before.nowMs,
                sample.speed,
            ) ||
            cap >= currentCap
        ) {
            this.samples = 0;
            this.shortSince = undefined;
            return false;
        }
        this.samples++;
        this.shortSince ??= tuning.shortageStart(
            before.nowMs,
            before.aheadMs,
            sample.nowMs,
        );
        if (
            !tuning.sustainedShortage(sample.nowMs - this.shortSince) ||
            !tuning.canReduceQuality(
                currentCap,
                cap,
                this.samples,
                sample.bytes,
                this.lastChangeMs === undefined
                    ? Infinity
                    : sample.nowMs - this.lastChangeMs,
            ) ||
            !applies()
        )
            return false;
        this.samples = 0;
        this.shortSince = undefined;
        this.lastChangeMs = sample.nowMs;
        return true;
    }
}

/** The position and the time are read a moment apart. */
const SKIP_SLACK_MS = 2_000;

/** What a converted stream weighs, from its pieces as they arrive. The first piece only sets where counting starts. */
export class ConvertedStreamRate {
    private fromMs: number | undefined;
    private lastMs = 0;
    private bytes = 0;
    private lastPositionMs = 0;
    private lastAtMs = 0;

    reset() {
        this.fromMs = undefined;
    }

    sample(
        bytes: number,
        bufferedMs: number,
        positionMs: number,
        nowMs: number,
        speed = 1,
    ): number | null {
        if (bufferedMs < this.lastMs || this.skipped(positionMs, nowMs, speed))
            this.reset();
        this.lastMs = bufferedMs;
        this.lastPositionMs = positionMs;
        this.lastAtMs = nowMs;
        if (this.fromMs === undefined) {
            this.fromMs = bufferedMs;
            this.bytes = 0;
        } else this.bytes += bytes;
        return tuning.measuredBitrate(this.bytes, bufferedMs - this.fromMs);
    }

    /** The clock went back, or further than playing takes it: film that was skipped never arrived. */
    private skipped(positionMs: number, nowMs: number, speed: number) {
        const moved = positionMs - this.lastPositionMs;
        return (
            moved < -SKIP_SLACK_MS ||
            moved > (nowMs - this.lastAtMs) * speed + SKIP_SLACK_MS
        );
    }
}

/**
 * How fast the line is, over the last few pieces and only while their bytes were coming: a server that takes long to
 * convert one says nothing of the line.
 */
export class LineRate {
    private pieces: { bytes: number; ms: number }[] = [];

    sample(bytes: number, ms: number): number {
        if (bytes >= SAMPLE_BYTES)
            this.pieces = [
                ...this.pieces.slice(-2),
                { bytes, ms: Math.max(1, ms) },
            ];
        const sum = (pick: "bytes" | "ms") =>
            this.pieces.reduce((n, piece) => n + piece[pick], 0);
        return this.pieces.length ? (sum("bytes") * 8000) / sum("ms") : 0;
    }
}
