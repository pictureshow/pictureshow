/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
import { mayGo, type Jellyfin } from "@pictureshow/core";
import { remoteSocketUrl } from "../core/src/remote-targets";
import { parseRemoteMessage } from "../core/src/remote-wire";
import { SyncSocketReadiness } from "../core/src/sync-host";
type Listener = {
    receive: (text: string) => void;
    connection: (ready: boolean) => void;
};
const sockets = new WeakMap<Jellyfin, ReturnType<typeof start>>();
function start(client: Jellyfin) {
    const listeners = new Set<Listener>(),
        ready = new SyncSocketReadiness();
    let socket: WebSocket | undefined,
        retry = 0,
        ping = 0,
        delay = 1000;
    ready.onConnectionChange = (v) => listeners.forEach((l) => l.connection(v));
    let stopped = false;
    function later() {
        retry = window.setTimeout(connect, delay);
        delay = Math.min(delay * 2, 30000);
    }
    async function connect() {
        const address = remoteSocketUrl(client.server.url),
            a = client.account;
        if (!address || !a || a.server.url !== client.server.url) return;
        try {
            const wait = mayGo(a);
            if (wait) await wait;
        } catch {
            if (!stopped) later();
            return;
        }
        if (stopped) return;
        const url = new URL(address);
        // `api_key` is the old name: Jellyfin 12 turns it away unless its administrator lets it in.
        url.searchParams.set("ApiKey", a.accessToken);
        url.searchParams.set("deviceId", a.deviceId);
        try {
            const ws = (socket = new WebSocket(url)),
                handle = ready.open();
            ws.onmessage = (e) => {
                if (socket !== ws || typeof e.data !== "string") return;
                ready.message(handle, e.data);
                const seconds = parseRemoteMessage(e.data).keepAliveSeconds;
                if (seconds) {
                    delay = 1000;
                    clearInterval(ping);
                    ping = window.setInterval(
                        () => {
                            if (ws.readyState === 1)
                                ws.send(
                                    JSON.stringify({
                                        MessageType: "KeepAlive",
                                    }),
                                );
                        },
                        Math.max(1000, seconds * 500),
                    );
                }
                for (const listener of listeners) listener.receive(e.data);
            };
            ws.onclose = () => {
                if (socket !== ws) return;
                clearInterval(ping);
                ready.close(handle);
                later();
            };
        } catch {
            ready.onConnectionChange(false);
        }
    }
    void connect();
    return {
        listeners,
        ready,
        stop: () => {
            stopped = true;
            clearTimeout(retry);
            clearInterval(ping);
            const ws = socket;
            socket = undefined;
            ws?.close();
        },
    };
}
export function subscribeSocket(
    client: Jellyfin,
    receive: Listener["receive"],
    connection: Listener["connection"],
) {
    let service = sockets.get(client);
    if (!service) {
        service = start(client);
        sockets.set(client, service);
    }
    const l = { receive, connection };
    service.listeners.add(l);
    connection(service.ready.ready);
    return () => {
        service.listeners.delete(l);
        if (!service.listeners.size) {
            service.stop();
            sockets.delete(client);
        }
    };
}
