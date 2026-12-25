/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
import { useEffect, useRef, useState } from "react";
import type { Jellyfin } from "@pictureshow/core";
import type { ServerReach } from "../core/src/server-reach";
import { lookForServer } from "./server-look";

/** HOME-09: the page reads itself again when the server is back, and says why it can't meanwhile. */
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
    const [pulling, pull] = useState(false),
        [reach, setReach] = useState<ServerReach>();
    useEffect(() => {
        if (!offline) return setReach(undefined);
        let live = true;
        // Why, at once; asking for the page again waits its turn below.
        void lookForServer(client, 4000).then((now) => live && setReach(now));
        return () => {
            live = false;
        };
    }, [client, offline]);
    useEffect(() => {
        if (!busy) pull(false);
        if (busy || editing) return;
        let start: Touch | undefined;
        const down = (event: TouchEvent) => {
            start =
                window.scrollY <= 0 &&
                event.touches.length === 1 &&
                !document.querySelector("dialog[open]")
                    ? event.touches[0]
                    : undefined;
        };
        const up = (event: TouchEvent) => {
            const end = event.changedTouches[0];
            if (
                start &&
                end &&
                window.scrollY <= 0 &&
                end.clientY - start.clientY > 72 &&
                Math.abs(end.clientX - start.clientX) < 44
            ) {
                pull(true);
                refresh.current();
            }
            start = undefined;
        };
        window.addEventListener("touchstart", down, { passive: true });
        window.addEventListener("touchend", up, { passive: true });
        return () => {
            window.removeEventListener("touchstart", down);
            window.removeEventListener("touchend", up);
        };
    }, [busy, editing]);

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
                    const now = await lookForServer(client, 4000);
                    // Back: the page is about to be read. It is slow only if that read can't be had either.
                    if (active && (now !== "Answers" || reads.current))
                        setReach(now);
                    if (now !== "Answers") {
                        reads.current = 0;
                        if (active) schedule();
                        return;
                    }
                    if (!active) return;
                    if (reads.current < 3) {
                        reads.current++;
                        refresh.current();
                    } else schedule();
                },
                step.current >= 36 ? 30_000 : step.current ? 5000 : 3000,
            );
        };
        const resume = () => {
            if (!document.hidden) refresh.current();
        };
        let handover: number | undefined;
        const network = (
            navigator as Navigator & {
                connection?: EventTarget & { type?: string };
            }
        ).connection;
        let kind = network?.type;
        const changed = () => {
            clearTimeout(handover);
            handover = window.setTimeout(() => {
                if (kind === network?.type) return;
                kind = network?.type;
                resume();
            }, 750);
        };
        network?.addEventListener("change", changed);
        document.addEventListener("visibilitychange", resume);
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
            clearTimeout(handover);
            network?.removeEventListener("change", changed);
            document.removeEventListener("visibilitychange", resume);
            window.removeEventListener("pictureshow-data-changed", resume);
            window.removeEventListener("online", resume);
            window.removeEventListener("focus", resume);
        };
    }, [client, offline, busy, editing]);
    return { pulling, reach };
}
