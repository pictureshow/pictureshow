/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
import { useEffect, useRef } from "react";
import { ClientError, type Jellyfin } from "@pictureshow/core";
export function useReach(
    client: Jellyfin,
    offline: boolean,
    busy: boolean,
    editing: boolean,
    retry: () => void,
) {
    const step = useRef(0),
        reads = useRef(0),
        refresh = useRef(retry);
    refresh.current = retry;
    useEffect(() => {
        if (editing || busy) return;
        let active = true,
            timer: number;
        const schedule = () => {
            timer = window.setTimeout(
                async () => {
                    if (document.hidden) {
                        schedule();
                        return;
                    }
                    step.current++;
                    try {
                        await client.request(
                            "System/Info/Public",
                            undefined,
                            "GET",
                            false,
                            undefined,
                            4000,
                        );
                    } catch (e) {
                        if (!(e instanceof ClientError && e.status)) {
                            reads.current = 0;
                            if (active) schedule();
                            return;
                        }
                    }
                    if (!active) return;
                    if (reads.current < 3) {
                        reads.current++;
                        refresh.current();
                    } else schedule();
                },
                [3000, 5000, 10000, 20000][step.current] ?? 30000,
            );
        };
        const resume = () => {
            if (!document.hidden) refresh.current();
        };
        if (offline) schedule();
        else
            timer = window.setTimeout(() => {
                step.current = reads.current = 0;
            }, 60000);
        window.addEventListener("pictureshow-data-changed", resume);
        window.addEventListener("online", resume);
        window.addEventListener("focus", resume);
        return () => {
            active = false;
            clearTimeout(timer);
            window.removeEventListener("pictureshow-data-changed", resume);
            window.removeEventListener("online", resume);
            window.removeEventListener("focus", resume);
        };
    }, [client, offline, busy, editing]);
}
