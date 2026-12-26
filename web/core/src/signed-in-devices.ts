/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
// Translated from core/src/commonMain/kotlin/app/pictureshow/core/SignedInDevices.kt.
import { ClientError, encode, type Jellyfin } from "./index";
import { sha256Hex } from "./sha256";

/**
 * A device signed in to the server. `lastHere` is the server's own time, as it wrote it; `user` who used it last.
 * The server lists the sign-in its downloads have of their own (OFF-10) as a device too.
 */
export type SignedInDevice = {
    id: string;
    name: string;
    app: string;
    user: string;
    userId: string;
    lastHere?: string;
};
const DOWNLOADS = "pictureshow-dl-";
/** The sign-in of some device's downloads alone. */
export const onlyDownloads = (device: SignedInDevice) =>
    device.id.startsWith(DOWNLOADS);
export const downloadsDevice = (device: string, server: string, user: string) =>
    DOWNLOADS + sha256Hex(`${device}\0${server}\0${user}`).slice(0, 32);

type DeviceRow = {
    Id?: string;
    Name?: string;
    CustomName?: string;
    AppName?: string;
    LastUserName?: string;
    LastUserId?: string;
    DateLastActivity?: string;
};
type SessionRow = {
    DeviceId?: string;
    DeviceName?: string;
    Client?: string;
    UserId?: string;
    UserName?: string;
    LastActivityDate?: string;
};
const plain = (id?: string) => (id ?? "").replaceAll("-", "").toLowerCase(),
    newestFirst = (list: SignedInDevice[]) =>
        list.sort((a, b) =>
            (a.lastHere ?? "") < (b.lastHere ?? "")
                ? 1
                : (a.lastHere ?? "") > (b.lastHere ?? "")
                  ? -1
                  : 0,
        );
/** Names come from strangers: one line, nothing invisible, no towers of accents, at most 40 letters. */
export const cleanName = (name = "") =>
    [
        ...name
            .replace(/[\p{Cc}\p{Cf}\p{Cs}\p{Zl}\p{Zp}]/gu, "")
            .replace(/([\p{Mn}\p{Me}]{3})[\p{Mn}\p{Me}]+/gu, "$1")
            .trim(),
    ]
        .slice(0, 40)
        .join("")
        .trim();
const all = (rows: DeviceRow[]) =>
    newestFirst(
        rows
            .filter((r) => r.Id?.trim())
            .map((r) => ({
                id: r.Id!,
                name:
                    cleanName(r.CustomName) ||
                    cleanName(r.Name) ||
                    cleanName(r.AppName),
                app: r.AppName ?? "",
                user: r.LastUserName ?? "",
                userId: plain(r.LastUserId),
                lastHere: r.DateLastActivity,
            })),
    );
/** Everybody's, or one viewer's. The server may show a viewer more than their own, such as devices they may control. */
function lately(rows: SessionRow[], viewer?: string) {
    const seen = new Set<string>();
    return newestFirst(
        rows
            // A session nobody is signed in to has no user.
            .filter(
                (r) =>
                    r.DeviceId?.trim() &&
                    plain(r.UserId) &&
                    (!viewer || plain(r.UserId) === plain(viewer)),
            )
            .map((r) => ({
                id: r.DeviceId!,
                name: cleanName(r.DeviceName) || cleanName(r.Client),
                app: r.Client ?? "",
                user: r.UserName ?? "",
                userId: plain(r.UserId),
                lastHere: r.LastActivityDate,
            })),
    ).filter((d) => !seen.has(d.id) && seen.add(d.id));
}
/**
 * Each download sign-in joined to its device, which its id tells. Any other stays a row of its own, as those from older
 * versions do: a name says too little to sign somebody out by it.
 */
export function withDownloads(list: SignedInDevice[], server: string) {
    const left = new Map(
        list.filter(onlyDownloads).map((device) => [device.id, device]),
    );
    if (!left.size) return list;
    const joined = list
        .filter((device) => !onlyDownloads(device))
        .map((home) => {
            const key = downloadsDevice(home.id, server, home.userId),
                own = left.get(key);
            left.delete(key);
            return own && (own.lastHere ?? "") > (home.lastHere ?? "")
                ? { ...home, lastHere: own.lastHere }
                : home;
        });
    return newestFirst([...joined, ...left.values()]);
}

/** Whether the server is this viewer's; undefined when it doesn't say, which is never a no. */
export const ownsServer = (client: Jellyfin) =>
    client
        .request<{ Policy?: { IsAdministrator?: boolean } }>("Users/Me")
        .then((user) => user.Policy?.IsAdministrator);

/** Those that were here lately: everybody's for the server's owner, everybody else's own. */
export const devicesLately = async (client: Jellyfin, owner: boolean) =>
    withDownloads(
        lately(
            await client.request<SessionRow[]>("Sessions"),
            owner ? undefined : client.account!.user.Id,
        ),
        client.server.id,
    );
/** For the owner. It costs a server about 17 ms a device, a thousand of them 17 seconds. */
export const everyDevice = async (client: Jellyfin) =>
    withDownloads(
        all(
            (
                await client.request<{ Items?: DeviceRow[] }>(
                    "Devices",
                    undefined,
                    "GET",
                    false,
                    undefined,
                    120_000,
                )
            ).Items ?? [],
        ),
        client.server.id,
    );

const statusOf = (e: unknown) =>
    e instanceof ClientError ? e.status : undefined;
/** Signs the device out on the server, whoever is on it, and its downloads with it. For the server's owner alone. */
export async function removeDevice(client: Jellyfin, device: SignedInDevice) {
    // Its downloads first, whether or not the list named them.
    const downloads = onlyDownloads(device)
        ? []
        : [downloadsDevice(device.id, client.server.id, device.userId)];
    for (const id of [...downloads, device.id])
        try {
            await client.request(
                "Devices?id=" + encode(id),
                undefined,
                "DELETE",
            );
        } catch (e) {
            // One that has gone by now, or never was there, is what was asked for.
            if (!(await isGone(client, id, statusOf(e)))) throw e;
        }
}
/** Jellyfin 10 says 404 to removing one it doesn't have. Jellyfin 12 says 400, which something in front of it may say too. */
async function isGone(client: Jellyfin, id: string, status?: number) {
    if (status !== 400) return status === 404;
    try {
        await client.request("Devices/Info?id=" + encode(id));
        return false;
    } catch (e) {
        return statusOf(e) === 404;
    }
}
