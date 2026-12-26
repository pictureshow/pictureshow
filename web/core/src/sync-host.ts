/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
import { parseRemoteMessage } from "./remote-wire";
import {
    reduceSyncDeparture,
    type SyncDepartureCause,
    type SyncDepartureState,
} from "./sync-departure";
import {
    beginSyncJoin,
    createSyncMembership,
    leaveSync,
    parseSyncMessage,
    recoverSync,
    reduceSyncEvent,
    syncCompletionAction,
    syncCreate,
    syncIgnoreWait,
    syncJoin,
    syncNewQueue,
    syncQueueCurrent,
    syncSelect,
    syncTransport,
    type SyncMembership,
    type SyncRequest,
} from "./sync-protocol";
import {
    syncCloseDecision,
    syncStayEndsOnDenial,
    syncStayReminder,
    type SyncCloseReason,
} from "./sync-stay";
import {
    syncDirectionAvailable,
    type SyncNavigationAuthority,
} from "./sync-presentation";
import { seekStepPreview, syncPcmRateSupported } from "./sync-timing";
import { decimal, tr } from "./words";

// --- Socket session readiness (RemoteTargetHost.kt) ---

export type SyncSocketHandle = {
    readonly id: number;
    live: boolean;
};

export class SyncSocketReadiness {
    private nextId = 0;
    private current: SyncSocketHandle | null = null;
    connected = false;
    ready = false;
    onConnectionChange: (ready: boolean) => void = () => {};

    open(): SyncSocketHandle {
        const handle: SyncSocketHandle = { id: ++this.nextId, live: true };
        this.current = handle;
        this.connected = true;
        this.ready = false;
        return handle;
    }

    renew(): SyncSocketHandle {
        if (this.current) this.current.live = false;
        this.current = null;
        this.connected = false;
        this.ready = false;
        this.onConnectionChange(false);
        return this.open();
    }

    close(handle: SyncSocketHandle): void {
        if (!handle.live) return;
        handle.live = false;
        if (this.current === handle) this.current = null;
        this.connected = false;
        this.ready = false;
        this.onConnectionChange(false);
    }

    message(handle: SyncSocketHandle, text: string): void {
        if (!handle.live) return;
        const inbound = parseRemoteMessage(text);
        if (inbound.keepAliveSeconds != null && !this.ready) {
            this.ready = true;
            this.onConnectionChange(true);
        }
    }
}

// --- Playback speed and audio-output origin (PlaybackInformation.kt, PlaybackSpeed.kt, Media3PlaybackOutput.kt) ---

export const PLAYBACK_SPEED_CHOICES = [0.5, 0.75, 1, 1.25, 1.5, 1.75, 2] as const;

export function encodedAudioSpeedMessage(): string {
    return tr(
        "Speed is limited to 1× while audio passthrough or encoded offload is active. Turn off " +
            "audio passthrough in Settings and reopen playback to use other speeds.",
    );
}

export const ENCODED_AUDIO_SPEED_MESSAGE = encodedAudioSpeedMessage();

export function playbackSpeedLabel(speed: number): string {
    return tr("{speed}×", { speed: decimal(speed, 8) });
}

export function playbackSpeedAllowed(speed: number, encodedAudio: boolean): boolean {
    if (!Number.isFinite(speed)) return false;
    const valid = (PLAYBACK_SPEED_CHOICES as readonly number[]).includes(speed);
    return valid && (!encodedAudio || speed === 1);
}

export type PlaybackSpeedState = {
    speed: number;
    encodedAudio: boolean;
    message: string | null;
};

export type SpeedPlayerTarget = {
    canSetSpeedAndPitch: boolean;
    playbackRate: number;
    playbackPitch: number;
    setPlaybackParameters: (speed: number, pitch: number) => void;
};

export class ViewingPlaybackSpeed {
    state: PlaybackSpeedState = { speed: 1, encodedAudio: false, message: null };
    private temporaryRate: number | null = null;

    syncRate(rate: number, player: SpeedPlayerTarget | null): void {
        this.temporaryRate = rate;
        this.apply(player);
    }

    endSyncRate(player: SpeedPlayerTarget | null): void {
        if (this.temporaryRate === null) return;
        this.temporaryRate = null;
        this.apply(player);
    }

    select(speed: number, player: SpeedPlayerTarget | null): void {
        if (!playbackSpeedAllowed(speed, this.state.encodedAudio)) return;
        this.state = {
            ...this.state,
            speed,
            message: this.state.encodedAudio
                ? encodedAudioSpeedMessage()
                : null,
        };
        this.apply(player);
    }

    audioOutput(encoded: boolean, player: SpeedPlayerTarget | null): void {
        this.state = encoded
            ? {
                  speed: 1,
                  encodedAudio: true,
                  message: encodedAudioSpeedMessage(),
              }
            : { ...this.state, encodedAudio: false, message: null };
        this.apply(player);
    }

    apply(player: SpeedPlayerTarget | null): void {
        if (!player) return;
        if (!player.canSetSpeedAndPitch) {
            this.state = {
                ...this.state,
                speed: 1,
                message: tr("This player cannot change playback speed."),
            };
            return;
        }
        const rate = this.state.encodedAudio
            ? 1
            : (this.temporaryRate ?? this.state.speed);
        player.setPlaybackParameters(rate, 1);
    }

    observed(observedSpeed: number, currentSpeed: number = observedSpeed): void {
        if (observedSpeed !== currentSpeed || this.temporaryRate !== null) return;
        if (observedSpeed !== this.state.speed) {
            this.state = {
                ...this.state,
                speed: observedSpeed,
                message: tr(
                    "The current audio output adjusted playback speed to {speed}.",
                    { speed: playbackSpeedLabel(observedSpeed) },
                ),
            };
        }
    }
}

export class SyncPlaybackOutput {
    syncRequest: ((command: string, positionMs: number | null) => boolean) | null = null;
    onSyncPauseRequested: () => void = () => {};
    private applyingSync = false;
    private syncPcmOutput: boolean | null = null;
    private nativeGeneration = 0;
    private currentDecision: object | null = null;
    private activePlayer: SpeedPlayerTarget | null = null;
    private exposedPlayer: SpeedPlayerTarget | null = null;
    readonly viewingSpeed = new ViewingPlaybackSpeed();

    get speed(): PlaybackSpeedState {
        return this.viewingSpeed.state;
    }

    open(decision: object, native: SpeedPlayerTarget): {
        generation: number;
        exposed: SpeedPlayerTarget;
    } {
        this.syncPcmOutput = null;
        this.viewingSpeed.endSyncRate(null);
        this.nativeGeneration += 1;
        this.currentDecision = decision;
        this.activePlayer = native;
        const exposed: SpeedPlayerTarget = {
            get canSetSpeedAndPitch() {
                return native.canSetSpeedAndPitch;
            },
            get playbackRate() {
                return native.playbackRate;
            },
            get playbackPitch() {
                return native.playbackPitch;
            },
            setPlaybackParameters: (speed: number, pitch: number) => {
                if (!this.interceptSync("speed", null)) {
                    native.setPlaybackParameters(speed, pitch);
                }
            },
        };
        this.exposedPlayer = exposed;
        this.viewingSpeed.apply(native);
        return { generation: this.nativeGeneration, exposed };
    }

    applySync<T>(action: () => T): T {
        const before = this.applyingSync;
        this.applyingSync = true;
        try {
            return action();
        } finally {
            this.applyingSync = before;
        }
    }

    interceptSync(command: string, positionMs: number | null): boolean {
        const intercepted =
            !this.applyingSync && this.syncRequest?.(command, positionMs) === true;
        if (intercepted && command === "pause") this.onSyncPauseRequested();
        return intercepted;
    }

    onSourceAudioOutput(
        decision: object,
        generation: number,
        source: SpeedPlayerTarget,
        encoded: boolean,
    ): void {
        if (
            this.currentDecision === decision &&
            this.nativeGeneration === generation &&
            this.activePlayer === source
        ) {
            this.observeSyncAudioOutput(generation, encoded);
            // Source-format maintenance applies directly to the owned native decoder,
            // never through the viewer-intent wrapper.
            this.viewingSpeed.audioOutput(encoded, source);
        }
    }

    observeSyncAudioOutput(generation: number, encoded: boolean): void {
        if (generation === this.nativeGeneration && this.activePlayer !== null) {
            this.syncPcmOutput = !encoded;
        }
    }

    supportsSyncRate(player: SpeedPlayerTarget | null = this.exposedPlayer): boolean {
        return syncPcmRateSupported(
            this.syncPcmOutput,
            true,
            player?.canSetSpeedAndPitch === true,
        );
    }

    setSpeed(value: number): void {
        this.viewingSpeed.select(value, this.exposedPlayer);
    }

    applySyncRate(rate: number, player: SpeedPlayerTarget | null = this.exposedPlayer): void {
        this.viewingSpeed.syncRate(rate, player);
    }

    endSyncRate(): void {
        this.applySync(() => this.viewingSpeed.endSyncRate(this.exposedPlayer));
    }
}

// --- Sync playback application rules (PlayerPlaybackHost.kt, SyncPlayBinding.kt, PlayerControls.kt) ---

export type SyncNativeTransportPlayer = {
    seekable: boolean;
    positionMs: number;
    durationMs: number;
    playWhenReady: boolean;
    buffering: boolean;
    suppressed: boolean;
    seeks: number[];
    seekTo(positionMs: number): void;
    play(): void;
    pause(): void;
};

export function createSyncNativeTransportPlayer(
    init?: Partial<Omit<SyncNativeTransportPlayer, "seeks" | "seekTo" | "play" | "pause">>,
): SyncNativeTransportPlayer {
    const player: SyncNativeTransportPlayer = {
        seekable: init?.seekable ?? true,
        positionMs: init?.positionMs ?? 1000,
        durationMs: init?.durationMs ?? 600_000,
        playWhenReady: init?.playWhenReady ?? false,
        buffering: init?.buffering ?? false,
        suppressed: init?.suppressed ?? false,
        seeks: [],
        seekTo(positionMs: number) {
            player.seeks.push(positionMs);
            player.positionMs = positionMs;
        },
        play() {
            player.playWhenReady = true;
        },
        pause() {
            player.playWhenReady = false;
        },
    };
    return player;
}

export class SyncPlaybackApplication {
    pendingSeek: number | null = null;
    private pendingSeekFeedback = true;
    private pendingSeekSync = false;
    seekPreview: number | null = null;
    positionMs = 0;

    constructor(
        readonly native: SyncNativeTransportPlayer,
        readonly output: SyncPlaybackOutput,
    ) {}

    exposedSeekTo(positionMs: number): void {
        if (!this.output.interceptSync("seek", positionMs)) {
            this.native.seekTo(positionMs);
        }
    }

    exposedPause(): void {
        if (!this.output.interceptSync("pause", null)) {
            this.native.pause();
        }
    }

    pauseFromRemote(): void {
        if (!this.output.interceptSync("pause", null)) {
            this.exposedPause();
        }
    }

    seekToLocal(targetMs: number, revealControls = true, bypassSync = false): void {
        this.pendingSeek = targetMs;
        this.pendingSeekFeedback = revealControls;
        this.pendingSeekSync = bypassSync;
        this.positionMs = targetMs;
        this.seekPreview = seekStepPreview(this.seekPreview, targetMs, revealControls);
        this.applyPendingSeek();
    }

    applyPendingSeek(): void {
        const requested = this.pendingSeek;
        if (requested === null || !this.native.seekable) return;
        const limit = this.native.durationMs > 0 ? this.native.durationMs : Number.MAX_SAFE_INTEGER;
        const target = Math.min(Math.max(requested, 0), limit);
        const feedback = this.pendingSeekFeedback;
        const bypassSync = this.pendingSeekSync;
        this.pendingSeekSync = false;
        this.pendingSeek = null;
        this.pendingSeekFeedback = true;
        if (bypassSync) {
            this.output.applySync(() => this.exposedSeekTo(target));
        } else {
            this.exposedSeekTo(target);
        }
        this.positionMs = target;
        this.seekPreview = seekStepPreview(this.seekPreview, target, feedback);
    }

    applySyncTimeline(positionTicks: bigint | null, playing: boolean | null): boolean {
        return this.output.applySync(() => {
            let changed = false;
            const current = Math.max(0, this.native.positionMs);
            if (positionTicks !== null) {
                const targetMs = Number(positionTicks / 10_000n);
                if (Math.abs(current - targetMs) > 1) {
                    this.seekToLocal(targetMs, false, true);
                    changed = this.pendingSeek === null;
                }
            }
            if (playing !== null && this.native.playWhenReady !== playing) {
                this.native.playWhenReady = playing;
            }
            return changed;
        });
    }

    readinessSnapshot(): {
        playing: boolean;
        unpaused: boolean;
        ready: boolean;
        buffering: boolean;
        positionTicks: bigint;
    } {
        const playing =
            this.native.playWhenReady && !this.native.buffering && !this.native.suppressed;
        return {
            playing,
            unpaused: this.native.playWhenReady,
            ready: !this.native.buffering && !this.native.suppressed,
            buffering: this.native.buffering,
            positionTicks: BigInt(Math.max(0, Math.trunc(this.native.positionMs))) * 10_000n,
        };
    }
}

export type PauseFeedbackOrigin = "native" | "server" | "viewer" | "remote";

export function evaluateSyncPauseFeedback(
    participating: boolean,
    origin: PauseFeedbackOrigin,
): { revealed: boolean; paused: boolean } {
    const native = createSyncNativeTransportPlayer({ playWhenReady: true });
    const output = new SyncPlaybackOutput();
    const events: string[] = [];
    output.syncRequest = () => participating;
    output.onSyncPauseRequested = () => events.push("pause");
    const app = new SyncPlaybackApplication(native, output);
    const wasPaused = !native.playWhenReady;
    const revealNativePause = !participating;
    switch (origin) {
        case "native":
            native.pause();
            break;
        case "server":
            output.applySync(() => app.exposedPause());
            break;
        case "viewer":
            app.exposedPause();
            break;
        case "remote":
            app.pauseFromRemote();
            break;
    }
    const paused = !native.playWhenReady;
    if (paused && !wasPaused && revealNativePause) {
        events.push("pause");
    }
    return {
        revealed: events.includes("pause"),
        paused,
    };
}

// --- SyncPlayHost (SyncPlayHost.kt) ---

export type SyncAccount = {
    key: string;
    accessToken: string;
    expired?: boolean;
};

export type SyncHostRendererState = {
    itemId: string;
    positionTicks: bigint;
    durationTicks: bigint;
    ready: boolean;
    buffering: boolean;
    playing: boolean;
    seekable: boolean;
    playlistItemId?: string | null;
    playWhenReady?: boolean | null;
};

export function syncRendererUnpaused(state: SyncHostRendererState): boolean {
    return state.playWhenReady ?? state.playing;
}

export type SyncHostRenderer = {
    sourceIdentity: object;
    snapshot(): SyncHostRendererState;
    apply(positionTicks: bigint | null, playing: boolean | null, rate?: number): boolean;
    /** The player gave up on its title; true until the viewer tries again. */
    failed?: () => boolean;
};

export type SyncExternalRouteConsent = {
    scope: bigint;
    id: number;
};

export type SyncHostGateway = {
    send(account: SyncAccount, request: SyncRequest): Promise<number> | number;
};

export type SyncHostTimer = (delayMs: number, fn: () => void) => () => void;

const defaultTimer: SyncHostTimer = (delayMs, fn) => {
    const handle = setTimeout(fn, delayMs);
    return () => clearTimeout(handle);
};

export class SyncPlayHost {
    membership: SyncMembership = createSyncMembership();
    departureState: SyncDepartureState = {
        scope: 0n,
        revision: 0n,
        pending: null,
        presentedIn: null,
    };
    policy = "CreateAndJoinGroups";
    policyKnown = true;
    membershipSocket: ((generation: number, joining: boolean) => void) | null = null;

    private account: SyncAccount | null = null;
    private connected = false;
    private renderer: SyncHostRenderer | null = null;
    private rendererToken: object | null = null;
    private serverMembershipPossible = false;
    private leavePending = false;
    private following = false;
    private waitPreference = false;
    private ignoreWait = false;
    private createQueue = false;
    private openingEntry: string | null = null;
    private sequence = 0;
    private externalRouteId = 0;
    private pendingRoute: {
        consent: SyncExternalRouteConsent;
        route: () => void;
    } | null = null;
    private joiningSocket: {
        resolve: (opened: boolean) => void;
        cancelTimer: () => void;
    } | null = null;

    constructor(
        private readonly gateway: SyncHostGateway,
        private readonly scheduleTimer: SyncHostTimer = defaultTimer,
    ) {}

    get participating(): boolean {
        return (
            this.isMembershipActive() ||
            this.membership.groupId !== null ||
            this.leavePending
        );
    }

    get pendingExternalRoute(): (() => void) | null {
        return this.pendingRoute?.route ?? null;
    }

    get externalRouteConsent(): SyncExternalRouteConsent | null {
        return this.pendingRoute?.consent ?? null;
    }

    private isMembershipActive(): boolean {
        return (
            this.membership.phase !== "Leaving" &&
            this.membership.phase !== "Error" &&
            (this.membership.groupId !== null ||
                this.membership.phase === "Joining" ||
                this.membership.phase === "Reconnecting")
        );
    }

    private current(target: SyncAccount, version: number): boolean {
        return (
            this.account !== null &&
            this.account.key === target.key &&
            this.account.accessToken === target.accessToken &&
            this.sequence === version
        );
    }

    private groupRequestsUsable(): boolean {
        return (
            this.connected &&
            this.membership.group !== null &&
            this.membership.phase !== "Error" &&
            this.membership.phase !== "Reconnecting"
        );
    }

    private pauseLocal(): void {
        this.renderer?.apply(null, false, 1);
    }

    bind(next: SyncAccount | null): void {
        const usable = next && !next.expired ? next : null;
        if (
            usable?.key === this.account?.key &&
            usable?.accessToken === this.account?.accessToken
        ) {
            return;
        }
        this.pendingRoute = null;
        const before = this.account;
        if (this.participating && before !== null) {
            this.leave();
        }
        this.following = false;
        this.waitPreference = false;
        this.account = usable;
        this.departureState = reduceSyncDeparture(this.departureState, {
            kind: "ScopeChanged",
            scope: this.departureState.scope + 1n,
        });
        this.sequence += 1;
        this.cancelJoiningSocket();
        this.membership = createSyncMembership({
            generation: this.membership.generation + 1n,
        });
        this.leavePending = false;
        this.serverMembershipPossible = false;
    }

    bindRenderer(token: object, next: SyncHostRenderer): void {
        this.rendererToken = token;
        this.renderer = next;
    }

    clearRenderer(token: object): void {
        if (this.rendererToken !== token) return;
        this.rendererToken = null;
        this.renderer = null;
    }

    socket(value: boolean): void {
        if (this.connected === value) return;
        this.connected = value;
        const waiting = this.joiningSocket;
        if (waiting !== null) {
            if (value) {
                this.joiningSocket = null;
                waiting.cancelTimer();
                waiting.resolve(true);
            }
            return;
        }
        if (!value && this.participating) {
            this.pauseLocal();
            this.membership = recoverSync(
                this.membership,
                tr(
                    "Connection lost. Playback is paused; rejoin to synchronize again.",
                ),
            );
        } else if (value && this.participating) {
            const group = this.membership.groupId;
            if (group !== null) {
                void this.begin(syncJoin(group), group, false);
            } else {
                this.leave();
            }
        }
    }

    join(group: string): Promise<void> {
        this.following = true;
        return this.begin(syncJoin(group), group, false);
    }

    create(name: string): Promise<void> {
        this.following = true;
        return this.begin(syncCreate(name), null, true);
    }

    private cancelJoiningSocket(): void {
        const waiting = this.joiningSocket;
        if (waiting) {
            this.joiningSocket = null;
            waiting.cancelTimer();
            waiting.resolve(false);
        }
    }

    private async begin(
        request: SyncRequest,
        group: string | null,
        creating: boolean,
    ): Promise<void> {
        const target = this.account;
        if (!target) return;
        if (!this.connected && this.membershipSocket === null) return;
        const local = this.renderer?.snapshot() ?? null;
        // One that has given up holds nobody up: its viewer is in the group, and not waited for.
        if (local !== null && !this.renderer?.failed?.() && (!local.seekable || local.durationTicks <= 0n)) return;
        if (!this.policyKnown) return;
        const accessAllowed =
            this.policy === "JoinGroups" || this.policy === "CreateAndJoinGroups";
        if (!accessAllowed || (creating && this.policy !== "CreateAndJoinGroups")) return;

        this.sequence += 1;
        this.cancelJoiningSocket();
        this.membership = beginSyncJoin(this.membership, group);
        this.createQueue = creating;
        this.pauseLocal();
        const version = this.sequence;

        if (this.membershipSocket !== null) {
            const reset = this.membershipSocket;
            const opened = await new Promise<boolean>((resolve) => {
                const cancelTimer = this.scheduleTimer(10_000, () => {
                    if (this.joiningSocket?.resolve === resolve) {
                        this.joiningSocket = null;
                        resolve(false);
                    }
                });
                this.joiningSocket = { resolve, cancelTimer };
                this.connected = false;
                reset(Number(this.membership.generation), true);
            });
            if (!this.current(target, version)) return;
            if (!opened) {
                this.membership = { ...this.membership, phase: "Reconnecting" };
                return;
            }
        }

        const earlierMembershipPossible = this.serverMembershipPossible;
        this.serverMembershipPossible = true;
        const status = await this.gateway.send(target, request);
        if (!this.current(target, version)) return;
        if (status < 200 || status > 299) {
            if (status === 400 || status === 401 || status === 403 || status === 404) {
                if (!earlierMembershipPossible) this.serverMembershipPossible = false;
                this.membership = leaveSync(this.membership);
            } else {
                this.membership = { ...this.membership, phase: "Reconnecting" };
            }
            this.membershipSocket?.(Number(this.membership.generation), false);
            return;
        }
        if (this.leavePending) {
            this.leavePending = false;
        }
    }

    receive(text: string, generation: bigint = this.membership.generation): void {
        const event = parseSyncMessage(text);
        if (!event) return;
        const before = this.membership;
        const after = reduceSyncEvent(before, event, generation);
        if (after === before) return;

        if (
            event.kind === "Denied" &&
            syncStayEndsOnDenial(event.reason, this.renderer !== null)
        ) {
            this.departureState = reduceSyncDeparture(this.departureState, {
                kind: "Recorded",
                scope: this.departureState.scope,
                name: before.group?.name ?? null,
                cause: "MEMBERSHIP_LOST",
            });
            this.serverMembershipPossible = false;
            this.following = false;
            this.membership = leaveSync(before);
            this.membershipSocket?.(Number(this.membership.generation), false);
            return;
        }

        this.membership = after;
        if (event.kind === "Left") this.following = false;
        if (event.kind === "Joined" && !this.following && (this.renderer === null || this.renderer.failed?.())) {
            this.sendIfAllowed(syncIgnoreWait(true), () => {
                this.ignoreWait = true;
            });
        }
        if (event.kind === "Joined") {
            this.departureState = reduceSyncDeparture(this.departureState, {
                kind: "MembershipStarted",
                scope: this.departureState.scope,
            });
            this.serverMembershipPossible = true;
        }
        if (event.kind === "Left") {
            this.departureState = reduceSyncDeparture(this.departureState, {
                kind: "Recorded",
                scope: this.departureState.scope,
                name: before.group?.name ?? null,
                cause: "MEMBERSHIP_LOST",
            });
            this.serverMembershipPossible = false;
        }

        if (after.generation !== before.generation || !this.isMembershipActive()) {
            this.pauseLocal();
            return;
        }
        if (after.phase === "Reconnecting") {
            this.pauseLocal();
            return;
        }
        if (event.kind === "Joined" && this.createQueue) {
            this.createQueue = false;
            const snap = this.renderer?.snapshot() ?? null;
            if (snap && snap.durationTicks > 0n && snap.seekable) {
                this.sendIfAllowed(
                    syncNewQueue([snap.itemId], 0, snap.positionTicks),
                );
            }
        }
    }

    confirmExternalRoute(then: () => void): boolean {
        if (!this.participating) return false;
        const consent: SyncExternalRouteConsent = {
            scope: this.departureState.scope,
            id: ++this.externalRouteId,
        };
        this.pendingRoute = { consent, route: then };
        return true;
    }

    cancelExternalRoute(
        scope: bigint = this.externalRouteConsent?.scope ?? -1n,
        id: number = this.externalRouteConsent?.id ?? -1,
    ): void {
        const pending = this.pendingRoute;
        if (!pending) return;
        if (
            scope !== this.departureState.scope ||
            pending.consent.scope !== scope ||
            pending.consent.id !== id
        ) {
            return;
        }
        this.pendingRoute = null;
    }

    leaveForExternalRoute(
        scope: bigint = this.externalRouteConsent?.scope ?? -1n,
        id: number = this.externalRouteConsent?.id ?? -1,
    ): Promise<void> {
        const pending = this.pendingRoute;
        if (!pending) return Promise.resolve();
        if (
            scope !== this.departureState.scope ||
            pending.consent.scope !== scope ||
            pending.consent.id !== id
        ) {
            return Promise.resolve();
        }
        this.pendingRoute = null;
        return this.leaveConfirmed(() => {
            if (
                this.departureState.scope === scope &&
                this.externalRouteId === id
            ) {
                pending.route();
            }
        }, "EXTERNAL_ROUTE");
    }

    leave(cause: SyncDepartureCause = "MANUAL_LEAVE"): Promise<void> {
        return this.leaveConfirmed(null, cause);
    }

    private async leaveConfirmed(
        after: (() => void) | null,
        cause: SyncDepartureCause,
    ): Promise<void> {
        if (this.isMembershipActive() || this.membership.groupId !== null) {
            this.departureState = reduceSyncDeparture(this.departureState, {
                kind: "Recorded",
                scope: this.departureState.scope,
                name: this.membership.group?.name ?? null,
                cause,
            });
        }
        const target = this.account;
        const hadMembership = this.serverMembershipPossible || this.leavePending;
        this.serverMembershipPossible = false;
        this.sequence += 1;
        this.membership = leaveSync(this.membership);
        this.leavePending = false;
        this.cancelJoiningSocket();
        this.membershipSocket?.(Number(this.membership.generation), false);
        this.pauseLocal();
        this.createQueue = false;
        this.ignoreWait = false;
        this.following = false;
        this.waitPreference = false;

        const version = this.sequence;
        if (target !== null && hadMembership) {
            const status = await this.gateway.send(target, {
                operation: "Leave",
                body: null,
            });
            if (!this.current(target, version)) return;
            const left = (status >= 200 && status <= 299) || status === 403;
            if (left && !this.participating) {
                after?.();
            } else if (!left && !this.participating) {
                this.leavePending = true;
            }
        } else {
            after?.();
        }
    }

    get reminder() {
        const m = this.membership;
        if (this.following) return null;
        return syncStayReminder({
            groupId: m.groupId,
            groupName: m.group?.name ?? null,
            phase: m.phase,
            queueEntries: m.queue?.entries.length ?? 0,
            playerOpen: this.renderer !== null,
            connected: this.connected,
            leavePending: this.leavePending,
        });
    }

    /** Along with the group again; `picked`: with a title of the viewer's own, which the queue needn't hold yet. */
    resumeViewing(picked = false): boolean {
        if (
            this.following ||
            !this.groupRequestsUsable() ||
            (!picked && !syncQueueCurrent(this.membership.queue))
        )
            return false;
        this.following = true;
        const preference = this.waitPreference;
        this.sendIfAllowed(syncIgnoreWait(preference), () => {
            this.ignoreWait = preference;
        });
        return true;
    }

    closeViewing(reason: SyncCloseReason): void {
        const decision = syncCloseDecision(reason, this.participating, this.following);
        if (decision.outcome === "LEAVE") {
            void this.leave(decision.departure ?? "MANUAL_LEAVE");
        } else if (decision.outcome === "STAY") {
            this.stay(decision.ignoreWait);
        }
    }

    private stay(ignore: boolean): void {
        this.following = false;
        this.pauseLocal();
        if (ignore) {
            this.waitPreference = this.ignoreWait;
            if (!this.ignoreWait && this.groupRequestsUsable()) {
                this.sendIfAllowed(syncIgnoreWait(true), () => {
                    this.ignoreWait = true;
                });
            }
        }
    }

    rendererEnded(
        token: object,
        output: SyncHostRenderer,
        source: object,
        generation: bigint,
        entryId: string | null,
        complete: () => boolean = () => true,
    ): boolean {
        if (!this.participating) return false;
        const currentEntry = syncQueueCurrent(this.membership.queue);
        if (
            this.rendererToken !== token ||
            this.renderer !== output ||
            output.sourceIdentity !== source ||
            generation !== this.membership.generation ||
            entryId === null ||
            entryId !== currentEntry?.playlistItemId
        ) {
            return true;
        }
        return this.completeNaturalEnd(complete);
    }

    private completeNaturalEnd(complete: () => boolean): boolean {
        if (!this.following) return false;
        const queue = this.membership.queue;
        const entry = syncQueueCurrent(queue);
        const value = this.renderer?.snapshot() ?? null;
        const hasSnapshot = this.membership.group !== null && queue !== null;
        const matches =
            entry !== null &&
            value !== null &&
            value.itemId === entry.itemId &&
            (value.playlistItemId != null
                ? value.playlistItemId === entry.playlistItemId
                : this.openingEntry === null);
        const action = syncCompletionAction(
            queue,
            hasSnapshot,
            matches,
            value !== null && syncRendererUnpaused(value),
        );
        if (action === "NEXT" && entry) {
            this.sendIfAllowed(syncTransport("NextItem", null, entry.playlistItemId));
        } else if (action === "REPEAT" && entry) {
            this.sendIfAllowed(syncSelect(entry.playlistItemId));
        } else if (action === "FINISH") {
            if (!complete()) return true;
            this.closeViewing("NATURAL_END");
            return false;
        }
        return true;
    }

    navigationAuthority(): { previous: boolean; next: boolean } {
        const queue = this.membership.queue;
        const usable = this.groupRequestsUsable();
        const entries = queue?.entries.length ?? 0;
        const nav: SyncNavigationAuthority | null = queue
            ? {
                  repeatMode: queue.repeatMode,
                  entryIds: queue.entries.map((e) => e.playlistItemId),
                  currentEntryId: syncQueueCurrent(queue)?.playlistItemId ?? null,
              }
            : null;
        return {
            previous: syncDirectionAvailable(usable, entries, true, nav),
            next: syncDirectionAvailable(usable, entries, false, nav),
        };
    }

    requestPrevious(): boolean {
        const nav = this.navigationAuthority();
        const entry = syncQueueCurrent(this.membership.queue);
        if (!nav.previous || !entry) return false;
        this.sendIfAllowed(syncTransport("PreviousItem", null, entry.playlistItemId));
        return true;
    }

    requestNext(): boolean {
        const nav = this.navigationAuthority();
        const entry = syncQueueCurrent(this.membership.queue);
        if (!nav.next || !entry) return false;
        this.sendIfAllowed(syncTransport("NextItem", null, entry.playlistItemId));
        return true;
    }

    private sendIfAllowed(request: SyncRequest, onSuccess?: () => void): void {
        const target = this.account;
        if (!target) return;
        const version = this.sequence;
        Promise.resolve(this.gateway.send(target, request)).then((status) => {
            if (this.current(target, version) && status >= 200 && status <= 299) {
                onSuccess?.();
            }
        });
    }
}
