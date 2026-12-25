/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
// OFF-08: what becomes of a place the server hasn't taken, against what the server says now. A translation of the
// Kotlin core's OfflineOutbox; spec/vectors/offline-outbox.json holds both to the same answers.

/** Decimal, as in the shared cases: compared, never counted with. */
export type Ticks = string;
export type ServerPlace = {
    positionTicks: Ticks;
    played: boolean;
    playCount?: number;
    lastPlayedDate: string | null;
};
export type PlaceWrite = {
    positionTicks: Ticks | null;
    played: boolean | null;
    /** When it was watched, sent only over an older date or none. */
    lastPlayedDate: string | null;
};
export type PlaceConflict = {
    serverPositionTicks: Ticks;
    serverPlayed: boolean;
    localPositionTicks: Ticks | null;
    localPlayed: boolean | null;
    fields: string[];
};
export type OutboxEntry = {
    server: string;
    viewer: string;
    itemId: string;
    /** What the server had before the viewing, as this browser last knew it. */
    base: ServerPlace;
    sequence: number;
    positionTicks: Ticks | null;
    played: boolean | null;
    phase: "dirty" | "writing" | "conflict" | "synced";
    conflict: PlaceConflict | null;
    /** What the write in flight carries. */
    writing: PlaceWrite | null;
    /** When the viewing stopped (ISO 8601, UTC). */
    watchedAt: string | null;
    /** Places the server was told without an answer: it may have any of them, and they are this browser's own. */
    sent: Ticks[];
};
export type OutboxEvent = {
    op: string;
    server?: string;
    viewer?: string;
    itemId?: string;
    positionTicks?: Ticks | null;
    played?: boolean | null;
    sequence?: number;
    current?: ServerPlace;
    base?: ServerPlace;
    status?: number | null;
    watchedAt?: string | null;
};
export type OutboxResult = {
    entry: OutboxEntry | null;
    effect: "none" | "read" | "write" | "readback" | "ack" | "conflict";
    write: PlaceWrite | null;
    ignored: string | null;
};

const result = (
    entry: OutboxEntry | null,
    effect: OutboxResult["effect"] = "none",
    write: PlaceWrite | null = null,
): OutboxResult => ({ entry, effect, write, ignored: null });
const ignore = (entry: OutboxEntry | null, reason: string): OutboxResult => ({
    ...result(entry),
    ignored: reason,
});

/** Jellyfin writes seven digits of a second; a date nobody can read is none. */
export function instant(date: string | null | undefined) {
    const at = Date.parse((date ?? "").trim().replace(/(\.\d{3})\d+/, "$1"));
    return Number.isNaN(at) ? undefined : at;
}

/** A conflict holds until a newer viewing or a dismissal; a synced record's server was current, so it takes the event's base. */
function localChange(
    entry: OutboxEntry | null,
    event: OutboxEvent,
    apply: (entry: OutboxEntry) => OutboxEntry,
): OutboxResult {
    let record = entry;
    if (!record) {
        const { server, viewer, itemId, base } = event;
        if (server == null || viewer == null || itemId == null || !base)
            return ignore(null, "no-entry");
        record = {
            server,
            viewer,
            itemId,
            base,
            sequence: event.sequence ?? 0,
            positionTicks: null,
            played: null,
            phase: "dirty",
            conflict: null,
            writing: null,
            watchedAt: null,
            sent: [],
        };
    }
    if (
        (event.server ?? record.server) !== record.server ||
        (event.viewer ?? record.viewer) !== record.viewer
    )
        return ignore(record, "other-account");
    if ((event.itemId ?? record.itemId) !== record.itemId)
        return ignore(record, "other-item");
    const sequence = event.sequence ?? record.sequence;
    if (sequence < record.sequence) return ignore(record, "old-sequence");
    if (record.phase === "conflict" || record.phase === "synced") {
        if (
            record.phase === "conflict" &&
            (event.op !== "viewing" || sequence === record.sequence)
        )
            return ignore(record, "conflict");
        record = {
            ...record,
            base: event.base ?? record.base,
            phase: "dirty",
            conflict: null,
            positionTicks: null,
            played: null,
            watchedAt: null,
            sent: [],
        };
    }
    return result(apply({ ...record, sequence }));
}

/** The time of this viewing, if the server's date is older or missing. A date that can't be read isn't known to be older. */
function dateOver(entry: OutboxEntry, current: ServerPlace) {
    const watched = instant(entry.watchedAt);
    if (watched === undefined) return null;
    if (!current.lastPlayedDate?.trim()) return entry.watchedAt;
    const held = instant(current.lastPlayedDate);
    return held !== undefined && watched > held ? entry.watchedAt : null;
}

/**
 * Whether a title the server calls watched stays watched, against a place waiting here. A date that stands where this
 * browser last knew it, its own start included, is no news: a title that became watched all the same was marked by a
 * client that sends no time, so watched stands; one that was watched before is being watched again. Otherwise the newer
 * wins. The server's date is when a playback started, not when it ended: one that began elsewhere before this stop and
 * finished after it loses here, on purpose. A finished film shown as half seen costs less than a place that is gone.
 */
function watchedStands(entry: OutboxEntry, current: ServerPlace) {
    const server = instant(current.lastPlayedDate),
        stopped = instant(entry.watchedAt);
    if (
        server === undefined ||
        stopped === undefined ||
        server === instant(entry.base.lastPlayedDate)
    )
        return !entry.base.played;
    return server > stopped;
}

const conflictOf = (
    entry: OutboxEntry,
    current: ServerPlace,
    fields: string[],
): PlaceConflict => ({
    serverPositionTicks: current.positionTicks,
    serverPlayed: current.played,
    localPositionTicks: entry.positionTicks,
    localPlayed: entry.played,
    fields,
});

function serverState(entry: OutboxEntry, current: ServerPlace): OutboxResult {
    if (entry.phase === "conflict") return ignore(entry, "conflict");
    const conflicts: string[] = [],
        write: PlaceWrite = {
            positionTicks: null,
            played: null,
            lastPlayedDate: null,
        },
        { base, writing } = entry,
        place = entry.positionTicks;
    if (place !== null && current.positionTicks !== place) {
        const watched = entry.played === null && current.played;
        if (watched && watchedStands(entry, current))
            conflicts.push("position");
        else if (
            // Marked before this viewing: the viewer has gone on with it since.
            (watched && !base.played) ||
            // A write whose answer was lost may have landed: that is this browser's own value.
            [
                base.positionTicks,
                writing?.positionTicks,
                ...entry.sent,
            ].includes(current.positionTicks)
        )
            write.positionTicks = place;
        else conflicts.push("position");
    }
    if (entry.played !== null && current.played !== entry.played) {
        if (
            current.played === base.played ||
            current.played === writing?.played
        )
            write.played = entry.played;
        else conflicts.push("played");
    }
    const conflict = conflicts.length
        ? conflictOf(entry, current, conflicts)
        : null;
    write.lastPlayedDate = dateOver(entry, current);
    if (
        write.positionTicks !== null ||
        write.played !== null ||
        // The place may already match (a title watched again to the same end); the date still says when.
        (!conflict && write.lastPlayedDate !== null)
    )
        return result(
            { ...entry, phase: "writing", conflict, writing: write },
            "write",
            write,
        );
    if (conflict)
        return result(
            { ...entry, phase: "conflict", conflict, writing: null },
            "conflict",
        );
    return result(null, "ack");
}

function readback(entry: OutboxEntry, current: ServerPlace): OutboxResult {
    const held = entry.conflict?.fields ?? [],
        written = entry.writing ?? {
            positionTicks: held.includes("position")
                ? null
                : entry.positionTicks,
            played: held.includes("played") ? null : entry.played,
        },
        failed: string[] = [];
    if (
        written.positionTicks !== null &&
        written.positionTicks !== current.positionTicks
    )
        failed.push("position");
    if (written.played !== null && written.played !== current.played)
        failed.push("played");
    // A report of the viewing going on now landed after the write: this browser's own word again, compared afresh.
    if (
        !entry.conflict &&
        failed.join() === "position" &&
        [entry.positionTicks, ...entry.sent].includes(current.positionTicks)
    )
        return result({ ...entry, phase: "dirty", writing: null }, "read");
    if (failed.length)
        return result(
            {
                ...entry,
                phase: "conflict",
                writing: null,
                conflict: conflictOf(entry, current, [...held, ...failed]),
            },
            "conflict",
        );
    if (entry.conflict)
        return result({ ...entry, phase: "conflict", writing: null }, "ack");
    if (
        (written.positionTicks === entry.positionTicks &&
            written.played === entry.played) ||
        // Only the date went out, because the rest already matched.
        (written.positionTicks === null &&
            written.played === null &&
            [null, current.positionTicks].includes(entry.positionTicks) &&
            [null, current.played].includes(entry.played))
    )
        return result(null, "ack");
    // A viewing landed during the write: the written part holds, the newer values go through a fresh read.
    return result(
        { ...entry, phase: "dirty", base: current, writing: null, sent: [] },
        "read",
    );
}

/** The record of one title for one person on one server. It reads before it writes, and reads back what it wrote. */
export function reduceOutbox(
    entry: OutboxEntry | null,
    event: OutboxEvent,
): OutboxResult {
    switch (event.op) {
        case "viewing":
            return localChange(entry, event, (e) => ({
                ...e,
                positionTicks: event.positionTicks ?? e.positionTicks,
                watchedAt: event.watchedAt ?? e.watchedAt,
            }));
        case "completed":
            return localChange(entry, event, (e) => ({
                ...e,
                played: true,
                positionTicks: "0",
                watchedAt: event.watchedAt ?? e.watchedAt,
            }));
        case "played-intent":
            return localChange(entry, event, (e) => ({
                ...e,
                played: !!event.played,
                positionTicks: event.played ? e.positionTicks : "0",
                watchedAt: event.played ? e.watchedAt : null,
            }));
        case "process-restart":
            return result(entry, entry?.phase === "writing" ? "read" : "none");
    }
    if (!entry) return ignore(null, "no-entry");
    switch (event.op) {
        case "reconnect":
            return event.server !== entry.server ||
                event.viewer !== entry.viewer
                ? ignore(entry, "other-account")
                : result(entry, "read");
        case "server-state":
            return serverState(entry, event.current!);
        case "write-result":
            if (entry.phase !== "writing") return ignore(entry, "wrong-phase");
            return result(
                entry,
                event.status != null &&
                    event.status >= 200 &&
                    event.status < 300
                    ? "readback"
                    : "read",
            );
        case "readback":
            return entry.phase === "writing"
                ? readback(entry, event.current!)
                : ignore(entry, "wrong-phase");
        // A playback of this title began here and the server took it, which moves its date: this browser's own, no news.
        case "started":
            if (entry.phase === "conflict") return ignore(entry, "conflict");
            // Watched since, by somebody else: then the date may be theirs.
            if (event.current!.played && !entry.base.played)
                return ignore(entry, "watched-since");
            return result({
                ...entry,
                base: {
                    ...entry.base,
                    lastPlayedDate: event.current!.lastPlayedDate,
                },
            });
        case "online-viewing":
            return result(
                entry.phase !== "conflict" &&
                    event.current!.positionTicks === entry.base.positionTicks &&
                    event.current!.played === entry.base.played
                    ? entry
                    : null,
            );
        case "dismiss-conflict":
            return entry.phase === "conflict"
                ? result(null)
                : ignore(entry, "wrong-phase");
        default:
            throw Error("Unknown outbox operation: " + event.op);
    }
}
