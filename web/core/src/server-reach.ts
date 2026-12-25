/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
import { spokenServerName } from "./home";
import { unanswered } from "./playback-start";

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

export function reachLead(
    reach: ServerReach,
    device: string,
    serverName?: string | null,
) {
    if (reach === "Answers") return "The server is slow to answer.";
    if (reach === "Unreachable")
        return `Can't reach ${spokenServerName(serverName)}.`;
    return `${device[0].toUpperCase()}${device.slice(1)} has no network connection.`;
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
    if (reach === "Answers") return failed ? null : lead + " Still trying…";
    return watching
        ? `${lead} Playback ${played ? "continues" : "starts"} when it's back.`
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
