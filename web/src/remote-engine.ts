/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
import { useLayoutEffect, useMemo, useRef, useSyncExternalStore } from "react";
import {
    ClientError,
    encode,
    ticks,
    resumeStartMs,
    tr,
    type Item,
    type Jellyfin,
} from "@pictureshow/core";
import { playItem } from "../core/src/detail-family";
import { resumeTicks, settleStop } from "./last-stop";
import {
    normalizedId,
    remoteTargets,
    remoteTargetsPath,
    type RemoteTarget,
} from "../core/src/remote-targets";
import {
    remoteAdvertisedCommands,
    remoteCapabilitiesBody,
    remoteCapNote,
    remoteRequest,
    parseRemoteMessage,
    type RemoteCommand,
} from "../core/src/remote-wire";
import {
    reduceRemoteReceive,
    remoteRelayEnforcesRights,
    type RemoteEffect,
    type RemoteReceiveEvent,
    type RemoteViewing,
} from "../core/src/remote-receive";
import {
    reduceRemoteQueue,
    type RemoteQueueEvent,
} from "../core/src/remote-queue";
import {
    reduceRemoteController,
    type RemoteControllerState,
} from "../core/src/remote-controller";
import { subscribeSocket } from "./socket";
import { accountKey } from "./accounts";

export type { RemoteCommand, RemoteTarget };

type Player = {
    item: Item;
    command: (command: RemoteCommand) => void;
    grouped?: () => boolean;
    snapshot?: () => {
        ready: boolean;
        paused: boolean;
        canSeek: boolean;
        seconds: number;
        duration: number;
    };
};
export type RemotePolicy = "same-viewer" | "server-allowed" | "off";
type RemoteState = {
    enabled: boolean;
    /** Who may control this browser (SET-12's neighbour, "Who can control this device"). */
    policy: RemotePolicy;
    connected: boolean;
    notice: string;
    targets: RemoteTarget[];
};
type Open = (item: Item, startSeconds: number) => void;

const players = new WeakMap<Jellyfin, Player>();
const receivers = new WeakMap<
    Jellyfin,
    { observe: () => void; next: () => boolean }
>();
export function bindRemotePlayer(client: Jellyfin, player: Player) {
    players.set(client, player);
    receivers.get(client)?.observe();
    return () => {
        if (players.get(client) !== player) return;
        players.delete(client);
        queueMicrotask(() => receivers.get(client)?.observe());
    };
}
export function remoteEnded(client: Jellyfin) {
    return receivers.get(client)?.next() ?? false;
}

const direction: Record<string, string> = {
    MoveUp: "ArrowUp",
    MoveDown: "ArrowDown",
    MoveLeft: "ArrowLeft",
    MoveRight: "ArrowRight",
    Select: "Enter",
    Back: "Escape",
};
function navigate(name: string) {
    const el = document.activeElement;
    if (name === "GoHome") {
        if (!document.querySelector("dialog[open]"))
            document
                .querySelector<HTMLButtonElement>(
                    '.root-navigation [data-root="home"]',
                )
                ?.click();
        return;
    }
    const key = direction[name];
    if (
        !key ||
        el?.matches("input[type=password],[autocomplete=one-time-code]")
    )
        return;
    const event = new KeyboardEvent("keydown", {
        key,
        bubbles: true,
        cancelable: true,
    });
    if (!(el ?? window).dispatchEvent(event)) return;
    // Synthetic events have no native button activation or dialog dismissal.
    if (key === "Enter" && el instanceof HTMLButtonElement) el.click();
    if (key === "Escape") {
        const dialog = el?.closest("dialog[open]");
        if (
            dialog instanceof HTMLDialogElement &&
            dialog.dispatchEvent(new Event("cancel", { cancelable: true }))
        )
            dialog.close();
    }
}
function searchField() {
    const el = document.activeElement;
    return el instanceof HTMLInputElement &&
        el.type === "search" &&
        !el.disabled &&
        !el.readOnly &&
        el.autocomplete !== "one-time-code"
        ? el
        : null;
}
function enterText(text: string) {
    const field = searchField();
    if (!field) return;
    const set = Object.getOwnPropertyDescriptor(
        HTMLInputElement.prototype,
        "value",
    )?.set;
    set?.call(field, text);
    field.dispatchEvent(new Event("input", { bubbles: true }));
}

function snapshot(player?: Player): RemoteViewing | null {
    if (!player) return null;
    const item = normalizedId(player.item.Id);
    if (!item) return null;
    const view = player.snapshot?.(),
        video = document.querySelector("video");
    const duration =
        view?.duration ??
        (Number.isFinite(video?.duration)
            ? video!.duration
            : (player.item.RunTimeTicks ?? 0) / 1e7);
    const position = view?.seconds ?? video?.currentTime ?? 0;
    return {
        item,
        ready: view?.ready ?? (video?.readyState ?? 0) >= 2,
        paused: view?.paused ?? video?.paused ?? true,
        canSeek: view?.canSeek ?? !!video?.seekable.length,
        ticks: String(
            Number.isFinite(position) ? ticks(Math.max(0, position)) : 0,
        ),
        durationTicks: String(
            Number.isFinite(duration) ? ticks(Math.max(0, duration)) : 0,
        ),
    };
}

const now = () => Math.floor(performance.now());
const statusOf = (err: unknown) =>
    err instanceof ClientError ? (err.status ?? 0) : 0;
const staleNotice = () =>
    tr("That device disconnected or changed viewers. Choose a device again.");
const uncertainNotice = () =>
    tr(
        "The device didn’t confirm the command. Check playback before trying again.",
    );
const deniedNotice = () => tr("Your server did not allow this command.");
const registrations = new WeakMap<Jellyfin, Promise<void>>();

function createRemote(client: Jellyfin, open: Open) {
    const account = client.account;
    const identity = {
        server: client.server.id,
        viewer: account?.user.Id ?? "",
    };
    const storageKey =
        "pictureshow.remote:" + (account ? accountKey(account) : "");
    const advertised = remoteAdvertisedCommands(false);
    const subscribers = new Set<() => void>();
    let state: RemoteState = {
        enabled: true,
        policy: "same-viewer",
        connected: false,
        targets: [],
        notice: "",
    };
    try {
        const kept = localStorage.getItem(storageKey);
        state.policy =
            kept === "off"
                ? "off"
                : kept === "server-allowed"
                  ? kept
                  : "same-viewer";
        state.enabled = state.policy !== "off";
    } catch {
        /* Session only. */
    }
    let live = false,
        epoch = 0,
        attempt = 0,
        openId = 0,
        commandId = 0;
    let delayedRefresh: ReturnType<typeof setTimeout> | undefined;
    let receiver = reduceRemoteReceive(
        {
            ...identity,
            advertised,
            relayEnforcesRights: remoteRelayEnforcesRights(
                client.server.version,
            ),
        },
        { op: "disconnect" },
    );
    let queue = reduceRemoteQueue({ queue: identity }, { op: "clear" });
    let arriving: string | null = null;
    const player = () => players.get(client);
    // Reconnects can reuse the exact same Jellyfin session ID. Once a row
    // disappears, a stale button retaining that row must not control its return.
    const leases = new WeakMap<RemoteTarget, object>();
    const sameTarget = (a: RemoteTarget, b: RemoteTarget) =>
        a.device === b.device &&
        a.session === b.session &&
        a.viewer === b.viewer;
    function update(changes: Partial<RemoteState>) {
        for (const row of changes.targets ?? []) {
            const old = state.targets.find((t) => sameTarget(t, row));
            leases.set(row, (old && leases.get(old)) ?? {});
        }
        state = { ...state, ...changes };
        subscribers.forEach((listener) => listener());
    }
    function registration(enabled: boolean) {
        const previous = registrations.get(client) ?? Promise.resolve();
        const job = previous.then(async () => {
            try {
                await client.request(
                    "Sessions/Capabilities/Full",
                    remoteCapabilitiesBody(enabled, advertised),
                    "POST",
                    false,
                    undefined,
                    5000,
                );
            } catch {
                if (live && state.enabled === enabled)
                    update({
                        notice: tr(
                            "Could not update remote control on the server.",
                        ),
                    });
            }
        });
        registrations.set(client, job);
    }
    function edit(event: RemoteQueueEvent) {
        queue = reduceRemoteQueue(queue, event);
    }
    function cancelOpening() {
        openId++;
        arriving = null;
        receiver = reduceRemoteReceive(receiver, {
            op: "resolved",
            ok: false,
            generation: receiver.generation,
        });
    }
    async function resolve(id: string, start?: string | null) {
        const ticket = ++openId,
            generation = receiver.generation;
        arriving = id;
        const valid = () =>
            live &&
            state.enabled &&
            ticket === openId &&
            generation === receiver.generation &&
            !player()?.grouped?.();
        try {
            // Never treat a list response or the controller’s privileges as authorization.
            const item = await client.detail(id);
            if (!valid()) return;
            const playable = playItem(item, [], []);
            if (!playable || normalizedId(playable.Id) !== id)
                // Not shown: caught below to reject unplayable items.
                throw new Error("Unavailable");
            settleStop(client, item.Id, item.UserData);
            const position = resumeStartMs(
                resumeTicks(
                    client,
                    item.Id,
                    0,
                    item.UserData?.PlaybackPositionTicks,
                ),
                true,
                start == null ? undefined : Number(start) / 10000,
            );
            const duration = (item.RunTimeTicks ?? 0) / 10000;
            open(
                item,
                Math.min(
                    Math.max(position, 0),
                    duration > 0 ? duration : position,
                ) / 1000,
            );
        } catch {
            if (!valid()) return;
            cancelOpening();
            edit({ op: "clear" });
            update({
                notice: tr("This profile could not open the requested title."),
            });
        }
    }
    function next() {
        const id = queue.upNext[0];
        if (
            !live ||
            !state.enabled ||
            !id ||
            player()?.grouped?.() ||
            !player() ||
            queue.current !== normalizedId(player()!.item.Id)
        )
            return false;
        edit({ op: "observed", item: id });
        void resolve(id);
        return true;
    }
    function apply(effect: RemoteEffect) {
        const target = player();
        if (
            effect.generation !== receiver.generation ||
            !state.enabled ||
            !live
        )
            return;
        switch (effect.op) {
            case "open": {
                if (target?.grouped?.()) return cancelOpening();
                const items = effect.items.slice(effect.index ?? 0);
                edit({ op: "open", items });
                void resolve(items[0], effect.ticks);
                return;
            }
            case "queue-next":
            case "queue-add": {
                const watching = arriving ?? receiver.viewing?.item;
                if (watching && !target?.grouped?.())
                    edit({
                        op:
                            effect.op === "queue-next"
                                ? "add-next"
                                : "add-last",
                        watching,
                        items: effect.items,
                    });
                return;
            }
            case "nav":
                return navigate(effect.name!);
            case "text":
                return enterText(effect.text!);
            case "stop":
                cancelOpening();
                edit({ op: "clear" });
                break;
            case "next":
                if (next()) return;
                break;
            case "previous": {
                if (target?.grouped?.()) break;
                const current = receiver.viewing;
                if (current && current.item === queue.current) {
                    queue.queue.positionTicks = current.ticks;
                    edit({ op: "previous" });
                    if (queue.current && queue.current !== current.item) {
                        void resolve(queue.current, "0");
                        return;
                    }
                }
                target?.command({ op: "seek", ticks: "0" });
                return;
            }
        }
        target?.command({
            ...effect,
            op:
                effect.op === "unpause"
                    ? "play"
                    : effect.op === "volume-key"
                      ? "general"
                      : effect.op,
        });
    }
    function receive(event: RemoteReceiveEvent) {
        receiver = reduceRemoteReceive(receiver, { ...event, nowMs: now() });
        for (const effect of receiver.effects) apply(effect);
    }
    function observe() {
        if (!live || !state.enabled) return;
        const viewing = snapshot(player());
        if (viewing && (!arriving || arriving === viewing.item)) {
            if (viewing.item !== queue.current)
                edit({ op: "observed", item: viewing.item });
            if (viewing.ready) arriving = null;
        } else if (!viewing && !arriving && queue.current)
            edit({ op: "clear" });
        receive({ op: "viewing", viewing });
    }
    function message(text: string) {
        if (!live || !state.enabled || document.hidden || !state.connected)
            return;
        const inbound = parseRemoteMessage(text);
        if (!["play", "playstate", "general"].includes(inbound.kind)) return;
        observe();
        receive({ op: "field", field: searchField() ? "search" : "none" });
        receive({ op: "message", message: inbound });
    }
    function setPolicy(policy: RemotePolicy) {
        if (!live || !account || state.policy === policy) return;
        const enabled = policy !== "off",
            was = state.enabled;
        update({ enabled, policy, notice: "" });
        if (!enabled) {
            cancelOpening();
            edit({ op: "clear" });
        }
        receive({
            op: "policy",
            policy,
            advertised,
        });
        try {
            localStorage.setItem(
                storageKey,
                policy === "same-viewer" ? "on" : policy,
            );
        } catch {
            update({
                notice: tr("This setting will last until you close the page."),
            });
        }
        if (was !== enabled && (state.connected || !enabled))
            registration(enabled && state.connected && !document.hidden);
    }
    function reset() {
        epoch++;
        attempt++;
        clearTimeout(delayedRefresh);
        cancelOpening();
        receive({ op: "disconnect" });
        update({ targets: [] });
    }
    function connection(connected: boolean) {
        if (!live) return;
        if (!connected) reset();
        else receive({ op: "reconnect" });
        update({ connected });
        if (connected) registration(state.enabled && !document.hidden);
    }
    function visibility() {
        if (document.hidden) {
            reset();
            if (state.connected && state.enabled) registration(false);
        } else if (state.connected) {
            connection(true);
            void refresh();
        }
    }
    function connect() {
        if (!account) return () => {};
        live = true;
        receive({
            op: "policy",
            policy: state.policy,
            advertised,
        });
        receivers.set(client, { next, observe });
        const unsubscribe = subscribeSocket(client, message, connection);
        const tick = setInterval(() => {
            if (
                !live ||
                !state.enabled ||
                (!receiver.opening && !receiver.held.length)
            )
                return;
            const wasOpening = receiver.opening;
            receive({ op: "tick" });
            if (wasOpening && !receiver.opening && arriving) {
                cancelOpening();
                edit({ op: "clear" });
                update({
                    notice: tr("That title took too long to open. Try again."),
                });
            }
            observe();
        }, 250);
        document.addEventListener("visibilitychange", visibility);
        return () => {
            live = false;
            epoch++;
            openId++;
            unsubscribe();
            clearTimeout(delayedRefresh);
            clearInterval(tick);
            document.removeEventListener("visibilitychange", visibility);
            receivers.delete(client);
            if (state.connected && state.enabled) registration(false);
        };
    }
    async function readTargets() {
        const list = await client.request<unknown[]>(
            remoteTargetsPath(encode(identity.viewer)),
            undefined,
            "GET",
            false,
            undefined,
            5000,
        );
        return remoteTargets(list, identity.viewer, account!.deviceId);
    }
    async function refresh() {
        if (!account || !live || document.hidden) return;
        const id = ++attempt;
        try {
            const targets = await readTargets();
            if (live && attempt === id)
                update({
                    targets,
                    notice: targets.length
                        ? ""
                        : tr(
                              "No devices available. Open Pictureshow on the other device.",
                          ),
                });
        } catch (err) {
            if (live && attempt === id)
                update({
                    targets: [],
                    notice:
                        statusOf(err) === 403
                            ? deniedNotice()
                            : tr("Could not refresh devices. Try again."),
                });
        }
    }
    async function send(target: RemoteTarget, command: RemoteCommand) {
        if (!live || !account || document.hidden) return;
        const generation = epoch,
            started = now(),
            id = ++commandId;
        const current = () => live && generation === epoch && !document.hidden;
        const selected = () =>
            state.targets.some(
                (t) =>
                    sameTarget(t, target) &&
                    leases.get(t) === leases.get(target),
            );
        if (!selected()) {
            update({ notice: staleNotice() });
            return;
        }
        let controller: RemoteControllerState = reduceRemoteController(
            identity,
            { op: "attach", target },
        );
        let dispatched = false;
        try {
            const targets = await readTargets();
            if (!current() || !selected()) return;
            controller = reduceRemoteController(controller, {
                op: "refresh",
                targets,
                nowMs: now(),
            });
            const attached = controller.target;
            if (!attached || controller.phase !== "attached") {
                update({ targets, notice: staleNotice() });
                return;
            }
            if (now() - started >= 5000) {
                update({
                    targets,
                    notice: tr("The command expired. Try again."),
                });
                return;
            }
            const { op } = command;
            const tracked = op !== "general" && op !== "text";
            if (tracked) {
                const value =
                    op === "seek"
                        ? "seek-absolute"
                        : op === "play-next" || op === "add-to-queue"
                          ? "queue"
                          : op;
                const entry =
                    op === "seek"
                        ? command.ticks?.toString()
                        : op === "play-now"
                          ? command.items?.[command.index ?? 0]
                          : undefined;
                controller = reduceRemoteController(controller, {
                    op: "intent",
                    value,
                    id,
                    entry,
                    index: command.index,
                    level: command.level,
                    nowMs: now(),
                });
                if (controller.effect !== "dispatch") {
                    update({
                        targets,
                        notice: tr(
                            "This command is unavailable on that device.",
                        ),
                    });
                    return;
                }
            }
            const { request, capped } = remoteRequest(
                attached,
                op === "seek"
                    ? { ...command, ticks: controller.command?.pending?.ticks }
                    : command,
            );
            if (!request) {
                update({
                    targets,
                    notice: tr("This command is unavailable on that device."),
                });
                return;
            }
            const query = new URLSearchParams(request.query).toString();
            dispatched = true;
            await client.request(
                request.path + (query ? "?" + query : ""),
                request.body ?? undefined,
                request.method,
                false,
                undefined,
                5000,
            );
            if (!current()) return;
            const note = capped
                ? remoteCapNote(capped)
                : tr("Sent to {device}.", { device: attached.name });
            if (id === commandId) update({ notice: note });
            clearTimeout(delayedRefresh);
            delayedRefresh = setTimeout(async () => {
                if (!current() || id !== commandId) return;
                const ticket = ++attempt;
                try {
                    const fresh = await readTargets();
                    if (!current() || id !== commandId || ticket !== attempt)
                        return;
                    const result = reduceRemoteController(controller, {
                        op: "refresh",
                        targets: fresh,
                        nowMs: now(),
                    });
                    update({
                        targets: fresh,
                        notice:
                            result.phase !== "attached"
                                ? staleNotice()
                                : result.command?.pending?.result ===
                                        "confirmed" ||
                                    result.followUp?.result === "confirmed"
                                  ? ""
                                  : note,
                    });
                } catch {
                    if (current() && ticket === attempt)
                        update({ targets: [], notice: uncertainNotice() });
                }
            }, 750);
        } catch (err) {
            if (!current()) return;
            const status = statusOf(err);
            update({
                notice:
                    status === 401 || status === 403
                        ? deniedNotice()
                        : status === 404
                          ? staleNotice()
                          : dispatched
                            ? uncertainNotice()
                            : tr("Could not refresh devices. Try again."),
                targets: [],
            });
        }
    }
    return {
        connect,
        setPolicy,
        send,
        refresh,
        snapshot: () => state,
        subscribe: (fn: () => void) => {
            subscribers.add(fn);
            return () => {
                subscribers.delete(fn);
            };
        },
    };
}

export function useRemoteEngine(client: Jellyfin, open: Open) {
    const latest = useRef(open);
    latest.current = open;
    const engine = useMemo(
        () =>
            createRemote(client, (item, start) => latest.current(item, start)),
        [client],
    );
    useLayoutEffect(engine.connect, [engine]);
    const state = useSyncExternalStore(engine.subscribe, engine.snapshot);
    return useMemo(
        () => ({
            ...state,
            setPolicy: engine.setPolicy,
            refresh: engine.refresh,
            send: engine.send,
        }),
        [state, engine],
    );
}
