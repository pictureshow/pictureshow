/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
// PLAY-62: where this browser's player last left each title. Until the server has taken that stop, its own answer and
// every page kept from before are older, so whatever starts the title goes on from here. A stop the server refuses, or
// never gets, outlives the tab: it waits in this browser for the person it belongs to (OFF-08 says what becomes of it).
import { useSyncExternalStore } from "react";
import {
    ClientError,
    encode,
    resumeStartMs,
    type Account,
    type Item,
    type Jellyfin,
} from "@pictureshow/core";
import {
    detailDisplayedUserData,
    reportedStop,
    type ReportedStop,
} from "../core/src/detail-return";
import {
    reduceOutbox,
    type OutboxEntry,
    type OutboxEvent,
    type ServerPlace,
} from "../core/src/outbox";
import { pressResumes, pressStartPositionMs } from "../core/src/playback-start";
import type { JustPlayed } from "./home-after";

/** What a page needs to name the title and to know its show. */
type Title = Pick<Item, "Id" | "Name" | "Type" | "SeriesId"> & {
    SeasonId?: string;
};
/** One title's place as it waits in the browser: no address and no sign-in with it. */
type Kept = { title: Title; stop: ReportedStop; entry: OutboxEntry };

const STORE = "pictureshow.places.v1.";
const who = ({
    server,
    account,
}: {
    server: { id: string };
    account?: Pick<Account, "user">;
}) => `${server.id}:${account?.user.Id ?? ""}`;
/** For a browser that keeps nothing, or is full: then the places last as long as the page. */
const unwritten = new Map<string, string>();

function keptPlaces(client: Jellyfin): Record<string, Kept> {
    const key = STORE + who(client);
    try {
        const all = JSON.parse(
            unwritten.get(key) ?? localStorage.getItem(key) ?? "{}",
        ) as Record<string, Kept>;
        return Object.fromEntries(
            Object.entries(all).filter(
                ([id, k]) =>
                    k?.title?.Id === id &&
                    k.entry?.itemId === id &&
                    !!k.entry.base &&
                    Array.isArray(k.entry.sent),
            ),
        );
    } catch {
        return {};
    }
}
function putPlace(client: Jellyfin, id: string, kept: Kept | null) {
    const key = STORE + who(client),
        { [id]: old, ...rest } = keptPlaces(client);
    if (!kept && !old) return;
    const text = JSON.stringify(kept ? { ...rest, [id]: kept } : rest);
    try {
        if (text === "{}") localStorage.removeItem(key);
        else localStorage.setItem(key, text);
        unwritten.delete(key);
    } catch {
        unwritten.set(key, text);
    }
}

type Left = {
    client: Jellyfin;
    item: Title;
    stop: ReportedStop;
    state: "saving" | "saved" | "failed";
    /** Set for a viewing of this visit; `savedAt` is when the server took its stop (performance.now()). */
    viewed?: Pick<JustPlayed, "item" | "next">;
    savedAt?: number;
    /** Since when it is offered to the server again. */
    at: number;
    /** Settles when the server has answered, whatever it said. */
    answered: Promise<void>;
    settle: () => void;
    sending?: Promise<void>;
    timer?: ReturnType<typeof setInterval>;
};
/** Each viewer's own, on each server. */
const all = new Map<string, Map<string, Left>>();
const AGAIN_EVERY_MS = 30_000,
    AGAIN_FOR_MS = 30 * 60_000;
const listeners = new Set<() => void>();
const savedListeners = new Set<(client: Jellyfin, item: Title) => void>();
const tell = () => listeners.forEach((listen) => listen());
const of = (client: Jellyfin, id: string) => all.get(who(client))?.get(id);

function remember(
    client: Jellyfin,
    { Id, Name, Type, SeriesId, SeasonId }: Title,
    stop: ReportedStop,
) {
    let settle!: () => void;
    const answered = new Promise<void>((done) => (settle = done)),
        left: Left = {
            client,
            item: { Id, Name, Type, SeriesId, SeasonId },
            stop,
            state: "saving",
            at: Date.now(),
            answered,
            settle,
        };
    const key = who(client);
    if (!all.has(key)) all.set(key, new Map());
    clearInterval(all.get(key)!.get(Id)?.timer);
    all.get(key)!.set(Id, left);
    return left;
}
/** The server has it. */
function taken(left: Left) {
    if (left.state === "saved") return;
    left.state = "saved";
    left.savedAt = performance.now();
    clearInterval(left.timer);
    left.settle();
    tell();
    savedListeners.forEach((listen) => listen(left.client, left.item));
}
/** Something newer counts: nothing is remembered of it. */
function dropped(left: Left) {
    clearInterval(left.timer);
    left.settle();
    const stops = all.get(who(left.client));
    if (stops?.get(left.item.Id) === left) stops.delete(left.item.Id);
    tell();
}

type Data = Item["UserData"];
const placeOnServer = (data: Data): ServerPlace => ({
    positionTicks: String(Math.trunc(data?.PlaybackPositionTicks ?? 0)),
    played: !!data?.Played,
    lastPlayedDate: data?.LastPlayedDate ?? null,
});
const userData = (client: Jellyfin, id: string) =>
    `UserItems/${encode(id)}/UserData?userId=${encode(client.account!.user.Id)}`;
const readPlace = async (client: Jellyfin, id: string) =>
    placeOnServer(await client.request<Data>(userData(client, id)));

/** The record as it is now, which a viewing may have moved on meanwhile, goes through the rules and back. */
function advance(client: Jellyfin, id: string, event: OutboxEvent) {
    const kept = keptPlaces(client)[id];
    if (!kept) return undefined;
    const step = reduceOutbox(kept.entry, event);
    if (step.ignored === null)
        putPlace(
            client,
            id,
            step.entry && step.entry.phase !== "conflict"
                ? { ...kept, entry: step.entry }
                : null,
        );
    return step;
}
/** Read, write, read back; whether the place counts. It throws when the server doesn't answer, or says no. */
async function offer(client: Jellyfin, id: string): Promise<boolean> {
    let step = advance(client, id, {
        op: "reconnect",
        server: client.server.id,
        viewer: client.account!.user.Id,
    });
    for (let tries = 0; step && tries < 8; tries++) {
        if (step.effect === "read")
            step = advance(client, id, {
                op: "server-state",
                current: await readPlace(client, id),
            });
        else if (step.effect === "write") {
            const { positionTicks, played, lastPlayedDate } = step.write!;
            await client.request(
                userData(client, id),
                {
                    PlaybackPositionTicks:
                        positionTicks === null
                            ? undefined
                            : Number(positionTicks),
                    Played: played ?? undefined,
                    LastPlayedDate: lastPlayedDate ?? undefined,
                },
                "POST",
            );
            step = advance(client, id, { op: "write-result", status: 200 });
        } else if (step.effect === "readback")
            step = advance(client, id, {
                op: "readback",
                current: await readPlace(client, id),
            });
        else return step.effect === "ack";
    }
    return false;
}
/** Whose app is behind its PIN: nothing of theirs is offered until it is open again (`sendKeptPlaces`). */
let behindPin: string | undefined;
export function holdPlaces(account?: Account) {
    behindPin = account && who({ server: account.server, account });
}
/** Offers a waiting stop to the server, now. */
function again(left: Left): Promise<void> {
    if (left.state === "saved") return Promise.resolve();
    return (left.sending ??= offer(left.client, left.item.Id)
        .then(
            (counts) => {
                if (counts) return taken(left);
                dropped(left);
                // Something newer stands there: what shows the old place is read again.
                savedListeners.forEach((listen) =>
                    listen(left.client, left.item),
                );
            },
            (e) => {
                // The title is gone from the server.
                if (e instanceof ClientError && e.kind === "NOT_FOUND") {
                    putPlace(left.client, left.item.Id, null);
                    return dropped(left);
                }
                throw e;
            },
        )
        .finally(() => (left.sending = undefined)));
}
/** The server didn't take it: it is offered again by itself while the app stays open, and when it is opened next. */
function refused(left: Left) {
    if (left.state === "saved") return;
    if (!keptPlaces(left.client)[left.item.Id]) return dropped(left);
    left.state = "failed";
    clearInterval(left.timer);
    left.timer = setInterval(() => {
        if (
            of(left.client, left.item.Id) !== left ||
            Date.now() - left.at > AGAIN_FOR_MS
        )
            return clearInterval(left.timer);
        if (who(left.client) === behindPin) return;
        again(left).catch((e) => {
            // A sign-in that has ended takes nothing more; the next one does.
            if (e instanceof ClientError && e.kind === "EXPIRED")
                clearInterval(left.timer);
        });
    }, AGAIN_EVERY_MS);
    left.settle();
    tell();
}
/** The server answers again: what it refused is offered now, however long ago that was. */
export function offerRefused(client: Jellyfin) {
    if (who(client) === behindPin) return;
    for (const left of all.get(who(client))?.values() ?? [])
        if (left.state === "failed") again(left).catch(() => {});
}
globalThis.window?.addEventListener("online", () => {
    for (const [whose, stops] of all)
        for (const left of stops.values())
            if (left.state === "failed" && whose !== behindPin)
                again(left).catch(() => {});
});

/** The app is open for this person: what an earlier visit couldn't tell the server is told now. */
export function sendKeptPlaces(client: Jellyfin): Promise<unknown> {
    return Promise.all(
        Object.values(keptPlaces(client)).map((kept) => {
            const known = of(client, kept.title.Id);
            if (known?.state === "saving") return known.answered;
            const left = remember(client, kept.title, kept.stop);
            tell();
            return again(left).catch(() => refused(left));
        }),
    );
}
/** Signed out here: nothing of this person stays. */
export function forgetPlaces(account: Account) {
    const key = who({ server: account.server, account });
    for (const left of all.get(key)?.values() ?? []) clearInterval(left.timer);
    all.delete(key);
    unwritten.delete(STORE + key);
    localStorage.removeItem(STORE + key);
    tell();
}

/** One place out of the seconds a viewing goes through: what counts is what the server would write for it. */
const recorded = (item: Item, positionTicks: number, ended = false) =>
    reportedStop(positionTicks, item.RunTimeTicks, ended);
const ticksOf = (stop: ReportedStop) =>
    String(Math.trunc(stop.ended ? 0 : stop.positionTicks));
/** The viewing that has a title's record now; a late answer to an earlier one changes nothing. */
const newest = new Map<string, PlaceKeeper>();

/**
 * One viewing's place, for a server that may refuse it. It is written down before a report leaves that could be the last
 * one (a pause, the stop) and after any that failed, so a closed tab loses nothing.
 */
export class PlaceKeeper {
    /** What the server had as the viewing opened, and what it took from it since. */
    private before: ServerPlace = placeOnServer(undefined);
    private held?: ServerPlace;
    /** The date this viewing's own start gave the title. */
    private dated?: string | null;
    private asking = false;
    private sent: string[] = [];
    private written = false;
    private over = false;
    constructor(
        private client: Jellyfin,
        private item: Item,
    ) {}
    private get key() {
        return who(this.client) + ":" + this.item.Id;
    }
    /** The server's word as the title opens, once `settleStop` has seen it. */
    opened(data: Data) {
        this.before = placeOnServer(data);
        newest.set(this.key, this);
        // A place that still waits may be sent while this one plays: that is this browser's own.
        const older = keptPlaces(this.client)[this.item.Id]?.entry;
        if (older) this.sent = [...older.sent, older.positionTicks ?? "0"];
    }
    /** The server took the start, which dates the title. */
    async started() {
        if (this.asking) return;
        this.asking = true;
        const now = await readPlace(this.client, this.item.Id).catch(
            () => undefined,
        );
        this.asking = false;
        if (!now || newest.get(this.key) !== this) return;
        if (!now.played || this.before.played) this.dated = now.lastPlayedDate;
        advance(this.client, this.item.Id, { op: "started", current: now });
    }
    /** An answer that comes after the stop: the server has that place, or may have it. */
    private late(positionTicks: number) {
        const kept = keptPlaces(this.client)[this.item.Id];
        if (kept && newest.get(this.key) === this)
            putPlace(this.client, this.item.Id, {
                ...kept,
                entry: {
                    ...kept.entry,
                    sent: [
                        ...kept.entry.sent,
                        ticksOf(recorded(this.item, positionTicks)),
                    ],
                },
            });
    }
    /** The server took a place. */
    told(positionTicks: number) {
        if (this.over) return this.late(positionTicks);
        const place = recorded(this.item, positionTicks),
            first = !this.held;
        this.held = {
            ...this.before,
            positionTicks: ticksOf(place),
            // A server keeps a watched title watched while it is played again.
            played: place.ended || (this.held ?? this.before).played,
        };
        // A server with rules of its own for what counts as a place may have left the one from before, or written this
        // one as it was told.
        this.sent = [
            this.before.positionTicks,
            String(Math.trunc(positionTicks)),
        ];
        if (this.dated === undefined) void this.started();
        if (first || this.written) {
            putPlace(this.client, this.item.Id, null);
            const left = of(this.client, this.item.Id);
            if (left?.state === "failed") dropped(left);
        }
        this.written = false;
    }
    /** A report got no answer, or a no: the server may have taken it all the same. */
    untold(positionTicks: number) {
        if (this.over) return this.late(positionTicks);
        const place = ticksOf(recorded(this.item, positionTicks));
        // An hour of them is plenty.
        if (!this.sent.includes(place))
            this.sent = [...this.sent, place].slice(-360);
        this.keep(positionTicks);
    }
    /** The server hasn't got the last place it was told. */
    get waits() {
        return this.written;
    }
    keep(positionTicks: number, ended = false) {
        const stop = recorded(this.item, positionTicks, ended),
            { client, item } = this,
            old = keptPlaces(client)[item.Id]?.entry,
            base = { ...(this.held ?? this.before) };
        if (this.dated !== undefined) base.lastPlayedDate = this.dated;
        const { entry } = reduceOutbox(null, {
            op: stop.ended ? "completed" : "viewing",
            server: client.server.id,
            viewer: client.account!.user.Id,
            itemId: item.Id,
            positionTicks: ticksOf(stop),
            sequence: (old?.sequence ?? 0) + 1,
            base,
            watchedAt: new Date().toISOString(),
        });
        const { Id, Name, Type, SeriesId, SeasonId } = item as Title;
        putPlace(client, item.Id, {
            title: { Id, Name, Type, SeriesId, SeasonId },
            stop,
            entry: {
                ...entry!,
                // An older place may be on its way right now: what it carries stays known as this browser's own.
                ...(old?.phase === "writing" && {
                    phase: old.phase,
                    writing: old.writing,
                }),
                sent: this.sent,
            },
        });
        this.written = true;
        return stop;
    }
    /** The player has stopped here, and the server is being told. `next` is the show's episode after it. */
    left(positionTicks: number, ended = false, next?: Item | null) {
        const { client, item } = this,
            left = remember(client, item, this.keep(positionTicks, ended));
        left.viewed = { item, next };
        this.over = true;
        return {
            saved: () => {
                if (of(client, item.Id) === left)
                    putPlace(client, item.Id, null);
                taken(left);
            },
            refused: () => refused(left),
            /** Offers a refused stop again; done already when the server has it. */
            again: () => again(left),
            /** Not while it waits, and never once something newer stands there or the title was opened again. */
            counts: () =>
                left.state === "saved" && newest.get(this.key) === this,
        };
    }
}
/** What the server says of a title now, for a stop that still waits: it is void once something newer counts. */
export function settleStop(client: Jellyfin, id: string, now: Data) {
    const left = of(client, id),
        kept = keptPlaces(client)[id];
    if (
        !kept ||
        left?.state === "saving" ||
        reduceOutbox(kept.entry, {
            op: "server-state",
            current: placeOnServer(now),
        }).effect !== "conflict"
    )
        return;
    putPlace(client, id, null);
    if (left) dropped(left);
}
/** A title, and the season and show it belongs to. */
const ids = (item: Title) => [item.Id, item.SeasonId, item.SeriesId];
/** The server has taken a new place or watched mark for a title, or for its show: that counts from now on. */
export function forgetStop(client: Jellyfin, id: string) {
    for (const left of [...(all.get(who(client))?.values() ?? [])]) {
        if (ids(left.item).includes(id)) dropped(left);
        // The episode after a finished one was taken away: that one doesn't bring it back.
        else if (left.viewed?.next?.Id === id) left.viewed.next = undefined;
    }
    for (const { title } of Object.values(keptPlaces(client)))
        if (ids(title).includes(id)) putPlace(client, title.Id, null);
    tell();
}

const TICKS = 10_000_000;
const placeOf = (left: Left) => (left.stop.ended ? 0 : left.stop.positionTicks);
/** The place of a stop the server hasn't taken yet. */
export function unsavedTicks(client: Jellyfin, id: string) {
    const left = of(client, id);
    return left && left.state !== "saved" ? placeOf(left) : undefined;
}
/** Where a resume starts: an unsaved stop, else what the server says now, else what is known here. */
export function resumeTicks(
    client: Jellyfin,
    id: string,
    cardTicks: number,
    freshTicks: number | null | undefined,
) {
    const unsaved = unsavedTicks(client, id);
    if (unsaved !== undefined) return unsaved;
    const left = of(client, id);
    return (
        pressStartPositionMs(
            false,
            left ? placeOf(left) : cardTicks,
            freshTicks,
        ) *
        (TICKS / 1000)
    );
}

/**
 * The player's route for going on with a title where its viewer left it. The page's copy only draws the first moment:
 * the player asks the server for the place as it opens (`resume`), except for one the page shows as watched, which
 * plays again from the start.
 */
export function resumeRoute<Q>(client: Jellyfin, item: Item, queue?: Q) {
    const left = of(client, item.Id),
        data = left
            ? detailDisplayedUserData(item.UserData ?? {}, left.stop, true)
            : item.UserData,
        ticks = data?.PlaybackPositionTicks ?? 0;
    return {
        kind: "player" as const,
        item,
        start: resumeStartMs(ticks) / 1000,
        resume: pressResumes(false, data?.Played === true, ticks),
        queue,
    };
}

const about = (left: Left, id: string) => ids(left.item).includes(id);
/** Before asking the server what is next in a show: its last stop has to be in, or the answer is an old one. */
export async function stopsAnswered(client: Jellyfin, id: string) {
    const waiting = [...(all.get(who(client))?.values() ?? [])]
        .filter((left) => left.state === "saving" && about(left, id))
        .map((left) => left.answered);
    if (waiting.length)
        await Promise.race([
            Promise.all(waiting),
            new Promise((done) => setTimeout(done, 2500)),
        ]);
}
/** What was watched here since `readAt` (performance.now()), or whose stop the server took only then; oldest first. */
export const playedSince = (client: Jellyfin, readAt: number): JustPlayed[] =>
    [...(all.get(who(client))?.values() ?? [])]
        .filter((left) => left.viewed && !((left.savedAt ?? Infinity) < readAt))
        .sort((a, b) => a.at - b.at)
        .map(({ viewed, stop, at }) => ({ ...viewed!, stop, at }));
/** Calls back when the server has taken a stop, for pages that read it too early; `id` keeps to one title or show. */
export function onStopSaved(client: Jellyfin, saved: () => void, id?: string) {
    const listen = (c: Jellyfin, item: Title) => {
        if (
            who(c) === who(client) &&
            (id === undefined || ids(item).includes(id))
        )
            saved();
    };
    savedListeners.add(listen);
    return () => void savedListeners.delete(listen);
}

const lost = (client: Jellyfin) =>
    [...(all.get(who(client))?.values() ?? [])].find(
        (l) => l.state === "failed",
    );
export const hasUnsavedStop = (client: Jellyfin) => !!lost(client);
/** A stop the server didn't take, and the way to send it again. */
export function useUnsavedStop(client: Jellyfin) {
    const left = useSyncExternalStore(
        (listen) => {
            listeners.add(listen);
            return () => void listeners.delete(listen);
        },
        () => lost(client),
    );
    return left && { item: left.item, retry: () => again(left) };
}
