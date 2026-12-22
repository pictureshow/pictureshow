/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
import { defaultCommandState, reduceCommand } from "./control";
import type { RemoteNowPlaying, RemoteTarget } from "./remote-targets";

const SEEK_EARLY_TICKS = 10_000_000n;
const SEEK_LATE_TICKS = 60_000_000n;
const MAX_I64_STR = "9223372036854775807";

export type RemoteFollowUp = {
    id: string;
    op: string;
    sentAtMs: string;
    baselineItem: string | null;
    audio: number | null;
    subtitle: number | null;
    volume: number | null;
    result: string;
};

export type RemoteControllerState = {
    server: string;
    viewer: string;
    phase: string;
    generation: string;
    target: RemoteTarget | null;
    replacement: string | null;
    command: Record<string, any> | null;
    followUp: RemoteFollowUp | null;
    effect: string;
    rejection: string | null;
};

export type RemoteControllerEvent = {
    op: string;
    target?: Partial<RemoteTarget> | null;
    targets?: Partial<RemoteTarget>[];
    nowMs?: string | number;
    id?: string | number;
    value?: string | null;
    entry?: string | null;
    index?: number | null;
    level?: number | null;
    status?: number;
    server?: string | null;
    viewer?: string | null;
};

const TargetTransport = ["play", "pause", "seek", "stop", "play-now"];
const FollowUps = new Set([
    "next",
    "previous",
    "audio",
    "subtitle",
    "volume",
    "queue",
]);

function dec(v: string | number | bigint | undefined): string {
    return BigInt(v ?? 0).toString();
}

function normNow(n?: Partial<RemoteNowPlaying> | null): RemoteNowPlaying | null {
    if (!n) return null;
    return {
        item: n.item ?? "",
        title: n.title ?? null,
        durationTicks: dec(n.durationTicks),
        positionTicks: dec(n.positionTicks),
        paused: Boolean(n.paused),
        canSeek: Boolean(n.canSeek),
        audio: n.audio ?? null,
        subtitle: n.subtitle ?? null,
        volume: n.volume ?? null,
        muted: Boolean(n.muted),
        tracks: [...(n.tracks ?? [])],
    };
}

function normTarget(t?: Partial<RemoteTarget> | null): RemoteTarget | null {
    if (!t) return null;
    return {
        session: t.session ?? "",
        device: t.device ?? "",
        name: t.name ?? "",
        client: t.client ?? "",
        viewer: t.viewer ?? null,
        viewerName: t.viewerName ?? null,
        sameViewer: Boolean(t.sameViewer),
        duplicateName: Boolean(t.duplicateName),
        commands: [...(t.commands ?? [])],
        now: normNow(t.now),
    };
}

function normFollowUp(f?: Partial<RemoteFollowUp> | null): RemoteFollowUp | null {
    if (!f) return null;
    return {
        id: dec(f.id),
        op: f.op ?? "",
        sentAtMs: dec(f.sentAtMs),
        baselineItem: f.baselineItem ?? null,
        audio: f.audio ?? null,
        subtitle: f.subtitle ?? null,
        volume: f.volume ?? null,
        result: f.result ?? "sent",
    };
}

function normState(
    state: Partial<RemoteControllerState> & { server: string; viewer: string },
): RemoteControllerState {
    return {
        server: state.server,
        viewer: state.viewer,
        phase: state.phase ?? "detached",
        generation: dec(state.generation),
        target: normTarget(state.target),
        replacement: state.replacement ?? null,
        command: state.command ? defaultCommandState(state.command) : null,
        followUp: normFollowUp(state.followUp),
        effect: "none",
        rejection: null,
    };
}

function targetIdentity(
    server: string,
    target: RemoteTarget,
    generation: string,
) {
    return {
        server,
        viewer: target.viewer ?? "shared",
        device: target.device,
        session: target.session,
        generation,
        kind: "jellyfin",
    };
}

function syncFrom(
    command: Record<string, any>,
    now: RemoteNowPlaying | null,
): Record<string, any> {
    const duration =
        now && BigInt(now.durationTicks) > 0n
            ? now.durationTicks
            : MAX_I64_STR;
    return {
        ...command,
        capabilities:
            now?.canSeek === false
                ? TargetTransport.filter((c) => c !== "seek")
                : [...TargetTransport],
        durationTicks: duration,
        observed: {
            entry: now?.item ?? null,
            ticks: now?.positionTicks ?? "0",
            paused: now?.paused ?? true,
        },
    };
}

function unresolved(f: RemoteFollowUp | null): RemoteFollowUp | null {
    return f && f.result === "sent" ? { ...f, result: "unknown" } : f;
}

function disconnected(command: Record<string, any>): Record<string, any> {
    const settled =
        command.pending && command.pending.result !== "sent"
            ? command.pending
            : null;
    const next = reduceCommand(command, {
        op: "disconnect",
        owner: command.owner,
    });
    return {
        ...next,
        effect: "none",
        pending:
            settled ??
            (next.pending ? { ...next.pending, result: "unknown" } : null),
    };
}

function lost(
    s: RemoteControllerState,
    phase: string,
    replacement: string | null = null,
): RemoteControllerState {
    return {
        ...s,
        phase,
        replacement,
        followUp: unresolved(s.followUp),
        command: s.command ? disconnected(s.command) : null,
    };
}

function tick(
    s: RemoteControllerState,
    event: RemoteControllerEvent,
): RemoteControllerState {
    const command = s.command;
    if (!command) return s;
    const nowMs = dec(event.nowMs);
    const pending = command.pending;
    const expired = pending
        ? reduceCommand(command, {
              op: "timeout",
              owner: command.owner,
              id: pending.id,
              nowMs,
          })
        : command;
    const follow =
        s.followUp &&
        s.followUp.result === "sent" &&
        BigInt(nowMs) - BigInt(s.followUp.sentAtMs) >= 5_000n
            ? { ...s.followUp, result: "unknown" }
            : s.followUp;
    return {
        ...s,
        command: { ...expired, effect: "none" },
        followUp: follow,
        effect: expired.effect === "refresh" ? "refresh" : s.effect,
    };
}

function refresh(
    s: RemoteControllerState,
    event: RemoteControllerEvent,
): RemoteControllerState {
    const attached = s.target;
    if (!attached) return s;
    const targets = (event.targets ?? []).map((t) => normTarget(t)!);
    const sameDevice =
        targets.find(
            (t) => t.device === attached.device && t.viewer === attached.viewer,
        ) ?? null;
    const row =
        sameDevice && sameDevice.session === attached.session
            ? sameDevice
            : null;
    if (s.phase !== "attached") {
        if (s.phase === "denied" || s.phase === "detached") return s;
        return sameDevice
            ? { ...s, phase: "target-restarted", replacement: sameDevice.session }
            : { ...s, phase: "target-gone", replacement: null };
    }
    if (!row) {
        return lost(
            s,
            sameDevice ? "target-restarted" : "target-gone",
            sameDevice?.session ?? null,
        );
    }
    const command = s.command!;
    const now = row.now;
    const ticks = now?.positionTicks ?? "0";
    const owner = command.owner;
    let updated: Record<string, any>;
    if (!command.fresh) {
        updated = {
            ...reduceCommand(
                { ...command, durationTicks: MAX_I64_STR },
                {
                    op: "refresh",
                    owner,
                    value: ticks,
                    entry: now?.item ?? null,
                    ...(now ? { paused: now.paused } : {}),
                    capabilities: [...TargetTransport],
                },
            ),
            effect: "none",
        };
    } else if (command.pending?.result === "sent") {
        const pending = command.pending;
        let confirmedSeek: string | null = null;
        if (pending.ticks != null && now) {
            const p = BigInt(pending.ticks);
            const pos = BigInt(now.positionTicks);
            if (pos >= p - SEEK_EARLY_TICKS && pos <= p + SEEK_LATE_TICKS) {
                confirmedSeek = pending.ticks;
            }
        }
        const observeEvent: Record<string, unknown> = {
            op: "observe",
            owner,
            id: pending.id,
            nowMs: dec(event.nowMs),
            value: confirmedSeek ?? ticks,
            entry: now?.item ?? null,
        };
        if (now !== null) observeEvent.paused = now.paused;
        else if (pending.stopped === true) observeEvent.paused = true;
        if (pending.stopped === true) observeEvent.stopped = now === null;
        updated = reduceCommand(
            { ...command, durationTicks: MAX_I64_STR },
            observeEvent,
        );
    } else {
        updated = command;
    }

    let follow = s.followUp;
    if (follow && follow.result === "sent") {
        let done = false;
        if (follow.op === "next" || follow.op === "previous") {
            done =
                now !== null &&
                (follow.baselineItem === null ||
                    now.item !== follow.baselineItem);
        } else if (follow.op === "audio") {
            done = (now?.audio ?? null) === follow.audio;
        } else if (follow.op === "subtitle") {
            done = (now?.subtitle ?? null) === follow.subtitle;
        } else if (follow.op === "volume") {
            done = (now?.volume ?? null) === follow.volume;
        }
        if (done) follow = { ...follow, result: "confirmed" };
    }

    const ticked = tick(
        {
            ...s,
            target: row,
            command: syncFrom(
                { ...updated, effect: "none", rejection: null },
                now,
            ),
            followUp: follow,
        },
        event,
    );
    return updated.effect === "refresh"
        ? { ...ticked, effect: "refresh" }
        : ticked;
}

function intent(
    s: RemoteControllerState,
    event: RemoteControllerEvent,
): RemoteControllerState {
    if (s.phase !== "attached") {
        return {
            ...s,
            rejection: s.phase === "denied" ? "denied" : "not-attached",
        };
    }
    const command = s.command!;
    const op = event.value!;
    const id = dec(event.id);
    const nowMs = dec(event.nowMs);
    if (!FollowUps.has(op)) {
        const intentEvent: Record<string, unknown> = {
            op: "intent",
            owner: command.owner,
            id,
            nowMs,
            value: op,
        };
        if (event.entry !== undefined && event.entry !== null) {
            intentEvent.entry = event.entry;
        }
        const next = reduceCommand(command, intentEvent);
        return {
            ...s,
            command: next,
            effect: next.effect,
            rejection: next.rejection,
        };
    }
    if (!command.authorized) return { ...s, rejection: "denied" };
    if (!command.fresh) return { ...s, rejection: "refresh-required" };
    if (BigInt(id) <= BigInt(command.sequence)) {
        return { ...s, rejection: "stale-command" };
    }
    const required =
        op === "audio"
            ? "SetAudioStreamIndex"
            : op === "subtitle"
              ? "SetSubtitleStreamIndex"
              : op === "volume"
                ? "SetVolume"
                : null;
    if (required && !s.target!.commands.includes(required)) {
        return { ...s, rejection: "unsupported" };
    }
    return {
        ...s,
        command: { ...command, sequence: id },
        followUp: {
            id,
            op,
            sentAtMs: nowMs,
            baselineItem: command.observed.entry ?? null,
            audio: op === "audio" ? (event.index ?? null) : null,
            subtitle: op === "subtitle" ? (event.index ?? null) : null,
            volume: op === "volume" ? (event.level ?? null) : null,
            result: "sent",
        },
        effect: "dispatch",
    };
}

function sent(
    s: RemoteControllerState,
    event: RemoteControllerEvent,
): RemoteControllerState {
    const command = s.command;
    if (!command) return s;
    const id = dec(event.id);
    const current = command.pending?.id === id || s.followUp?.id === id;
    if (!current) return s;
    const status = event.status ?? 0;
    if (status >= 200 && status <= 299) return s;
    if (status === 401) {
        return normState({
            server: s.server,
            viewer: s.viewer,
            phase: "signed-out",
            generation: (BigInt(s.generation) + 1n).toString(),
        });
    }
    if (status === 403) {
        return {
            ...s,
            phase: "denied",
            command: reduceCommand(command, {
                op: "denied",
                owner: command.owner,
            }),
            followUp: unresolved(s.followUp),
        };
    }
    if (status === 404) return lost(s, "target-gone");
    const settled =
        command.pending?.id === id && command.pending.result === "sent"
            ? {
                  ...command,
                  pending: { ...command.pending, result: "unknown" },
              }
            : command;
    return {
        ...s,
        command: { ...settled, fresh: false, seekTarget: null },
        followUp:
            s.followUp?.id === id ? unresolved(s.followUp) : s.followUp,
        effect: "refresh",
    };
}

function answer(
    s: RemoteControllerState,
    event: RemoteControllerEvent,
): RemoteControllerState {
    const command = s.command;
    if (!command) return s;
    const status = event.status ?? 0;
    if (status === 401) {
        return normState({
            server: s.server,
            viewer: s.viewer,
            phase: "signed-out",
            generation: (BigInt(s.generation) + 1n).toString(),
        });
    }
    if (status === 403) {
        return {
            ...s,
            phase: "denied",
            command: reduceCommand(command, {
                op: "denied",
                owner: command.owner,
            }),
            followUp: unresolved(s.followUp),
        };
    }
    if (status === 404) return lost(s, "target-gone");
    return s;
}

export function reduceRemoteController(
    state: Partial<RemoteControllerState> & { server: string; viewer: string },
    event: RemoteControllerEvent,
): RemoteControllerState {
    const s = normState(state);
    switch (event.op) {
        case "attach": {
            const target = normTarget(event.target)!;
            const generation = (BigInt(s.generation) + 1n).toString();
            const cmd = defaultCommandState({
                owner: targetIdentity(s.server, target, generation),
                capabilities: [...TargetTransport],
            });
            return {
                ...s,
                phase: "attached",
                generation,
                target,
                replacement: null,
                followUp: null,
                command: syncFrom(cmd, target.now),
            };
        }
        case "detach":
            return {
                ...s,
                phase: "detached",
                target: null,
                replacement: null,
                command: null,
                followUp: null,
            };
        case "account":
            if (event.server === s.server && event.viewer === s.viewer) {
                return s;
            }
            return normState({
                server: event.server!,
                viewer: event.viewer!,
                generation: (BigInt(s.generation) + 1n).toString(),
            });
        case "refresh":
            return refresh(s, event);
        case "resume": {
            if (!s.command) return s;
            return {
                ...s,
                command: disconnected(s.command),
                followUp: unresolved(s.followUp),
                effect: s.phase === "detached" ? "none" : "refresh",
            };
        }
        case "signed-out":
            return normState({
                server: s.server,
                viewer: s.viewer,
                phase: "signed-out",
                generation: (BigInt(s.generation) + 1n).toString(),
            });
        case "intent":
            return intent(s, event);
        case "sent":
            return sent(s, event);
        case "answer":
            return answer(s, event);
        case "tick":
            return tick(s, event);
        default:
            throw new Error(`Unknown remote-controller operation: ${event.op}`);
    }
}
