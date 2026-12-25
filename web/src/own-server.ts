/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
// AUTH-02 on web: a browser can't look around the network, but an app served beside Jellyfin can ask its own address.
import { supportedVersion } from "@pictureshow/core";

export type OwnServer = { id: string; name: string; url: string };
const ASK_MS = 4000;

/** A development or packaged copy says nothing of where a server might be. */
export const onRealHost = ({ protocol, hostname }: Location) =>
    /^https?:$/.test(protocol) &&
    !/^(localhost|.*\.localhost|127\..*|\[::1\])$/.test(hostname);

/** The public info only: no key, no cookies, no headers of ours. */
async function ask(url: string): Promise<OwnServer | undefined> {
    try {
        const answer = await fetch(url + "/System/Info/Public", {
                credentials: "omit",
                signal: AbortSignal.timeout(ASK_MS),
            }),
            // The app's own page answers any address on some hosts: that isn't JSON.
            info = answer.ok ? await answer.json() : undefined;
        return info?.ProductName === "Jellyfin Server" &&
            info.Id &&
            supportedVersion(info.Version)
            ? { id: info.Id, name: info.ServerName, url }
            : undefined;
    } catch {
        return undefined;
    }
}
export async function findOwnServer(at: Location = location) {
    if (!onRealHost(at)) return undefined;
    return (await ask(at.origin)) ?? (await ask(at.origin + "/jellyfin"));
}
