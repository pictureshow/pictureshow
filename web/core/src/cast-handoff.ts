/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
import {
    defaultCommandState,
    defaultOwnerState,
    reduceCommand,
    reduceOwner,
} from "./control";

type Dict = Record<string, any>;

export const CAST_READY_TOLERANCE_TICKS = 150_000_000n;
export const CAST_SEEK_TOLERANCE_TICKS = 50_000_000n;
const MAX_I64_STR = "9223372036854775807";

export type CastObservation = {
    mediaSession: string;
    generation: string;
    playerState: string;
    idleReason: string | null;
    ticks: string;
    durationTicks: string | null;
    entry: string | null;
    activeTracks: number[];
    queue: string[];
    commands: string[];
};

export type CastState = {
    owner: Dict;
    link: string;
    mediaSession: string | null;
    observed: CastObservation | null;
    commands: Dict | null;
    stop: string;
    stopPurpose: string | null;
    cleanup: string;
    returnPaused: boolean | null;
    returnTicks: string | null;
    recovery: string | null;
    /**
     * Where the receiver really starts, when its own version of the title has
     * another place than the one asked for. The intent keeps the place asked for
     * until the receiver plays: a failed handoff goes back there.
     */
    startTicks: string | null;
    notice: string | null;
    emptyStatus: boolean;
    effect: string;
    reason: string | null;
};

export type CastEvent = {
    op: string;
    identity?: Dict | null;
    intent?: Dict | null;
    observation?: Partial<CastObservation> | null;
    id?: string;
    nowMs?: string;
    value?: string | null;
    entry?: string | null;
    sequence?: string;
    ticks?: string | null;
    confirmed?: boolean;
    recovery?: string | null;
    paused?: boolean | null;
};

function normalizeObservation(raw: Partial<CastObservation>): CastObservation {
    return {
        mediaSession: raw.mediaSession ?? "-1",
        generation: raw.generation ?? "-1",
        playerState: raw.playerState ?? "idle",
        idleReason: raw.idleReason ?? null,
        ticks: raw.ticks ?? "0",
        durationTicks: raw.durationTicks ?? null,
        entry: raw.entry ?? null,
        activeTracks: raw.activeTracks ? [...raw.activeTracks] : [],
        queue: raw.queue ? [...raw.queue] : [],
        commands: raw.commands
            ? [...raw.commands]
            : ["play", "pause", "seek", "stop"],
    };
}

export function defaultCastState(raw: Partial<CastState>): CastState {
    return {
        owner: defaultOwnerState(raw.owner),
        link: raw.link ?? "idle",
        mediaSession: raw.mediaSession ?? null,
        observed: raw.observed ? normalizeObservation(raw.observed) : null,
        commands: raw.commands ? defaultCommandState(raw.commands) : null,
        stop: raw.stop ?? "none",
        stopPurpose: raw.stopPurpose ?? null,
        cleanup: raw.cleanup ?? "none",
        returnPaused: raw.returnPaused ?? null,
        returnTicks: raw.returnTicks ?? null,
        recovery: raw.recovery ?? null,
        startTicks: raw.startTicks ?? null,
        notice: raw.notice ?? null,
        emptyStatus: raw.emptyStatus ?? false,
        effect: raw.effect ?? "none",
        reason: raw.reason ?? null,
    };
}

export function castReattachState(
    cast: Dict,
    local: Dict,
    intent?: Dict,
): CastState {
    return defaultCastState({
        owner: {
            owner: cast,
            local,
            phase: "disconnected",
            intent: intent ?? {},
            generation: cast.generation,
        },
        notice: "receiver-continues",
    });
}

function pausedOf(o: CastObservation): boolean | null {
    if (o.playerState === "playing") return false;
    if (o.playerState === "paused") return true;
    return null;
}

function ownerOnItem(owner: Dict, entry: string | null): Dict {
    if (entry === null) return owner;
    return { ...owner, intent: { ...owner.intent, entry } };
}

function ownerAtLastPosition(s: CastState): Dict {
    const last = s.observed;
    if (!last) return s.owner;
    return {
        ...s.owner,
        intent: {
            ...s.owner.intent,
            entry: last.entry ?? s.owner.intent.entry,
            ticks: last.ticks,
            paused: pausedOf(last) ?? s.owner.intent.paused,
        },
    };
}

function viaOwner(
    s: CastState,
    event: Dict,
    next: (state: CastState) => CastState,
): CastState {
    const owner = reduceOwner(s.owner, event);
    if (owner.reason !== null && owner.reason !== "remote-may-continue") {
        return { ...s, owner, reason: owner.reason };
    }
    return next({ ...s, owner, effect: owner.effect, reason: owner.reason });
}

function select(s: CastState, event: CastEvent): CastState {
    return viaOwner(
        s,
        { op: "select", identity: event.identity ?? null, intent: event.intent ?? undefined },
        (it) => ({
            ...it,
            mediaSession: null,
            observed: null,
            commands: null,
            stop: "none",
            stopPurpose: null,
            returnPaused: null,
            returnTicks: null,
            startTicks: null,
            recovery: null,
            notice: null,
            emptyStatus: false,
        }),
    );
}

function replaceOnPick(s: CastState, event: CastEvent, effect: string): CastState {
    const resetState: CastState = {
        ...s,
        owner: {
            ...s.owner,
            owner: s.owner.local,
            phase: "active",
            reportSequence: "-1",
        },
    };
    const selected = select(resetState, event);
    if (selected.reason !== null) return { ...s, reason: selected.reason };
    return {
        ...selected,
        link: effect === "replace-on-link" ? "connected" : "idle",
        cleanup: "none",
        effect,
    };
}

function pick(s: CastState, event: CastEvent): CastState {
    const owner = s.owner;
    const target = event.identity ?? null;
    if (!target) return { ...s, reason: "invalid-target" };
    if (
        owner.candidate !== null ||
        !["active", "failed", "disconnected"].includes(owner.phase)
    ) {
        return { ...s, reason: "handoff-busy" };
    }
    if (owner.owner.kind !== "cast" || owner.phase === "failed") {
        return select(s, event);
    }
    const sameReceiver = owner.owner.device === target.device;
    const wanted = event.intent?.entry ?? null;
    const sameEntry =
        wanted !== null && wanted === (s.observed?.entry ?? owner.intent.entry);
    if (owner.phase === "disconnected" && !sameReceiver) {
        return { ...s, reason: "detached-elsewhere" };
    }
    if (owner.phase === "disconnected" && sameEntry) {
        return { ...s, effect: "reconnect", reason: "already-casting" };
    }
    if (owner.phase === "disconnected") {
        return { ...s, effect: "reconnect", reason: "rejoin-to-replace" };
    }
    if (s.link !== "connected") return { ...s, reason: "link-not-ready" };
    if (sameReceiver && sameEntry) {
        return { ...s, effect: "show-controls", reason: "already-casting" };
    }
    if (sameReceiver) return replaceOnPick(s, event, "replace-on-link");
    return replaceOnPick(s, event, "replace-elsewhere");
}

function linkConnected(state: CastState): CastState {
    const s: CastState = { ...state, emptyStatus: false };
    const candidate = s.owner.candidate;
    if (candidate !== null) {
        if (s.owner.phase === "connecting") {
            return viaOwner(s, { op: "prepare", identity: candidate }, (it) => ({
                ...it,
                link: "connected",
            }));
        }
        return { ...s, link: "connected" };
    }
    if (s.owner.owner.kind !== "cast") return { ...s, link: "connected" };
    return {
        ...s,
        link: "connected",
        owner: ownerAtLastPosition(s),
        mediaSession: null,
        observed: null,
        commands: s.commands
            ? {
                  ...reduceCommand(s.commands, {
                      op: "disconnect",
                      owner: s.commands.owner,
                  }),
                  effect: "none",
              }
            : null,
        effect: "request-status",
    };
}

function stopUnconfirmed(s: CastState): CastState {
    return viaOwner(
        s,
        { op: "remote-stopped", identity: s.owner.owner, confirmed: false },
        (it) => ({
            ...it,
            stop: "unknown",
            effect: s.stopPurpose === "here" ? "require-choice" : "stop-unknown",
        }),
    );
}

function linkLost(s: CastState): CastState {
    const candidate = s.owner.candidate;
    if (candidate !== null) {
        return viaOwner(s, { op: "fail", identity: candidate }, (it) => ({
            ...it,
            link: "lost",
            recovery: "link-lost",
        }));
    }
    if (s.stop === "sent") {
        return { ...stopUnconfirmed(s), link: "lost", observed: null };
    }
    if (s.owner.owner.kind === "cast" && s.owner.phase === "active") {
        return viaOwner(s, { op: "disconnect", identity: s.owner.owner }, (it) => ({
            ...it,
            link: "lost",
            owner: ownerAtLastPosition(it),
            observed: null,
            mediaSession: null,
            commands: null,
            notice: "link-lost",
            effect: "none",
        }));
    }
    return { ...s, link: "lost", observed: null };
}

function linkFailed(s: CastState): CastState {
    const candidate = s.owner.candidate;
    if (candidate !== null) {
        return viaOwner(s, { op: "fail", identity: candidate }, (it) => ({
            ...it,
            link: "lost",
            recovery: "connect-failed",
        }));
    }
    if (s.owner.owner.kind === "cast" && s.owner.phase === "disconnected") {
        return { ...s, link: "lost", notice: "connect-failed" };
    }
    return { ...s, reason: "stale-link" };
}

function progress(s: CastState, event: CastEvent): CastState {
    if (event.ticks === null || event.ticks === undefined) {
        return { ...s, reason: "invalid-observation" };
    }
    const ticks = BigInt(event.ticks);
    const observed = s.observed;
    if (
        observed === null ||
        s.owner.candidate !== null ||
        s.owner.owner.kind !== "cast" ||
        s.owner.phase !== "active" ||
        s.link !== "connected"
    ) {
        return { ...s, reason: "stale-observation" };
    }
    const pending = s.commands?.pending ?? null;
    if (
        observed.playerState !== "playing" ||
        ticks <= 0n ||
        (pending?.result === "sent" && pending.ticks != null)
    ) {
        return { ...s, reason: "position-held" };
    }
    const dur =
        observed.durationTicks !== null ? BigInt(observed.durationTicks) : null;
    const bounded = (dur !== null && dur > 0n && ticks > dur ? dur : ticks).toString();
    return {
        ...s,
        observed: { ...observed, ticks: bounded },
        commands: s.commands
            ? {
                  ...s.commands,
                  observed: { ...s.commands.observed, ticks: bounded },
              }
            : null,
    };
}

function beginStop(s: CastState, purpose: string): CastState {
    if (s.owner.owner.kind !== "cast") return { ...s, reason: "stale-owner" };
    const observed = s.observed;
    const paused =
        observed?.playerState === "playing"
            ? false
            : observed?.playerState === "paused"
              ? true
              : s.owner.intent.paused;
    return viaOwner(s, { op: "return", identity: s.owner.owner }, (it) => ({
        ...it,
        owner:
            s.returnTicks === null
                ? ownerOnItem(it.owner, observed?.entry ?? null)
                : it.owner,
        stop: "sent",
        stopPurpose: purpose,
        cleanup: "pending",
        returnPaused: s.returnPaused ?? paused,
        returnTicks: s.returnTicks ?? observed?.ticks ?? s.owner.intent.ticks,
    }));
}

function stopConfirmed(s: CastState): CastState {
    const returning =
        s.owner.phase === "returning"
            ? s
            : viaOwner(s, { op: "return", identity: s.owner.owner }, (it) => it);
    return viaOwner(
        returning,
        { op: "remote-stopped", identity: s.owner.owner, confirmed: true },
        (it) => ({
            ...it,
            stop: "confirmed",
            cleanup: "pending",
            effect: s.stopPurpose === "here" ? "resume-here" : "cleanup",
            observed: null,
        }),
    );
}

function receiverEnded(
    s: CastState,
    notice: string,
    ticks: string | null,
    entry: string | null = s.observed?.entry ?? null,
): CastState {
    const ended = stopConfirmed({
        ...s,
        owner: ownerOnItem(s.owner, entry),
        stopPurpose: "ended",
        returnPaused: true,
        returnTicks: ticks ?? s.observed?.ticks ?? s.owner.intent.ticks,
    });
    return { ...ended, notice };
}

function endedNotice(reason: string | null): string {
    if (reason === "finished") return "receiver-finished";
    if (reason === "error") return "receiver-error";
    return "receiver-stopped";
}

function freshCommands(owner: Dict, o: CastObservation): Dict {
    const dur =
        o.durationTicks !== null && BigInt(o.durationTicks) > 0n
            ? o.durationTicks
            : MAX_I64_STR;
    return defaultCommandState({
        owner,
        capabilities: [...o.commands],
        observed: {
            entry: o.entry,
            ticks: o.ticks,
            paused: pausedOf(o) ?? true,
        },
        durationTicks: dur,
    });
}

function clampTicks(ticks: bigint, max: bigint): string {
    if (ticks < 0n) return "0";
    if (ticks > max) return max.toString();
    return ticks.toString();
}

function observeCommands(
    commands: Dict,
    o: CastObservation,
    nowMs: string,
): Dict {
    const paused = pausedOf(o);
    const dur =
        o.durationTicks !== null && BigInt(o.durationTicks) > 0n
            ? o.durationTicks
            : MAX_I64_STR;
    const durBig = BigInt(dur);
    const oTicksBig = BigInt(o.ticks);
    if (!commands.fresh) {
        return reduceCommand(
            { ...commands, durationTicks: dur },
            {
                op: "refresh",
                owner: commands.owner,
                value: clampTicks(oTicksBig, durBig),
                entry: o.entry,
                paused: paused ?? commands.observed.paused,
                capabilities: [...o.commands],
            },
        );
    }
    const pending = commands.pending;
    let after = commands;
    if (pending !== null) {
        let landed: bigint | null = null;
        if (pending.ticks != null) {
            const target = BigInt(pending.ticks);
            const distance = oTicksBig > target ? oTicksBig - target : target - oTicksBig;
            if (distance <= CAST_SEEK_TOLERANCE_TICKS) landed = target;
        }
        const cmdDurBig = BigInt(commands.durationTicks);
        after = reduceCommand(commands, {
            op: "observe",
            owner: commands.owner,
            id: pending.id,
            nowMs,
            value: clampTicks(landed ?? oTicksBig, cmdDurBig),
            entry: o.entry,
            paused,
            stopped: false,
        });
    }
    return {
        ...after,
        observed: {
            ...after.observed,
            ticks: o.ticks,
            entry: o.entry,
            paused: paused ?? after.observed.paused,
        },
        durationTicks: dur,
        capabilities: [...o.commands],
    };
}

function awaitingReady(s: CastState, o: CastObservation): CastState {
    const candidate = s.owner.candidate!;
    if (o.playerState === "idle") {
        if (o.idleReason === null) return { ...s, reason: "not-ready" };
        if (o.idleReason === "error") {
            return viaOwner(s, { op: "fail", identity: candidate }, (it) => ({
                ...it,
                recovery: "receiver-load-failed",
                observed: null,
            }));
        }
        return viaOwner(s, { op: "fail", identity: candidate }, (it) => ({
            ...it,
            recovery: "receiver-interrupted",
            observed: null,
        }));
    }
    if (o.playerState === "playing" || o.playerState === "paused") {
        const start = s.startTicks ?? s.owner.intent.ticks;
        const intended = BigInt(start);
        const oTicks = BigInt(o.ticks);
        const distance = oTicks > intended ? oTicks - intended : intended - oTicks;
        if (distance > CAST_READY_TOLERANCE_TICKS) {
            return { ...s, reason: "position-outside-tolerance" };
        }
        return viaOwner(
            {
                ...s,
                owner: {
                    ...s.owner,
                    intent: { ...s.owner.intent, ticks: start },
                },
                startTicks: null,
            },
            { op: "ready", identity: candidate, ticks: start },
            (it) => ({
                ...it,
                commands: freshCommands(candidate, o),
                recovery: null,
                effect: "release-local",
            }),
        );
    }
    return { ...s, reason: "not-ready" };
}

const OBSERVING_PHASES = new Set([
    "awaiting-ready",
    "returning",
    "return-uncertain",
    "disconnected",
    "active",
]);

/** Still loading at zero: the receiver has no position yet, which is not a position of zero. */
const unplayed = (o: CastObservation) =>
    BigInt(o.ticks) <= 0n &&
    !["playing", "paused", "idle"].includes(o.playerState);

/**
 * CAST-04b: a status as this viewing should hold it. While the receiver loads (another audio track, a rejoin) it says
 * zero, and a Stop or a report then would save that: the last place on the same item stands until it plays. A seek to
 * the start is meant.
 */
export function castHeldPlace(
    s: CastState,
    o: CastObservation,
): CastObservation {
    const on = s.observed?.entry ?? s.owner.intent.entry;
    const place = s.observed?.ticks ?? s.startTicks ?? s.owner.intent.ticks;
    if (
        !unplayed(o) ||
        BigInt(place) <= 0n ||
        (o.entry !== null && o.entry !== on)
    )
        return o;
    const pending = s.commands?.pending;
    const seek = pending?.result === "sent" ? pending.ticks : null;
    return seek !== null && seek !== undefined && BigInt(seek) <=
            CAST_SEEK_TOLERANCE_TICKS
        ? o
        : { ...o, ticks: place };
}

function observe(state: CastState, event: CastEvent): CastState {
    if (!event.observation) return { ...state, reason: "invalid-observation" };
    const o = castHeldPlace(state, normalizeObservation(event.observation));
    const oSession = BigInt(o.mediaSession);
    const s: CastState = oSession < 0n ? state : { ...state, emptyStatus: false };
    const target = s.owner.candidate ?? s.owner.owner;
    const idle = o.playerState === "idle" || oSession < 0n;
    if (target.kind !== "cast") {
        if (s.stop === "unknown" && idle) {
            return { ...s, stop: "confirmed", effect: "cleanup" };
        }
        return { ...s, reason: "stale-observation" };
    }
    if (s.link !== "connected" || !OBSERVING_PHASES.has(s.owner.phase)) {
        return { ...s, reason: "stale-observation" };
    }
    const waiting = s.owner.phase === "awaiting-ready";
    if (oSession < 0n) {
        if (waiting) return { ...s, reason: "stale-observation" };
        if (s.stop === "sent" || s.stop === "unknown") return stopConfirmed(s);
        if (o.idleReason === null && !s.emptyStatus) {
            return {
                ...s,
                emptyStatus: true,
                effect: "request-status",
                reason: "unconfirmed-empty",
            };
        }
        return receiverEnded(s, endedNotice(o.idleReason), null);
    }
    const oGen = BigInt(o.generation);
    const targetGen = BigInt(target.generation);
    if (oGen !== targetGen) {
        const older = oGen >= 0n && oGen < targetGen;
        if (older || waiting) return { ...s, reason: "stale-observation" };
        if (s.stop === "sent" || s.stop === "unknown") return stopConfirmed(s);
        return receiverEnded(
            s,
            idle ? endedNotice(o.idleReason) : "receiver-taken",
            null,
        );
    }
    if (s.mediaSession !== null && oSession < BigInt(s.mediaSession)) {
        return { ...s, reason: "stale-observation" };
    }
    const bound: CastState = {
        ...s,
        mediaSession: o.mediaSession,
        observed: o,
    };
    const endedAt =
        BigInt(o.ticks) > 0n
            ? o.ticks
            : (s.observed?.ticks ?? s.owner.intent.ticks);
    const endedOn = o.entry ?? s.observed?.entry ?? null;
    if (s.owner.phase === "awaiting-ready") return awaitingReady(bound, o);
    if (s.owner.phase === "returning" || s.owner.phase === "return-uncertain") {
        return idle ? stopConfirmed(bound) : bound;
    }
    if (s.owner.phase === "disconnected") {
        if (idle) return receiverEnded(bound, endedNotice(o.idleReason), endedAt, endedOn);
        return {
            ...bound,
            owner: { ...bound.owner, phase: "active", effect: "none" },
            commands: freshCommands(target, o),
            notice: null,
        };
    }
    if (s.owner.phase === "active") {
        if (idle) return receiverEnded(bound, endedNotice(o.idleReason), endedAt, endedOn);
        const commands = observeCommands(
            bound.commands ?? freshCommands(target, o),
            o,
            event.nowMs ?? "0",
        );
        return {
            ...bound,
            commands,
            owner: {
                ...bound.owner,
                intent: {
                    ...bound.owner.intent,
                    entry: o.entry ?? bound.owner.intent.entry,
                    ticks: o.ticks,
                    queue: o.queue.length > 0 ? [...o.queue] : bound.owner.intent.queue,
                    paused:
                        commands.pending?.result === "sent"
                            ? (commands.pending.paused ?? commands.observed.paused)
                            : (pausedOf(o) ?? bound.owner.intent.paused),
                },
            },
        };
    }
    return bound;
}

function command(s: CastState, event: CastEvent): CastState {
    const commands = s.commands;
    if (
        commands === null ||
        s.owner.owner.kind !== "cast" ||
        s.owner.phase !== "active" ||
        s.link !== "connected"
    ) {
        return { ...s, reason: "not-attached" };
    }
    const after = reduceCommand(commands, {
        op: "intent",
        owner: commands.owner,
        id: event.id ?? "0",
        nowMs: event.nowMs ?? "0",
        value: event.value ?? "",
        ...(event.entry !== undefined ? { entry: event.entry } : {}),
    });
    return {
        ...s,
        commands: after,
        owner: {
            ...s.owner,
            intent: {
                ...s.owner.intent,
                paused: after.pending?.paused ?? after.observed.paused,
            },
        },
        effect: after.effect === "dispatch" ? "send-command" : "none",
        reason: after.rejection,
    };
}

export function reduceCast(
    rawState: Partial<CastState>,
    event: CastEvent,
): CastState {
    const s: CastState = {
        ...defaultCastState(rawState),
        effect: "none",
        reason: null,
    };
    switch (event.op) {
        case "select":
            return select(s, event);
        case "pick":
            return pick(s, event);
        case "link-connecting":
            return s.owner.candidate !== null && s.owner.phase === "selecting"
                ? viaOwner(s, { op: "connect", identity: s.owner.candidate }, (it) => ({
                      ...it,
                      link: "connecting",
                  }))
                : { ...s, link: "connecting" };
        case "link-connected":
            return linkConnected(s);
        case "link-suspended":
            return {
                ...s,
                link: "suspended",
                owner: ownerAtLastPosition(s),
                observed: null,
                emptyStatus: false,
                commands: s.commands
                    ? {
                          ...reduceCommand(s.commands, {
                              op: "disconnect",
                              owner: s.commands.owner,
                          }),
                          effect: "none",
                      }
                    : null,
            };
        case "link-lost":
            return linkLost(s);
        case "link-failed":
            return linkFailed(s);
        case "local-paused":
            return viaOwner(
                s,
                { op: "local-paused", identity: s.owner.candidate },
                (it) => {
                    const intent = it.owner.intent;
                    return {
                        ...it,
                        owner: {
                            ...it.owner,
                            intent: {
                                ...intent,
                                ticks: event.ticks ?? intent.ticks,
                                paused: event.paused ?? intent.paused,
                            },
                        },
                    };
                },
            );
        case "start-moved":
            return s.owner.candidate === null ||
                s.owner.phase !== "awaiting-ready" ||
                event.ticks == null
                ? { ...s, reason: "stale-start" }
                : { ...s, startTicks: event.ticks };
        case "load-failed":
        case "load-timeout":
        case "cancel": {
            const op =
                event.op === "load-failed"
                    ? "fail"
                    : event.op === "load-timeout"
                      ? "timeout"
                      : "cancel";
            const recovery =
                event.recovery ??
                (event.op === "load-failed"
                    ? "receiver-load-failed"
                    : event.op === "load-timeout"
                      ? "receiver-timeout"
                      : "cancelled");
            return viaOwner(s, { op, identity: s.owner.candidate }, (it) => ({
                ...it,
                recovery,
            }));
        }
        case "observe":
            return observe(s, event);
        case "progress":
            return progress(s, event);
        case "command":
            return command(s, event);
        case "command-timeout": {
            const commands = s.commands;
            if (!commands) return { ...s, reason: "stale-owner" };
            const after = reduceCommand(commands, {
                op: "timeout",
                owner: commands.owner,
                id: event.id ?? "0",
                nowMs: event.nowMs ?? "0",
            });
            return {
                ...s,
                commands: after,
                effect: after.effect === "refresh" ? "request-status" : "none",
            };
        }
        case "command-rejected": {
            const commands = s.commands;
            if (!commands) return { ...s, reason: "stale-owner" };
            const pending = commands.pending;
            if (
                pending === null ||
                pending.id !== (event.id ?? "0") ||
                pending.result !== "sent"
            ) {
                return { ...s, reason: "stale-command" };
            }
            return {
                ...s,
                commands: {
                    ...commands,
                    pending: { ...pending, result: "rejected" },
                    seekTarget: null,
                },
            };
        }
        case "disconnect":
            return viaOwner(s, { op: "disconnect", identity: s.owner.owner }, (it) => ({
                ...it,
                link: "idle",
                owner: ownerAtLastPosition(it),
                observed: null,
                mediaSession: null,
                commands: null,
                notice: "receiver-continues",
                effect: "detach",
            }));
        case "stop":
            return beginStop(s, "end");
        case "play-here":
            return beginStop(s, "here");
        case "retry-stop":
            return s.stop === "unknown"
                ? beginStop(s, s.stopPurpose ?? "end")
                : { ...s, reason: "stale-stop" };
        case "stop-timeout":
            return s.stop !== "sent"
                ? { ...s, reason: "stale-stop" }
                : stopUnconfirmed(s);
        case "cleanup-done":
            return s.cleanup === "pending"
                ? { ...s, cleanup: "done" }
                : { ...s, reason: "stale-cleanup" };
        case "resume-here":
            return viaOwner(
                s,
                {
                    op: "resume-here",
                    identity: event.identity ?? null,
                    confirmed: event.confirmed ?? false,
                },
                (after) => ({
                    ...after,
                    owner: {
                        ...after.owner,
                        intent: {
                            ...after.owner.intent,
                            paused: after.returnPaused ?? after.owner.intent.paused,
                            ticks: after.returnTicks ?? after.owner.intent.ticks,
                        },
                    },
                    link: after.link === "connected" ? "connected" : "idle",
                    mediaSession: null,
                    commands: null,
                    stop: s.stop === "unknown" ? "unknown" : "none",
                    recovery: null,
                }),
            );
        case "report": {
            const target = event.identity ?? s.owner.owner;
            if (
                s.owner.owner.kind === "cast" &&
                (s.link !== "connected" || s.observed === null)
            ) {
                return { ...s, reason: "not-attached" };
            }
            if (
                s.owner.owner.kind === "cast" &&
                s.observed &&
                unplayed(s.observed)
            ) {
                return { ...s, reason: "not-started" };
            }
            return viaOwner(
                s,
                { op: "report", identity: target, sequence: event.sequence ?? "0" },
                (it) => it,
            );
        }
        case "viewer-switch":
        case "replace":
            return viaOwner(
                s,
                {
                    op: event.op,
                    identity: event.identity ?? null,
                    intent: event.intent ?? undefined,
                },
                (it) => ({
                    ...it,
                    link: "idle",
                    mediaSession: null,
                    observed: null,
                    commands: null,
                    stop: "none",
                    stopPurpose: null,
                    effect: "detach",
                }),
            );
        default:
            throw new Error(`Unknown cast-handoff operation: ${event.op}`);
    }
}
