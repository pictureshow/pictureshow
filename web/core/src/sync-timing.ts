/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */

const TICKS_PER_MILLISECOND = 10_000n;
const MIN_I64 = -9223372036854775808n;
const MAX_I64 = 9223372036854775807n;

function toBig(v: bigint | number | string): bigint {
    return typeof v === "bigint" ? v : BigInt(v);
}

function addI64(a: bigint, b: bigint): bigint | null {
    const sum = a + b;
    return sum < MIN_I64 || sum > MAX_I64 ? null : sum;
}

function subI64(a: bigint, b: bigint): bigint | null {
    const diff = a - b;
    return diff < MIN_I64 || diff > MAX_I64 ? null : diff;
}

function mulI64(value: bigint, positiveFactor: bigint): bigint | null {
    const prod = value * positiveFactor;
    return prod < MIN_I64 || prod > MAX_I64 ? null : prod;
}

export function millisecondsToSyncTicks(
    milliseconds: bigint | number | string,
): bigint | null {
    return mulI64(toBig(milliseconds), TICKS_PER_MILLISECOND);
}

export type SyncClockSample = {
    t0Millis: bigint | number | string;
    t1Millis: bigint | number | string;
    t2Millis: bigint | number | string;
    t3Millis: bigint | number | string;
};

export type SyncClockMeasurement = {
    networkRttMillis: bigint;
    offsetTicks: bigint;
    uncertaintyTicks: bigint;
};

export function measureSyncClockSample(
    sample: SyncClockSample,
): SyncClockMeasurement | null {
    const t0 = toBig(sample.t0Millis);
    const t1 = toBig(sample.t1Millis);
    const t2 = toBig(sample.t2Millis);
    const t3 = toBig(sample.t3Millis);
    const localElapsed = subI64(t3, t0);
    if (localElapsed === null || localElapsed < 0n) return null;
    const processing = subI64(t2, t1);
    if (processing === null || processing < 0n) return null;
    const rtt = subI64(localElapsed, processing);
    if (rtt === null || rtt < 0n || rtt > 1_000n) return null;
    const outward = subI64(t1, t0);
    if (outward === null) return null;
    const inward = subI64(t2, t3);
    if (inward === null) return null;
    const sum = addI64(outward, inward);
    if (sum === null) return null;
    const offset = mulI64(sum, TICKS_PER_MILLISECOND / 2n);
    if (offset === null) return null;
    return {
        networkRttMillis: rtt,
        offsetTicks: offset,
        uncertaintyTicks: rtt * (TICKS_PER_MILLISECOND / 2n),
    };
}

export class SyncClockAnchor {
    readonly serverTicksAtAnchor: bigint;
    readonly localWallMillis: bigint;
    readonly localMonotonicMillis: bigint;
    readonly uncertaintyTicks: bigint;

    constructor(
        serverTicksAtAnchor: bigint | number | string,
        localWallMillis: bigint | number | string,
        localMonotonicMillis: bigint | number | string,
        uncertaintyTicks: bigint | number | string,
    ) {
        this.serverTicksAtAnchor = toBig(serverTicksAtAnchor);
        this.localWallMillis = toBig(localWallMillis);
        this.localMonotonicMillis = toBig(localMonotonicMillis);
        this.uncertaintyTicks = toBig(uncertaintyTicks);
    }

    serverNowTicks(
        wallMillis: bigint | number | string,
        monotonicMillis: bigint | number | string,
    ): bigint | null {
        const wall = toBig(wallMillis);
        const mono = toBig(monotonicMillis);
        const elapsed = subI64(mono, this.localMonotonicMillis);
        if (elapsed === null || elapsed < 0n) return null;
        const wallElapsed = subI64(wall, this.localWallMillis);
        if (wallElapsed === null) return null;
        const clockJump = subI64(wallElapsed, elapsed);
        if (clockJump === null || clockJump < -100n || clockJump > 100n) {
            return null;
        }
        const elapsedTicks = millisecondsToSyncTicks(elapsed);
        if (elapsedTicks === null) return null;
        return addI64(this.serverTicksAtAnchor, elapsedTicks);
    }

    needsRefresh(monotonicMillis: bigint | number | string): boolean {
        const diff = subI64(toBig(monotonicMillis), this.localMonotonicMillis);
        return diff === null || diff < 0n || diff >= 30_000n;
    }
}

export class SyncClockCalibration {
    readonly samples: readonly SyncClockSample[];

    constructor(samples: SyncClockSample[] = []) {
        this.samples = samples
            .filter((s) => measureSyncClockSample(s) !== null)
            .slice(-5);
    }

    get best(): SyncClockMeasurement | null {
        let best: SyncClockMeasurement | null = null;
        for (const s of this.samples) {
            const m = measureSyncClockSample(s);
            if (m && (!best || m.networkRttMillis < best.networkRttMillis)) {
                best = m;
            }
        }
        return best;
    }

    add(sample: SyncClockSample): SyncClockCalibration {
        if (measureSyncClockSample(sample) === null) return this;
        return new SyncClockCalibration([...this.samples, sample]);
    }

    anchor(
        wallMillis: bigint | number | string,
        monotonicMillis: bigint | number | string,
    ): SyncClockAnchor | null {
        const mono = toBig(monotonicMillis);
        if (mono < 0n) return null;
        const measured = this.best;
        if (!measured) return null;
        const wall = toBig(wallMillis);
        const wallTicks = millisecondsToSyncTicks(wall);
        if (wallTicks === null) return null;
        const serverTicks = addI64(wallTicks, measured.offsetTicks);
        if (serverTicks === null) return null;
        return new SyncClockAnchor(
            serverTicks,
            wall,
            mono,
            measured.uncertaintyTicks,
        );
    }
}

export function syncClockRefreshDue(
    anchor: SyncClockAnchor | null | undefined,
    lastAttemptFinishedMillis: bigint | number | string | null | undefined,
    monotonicMillis: bigint | number | string,
): boolean {
    if (anchor != null) return anchor.needsRefresh(monotonicMillis);
    if (lastAttemptFinishedMillis == null) return false;
    const diff = subI64(toBig(monotonicMillis), toBig(lastAttemptFinishedMillis));
    return diff === null || diff < 0n || diff >= 30_000n;
}

export function syncPcmRateSupported(
    knownPcm: boolean | null | undefined,
    softwareRate: boolean,
    commandAvailable: boolean,
): boolean {
    return knownPcm === true && softwareRate && commandAvailable;
}

export type SyncTarget = {
    positionTicks: bigint;
    delayMillis: bigint;
};

export function syncTarget(
    positionTicks: bigint | number | string,
    whenUtcMillis: bigint | number | string,
    serverNowTicks: bigint | number | string,
    playing: boolean,
    durationTicks: bigint | number | string,
): SyncTarget | null {
    const dur = toBig(durationTicks);
    if (dur < 0n) return null;
    const whenTicks = millisecondsToSyncTicks(whenUtcMillis);
    if (whenTicks === null) return null;
    const pos = toBig(positionTicks);
    const base = pos < 0n ? 0n : pos > dur ? dur : pos;
    const now = toBig(serverNowTicks);
    if (whenTicks > now) {
        const waitTicks = subI64(whenTicks, now);
        if (waitTicks === null) return null;
        const waitMillis =
            waitTicks / TICKS_PER_MILLISECOND +
            (waitTicks % TICKS_PER_MILLISECOND === 0n ? 0n : 1n);
        return { positionTicks: base, delayMillis: waitMillis };
    }
    if (!playing) return { positionTicks: base, delayMillis: 0n };
    const elapsed = subI64(now, whenTicks);
    if (elapsed === null) return null;
    return {
        positionTicks: elapsed >= dur - base ? dur : base + elapsed,
        delayMillis: 0n,
    };
}

export function syncScheduledPosition(
    command: string,
    currentTicks: bigint | number | string,
    targetTicks: bigint | number | string,
): bigint | null {
    const cur = toBig(currentTicks);
    const tgt = toBig(targetTicks);
    if (
        command === "Unpause" &&
        cur >= 0n &&
        tgt >= 0n &&
        cur - tgt >= -800_000n &&
        cur - tgt <= 800_000n
    ) {
        return null;
    }
    return tgt;
}

export function syncPreparedUnpause(
    command: string,
    acceptedFuture: boolean,
    ready: boolean,
    buffering: boolean,
    unpaused: boolean,
    positionApplicationPending: boolean,
    currentTicks: bigint | number | string,
    baseTicks: bigint | number | string,
): boolean {
    const cur = toBig(currentTicks);
    const base = toBig(baseTicks);
    return (
        command === "Unpause" &&
        acceptedFuture &&
        ready &&
        !buffering &&
        !unpaused &&
        !positionApplicationPending &&
        cur >= 0n &&
        base >= 0n &&
        cur - base >= -800_000n &&
        cur - base <= 800_000n
    );
}

export type SyncCommandLike = {
    groupId: string;
    playlistItemId: string;
    command: string;
    whenMs: bigint;
    positionTicks: bigint | null;
    emittedAtTicks: bigint;
    whenTicks: bigint | null;
};

export function syncSameUnpauseTimeline(
    applied: SyncCommandLike | null | undefined,
    received: SyncCommandLike,
): boolean {
    return (
        applied != null &&
        applied.command === "Unpause" &&
        received.command === "Unpause" &&
        applied.groupId === received.groupId &&
        applied.playlistItemId === received.playlistItemId &&
        applied.whenMs === received.whenMs &&
        applied.whenTicks === received.whenTicks &&
        applied.positionTicks !== null &&
        applied.positionTicks === received.positionTicks
    );
}

export function syncCorrectionPosition(
    currentTicks: bigint | number | string,
    targetTicks: bigint | number | string,
    playing: boolean,
    sampledAtMillis: bigint | number | string,
    executionAtMillis: bigint | number | string,
    durationTicks: bigint | number | string,
    resolutionTicks: bigint | number | string = 1n,
): bigint | null {
    const cur = toBig(currentTicks);
    const tgt = toBig(targetTicks);
    const dur = toBig(durationTicks);
    const sampled = toBig(sampledAtMillis);
    const exec = toBig(executionAtMillis);
    const res = toBig(resolutionTicks);
    if (
        cur < 0n ||
        tgt < 0n ||
        dur < 0n ||
        sampled < 0n ||
        exec < sampled ||
        res <= 0n
    ) {
        return null;
    }
    const base = tgt > dur ? dur : tgt;
    const elapsed = exec - sampled;
    let target: bigint;
    if (!playing) {
        target = base;
    } else if (elapsed > (dur - base) / TICKS_PER_MILLISECOND) {
        target = dur;
    } else {
        target = base + elapsed * TICKS_PER_MILLISECOND;
    }
    const representable = (target / res) * res;
    const clampedCur = cur > dur ? dur : cur;
    const difference = clampedCur - representable;
    if (
        (playing && difference >= -800_000n && difference <= 800_000n) ||
        difference === 0n
    ) {
        return null;
    }
    return representable;
}

export function syncTimelinePlaying(
    command: string,
    appliedPlaying: boolean,
): boolean {
    return command === "Unpause" || (command === "Seek" && appliedPlaying);
}

export function syncScheduledPlaying(
    intendedPlaying: boolean,
    phase: string,
): boolean {
    return intendedPlaying && phase === "Playing";
}

export function seekStepPreview(
    previousMs: bigint | number | null | undefined,
    targetMs: bigint | number,
    showFeedback: boolean,
): bigint | number | null {
    return showFeedback ? targetMs : (previousMs ?? null);
}

export type SyncDriftState = {
    lastSeekMonotonicMillis: bigint | null;
    rateStartedMonotonicMillis: bigint | null;
    rate: number;
};

export type SyncDriftAction = "NONE" | "RATE" | "SEEK" | "WAIT" | "RESET_RATE";

export type SyncDriftDecision = {
    state: SyncDriftState;
    action: SyncDriftAction;
    targetTicks: bigint;
    rate: number;
};

export function syncDrift(
    state: SyncDriftState,
    currentTicks: bigint | number | string,
    targetTicks: bigint | number | string,
    playing: boolean,
    nowMonotonicMillis: bigint | number | string,
    durationTicks: bigint | number | string,
    sourceAllowsRate: boolean,
    engineRates: Iterable<number>,
): SyncDriftDecision {
    const reset: SyncDriftState = {
        ...state,
        rateStartedMonotonicMillis: null,
        rate: 1.0,
    };
    const dur = toBig(durationTicks);
    const curRaw = toBig(currentTicks);
    const tgtRaw = toBig(targetTicks);
    const now = toBig(nowMonotonicMillis);
    if (dur < 0n || curRaw < 0n || tgtRaw < 0n || now < 0n) {
        return { state: reset, action: "WAIT", targetTicks: 0n, rate: reset.rate };
    }
    const target = tgtRaw > dur ? dur : tgtRaw;
    const current = curRaw > dur ? dur : curRaw;
    const drift = current - target;
    const small = drift >= -800_000n && drift <= 800_000n;
    const wasChangingRate =
        state.rate !== 1.0 || state.rateStartedMonotonicMillis !== null;
    const lastSeekElapsed =
        state.lastSeekMonotonicMillis !== null
            ? subI64(now, state.lastSeekMonotonicMillis)
            : null;
    const rateElapsed =
        state.rateStartedMonotonicMillis !== null
            ? subI64(now, state.rateStartedMonotonicMillis)
            : null;
    if (
        (state.lastSeekMonotonicMillis !== null &&
            (lastSeekElapsed === null || lastSeekElapsed < 0n)) ||
        (state.rateStartedMonotonicMillis !== null &&
            (rateElapsed === null || rateElapsed < 0n))
    ) {
        const cleared = stopSyncDrift();
        return { state: cleared, action: "WAIT", targetTicks: target, rate: cleared.rate };
    }
    if ((playing && small) || (!playing && drift === 0n)) {
        return {
            state: reset,
            action: wasChangingRate ? "RESET_RATE" : "NONE",
            targetTicks: target,
            rate: reset.rate,
        };
    }
    const requestedRate = drift > 0n ? 0.97 : 1.03;
    const rateSet = new Set(engineRates);
    const rateEligible =
        playing &&
        drift >= -2_500_000n &&
        drift <= 2_500_000n &&
        sourceAllowsRate &&
        rateSet.has(requestedRate);
    if (rateEligible && (rateElapsed === null || rateElapsed < 5_000n)) {
        const next: SyncDriftState = {
            ...state,
            rateStartedMonotonicMillis:
                state.rateStartedMonotonicMillis ?? now,
            rate: requestedRate,
        };
        return { state: next, action: "RATE", targetTicks: target, rate: next.rate };
    }
    if (lastSeekElapsed !== null && lastSeekElapsed < 2_000n) {
        return { state: reset, action: "WAIT", targetTicks: target, rate: reset.rate };
    }
    const sought: SyncDriftState = {
        ...reset,
        lastSeekMonotonicMillis: now,
    };
    return { state: sought, action: "SEEK", targetTicks: target, rate: sought.rate };
}

export function syncTransportApplied(
    state: SyncDriftState,
    nowMonotonicMillis: bigint | number | string,
    positionChanged: boolean,
): SyncDriftState {
    return {
        lastSeekMonotonicMillis: positionChanged
            ? toBig(nowMonotonicMillis)
            : state.lastSeekMonotonicMillis,
        rateStartedMonotonicMillis: null,
        rate: 1.0,
    };
}

export function syncUnpauseReplayRate(
    state: SyncDriftState,
    sameAppliedTimeline: boolean,
    playing: boolean,
    sourceAllowsRate: boolean,
    nowMonotonicMillis: bigint | number | string,
): number {
    if (
        !sameAppliedTimeline ||
        !playing ||
        !sourceAllowsRate ||
        (state.rate !== 0.97 && state.rate !== 1.03)
    ) {
        return 1.0;
    }
    if (state.rateStartedMonotonicMillis === null) return 1.0;
    const elapsed = subI64(
        toBig(nowMonotonicMillis),
        state.rateStartedMonotonicMillis,
    );
    return elapsed !== null && elapsed >= 0n && elapsed < 5_000n
        ? state.rate
        : 1.0;
}

export function stopSyncDrift(): SyncDriftState {
    return {
        lastSeekMonotonicMillis: null,
        rateStartedMonotonicMillis: null,
        rate: 1.0,
    };
}

export function syncSourceEligible(
    durationTicks: bigint | number | string,
    seekable: boolean,
    live: boolean,
    infinite: boolean,
    offline: boolean,
): boolean {
    return (
        toBig(durationTicks) > 0n &&
        seekable &&
        !live &&
        !infinite &&
        !offline
    );
}
