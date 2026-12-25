/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
import { ClientError, type Jellyfin } from "@pictureshow/core";
import { serverReach, type ServerReach } from "../core/src/server-reach";

/** What a sentence calls the thing the app runs on. */
// Not shown: identifier passed to playbackReachText, which translates the whole sentence.
export const THIS_DEVICE = "this device";

/**
 * One small question to the server. A page isn't told whether a question that ran out of time ever got a connection, so
 * it counts as out of reach: a server that is there answers this one, however slow its films are.
 */
export async function lookForServer(
    client: Jellyfin,
    timeoutMs = 5_000,
): Promise<ServerReach> {
    let connected = true,
        status: number | undefined;
    try {
        await client.request(
            "System/Info/Public",
            undefined,
            "GET",
            false,
            undefined,
            timeoutMs,
        );
    } catch (e) {
        status = e instanceof ClientError ? e.status : undefined;
        connected = !(e instanceof ClientError && e.kind === "NETWORK");
    }
    return serverReach(connected, status, navigator.onLine !== false);
}
