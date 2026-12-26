/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
import { ClientError, type Jellyfin, ticks, tr } from "@pictureshow/core";
import {
    SyncPlayHost,
    syncRendererUnpaused,
    type SyncHostRenderer,
} from "../core/src/sync-host";
import {
    syncMembershipActive,
    syncMembershipHasSnapshot,
    syncNewQueue,
    syncPing,
    syncQueueCurrent,
    syncReadiness,
    syncReadinessAfterPositionApplied,
    syncReadinessObserve,
    syncReportsReadiness,
    syncTimestampMillis,
    syncTransport,
    type SyncCommand,
    type SyncReadinessState,
    type SyncRequest,
} from "../core/src/sync-protocol";
import {
    SyncClockCalibration,
    type SyncClockAnchor,
    syncClockRefreshDue,
    millisecondsToSyncTicks,
    stopSyncDrift,
    syncCorrectionPosition,
    syncDrift,
    syncPreparedUnpause,
    syncSameUnpauseTimeline,
    syncScheduledPlaying,
    syncScheduledPosition,
    syncTarget,
    syncTimelinePlaying,
    syncTransportApplied,
    syncUnpauseReplayRate,
} from "../core/src/sync-timing";
import { syncQuality, type SyncQuality } from "../core/src/sync-presentation";
import { accountKey } from "./accounts";
import { subscribeSocket } from "./socket";

const monotonic = () => Math.floor(performance.now());
type Time = { RequestReceptionTime: string; ResponseTransmissionTime: string };
type Renderer = SyncHostRenderer & {
    rateSupported?: boolean;
};
type NoticeTag = "clock" | "snapshot";
type Snapshot = ReturnType<Renderer["snapshot"]>;
/** Jellyfin takes a viewer this near for being at the place. */
const NEAR_TICKS = 5_000_000n;
/** So long stands what follows on something the viewer pressed. */
const SAID_MS = 8000;
/** Sent by the player itself. */
const reports = new Set(["Ready", "Buffering", "Ping", "SetIgnoreWait"]),
    REPORT_MS = 10_000;
/** The server leaves out in silence what somebody in the group may not see. */
const PICK_MS = 5000;

// Jellyfin expects integer JSON numbers for media positions. Never round ticks
// from an untrusted queue into an unrelated position.
function requestBody(request: SyncRequest) {
    if (!request.body) return undefined;
    return Object.fromEntries(
        Object.entries(request.body).map(([key, value]) => {
            if (typeof value !== "bigint") return [key, value];
            if (!Number.isSafeInteger(Number(value)))
                // Not shown: caught in send() and converted to status 0.
                throw new Error("Invalid group position.");
            return [key, Number(value)];
        }),
    );
}

export class SyncEngine {
    readonly host: SyncPlayHost;
    notice = "";
    private noticeTag: NoticeTag | null = null;
    /** What came of something the viewer just pressed: shown wherever they are by then, for a moment. */
    said = "";
    private saidOf?: "pick" | "request";
    private saidUntil?: ReturnType<typeof setTimeout>;
    connected = false;
    quality: SyncQuality = "UNKNOWN";
    private live = false;
    private following = false;
    private renderer?: Renderer;
    private rendererToken?: object;
    private source?: object;
    private seed?: string;
    private opening?: string;
    /** Titles the group is having opened here: whatever else opens was picked by the viewer. */
    private sentHere = new Set<string>();
    /** The viewer's pick: `sentAt` once it went to the group, which had `over` until then. */
    private picked?: {
        itemId: string;
        sentAt?: number;
        over?: string;
        /** The group had opened it, and it failed here: it is never sent to everybody again. */
        groups?: boolean;
    };
    private stopped?: string;
    private timeline?: SyncCommand;
    private applied?: SyncCommand;
    private prepared?: SyncCommand;
    /** Where a pause of the group's has already sent the player. */
    private placed?: bigint;
    private intended = false;
    private lastDuration = 0n;
    private applyingUntil = 0;
    private drift = stopSyncDrift();
    private reports = Promise.resolve();
    private readiness: SyncReadinessState = { entryId: null, ready: null };
    private anchor: SyncClockAnchor | null = null;
    private lastClock?: number;
    private calibrating = false;
    private epoch = 0;
    private wake?: ReturnType<typeof setTimeout>;
    private timeout?: ReturnType<typeof setTimeout>;
    private ticker?: ReturnType<typeof setInterval>;

    constructor(
        private client: Jellyfin,
        private changed: () => void,
        private open: (itemId: string, positionSeconds: number) => void,
    ) {
        this.host = new SyncPlayHost({
            send: (_account, request) => this.send(request),
        });
        const user = client.account?.user as
            { Policy?: { SyncPlayAccess?: string } } | undefined;
        this.host.policyKnown = !!user?.Policy?.SyncPlayAccess;
        this.host.policy = user?.Policy?.SyncPlayAccess ?? "None";
    }
    get currentEntry() {
        return syncQueueCurrent(this.host.membership.queue);
    }
    private note(text: string, tag: NoticeTag | null = null) {
        this.noticeTag = text ? tag : null;
        if (this.notice === text) return;
        this.notice = text;
        if (this.live) this.changed();
    }
    private say(text: string, of?: "pick" | "request") {
        clearTimeout(this.saidUntil);
        this.saidOf = of;
        if (text) this.saidUntil = setTimeout(() => this.say(""), SAID_MS);
        if (this.said === text) return;
        this.said = text;
        if (this.live) this.changed();
    }
    /** The viewer's title waits for the group to take it. */
    get asking() {
        return (
            !!this.picked &&
            !this.renderer?.failed?.() &&
            this.host.participating
        );
    }
    private estimate(quality: SyncQuality) {
        if (this.quality === quality) return;
        this.quality = quality;
        if (this.live) this.changed();
    }
    private resetTimeline() {
        clearTimeout(this.wake);
        this.wake = undefined;
        this.applied = this.prepared = this.placed = undefined;
        this.applyingUntil = 0;
        this.readiness = { entryId: null, ready: null };
        this.drift = stopSyncDrift();
        this.estimate("UNKNOWN");
    }
    private reset() {
        this.epoch++;
        clearTimeout(this.timeout);
        clearInterval(this.ticker);
        this.anchor = null;
        this.lastClock = undefined;
        this.calibrating = false;
        this.timeline = undefined;
        this.opening = this.seed = this.stopped = undefined;
        this.sentHere.clear();
        this.picked = undefined;
        this.resetTimeline();
    }
    connect() {
        const account = this.client.account;
        if (!account) return () => {};
        this.live = true;
        this.host.bind({
            key: accountKey(account),
            accessToken: account.accessToken,
        });
        const unsubscribe = subscribeSocket(
            this.client,
            (text) => this.receive(text),
            (connected) => {
                if (!this.live) return;
                this.connected = connected;
                if (!connected) {
                    const picked = this.picked;
                    this.reset();
                    // Once the group is back it is decided anew.
                    if (picked)
                        this.picked = {
                            itemId: picked.itemId,
                            groups: picked.groups,
                        };
                }
                this.host.socket(connected);
                this.changed();
            },
        );
        const background = () => {
            if (document.hidden && this.renderer && this.host.participating) {
                this.reset();
                this.following = false;
                this.host.closeViewing("BACKGROUND_RENDERING");
                this.changed();
            }
        };
        document.addEventListener("visibilitychange", background);
        return () => {
            this.live = false;
            document.removeEventListener("visibilitychange", background);
            unsubscribe();
            this.reset();
            this.following = false;
            this.host.bind(null);
            this.host.socket(false);
            this.connected = false;
            this.say("");
        };
    }
    bind(renderer: Renderer) {
        const token = (this.rendererToken = {});
        this.renderer = renderer;
        this.source = renderer.sourceIdentity;
        this.host.bindRenderer(token, renderer);
        this.resetTimeline();
        const opened = renderer.snapshot().itemId,
            viewers = !this.sentHere.delete(opened);
        this.picked = undefined;
        if (this.host.participating) {
            renderer.apply(null, false, 1);
            if (viewers) {
                this.picked = { itemId: opened };
                this.say("");
                this.changed();
            } else if (opened === this.currentEntry?.itemId)
                this.opening = undefined;
            this.tick();
        }
        return () => {
            if (this.rendererToken !== token) return;
            this.host.clearRenderer(token);
            this.rendererToken = this.renderer = this.source = undefined;
            this.picked = undefined;
            this.resetTimeline();
            // Route replacement can bind the next player in the same turn.
            queueMicrotask(() => {
                if (
                    this.live &&
                    !this.renderer &&
                    this.host.participating &&
                    !this.opening &&
                    this.following
                ) {
                    this.host.closeViewing("CLOSE");
                    this.following = false;
                    this.changed();
                }
            });
        };
    }
    async create(name: string, itemId?: string) {
        await this.begin(() => this.host.create(name), itemId);
    }
    async join(groupId: string) {
        await this.begin(() => this.host.join(groupId));
    }
    private async begin(start: () => Promise<void>, seed?: string) {
        if (!this.connected) {
            this.note(tr("Waiting for a connection to the server. Try again."));
            return;
        }
        const generation = this.host.membership.generation;
        this.reset();
        this.note("");
        this.following = true;
        // The host seeds creation from a bound player itself. Only a title
        // page needs a separate seed, sent once when GroupJoined arrives.
        this.seed = this.renderer ? undefined : seed;
        try {
            const pending = start();
            this.changed();
            await pending;
            if (this.host.membership.generation === generation)
                this.note(
                    tr(
                        "Watch together isn’t available for this viewer or source.",
                    ),
                );
        } catch {
            this.note(tr("Enter a group name of up to 200 characters."));
        }
        if (this.live) this.changed();
    }
    watch() {
        if (!this.currentEntry || !this.host.resumeViewing()) return;
        this.following = true;
        this.openCurrent();
        this.changed();
    }
    /** What the group is watching, at the group's place. */
    private openCurrent() {
        const entry = this.currentEntry;
        const queue = this.host.membership.queue;
        if (!entry || !queue) return;
        this.opening = entry.playlistItemId;
        // A stayed player can be minutes past the queue's original start.
        const cmd = this.timeline;
        const now = this.anchor?.serverNowTicks(Date.now(), monotonic());
        const target =
            now != null &&
            cmd?.playlistItemId === entry.playlistItemId &&
            this.lastDuration > 0n
                ? syncTarget(
                      cmd.positionTicks ?? queue.startPositionTicks,
                      cmd.whenMs,
                      now,
                      syncScheduledPlaying(
                          this.intended,
                          this.host.membership.phase,
                      ),
                      this.lastDuration,
                  )
                : null;
        this.sentHere.add(entry.itemId);
        this.open(
            entry.itemId,
            Number(target?.positionTicks ?? queue.startPositionTicks) / 1e7,
        );
    }
    async leave() {
        this.reset();
        this.following = false;
        this.note("");
        this.say("");
        const request = this.host.leave();
        this.changed();
        await request;
        if (this.live) this.changed();
    }
    private async send(request: SyncRequest) {
        const epoch = this.epoch;
        let status = 204;
        try {
            await this.client.request(
                "SyncPlay/" + request.operation,
                requestBody(request),
                "POST",
                request.operation === "Leave",
                undefined,
                // What a player says of itself is said again, and the next word waits for this one.
                reports.has(request.operation) ? REPORT_MS : undefined,
            );
        } catch (err) {
            status = err instanceof ClientError ? (err.status ?? 0) : 0;
        }
        if (!this.live || epoch !== this.epoch) return status;
        if (status !== 204) {
            if (
                request.operation === "Ready" ||
                request.operation === "Buffering"
            )
                this.readiness = { entryId: null, ready: null };
            // Nothing the viewer did, and nothing they could do.
            if (
                reports.has(request.operation) &&
                status !== 401 &&
                status !== 403
            )
                return status;
            if (request.operation === "Leave")
                this.note(tr("Leaving the group wasn’t confirmed. Try again."));
            else
                this.say(
                    status === 401 || status === 403
                        ? tr("The server denied this group request.")
                        : tr("The server didn't answer the group. Try again."),
                    // The group's film opens after a pick; the sentence is still true then.
                    request.operation === "SetNewQueue" ? "pick" : "request",
                );
            return status;
        }
        if (this.saidOf === "request" && !reports.has(request.operation))
            this.say("");
        if (request.operation === "Join" || request.operation === "New") {
            this.start(epoch);
        }
        return status;
    }
    private start(epoch: number) {
        if (!syncMembershipActive(this.host.membership)) return;
        clearTimeout(this.timeout);
        clearInterval(this.ticker);
        this.timeout = setTimeout(() => {
            if (epoch !== this.epoch) return;
            const { group, queue } = this.host.membership;
            if (!group || (!queue && group.state !== "Idle")) {
                this.renderer?.apply(null, false, 1);
                this.note(
                    tr(
                        "The server hasn’t supplied the complete group. Leave and join again.",
                    ),
                    "snapshot",
                );
            }
        }, 10000);
        this.ticker = setInterval(() => this.tick(), 250);
        void this.calibrate(epoch);
    }
    private async calibrate(epoch: number) {
        if (this.calibrating) return;
        this.calibrating = true;
        let calibration = new SyncClockCalibration();
        for (let i = 0; i < 5; i++) {
            const t0Millis = Date.now(),
                m0 = monotonic();
            const reply = await this.client
                .request<Time>(
                    "GetUtcTime",
                    undefined,
                    "GET",
                    false,
                    undefined,
                    2000,
                )
                .catch(() => null);
            if (epoch !== this.epoch) return;
            const t3Millis = Date.now(),
                m3 = monotonic();
            if (!reply || Math.abs(t3Millis - t0Millis - (m3 - m0)) > 100)
                continue;
            const t1Millis = syncTimestampMillis(
                reply.RequestReceptionTime ?? "",
            );
            const t2Millis = syncTimestampMillis(
                reply.ResponseTransmissionTime ?? "",
            );
            if (t1Millis !== null && t2Millis !== null)
                calibration = calibration.add({
                    t0Millis,
                    t1Millis,
                    t2Millis,
                    t3Millis,
                });
        }
        this.calibrating = false;
        this.lastClock = monotonic();
        this.anchor = calibration.anchor(Date.now(), this.lastClock);
        this.prepared = undefined;
        if (!this.anchor || !calibration.best) {
            this.renderer?.apply(null, false, 1);
            this.resetTimeline();
            this.note(
                tr(
                    "Couldn’t synchronize the server clock. Leave and join again.",
                ),
                "clock",
            );
            return;
        }
        if (this.noticeTag === "clock") this.note("");
        void this.send(syncPing(Number(calibration.best.networkRttMillis)));
        this.tick();
    }
    private receive(text: string) {
        if (!this.connected || !this.host.participating) return;
        const before = this.host.membership;
        this.host.receive(text, before.generation);
        const after = this.host.membership;
        if (before === after) return;
        if (!syncMembershipActive(after) || after.phase === "Reconnecting") {
            this.reset();
            this.renderer?.apply(null, false, 1);
            this.note(after.notice ?? tr("You’re no longer in the group."));
            this.changed();
            return;
        }
        if (after.group && !before.group && this.seed) {
            const seed = this.seed;
            this.seed = undefined;
            if (!this.renderer) void this.send(syncNewQueue([seed]));
        }
        if (
            this.noticeTag === "snapshot" &&
            (syncMembershipHasSnapshot(after) || after.group?.state === "Idle")
        )
            this.note("");
        // The group moved: what seemed to go unanswered has arrived, or no longer matters.
        if (this.saidOf === "request") this.say("");
        const entry = this.currentEntry;
        const previous = syncQueueCurrent(before.queue);
        const changed = entry?.playlistItemId !== previous?.playlistItemId;
        if (changed) {
            this.lastDuration = 0n;
            this.renderer?.apply(null, false, 1);
            this.timeline = undefined;
            this.stopped = undefined;
            this.opening = undefined;
            this.sentHere.clear();
            this.resetTimeline();
        }
        if (
            this.following &&
            !this.picked &&
            entry &&
            after.group &&
            after.queue &&
            this.opening !== entry.playlistItemId
        ) {
            const output = this.renderer?.snapshot();
            if (
                !output ||
                output.itemId !== entry.itemId ||
                (output.playlistItemId &&
                    output.playlistItemId !== entry.playlistItemId)
            ) {
                this.opening = entry.playlistItemId;
                this.sentHere.add(entry.itemId);
                this.open(
                    entry.itemId,
                    Number(after.queue.startPositionTicks) / 1e7,
                );
            } else if (changed) {
                this.renderer?.apply(after.queue.startPositionTicks, false, 1);
            }
        }
        const command = after.command;
        if (command) {
            clearTimeout(this.wake);
            this.wake = undefined;
            this.estimate("UNKNOWN");
            if (command.command === "Stop") {
                this.stopped = entry?.playlistItemId;
                this.renderer?.apply(null, false, 1);
                this.timeline = undefined;
                this.resetTimeline();
            } else {
                this.stopped = undefined;
                this.timeline = command;
                this.intended = syncTimelinePlaying(
                    command.command,
                    after.phase === "Playing",
                );
                this.prepared = undefined;
                const now = this.anchor?.serverNowTicks(
                    Date.now(),
                    monotonic(),
                );
                const when = millisecondsToSyncTicks(command.whenMs);
                if (
                    now != null &&
                    when != null &&
                    when > now &&
                    this.isPrepared(command)
                )
                    this.prepared = command;
            }
        }
        if (after.phase === "Waiting") {
            // A peer buffering starts a new server wait, even when this
            // renderer stayed ready. Acknowledge once per transition.
            if (before.phase !== "Waiting" && this.readiness.ready)
                this.readiness = { entryId: null, ready: null };
            this.renderer?.apply(null, false, 1);
            this.estimate("UNKNOWN");
        }
        this.tick();
        this.changed();
    }
    private isPrepared(command: SyncCommand) {
        const snapshot = this.renderer?.snapshot();
        return (
            !!snapshot &&
            snapshot.itemId === this.currentEntry?.itemId &&
            snapshot.seekable &&
            snapshot.durationTicks > 0n &&
            syncPreparedUnpause(
                command.command,
                true,
                snapshot.ready,
                snapshot.buffering,
                syncRendererUnpaused(snapshot),
                false,
                snapshot.positionTicks,
                command.positionTicks ?? -1n,
            )
        );
    }
    /** SYN-03: a title the viewer plays while in a group is played by the group, or rejoined where the group is. */
    private pick(renderer: Renderer, sample: number) {
        const state = this.host.membership,
            picked = this.picked!,
            s = renderer.snapshot(),
            entry = this.currentEntry;
        // What the group is watching isn't known yet, and its title is not to be played over.
        if (!syncMembershipHasSnapshot(state) && state.group?.state !== "Idle")
            return;
        if (
            entry?.itemId === picked.itemId &&
            entry.playlistItemId !== picked.over
        ) {
            // Taken, or picked by another viewer first; or watched all along, unless it has ended there.
            const ended = this.endedThere(entry.playlistItemId, s, sample);
            if (ended === undefined) return;
            if (!ended) {
                this.picked = this.opening = undefined;
                this.follow();
                this.changed();
                // No order of the server's for it yet: the queue says where it begins.
                if (this.timeline?.playlistItemId !== entry.playlistItemId)
                    renderer.apply(state.queue!.startPositionTicks, false, 1);
                return;
            }
        }
        if (picked.groups) {
            if (entry && entry.itemId !== picked.itemId) this.withTheGroup();
            else {
                this.picked = undefined;
                this.changed();
            }
            return;
        }
        if (picked.sentAt !== undefined) {
            if (sample - picked.sentAt >= PICK_MS) {
                // Refused or unanswered has been said already, and is the truer reason.
                if (this.saidOf !== "pick")
                    this.say(tr("Your group can't play this title."), "pick");
                this.withTheGroup();
            }
            return;
        }
        if (!s.ready || !s.seekable || s.durationTicks <= 0n) return;
        picked.sentAt = sample;
        picked.over = entry?.playlistItemId;
        this.follow();
        void this.send(syncNewQueue([picked.itemId], 0, s.positionTicks)).then(
            (status) => {
                // `send` has said what was wrong.
                if (this.live && this.picked === picked && status !== 204)
                    this.withTheGroup();
            },
        );
    }
    private follow() {
        this.host.resumeViewing(true);
        this.following = true;
    }
    /** The pick came to nothing: on with what the group watches. */
    private withTheGroup() {
        this.picked = undefined;
        this.openCurrent();
        this.changed();
    }
    /** The group is through with it; undefined while that can't be told yet. */
    private endedThere(entryId: string, s: Snapshot, sample: number) {
        if (this.stopped === entryId) return true;
        const cmd = this.timeline;
        if (cmd?.playlistItemId !== entryId) return false;
        const now = this.serverNow(sample);
        if (now == null || s.durationTicks <= 0n) return undefined;
        const target = syncTarget(
            cmd.positionTicks ?? 0n,
            cmd.whenMs,
            now,
            syncScheduledPlaying(this.intended, this.host.membership.phase),
            s.durationTicks,
        );
        return (
            !!target && target.positionTicks >= s.durationTicks - 10_000_000n
        );
    }
    /** The server's time; a clock that was set meanwhile is measured anew at once. */
    private serverNow(sample: number) {
        const now = this.anchor?.serverNowTicks(Date.now(), sample);
        if (now == null && this.anchor) {
            this.anchor = null;
            this.resetTimeline();
            void this.calibrate(this.epoch);
        }
        return now;
    }
    private tick() {
        const state = this.host.membership;
        if (
            !this.connected ||
            !syncMembershipActive(state) ||
            state.phase === "Reconnecting"
        )
            return;
        const sample = monotonic();
        if (syncClockRefreshDue(this.anchor, this.lastClock, sample))
            void this.calibrate(this.epoch);
        const entry = this.currentEntry,
            r = this.renderer;
        if (r?.failed?.()) {
            // Nobody waits for a title that doesn't start here. Tried again, a title of the viewer's own is their pick.
            const { itemId } = r.snapshot();
            if (this.following || this.picked?.itemId !== itemId)
                this.picked = { itemId, groups: this.following };
            if (this.following) {
                this.host.closeViewing("CLOSE");
                this.following = false;
                this.changed();
            }
            this.picked!.sentAt = undefined;
            return;
        }
        if (r && this.picked) {
            this.pick(r, sample);
            if (this.picked) return;
        }
        if (
            !r ||
            !this.following ||
            !entry ||
            !syncMembershipHasSnapshot(state) ||
            !syncReportsReadiness(
                state.phase,
                entry.playlistItemId,
                this.stopped,
            )
        )
            return;
        const s = r.snapshot();
        if (
            s.itemId !== entry.itemId ||
            (s.playlistItemId && s.playlistItemId !== entry.playlistItemId)
        )
            return;
        if (r.sourceIdentity !== this.source) {
            this.source = r.sourceIdentity;
            this.resetTimeline();
        }
        const now = this.serverNow(sample);
        if (now == null) {
            if (syncRendererUnpaused(s)) r.apply(null, false, 1);
            return;
        }
        const ready =
            s.ready && !s.buffering && s.seekable && s.durationTicks > 0n;
        // A programmatic seek can temporarily drop readyState even within
        // buffered media. Wait up to two polling intervals for seeked before
        // announcing a new stall. Never claim readiness while seeking.
        if (!ready && sample < this.applyingUntil) {
            this.estimate("UNKNOWN");
            return;
        }
        this.applyingUntil = 0;
        if (ready) this.lastDuration = s.durationTicks;
        const observation = syncReadinessObserve(
            this.readiness,
            entry.playlistItemId,
            ready,
        );
        if (observation.report) {
            this.readiness = observation.state;
            if (!ready) r.apply(null, false, 1);
            // Keep a quick recovery from overtaking its Buffering report.
            const epoch = this.epoch;
            const report = syncReadiness(
                ready,
                now / 10000n,
                s.positionTicks,
                syncRendererUnpaused(s),
                entry.playlistItemId,
            );
            this.reports = this.reports.then(async () => {
                if (
                    this.live &&
                    epoch === this.epoch &&
                    this.currentEntry?.playlistItemId === entry.playlistItemId
                )
                    await this.send(report);
            });
        }
        const cmd = this.timeline;
        if (
            !cmd ||
            !ready ||
            cmd.playlistItemId !== entry.playlistItemId ||
            // The server can seek a waiting group and wait for readiness
            // at that new position before it permits playback again.
            (!["Paused", "Playing"].includes(state.phase) &&
                !(
                    state.phase === "Waiting" &&
                    this.applied !== cmd &&
                    (cmd.command === "Seek" || cmd.command === "Pause")
                ))
        ) {
            this.estimate("UNKNOWN");
            return;
        }
        const playing = syncScheduledPlaying(this.intended, state.phase);
        const target = syncTarget(
            cmd.positionTicks ?? s.positionTicks,
            cmd.whenMs,
            now,
            playing,
            s.durationTicks,
        );
        if (!target) return;
        if (target.delayMillis > 0n) {
            if (!this.wake && target.delayMillis <= 250n)
                this.wake = setTimeout(() => {
                    this.wake = undefined;
                    this.tick();
                }, Number(target.delayMillis));
            return;
        }
        // Some players land beside the place they are sent to. Sent there again by each
        // answer of the server's, they would never be ready, and the group never at rest.
        const there =
            !playing &&
            cmd.command === "Pause" &&
            this.placed === target.positionTicks &&
            s.positionTicks - target.positionTicks <= NEAR_TICKS &&
            target.positionTicks - s.positionTicks <= NEAR_TICKS;
        const rateSupported = r.rateSupported === true;
        if (this.applied !== cmd) {
            const replay = syncSameUnpauseTimeline(this.applied, cmd);
            const prepared = this.prepared === cmd && this.isPrepared(cmd);
            const position =
                replay || prepared || there
                    ? null
                    : syncScheduledPosition(
                          cmd.command,
                          s.positionTicks,
                          target.positionTicks,
                      );
            const rate = syncUnpauseReplayRate(
                this.drift,
                replay,
                playing,
                rateSupported,
                sample,
            );
            const moved = r.apply(position, playing, rate);
            this.applied = cmd;
            if (playing) this.placed = undefined;
            else if (position !== null) this.placed = position;
            if (state.phase !== "Waiting") this.intended = playing;
            if (moved) this.applyingUntil = monotonic() + 500;
            this.readiness = syncReadinessAfterPositionApplied(
                this.readiness,
                moved,
            );
            if (!replay || moved)
                this.drift = syncTransportApplied(
                    this.drift,
                    monotonic(),
                    moved,
                );
            return;
        }
        this.estimate(
            syncQuality(
                true,
                ready,
                true,
                s.positionTicks - target.positionTicks,
                this.anchor?.uncertaintyTicks,
            ),
        );
        if (there) return;
        const correction = syncDrift(
            this.drift,
            s.positionTicks,
            target.positionTicks,
            playing,
            sample,
            s.durationTicks,
            rateSupported,
            rateSupported ? [0.97, 1.03] : [],
        );
        if (correction.action === "SEEK") {
            const position = syncCorrectionPosition(
                r.snapshot().positionTicks,
                correction.targetTicks,
                playing,
                sample,
                monotonic(),
                s.durationTicks,
                10000n,
            );
            const moved = r.apply(position, playing, correction.rate);
            this.drift = syncTransportApplied(this.drift, monotonic(), moved);
            if (moved) this.applyingUntil = monotonic() + 500;
            this.readiness = syncReadinessAfterPositionApplied(
                this.readiness,
                moved,
            );
        } else {
            this.drift = correction.state;
            if (
                correction.action !== "NONE" ||
                playing !== syncRendererUnpaused(s)
            )
                r.apply(null, playing, correction.rate);
        }
    }
    command(action: "Pause" | "Unpause" | "Seek", seconds?: number): boolean {
        if (!this.host.participating) return false;
        if (
            !this.connected ||
            !syncMembershipHasSnapshot(this.host.membership)
        ) {
            this.note(tr("Waiting for the group to reconnect."));
            return true;
        }
        if (action === "Seek") {
            const duration = this.renderer?.snapshot().durationTicks;
            if (
                seconds != null &&
                Number.isFinite(seconds) &&
                seconds >= 0 &&
                duration &&
                duration > 0n
            ) {
                const position = BigInt(ticks(seconds));
                void this.send(
                    syncTransport(
                        action,
                        position > duration ? duration : position,
                    ),
                );
            }
        } else void this.send(syncTransport(action));
        return true;
    }
    ended() {
        if (!this.host.participating) return false;
        const r = this.renderer,
            token = this.rendererToken;
        if (!r || !token) return true;
        const consumed = this.host.rendererEnded(
            token,
            r,
            r.sourceIdentity,
            this.host.membership.generation,
            this.currentEntry?.playlistItemId ?? null,
        );
        if (!consumed) {
            this.following = false;
            this.changed();
        }
        return consumed;
    }
}
