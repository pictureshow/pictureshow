/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
import { unanswered } from "./playback-start";
import { sentences, tr } from "./words";

/** Why nothing comes: the server is there and slow, it can't be reached, or this device has no network. */
export type ServerReach = "Answers" | "Unreachable" | "NoNetwork";

/**
 * What one small question to the server showed. A connection is worth more than what the system says about its
 * networks; a proxy without its server is none.
 */
export function serverReach(
    connected: boolean,
    status: number | null | undefined,
    network: boolean,
): ServerReach {
    if (connected && !unanswered(false, status)) return "Answers";
    return connected || network ? "Unreachable" : "NoNetwork";
}

function noNetworkText(device: string) {
    if (device === "this TV") return tr("This TV has no network connection.");
    if (device === "this phone")
        return tr("This phone has no network connection.");
    if (device === "this tablet")
        return tr("This tablet has no network connection.");
    if (device === "this computer")
        return tr("This computer has no network connection.");
    if (device === "this browser")
        return tr("This browser has no network connection.");
    if (device === "this device")
        return tr("This device has no network connection.");
    return tr("{device} has no network connection.", {
        device: device[0].toUpperCase() + device.slice(1),
    });
}

function cantReachServer(serverName?: string | null) {
    const trimmed = serverName?.trim() ?? "";
    if (!trimmed) return tr("Can't reach the server.");
    const id = trimmed.replaceAll("-", "");
    if (/^[0-9a-f]{12,}$/i.test(id) && /\d/.test(id))
        return tr("Can't reach your server.");
    return tr("Can't reach {server}.", { server: trimmed });
}

export function reachLead(
    reach: ServerReach,
    device: string,
    serverName?: string | null,
) {
    if (reach === "Answers") return tr("The server is slow to answer.");
    if (reach === "Unreachable") return cantReachServer(serverName);
    return noNetworkText(device);
}

/**
 * PLAY-66: what the player says while it waits for the server, or has `failed` for want of it. `watching`: it goes on
 * by itself once the server is back. Null leaves the player's own words.
 */
export function playbackReachText(
    reach: ServerReach,
    failed: boolean,
    played: boolean,
    watching: boolean,
    device: string,
    serverName?: string | null,
): string | null {
    const lead = reachLead(reach, device, serverName);
    if (reach === "Answers")
        return failed ? null : sentences([lead, tr("Still trying…")]);
    return watching
        ? sentences([
              lead,
              played
                  ? tr("Playback continues when it's back.")
                  : tr("Playback starts when it's back."),
          ])
        : lead;
}

const WATCH_MS = 30 * 60_000;
/** PLAY-66: how long until the player looks for the server again, after `looks` looks over `forMs`; null when it stops. */
export function lookWaitMs(
    looks: number,
    forMs: number,
    network: boolean,
): number | null {
    if (forMs >= WATCH_MS) return null;
    if (!network) return 2_000;
    return [3_000, 5_000, 10_000][Math.max(looks, 1) - 1] ?? 15_000;
}
