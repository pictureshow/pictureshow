/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
import type { SyncCommandLike } from "./sync-timing";

const MIN_I64 = -9223372036854775808n;
const MAX_I64 = 9223372036854775807n;

export type SyncGroup = {
    id: string;
    name: string;
    state: string;
    participants: string[];
    lastUpdatedTicks: bigint;
};

export type SyncQueueEntry = {
    itemId: string;
    playlistItemId: string;
};

export type SyncQueue = {
    entries: SyncQueueEntry[];
    currentIndex: number;
    startPositionTicks: bigint;
    isPlaying: boolean;
    repeatMode: string;
    shuffleMode: string;
    lastUpdateTicks: bigint;
};

export function syncQueueCurrent(
    queue: SyncQueue | null | undefined,
): SyncQueueEntry | null {
    if (!queue) return null;
    return queue.entries[queue.currentIndex] ?? null;
}

export type SyncCommand = SyncCommandLike;

export type SyncEvent =
    | { kind: "Joined"; groupId: string; messageId: string | null; group: SyncGroup }
    | { kind: "Queue"; groupId: string; messageId: string | null; queue: SyncQueue }
    | { kind: "State"; groupId: string; messageId: string | null; state: string; reason: string }
    | { kind: "Participant"; groupId: string; messageId: string | null; name: string; joined: boolean }
    | { kind: "Left"; groupId: string; messageId: string | null }
    | { kind: "Denied"; groupId: string | null; messageId: string | null; reason: string }
    | { kind: "Command"; groupId: string; messageId: string | null; command: SyncCommand }
    | { kind: "Invalid"; groupId: string | null; messageId: string | null };

const SYNC_STATES = new Set(["Idle", "Waiting", "Paused", "Playing"]);
const SYNC_COMMANDS = new Set(["Unpause", "Pause", "Seek", "Stop"]);
const REPEAT_MODES = new Set(["RepeatNone", "RepeatOne", "RepeatAll"]);
const SHUFFLE_MODES = new Set(["Sorted", "Shuffle"]);
const DENIED_TYPES = new Set([
    "NotInGroup",
    "GroupDoesNotExist",
    "LibraryAccessDenied",
    "CreateGroupDenied",
    "JoinGroupDenied",
]);

type RawNum = { readonly __rawNum: string };
function isRawNum(v: unknown): v is RawNum {
    return typeof v === "object" && v !== null && "__rawNum" in v;
}
function isObj(v: unknown): v is Record<string, unknown> {
    return typeof v === "object" && v !== null && !Array.isArray(v) && !isRawNum(v);
}

function primitiveContent(v: unknown): string | null {
    if (v === undefined || v === null) return null;
    if (typeof v === "string") return v;
    if (isRawNum(v)) return v.__rawNum;
    if (typeof v === "number" || typeof v === "boolean") return String(v);
    return null;
}

function getText(obj: Record<string, unknown>, name: string): string | null {
    return primitiveContent(obj[name]);
}

function reqText(obj: Record<string, unknown>, name: string): string {
    const v = getText(obj, name);
    if (v === null || !v.trim()) throw new Error(`Missing ${name}`);
    return v;
}

function getLong(obj: Record<string, unknown>, name: string): bigint | null {
    const raw = primitiveContent(obj[name]);
    if (raw === null || !/^-?\d+$/.test(raw)) return null;
    const n = BigInt(raw);
    if (n < MIN_I64 || n > MAX_I64) return null;
    return n;
}

function getInt(obj: Record<string, unknown>, name: string): number {
    const n = getLong(obj, name);
    if (n === null || n < -2147483648n || n > 2147483647n) {
        throw new Error(`Missing int ${name}`);
    }
    return Number(n);
}

function getFlag(obj: Record<string, unknown>, name: string): boolean {
    const raw = primitiveContent(obj[name]);
    if (raw === "true") return true;
    if (raw === "false") return false;
    throw new Error(`Missing boolean ${name}`);
}

function getObj(obj: Record<string, unknown>, name: string): Record<string, unknown> {
    const v = obj[name];
    if (!isObj(v)) throw new Error(`Missing object ${name}`);
    return v;
}

export function syncTimestampTicks(text: string): bigint | null {
    const match =
        /^(\d{4})-(\d{2})-(\d{2})T(\d{2}):(\d{2}):(\d{2})(?:\.(\d{1,7}))?(Z|[+-]\d{2}:\d{2})$/.exec(
            text,
        );
    if (!match) return null;
    const year = Number(match[1]);
    const month = Number(match[2]);
    const day = Number(match[3]);
    const hour = Number(match[4]);
    const minute = Number(match[5]);
    const second = Number(match[6]);
    if (
        year < 1 ||
        year > 9999 ||
        month < 1 ||
        month > 12 ||
        hour < 0 ||
        hour > 23 ||
        minute < 0 ||
        minute > 59 ||
        second < 0 ||
        second > 59
    ) {
        return null;
    }
    const leap = year % 4 === 0 && (year % 100 !== 0 || year % 400 === 0);
    const monthDays = [
        31,
        leap ? 29 : 28,
        31,
        30,
        31,
        30,
        31,
        31,
        30,
        31,
        30,
        31,
    ];
    if (day < 1 || day > monthDays[month - 1]) return null;
    const prevYear = BigInt(year - 1);
    let priorMonthDays = 0;
    for (let i = 0; i < month - 1; i++) priorMonthDays += monthDays[i];
    const days =
        prevYear * 365n +
        prevYear / 4n -
        prevYear / 100n +
        prevYear / 400n +
        BigInt(priorMonthDays + day - 1) -
        719162n;
    const zone = match[8];
    let offsetSeconds = 0n;
    if (zone !== "Z") {
        const zh = Number(zone.slice(1, 3));
        const zm = Number(zone.slice(4, 6));
        if (zh < 0 || zh > 23 || zm < 0 || zm > 59) return null;
        offsetSeconds = BigInt(zh * 3600 + zm * 60) * (zone[0] === "-" ? -1n : 1n);
    }
    const frac = BigInt((match[7] ?? "").padEnd(7, "0"));
    return (
        (days * 86400n +
            BigInt(hour * 3600 + minute * 60 + second) -
            offsetSeconds) *
            10_000_000n +
        frac
    );
}

export function syncTimestampMillis(text: string): bigint | null {
    const ticks = syncTimestampTicks(text);
    if (ticks === null) return null;
    return ticks >= 0n ? ticks / 10_000n : (ticks - 9999n) / 10_000n;
}

export function syncEmptyGroupId(value: string): boolean {
    return value.length > 0 && /^[0-]+$/.test(value);
}

export function parseSyncGroup(value: Record<string, unknown>): SyncGroup {
    const id = reqText(value, "GroupId");
    const name = getText(value, "GroupName");
    if (name === null) throw new Error("Missing group name");
    const state = reqText(value, "State");
    if (!SYNC_STATES.has(state)) throw new Error("Invalid state");
    const rawParticipants = value.Participants;
    if (!Array.isArray(rawParticipants)) throw new Error("Missing participants");
    const participants: string[] = [];
    for (const p of rawParticipants) {
        if (typeof p !== "string") throw new Error("Invalid participant");
        participants.push(p);
    }
    const updated = syncTimestampTicks(reqText(value, "LastUpdatedAt"));
    if (updated === null) throw new Error("Invalid LastUpdatedAt");
    return { id, name, state, participants, lastUpdatedTicks: updated };
}

export function parseSyncQueue(value: Record<string, unknown>): SyncQueue {
    const rawPlaylist = value.Playlist;
    if (!Array.isArray(rawPlaylist)) throw new Error("Missing playlist");
    const entries: SyncQueueEntry[] = [];
    const seenIds = new Set<string>();
    for (const row of rawPlaylist) {
        if (!isObj(row)) throw new Error("Invalid entry");
        const itemId = reqText(row, "ItemId");
        const playlistItemId = reqText(row, "PlaylistItemId");
        if (seenIds.has(playlistItemId)) throw new Error("Duplicate playlistItemId");
        seenIds.add(playlistItemId);
        entries.push({ itemId, playlistItemId });
    }
    const index = getInt(value, "PlayingItemIndex");
    if (entries.length === 0) {
        if (index !== -1 && index !== 0) throw new Error("Invalid empty index");
    } else if (index < 0 || index >= entries.length) {
        throw new Error("Invalid playing index");
    }
    const startPositionTicks = getLong(value, "StartPositionTicks");
    if (startPositionTicks === null || startPositionTicks < 0n) {
        throw new Error("Invalid StartPositionTicks");
    }
    const isPlaying = getFlag(value, "IsPlaying");
    const repeatMode = reqText(value, "RepeatMode");
    if (!REPEAT_MODES.has(repeatMode)) throw new Error("Invalid repeat mode");
    const shuffleMode = reqText(value, "ShuffleMode");
    if (!SHUFFLE_MODES.has(shuffleMode)) throw new Error("Invalid shuffle mode");
    const lastUpdateTicks = syncTimestampTicks(reqText(value, "LastUpdate"));
    if (lastUpdateTicks === null) throw new Error("Invalid LastUpdate");
    return {
        entries,
        currentIndex: index,
        startPositionTicks,
        isPlaying,
        repeatMode,
        shuffleMode,
        lastUpdateTicks,
    };
}

export function parseSyncMessage(text: string): SyncEvent | null {
    let id: string | null = null;
    let group: string | null = null;
    let recognized = false;
    try {
        const envelope = (
            JSON.parse as (
                t: string,
                reviver: (k: string, v: unknown, ctx?: { source?: string }) => unknown,
            ) => unknown
        )(text, (_k, v, ctx) =>
            typeof v === "number" && ctx?.source !== undefined
                ? ({ __rawNum: ctx.source } satisfies RawNum)
                : v,
        );
        if (!isObj(envelope)) return null;
        const type = getText(envelope, "MessageType");
        if (type !== "SyncPlayCommand" && type !== "SyncPlayGroupUpdate") {
            return null;
        }
        recognized = true;
        const rawId = getText(envelope, "MessageId");
        id = rawId && rawId.trim().length > 0 ? rawId : null;
        const data = getObj(envelope, "Data");
        const rawGroup = getText(data, "GroupId");
        group =
            rawGroup && rawGroup.trim().length > 0 && !syncEmptyGroupId(rawGroup)
                ? rawGroup
                : null;
        if (type === "SyncPlayCommand") {
            if (!group) throw new Error("Missing GroupId");
            const command = reqText(data, "Command");
            if (!SYNC_COMMANDS.has(command)) throw new Error("Invalid command");
            const ticks = getLong(data, "PositionTicks");
            if (ticks !== null && ticks < 0n) throw new Error("Negative ticks");
            if (command !== "Stop" && ticks === null) {
                throw new Error("Missing PositionTicks");
            }
            const whenText = reqText(data, "When");
            const whenMs = syncTimestampMillis(whenText);
            const whenTicks = syncTimestampTicks(whenText);
            const emittedAtTicks = syncTimestampTicks(reqText(data, "EmittedAt"));
            if (whenMs === null || whenTicks === null || emittedAtTicks === null) {
                throw new Error("Bad timestamp");
            }
            return {
                kind: "Command",
                groupId: group,
                messageId: id,
                command: {
                    groupId: group,
                    playlistItemId: reqText(data, "PlaylistItemId"),
                    command,
                    whenMs,
                    positionTicks: ticks,
                    emittedAtTicks,
                    whenTicks,
                },
            };
        }
        const updateType = reqText(data, "Type");
        if (DENIED_TYPES.has(updateType)) {
            return {
                kind: "Denied",
                groupId: group,
                messageId: id,
                reason: updateType,
            };
        }
        if (!group) throw new Error("Missing GroupId");
        switch (updateType) {
            case "GroupJoined": {
                const info = parseSyncGroup(getObj(data, "Data"));
                if (info.id !== group) throw new Error("Mismatched GroupId");
                return { kind: "Joined", groupId: group, messageId: id, group: info };
            }
            case "PlayQueue":
                return {
                    kind: "Queue",
                    groupId: group,
                    messageId: id,
                    queue: parseSyncQueue(getObj(data, "Data")),
                };
            case "StateUpdate": {
                const st = getObj(data, "Data");
                const state = reqText(st, "State");
                if (!SYNC_STATES.has(state)) throw new Error("Invalid state");
                const reason = reqText(st, "Reason");
                return { kind: "State", groupId: group, messageId: id, state, reason };
            }
            case "UserJoined":
            case "UserLeft": {
                const name = data.Data;
                if (typeof name !== "string") throw new Error("Missing user name");
                return {
                    kind: "Participant",
                    groupId: group,
                    messageId: id,
                    name,
                    joined: updateType === "UserJoined",
                };
            }
            case "GroupLeft":
                return { kind: "Left", groupId: group, messageId: id };
            default:
                return { kind: "Invalid", groupId: group, messageId: id };
        }
    } catch {
        return recognized
            ? { kind: "Invalid", groupId: group, messageId: id }
            : null;
    }
}

export type SyncMembership = {
    generation: bigint;
    groupId: string | null;
    phase: string;
    group: SyncGroup | null;
    queue: SyncQueue | null;
    command: SyncCommand | null;
    lastCommandTicks: bigint | null;
    lastAcceptedCommand: SyncCommand | null;
    observedState: string | null;
    seenMessageIds: string[];
    notice: string | null;
};

export function createSyncMembership(
    init: Partial<SyncMembership> = {},
): SyncMembership {
    return {
        generation: init.generation ?? 0n,
        groupId: init.groupId ?? null,
        phase: init.phase ?? "Idle",
        group: init.group ?? null,
        queue: init.queue ?? null,
        command: init.command ?? null,
        lastCommandTicks: init.lastCommandTicks ?? null,
        lastAcceptedCommand: init.lastAcceptedCommand ?? null,
        observedState: init.observedState ?? null,
        seenMessageIds: [...(init.seenMessageIds ?? [])],
        notice: init.notice ?? null,
    };
}

export function syncMembershipActive(state: SyncMembership): boolean {
    return (
        state.phase !== "Leaving" &&
        state.phase !== "Error" &&
        (state.groupId !== null ||
            state.phase === "Joining" ||
            state.phase === "Reconnecting")
    );
}

export function syncMembershipHasSnapshot(state: SyncMembership): boolean {
    return state.group !== null && state.queue !== null;
}

export function syncMembershipCanSelectSource(state: SyncMembership): boolean {
    return (
        syncMembershipActive(state) &&
        state.group !== null &&
        state.phase !== "Joining" &&
        state.phase !== "Reconnecting" &&
        (syncMembershipHasSnapshot(state) || state.phase === "Idle")
    );
}

export function syncReportsReadiness(
    phase: string,
    currentEntryId: string,
    stoppedEntryId: string | null | undefined,
): boolean {
    return phase !== "Idle" || currentEntryId !== stoppedEntryId;
}

export type SyncReadinessState = {
    entryId: string | null;
    ready: boolean | null;
};

export function syncReadinessAfterPositionApplied(
    state: SyncReadinessState,
    positionChanged: boolean,
): SyncReadinessState {
    return positionChanged ? { ...state, ready: null } : state;
}

export function syncReadinessObserve(
    state: SyncReadinessState,
    currentEntryId: string,
    currentReady: boolean,
): { state: SyncReadinessState; report: boolean } {
    return {
        state: { entryId: currentEntryId, ready: currentReady },
        report: state.entryId !== currentEntryId || state.ready !== currentReady,
    };
}

export function syncRendererOwnsEntry(
    pendingEntryId: string | null | undefined,
    renderedEntryId: string | null | undefined,
    currentEntryId: string,
): boolean {
    return pendingEntryId == null || renderedEntryId === currentEntryId;
}

export function syncOpenMatches(
    openGeneration: bigint | number,
    currentGeneration: bigint | number,
    openEntryId: string,
    currentEntryId: string | null | undefined,
    openItemId: string,
    currentItemId: string | null | undefined,
): boolean {
    return (
        BigInt(openGeneration) === BigInt(currentGeneration) &&
        openEntryId === currentEntryId &&
        openItemId === currentItemId
    );
}

export function beginSyncJoin(
    state: SyncMembership,
    groupId: string | null = null,
): SyncMembership {
    return createSyncMembership({
        generation: state.generation + 1n,
        groupId,
        phase: "Joining",
    });
}

export function leaveSync(state: SyncMembership): SyncMembership {
    return createSyncMembership({ generation: state.generation + 1n });
}

export function recoverSync(
    state: SyncMembership,
    notice = "Synchronization needs a fresh group snapshot.",
): SyncMembership {
    return {
        ...state,
        phase: "Reconnecting",
        queue: null,
        command: null,
        notice,
    };
}

function sameCommandIgnoringEmitted(a: SyncCommand, b: SyncCommand): boolean {
    return (
        a.groupId === b.groupId &&
        a.playlistItemId === b.playlistItemId &&
        a.command === b.command &&
        a.whenMs === b.whenMs &&
        a.positionTicks === b.positionTicks &&
        a.whenTicks === b.whenTicks
    );
}

export function reduceSyncEvent(
    state: SyncMembership,
    event: SyncEvent,
    generation: bigint,
): SyncMembership {
    if (generation !== state.generation || !syncMembershipActive(state)) {
        return state;
    }
    if (
        state.groupId !== null &&
        event.groupId !== null &&
        state.groupId !== event.groupId
    ) {
        return state;
    }
    if (
        event.messageId !== null &&
        state.seenMessageIds.includes(event.messageId)
    ) {
        return state;
    }
    const seen =
        event.messageId !== null
            ? [...state.seenMessageIds, event.messageId]
            : state.seenMessageIds;
    const next: SyncMembership = { ...state, seenMessageIds: seen, command: null };
    const hasSnapshot = syncMembershipHasSnapshot(state);

    switch (event.kind) {
        case "Joined":
            if (
                state.group !== null &&
                event.group.lastUpdatedTicks < state.group.lastUpdatedTicks
            ) {
                return recoverSync(next);
            }
            return {
                ...next,
                groupId: event.groupId,
                group: {
                    ...event.group,
                    state: state.observedState ?? event.group.state,
                },
                phase:
                    state.queue === null
                        ? "Joining"
                        : (state.observedState ?? event.group.state),
                notice: null,
            };

        case "Queue":
            if (
                state.queue !== null &&
                event.queue.lastUpdateTicks < state.queue.lastUpdateTicks
            ) {
                return recoverSync(next);
            }
            return {
                ...next,
                groupId: event.groupId,
                queue: event.queue,
                phase:
                    state.group === null
                        ? "Joining"
                        : (state.observedState ?? state.group.state),
                notice: null,
            };

        case "State":
            return {
                ...next,
                observedState: event.state,
                group: state.group
                    ? { ...state.group, state: event.state }
                    : null,
                phase: hasSnapshot ? event.state : "Joining",
            };

        case "Participant":
            return {
                ...next,
                group: state.group
                    ? {
                          ...state.group,
                          participants: event.joined
                              ? [...new Set([...state.group.participants, event.name])]
                              : state.group.participants.filter(
                                    (p) => p !== event.name,
                                ),
                      }
                    : null,
            };

        case "Command": {
            const cmd = event.command;
            if (
                state.lastCommandTicks !== null &&
                cmd.emittedAtTicks < state.lastCommandTicks
            ) {
                const previous = state.lastAcceptedCommand;
                if (
                    hasSnapshot &&
                    previous !== null &&
                    sameCommandIgnoringEmitted(cmd, previous)
                ) {
                    return next;
                }
                return recoverSync(next);
            }
            if (
                cmd.command === "Stop" &&
                state.group !== null &&
                state.queue === null
            ) {
                return {
                    ...next,
                    command: cmd,
                    lastCommandTicks: cmd.emittedAtTicks,
                    lastAcceptedCommand: cmd,
                    phase: "Idle",
                };
            }
            if (!hasSnapshot) return recoverSync(next);
            if (cmd.emittedAtTicks < state.queue!.lastUpdateTicks) return next;
            if (
                cmd.playlistItemId !==
                syncQueueCurrent(state.queue)?.playlistItemId
            ) {
                return recoverSync(next);
            }
            const phase =
                cmd.command === "Unpause"
                    ? "Playing"
                    : cmd.command === "Stop"
                      ? "Idle"
                      : cmd.command === "Pause"
                        ? "Paused"
                        : state.phase;
            return {
                ...next,
                command: cmd,
                lastCommandTicks: cmd.emittedAtTicks,
                lastAcceptedCommand: cmd,
                phase,
            };
        }

        case "Left":
            return leaveSync(next);

        case "Denied":
            return {
                ...next,
                phase: "Error",
                queue: null,
                notice:
                    event.reason === "LibraryAccessDenied"
                        ? "This viewer cannot access the group's media. Leave or ask the server administrator for access."
                        : event.reason === "GroupDoesNotExist" ||
                            event.reason === "NotInGroup"
                          ? "This group is no longer available. Choose a group again."
                          : "This viewer is not allowed to create or join this group.",
            };

        case "Invalid":
            return recoverSync(next);
    }
}

export type SyncAccessNotice =
    | "UNKNOWN"
    | "CHECKING"
    | "UNAVAILABLE"
    | "DENIED"
    | "ALLOWED";

export type SyncAccessPresentation = {
    notice: SyncAccessNotice;
    canJoin: boolean;
    canCreate: boolean;
    canRefresh: boolean;
};

export function syncAccessPresentation(
    policy: string,
    known: boolean,
    busy: boolean,
    failed: boolean,
): SyncAccessPresentation {
    const confirmed = known && !failed;
    const canJoin =
        confirmed &&
        (policy === "CreateAndJoinGroups" || policy === "JoinGroups");
    let notice: SyncAccessNotice;
    if (failed) notice = "UNAVAILABLE";
    else if (!known && busy) notice = "CHECKING";
    else if (!known) notice = "UNKNOWN";
    else if (policy === "None") notice = "DENIED";
    else if (canJoin) notice = "ALLOWED";
    else notice = "UNAVAILABLE";
    return {
        notice,
        canJoin,
        canCreate: confirmed && policy === "CreateAndJoinGroups",
        canRefresh: !busy,
    };
}

export type SyncGroupListState =
    | "LOADING"
    | "FAILED"
    | "EMPTY"
    | "GROUPS"
    | "HIDDEN";

export function syncGroupList(
    accessAllowed: boolean,
    policy: string,
    busy: boolean,
    failed: boolean,
    count: number,
): { state: SyncGroupListState; canCreate: boolean } {
    let state: SyncGroupListState;
    if (!accessAllowed) state = "HIDDEN";
    else if (busy) state = "LOADING";
    else if (failed) state = "FAILED";
    else if (count === 0) state = "EMPTY";
    else state = "GROUPS";
    return {
        state,
        canCreate:
            policy === "CreateAndJoinGroups" &&
            state !== "FAILED" &&
            state !== "HIDDEN",
    };
}

export type SyncCompletionAction = "HOLD" | "NEXT" | "REPEAT" | "FINISH";

export function syncCompletionAction(
    queue: SyncQueue | null | undefined,
    hasSnapshot: boolean,
    rendererMatches: boolean,
    unpaused: boolean,
): SyncCompletionAction {
    if (
        !hasSnapshot ||
        !rendererMatches ||
        !unpaused ||
        syncQueueCurrent(queue) === null
    ) {
        return "HOLD";
    }
    switch (queue!.repeatMode) {
        case "RepeatOne":
            return "REPEAT";
        case "RepeatAll":
            return "NEXT";
        case "RepeatNone":
            return queue!.currentIndex < queue!.entries.length - 1
                ? "NEXT"
                : "FINISH";
        default:
            return "HOLD";
    }
}

const SYNC_OPERATIONS = new Set([
    "New",
    "Join",
    "Leave",
    "SetNewQueue",
    "Queue",
    "MovePlaylistItem",
    "RemoveFromPlaylist",
    "SetPlaylistItem",
    "NextItem",
    "PreviousItem",
    "SetRepeatMode",
    "SetShuffleMode",
    "Pause",
    "Unpause",
    "Seek",
    "Stop",
    "Buffering",
    "Ready",
    "Ping",
    "SetIgnoreWait",
]);

export type SyncRequest = {
    operation: string;
    body: Record<string, unknown> | null;
};

function makeSyncRequest(
    operation: string,
    body: Record<string, unknown> | null = null,
): SyncRequest {
    if (!SYNC_OPERATIONS.has(operation)) {
        throw new Error(`Invalid sync operation: ${operation}`);
    }
    return { operation, body };
}

export function syncUtcTimestamp(epochMs: bigint | number): string {
    return new Date(Number(epochMs)).toISOString();
}

export function syncCreate(name: string): SyncRequest {
    if (!name.trim() || name.length > 200) throw new Error("Invalid group name");
    return makeSyncRequest("New", { GroupName: name });
}

export function syncJoin(groupId: string): SyncRequest {
    if (!groupId.trim()) throw new Error("Invalid groupId");
    return makeSyncRequest("Join", { GroupId: groupId });
}

export function syncTransport(
    command: string,
    positionTicks: bigint | null = null,
    playlistItemId: string | null = null,
): SyncRequest {
    if (
        !["Pause", "Unpause", "Seek", "Stop", "NextItem", "PreviousItem"].includes(
            command,
        )
    ) {
        throw new Error(`Invalid transport command: ${command}`);
    }
    let body: Record<string, unknown> | null = null;
    if (command === "Seek") {
        if (positionTicks === null || positionTicks < 0n) {
            throw new Error("Invalid seek ticks");
        }
        body = { PositionTicks: positionTicks };
    } else if (command === "NextItem" || command === "PreviousItem") {
        if (!playlistItemId || !playlistItemId.trim()) {
            throw new Error("Missing playlistItemId");
        }
        body = { PlaylistItemId: playlistItemId };
    }
    return makeSyncRequest(command, body);
}

export function syncNewQueue(
    items: string[],
    currentIndex = 0,
    startPositionTicks = 0n,
): SyncRequest {
    if (
        items.length === 0 ||
        items.some((i) => !i.trim()) ||
        currentIndex < 0 ||
        currentIndex >= items.length ||
        startPositionTicks < 0n
    ) {
        throw new Error("Invalid new queue");
    }
    return makeSyncRequest("SetNewQueue", {
        PlayingQueue: items,
        PlayingItemPosition: currentIndex,
        StartPositionTicks: startPositionTicks,
    });
}

export function syncEnqueue(items: string[], next: boolean): SyncRequest {
    if (items.length === 0 || items.some((i) => !i.trim())) {
        throw new Error("Invalid enqueue");
    }
    return makeSyncRequest("Queue", {
        ItemIds: items,
        Mode: next ? "QueueNext" : "Queue",
    });
}

export function syncMove(playlistItemId: string, index: number): SyncRequest {
    if (!playlistItemId.trim() || index < 0) throw new Error("Invalid move");
    return makeSyncRequest("MovePlaylistItem", {
        PlaylistItemId: playlistItemId,
        NewIndex: index,
    });
}

export function syncRemove(
    playlistItemIds: string[],
    clearPlaylist = false,
    clearPlayingItem = false,
): SyncRequest {
    if (
        playlistItemIds.some((i) => !i.trim()) ||
        (playlistItemIds.length === 0 && !clearPlaylist)
    ) {
        throw new Error("Invalid remove");
    }
    return makeSyncRequest("RemoveFromPlaylist", {
        PlaylistItemIds: playlistItemIds,
        ClearPlaylist: clearPlaylist,
        ClearPlayingItem: clearPlayingItem,
    });
}

export function syncSelect(playlistItemId: string): SyncRequest {
    if (!playlistItemId.trim()) throw new Error("Invalid playlistItemId");
    return makeSyncRequest("SetPlaylistItem", {
        PlaylistItemId: playlistItemId,
    });
}

export function syncRepeat(mode: string): SyncRequest {
    if (!REPEAT_MODES.has(mode)) throw new Error("Invalid repeat mode");
    return makeSyncRequest("SetRepeatMode", { Mode: mode });
}

export function syncShuffle(shuffled: boolean): SyncRequest {
    return makeSyncRequest("SetShuffleMode", {
        Mode: shuffled ? "Shuffle" : "Sorted",
    });
}

export function syncIgnoreWait(ignore: boolean): SyncRequest {
    return makeSyncRequest("SetIgnoreWait", { IgnoreWait: ignore });
}

export function syncPing(roundTripMs: number): SyncRequest {
    if (roundTripMs < 0 || roundTripMs > 1000) throw new Error("Invalid ping");
    return makeSyncRequest("Ping", { Ping: roundTripMs });
}

export function syncReadiness(
    ready: boolean,
    whenMs: bigint | number,
    positionTicks: bigint,
    isPlaying: boolean,
    playlistItemId: string,
): SyncRequest {
    if (positionTicks < 0n || !playlistItemId.trim()) {
        throw new Error("Invalid readiness");
    }
    return makeSyncRequest(ready ? "Ready" : "Buffering", {
        When: syncUtcTimestamp(whenMs),
        PositionTicks: positionTicks,
        IsPlaying: isPlaying,
        PlaylistItemId: playlistItemId,
    });
}
